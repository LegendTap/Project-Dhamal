package com.example.world

import com.example.world.blueprint.RegionCatalog
import kotlin.math.PI
import kotlin.math.abs

/**
 * Pure-Kotlin single source of truth for UNI 5D sunken flooded basins:
 * recessed `-1.00 m` floors, `0.42 m` deep water plane at `-0.58 m`,
 * modular 5-step placeholder stairs (`5 x 0.20 m` rise over `1.50 m` run),
 * and smooth C1-continuous bevelled ramp elevation sampling.
 *
 * Zero Android or Filament imports so JVM tests and future server/asset loaders
 * share identical coordinates and collision math.
 */
object FloodedBasinLayout {
    const val FLOODED_REGION_ID: String = "FLOODED_INFRASTRUCTURE"

    const val UPPER_FLOOR_Y: Float = 0.0f
    const val FLOODED_FLOOR_Y: Float = -1.00f
    const val WATER_SURFACE_Y: Float = -0.58f
    const val WATER_SLAB_THICKNESS_M: Float = 0.014f
    /** Exact center Y so box top face lands cleanly on [WATER_SURFACE_Y] (`-0.580 m`). */
    const val WATER_SLAB_CENTER_Y: Float = WATER_SURFACE_Y - WATER_SLAB_THICKNESS_M * 0.5f
    const val WATER_DEPTH_M: Float = WATER_SURFACE_Y - FLOODED_FLOOR_Y // 0.42 m

    const val STAIR_STEP_COUNT: Int = 5
    const val STAIR_STEP_RISE_M: Float = 0.20f
    const val STAIR_STEP_RUN_M: Float = 0.30f
    const val STAIR_TOTAL_RUN_M: Float = STAIR_STEP_COUNT * STAIR_STEP_RUN_M // 1.50 m
    const val STAIR_BEVEL_FRACTION: Float = 0.15f

    /**
     * Modular swap flag for placeholder concrete staircases.
     * Set `false` when mounting a custom stairs `.glb` at each [StairPortalAnchor].
     */
    const val PLACEHOLDER_STAIRS_ENABLED: Boolean = true

    const val MAX_WADING_DRAG: Float = 0.15f // 1.00x dry -> 0.85x at 0.42 m knee-deep water

    /**
     * Swappable transform anchor exported for every open `DRY <-> FLOODED` corridor portal.
     * [worldX], [worldZ] sit on the upper dry boundary line at the corridor centerline.
     * [facingYawDeg] points downward from the dry corridor into the flooded basin
     * (math convention: `0° = +X/EAST`, `90° = +Z/SOUTH`, `180° = -X/WEST`, `270° = -Z/NORTH`).
     */
    data class StairPortalAnchor(
        val worldX: Double,
        val worldZ: Double,
        val side: CardinalSide,
        val facingYawDeg: Float,
        val widthM: Float = (ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH * 2.0).toFloat(),
        val upperY: Float = UPPER_FLOOR_Y,
        val lowerY: Float = FLOODED_FLOOR_Y,
        val runM: Float = STAIR_TOTAL_RUN_M
    )

    data class StairStepSpec(
        val index: Int,
        val topY: Float,
        val bottomY: Float,
        val startDistM: Float,
        val endDistM: Float,
        val isSubmerged: Boolean
    )

    fun isRegionFlooded(regionId: String): Boolean = regionId == FLOODED_REGION_ID

    fun isChunkFlooded(cx: Int, cz: Int, district: DistrictType? = null): Boolean {
        val regionId = RegionCatalog.regionForChunk(cx, cz).id
        return isRegionFlooded(regionId) || district == DistrictType.FLOODED_MAINTENANCE
    }

    /**
     * Returns the 5 descending tread specs inside `[0.0, 1.50] m` of a `DRY -> FLOODED` opening.
     * - Steps 0..1 (`-0.20 m`, `-0.40 m`): dry upper steps (layer `0x01`).
     * - Steps 2..3 (`-0.60 m`, `-0.80 m`): submerged under `-0.58 m` water (layer `0x04`).
     * - Step 4 (`-1.00 m`): flush landing into basin floor (layer `0x04`).
     */
    fun buildStairStepSpecs(): List<StairStepSpec> = List(STAIR_STEP_COUNT) { idx ->
        val topY = UPPER_FLOOR_Y - (idx + 1) * STAIR_STEP_RISE_M
        val startDist = idx * STAIR_STEP_RUN_M
        val endDist = startDist + STAIR_STEP_RUN_M
        val isSubmerged = topY < WATER_SURFACE_Y
        val bottomY = if (isSubmerged) FLOODED_FLOOR_Y - 0.15f else FLOODED_FLOOR_Y
        StairStepSpec(
            index = idx,
            topY = topY,
            bottomY = bottomY,
            startDistM = startDist,
            endDistM = endDist,
            isSubmerged = isSubmerged
        )
    }

