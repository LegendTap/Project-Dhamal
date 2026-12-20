package com.example.world.query

import com.example.world.blueprint.EraTag
import com.example.world.blueprint.FixedQ16
import com.example.world.blueprint.GeologySample
import com.example.world.blueprint.LandmarkFootprint
import com.example.world.blueprint.RegionDefinition
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.SubMoodBiome
import com.example.world.blueprint.WorldBlueprint
import com.example.world.blueprint.WorldBlueprintGenerator
import java.util.PriorityQueue

/**
 * Deterministic, expedition-seed-driven diegetic spatial deception overlay.
 *
 * Strictly zero camera shake, zero bodycam/HUD spam, zero persistentWorldSeed mutation.
 * Applying then rolling back any deception set leaves WorldQueryService byte-identical.
 */
enum class DeceptionType {
    LOOP_CORRIDOR_SWAP,
    SIGNAGE_TEXT_GLITCH,
    PHANTOM_BULKHEAD_SHUTTER,
    WRONG_KM_MARKER,
    CONTROLLED_LAMP_DIM
}

data class DeceptionEvent(
    val id: String,
    val type: DeceptionType,
    val tier: RenderTier,
    val cx: Int,
    val cz: Int,
    val gx: Int,
    val gz: Int,
    val displayTextOverride: String? = null,
    val kmMarkerOffsetM: Int = 0,
    val lampDimPercent: Int = 0
)

class SpatialDeceptionHook(
    val expeditionSeed: Long,
    private val blueprint: WorldBlueprint
) {
    private val activeById = LinkedHashMap<String, DeceptionEvent>()

    val activeEvents: List<DeceptionEvent>
        get() = activeById.values.toList()

    /**
     * Generates deterministic candidate deceptions using SplitMix64 (never touches persistentWorldSeed).
     * Never targets METRO_MAIN reserved spine cells with impassable shutters.
     */
    fun generateCandidates(count: Int = 8): List<DeceptionEvent> {
        val out = ArrayList<DeceptionEvent>(count)
        val types = DeceptionType.entries
        var attempt = 0L
        while (out.size < count && attempt < count * 8L) {
            val h = FixedQ16.domainHash(expeditionSeed, DOMAIN_DECEPTION, attempt)
            attempt++
            val cx = Math.floorMod(h, 64L).toInt() - 32
            val cz = Math.floorMod(h ushr 8, 64L).toInt() - 32
            val gx = Math.floorMod(h ushr 16, 4L).toInt()
            val gz = Math.floorMod(h ushr 20, 4L).toInt()
            val type = types[Math.floorMod(h ushr 24, types.size.toLong()).toInt()]

            val reserved = blueprint.reservations.getCell(RenderTier.T1, cx, cz, gx, gz)
            // Mandatory METRO_MAIN routes (code 1) and station docks are NEVER blocked by phantom shutters
            if (type == DeceptionType.PHANTOM_BULKHEAD_SHUTTER && (reserved.routeTypeCode == 1 || reserved.isDockClearance)) {
                continue
            }
            val id = "dec_${cx}_${cz}_${gx}_${gz}_${type.ordinal}"
            out.add(
                DeceptionEvent(
                    id = id,
                    type = type,
                    tier = RenderTier.T1,
                    cx = cx,
                    cz = cz,
                    gx = gx,
                    gz = gz,
                    displayTextOverride = if (type == DeceptionType.SIGNAGE_TEXT_GLITCH) "SECTOR NULL // RETURN" else null,
                    kmMarkerOffsetM = if (type == DeceptionType.WRONG_KM_MARKER) ((Math.floorMod(h ushr 32, 9L).toInt() - 4) * 100) else 0,
                    lampDimPercent = if (type == DeceptionType.CONTROLLED_LAMP_DIM) (35 + Math.floorMod(h ushr 40, 45L).toInt()) else 0
                )
            )
        }
        return out
    }

    fun apply(event: DeceptionEvent): Boolean {
        if (event.type == DeceptionType.PHANTOM_BULKHEAD_SHUTTER) {
            val cell = blueprint.reservations.getCell(event.tier, event.cx, event.cz, event.gx, event.gz)
            if (cell.routeTypeCode == 1 || cell.isDockClearance) return false
        }
        activeById[event.id] = event
        return true
    }

    fun rollback(deceptionId: String): Boolean = activeById.remove(deceptionId) != null

    fun rollbackAll() {
        activeById.clear()
    }

    fun isPhantomBlocked(tier: RenderTier, cx: Int, cz: Int, gx: Int, gz: Int): Boolean =
        activeById.values.any {
            it.type == DeceptionType.PHANTOM_BULKHEAD_SHUTTER &&
                it.tier == tier && it.cx == cx && it.cz == cz && it.gx == gx && it.gz == gz
        }

    fun signageOverrideAt(tier: RenderTier, cx: Int, cz: Int): String? =
        activeById.values.firstOrNull {
            it.type == DeceptionType.SIGNAGE_TEXT_GLITCH && it.tier == tier && it.cx == cx && it.cz == cz
        }?.displayTextOverride

    fun lampDimFactorAt(tier: RenderTier, cx: Int, cz: Int): Int =
        activeById.values.firstOrNull {
            it.type == DeceptionType.CONTROLLED_LAMP_DIM && it.tier == tier && it.cx == cx && it.cz == cz
        }?.lampDimPercent ?: 0

    companion object {
        private const val DOMAIN_DECEPTION = 0x4445434550543031L
    }
}

