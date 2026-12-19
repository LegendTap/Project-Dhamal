package com.example.world.blueprint

/**
 * Compact packed primitive reservation raster for all 5 RenderTiers (5 * 64 * 64 * 16 = 327,680 cells).
 * Uses exactly 8 bytes per cell (one LongArray per tier = 524,288 B/tier; 2,621,440 B ≈ 2.50 MiB total).
 * Zero per-cell heap objects. Supports lazy per-tier allocation or full eager build.
 *
 * Bit layout (64 bits per cell):
 *   bits  0..3  : forced directional mask (N=1, S=2, W=4, E=8)
 *   bits  4..7  : RouteType code (0=NONE, 1..7)
 *   bits  8..12 : landmark 1-based index (0=NONE, 1..21)
 *   bits 13..15 : major station 1-based index (0=NONE, 1..6)
 *   bit  16     : border gate flag
 *   bit  17     : vertical pad flag
 *   bit  18     : dock clearance flag
 *   bit  19     : barrier marker flag
 *   bits 20..22 : barrier 1-based index (0=NONE, 1..4)
 *   bits 23..28 : era bitmask (ERA_0=bit0 .. ERA_5=bit5)
 *   bits 29..31 : RockStabilityClass severityRank (1..4)
 *   bits 32..34 : region index (0..5)
 *   bit  35     : reserved/immutable lock flag (random maze carving MUST NOT overwrite)
 *   bits 36..38 : vertical link 1-based index (0=NONE, 1..7)
 */
@JvmInline
value class PackedReservationCell(val bits: Long) {
    val dirMask: Int get() = (bits and 0xFL).toInt()
    val openN: Boolean get() = (dirMask and DIR_N) != 0
    val openS: Boolean get() = (dirMask and DIR_S) != 0
    val openW: Boolean get() = (dirMask and DIR_W) != 0
    val openE: Boolean get() = (dirMask and DIR_E) != 0
    val routeTypeCode: Int get() = ((bits ushr 4) and 0xFL).toInt()
    val landmarkIndex: Int get() = ((bits ushr 8) and 0x1FL).toInt()
    val stationIndex: Int get() = ((bits ushr 13) and 0x7L).toInt()
    val isBorderGate: Boolean get() = ((bits ushr 16) and 1L) != 0L
    val isVerticalPad: Boolean get() = ((bits ushr 17) and 1L) != 0L
    val isDockClearance: Boolean get() = ((bits ushr 18) and 1L) != 0L
    val hasBarrier: Boolean get() = ((bits ushr 19) and 1L) != 0L
    val barrierIndex: Int get() = ((bits ushr 20) and 0x7L).toInt()
    val eraMask: Int get() = ((bits ushr 23) and 0x3FL).toInt()
    val stabilityRank: Int get() = ((bits ushr 29) and 0x7L).toInt()
    val regionIndex: Int get() = ((bits ushr 32) and 0x7L).toInt()
    val isReserved: Boolean get() = ((bits ushr 35) and 1L) != 0L
    val verticalLinkIndex: Int get() = ((bits ushr 36) and 0x7L).toInt()

    companion object {
        const val DIR_N = 1
        const val DIR_S = 2
        const val DIR_W = 4
        const val DIR_E = 8
    }
}