    /**
     * Smooth C1-continuous bevelled ramp profile mapping normalized run `t in [0, 1]`
     * to normalized drop `[0, 1]`. Zero slope at both top (`t=0`) and bottom (`t=1`) lips
     * so camera elevation transitions smoothly without snapping.
     */
    fun bevelledRampProgress(
        tRaw: Float,
        bevelFraction: Float = STAIR_BEVEL_FRACTION
    ): Float {
        val t = tRaw.coerceIn(0f, 1f)
        val b = bevelFraction.coerceIn(0.01f, 0.49f)
        val midSlope = 1f / (1f - b)
        return when {
            t <= 0f -> 0f
            t < b -> 0.5f * midSlope * (t * t) / b
            t <= 1f - b -> 0.5f * midSlope * b + midSlope * (t - b)
            t < 1f -> {
                val u = 1f - t
                1f - 0.5f * midSlope * (u * u) / b
            }
            else -> 1f
        }
    }

    /**
     * Collects every open `DRY <-> FLOODED` [StairPortalAnchor] belonging to [layout].
     * Returns an empty list for non-flooded chunks.
     */
    fun collectBoundaryStairAnchors(
        layout: ChunkLayout,
        isNeighborFlooded: (adjCx: Int, adjCz: Int) -> Boolean = { adjCx, adjCz ->
            isChunkFlooded(adjCx, adjCz)
        }
    ): List<StairPortalAnchor> {
        val cx = layout.coord.cx
        val cz = layout.coord.cz
        if (!isChunkFlooded(cx, cz, layout.district)) return emptyList()

        val originX = layout.chunkOriginX
        val originZ = layout.chunkOriginZ
        val chunkSize = ChunkLayoutGenerator.CHUNK_SIZE
        val widthM = (ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH * 2.0).toFloat()
        val anchors = ArrayList<StairPortalAnchor>(4)

        val northDry = !isNeighborFlooded(cx, cz - 1)
        val southDry = !isNeighborFlooded(cx, cz + 1)
        val westDry = !isNeighborFlooded(cx - 1, cz)
        val eastDry = !isNeighborFlooded(cx + 1, cz)

        for (i in 0 until ChunkLayoutGenerator.GRID_DIM) {
            if (northDry) {
                val cell = layout.getCell(i, 0)
                if (cell.isActive && cell.openN) {
                    anchors.add(
                        StairPortalAnchor(
                            worldX = originX + cell.localCenterX,
                            worldZ = originZ,
                            side = CardinalSide.NORTH,
                            facingYawDeg = 90f, // descends toward +Z
                            widthM = widthM
                        )
                    )
                }
            }
            if (southDry) {
                val cell = layout.getCell(i, ChunkLayoutGenerator.GRID_DIM - 1)
                if (cell.isActive && cell.openS) {
                    anchors.add(
                        StairPortalAnchor(
                            worldX = originX + cell.localCenterX,
                            worldZ = originZ + chunkSize,
                            side = CardinalSide.SOUTH,
                            facingYawDeg = 270f, // descends toward -Z
                            widthM = widthM
                        )
                    )
                }
            }
            if (westDry) {
                val cell = layout.getCell(0, i)
                if (cell.isActive && cell.openW) {
                    anchors.add(
                        StairPortalAnchor(
                            worldX = originX,
                            worldZ = originZ + cell.localCenterZ,
                            side = CardinalSide.WEST,
                            facingYawDeg = 0f, // descends toward +X
                            widthM = widthM
                        )
                    )
                }
            }
            if (eastDry) {
                val cell = layout.getCell(ChunkLayoutGenerator.GRID_DIM - 1, i)
                if (cell.isActive && cell.openE) {
                    anchors.add(
                        StairPortalAnchor(
                            worldX = originX + chunkSize,
                            worldZ = originZ + cell.localCenterZ,
                            side = CardinalSide.EAST,
                            facingYawDeg = 180f, // descends toward -X
                            widthM = widthM
                        )
                    )
                }
            }
        }
        return anchors
    }