data class GridCellCoord(val tier: RenderTier, val cx: Int, val cz: Int, val gx: Int, val gz: Int) {
    fun globalX(): Int = (cx - FixedQ16.CX_MIN) * 4 + gx
    fun globalZ(): Int = (cz - FixedQ16.CZ_MIN) * 4 + gz
    fun flatCellIndex(): Int = (globalZ() * 256) + globalX()
}

sealed class PathResult {
    data class Found(val cells: List<GridCellCoord>, val totalCost: Int, val expandedNodes: Int) : PathResult()
    data class NoPath(val expandedNodes: Int) : PathResult()
    data class BudgetExceeded(val maxExpansions: Int) : PathResult()
}

data class EntityAnchor(
    val id: String,
    val worldX: Double,
    val worldZ: Double,
    val tier: RenderTier,
    val kind: String
)

data class BoardingVolumeResult(
    val insideBoardingZone: Boolean,
    val platformGapMeters: Double,
    val nearestDoorBayIndex: Int
)

/**
 * Pure-Kotlin authoritative spatial query layer over [WorldBlueprint] + optional [SpatialDeceptionHook].
 * Ready for future AI/Stalker/Audio consumers without modifying StalkerEntity.kt.
 */
class WorldQueryService(
    val blueprint: WorldBlueprint,
    private val deceptionHook: SpatialDeceptionHook? = null
) {
    fun regionAt(cx: Int, cz: Int): RegionDefinition = blueprint.regionForChunk(cx, cz)
    fun subMoodAt(cx: Int, cz: Int): SubMoodBiome = blueprint.regionForChunk(cx, cz).subMood
    fun geologyAt(cx: Int, cz: Int, tier: RenderTier): GeologySample = blueprint.geologyAt(cx, cz, tier.nominalDepthM)
    fun eraAt(cx: Int, cz: Int): List<EraTag> = blueprint.regionForChunk(cx, cz).eraStack
    fun landmarkAt(tier: RenderTier, cx: Int, cz: Int): LandmarkFootprint? = blueprint.landmarkAt(tier, cx, cz)
    fun corridorProfileAt(cx: Int, cz: Int): String = blueprint.regionForChunk(cx, cz).corridorProfileId

    fun isWalkable(
        tier: RenderTier,
        cx: Int,
        cz: Int,
        gx: Int,
        gz: Int,
        closedDoorKeys: Set<String> = emptySet(),
        unlockedBarrierFlags: Set<String> = emptySet()
    ): Boolean {
        if (cx !in FixedQ16.CX_MIN..FixedQ16.CX_MAX || cz !in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) return false
        if (gx !in 0..3 || gz !in 0..3) return false
        val key = "${cx}_${cz}_${gx}_$gz"
        if (key in closedDoorKeys) return false
        if (deceptionHook?.isPhantomBlocked(tier, cx, cz, gx, gz) == true) return false
        val cell = blueprint.reservations.getCell(tier, cx, cz, gx, gz)
        if (cell.hasBarrier && cell.barrierIndex in 1..blueprint.barriers.size) {
            val barrier = blueprint.barriers[cell.barrierIndex - 1]
            if (barrier.stateFlag !in unlockedBarrierFlags) return false
        }
        return true
    }

    /**
     * Exact integer Bresenham line-of-sight across 16 m grid cells within the same tier.
     */
    fun lineOfSightClear(
        from: GridCellCoord,
        to: GridCellCoord,
        closedDoorKeys: Set<String> = emptySet()
    ): Boolean {
        if (from.tier != to.tier) return false
        var x0 = from.globalX()
        var z0 = from.globalZ()
        val x1 = to.globalX()
        val z1 = to.globalZ()
        val dx = kotlin.math.abs(x1 - x0)
        val dz = kotlin.math.abs(z1 - z0)
        val sx = if (x0 < x1) 1 else -1
        val sz = if (z0 < z1) 1 else -1
        var err = dx - dz
        while (true) {
            val cx = FixedQ16.CX_MIN + x0 / 4
            val cz = FixedQ16.CZ_MIN + z0 / 4
            val gx = x0 % 4
            val gz = z0 % 4
            if (!isWalkable(from.tier, cx, cz, gx, gz, closedDoorKeys)) return false
            if (x0 == x1 && z0 == z1) return true
            val e2 = 2 * err
            if (e2 > -dz) { err -= dz; x0 += sx }
            if (e2 < dx) { err += dx; z0 += sz }
        }
    }

    /**
     * Bounded-cost acoustic propagation returning cumulative integer attenuation cost (lower = louder).
     * Opening a door removes its wall/door penalty, measurably reducing attenuation.
     */
    fun sampleNoiseAttenuation(
        source: GridCellCoord,
        listener: GridCellCoord,
        closedDoorKeys: Set<String> = emptySet(),
        maxBudgetCost: Int = 120
    ): Int {
        if (source.tier != listener.tier) return maxBudgetCost
        val startIdx = source.flatCellIndex()
        val goalIdx = listener.flatCellIndex()
        if (startIdx == goalIdx) return 0

        data class Node(val gx: Int, val gz: Int, val cost: Int)
        val pq = PriorityQueue<Node>(compareBy<Node> { it.cost }.thenBy { it.gz * 256 + it.gx })
        val dist = LinkedHashMap<Int, Int>()
        pq.add(Node(source.globalX(), source.globalZ(), 0))
        dist[startIdx] = 0

        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            val cIdx = cur.gz * 256 + cur.gx
            if (cIdx == goalIdx) return cur.cost
            if (cur.cost > (dist[cIdx] ?: Int.MAX_VALUE)) continue
            if (cur.cost >= maxBudgetCost) continue
            for (d in dirs) {
                val nx = cur.gx + d[0]
                val nz = cur.gz + d[1]
                if (nx !in 0..255 || nz !in 0..255) continue
                val nIdx = nz * 256 + nx
                val cx = FixedQ16.CX_MIN + nx / 4
                val cz = FixedQ16.CZ_MIN + nz / 4
                val lx = nx % 4
                val lz = nz % 4
                val key = "${cx}_${cz}_${lx}_$lz"
                val geo = geologyAt(cx, cz, source.tier)
                val stepCost = when {
                    key in closedDoorKeys -> 18 // closed steel blast door attenuates heavily
                    geo.hasStandingWater -> 6   // water dampens low footsteps slightly differently
                    blueprint.landmarkAt(source.tier, cx, cz) != null -> 3 // open chamber echoes farther
                    else -> 4
                }
                val nextCost = cur.cost + stepCost
                if (nextCost <= maxBudgetCost && nextCost < (dist[nIdx] ?: Int.MAX_VALUE)) {
                    dist[nIdx] = nextCost
                    pq.add(Node(nx, nz, nextCost))
                }
            }
        }
        return maxBudgetCost
    }

    /**
     * Deterministic A* on the 16 m cell grid with integer Manhattan heuristic, tie-break by cell index,
     * and hard expansion cap so long routes fail cleanly instead of stalling.
     */
    fun findPathAStar(
        start: GridCellCoord,
        goal: GridCellCoord,
        closedDoorKeys: Set<String> = emptySet(),
        unlockedBarrierFlags: Set<String> = emptySet(),
        maxExpansions: Int = 2_048,
        windowMarginCells: Int = 24
    ): PathResult {
        if (start.tier != goal.tier) return PathResult.NoPath(0)
        if (!isWalkable(goal.tier, goal.cx, goal.cz, goal.gx, goal.gz, closedDoorKeys, unlockedBarrierFlags)) {
            return PathResult.NoPath(0)
        }
        val minGx = maxOf(0, minOf(start.globalX(), goal.globalX()) - windowMarginCells)
        val maxGx = minOf(255, maxOf(start.globalX(), goal.globalX()) + windowMarginCells)
        val minGz = maxOf(0, minOf(start.globalZ(), goal.globalZ()) - windowMarginCells)
        val maxGz = minOf(255, maxOf(start.globalZ(), goal.globalZ()) + windowMarginCells)

        val goalX = goal.globalX()
        val goalZ = goal.globalZ()
        fun heuristic(x: Int, z: Int): Int = kotlin.math.abs(goalX - x) + kotlin.math.abs(goalZ - z)

        data class HeapItem(val x: Int, val z: Int, val g: Int, val f: Int)
        val pq = PriorityQueue<HeapItem>(compareBy<HeapItem> { it.f }.thenBy { it.z * 256 + it.x })
        val gScore = LinkedHashMap<Int, Int>()
        val parent = LinkedHashMap<Int, Int>()
        val startIdx = start.flatCellIndex()
        val goalIdx = goal.flatCellIndex()

        gScore[startIdx] = 0
        pq.add(HeapItem(start.globalX(), start.globalZ(), 0, heuristic(start.globalX(), start.globalZ())))
        var expanded = 0
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            val cIdx = cur.z * 256 + cur.x
            if (cur.g > (gScore[cIdx] ?: Int.MAX_VALUE)) continue
            expanded++
            if (cIdx == goalIdx) {
                val path = ArrayList<GridCellCoord>()
                var idx: Int? = cIdx
                while (idx != null) {
                    val gz = idx / 256
                    val gx = idx % 256
                    path.add(GridCellCoord(start.tier, FixedQ16.CX_MIN + gx / 4, FixedQ16.CZ_MIN + gz / 4, gx % 4, gz % 4))
                    idx = parent[idx]
                }
                path.reverse()
                return PathResult.Found(path, cur.g, expanded)
            }
            if (expanded >= maxExpansions) return PathResult.BudgetExceeded(maxExpansions)

            for (d in dirs) {
                val nx = cur.x + d[0]
                val nz = cur.z + d[1]
                if (nx !in minGx..maxGx || nz !in minGz..maxGz) continue
                val cx = FixedQ16.CX_MIN + nx / 4
                val cz = FixedQ16.CZ_MIN + nz / 4
                val lx = nx % 4
                val lz = nz % 4
                if (!isWalkable(start.tier, cx, cz, lx, lz, closedDoorKeys, unlockedBarrierFlags)) continue
                val nIdx = nz * 256 + nx
                val tentG = cur.g + 1
                if (tentG < (gScore[nIdx] ?: Int.MAX_VALUE)) {
                    gScore[nIdx] = tentG
                    parent[nIdx] = cIdx
                    pq.add(HeapItem(nx, nz, tentG, tentG + heuristic(nx, nz)))
                }
            }
        }
        return PathResult.NoPath(expanded)
    }

    /**
     * Hierarchical route plan: first resolves macro station-to-station path on RouteGraph.
     */
    fun planMacroRoute(fromNodeId: String, toNodeId: String, allowRestricted: Boolean = false): List<String>? =
        RouteGraph.findRoutePath(fromNodeId, toNodeId, allowRestricted)

    fun nearestSafeZone(worldX: Double, worldZ: Double): String {
        val wx = Math.round(worldX * 1000.0)
        val wz = Math.round(worldZ * 1000.0)
        return RouteGraph.majorStations.minWith(
            compareBy<com.example.world.blueprint.RailwayNode> {
                val dx = Math.round(it.worldX * 1000.0) - wx
                val dz = Math.round(it.worldZ * 1000.0) - wz
                dx * dx + dz * dz
            }.thenBy { it.id }
        ).id
    }

    fun activeEntityAnchors(tier: RenderTier): List<EntityAnchor> {
        val anchors = ArrayList<EntityAnchor>()
        for (st in RouteGraph.majorStations) {
            if (st.tier == tier) anchors.add(EntityAnchor(st.id, st.worldX, st.worldZ, tier, "MAJOR_STATION"))
        }
        for (b in RouteGraph.barriers) {
            if (tier == RenderTier.T1) anchors.add(EntityAnchor(b.id, b.worldX, b.worldZ, tier, "BARRIER"))
        }
        return anchors
    }

    fun boardingVolumeCheck(worldX: Double, worldZ: Double, trainOriginZ: Double = 0.0): BoardingVolumeResult {
        val relZ = worldZ - trainOriginZ
        val inPlatformStrip = worldX in -2.05..-1.40
        val bayIdx = DOORWAY_BAYS_Z.indexOfFirst { (zMin, zMax) -> relZ in (zMin - 0.10)..(zMax + 0.10) }
        val dockedEastMaxX = com.example.world.MetroTrainGeometrySpec.ORIGIN_X +
            com.example.world.MetroTrainGeometrySpec.HALF_WIDTH_X
        return BoardingVolumeResult(
            insideBoardingZone = inPlatformStrip && bayIdx >= 0,
            platformGapMeters = com.example.world.MetroTrainGeometrySpec.PLATFORM_OVERHANG_INNER_X - dockedEastMaxX,
            nearestDoorBayIndex = bayIdx
        )
    }

    /**
     * Canonical deterministic digest of queries over a sample grid for deception rollback equality tests.
     */
    fun stateDigestForTest(): String {
        val sb = StringBuilder(2048)
        for (cz in -4..4) {
            for (cx in -4..4) {
                for (gz in 0..3) {
                    for (gx in 0..3) {
                        sb.append(if (isWalkable(RenderTier.T1, cx, cz, gx, gz)) '1' else '0')
                    }
                }
                sb.append('|').append(deceptionHook?.signageOverrideAt(RenderTier.T1, cx, cz) ?: "")
                sb.append('|').append(deceptionHook?.lampDimFactorAt(RenderTier.T1, cx, cz) ?: 0)
                sb.append('\n')
            }
        }
        return WorldBlueprintGenerator.sha256Hex(sb.toString())
    }

    companion object {
        val DOORWAY_BAYS_Z: List<Pair<Double, Double>> =
            com.example.world.MetroTrainGeometrySpec.DOORWAY_BAYS_Z
    }
}
