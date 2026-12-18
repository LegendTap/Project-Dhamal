package com.example.world

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min

/**
 * Pure-Kotlin deterministic procedural topology generator for PROJECT: UNKNOWN.
 * Zero Android or Filament imports so host/JVM unit tests and future servers share identical layouts.
 */
data class ChunkCoord(val cx: Int, val cz: Int)

enum class EdgeAxis {
    NORTH_SOUTH,
    EAST_WEST
}

enum class DistrictType(val id: String, val hudLabel: String) {
    ABANDONED_METRO("ABANDONED_METRO", "ABANDONED METRO"),
    FLOODED_MAINTENANCE("FLOODED_MAINTENANCE", "FLOODED MAINT."),
    DEEP_BUNKER("DEEP_BUNKER", "DEEP BUNKER")
}

enum class CellArchetype {
    CORRIDOR,
    CHAMBER_2X2,
    MAINTENANCE_ALCOVE,
    STAIRWELL_STUB
}

enum class PropType {
    BENCH,
    CEILING_SIGN,
    BREAKER_CABINET,
    BARRICADE_CRATE
}

enum class CardinalSide(val dx: Int, val dz: Int, val yawRad: Float) {
    NORTH(0, -1, 0f),
    SOUTH(0, 1, PI.toFloat()),
    WEST(-1, 0, (PI * 0.5).toFloat()),
    EAST(1, 0, (-PI * 0.5).toFloat())
}

data class CanonicalSharedEdgeKey(
    val worldSeed: Long,
    val axis: EdgeAxis,
    val canonicalX: Int,
    val canonicalZ: Int,
    val slotIndex: Int
)

data class EdgePortalState(
    val isOpen: Boolean,
    val isPinned: Boolean,
    val exclusionBlocked: Boolean
)

data class TunnelCellLayout(
    val gx: Int,
    val gz: Int,
    val localCenterX: Double,
    val localCenterZ: Double,
    val worldCenterX: Double,
    val worldCenterZ: Double,
    val isExcluded: Boolean,
    val isActive: Boolean,
    val isSpine: Boolean,
    val openN: Boolean,
    val openS: Boolean,
    val openW: Boolean,
    val openE: Boolean,
    val archetype: CellArchetype = CellArchetype.CORRIDOR,
    val alcoveSide: CardinalSide? = null
)

data class Chamber2x2Spec(
    val baseGx: Int,
    val baseGz: Int,
    val localCenterX: Double,
    val localCenterZ: Double,
    val worldCenterX: Double,
    val worldCenterZ: Double,
    val district: DistrictType
)

data class LockedDoorPlacement(
    val doorId: String,
    val cx: Int,
    val cz: Int,
    val gx: Int,
    val gz: Int,
    val axis: EdgeAxis,
    val localX: Double,
    val localZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val isLocked: Boolean = true
)

data class StairwellStubAnchor(
    val connectorId: String,
    val cx: Int,
    val cz: Int,
    val gx: Int,
    val gz: Int,
    val side: CardinalSide,
    val localCellX: Double,
    val localCellZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val targetSubLevel: Int,
    val district: DistrictType
)

data class ChunkPropPlacement(
    val entityKey: String,
    val type: PropType,
    val localX: Double,
    val localY: Double,
    val localZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val district: DistrictType,
    val hasCollider: Boolean
)

data class ChunkLayout(
    val coord: ChunkCoord,
    val worldSeed: Long,
    val district: DistrictType,
    val chunkOriginX: Double,
    val chunkOriginZ: Double,
    val northPortals: BooleanArray,
    val southPortals: BooleanArray,
    val westPortals: BooleanArray,
    val eastPortals: BooleanArray,
    val cells: Array<Array<TunnelCellLayout>>,
    val chamber2x2: Chamber2x2Spec?,
    val lockedDoors: List<LockedDoorPlacement>,
    val stairwellStubs: List<StairwellStubAnchor>,
    val props: List<ChunkPropPlacement>,
    val lightFixtureAnchors: List<Triple<Double, Double, Double>>,
    val allRequiredPortalsReachable: Boolean
) {
    fun getCell(gx: Int, gz: Int): TunnelCellLayout = cells[gx][gz]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkLayout) return false
        return coord == other.coord &&
            worldSeed == other.worldSeed &&
            district == other.district &&
            northPortals.contentEquals(other.northPortals) &&
            southPortals.contentEquals(other.southPortals) &&
            westPortals.contentEquals(other.westPortals) &&
            eastPortals.contentEquals(other.eastPortals) &&
            chamber2x2 == other.chamber2x2 &&
            lockedDoors == other.lockedDoors &&
            stairwellStubs == other.stairwellStubs &&
            props == other.props &&
            allRequiredPortalsReachable == other.allRequiredPortalsReachable &&
            cellsEqual(other.cells)
    }

    private fun cellsEqual(otherCells: Array<Array<TunnelCellLayout>>): Boolean {
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                if (cells[gx][gz] != otherCells[gx][gz]) return false
            }
        }
        return true
    }

    override fun hashCode(): Int {
        var result = coord.hashCode()
        result = 31 * result + worldSeed.hashCode()
        result = 31 * result + district.hashCode()
        result = 31 * result + northPortals.contentHashCode()
        result = 31 * result + southPortals.contentHashCode()
        result = 31 * result + westPortals.contentHashCode()
        result = 31 * result + eastPortals.contentHashCode()
        result = 31 * result + (chamber2x2?.hashCode() ?: 0)
        result = 31 * result + lockedDoors.hashCode()
        result = 31 * result + stairwellStubs.hashCode()
        result = 31 * result + props.hashCode()
        return result
    }
}

data class TopologyAuditReport(
    val seedsTested: Int,
    val edgeMismatches: Int,
    val stationWallIntrusions: Int,
    val eastPortalConnected: Boolean,
    val northPortalConnected: Boolean,
    val orderInvariant: Boolean,
    val allPortalsReachable: Boolean
) {
    val isHealthy: Boolean
        get() = edgeMismatches == 0 &&
            stationWallIntrusions == 0 &&
            eastPortalConnected &&
            northPortalConnected &&
            orderInvariant &&
            allPortalsReachable

    fun toHudLine(): String = if (isHealthy) {
        "EDGE OK | MM=0 INTR=0 E+N=OK"
    } else {
        "EDGE ERR | MM=$edgeMismatches INTR=$stationWallIntrusions E=$eastPortalConnected N=$northPortalConnected"
    }
}

object ChunkLayoutGenerator {
    const val CHUNK_SIZE = 64.0
    const val GRID_DIM = 4
    const val CELL_SIZE = CHUNK_SIZE / GRID_DIM // 16.0 m
    const val CORRIDOR_HALF_WIDTH = 2.2
    const val CORRIDOR_HEIGHT = 3.6
    const val CHAMBER_HALF_SPAN = 11.0
    const val CHAMBER_HEIGHT = 5.2
    const val TUNNEL_ORIGIN_X = 42.5
    const val TUNNEL_ORIGIN_Z = -40.0

    const val SPINE_COL = 0
    const val SPINE_ROW = 2
    const val SIDE_OPEN_PROBABILITY = 0.45
    const val CHAMBER_2X2_PROBABILITY = 0.21
    const val STAIRWELL_PROBABILITY = 0.28
    const val ALCOVE_PROBABILITY = 0.34
    const val LOCKED_DOOR_PROBABILITY = 0.40

    // Fixed Central Metro Station & Track-Cave Exclusion Bounds
    const val STATION_MIN_X = -1.5
    const val STATION_MAX_X = 42.5
    const val STATION_MIN_Z = -36.0
    const val STATION_MAX_Z = 36.0