class ReservationRaster private constructor(
    private val tierArrays: Array<LongArray?>,
    private val buildAllEager: Boolean
) {
    val cellsPerTier: Int = 64 * 64 * 16 // 65,536
    val totalCellsAllTiers: Int = RenderTier.COUNT * cellsPerTier // 327,680
    val bytesPerCell: Int = 8

    fun allocatedBytes(): Long = tierArrays.sumOf { (it?.size?.toLong() ?: 0L) * 8L }

    fun allocatedTiersCount(): Int = tierArrays.count { it != null }

    fun getCell(tier: RenderTier, cx: Int, cz: Int, gx: Int, gz: Int): PackedReservationCell {
        require(gx in 0..3 && gz in 0..3) { "Cell index out of range: ($gx,$gz)" }
        val ccx = cx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
        val ccz = cz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
        val arr = ensureTier(tier)
        return PackedReservationCell(arr[cellIndex(ccx, ccz, gx, gz)])
    }

    fun isChunkReserved(tier: RenderTier, cx: Int, cz: Int): Boolean {
        if (cx !in FixedQ16.CX_MIN..FixedQ16.CX_MAX || cz !in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) return false
        val arr = ensureTier(tier)
        val base = ((cz - FixedQ16.CZ_MIN) * 64 + (cx - FixedQ16.CX_MIN)) * 16
        for (i in 0 until 16) {
            if (((arr[base + i] ushr 35) and 1L) != 0L) return true
        }
        return false
    }

    fun countReservedCells(tier: RenderTier): Int {
        val arr = ensureTier(tier)
        var count = 0
        for (v in arr) if (((v ushr 35) and 1L) != 0L) count++
        return count
    }

    private fun ensureTier(tier: RenderTier): LongArray {
        tierArrays[tier.index]?.let { return it }
        synchronized(this) {
            tierArrays[tier.index]?.let { return it }
            val built = buildTierArray(tier)
            tierArrays[tier.index] = built
            return built
        }
    }

    companion object {
        private const val BIT_BORDER_GATE = 1L shl 16
        private const val BIT_VERTICAL_PAD = 1L shl 17
        private const val BIT_DOCK_CLEARANCE = 1L shl 18
        private const val BIT_BARRIER = 1L shl 19
        private const val BIT_RESERVED = 1L shl 35

        private fun cellIndex(cx: Int, cz: Int, gx: Int, gz: Int): Int {
            val chunkIdx = (cz - FixedQ16.CZ_MIN) * 64 + (cx - FixedQ16.CX_MIN)
            return chunkIdx * 16 + gz * 4 + gx
        }

        private fun eraMask(eras: List<EraTag>): Long {
            var mask = 0L
            for (era in eras) mask = mask or (1L shl era.ordinal)
            return mask
        }

        private fun setDir(arr: LongArray, idx: Int, dirBit: Int) {
            arr[idx] = arr[idx] or dirBit.toLong() or BIT_RESERVED
        }

        fun build(eagerAllTiers: Boolean = true): ReservationRaster {
            val arrays = arrayOfNulls<LongArray>(RenderTier.COUNT)
            if (eagerAllTiers) {
                for (tier in RenderTier.ALL) {
                    arrays[tier.index] = buildTierArray(tier)
                }
            }
            return ReservationRaster(arrays, eagerAllTiers)
        }

        private fun buildTierArray(tier: RenderTier): LongArray {
            val arr = LongArray(64 * 64 * 16)
            val regionIndexById = LinkedHashMap<String, Int>()
            RegionCatalog.regions.forEachIndexed { idx, r -> regionIndexById[r.id] = idx }

            // 1. Base geology, region, era, and border-gate flags for all 4,096 chunks
            for (cz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
                for (cx in FixedQ16.CX_MIN..FixedQ16.CX_MAX) {
                    val region = RegionCatalog.regionForChunk(cx, cz)
                    val regIdx = regionIndexById.getValue(region.id).toLong()
                    val geo = GeologyCatalog.sampleGeology(cx, cz, tier.nominalDepthM)
                    val baseBits = (eraMask(region.eraStack) shl 23) or
                        (geo.stability.severityRank.toLong() shl 29) or
                        (regIdx shl 32)
                    val isBorder = RegionCatalog.isRegionBorderChunk(cx, cz)
                    for (gz in 0 until 4) {
                        for (gx in 0 until 4) {
                            var cell = baseBits
                            if (isBorder && (gx == 0 || gx == 3 || gz == 0 || gz == 3)) {
                                cell = cell or BIT_BORDER_GATE
                            }
                            arr[cellIndex(cx, cz, gx, gz)] = cell
                        }
                    }
                }
            }

            // 2. Stamp landmarks spanning this tier
            for (lm in LandmarkCatalog.landmarks) {
                if (tier !in lm.renderTiers) continue
                val lmIdx = LandmarkCatalog.indexOneBased(lm.id).toLong()
                val lmEra = eraMask(lm.eras)
                for (cz in lm.minCz..lm.maxCz) {
                    for (cx in lm.minCx..lm.maxCx) {
                        if (cx !in FixedQ16.CX_MIN..FixedQ16.CX_MAX || cz !in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) continue
                        for (gz in 0 until 4) {
                            for (gx in 0 until 4) {
                                val idx = cellIndex(cx, cz, gx, gz)
                                arr[idx] = (arr[idx] and (0x1FL shl 8).inv()) or
                                    (lmIdx shl 8) or
                                    (lmEra shl 23) or
                                    BIT_RESERVED
                                if (lm.isDockableHub) arr[idx] = arr[idx] or BIT_DOCK_CLEARANCE
                            }
                        }
                    }
                }
            }

            // 3. Stamp major station dock reservations (on T1)
            if (tier == RenderTier.T1) {
                for (st in RouteGraph.majorStations) {
                    val scx = kotlin.math.floor((st.worldX - FixedQ16.TUNNEL_ORIGIN_X) / FixedQ16.CHUNK_SIZE_METERS).toInt()
                        .coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
                    val scz = kotlin.math.floor((st.worldZ - FixedQ16.TUNNEL_ORIGIN_Z) / FixedQ16.CHUNK_SIZE_METERS).toInt()
                        .coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
                    val stIdx = RouteGraph.stationIndexOneBased(st.id).toLong()
                    for (gz in 0 until 4) {
                        val idx = cellIndex(scx, scz, 0, gz)
                        arr[idx] = (arr[idx] and (0x7L shl 13).inv()) or
                            (stIdx shl 13) or
                            BIT_DOCK_CLEARANCE or
                            BIT_RESERVED
                    }
                }
            }

            // 4. Rasterize railway route corridors along chunk waypoints (on endpoint tier(s))
            for (route in RouteGraph.routes) {
                val fromTier = RouteGraph.getNode(route.fromNode)?.tier ?: RenderTier.T1
                val toTier = RouteGraph.getNode(route.toNode)?.tier ?: RenderTier.T1
                if (tier != fromTier && tier != toTier) continue
                val routeCode = route.type.code.toLong()
                val pts = route.waypointsChunk
                for (i in 0 until pts.size - 1) {
                    stampRouteSegment(arr, pts[i].first, pts[i].second, pts[i + 1].first, pts[i + 1].second, routeCode)
                }
            }

            // 5. Stamp vertical connection pads on both entry and exit tiers
            StratumSystem.verticalConnections.forEachIndexed { idxZero, vc ->
                val vIdx = (idxZero + 1).toLong()
                if (tier == vc.fromTier) {
                    val cIdx = cellIndex(vc.entryPadCx, vc.entryPadCz, 1, 1)
                    arr[cIdx] = (arr[cIdx] and (0x7L shl 36).inv()) or (vIdx shl 36) or BIT_VERTICAL_PAD or BIT_RESERVED
                }
                if (tier == vc.toTier) {
                    val cIdx = cellIndex(vc.exitPadCx, vc.exitPadCz, 1, 1)
                    arr[cIdx] = (arr[cIdx] and (0x7L shl 36).inv()) or (vIdx shl 36) or BIT_VERTICAL_PAD or BIT_RESERVED
                }
            }

            // 6. Stamp geographic barriers on T1
            if (tier == RenderTier.T1) {
                for (b in RouteGraph.barriers) {
                    val bcx = kotlin.math.floor((b.worldX - FixedQ16.TUNNEL_ORIGIN_X) / FixedQ16.CHUNK_SIZE_METERS).toInt()
                        .coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
                    val bcz = kotlin.math.floor((b.worldZ - FixedQ16.TUNNEL_ORIGIN_Z) / FixedQ16.CHUNK_SIZE_METERS).toInt()
                        .coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
                    val bIdx = RouteGraph.barrierIndexOneBased(b.id).toLong()
                    val cIdx = cellIndex(bcx, bcz, 0, 2)
                    arr[cIdx] = (arr[cIdx] and (0x7L shl 20).inv()) or (bIdx shl 20) or BIT_BARRIER or BIT_RESERVED
                }
            }

            return arr
        }

        private fun stampRouteSegment(arr: LongArray, x0: Int, z0: Int, x1: Int, z1: Int, routeCode: Long) {
            var cx = x0
            var cz = z0
            val dx = x1 - x0
            val dz = z1 - z0
            val steps = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz))
            if (steps == 0) {
                val idx = cellIndex(cx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX), cz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX), 0, 2)
                arr[idx] = (arr[idx] and (0xFL shl 4).inv()) or (routeCode shl 4) or BIT_RESERVED
                return
            }
            var prevCx = cx
            var prevCz = cz
            for (s in 0..steps) {
                // Integer Bresenham-style linear interpolation (zero float)
                val nx = x0 + (dx * s) / steps
                val nz = z0 + (dz * s) / steps
                val cxc = nx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
                val czc = nz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
                val idx = cellIndex(cxc, czc, 0, 2)
                val existingCode = ((arr[idx] ushr 4) and 0xFL)
                // Prefer higher-priority lower code (METRO_MAIN = 1 beats SERVICE_TUNNEL = 4)
                if (existingCode == 0L || routeCode < existingCode) {
                    arr[idx] = (arr[idx] and (0xFL shl 4).inv()) or (routeCode shl 4)
                }
                arr[idx] = arr[idx] or BIT_RESERVED
                if (s > 0) {
                    val stepX = nx - prevCx
                    val stepZ = nz - prevCz
                    val prevIdx = cellIndex(prevCx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX), prevCz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX), 0, 2)
                    if (stepX > 0) {
                        setDir(arr, prevIdx, PackedReservationCell.DIR_E)
                        setDir(arr, idx, PackedReservationCell.DIR_W)
                    } else if (stepX < 0) {
                        setDir(arr, prevIdx, PackedReservationCell.DIR_W)
                        setDir(arr, idx, PackedReservationCell.DIR_E)
                    }
                    if (stepZ > 0) {
                        setDir(arr, prevIdx, PackedReservationCell.DIR_S)
                        setDir(arr, idx, PackedReservationCell.DIR_N)
                    } else if (stepZ < 0) {
                        setDir(arr, prevIdx, PackedReservationCell.DIR_N)
                        setDir(arr, idx, PackedReservationCell.DIR_S)
                    }
                }
                prevCx = nx
                prevCz = nz
            }
        }
    }
}
