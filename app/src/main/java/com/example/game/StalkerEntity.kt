package com.example.game

import com.example.world.ChunkCoord
import com.example.world.ChunkLayout
import com.example.world.ChunkLayoutGenerator
import com.example.world.EdgeAxis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class StalkerState {
    PATROL,
    INVESTIGATE,
    CHASE,
    SEARCH,
    RETREAT
}

data class StalkerSoundEvent(
    val worldX: Double,
    val worldZ: Double,
    val loudnessMeters: Double,
    val urgent: Boolean = false
)

data class StalkerTickResult(
    val stateChanged: Boolean,
    val previousState: StalkerState,
    val currentState: StalkerState,
    val hitPlayer: Boolean,
    val distanceToPlayer: Float,
    val proximityIntensity: Float,
    val radarBlipVisible: Boolean,
    val emittedScreech: Boolean
)

/**
 * Pure-Kotlin survival-horror Stalker AI (zero Android / Filament imports for JVM testing and future server parity).
 * Operates strictly on the deterministic ChunkLayoutGenerator grid, respecting open corridor edges,
 * locked blast doors, and the Train HQ sanctuary boundary.
 */
class StalkerEntity(
    private var worldSeed: Long = 0x554E4B4EL
) {
    var worldX: Double = 36.0
        private set
    var worldY: Double = 0.0
        private set
    var worldZ: Double = 8.0
        private set
    var yawRad: Float = 0f
        private set

    var state: StalkerState = StalkerState.PATROL
        private set
    var gaitPhase: Float = 0f
        private set
    var isActive: Boolean = true
        private set

    var sectorDifficulty: Int = 0
        private set

    private var targetX: Double = worldX
    private var targetZ: Double = worldZ
    private var lastHeardX: Double = worldX
    private var lastHeardZ: Double = worldZ
    private var lastKnownPlayerX: Double = worldX
    private var lastKnownPlayerZ: Double = worldZ

    private var stateTimer: Float = 0f
    private var pathRepathTimer: Float = 0f
    private var attackCooldown: Float = 0f
    private var screechCooldown: Float = 0f
    private var stepRngState: Long = 0x9E3779B97F4A7C15UL.toLong()
    private var currentCellCoord: ChunkCoord = ChunkCoord(0, 0)
    private var currentCellGx: Int = 1
    private var currentCellGz: Int = 2
    private var lastCellKey: String = ""

    private val layoutCache = LinkedHashMap<ChunkCoord, ChunkLayout>()

    fun resetForSeed(newSeed: Long, difficulty: Int = 0) {
        worldSeed = newSeed
        sectorDifficulty = difficulty.coerceAtLeast(0)
        layoutCache.clear()
        stepRngState = newSeed xor 0xA5A5F0F012345678UL.toLong()
        state = StalkerState.PATROL
        stateTimer = 0f
        pathRepathTimer = 0f
        attackCooldown = 0f
        screechCooldown = 0f
        lastCellKey = ""
        isActive = true

        val spawn = pickSafeSpawnAnchor()
        worldX = spawn.first
        worldY = 0.0
        worldZ = spawn.second
        targetX = worldX
        targetZ = worldZ
        lastHeardX = worldX
        lastHeardZ = worldZ
        lastKnownPlayerX = worldX
        lastKnownPlayerZ = worldZ
    }

    fun getWorldPosition(): Pair<Double, Double> = worldX to worldZ

    fun setWorldPositionForTest(x: Double, z: Double, newState: StalkerState = StalkerState.PATROL) {
        worldX = x
        worldZ = z
        targetX = x
        targetZ = z
        state = newState
        stateTimer = 0f
        pathRepathTimer = 0f
        attackCooldown = 0f
    }

    fun notifySound(event: StalkerSoundEvent) {
        if (!isActive) return
        if (isInsideSanctuary(event.worldX, event.worldZ)) return

        val dist = hypot(event.worldX - worldX, event.worldZ - worldZ)
        val effectiveHearing = event.loudnessMeters * (1.0 + sectorDifficulty * 0.08)
        if (dist <= effectiveHearing) {
            lastHeardX = event.worldX
            lastHeardZ = event.worldZ
            if (state != StalkerState.CHASE) {
                state = StalkerState.INVESTIGATE
                stateTimer = if (event.urgent) 10.0f else 7.5f
                targetX = event.worldX
                targetZ = event.worldZ
                pathRepathTimer = 0f
            }
        }
    }

    fun update(
        dt: Float,
        playerWorldX: Double,
        playerWorldZ: Double,
        playerInTrainFrame: Boolean,
        playerFlashlightOn: Boolean,
        playerSprinting: Boolean,
        isTransitMode: Boolean,
        lockedDoorStates: Map<String, Boolean>
    ): StalkerTickResult {
        val prevState = state
        if (isTransitMode || !isActive) {
            return StalkerTickResult(
                stateChanged = false,
                previousState = prevState,
                currentState = state,
                hitPlayer = false,
                distanceToPlayer = 999f,
                proximityIntensity = 0f,
                radarBlipVisible = false,
                emittedScreech = false
            )
        }

        attackCooldown = (attackCooldown - dt).coerceAtLeast(0f)
        screechCooldown = (screechCooldown - dt).coerceAtLeast(0f)
        pathRepathTimer = (pathRepathTimer - dt).coerceAtLeast(0f)
        stateTimer = (stateTimer - dt).coerceAtLeast(0f)

        val distToPlayer = hypot(playerWorldX - worldX, playerWorldZ - worldZ)
        val playerSafe = playerInTrainFrame || isInsideSanctuary(playerWorldX, playerWorldZ)

        // Detection: corridor line-of-sight, boosted if flashlight is blazing directly across tunnels
        val detectionRange = when {
            playerSafe -> 0.0
            playerFlashlightOn && playerSprinting -> 30.0
            playerFlashlightOn -> 24.0
            playerSprinting -> 21.0
            else -> 13.5
        } + sectorDifficulty * 1.5

        val canSeePlayer = !playerSafe &&
            distToPlayer <= detectionRange &&
            hasClearTunnelLineOfSight(worldX, worldZ, playerWorldX, playerWorldZ, lockedDoorStates)

        var emittedScreech = false

        when (state) {
            StalkerState.PATROL -> {
                if (canSeePlayer) {
                    enterChase(playerWorldX, playerWorldZ)
                    emittedScreech = tryScreech()
                }
            }
            StalkerState.INVESTIGATE -> {
                if (canSeePlayer) {
                    enterChase(playerWorldX, playerWorldZ)
                    emittedScreech = tryScreech()
                } else if (hypot(lastHeardX - worldX, lastHeardZ - worldZ) < 2.4 || stateTimer <= 0f) {
                    state = StalkerState.SEARCH
                    stateTimer = 5.0f
                }
            }
            StalkerState.CHASE -> {
                if (playerSafe) {
                    // Train HQ / platform sanctuary stops the Stalker at the tunnel threshold
                    state = StalkerState.RETREAT
                    stateTimer = 6.0f
                    pickRetreatTarget()
                } else if (canSeePlayer) {
                    lastKnownPlayerX = playerWorldX
                    lastKnownPlayerZ = playerWorldZ
                    targetX = playerWorldX
                    targetZ = playerWorldZ
                    stateTimer = 5.5f
                } else if (distToPlayer > detectionRange * 1.45 || stateTimer <= 0f) {
                    state = StalkerState.SEARCH
                    targetX = lastKnownPlayerX
                    targetZ = lastKnownPlayerZ
                    stateTimer = 6.0f
                }
            }
            StalkerState.SEARCH -> {
                if (canSeePlayer) {
                    enterChase(playerWorldX, playerWorldZ)
                    emittedScreech = tryScreech()
                } else if (stateTimer <= 0f) {
                    state = StalkerState.PATROL
                    pathRepathTimer = 0f
                }
            }
            StalkerState.RETREAT -> {
                if (!playerSafe && canSeePlayer && distToPlayer < 12.0 && stateTimer < 2.0f) {
                    enterChase(playerWorldX, playerWorldZ)
                    emittedScreech = tryScreech()
                } else if (stateTimer <= 0f || hypot(targetX - worldX, targetZ - worldZ) < 3.0) {
                    state = StalkerState.PATROL
                    pathRepathTimer = 0f
                }
            }
        }

        // Compute movement target on the tunnel grid when not holding direct LOS chase
        val directChase = state == StalkerState.CHASE && canSeePlayer
        if (!directChase) {
            val distToTarget = hypot(targetX - worldX, targetZ - worldZ)
            if (distToTarget < 1.6 || pathRepathTimer <= 0f) {
                pickNextGridWaypoint(
                    goalX = when (state) {
                        StalkerState.INVESTIGATE -> lastHeardX
                        StalkerState.SEARCH, StalkerState.CHASE -> lastKnownPlayerX
                        StalkerState.RETREAT -> targetX
                        StalkerState.PATROL -> null
                    },
                    goalZ = when (state) {
                        StalkerState.INVESTIGATE -> lastHeardZ
                        StalkerState.SEARCH, StalkerState.CHASE -> lastKnownPlayerZ
                        StalkerState.RETREAT -> targetZ
                        StalkerState.PATROL -> null
                    },
                    lockedDoorStates = lockedDoorStates
                )
                pathRepathTimer = 1.6f
            }
        }

        // Speed ramps subtly with state and cleared sectors
        val difficultyScale = (1.0 + sectorDifficulty * 0.06).coerceAtMost(1.45)
        val moveSpeed = when (state) {
            StalkerState.PATROL -> 1.85
            StalkerState.INVESTIGATE -> 2.75
            StalkerState.SEARCH -> 2.15
            StalkerState.CHASE -> 3.65 // Faster than walk (2.65), slower than sprint (4.95)
            StalkerState.RETREAT -> 3.10
        } * difficultyScale

        val dx = targetX - worldX
        val dz = targetZ - worldZ
        val d = hypot(dx, dz)
        if (d > 0.08) {
            val step = (moveSpeed * dt).coerceAtMost(d)
            val nextX = worldX + (dx / d) * step
            val nextZ = worldZ + (dz / d) * step
            if (!isInsideSanctuary(nextX, nextZ)) {
                worldX = nextX
                worldZ = nextZ
            }
            val desiredYaw = atan2(dx, dz).toFloat()
            yawRad = lerpAngle(yawRad, desiredYaw, (dt * 6.5f).coerceIn(0f, 1f))
            gaitPhase += dt * (moveSpeed.toFloat() * 3.1f)
        } else {
            gaitPhase += dt * 1.4f
        }

        // Leash safely if player ran across multiple chunks
        if (distToPlayer > 140.0 && state != StalkerState.CHASE) {
            relocateNearPlayer(playerWorldX, playerWorldZ)
        }

        // Check melee strike
        val hitPlayer = !playerSafe &&
            attackCooldown <= 0f &&
            distToPlayer <= ATTACK_RADIUS &&
            (state == StalkerState.CHASE || state == StalkerState.INVESTIGATE)
        if (hitPlayer) {
            attackCooldown = 2.6f
            // Step back into brief retreat burst so player has a fighting chance to break contact
            state = StalkerState.RETREAT
            stateTimer = 3.2f
            pickRetreatTarget()
        }

        val proximity = (1.0f - (distToPlayer / 38.0).toFloat()).coerceIn(0f, 1f).let { linear ->
            when (state) {
                StalkerState.CHASE -> maxOf(linear, 0.55f)
                StalkerState.INVESTIGATE -> linear * 0.85f
                else -> linear * 0.65f
            }
        }.coerceIn(0f, 1f)

        val blipVisible = distToPlayer <= 48.0 || state == StalkerState.CHASE

        return StalkerTickResult(
            stateChanged = prevState != state,
            previousState = prevState,
            currentState = state,
            hitPlayer = hitPlayer,
            distanceToPlayer = distToPlayer.toFloat(),
            proximityIntensity = proximity,
            radarBlipVisible = blipVisible,
            emittedScreech = emittedScreech
        )
    }

    private fun enterChase(px: Double, pz: Double) {
        state = StalkerState.CHASE
        lastKnownPlayerX = px
        lastKnownPlayerZ = pz
        targetX = px
        targetZ = pz
        stateTimer = 5.5f
    }

    private fun tryScreech(): Boolean {
        if (screechCooldown <= 0f) {
            screechCooldown = 9.0f
            return true
        }
        return false
    }

    private fun pickRetreatTarget() {
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        val candidateX = maxOf(worldX + 26.0, ChunkLayoutGenerator.STATION_MAX_X + 24.0)
        val candidateZ = worldZ + (nextUnitDouble() - 0.5) * 32.0
        targetX = candidateX
        targetZ = candidateZ
        currentCellCoord = coord
    }

    private fun pickSafeSpawnAnchor(): Pair<Double, Double> {
        // Spawn deep inside Chunk (0, 0) East wing or Chunk (1, 0) so the player hears/meets it when exploring
        val candidates = listOf(ChunkCoord(0, 0), ChunkCoord(1, 0), ChunkCoord(0, -1))
        for (coord in candidates) {
            val layout = getLayout(coord)
            for (gx in ChunkLayoutGenerator.GRID_DIM - 1 downTo 0) {
                for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    val cell = layout.getCell(gx, gz)
                    if (!cell.isActive) continue
                    val distFromStation = hypot(
                        cell.worldCenterX - ChunkLayoutGenerator.STATION_MAX_X,
                        cell.worldCenterZ
                    )
                    if (distFromStation >= 24.0) {
                        return cell.worldCenterX to cell.worldCenterZ
                    }
                }
            }
        }
        return 82.0 to 12.0
    }

    private fun relocateNearPlayer(px: Double, pz: Double) {
        val baseCoord = ChunkLayoutGenerator.chunkCoordForWorldPos(px, pz)
        val offsets = listOf(1 to 0, 0 to 1, -1 to 0, 0 to -1, 1 to 1)
        for ((ox, oz) in offsets) {
            val coord = ChunkCoord(baseCoord.cx + ox, baseCoord.cz + oz)
            val layout = getLayout(coord)
            for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    val cell = layout.getCell(gx, gz)
                    if (!cell.isActive) continue
                    if (isInsideSanctuary(cell.worldCenterX, cell.worldCenterZ)) continue
                    val d = hypot(cell.worldCenterX - px, cell.worldCenterZ - pz)
                    if (d in 34.0..78.0) {
                        worldX = cell.worldCenterX
                        worldZ = cell.worldCenterZ
                        targetX = worldX
                        targetZ = worldZ
                        return
                    }
                }
            }
        }
    }

    private fun pickNextGridWaypoint(
        goalX: Double?,
        goalZ: Double?,
        lockedDoorStates: Map<String, Boolean>
    ) {
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        val layout = getLayout(coord)
        val gx = ((worldX - layout.chunkOriginX) / ChunkLayoutGenerator.CELL_SIZE)
            .toInt().coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
        val gz = ((worldZ - layout.chunkOriginZ) / ChunkLayoutGenerator.CELL_SIZE)
            .toInt().coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
        val cell = layout.getCell(gx, gz)

        currentCellCoord = coord
        currentCellGx = gx
        currentCellGz = gz
        val cellKey = "${coord.cx},${coord.cz}:$gx,$gz"

        if (!cell.isActive) {
            // Pull back toward nearest active cell center
            var bestX = worldX + 16.0
            var bestZ = worldZ
            var bestDist = Double.MAX_VALUE
            for (ax in 0 until ChunkLayoutGenerator.GRID_DIM) {
                for (az in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    val c = layout.getCell(ax, az)
                    if (!c.isActive || isInsideSanctuary(c.worldCenterX, c.worldCenterZ)) continue
                    val d = hypot(c.worldCenterX - worldX, c.worldCenterZ - worldZ)
                    if (d < bestDist) {
                        bestDist = d
                        bestX = c.worldCenterX
                        bestZ = c.worldCenterZ
                    }
                }
            }
            targetX = bestX
            targetZ = bestZ
            return
        }

        data class Neighbor(val nx: Double, val nz: Double, val key: String)
        val neighbors = ArrayList<Neighbor>(4)

        fun tryAdd(dx: Int, dz: Int, open: Boolean, axis: EdgeAxis) {
            if (!open) return
            val ngx = gx + dx
            val ngz = gz + dz
            val nextCoord: ChunkCoord
            val tx: Int
            val tz: Int
            if (ngx in 0 until ChunkLayoutGenerator.GRID_DIM && ngz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                nextCoord = coord
                tx = ngx
                tz = ngz
            } else {
                nextCoord = ChunkCoord(
                    coord.cx + when {
                        ngx < 0 -> -1
                        ngx >= ChunkLayoutGenerator.GRID_DIM -> 1
                        else -> 0
                    },
                    coord.cz + when {
                        ngz < 0 -> -1
                        ngz >= ChunkLayoutGenerator.GRID_DIM -> 1
                        else -> 0
                    }
                )
                tx = (ngx + ChunkLayoutGenerator.GRID_DIM) % ChunkLayoutGenerator.GRID_DIM
                tz = (ngz + ChunkLayoutGenerator.GRID_DIM) % ChunkLayoutGenerator.GRID_DIM
            }
            val nextLayout = getLayout(nextCoord)
            val nextCell = nextLayout.getCell(tx, tz)
            if (!nextCell.isActive) return
            if (isInsideSanctuary(nextCell.worldCenterX, nextCell.worldCenterZ)) return
            if (isEdgeBlockedByLockedDoor(layout, gx, gz, dx, dz, axis, lockedDoorStates)) return
            neighbors.add(
                Neighbor(
                    nextCell.worldCenterX,
                    nextCell.worldCenterZ,
                    "${nextCoord.cx},${nextCoord.cz}:$tx,$tz"
                )
            )
        }

        tryAdd(0, -1, cell.openN, EdgeAxis.NORTH_SOUTH)
        tryAdd(0, 1, cell.openS, EdgeAxis.NORTH_SOUTH)
        tryAdd(-1, 0, cell.openW, EdgeAxis.EAST_WEST)
        tryAdd(1, 0, cell.openE, EdgeAxis.EAST_WEST)

        if (neighbors.isEmpty()) {
            targetX = cell.worldCenterX
            targetZ = cell.worldCenterZ
            return
        }

        val chosen = if (goalX != null && goalZ != null) {
            neighbors.minBy { hypot(it.nx - goalX, it.nz - goalZ) }
        } else {
            val nonBacktrack = neighbors.filter { it.key != lastCellKey }
            val pool = if (nonBacktrack.isNotEmpty()) nonBacktrack else neighbors
            pool[(nextRngLong().ushr(1) % pool.size.toLong()).toInt()]
        }

        lastCellKey = cellKey
        targetX = chosen.nx
        targetZ = chosen.nz
    }

    private fun isEdgeBlockedByLockedDoor(
        layout: ChunkLayout,
        gx: Int,
        gz: Int,
        dx: Int,
        dz: Int,
        axis: EdgeAxis,
        lockedDoorStates: Map<String, Boolean>
    ): Boolean {
        val midX = layout.chunkOriginX + (gx + 0.5 + dx * 0.5) * ChunkLayoutGenerator.CELL_SIZE
        val midZ = layout.chunkOriginZ + (gz + 0.5 + dz * 0.5) * ChunkLayoutGenerator.CELL_SIZE
        for (door in layout.lockedDoors) {
            if (door.axis != axis) continue
            val isLocked = lockedDoorStates[door.doorId] ?: door.isLocked
            if (!isLocked) continue
            if (abs(door.worldX - midX) < 3.0 && abs(door.worldZ - midZ) < 3.0) {
                return true
            }
        }
        return false
    }

    private fun hasClearTunnelLineOfSight(
        x0: Double,
        z0: Double,
        x1: Double,
        z1: Double,
        lockedDoorStates: Map<String, Boolean>
    ): Boolean {
        val dx = x1 - x0
        val dz = z1 - z0
        val dist = hypot(dx, dz)
        if (dist < 4.5) return true
        // Fast corridor-aligned visibility check: either closely aligned along X or Z axis,
        // or inside the same/adjacent chunk cells with no locked door between.
        val steps = (dist / 4.0).toInt().coerceIn(2, 10)
        for (i in 1 until steps) {
            val t = i.toDouble() / steps.toDouble()
            val sx = x0 + dx * t
            val sz = z0 + dz * t
            val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(sx, sz)
            val layout = getLayout(coord)
            val gx = ((sx - layout.chunkOriginX) / ChunkLayoutGenerator.CELL_SIZE)
                .toInt().coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
            val gz = ((sz - layout.chunkOriginZ) / ChunkLayoutGenerator.CELL_SIZE)
                .toInt().coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
            val cell = layout.getCell(gx, gz)
            if (!cell.isActive) return false

            val localOffX = sx - cell.worldCenterX
            val localOffZ = sz - cell.worldCenterZ
            val halfCorridor = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH + 0.65
            val inChamber = cell.archetype == com.example.world.CellArchetype.CHAMBER_2X2
            if (!inChamber && abs(localOffX) > halfCorridor && abs(localOffZ) > halfCorridor) {
                return false
            }

            // Locked doors block sight
            for (door in layout.lockedDoors) {
                val locked = lockedDoorStates[door.doorId] ?: door.isLocked
                if (locked && hypot(door.worldX - sx, door.worldZ - sz) < 2.2) {
                    return false
                }
            }
        }
        return true
    }

    private fun getLayout(coord: ChunkCoord): ChunkLayout =
        layoutCache.getOrPut(coord) {
            if (layoutCache.size > 48) {
                val eldest = layoutCache.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                }
            }
            ChunkLayoutGenerator.generateChunkLayout(coord, worldSeed)
        }

    private fun nextRngLong(): Long {
        var z = (stepRngState + 0x9E3779B97F4A7C15UL.toLong())
        stepRngState = z
        z = (z xor (z ushr 30)) * (-0x40A7B892E31B1A47L)
        z = (z xor (z ushr 27)) * (-0x6B2FB644ECFC1183L)
        return z xor (z ushr 31)
    }

    private fun nextUnitDouble(): Double = (nextRngLong().ushr(11)) * (1.0 / (1L shl 53))

    private fun lerpAngle(from: Float, to: Float, alpha: Float): Float {
        var delta = (to - from) % (2f * PI.toFloat())
        if (delta > PI.toFloat()) delta -= 2f * PI.toFloat()
        if (delta < -PI.toFloat()) delta += 2f * PI.toFloat()
        return from + delta * alpha
    }

    companion object {
        const val ATTACK_RADIUS = 1.65
        const val SANCTUARY_MAX_X = 41.0
        const val SANCTUARY_MIN_Z = -35.8
        const val SANCTUARY_MAX_Z = 35.8

        fun isInsideSanctuary(worldX: Double, worldZ: Double): Boolean =
            worldX <= SANCTUARY_MAX_X && worldZ in SANCTUARY_MIN_Z..SANCTUARY_MAX_Z
    }
}