    const val TRACK_CAVE_MIN_X = -12.5
    const val TRACK_CAVE_MAX_X = -1.5
    const val TRACK_CAVE_MIN_Z = -76.0
    const val TRACK_CAVE_MAX_Z = 76.0

    // Wrapped North Portal Connector (x = 20.0, z = -36.0 -> (20.0, -48.0) -> (42.5, -48.0))
    const val NORTH_ANNEX_MIN_X = 17.0
    const val NORTH_ANNEX_MAX_X = 42.5
    const val NORTH_ANNEX_MIN_Z = -51.0
    const val NORTH_ANNEX_MAX_Z = -36.0

    private const val SALT_AXIS = -6089460952390302553L
    private const val SALT_X = -3210153820124658367L
    private const val SALT_Z = 5690830192837461529L
    private const val SALT_SLOT = 812394810293847125L
    private const val SALT_CELL = -498123049812304917L
    private const val SALT_DISTRICT_X = -2198374651928374651L
    private const val SALT_DISTRICT_Z = 4455667788990011223L
    private const val SALT_DISTRICT_TYPE = -7711223344556677889L
    private const val SALT_CHAMBER = 1928374655647382911L
    private const val SALT_DOOR = -6677889900112233445L
    private const val SALT_ARCHETYPE = 3344556677889900113L
    private const val SALT_PROP = -5544332211009988777L

    private const val MACRO_REGION_SPAN_CHUNKS = 3