    /**
     * Simple chunk-local floor elevation sampler matching the requested contract:
     * strictly `0.00 m` on dry chunks, smooth bevelled descent across `1.50 m` from any
     * open dry-neighbor boundary edge, and `-1.00 m` inside the flooded basin interior.
     */
    fun sampleGroundHeight(
        localX: Float,
        localZ: Float,
        chunkFlooded: Boolean,
        openBoundaryEdges: Set<CardinalSide>,
        chunkSize: Float = ChunkLayoutGenerator.CHUNK_SIZE.toFloat()
    ): Float {
        if (!chunkFlooded) return UPPER_FLOOR_Y
        if (openBoundaryEdges.isEmpty()) return FLOODED_FLOOR_Y

        var minDist = Float.POSITIVE_INFINITY
        if (CardinalSide.NORTH in openBoundaryEdges) minDist = minOf(minDist, localZ.coerceAtLeast(0f))
        if (CardinalSide.SOUTH in openBoundaryEdges) minDist = minOf(minDist, (chunkSize - localZ).coerceAtLeast(0f))
        if (CardinalSide.WEST in openBoundaryEdges) minDist = minOf(minDist, localX.coerceAtLeast(0f))
        if (CardinalSide.EAST in openBoundaryEdges) minDist = minOf(minDist, (chunkSize - localX).coerceAtLeast(0f))

        if (minDist >= STAIR_TOTAL_RUN_M) return FLOODED_FLOOR_Y
        val progress = bevelledRampProgress(minDist / STAIR_TOTAL_RUN_M)
        return UPPER_FLOOR_Y + (FLOODED_FLOOR_Y - UPPER_FLOOR_Y) * progress
    }

    /**
     * Opening-accurate world-space elevation sampler: only ramps up toward `0.00 m` when the
     * player is laterally aligned inside an actual open [StairPortalAnchor] corridor width.
     * Prevents false rising ramps against closed walls that happen to border a dry chunk.
     */
    fun sampleGroundHeightForAnchors(
        worldX: Double,
        worldZ: Double,
        chunkFlooded: Boolean,
        anchors: List<StairPortalAnchor>
    ): Float {
        if (!chunkFlooded) return UPPER_FLOOR_Y
        if (anchors.isEmpty()) return FLOODED_FLOOR_Y

        var bestY = FLOODED_FLOOR_Y
        for (i in anchors.indices) {
            val a = anchors[i]
            val halfSpan = a.widthM * 0.5 + 0.35 // slight margin so cheek grazing never snaps
            val distIntoBasin: Double = when (a.side) {
                CardinalSide.NORTH -> {
                    if (abs(worldX - a.worldX) > halfSpan) continue
                    worldZ - a.worldZ
                }
                CardinalSide.SOUTH -> {
                    if (abs(worldX - a.worldX) > halfSpan) continue
                    a.worldZ - worldZ
                }
                CardinalSide.WEST -> {
                    if (abs(worldZ - a.worldZ) > halfSpan) continue
                    worldX - a.worldX
                }
                CardinalSide.EAST -> {
                    if (abs(worldZ - a.worldZ) > halfSpan) continue
                    a.worldX - worldX
                }
            }
            if (distIntoBasin in 0.0..a.runM.toDouble()) {
                val p = bevelledRampProgress((distIntoBasin / a.runM.toDouble()).toFloat())
                val y = a.upperY + (a.lowerY - a.upperY) * p
                if (y > bestY) bestY = y
            } else if (distIntoBasin < 0.0 && distIntoBasin >= -0.25) {
                if (a.upperY > bestY) bestY = a.upperY
            }
        }
        return bestY
    }

    /** Returns `true` whenever ground elevation lies below the `-0.58 m` basin waterline. */
    fun isSubmerged(groundY: Float): Boolean = groundY < WATER_SURFACE_Y

    /** Physical water column depth above [groundY] in meters (`0.00 m` dry .. `0.42 m` deep basin). */
    fun waterDepthAt(groundY: Float): Float = (WATER_SURFACE_Y - groundY).coerceAtLeast(0f)

    /** Subtle gentle drag while wading (`1.00x` dry -> `0.85x` at `0.42 m` depth). */
    fun wadingSpeedMultiplier(depthM: Float): Float {
        if (depthM <= 0f) return 1.0f
        val frac = (depthM / WATER_DEPTH_M).coerceIn(0f, 1f)
        return 1.0f - frac * MAX_WADING_DRAG
    }

    /** Concise `POS DBG` diagnostic readout for phone QA verification. */
    fun formatDebugStatus(groundY: Float): String {
        val depth = waterDepthAt(groundY)
        return String.format(java.util.Locale.US, "BASIN: y=%.2f depth=%.2fm", groundY, depth)
    }

    /** Converts a [StairPortalAnchor] facing angle in degrees to radians (`0..2pi`). */
    fun anchorYawRad(anchor: StairPortalAnchor): Float =
        ((anchor.facingYawDeg * PI) / 180.0).toFloat()
}
