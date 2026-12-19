package com.example.world

import com.example.world.blueprint.PackedReservationCell
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprint
import kotlin.math.floor
import kotlin.math.min

/**
 * Pure-Kotlin canonical SplitMix64 hashing, chunk coordinate math, exclusion bounds,
 * legacy Voronoi district assignment, and shared-edge portal resolver.
 * Both neighboring chunks independently derive identical EdgePortalState regardless of order.
 */
object CanonicalEdgeResolver {
    internal const val SALT_AXIS = -6089460952390302553L
    internal const val SALT_X = -3210153820124658367L
    internal const val SALT_Z = 5690830192837461529L
    internal const val SALT_SLOT = 812394810293847125L
    internal const val SALT_CELL = -498123049812304917L
    internal const val SALT_DISTRICT_X = -2198374651928374651L
    internal const val SALT_DISTRICT_Z = 4455667788990011223L
    internal const val SALT_DISTRICT_TYPE = -7711223344556677889L
    internal const val SALT_CHAMBER = 1928374655647382911L
    internal const val SALT_DOOR = -6677889900112233445L
    internal const val SALT_ARCHETYPE = 3344556677889900113L
    internal const val SALT_PROP = -5544332211009988777L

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

    fun hashToUnitDouble(hash: Long): Double {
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

    fun chunkOriginX(cx: Int): Double =
        ChunkLayoutGenerator.TUNNEL_ORIGIN_X + cx.toDouble() * ChunkLayoutGenerator.CHUNK_SIZE

    fun chunkOriginZ(cz: Int): Double =
        ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + cz.toDouble() * ChunkLayoutGenerator.CHUNK_SIZE

    fun chunkCoordForWorldPos(worldX: Double, worldZ: Double): ChunkCoord {
        val cx = floor((worldX - ChunkLayoutGenerator.TUNNEL_ORIGIN_X) / ChunkLayoutGenerator.CHUNK_SIZE).toInt()
        val cz = floor((worldZ - ChunkLayoutGenerator.TUNNEL_ORIGIN_Z) / ChunkLayoutGenerator.CHUNK_SIZE).toInt()
        return ChunkCoord(cx, cz)
    }

    /**
     * Cohesive seeded macro-district assignment via 3x3-chunk lattice Voronoi regions (legacy mode).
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
        val cellMinX = chunkOriginX(cx) + gx * ChunkLayoutGenerator.CELL_SIZE
        val cellMaxX = cellMinX + ChunkLayoutGenerator.CELL_SIZE
        val cellMinZ = chunkOriginZ(cz) + gz * ChunkLayoutGenerator.CELL_SIZE
        val cellMaxZ = cellMinZ + ChunkLayoutGenerator.CELL_SIZE

        if (overlapsOpen(
                cellMinX, cellMaxX, cellMinZ, cellMaxZ,
                ChunkLayoutGenerator.STATION_MIN_X, ChunkLayoutGenerator.STATION_MAX_X,
                ChunkLayoutGenerator.STATION_MIN_Z, ChunkLayoutGenerator.STATION_MAX_Z
            )
        ) return true
        if (overlapsOpen(
                cellMinX, cellMaxX, cellMinZ, cellMaxZ,
                ChunkLayoutGenerator.TRACK_CAVE_MIN_X, ChunkLayoutGenerator.TRACK_CAVE_MAX_X,
                ChunkLayoutGenerator.TRACK_CAVE_MIN_Z, ChunkLayoutGenerator.TRACK_CAVE_MAX_Z
            )
        ) return true
        if (overlapsOpen(
                cellMinX, cellMaxX, cellMinZ, cellMaxZ,
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_X, ChunkLayoutGenerator.NORTH_ANNEX_MAX_X,
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_Z, ChunkLayoutGenerator.NORTH_ANNEX_MAX_Z
            )
        ) return true
        return false
    }

    fun overlapsOpen(
        ax0: Double, ax1: Double, az0: Double, az1: Double,
        bx0: Double, bx1: Double, bz0: Double, bz1: Double
    ): Boolean = ax1 > bx0 && ax0 < bx1 && az1 > bz0 && az0 < bz1

    fun canonicalKeyForEastWest(cxA: Int, cxB: Int, cz: Int, slotIndex: Int): CanonicalSharedEdgeKey =
        CanonicalSharedEdgeKey(0L, EdgeAxis.EAST_WEST, min(cxA, cxB), cz, slotIndex)

    fun canonicalKeyForNorthSouth(cx: Int, czA: Int, czB: Int, slotIndex: Int): CanonicalSharedEdgeKey =
        CanonicalSharedEdgeKey(0L, EdgeAxis.NORTH_SOUTH, cx, min(czA, czB), slotIndex)

    fun isPinnedStationPortalEdge(axis: EdgeAxis, canonicalX: Int, canonicalZ: Int, slotIndex: Int): Boolean {
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == 0 && slotIndex == 2) return true
        if (axis == EdgeAxis.EAST_WEST && canonicalX == -1 && canonicalZ == -1 && slotIndex == 3) return true
        return false
    }

    fun isStationEntryCell(cx: Int, cz: Int, gx: Int, gz: Int): Boolean =
        (cx == 0 && cz == 0 && gx == 0 && gz == 2) ||
            (cx == 0 && cz == -1 && gx == 0 && gz == 3)

    /**
     * Canonical shared-edge resolver. In blueprint mode, forced directional bits from ReservationRaster
     * force reserved corridor seams open regardless of random rolls.
     */
    fun getSharedEdgePortal(
        worldSeed: Long,
        axis: EdgeAxis,
        canonicalX: Int,
        canonicalZ: Int,
        slotIndex: Int,
        blueprint: WorldBlueprint? = null,
        tier: RenderTier = RenderTier.T1
    ): EdgePortalState {
        require(slotIndex in 0 until ChunkLayoutGenerator.GRID_DIM) { "slotIndex out of bounds: $slotIndex" }

        if (isPinnedStationPortalEdge(axis, canonicalX, canonicalZ, slotIndex)) {
            return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
        }

        val sideAExcluded: Boolean
        val sideBExcluded: Boolean
        val maxSlot = ChunkLayoutGenerator.GRID_DIM - 1
        when (axis) {
            EdgeAxis.EAST_WEST -> {
                sideAExcluded = isCellExcluded(canonicalX, canonicalZ, maxSlot, slotIndex)
                sideBExcluded = isCellExcluded(canonicalX + 1, canonicalZ, 0, slotIndex)
            }
            EdgeAxis.NORTH_SOUTH -> {
                sideAExcluded = isCellExcluded(canonicalX, canonicalZ, slotIndex, maxSlot)
                sideBExcluded = isCellExcluded(canonicalX, canonicalZ + 1, slotIndex, 0)
            }
        }

        if (sideAExcluded || sideBExcluded) {
            return EdgePortalState(isOpen = false, isPinned = true, exclusionBlocked = true)
        }

        if (blueprint != null) {
            val forcedOpen = when (axis) {
                EdgeAxis.EAST_WEST -> {
                    val a = blueprint.reservations.getCell(tier, canonicalX, canonicalZ, maxSlot, slotIndex)
                    val b = blueprint.reservations.getCell(tier, canonicalX + 1, canonicalZ, 0, slotIndex)
                    (a.dirMask and PackedReservationCell.DIR_E) != 0 ||
                        (b.dirMask and PackedReservationCell.DIR_W) != 0
                }
                EdgeAxis.NORTH_SOUTH -> {
                    val a = blueprint.reservations.getCell(tier, canonicalX, canonicalZ, slotIndex, maxSlot)
                    val b = blueprint.reservations.getCell(tier, canonicalX, canonicalZ + 1, slotIndex, 0)
                    (a.dirMask and PackedReservationCell.DIR_S) != 0 ||
                        (b.dirMask and PackedReservationCell.DIR_N) != 0
                }
            }
            if (forcedOpen) {
                return EdgePortalState(isOpen = true, isPinned = true, exclusionBlocked = false)
            }
        }

        val isSpineEdge = when (axis) {
            EdgeAxis.EAST_WEST -> slotIndex == ChunkLayoutGenerator.SPINE_ROW
            EdgeAxis.NORTH_SOUTH -> slotIndex == ChunkLayoutGenerator.SPINE_COL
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
        val isOpen = hashToUnitDouble(hash) < ChunkLayoutGenerator.SIDE_OPEN_PROBABILITY
        return EdgePortalState(isOpen = isOpen, isPinned = false, exclusionBlocked = false)
    }
}
