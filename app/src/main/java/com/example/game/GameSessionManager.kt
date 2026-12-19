package com.example.game

import com.example.world.ChunkCoord
import com.example.world.ChunkLayout
import com.example.world.ChunkLayoutGenerator
import com.example.world.LockedDoorPlacement
import com.example.world.PropType
import kotlin.math.hypot

enum class InteractionType {
    NONE,
    BREAKER,
    DOOR,
    EXTRACT_CONSOLE
}

data class ActiveInteractionPrompt(
    val type: InteractionType,
    val targetId: String,
    val label: String,
    val distanceMeters: Float
)

data class BreakerObjective(
    val id: String,
    val label: String,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val restored: Boolean = false
)

enum class SessionPhase {
    ACTIVE,
    SIGNAL_LOST,
    SECTOR_CLEARED
}

data class SessionHudSnapshot(
    val phase: SessionPhase = SessionPhase.ACTIVE,
    val sectorNumber: Int = 1,
    val bestSector: Int = 1,
    val integrity: Float = 100f,
    val stamina: Float = 100f,
    val breakersRestored: Int = 0,
    val breakersTotal: Int = 3,
    val powerReady: Boolean = false,
    val stalkerState: StalkerState = StalkerState.PATROL,
    val stalkerProximity: Float = 0f,
    val stalkerDistanceMeters: Float = 999f,
    val elapsedSeconds: Float = 0f,
    val totalRestoredCareer: Int = 0,
    val totalDeaths: Int = 0,
    val totalExtractions: Int = 0,
    val prompt: ActiveInteractionPrompt? = null,
    val statusBanner: String? = null
)

/**
 * Pure-Kotlin survival-horror gameplay loop manager (zero Android / Filament imports).
 * Tracks the 3 deterministic Breaker restoration objectives per seed, player integrity/stamina,
 * interactive blast door overrides, sector extraction rewards, and discovered chunks for the map.
 */
