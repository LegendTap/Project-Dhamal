package com.example.world

import kotlin.math.max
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
    val openE: Boolean
)

data class ChunkLayout(
    val coord: ChunkCoord,
    val worldSeed: Long,
    val chunkOriginX: Double,
    val chunkOriginZ: Double,
    val northPortals: BooleanArray,
    val southPortals: BooleanArray,
    val westPortals: BooleanArray,
    val eastPortals: BooleanArray,
    val cells: Array<Array<TunnelCellLayout>>,
    val lightFixtureAnchors: List<Triple<Double, Double, Double>>,
    val allRequiredPortalsReachable: Boolean
) {
    fun getCell(gx: Int, gz: Int): TunnelCellLayout = cells[gx][gz]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkLayout) return false
        return coord == other.coord &&
            worldSeed == other.worldSeed &&
            northPortals.contentEquals(other.northPortals) &&
            southPortals.contentEquals(other.southPortals) &&
            westPortals.contentEquals(other.westPortals) &&
            eastPortals.contentEquals(other.eastPortals) &&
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
        result = 31 * result + northPortals.contentHashCode()
        result = 31 * result + southPortals.contentHashCode()
        result = 31 * result + westPortals.contentHashCode()
        result = 31 * result + eastPortals.contentHashCode()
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
    const val TUNNEL_ORIGIN_X = 42.5
    const val TUNNEL_ORIGIN_Z = -40.0

    const val SPINE_COL = 0
    const val SPINE_ROW = 2
    const val SIDE_OPEN_PROBABILITY = 0.45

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

    // Exact canonical border coordinates of the two pinned station portals:
    // 1. East Portal at x = 42.5, z = 0.0 -> border between (-1, 0) [3,2] and (0, 0) [0,2]
    // 2. North Portal wrapped exit at x = 42.5, z = -48.0 -> border between (-1, -1) [3,3] and (0, -1) [0,3]
    private const val SALT_AXIS = -6089460952390302553L
    private const val SALT_X = -3210153820124658367L
    private const val SALT_Z = 5690830192837461529L
    private const val SALT_SLOT = 812394810293847125L
    private const val SALT_CELL = -498123049812304917L
    private const val SALT_LINK = 712938471928374615L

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

    /**
     * Constructs the canonical shared-edge key for a chunk boundary between adjacent chunks.
     * Both sides compute identical (canonicalX, canonicalZ, axis, slotIndex).
     */
    fun canonicalKeyForEastWest(cxA: Int, cxB: Int, cz: Int, slotIndex: Int): CanonicalSharedEdgeKey {
        val minX = min(cxA, cxB)
        return CanonicalSharedEdgeKey(0L, EdgeAxis.EAST_WEST, minX, cz, slotIndex)
    }

    fun canonicalKeyForNorthSouth(cx: Int, czA: Int, czB: Int, slotIndex: Int): CanonicalSharedEdgeKey {
        val minZ = min(czA, czB)
        return CanonicalSharedEdgeKey(0L, EdgeAxis.NORTH_SOUTH, cx, minZ, slotIndex)
    }

    fun isPinnedStationPortalEdge(axis: EdgeAxis, canonicalX: Int, canonicalZ: Int, slotIndex: Int): Boolean {
        // East Portal: border between (-1, 0) and (0, 0) at slot 2 (x = 42.5, z = 0.0)
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == 0 && slotIndex == 2) {
            return true
        }
        // North Portal wrapped connector exit: border between (-1, -1) and (0, -1) at slot 3 (x = 42.5, z = -48.0)
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == -1 && slotIndex == 3) {
            return true
        }
        return false
    }

    /**
     * Canonical shared-edge resolver. Both neighboring chunks independently derive the exact same
     * EdgePortalState regardless of generation order, streaming direction, or negative coordinates.
     */
    fun getSharedEdgePortal(
        worldSeed: Long,
        axis: EdgeAxis,
        canonicalX: Int,
        canonicalZ: Int,
        slotIndex: Int
    ): EdgePortalState {
        require(slotIndex in 0 until GRID_DIM) { "slotIndex out of bounds: $slotIndex" }

        // 1. Pinned station portal entryways are permanently open across all seeds
        if (isPinnedStationPortalEdge(axis, canonicalX, canonicalZ, slotIndex)) {
            return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
        }

        // 2. Check the two straddling cells on either side of the canonical edge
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

        // Never punch a tunnel portal into closed station exterior walls or the track-cave shell
        if (sideAExcluded || sideBExcluded) {
            return EdgePortalState(isOpen = false, isPinned = true, exclusionBlocked = true)
        }

        // 3. Guaranteed connected spine edges along col 0 (NORTH_SOUTH slot 0) and row 2 (EAST_WEST slot 2)
        val isSpineEdge = when (axis) {
            EdgeAxis.EAST_WEST -> slotIndex == SPINE_ROW
            EdgeAxis.NORTH_SOUTH -> slotIndex == SPINE_COL
        }
        if (isSpineEdge) {
            return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
        }

        // 4. Canonical deterministic hash for remaining ~45% side-edge portals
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

        // 2. Determine excluded, required-anchor, and initial active cell grids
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

        // 3. Internal corridor links between adjacent active cells
        // linkH[gx][gz] connects (gx, gz) <-> (gx + 1, gz) for gx in 0..2
        // linkV[gx][gz] connects (gx, gz) <-> (gx, gz + 1) for gz in 0..2
        val linkH = Array(GRID_DIM - 1) { BooleanArray(GRID_DIM) }
        val linkV = Array(GRID_DIM) { BooleanArray(GRID_DIM - 1) }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (!active[gx][gz]) continue
                if (gx < GRID_DIM - 1 && active[gx + 1][gz]) {
                    linkH[gx][gz] = true
                }
                if (gz < GRID_DIM - 1 && active[gx][gz + 1]) {
                    linkV[gx][gz] = true
                }
            }
        }

        // 4. Deterministic BFS reachability repair across non-excluded cells:
        // Ensure no open border portal opens straight into a 1-cell isolated pocket.
        val root = findPrimaryRoot(active, requiredAnchor)
        var allRequiredReachable = true

        if (root != null) {
            repairConnectivity(root, active, requiredAnchor, excluded, linkH, linkV)

            // Verify every required portal/spine cell is connected to at least one neighbor or root
            val reachableFromRoot = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (requiredAnchor[gx][gz] && !reachableFromRoot[gx][gz]) {
                        // Only acceptable if physically partitioned by station exclusion; still ensure it's not a 1-cell stub if a local neighbor exists
                        val localConnected = bfsReachable(gx, gz, active, linkH, linkV)
                        var compCount = 0
                        for (ax in 0 until GRID_DIM) {
                            for (az in 0 until GRID_DIM) {
                                if (localConnected[ax][az]) compCount++
                            }
                        }
                        if (compCount < 2) {
                            // Try connecting to any non-excluded neighbor deterministically
                            val linked = connectSingleCellToNonExcludedNeighbor(gx, gz, active, excluded, linkH, linkV)
                            if (!linked) {
                                allRequiredReachable = false
                            }
                        }
                    }
                }
            }

            // Deactivate non-required random cells that failed to connect to the main network
            val finalReachable = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (active[gx][gz] && !requiredAnchor[gx][gz] && !finalReachable[gx][gz]) {
                        active[gx][gz] = false
                        if (gx > 0) linkH[gx - 1][gz] = false
                        if (gx < GRID_DIM - 1) linkH[gx][gz] = false
                        if (gz > 0) linkV[gx][gz - 1] = false
                        if (gz < GRID_DIM - 1) linkV[gx][gz] = false
                    }
                }
            }
        }

        // 5. Add modest seeded internal loop links between adjacent active cells (already linked above; deterministic by seed)
        // Build immutable cell structures & deterministic light fixture anchor metadata
        val lightAnchors = ArrayList<Triple<Double, Double, Double>>(24)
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

                if (isCellActive) {
                    val lightY = CORRIDOR_HEIGHT - 0.45
                    lightAnchors.add(Triple(worldX, lightY, worldZ))
                    val armOffset = (CELL_SIZE * 0.5 + CORRIDOR_HALF_WIDTH) * 0.5
                    if (openN) lightAnchors.add(Triple(worldX, lightY, worldZ - armOffset))
                    if (openS) lightAnchors.add(Triple(worldX, lightY, worldZ + armOffset))
                    if (openW) lightAnchors.add(Triple(worldX - armOffset, lightY, worldZ))
                    if (openE) lightAnchors.add(Triple(worldX + armOffset, lightY, worldZ))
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
                    openE = openE
                )
            }
        }

        // Also validate that no active cell with an open border portal has 0 internal links when neighbors exist
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                val c = cells[gx][gz]
                if (!c.isActive) continue
                val hasPortal = (gz == 0 && northPortals[gx]) ||
                    (gz == GRID_DIM - 1 && southPortals[gx]) ||
                    (gx == 0 && westPortals[gz]) ||
                    (gx == GRID_DIM - 1 && eastPortals[gz])
                if (hasPortal && (gx == 0 && westPortals[gz] && cx == 0 && (cz == 0 || cz == -1))) {
                    // Station portals must connect internally into at least one cell inside the chunk
                    val internalLinks =
                        (gz > 0 && linkV[gx][gz - 1]) ||
                            (gz < GRID_DIM - 1 && linkV[gx][gz]) ||
                            (gx > 0 && linkH[gx - 1][gz]) ||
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
            chunkOriginX = originX,
            chunkOriginZ = originZ,
            northPortals = northPortals,
            southPortals = southPortals,
            westPortals = westPortals,
            eastPortals = eastPortals,
            cells = cells,
            lightFixtureAnchors = lightAnchors,
            allRequiredPortalsReachable = allRequiredReachable
        )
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

        // Deterministic cardinal neighbor order: North, South, West, East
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

            // 1. Order invariance & station intrusion & reachability check
            for (coord in forwardCoords) {
                val fwd = forwardMap.getValue(coord)
                val rev = reverseMap.getValue(coord)
                if (fwd != rev) {
                    orderInvariant = false
                }
                if (!fwd.allRequiredPortalsReachable) {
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

            // 2. Shared-edge agreement across all neighboring pairs inside the 7x7 grid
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

            // 3. Station East & North Portal connectivity checks
            val chunk00 = forwardMap.getValue(ChunkCoord(0, 0))
            val chunk0M1 = forwardMap.getValue(ChunkCoord(0, -1))
            val eastCell = chunk00.getCell(0, 2)
            if (!chunk00.westPortals[2] || !eastCell.isActive || !eastCell.openW) {
                eastPortalConnected = false
            }
            val northCell = chunk0M1.getCell(0, 3)
            if (!chunk0M1.westPortals[3] || !northCell.isActive || !northCell.openW ||
                !northCell.openS || !chunk00.northPortals[0] || !chunk00.getCell(0, 0).openN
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