    /**
     * Deterministic 64-bit SplitMix64 mixing hash. Never uses Object.hashCode() or runtime Random state.
     */
    fun splitMix64(zIn: Long): Long {
        var z = zIn + -7046029254386353131L
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    private fun hashToUnitDouble(hash: Long): Double {
        val mantissa = (hash ushr 11) and ((1L shl 53) - 1L)
        return mantissa.toDouble() / (1L shl 53).toDouble()
    }

    fun mixTuple(a: Long, b: Long, c: Long, d: Long, e: Long): Long {
        var h = splitMix64(a)
        h = splitMix64(h xor (b * SALT_AXIS))
        h = splitMix64(h xor (c * SALT_X))
        h = splitMix64(h xor (d * SALT_Z))
        h = splitMix64(h xor (e * SALT_SLOT))
        return h
    }

    fun chunkOriginX(cx: Int): Double = TUNNEL_ORIGIN_X + cx.toDouble() * CHUNK_SIZE
    fun chunkOriginZ(cz: Int): Double = TUNNEL_ORIGIN_Z + cz.toDouble() * CHUNK_SIZE

    fun chunkCoordForWorldPos(worldX: Double, worldZ: Double): ChunkCoord {
        val cx = floor((worldX - TUNNEL_ORIGIN_X) / CHUNK_SIZE).toInt()
        val cz = floor((worldZ - TUNNEL_ORIGIN_Z) / CHUNK_SIZE).toInt()
        return ChunkCoord(cx, cz)
    }

    /**
     * Cohesive seeded macro-district assignment via 3x3-chunk lattice Voronoi regions.
     * Central Metro Station and immediately adjacent portal chunks (0, 0) & (0, -1) are pinned
     * to ABANDONED_METRO so East (0, 2) and North (0, 3) exits always begin in the Metro network.
     */
    fun getDistrictForChunk(worldSeed: Long, cx: Int, cz: Int): DistrictType {
        if (cx in -1..0 && cz in -1..1) {
            return DistrictType.ABANDONED_METRO
        }

        val macroX = Math.floorDiv(cx, MACRO_REGION_SPAN_CHUNKS)
        val macroZ = Math.floorDiv(cz, MACRO_REGION_SPAN_CHUNKS)
        val sampleX = cx.toDouble() + 0.5
        val sampleZ = cz.toDouble() + 0.5

        var bestDistSq = Double.POSITIVE_INFINITY
        var bestDistrict = DistrictType.ABANDONED_METRO

        for (dx in -1..1) {
            for (dz in -1..1) {
                val mx = macroX + dx
                val mz = macroZ + dz
                val hx = hashToUnitDouble(mixTuple(worldSeed, SALT_DISTRICT_X, mx.toLong(), mz.toLong(), 1L))
                val hz = hashToUnitDouble(mixTuple(worldSeed, SALT_DISTRICT_Z, mx.toLong(), mz.toLong(), 2L))
                val siteX = (mx + 0.15 + hx * 0.70) * MACRO_REGION_SPAN_CHUNKS.toDouble()
                val siteZ = (mz + 0.15 + hz * 0.70) * MACRO_REGION_SPAN_CHUNKS.toDouble()

                val ddx = sampleX - siteX
                val ddz = sampleZ - siteZ
                val dSq = ddx * ddx + ddz * ddz

                val siteDistrict = if (mx == 0 && mz in -1..0) {
                    DistrictType.ABANDONED_METRO
                } else {
                    val roll = hashToUnitDouble(mixTuple(worldSeed, SALT_DISTRICT_TYPE, mx.toLong(), mz.toLong(), 3L))
                    val radialChunks = kotlin.math.hypot(siteX, siteZ)
                    when {
                        radialChunks < 2.2 -> DistrictType.ABANDONED_METRO
                        radialChunks < 5.0 -> when {
                            roll < 0.36 -> DistrictType.ABANDONED_METRO
                            roll < 0.72 -> DistrictType.FLOODED_MAINTENANCE
                            else -> DistrictType.DEEP_BUNKER
                        }
                        else -> when {
                            roll < 0.28 -> DistrictType.ABANDONED_METRO
                            roll < 0.62 -> DistrictType.FLOODED_MAINTENANCE
                            else -> DistrictType.DEEP_BUNKER
                        }
                    }
                }

                if (dSq < bestDistSq) {
                    bestDistSq = dSq
                    bestDistrict = siteDistrict
                }
            }
        }
        return bestDistrict
    }

    fun isCellExcluded(cx: Int, cz: Int, gx: Int, gz: Int): Boolean {
        val cellMinX = chunkOriginX(cx) + gx * CELL_SIZE
        val cellMaxX = cellMinX + CELL_SIZE
        val cellMinZ = chunkOriginZ(cz) + gz * CELL_SIZE
        val cellMaxZ = cellMinZ + CELL_SIZE

        if (overlapsOpen(cellMinX, cellMaxX, cellMinZ, cellMaxZ, STATION_MIN_X, STATION_MAX_X, STATION_MIN_Z, STATION_MAX_Z)) {
            return true
        }
        if (overlapsOpen(cellMinX, cellMaxX, cellMinZ, cellMaxZ, TRACK_CAVE_MIN_X, TRACK_CAVE_MAX_X, TRACK_CAVE_MIN_Z, TRACK_CAVE_MAX_Z)) {
            return true
        }
        if (overlapsOpen(cellMinX, cellMaxX, cellMinZ, cellMaxZ, NORTH_ANNEX_MIN_X, NORTH_ANNEX_MAX_X, NORTH_ANNEX_MIN_Z, NORTH_ANNEX_MAX_Z)) {
            return true
        }
        return false
    }

    private fun overlapsOpen(
        ax0: Double, ax1: Double, az0: Double, az1: Double,
        bx0: Double, bx1: Double, bz0: Double, bz1: Double
    ): Boolean = ax1 > bx0 && ax0 < bx1 && az1 > bz0 && az0 < bz1

    fun canonicalKeyForEastWest(cxA: Int, cxB: Int, cz: Int, slotIndex: Int): CanonicalSharedEdgeKey {
        val minX = min(cxA, cxB)
        return CanonicalSharedEdgeKey(0L, EdgeAxis.EAST_WEST, minX, cz, slotIndex)
    }

    fun canonicalKeyForNorthSouth(cx: Int, czA: Int, czB: Int, slotIndex: Int): CanonicalSharedEdgeKey {
        val minZ = min(czA, czB)
        return CanonicalSharedEdgeKey(0L, EdgeAxis.NORTH_SOUTH, cx, minZ, slotIndex)
    }

    fun isPinnedStationPortalEdge(axis: EdgeAxis, canonicalX: Int, canonicalZ: Int, slotIndex: Int): Boolean {
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == 0 && slotIndex == 2) {
            return true
        }
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == -1 && slotIndex == 3) {
            return true
        }
        return false
    }

    private fun isStationEntryCell(cx: Int, cz: Int, gx: Int, gz: Int): Boolean =
        (cx == 0 && cz == 0 && gx == 0 && gz == 2) ||
            (cx == 0 && cz == -1 && gx == 0 && gz == 3)

    /**
     * Canonical shared-edge resolver. Both neighboring chunks independently derive the exact same
     * EdgePortalState regardless of generation order, streaming direction, or negative coordinates.
     * Stage 1 canonical edge agreement remains strictly invariant here.
     */
    fun getSharedEdgePortal(
        worldSeed: Long,
        axis: EdgeAxis,
        canonicalX: Int,
        canonicalZ: Int,
        slotIndex: Int
    ): EdgePortalState {
        require(slotIndex in 0 until GRID_DIM) { "slotIndex out of bounds: $slotIndex" }

        if (isPinnedStationPortalEdge(axis, canonicalX, canonicalZ, slotIndex)) {
            return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
        }

        val sideAExcluded: Boolean
        val sideBExcluded: Boolean
        when (axis) {
            EdgeAxis.EAST_WEST -> {
                sideAExcluded = isCellExcluded(canonicalX, canonicalZ, GRID_DIM - 1, slotIndex)
                sideBExcluded = isCellExcluded(canonicalX + 1, canonicalZ, 0, slotIndex)
            }
            EdgeAxis.NORTH_SOUTH -> {
                sideAExcluded = isCellExcluded(canonicalX, canonicalZ, slotIndex, GRID_DIM - 1)
                sideBExcluded = isCellExcluded(canonicalX, canonicalZ + 1, slotIndex, 0)
            }
        }

        if (sideAExcluded || sideBExcluded) {
            return EdgePortalState(isOpen = false, isPinned = true, exclusionBlocked = true)
        }

        val isSpineEdge = when (axis) {
            EdgeAxis.EAST_WEST -> slotIndex == SPINE_ROW
            EdgeAxis.NORTH_SOUTH -> slotIndex == SPINE_COL
        }
        if (isSpineEdge) {
            return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
        }

        val hash = mixTuple(
            worldSeed,
            axis.ordinal.toLong() + 1L,
            canonicalX.toLong(),
            canonicalZ.toLong(),
            slotIndex.toLong()
        )
        val isOpen = hashToUnitDouble(hash) < SIDE_OPEN_PROBABILITY
        return EdgePortalState(isOpen = isOpen, isPinned = false, exclusionBlocked = false)
    }

    fun generateChunkLayout(coord: ChunkCoord, worldSeed: Long): ChunkLayout {
        val cx = coord.cx
        val cz = coord.cz
        val originX = chunkOriginX(cx)
        val originZ = chunkOriginZ(cz)
        val district = getDistrictForChunk(worldSeed, cx, cz)

        // 1. Resolve all 16 boundary portals exclusively via canonical shared-edge resolver
        val northPortals = BooleanArray(GRID_DIM) { gx ->
            getSharedEdgePortal(worldSeed, EdgeAxis.NORTH_SOUTH, cx, cz - 1, gx).isOpen
        }
        val southPortals = BooleanArray(GRID_DIM) { gx ->
            getSharedEdgePortal(worldSeed, EdgeAxis.NORTH_SOUTH, cx, cz, gx).isOpen
        }
        val westPortals = BooleanArray(GRID_DIM) { gz ->
            getSharedEdgePortal(worldSeed, EdgeAxis.EAST_WEST, cx - 1, cz, gz).isOpen
        }
        val eastPortals = BooleanArray(GRID_DIM) { gz ->
            getSharedEdgePortal(worldSeed, EdgeAxis.EAST_WEST, cx, cz, gz).isOpen
        }

        // 2. Excluded, spine, required-anchor, and seeded active cells
        val excluded = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz -> isCellExcluded(cx, cz, gx, gz) }
        }
        val isSpine = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz -> !excluded[gx][gz] && (gx == SPINE_COL || gz == SPINE_ROW) }
        }
        val requiredAnchor = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz ->
                if (excluded[gx][gz]) {
                    false
                } else {
                    isSpine[gx][gz] ||
                        (gz == 0 && northPortals[gx]) ||
                        (gz == GRID_DIM - 1 && southPortals[gx]) ||
                        (gx == 0 && westPortals[gz]) ||
                        (gx == GRID_DIM - 1 && eastPortals[gz])
                }
            }
        }
        val active = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz ->
                if (excluded[gx][gz]) {
                    false
                } else if (requiredAnchor[gx][gz]) {
                    true
                } else {
                    val h = mixTuple(worldSeed, SALT_CELL, cx.toLong(), cz.toLong(), (gx * GRID_DIM + gz).toLong())
                    hashToUnitDouble(h) < SIDE_OPEN_PROBABILITY
                }
            }
        }

        val linkH = Array(GRID_DIM - 1) { BooleanArray(GRID_DIM) }
        val linkV = Array(GRID_DIM) { BooleanArray(GRID_DIM - 1) }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (!active[gx][gz]) continue
                if (gx < GRID_DIM - 1 && active[gx + 1][gz]) linkH[gx][gz] = true
                if (gz < GRID_DIM - 1 && active[gx][gz + 1]) linkV[gx][gz] = true
            }
        }

        // 3. Optional CHAMBER_2X2 carve-out (~21% of eligible chunks, strictly inside non-excluded cells)
        val chamberSpec = maybeSelectChamber2x2(
            cx = cx,
            cz = cz,
            worldSeed = worldSeed,
            district = district,
            originX = originX,
            originZ = originZ,
            excluded = excluded,
            active = active,
            linkH = linkH,
            linkV = linkV
        )

        val isInChamber = { gx: Int, gz: Int ->
            chamberSpec != null &&
                gx in chamberSpec.baseGx..(chamberSpec.baseGx + 1) &&
                gz in chamberSpec.baseGz..(chamberSpec.baseGz + 1)
        }

        // 4. Deterministic BFS reachability repair across non-excluded cells
        val root = findPrimaryRoot(active, requiredAnchor)
        var allRequiredReachable = true

        if (root != null) {
            repairConnectivity(root, active, requiredAnchor, excluded, linkH, linkV)

            val reachableFromRoot = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (requiredAnchor[gx][gz] && !reachableFromRoot[gx][gz]) {
                        val localConnected = bfsReachable(gx, gz, active, linkH, linkV)
                        var compCount = 0
                        for (ax in 0 until GRID_DIM) {
                            for (az in 0 until GRID_DIM) {
                                if (localConnected[ax][az]) compCount++
                            }
                        }
                        if (compCount < 2) {
                            val linked = connectSingleCellToNonExcludedNeighbor(gx, gz, active, excluded, linkH, linkV)
                            if (!linked) {
                                allRequiredReachable = false
                            }
                        }
                    }
                }
            }

            val finalReachable = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (active[gx][gz] && !requiredAnchor[gx][gz] && !isInChamber(gx, gz) && !finalReachable[gx][gz]) {
                        active[gx][gz] = false
                        if (gx > 0) linkH[gx - 1][gz] = false
                        if (gx < GRID_DIM - 1) linkH[gx][gz] = false
                        if (gz > 0) linkV[gx][gz - 1] = false
                        if (gz < GRID_DIM - 1) linkV[gx][gz] = false
                    }
                }
            }
        }

        // 5. Place optional LOCKED_BLAST_DOORs only on redundant non-spine internal edges so unlocked BFS remains intact
        val lockedDoors = selectLockedDoors(
            cx = cx,
            cz = cz,
            worldSeed = worldSeed,
            originX = originX,
            originZ = originZ,
            active = active,
            isSpine = isSpine,
            requiredAnchor = requiredAnchor,
            isInChamber = isInChamber,
            linkH = linkH,
            linkV = linkV
        )

        // 6. Determine cell archetypes (CHAMBER_2X2, STAIRWELL_STUB, MAINTENANCE_ALCOVE, CORRIDOR)
        val archetypes = Array(GRID_DIM) { Array(GRID_DIM) { CellArchetype.CORRIDOR } }
        val alcoveSides = Array(GRID_DIM) { arrayOfNulls<CardinalSide>(GRID_DIM) }

        if (chamberSpec != null) {
            for (gx in chamberSpec.baseGx..chamberSpec.baseGx + 1) {
                for (gz in chamberSpec.baseGz..chamberSpec.baseGz + 1) {
                    archetypes[gx][gz] = CellArchetype.CHAMBER_2X2
                }
            }
        }

        val closedSidesGrid = Array(GRID_DIM) { gx ->
            Array<List<CardinalSide>>(GRID_DIM) { gz ->
                if (!active[gx][gz] || excluded[gx][gz]) {
                    emptyList()
                } else {
                    val oN = if (gz == 0) northPortals[gx] else linkV[gx][gz - 1]
                    val oS = if (gz == GRID_DIM - 1) southPortals[gx] else linkV[gx][gz]
                    val oW = if (gx == 0) westPortals[gz] else linkH[gx - 1][gz]
                    val oE = if (gx == GRID_DIM - 1) eastPortals[gz] else linkH[gx][gz]
                    buildList(4) {
                        if (!oN) add(CardinalSide.NORTH)
                        if (!oS) add(CardinalSide.SOUTH)
                        if (!oW) add(CardinalSide.WEST)
                        if (!oE) add(CardinalSide.EAST)
                    }
                }
            }
        }

        val stairwellStubs = ArrayList<StairwellStubAnchor>(1)
        val stairRoll = hashToUnitDouble(mixTuple(worldSeed, SALT_ARCHETYPE, cx.toLong(), cz.toLong(), 101L))
        if (stairRoll < STAIRWELL_PROBABILITY) {
            val candidates = ArrayList<Triple<Int, Int, CardinalSide>>()
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (!active[gx][gz] || excluded[gx][gz] || isInChamber(gx, gz) || isStationEntryCell(cx, cz, gx, gz)) {
                        continue
                    }
                    val closed = closedSidesGrid[gx][gz]
                    if (closed.isNotEmpty()) {
                        val pickIdx = (
                            (mixTuple(worldSeed, SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (gx * 17 + gz).toLong()) ushr 8) and 0x7FFF
                            ).toInt() % closed.size
                        candidates.add(Triple(gx, gz, closed[pickIdx]))
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                val chosenIdx = (
                    (mixTuple(worldSeed, SALT_ARCHETYPE, cx.toLong(), cz.toLong(), 777L) ushr 8) and 0x7FFF
                    ).toInt() % candidates.size
                val (sgx, sgz, side) = candidates[chosenIdx]
                archetypes[sgx][sgz] = CellArchetype.STAIRWELL_STUB
                alcoveSides[sgx][sgz] = side
                val localCellX = (sgx + 0.5) * CELL_SIZE
                val localCellZ = (sgz + 0.5) * CELL_SIZE
                stairwellStubs.add(
                    StairwellStubAnchor(
                        connectorId = "stair_${cx}_${cz}_${sgx}_${sgz}",
                        cx = cx,
                        cz = cz,
                        gx = sgx,
                        gz = sgz,
                        side = side,
                        localCellX = localCellX,
                        localCellZ = localCellZ,
                        worldX = originX + localCellX + side.dx * (CORRIDOR_HALF_WIDTH + 0.6),
                        worldY = 0.0,
                        worldZ = originZ + localCellZ + side.dz * (CORRIDOR_HALF_WIDTH + 0.6),
                        yawRad = side.yawRad,
                        targetSubLevel = -1,
                        district = district
                    )
                )
            }
        }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (!active[gx][gz] || excluded[gx][gz]) continue
                if (archetypes[gx][gz] != CellArchetype.CORRIDOR) continue
                if (isStationEntryCell(cx, cz, gx, gz)) continue
                val closed = closedSidesGrid[gx][gz]
                if (closed.isEmpty()) continue
                val roll = hashToUnitDouble(
                    mixTuple(worldSeed, SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (1000 + gx * GRID_DIM + gz).toLong())
                )
                val threshold = if (closed.size >= 3) ALCOVE_PROBABILITY * 1.65 else ALCOVE_PROBABILITY * 0.75
                if (roll < threshold) {
                    val sideIdx = (
                        (mixTuple(worldSeed, SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (2000 + gx * 8 + gz).toLong()) ushr 4) and 0x7FFF
                        ).toInt() % closed.size
                    archetypes[gx][gz] = CellArchetype.MAINTENANCE_ALCOVE
                    alcoveSides[gx][gz] = closed[sideIdx]
                }
            }
        }

        // 7. Build immutable cell structures, deterministic light anchors, and deterministic storytelling props
        val lightAnchors = ArrayList<Triple<Double, Double, Double>>(24)
        val props = ArrayList<ChunkPropPlacement>(24)

        val cells = Array(GRID_DIM) { gx ->
            Array(GRID_DIM) { gz ->
                val isCellExcluded = excluded[gx][gz]
                val isCellActive = active[gx][gz] && !isCellExcluded
                val localX = (gx + 0.5) * CELL_SIZE
                val localZ = (gz + 0.5) * CELL_SIZE
                val worldX = originX + localX
                val worldZ = originZ + localZ

                val openN = isCellActive && (if (gz == 0) northPortals[gx] else linkV[gx][gz - 1])
                val openS = isCellActive && (if (gz == GRID_DIM - 1) southPortals[gx] else linkV[gx][gz])
                val openW = isCellActive && (if (gx == 0) westPortals[gz] else linkH[gx - 1][gz])
                val openE = isCellActive && (if (gx == GRID_DIM - 1) eastPortals[gz] else linkH[gx][gz])
                val cellArch = archetypes[gx][gz]
                val cellAlcoveSide = alcoveSides[gx][gz]

                if (isCellActive) {
                    val lightY = if (cellArch == CellArchetype.CHAMBER_2X2) {
                        CHAMBER_HEIGHT - 0.55
                    } else {
                        CORRIDOR_HEIGHT - 0.45
                    }
                    lightAnchors.add(Triple(worldX, lightY, worldZ))
                    if (cellArch != CellArchetype.CHAMBER_2X2) {
                        val armOffset = (CELL_SIZE * 0.5 + CORRIDOR_HALF_WIDTH) * 0.5
                        if (openN) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ - armOffset))
                        if (openS) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ + armOffset))
                        if (openW) lightAnchors.add(Triple(worldX - armOffset, CORRIDOR_HEIGHT - 0.45, worldZ))
                        if (openE) lightAnchors.add(Triple(worldX + armOffset, CORRIDOR_HEIGHT - 0.45, worldZ))
                    } else if (chamberSpec != null) {
                        // Add a clean exterior stub anchor only for open boundary portals leaving the chamber
                        val stubMid = (CHAMBER_HALF_SPAN + CELL_SIZE) * 0.5 - (CHAMBER_HALF_SPAN - (CELL_SIZE * 0.5 - CORRIDOR_HALF_WIDTH)) * 0.0
                        val stubDistFromCell = CELL_SIZE * 0.5 - 2.5 // 5.5m from cell center (at outer 5m neck midpoint)
                        if (gz == chamberSpec.baseGz && openN) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ - stubDistFromCell))
                        if (gz == chamberSpec.baseGz + 1 && openS) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ + stubDistFromCell))
                        if (gx == chamberSpec.baseGx && openW) lightAnchors.add(Triple(worldX - stubDistFromCell, CORRIDOR_HEIGHT - 0.45, worldZ))
                        if (gx == chamberSpec.baseGx + 1 && openE) lightAnchors.add(Triple(worldX + stubDistFromCell, CORRIDOR_HEIGHT - 0.45, worldZ))
                    }

                    addCellProps(
                        cx = cx,
                        cz = cz,
                        gx = gx,
                        gz = gz,
                        originX = originX,
                        originZ = originZ,
                        localX = localX,
                        localZ = localZ,
                        openN = openN,
                        openS = openS,
                        openW = openW,
                        openE = openE,
                        archetype = cellArch,
                        alcoveSide = cellAlcoveSide,
                        district = district,
                        worldSeed = worldSeed,
                        outProps = props
                    )
                }

                TunnelCellLayout(
                    gx = gx,
                    gz = gz,
                    localCenterX = localX,
                    localCenterZ = localZ,
                    worldCenterX = worldX,
                    worldCenterZ = worldZ,
                    isExcluded = isCellExcluded,
                    isActive = isCellActive,
                    isSpine = isSpine[gx][gz],
                    openN = openN,
                    openS = openS,
                    openW = openW,
                    openE = openE,
                    archetype = cellArch,
                    alcoveSide = cellAlcoveSide
                )
            }
        }

        if (chamberSpec != null) {
            addChamberProps(
                cx = cx,
                cz = cz,
                chamber = chamberSpec,
                originX = originX,
                originZ = originZ,
                district = district,
                worldSeed = worldSeed,
                outProps = props
            )
        }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                val c = cells[gx][gz]
                if (!c.isActive) continue
                if (gx == 0 && westPortals[gz] && cx == 0 && (cz == 0 || cz == -1)) {
                    val internalLinks =
                        (gz > 0 && linkV[gx][gz - 1]) ||
                            (gz < GRID_DIM - 1 && linkV[gx][gz]) ||
                            (gx < GRID_DIM - 1 && linkH[gx][gz])
                    if (!internalLinks) {
                        allRequiredReachable = false
                    }
                }
            }
        }

        return ChunkLayout(
            coord = coord,
            worldSeed = worldSeed,
            district = district,
            chunkOriginX = originX,
            chunkOriginZ = originZ,
            northPortals = northPortals,
            southPortals = southPortals,
            westPortals = westPortals,
            eastPortals = eastPortals,
            cells = cells,
            chamber2x2 = chamberSpec,
            lockedDoors = lockedDoors,
            stairwellStubs = stairwellStubs,
            props = props,
            lightFixtureAnchors = lightAnchors,
            allRequiredPortalsReachable = allRequiredReachable
        )
    }

    private fun maybeSelectChamber2x2(
        cx: Int,
        cz: Int,
        worldSeed: Long,
        district: DistrictType,
        originX: Double,
        originZ: Double,
        excluded: Array<BooleanArray>,
        active: Array<BooleanArray>,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ): Chamber2x2Spec? {
        val chamberRoll = hashToUnitDouble(mixTuple(worldSeed, SALT_CHAMBER, cx.toLong(), cz.toLong(), 0L))
        if (chamberRoll >= CHAMBER_2X2_PROBABILITY) return null

        val validStarts = ArrayList<Pair<Int, Int>>(9)
        for (bx in 0 until GRID_DIM - 1) {
            for (bz in 0 until GRID_DIM - 1) {
                // Protect Station East Portal entry cell (0,2) in (0,0) and North Portal entry cell (0,3) in (0,-1)
                if (cx == 0 && cz == 0 && bx == 0 && bz >= 1) continue
                if (cx == 0 && cz == -1 && bx == 0 && bz == 2) continue

                val anyExcluded = excluded[bx][bz] ||
                    excluded[bx + 1][bz] ||
                    excluded[bx][bz + 1] ||
                    excluded[bx + 1][bz + 1]
                if (!anyExcluded) {
                    validStarts.add(bx to bz)
                }
            }
        }
        if (validStarts.isEmpty()) return null

        val pickHash = mixTuple(worldSeed, SALT_CHAMBER, cx.toLong(), cz.toLong(), 99L)
        val idx = ((pickHash ushr 8) and 0x7FFF).toInt() % validStarts.size
        val (bx, bz) = validStarts[idx]

        active[bx][bz] = true
        active[bx + 1][bz] = true
        active[bx][bz + 1] = true
        active[bx + 1][bz + 1] = true

        // Carve the 4 interior edges of the 2x2 chamber wide open
        linkH[bx][bz] = true
        linkH[bx][bz + 1] = true
        linkV[bx][bz] = true
        linkV[bx + 1][bz] = true

        // Also link any newly activated chamber cell to its adjacent active non-chamber neighbors inside this chunk
        for (gx in bx..bx + 1) {
            for (gz in bz..bz + 1) {
                if (gx > 0 && active[gx - 1][gz]) linkH[gx - 1][gz] = true
                if (gx < GRID_DIM - 1 && active[gx + 1][gz]) linkH[gx][gz] = true
                if (gz > 0 && active[gx][gz - 1]) linkV[gx][gz - 1] = true
                if (gz < GRID_DIM - 1 && active[gx][gz + 1]) linkV[gx][gz] = true
            }
        }

        val localCenterX = (bx + 1.0) * CELL_SIZE
        val localCenterZ = (bz + 1.0) * CELL_SIZE
        return Chamber2x2Spec(
            baseGx = bx,
            baseGz = bz,
            localCenterX = localCenterX,
            localCenterZ = localCenterZ,
            worldCenterX = originX + localCenterX,
            worldCenterZ = originZ + localCenterZ,
            district = district
        )
    }

    private fun selectLockedDoors(
        cx: Int,
        cz: Int,
        worldSeed: Long,
        originX: Double,
        originZ: Double,
        active: Array<BooleanArray>,
        isSpine: Array<BooleanArray>,
        requiredAnchor: Array<BooleanArray>,
        isInChamber: (Int, Int) -> Boolean,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ): List<LockedDoorPlacement> {
        val unlockedH = Array(GRID_DIM - 1) { gx -> linkH[gx].copyOf() }
        val unlockedV = Array(GRID_DIM) { gz -> linkV[gz].copyOf() }

        val baselineComponents = requiredConnectivitySignature(active, requiredAnchor, linkH, linkV)
        val doors = ArrayList<LockedDoorPlacement>(2)

        // Collect deterministic candidate internal branch/loop edges off the spine and outside chambers
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (doors.size >= 2) break
                if (isInChamber(gx, gz) || isSpine[gx][gz] || isStationEntryCell(cx, cz, gx, gz)) continue

                // Candidate East link (gx <-> gx+1)
                if (gx < GRID_DIM - 1 && unlockedH[gx][gz] &&
                    !isInChamber(gx + 1, gz) && !isSpine[gx + 1][gz] && !isStationEntryCell(cx, cz, gx + 1, gz)
                ) {
                    val roll = hashToUnitDouble(mixTuple(worldSeed, SALT_DOOR, cx.toLong(), cz.toLong(), (gx * 16 + gz).toLong()))
                    if (roll < LOCKED_DOOR_PROBABILITY) {
                        unlockedH[gx][gz] = false
                        val sig = requiredConnectivitySignature(active, requiredAnchor, unlockedH, unlockedV)
                        if (sig.contentEquals(baselineComponents)) {
                            val lx = (gx + 1.0) * CELL_SIZE
                            val lz = (gz + 0.5) * CELL_SIZE
                            doors.add(
                                LockedDoorPlacement(
                                    doorId = "door_${cx}_${cz}_${gx}_${gz}_EW",
                                    cx = cx,
                                    cz = cz,
                                    gx = gx,
                                    gz = gz,
                                    axis = EdgeAxis.EAST_WEST,
                                    localX = lx,
                                    localZ = lz,
                                    worldX = originX + lx,
                                    worldY = 0.0,
                                    worldZ = originZ + lz,
                                    yawRad = (PI * 0.5).toFloat(),
                                    isLocked = true
                                )
                            )
                        } else {
                            unlockedH[gx][gz] = true
                        }
                    }
                }

                if (doors.size >= 2) break

                // Candidate South link (gz <-> gz+1)
                if (gz < GRID_DIM - 1 && unlockedV[gx][gz] &&
                    !isInChamber(gx, gz + 1) && !isSpine[gx][gz + 1] && !isStationEntryCell(cx, cz, gx, gz + 1)
                ) {
                    val roll = hashToUnitDouble(mixTuple(worldSeed, SALT_DOOR, cx.toLong(), cz.toLong(), (500 + gx * 16 + gz).toLong()))
                    if (roll < LOCKED_DOOR_PROBABILITY) {
                        unlockedV[gx][gz] = false
                        val sig = requiredConnectivitySignature(active, requiredAnchor, unlockedH, unlockedV)
                        if (sig.contentEquals(baselineComponents)) {
                            val lx = (gx + 0.5) * CELL_SIZE
                            val lz = (gz + 1.0) * CELL_SIZE
                            doors.add(
                                LockedDoorPlacement(
                                    doorId = "door_${cx}_${cz}_${gx}_${gz}_NS",
                                    cx = cx,
                                    cz = cz,
                                    gx = gx,
                                    gz = gz,
                                    axis = EdgeAxis.NORTH_SOUTH,
                                    localX = lx,
                                    localZ = lz,
                                    worldX = originX + lx,
                                    worldY = 0.0,
                                    worldZ = originZ + lz,
                                    yawRad = 0f,
                                    isLocked = true
                                )
                            )
                        } else {
                            unlockedV[gx][gz] = true
                        }
                    }
                }
            }
        }
        return doors
    }

    private fun requiredConnectivitySignature(
        active: Array<BooleanArray>,
        requiredAnchor: Array<BooleanArray>,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ): IntArray {
        val compIds = IntArray(GRID_DIM * GRID_DIM) { -1 }
        var nextComp = 0
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                val idx = gx * GRID_DIM + gz
                if (!requiredAnchor[gx][gz] || !active[gx][gz]) continue
                if (compIds[idx] != -1) continue
                val reach = bfsReachable(gx, gz, active, linkH, linkV)
                val comp = nextComp++
                for (ax in 0 until GRID_DIM) {
                    for (az in 0 until GRID_DIM) {
                        if (reach[ax][az] && requiredAnchor[ax][az]) {
                            compIds[ax * GRID_DIM + az] = comp
                        }
                    }
                }
            }
        }
        return compIds
    }

    /**
     * Checks that removing all LOCKED_BLAST_DOORs leaves an unlocked connected path
     * matching all required border/spine portals inside the chunk.
     */
    fun verifyUnlockedPortalConnectivity(layout: ChunkLayout): Boolean {
        val lockedSet = HashSet<String>(layout.lockedDoors.size)
        layout.lockedDoors.forEach { d ->
            if (d.isLocked) lockedSet.add("${d.gx}_${d.gz}_${d.axis.name}")
        }
        val requiredList = ArrayList<Pair<Int, Int>>()
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                val cell = layout.getCell(gx, gz)
                if (!cell.isActive) continue
                val hasPortal = (gz == 0 && layout.northPortals[gx]) ||
                    (gz == GRID_DIM - 1 && layout.southPortals[gx]) ||
                    (gx == 0 && layout.westPortals[gz]) ||
                    (gx == GRID_DIM - 1 && layout.eastPortals[gz])
                if (cell.isSpine || hasPortal) {
                    requiredList.add(gx to gz)
                }
            }
        }
        if (requiredList.isEmpty()) return true

        fun reachableIgnoringLocked(startX: Int, startZ: Int, respectLocks: Boolean): Set<Pair<Int, Int>> {
            val visited = HashSet<Pair<Int, Int>>()
            val q = ArrayDeque<Pair<Int, Int>>()
            visited.add(startX to startZ)
            q.addLast(startX to startZ)
            while (q.isNotEmpty()) {
                val (x, z) = q.removeFirst()
                val c = layout.getCell(x, z)
                if (z > 0 && c.openN && (!respectLocks || !lockedSet.contains("${x}_${z - 1}_NORTH_SOUTH"))) {
                    if (layout.getCell(x, z - 1).openS && visited.add(x to z - 1)) q.addLast(x to z - 1)
                }
                if (z < GRID_DIM - 1 && c.openS && (!respectLocks || !lockedSet.contains("${x}_${z}_NORTH_SOUTH"))) {
                    if (layout.getCell(x, z + 1).openN && visited.add(x to z + 1)) q.addLast(x to z + 1)
                }
                if (x > 0 && c.openW && (!respectLocks || !lockedSet.contains("${x - 1}_${z}_EAST_WEST"))) {
                    if (layout.getCell(x - 1, z).openE && visited.add(x - 1 to z)) q.addLast(x - 1 to z)
                }
                if (x < GRID_DIM - 1 && c.openE && (!respectLocks || !lockedSet.contains("${x}_${z}_EAST_WEST"))) {
                    if (layout.getCell(x + 1, z).openW && visited.add(x + 1 to z)) q.addLast(x + 1 to z)
                }
            }
            return visited
        }

        for ((rx, rz) in requiredList) {
            val full = reachableIgnoringLocked(rx, rz, respectLocks = false).filter { it in requiredList }.toSet()
            val unlocked = reachableIgnoringLocked(rx, rz, respectLocks = true).filter { it in requiredList }.toSet()
            if (full != unlocked) return false
        }
        return true
    }

    private fun addCellProps(
        cx: Int,
        cz: Int,
        gx: Int,
        gz: Int,
        originX: Double,
        originZ: Double,
        localX: Double,
        localZ: Double,
        openN: Boolean,
        openS: Boolean,
        openW: Boolean,
        openE: Boolean,
        archetype: CellArchetype,
        alcoveSide: CardinalSide?,
        district: DistrictType,
        worldSeed: Long,
        outProps: MutableList<ChunkPropPlacement>
    ) {
        if (archetype == CellArchetype.CHAMBER_2X2) return

        val closedSides = ArrayList<CardinalSide>(4).apply {
            if (!openN) add(CardinalSide.NORTH)
            if (!openS) add(CardinalSide.SOUTH)
            if (!openW) add(CardinalSide.WEST)
            if (!openE) add(CardinalSide.EAST)
        }

        // 1. Overhead directional signage frame on junctions or portal cells
        val openCount = (if (openN) 1 else 0) + (if (openS) 1 else 0) + (if (openW) 1 else 0) + (if (openE) 1 else 0)
        if (openCount >= 3 || isStationEntryCell(cx, cz, gx, gz)) {
            val yaw = if (openE || openW) 0f else (PI * 0.5).toFloat()
            val lx = localX + if (openN) 0.0 else 0.0
            val lz = localZ
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "sign_${cx}_${cz}_${gx}_${gz}",
                    type = PropType.CEILING_SIGN,
                    localX = lx,
                    localY = 3.05,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 3.05,
                    worldZ = originZ + lz,
                    yawRad = yaw,
                    district = district,
                    hasCollider = false
                )
            )
        }

        // 2. Wall-mounted electrical breaker cabinet on a closed face (excluding stairwell wall)
        val cabCandidates = closedSides.filter { it != alcoveSide || archetype != CellArchetype.STAIRWELL_STUB }
        if (cabCandidates.isNotEmpty()) {
            val hCab = mixTuple(worldSeed, SALT_PROP, cx.toLong(), cz.toLong(), (gx * 31 + gz).toLong())
            if (hashToUnitDouble(hCab) < 0.48) {
                val wallSide = cabCandidates[((hCab ushr 6) and 0x7FFF).toInt() % cabCandidates.size]
                val distFromCenter = if (archetype == CellArchetype.MAINTENANCE_ALCOVE && wallSide == alcoveSide) {
                    CORRIDOR_HALF_WIDTH + 1.45
                } else {
                    CORRIDOR_HALF_WIDTH - 0.14
                }
                val lx = localX + wallSide.dx * distFromCenter
                val lz = localZ + wallSide.dz * distFromCenter
                outProps.add(
                    ChunkPropPlacement(
                        entityKey = "breaker_${cx}_${cz}_${gx}_${gz}",
                        type = PropType.BREAKER_CABINET,
                        localX = lx,
                        localY = 1.45,
                        localZ = lz,
                        worldX = originX + lx,
                        worldY = 1.45,
                        worldZ = originZ + lz,
                        yawRad = wallSide.yawRad,
                        district = district,
                        hasCollider = false
                    )
                )
            }
        }

        // 3. Maintenance alcove barricade block / crate cluster tucked inside recessed bay
        if (archetype == CellArchetype.MAINTENANCE_ALCOVE && alcoveSide != null) {
            val lx = localX + alcoveSide.dx * (CORRIDOR_HALF_WIDTH + 0.95)
            val lz = localZ + alcoveSide.dz * (CORRIDOR_HALF_WIDTH + 0.95)
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "crate_${cx}_${cz}_${gx}_${gz}",
                    type = PropType.BARRICADE_CRATE,
                    localX = lx,
                    localY = 0.42,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.42,
                    worldZ = originZ + lz,
                    yawRad = alcoveSide.yawRad,
                    district = district,
                    hasCollider = true
                )
            )
        }
    }

    private fun addChamberProps(
        cx: Int,
        cz: Int,
        chamber: Chamber2x2Spec,
        originX: Double,
        originZ: Double,
        district: DistrictType,
        worldSeed: Long,
        outProps: MutableList<ChunkPropPlacement>
    ) {
        // Two concrete-and-steel chamber benches flanking center walkway
        for ((idx, offsetZ) in listOf(-2.8, 2.8).withIndex()) {
            val lx = chamber.localCenterX
            val lz = chamber.localCenterZ + offsetZ
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "chamber_bench_${cx}_${cz}_$idx",
                    type = PropType.BENCH,
                    localX = lx,
                    localY = 0.28,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.28,
                    worldZ = originZ + lz,
                    yawRad = 0f,
                    district = district,
                    hasCollider = true
                )
            )
        }

        // Suspended directional signage frame inside upper chamber volume
        outProps.add(
            ChunkPropPlacement(
                entityKey = "chamber_sign_${cx}_${cz}",
                type = PropType.CEILING_SIGN,
                localX = chamber.localCenterX,
                localY = 4.25,
                localZ = chamber.localCenterZ,
                worldX = originX + chamber.localCenterX,
                worldY = 4.25,
                worldZ = originZ + chamber.localCenterZ,
                yawRad = 0f,
                district = district,
                hasCollider = false
            )
        )

        // Seeded utility barricade crate tucked near SW inner column
        val roll = hashToUnitDouble(mixTuple(worldSeed, SALT_PROP, cx.toLong(), cz.toLong(), 999L))
        if (roll < 0.75) {
            val lx = chamber.localCenterX - 6.8
            val lz = chamber.localCenterZ + 6.8
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "chamber_crate_${cx}_${cz}",
                    type = PropType.BARRICADE_CRATE,
                    localX = lx,
                    localY = 0.42,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.42,
                    worldZ = originZ + lz,
                    yawRad = 0f,
                    district = district,
                    hasCollider = true
                )
            )
        }
    }

    private fun findPrimaryRoot(
        active: Array<BooleanArray>,
        requiredAnchor: Array<BooleanArray>
    ): Pair<Int, Int>? {
        if (active[SPINE_COL][SPINE_ROW]) return SPINE_COL to SPINE_ROW
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (requiredAnchor[gx][gz] && active[gx][gz]) return gx to gz
            }
        }
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (active[gx][gz]) return gx to gz
            }
        }
        return null
    }

    private fun bfsReachable(
        startX: Int,
        startZ: Int,
        active: Array<BooleanArray>,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ): Array<BooleanArray> {
        val visited = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        if (!active[startX][startZ]) return visited
        val queue = ArrayDeque<Pair<Int, Int>>()
        visited[startX][startZ] = true
        queue.addLast(startX to startZ)
        while (queue.isNotEmpty()) {
            val (gx, gz) = queue.removeFirst()
            if (gz > 0 && linkV[gx][gz - 1] && active[gx][gz - 1] && !visited[gx][gz - 1]) {
                visited[gx][gz - 1] = true
                queue.addLast(gx to gz - 1)
            }
            if (gz < GRID_DIM - 1 && linkV[gx][gz] && active[gx][gz + 1] && !visited[gx][gz + 1]) {
                visited[gx][gz + 1] = true
                queue.addLast(gx to gz + 1)
            }
            if (gx > 0 && linkH[gx - 1][gz] && active[gx - 1][gz] && !visited[gx - 1][gz]) {
                visited[gx - 1][gz] = true
                queue.addLast(gx - 1 to gz)
            }
            if (gx < GRID_DIM - 1 && linkH[gx][gz] && active[gx + 1][gz] && !visited[gx + 1][gz]) {
                visited[gx + 1][gz] = true
                queue.addLast(gx + 1 to gz)
            }
        }
        return visited
    }

    private fun repairConnectivity(
        root: Pair<Int, Int>,
        active: Array<BooleanArray>,
        requiredAnchor: Array<BooleanArray>,
        excluded: Array<BooleanArray>,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ) {
        val unrepairable = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        while (true) {
            val reachable = bfsReachable(root.first, root.second, active, linkH, linkV)
            var nextTarget: Pair<Int, Int>? = null
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (requiredAnchor[gx][gz] && !reachable[gx][gz] && !unrepairable[gx][gz]) {
                        nextTarget = gx to gz
                        break
                    }
                }
                if (nextTarget != null) break
            }
            if (nextTarget == null) break

            val path = shortestPathThroughNonExcluded(nextTarget, reachable, excluded)
            if (path == null) {
                unrepairable[nextTarget.first][nextTarget.second] = true
            } else {
                for (i in path.indices) {
                    val (px, pz) = path[i]
                    active[px][pz] = true
                    if (i > 0) {
                        val (qx, qz) = path[i - 1]
                        if (px == qx + 1 && pz == qz) linkH[qx][qz] = true
                        else if (qx == px + 1 && pz == qz) linkH[px][pz] = true
                        else if (pz == qz + 1 && px == qx) linkV[qx][qz] = true
                        else if (qz == pz + 1 && px == qx) linkV[px][pz] = true
                    }
                }
            }
        }
    }

    private fun shortestPathThroughNonExcluded(
        start: Pair<Int, Int>,
        targets: Array<BooleanArray>,
        excluded: Array<BooleanArray>
    ): List<Pair<Int, Int>>? {
        val visited = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        val parent = Array(GRID_DIM) { arrayOfNulls<Pair<Int, Int>>(GRID_DIM) }
        val queue = ArrayDeque<Pair<Int, Int>>()

        visited[start.first][start.second] = true
        queue.addLast(start)

        val dirs = arrayOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)
        var reachedTarget: Pair<Int, Int>? = null

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (targets[cur.first][cur.second]) {
                reachedTarget = cur
                break
            }
            for ((dx, dz) in dirs) {
                val nx = cur.first + dx
                val nz = cur.second + dz
                if (nx in 0 until GRID_DIM && nz in 0 until GRID_DIM &&
                    !excluded[nx][nz] && !visited[nx][nz]
                ) {
                    visited[nx][nz] = true
                    parent[nx][nz] = cur
                    queue.addLast(nx to nz)
                }
            }
        }

        val end = reachedTarget ?: return null
        val path = ArrayList<Pair<Int, Int>>()
        var trace: Pair<Int, Int>? = end
        while (trace != null) {
            path.add(trace)
            trace = parent[trace.first][trace.second]
        }
        return path
    }

    private fun connectSingleCellToNonExcludedNeighbor(
        gx: Int,
        gz: Int,
        active: Array<BooleanArray>,
        excluded: Array<BooleanArray>,
        linkH: Array<BooleanArray>,
        linkV: Array<BooleanArray>
    ): Boolean {
        val dirs = arrayOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)
        for ((dx, dz) in dirs) {
            val nx = gx + dx
            val nz = gz + dz
            if (nx in 0 until GRID_DIM && nz in 0 until GRID_DIM && !excluded[nx][nz]) {
                active[nx][nz] = true
                if (nx == gx + 1) linkH[gx][gz] = true
                else if (gx == nx + 1) linkH[nx][nz] = true
                else if (nz == gz + 1) linkV[gx][gz] = true
                else if (gz == nz + 1) linkV[nx][nz] = true
                return true
            }
        }
        return false
    }

    /**
     * Startup & unit-test topology audit across a 7 x 7 neighborhood (-3..3, -3..3)
     * in forward and reversed traversal order across multiple seeds.
     */
    fun verifyNeighborhood(
        seeds: List<Long> = listOf(0x554E4B4EL, 0x13572468L, -9876543210123L),
        radius: Int = 3
    ): TopologyAuditReport {
        var edgeMismatches = 0
        var stationWallIntrusions = 0
        var eastPortalConnected = true
        var northPortalConnected = true
        var orderInvariant = true
        var allPortalsReachable = true

        for (seed in seeds) {
            val forwardCoords = ArrayList<ChunkCoord>((radius * 2 + 1) * (radius * 2 + 1))
            for (cx in -radius..radius) {
                for (cz in -radius..radius) {
                    forwardCoords.add(ChunkCoord(cx, cz))
                }
            }

            val forwardMap = LinkedHashMap<ChunkCoord, ChunkLayout>(forwardCoords.size)
            forwardCoords.forEach { coord ->
                forwardMap[coord] = generateChunkLayout(coord, seed)
            }

            val reverseMap = LinkedHashMap<ChunkCoord, ChunkLayout>(forwardCoords.size)
            forwardCoords.asReversed().forEach { coord ->
                reverseMap[coord] = generateChunkLayout(coord, seed)
            }

            for (coord in forwardCoords) {
                val fwd = forwardMap.getValue(coord)
                val rev = reverseMap.getValue(coord)
                if (fwd != rev) {
                    orderInvariant = false
                }
                if (!fwd.allRequiredPortalsReachable || !verifyUnlockedPortalConnectivity(fwd)) {
                    allPortalsReachable = false
                }
                for (gx in 0 until GRID_DIM) {
                    for (gz in 0 until GRID_DIM) {
                        val cell = fwd.getCell(gx, gz)
                        if (cell.isActive && cell.isExcluded) {
                            stationWallIntrusions++
                        }
                        if (cell.isActive) {
                            val cx0 = fwd.chunkOriginX + gx * CELL_SIZE
                            val cx1 = cx0 + CELL_SIZE
                            val cz0 = fwd.chunkOriginZ + gz * CELL_SIZE
                            val cz1 = cz0 + CELL_SIZE
                            if (overlapsOpen(cx0, cx1, cz0, cz1, STATION_MIN_X, STATION_MAX_X, STATION_MIN_Z, STATION_MAX_Z) ||
                                overlapsOpen(cx0, cx1, cz0, cz1, TRACK_CAVE_MIN_X, TRACK_CAVE_MAX_X, TRACK_CAVE_MIN_Z, TRACK_CAVE_MAX_Z) ||
                                overlapsOpen(cx0, cx1, cz0, cz1, NORTH_ANNEX_MIN_X, NORTH_ANNEX_MAX_X, NORTH_ANNEX_MIN_Z, NORTH_ANNEX_MAX_Z)
                            ) {
                                stationWallIntrusions++
                            }
                        }
                    }
                }
            }

            for (cx in -radius..radius) {
                for (cz in -radius..radius) {
                    val cur = forwardMap.getValue(ChunkCoord(cx, cz))
                    if (cx < radius) {
                        val eastNeighbor = forwardMap.getValue(ChunkCoord(cx + 1, cz))
                        for (slot in 0 until GRID_DIM) {
                            if (cur.eastPortals[slot] != eastNeighbor.westPortals[slot]) {
                                edgeMismatches++
                            }
                        }
                    }
                    if (cz < radius) {
                        val southNeighbor = forwardMap.getValue(ChunkCoord(cx, cz + 1))
                        for (slot in 0 until GRID_DIM) {
                            if (cur.southPortals[slot] != southNeighbor.northPortals[slot]) {
                                edgeMismatches++
                            }
                        }
                    }
                }
            }

            val chunk00 = forwardMap.getValue(ChunkCoord(0, 0))
            val chunk0M1 = forwardMap.getValue(ChunkCoord(0, -1))
            val eastCell = chunk00.getCell(0, 2)
            if (!chunk00.westPortals[2] || !eastCell.isActive || !eastCell.openW || chunk00.district != DistrictType.ABANDONED_METRO) {
                eastPortalConnected = false
            }
            val northCell = chunk0M1.getCell(0, 3)
            if (!chunk0M1.westPortals[3] || !northCell.isActive || !northCell.openW ||
                !northCell.openS || !chunk00.northPortals[0] || !chunk00.getCell(0, 0).openN ||
                chunk0M1.district != DistrictType.ABANDONED_METRO
            ) {
                northPortalConnected = false
            }
        }

        return TopologyAuditReport(
            seedsTested = seeds.size,
            edgeMismatches = edgeMismatches,
            stationWallIntrusions = stationWallIntrusions,
            eastPortalConnected = eastPortalConnected,
            northPortalConnected = northPortalConnected,
            orderInvariant = orderInvariant,
            allPortalsReachable = allPortalsReachable
        )
    }
}