class GameSessionManager(
    initialSeed: Long = 0x554E4B4EL
) {
    var worldSeed: Long = initialSeed
        private set

    var phase: SessionPhase = SessionPhase.ACTIVE
        private set

    var sectorNumber: Int = 1
        private set
    var bestSector: Int = 1
        private set
    var totalRestoredCareer: Int = 0
        private set
    var totalExtractions: Int = 0
        private set
    var totalDeaths: Int = 0
        private set

    var integrity: Float = MAX_INTEGRITY
        private set
    var stamina: Float = MAX_STAMINA
        private set
    var exhausted: Boolean = false
        private set
    var elapsedSeconds: Float = 0f
        private set

    private var invulnTimer: Float = 0f
    private var bannerText: String? = null
    private var bannerTimer: Float = 0f

    val breakers = ArrayList<BreakerObjective>(REQUIRED_BREAKERS)
    val discoveredChunks = LinkedHashSet<String>()

    val breakersRestoredCount: Int
        get() = breakers.count { it.restored }

    val powerReady: Boolean
        get() = breakers.isNotEmpty() && breakers.all { it.restored }

    init {
        generateObjectivesForSeed(initialSeed)
    }

    fun restorePersistedProgress(
        bestSector: Int,
        totalRestored: Int,
        totalExtractions: Int,
        totalDeaths: Int,
        discovered: Set<String>,
        restoredBreakerIds: Set<String>
    ) {
        this.bestSector = maxOf(1, bestSector)
        this.totalRestoredCareer = maxOf(0, totalRestored)
        this.totalExtractions = maxOf(0, totalExtractions)
        this.totalDeaths = maxOf(0, totalDeaths)
        discoveredChunks.addAll(discovered)
        for (i in breakers.indices) {
            if (breakers[i].id in restoredBreakerIds) {
                breakers[i] = breakers[i].copy(restored = true)
            }
        }
    }

    fun startNewSector(seed: Long, completedTransits: Int, preservedBestSector: Int? = null) {
        worldSeed = seed
        sectorNumber = completedTransits + 1
        if (preservedBestSector != null) {
            bestSector = maxOf(bestSector, preservedBestSector)
        }
        bestSector = maxOf(bestSector, sectorNumber)
        phase = SessionPhase.ACTIVE
        integrity = MAX_INTEGRITY
        stamina = MAX_STAMINA
        exhausted = false
        elapsedSeconds = 0f
        invulnTimer = 0f
        discoveredChunks.clear()
        discoveredChunks.add("0,0")
        discoveredChunks.add("-1,0")
        generateObjectivesForSeed(seed)
        showBanner("SECTOR #$sectorNumber  •  RESTORE ${breakers.size} BREAKERS", 4.0f)
    }

    fun onRedeployAfterDeath(seed: Long) {
        worldSeed = seed
        phase = SessionPhase.ACTIVE
        integrity = MAX_INTEGRITY
        stamina = MAX_STAMINA
        exhausted = false
        elapsedSeconds = 0f
        invulnTimer = 2.0f
        generateObjectivesForSeed(seed)
        showBanner("SIGNAL RE-LINKED  •  SECTOR #$sectorNumber", 3.5f)
    }

    fun onPlayerExtracted(): Boolean {
        if (!powerReady) {
            showBanner("EMERGENCY TRANSIT  •  POWER ${breakersRestoredCount}/${breakers.size}", 3.2f)
            return false
        }
        totalExtractions++
        bestSector = maxOf(bestSector, sectorNumber + 1)
        phase = SessionPhase.SECTOR_CLEARED
        showBanner("EXTRACTION COMPLETE  •  SECTOR #$sectorNumber CLEARED", 4.5f)
        return true
    }

    fun update(
        dt: Float,
        playerWorldX: Double,
        playerWorldZ: Double,
        isMoving: Boolean,
        wantsSprint: Boolean,
        isTransitMode: Boolean
    ): Boolean {
        invulnTimer = (invulnTimer - dt).coerceAtLeast(0f)
        if (bannerTimer > 0f) {
            bannerTimer = (bannerTimer - dt).coerceAtLeast(0f)
            if (bannerTimer <= 0f) bannerText = null
        }

        // Track discovered chunks on the live tactical sector map
        if (!isTransitMode) {
            val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(playerWorldX, playerWorldZ)
            discoveredChunks.add("${coord.cx},${coord.cz}")
        }

        if (phase != SessionPhase.ACTIVE || isTransitMode) {
            return false
        }

        elapsedSeconds += dt

        // Stamina drain & recovery
        val canSprint = wantsSprint && !exhausted
        if (canSprint && isMoving) {
            stamina = (stamina - STAMINA_DRAIN_PER_SEC * dt).coerceAtLeast(0f)
            if (stamina <= 0.5f) {
                exhausted = true
            }
        } else {
            val regenRate = if (isMoving) STAMINA_REGEN_WALK else STAMINA_REGEN_IDLE
            stamina = (stamina + regenRate * dt).coerceAtMost(MAX_STAMINA)
            if (exhausted && stamina >= 28f) {
                exhausted = false
            }
        }

        // Slow passive micro-regen inside safe Train HQ sanctuary
        if (StalkerEntity.isInsideSanctuary(playerWorldX, playerWorldZ) && integrity < MAX_INTEGRITY) {
            integrity = (integrity + 4.5f * dt).coerceAtMost(MAX_INTEGRITY)
        }

        return !exhausted && wantsSprint
    }

    fun applyStalkerHit(damage: Float = 38f): Boolean {
        if (phase != SessionPhase.ACTIVE || invulnTimer > 0f) return false
        invulnTimer = 2.0f
        integrity = (integrity - damage).coerceAtLeast(0f)
        if (integrity <= 0f) {
            totalDeaths++
            phase = SessionPhase.SIGNAL_LOST
            showBanner("SIGNAL LOST  •  ENTITY CONTACT", 5.0f)
            return true
        }
        showBanner("CRITICAL CONTACT  •  INTEGRITY ${integrity.toInt()}%", 2.4f)
        return true
    }

    fun findNearestPrompt(
        playerWorldX: Double,
        playerWorldZ: Double,
        inCar1Console: Boolean,
        isTransitMode: Boolean,
        nearbyDoors: List<LockedDoorPlacement>,
        lockedDoorStates: Map<String, Boolean>
    ): ActiveInteractionPrompt? {
        if (phase != SessionPhase.ACTIVE || isTransitMode) return null

        // 1. Breaker cabinet objectives take top priority when close
        var bestBreaker: BreakerObjective? = null
        var bestBreakerDist = INTERACT_RADIUS_BREAKER
        for (b in breakers) {
            if (b.restored) continue
            val d = hypot(b.worldX - playerWorldX, b.worldZ - playerWorldZ)
            if (d <= bestBreakerDist) {
                bestBreakerDist = d
                bestBreaker = b
            }
        }
        if (bestBreaker != null) {
            return ActiveInteractionPrompt(
                type = InteractionType.BREAKER,
                targetId = bestBreaker.id,
                label = "RESTORE ${bestBreaker.label}",
                distanceMeters = bestBreakerDist.toFloat()
            )
        }

        // 2. Manual Blast Door Override
        var bestDoor: LockedDoorPlacement? = null
        var bestDoorDist = INTERACT_RADIUS_DOOR
        for (door in nearbyDoors) {
            val d = hypot(door.worldX - playerWorldX, door.worldZ - playerWorldZ)
            if (d <= bestDoorDist) {
                bestDoorDist = d
                bestDoor = door
            }
        }
        if (bestDoor != null) {
            val locked = lockedDoorStates[bestDoor.doorId] ?: bestDoor.isLocked
            return ActiveInteractionPrompt(
                type = InteractionType.DOOR,
                targetId = bestDoor.doorId,
                label = if (locked) "OVERRIDE BLAST DOOR" else "SEAL BLAST DOOR",
                distanceMeters = bestDoorDist.toFloat()
            )
        }

        // 3. Car 1 extraction / transit console
        if (inCar1Console) {
            return ActiveInteractionPrompt(
                type = InteractionType.EXTRACT_CONSOLE,
                targetId = "car1_console",
                label = if (powerReady) "EXTRACT TO NEXT SECTOR" else "EMERGENCY TRANSIT (${breakersRestoredCount}/${breakers.size})",
                distanceMeters = 0f
            )
        }

        return null
    }

    fun restoreBreaker(breakerId: String): BreakerObjective? {
        val idx = breakers.indexOfFirst { it.id == breakerId }
        if (idx < 0 || breakers[idx].restored) return null
        val updated = breakers[idx].copy(restored = true)
        breakers[idx] = updated
        totalRestoredCareer++
        if (powerReady) {
            showBanner("ALL BREAKERS ONLINE  •  RETURN TO CAR 1", 4.5f)
        } else {
            showBanner("${updated.label} ONLINE (${breakersRestoredCount}/${breakers.size})", 3.2f)
        }
        return updated
    }

    fun getRestoredBreakerIds(): Set<String> =
        breakers.filter { it.restored }.map { it.id }.toSet()

    fun showBanner(text: String, durationSec: Float) {
        bannerText = text
        bannerTimer = durationSec
    }

    fun snapshot(
        stalkerState: StalkerState,
        stalkerProximity: Float,
        stalkerDistanceMeters: Float,
        prompt: ActiveInteractionPrompt?
    ): SessionHudSnapshot = SessionHudSnapshot(
        phase = phase,
        sectorNumber = sectorNumber,
        bestSector = bestSector,
        integrity = integrity,
        stamina = stamina,
        breakersRestored = breakersRestoredCount,
        breakersTotal = breakers.size,
        powerReady = powerReady,
        stalkerState = stalkerState,
        stalkerProximity = stalkerProximity,
        stalkerDistanceMeters = stalkerDistanceMeters,
        elapsedSeconds = elapsedSeconds,
        totalRestoredCareer = totalRestoredCareer,
        totalDeaths = totalDeaths,
        totalExtractions = totalExtractions,
        prompt = prompt,
        statusBanner = bannerText
    )

    private fun generateObjectivesForSeed(seed: Long) {
        breakers.clear()
        val chosen = ArrayList<BreakerObjective>(REQUIRED_BREAKERS)
        val searchCoords = listOf(
            ChunkCoord(0, 0),
            ChunkCoord(0, -1),
            ChunkCoord(1, 0),
            ChunkCoord(0, 1),
            ChunkCoord(1, -1),
            ChunkCoord(-1, -1)
        )
        val labels = listOf("ALPHA-1", "BETA-2", "GAMMA-3")

        // First pass: prefer deterministic BREAKER_CABINET props already placed in reachable chunks
        val layouts = searchCoords.map { ChunkLayoutGenerator.generateChunkLayout(it, seed) }
        for (layout in layouts) {
            if (chosen.size >= REQUIRED_BREAKERS) break
            val cabinets = layout.props.filter { it.type == PropType.BREAKER_CABINET }
            for (cab in cabinets) {
                if (chosen.size >= REQUIRED_BREAKERS) break
                if (StalkerEntity.isInsideSanctuary(cab.worldX, cab.worldZ)) continue
                val tooClose = chosen.any { hypot(it.worldX - cab.worldX, it.worldZ - cab.worldZ) < 32.0 }
                if (!tooClose) {
                    val idx = chosen.size
                    chosen.add(
                        BreakerObjective(
                            id = "brk_${layout.coord.cx}_${layout.coord.cz}_$idx",
                            label = labels[idx],
                            worldX = cab.worldX,
                            worldY = cab.worldY,
                            worldZ = cab.worldZ,
                            restored = false
                        )
                    )
                }
            }
        }

        // Second pass fallback: place guaranteed-reachable nodes on active tunnel cells outside sanctuary
        if (chosen.size < REQUIRED_BREAKERS) {
            for (layout in layouts) {
                if (chosen.size >= REQUIRED_BREAKERS) break
                for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                        if (chosen.size >= REQUIRED_BREAKERS) break
                        val cell = layout.getCell(gx, gz)
                        if (!cell.isActive) continue
                        if (StalkerEntity.isInsideSanctuary(cell.worldCenterX, cell.worldCenterZ)) continue
                        val tooClose = chosen.any {
                            hypot(it.worldX - cell.worldCenterX, it.worldZ - cell.worldCenterZ) < 28.0
                        }
                        if (!tooClose) {
                            val idx = chosen.size
                            chosen.add(
                                BreakerObjective(
                                    id = "brk_node_${layout.coord.cx}_${layout.coord.cz}_${gx}_$gz",
                                    label = labels[idx],
                                    worldX = cell.worldCenterX,
                                    worldY = 1.25,
                                    worldZ = cell.worldCenterZ,
                                    restored = false
                                )
                            )
                        }
                    }
                }
            }
        }

        breakers.addAll(chosen)
    }

    companion object {
        const val REQUIRED_BREAKERS = 3
        const val MAX_INTEGRITY = 100f
        const val MAX_STAMINA = 100f
        const val STAMINA_DRAIN_PER_SEC = 21f
        const val STAMINA_REGEN_WALK = 13f
        const val STAMINA_REGEN_IDLE = 24f
        const val INTERACT_RADIUS_BREAKER = 3.2
        const val INTERACT_RADIUS_DOOR = 3.0
    }
}
