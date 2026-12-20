package com.example.world.render

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin placement and quad layout for Central Metro modular floor and wall lining
 * derived from `models/metro_floor_wall.glb` + seamless `textures/wall_plain.jpg`.
 *
 * Canonical scale = 1.0667 -> 3 tiles along Z = 16.0005 m (matches the 16 m cell grid).
 * Render-only skin: zero collider, floor-height, topology, golden-hash, or train-clearance changes.
 * Zero android.* or Filament imports so JVM tests verify every coordinate directly.
 *
 * Role separation:
 * - [ModularPieceRole.PLATFORM_EDGE_FLOOR]: yellow tactile strip + curb lip ONLY on rail-facing
 *   platform edges (supports mirroring for island platforms), carved >= 0.50 m clear of doorways/portals.
 * - [ModularPieceRole.PLAIN_FLOOR]: clean light-tile UV island (`v in [0.0375, 0.6922]`, 0.0% yellow)
 *   covering the concourse and doorway clear-zones.
 * - [ModularPieceRole.WALL_ACCENT]: full `ParedesModulares` panel (1 module = 5.3335 m) framing
 *   station mouths only (east portal, north portal, south shutter).
 * - [ModularPieceRole.WALL_PLAIN]: seamless `textures/wall_plain.jpg` (316x1064, 0.00% green) on
 *   all long perimeter wall runs with repeating UVs sized to physical tile dimensions.
 */
data class LiningQuadSpec(
    val role: ModularPieceRole,
    val cellZIndex: Int,
    val subTag: String,
    val x0: Float, val y0: Float, val z0: Float, val u0: Float, val v0: Float,
    val x1: Float, val y1: Float, val z1: Float, val u1: Float, val v1: Float,
    val x2: Float, val y2: Float, val z2: Float, val u2: Float, val v2: Float,
    val x3: Float, val y3: Float, val z3: Float, val u3: Float, val v3: Float,
    val nx: Float, val ny: Float, val nz: Float,
    val tx: Float, val ty: Float, val tz: Float
) {
    val minX: Float get() = min(min(x0, x1), min(x2, x3))
    val maxX: Float get() = max(max(x0, x1), max(x2, x3))
    val minY: Float get() = min(min(y0, y1), min(y2, y3))
    val maxY: Float get() = max(max(y0, y1), max(y2, y3))
    val minZ: Float get() = min(min(z0, z1), min(z2, z3))
    val maxZ: Float get() = max(max(z0, z1), max(z2, z3))
}

data class WallRunSegment(
    val tag: String,
    val axisAlongZ: Boolean,
    val fixedCoord: Float,
    val normalX: Float,
    val normalZ: Float,
    val spanStart: Float,
    val spanEnd: Float,
    val baseY: Float = MetroModularLiningLayout.WALL_BASE_Y,
    val topY: Float = MetroModularLiningLayout.EAST_WALL_TOP_Y
)

data class PlatformEdgeRun(
    val tag: String,
    val edgeX: Float,
    val side: PlatformEdgeSide,
    val zStart: Float,
    val zEnd: Float
)

data class MetroLiningDebugSnapshot(
    val enabled: Boolean = true,
    val status: String = "IDLE",
    val scale: Float = MetroModularLiningLayout.CANONICAL_SCALE,
    val loadTimeMs: Long = 0L,
    val shaVerifyMs: Long = 0L,
    val diskBytes: Int = MetroModularAssetCache.EXPECTED_BYTES + MetroModularLiningLayout.WALL_PLAIN_EXPECTED_BYTES,
    val estimatedGpuMipsBytes: Long =
        MetroLiningMaterialPresets.ESTIMATED_GLB_TEXTURES_GPU_MIPS_BYTES + MetroModularLiningLayout.WALL_PLAIN_ESTIMATED_GPU_MIPS_BYTES,
    val drawCalls: Int = 0,
    val edgeFloorTriangles: Int = 0,
    val plainFloorTriangles: Int = 0,
    val wallAccentTriangles: Int = 0,
    val wallPlainTriangles: Int = 0,
    val cellCount: Int = 0,
    val mipsOkCount: Int = 0,
    val mipsTotalCount: Int = 0,
    val usedRoles: List<ModularPieceRole> = emptyList(),
    val excludedRoles: List<ModularPieceRole> = listOf(ModularPieceRole.TRACK_BED, ModularPieceRole.CEILING),
    val error: String? = null
) {
    val floorTriangles: Int get() = edgeFloorTriangles + plainFloorTriangles
    val wallTriangles: Int get() = wallAccentTriangles + wallPlainTriangles
    val totalTriangles: Int get() = floorTriangles + wallTriangles
}

object MetroModularLiningLayout {
    const val CANONICAL_SCALE = 1.0667f
    const val RAW_TILE_REPEAT_M = 5.0f
    const val TILE_REPEAT_M = RAW_TILE_REPEAT_M * CANONICAL_SCALE // 5.3335 m (3 tiles = 16.0005 m)

    /** Mandatory exclusion margin keeping yellow tactile strips >= 0.50 m away from doorways/portals. */
    const val DOORWAY_PORTAL_CLEARANCE_M = 0.50f

    // Central Metro floor bounds (matching StationGeometryLayout.station_floor)
    const val FLOOR_MIN_X = -1.50f
    const val FLOOR_MAX_X = 42.50f
    const val FLOOR_MIN_Z = -36.0f
    const val FLOOR_MAX_Z = 36.0f
    const val FLOOR_TOP_Y = 0.0f

    // SueloModular measured UV + strip widths (raw meters scaled by CANONICAL_SCALE)
    const val CURB_WIDTH_M = 0.142f * CANONICAL_SCALE        // 0.1515 m
    const val TACTILE_WIDTH_M = 0.519f * CANONICAL_SCALE     // 0.5536 m
    const val EDGE_STRIP_TOTAL_WIDTH_M = CURB_WIDTH_M + TACTILE_WIDTH_M // 0.7051 m
    const val TILE_STRIP_WIDTH_M = 3.339f * CANONICAL_SCALE  // 3.5617 m

    const val CURB_U_MIN = 0.0050f
    const val CURB_U_MAX = 0.9950f
    const val CURB_V_TRACK = 0.9710f
    const val CURB_V_INNER = 0.9456f

    const val TACTILE_U_MIN = 0.0050f
    const val TACTILE_U_MAX = 0.9759f
    const val TACTILE_V_TRACK = 0.8037f
    const val TACTILE_V_INNER = 0.7029f

    // Clean light tile UV island (verified 0.000% yellow with MaterialBuilder.flipUV(false);
    // 13 px safety margin before tactile yellow rows starting at y=709 / v=0.6924).
    const val FLOOR_U_MIN = 0.0050f
    const val FLOOR_U_MAX = 0.9854f
    const val FLOOR_V_TRACK = 0.6800f
    const val FLOOR_V_EAST = 0.0375f

    // Exact StationGeometryLayout inner wall heights:
    // - Ceiling underside: station_ceiling cy=9.45, sy=0.50 -> 9.20 m (exposed on East wall between girders)
    // - End girder soffit: station_girder_±36 cy=8.75, sy=0.90 -> 8.30 m (protrudes inward on North/South walls)
    const val WALL_BASE_Y = 0.0f
    const val WALL_HEIGHT_M = 3.0049f * CANONICAL_SCALE      // legacy single-panel metric (3.2053 m)
    const val EAST_WALL_TOP_Y = 9.20f
    const val NORTH_SOUTH_WALL_TOP_Y = 8.30f
    const val PORTAL_LINTEL_BASE_Y = 4.80f
    const val SOUTH_SHUTTER_LINTEL_BASE_Y = 3.80f
    const val WALL_INSET_M = 0.02f                           // flush inside wall face, zero z-fighting

    // WALL_ACCENT uses an in-memory clean crop of IMG 3 (BAY2_TOP: 51x144 px, 3x17px cols, 16x9px rows)
    // guaranteeing 0.000% green posts/strips and 0.000% grey diagonal corner wedge.
    // Slightly bolder architectural tile (0.200 m/row vs WALL_PLAIN 0.184 m/row) framing the 6 mouths.
    const val WALL_ACCENT_TILE_HEIGHT_M = 3.20f
    const val WALL_ACCENT_TILE_WIDTH_M =
        WALL_ACCENT_TILE_HEIGHT_M * (MetroLiningMaterialPresets.WALL_ACCENT_CROP_W.toFloat() / MetroLiningMaterialPresets.WALL_ACCENT_CROP_H.toFloat())
    const val WALL_U_MIN = 0.0f
    const val WALL_U_MAX = 1.0f
    const val WALL_V_BOTTOM = 1.0f
    const val WALL_V_TOP = 0.0f

    // Seamless cropped plain wall texture (allowlisted textures/wall_plain.jpg, 0.00% green)
    const val WALL_PLAIN_TEXTURE_PATH = "textures/wall_plain.jpg"
    const val WALL_PLAIN_EXPECTED_BYTES = 35_340
    const val WALL_PLAIN_EXPECTED_SHA256 =
        "6882be848e93bf8562366585ae1611f24b2e37aa1635aa967bbef83f2e77be0d"
    const val WALL_PLAIN_TEX_WIDTH_PX = 316
    const val WALL_PLAIN_TEX_HEIGHT_PX = 1064

    /**
     * ESTIMATE ONLY: 316 * 1064 * 4 * (4/3) mip chain ≈ 1,793,195 B (~1.71 MiB).
     * Worst-case power-of-two driver padding (512x2048) ≈ 5,592,405 B (~5.33 MiB).
     */
    const val WALL_PLAIN_ESTIMATED_GPU_MIPS_BYTES = 1_793_195L

    /**
     * Physical tile repeat size for `wall_plain.jpg` scaled up 1.80x from legacy 3.2053 m
     * (aspect ratio locked to 316/1064 so masonry bricks stay undistorted: 0.184 m/row).
     */
    const val WALL_PLAIN_SCALE_MULTIPLIER = 1.80f
    const val WALL_PLAIN_TILE_HEIGHT_M = WALL_HEIGHT_M * WALL_PLAIN_SCALE_MULTIPLIER
    const val WALL_PLAIN_TILE_WIDTH_M = WALL_PLAIN_TILE_HEIGHT_M * (WALL_PLAIN_TEX_WIDTH_PX.toFloat() / WALL_PLAIN_TEX_HEIGHT_PX.toFloat())

    /** Static StationGeometryLayout tags hidden when MOD LINING is ON to prevent z-fighting. */
    val COVERED_FLOOR_TAGS: Set<String> = setOf("station_floor", "platform_tactile_strip")

    /** 5 Ring-0 Z-bands aligned to 16 m cells spanning [-36, +36]. */
    val CELL_BANDS: List<Triple<Int, Float, Float>> = listOf(
        Triple(-2, -36.0f, -24.0f),
        Triple(-1, -24.0f, -8.0f),
        Triple(0, -8.0f, 8.0f),
        Triple(1, 8.0f, 24.0f),
        Triple(2, 24.0f, 36.0f)
    )

    /**
     * Stage 2 WALL_ACCENT runs: 6 full-height mouth panels (5.3335 m wide, y=0 -> soffit)
     * plus 3 matching lintels above East/North portals and BAR_SOUTH_SHUTTER.
     * Kept strictly clear of portal openings, shutter collar, and SOUTH SEALED (z=35.70).
     */
    val WALL_ACCENT_SEGMENTS: List<WallRunSegment> = listOf(
        WallRunSegment("east_mouth_n", axisAlongZ = true, fixedCoord = 42.50f - WALL_INSET_M, normalX = -1f, normalZ = 0f, spanStart = -3.0f - TILE_REPEAT_M, spanEnd = -3.0f, baseY = WALL_BASE_Y, topY = EAST_WALL_TOP_Y),
        WallRunSegment("east_mouth_s", axisAlongZ = true, fixedCoord = 42.50f - WALL_INSET_M, normalX = -1f, normalZ = 0f, spanStart = 3.0f, spanEnd = 3.0f + TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = EAST_WALL_TOP_Y),
        WallRunSegment("east_lintel", axisAlongZ = true, fixedCoord = 42.50f - WALL_INSET_M, normalX = -1f, normalZ = 0f, spanStart = -3.0f, spanEnd = 3.0f, baseY = PORTAL_LINTEL_BASE_Y, topY = EAST_WALL_TOP_Y),
        WallRunSegment("north_mouth_w", axisAlongZ = false, fixedCoord = -36.00f + WALL_INSET_M, normalX = 0f, normalZ = 1f, spanStart = 17.00f - TILE_REPEAT_M, spanEnd = 17.00f, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("north_mouth_e", axisAlongZ = false, fixedCoord = -36.00f + WALL_INSET_M, normalX = 0f, normalZ = 1f, spanStart = 23.00f, spanEnd = 23.00f + TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("north_lintel", axisAlongZ = false, fixedCoord = -36.00f + WALL_INSET_M, normalX = 0f, normalZ = 1f, spanStart = 17.00f, spanEnd = 23.00f, baseY = PORTAL_LINTEL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("south_mouth_w", axisAlongZ = false, fixedCoord = 36.00f - WALL_INSET_M, normalX = 0f, normalZ = -1f, spanStart = 17.10f - TILE_REPEAT_M, spanEnd = 17.10f, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("south_mouth_e", axisAlongZ = false, fixedCoord = 36.00f - WALL_INSET_M, normalX = 0f, normalZ = -1f, spanStart = 22.90f, spanEnd = 22.90f + TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("south_lintel", axisAlongZ = false, fixedCoord = 36.00f - WALL_INSET_M, normalX = 0f, normalZ = -1f, spanStart = 17.10f, spanEnd = 22.90f, baseY = SOUTH_SHUTTER_LINTEL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y)
    )

    /**
     * Stage 2 WALL_PLAIN long runs (seamless `textures/wall_plain.jpg`, 0.00% green).
     * Covers every long wall bay outside the 6 station-mouth accent panels from y=0 to soffit.
     */
    val WALL_PLAIN_SEGMENTS: List<WallRunSegment> = listOf(
        WallRunSegment("east_plain_n", axisAlongZ = true, fixedCoord = 42.50f - WALL_INSET_M, normalX = -1f, normalZ = 0f, spanStart = -36.0f, spanEnd = -3.0f - TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = EAST_WALL_TOP_Y),
        WallRunSegment("east_plain_s", axisAlongZ = true, fixedCoord = 42.50f - WALL_INSET_M, normalX = -1f, normalZ = 0f, spanStart = 3.0f + TILE_REPEAT_M, spanEnd = 36.0f, baseY = WALL_BASE_Y, topY = EAST_WALL_TOP_Y),
        WallRunSegment("north_plain_w", axisAlongZ = false, fixedCoord = -36.00f + WALL_INSET_M, normalX = 0f, normalZ = 1f, spanStart = -1.26f, spanEnd = 17.00f - TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("north_plain_e", axisAlongZ = false, fixedCoord = -36.00f + WALL_INSET_M, normalX = 0f, normalZ = 1f, spanStart = 23.00f + TILE_REPEAT_M, spanEnd = 42.50f, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("south_plain_w", axisAlongZ = false, fixedCoord = 36.00f - WALL_INSET_M, normalX = 0f, normalZ = -1f, spanStart = -1.26f, spanEnd = 17.10f - TILE_REPEAT_M, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y),
        WallRunSegment("south_plain_e", axisAlongZ = false, fixedCoord = 36.00f - WALL_INSET_M, normalX = 0f, normalZ = -1f, spanStart = 22.90f + TILE_REPEAT_M, spanEnd = 42.50f, baseY = WALL_BASE_Y, topY = NORTH_SOUTH_WALL_TOP_Y)
    )

    fun cellIndexForZ(z: Float): Int = when {
        z < -24.0f -> -2
        z < -8.0f -> -1
        z < 8.0f -> 0
        z < 24.0f -> 1
        else -> 2
    }

    fun buildCentralMetroEdgeRuns(doorwayBaysZ: List<Pair<Double, Double>>): List<PlatformEdgeRun> {
        val sortedExclusions = doorwayBaysZ
            .map { (z0, z1) -> (z0.toFloat() - DOORWAY_PORTAL_CLEARANCE_M) to (z1.toFloat() + DOORWAY_PORTAL_CLEARANCE_M) }
            .sortedBy { it.first }

        val runs = ArrayList<PlatformEdgeRun>(sortedExclusions.size + 1)
        var cursor = FLOOR_MIN_Z
        var idx = 1
        for ((exMin, exMax) in sortedExclusions) {
            val segEnd = min(exMin, FLOOR_MAX_Z)
            if (segEnd - cursor > 1e-3f) {
                runs.add(PlatformEdgeRun("rail_edge_w_$idx", FLOOR_MIN_X, PlatformEdgeSide.WEST_FACING_RAILS, cursor, segEnd))
                idx++
            }
            cursor = max(cursor, exMax)
        }
        if (FLOOR_MAX_Z - cursor > 1e-3f) {
            runs.add(PlatformEdgeRun("rail_edge_w_$idx", FLOOR_MIN_X, PlatformEdgeSide.WEST_FACING_RAILS, cursor, FLOOR_MAX_Z))
        }
        return runs
    }

    fun buildDoorwayClearZones(doorwayBaysZ: List<Pair<Double, Double>>): List<Pair<Float, Float>> =
        doorwayBaysZ
            .map { (z0, z1) ->
                max(FLOOR_MIN_Z, z0.toFloat() - DOORWAY_PORTAL_CLEARANCE_M) to
                    min(FLOOR_MAX_Z, z1.toFloat() + DOORWAY_PORTAL_CLEARANCE_M)
            }
            .sortedBy { it.first }

    fun buildPlatformEdgeFloorQuads(edgeRuns: List<PlatformEdgeRun>): List<LiningQuadSpec> {
        require(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.PLATFORM_EDGE_FLOOR))
        val out = ArrayList<LiningQuadSpec>(64)

        for (run in edgeRuns) {
            for ((cellIdx, bandMinZ, bandMaxZ) in CELL_BANDS) {
                val cStart = max(run.zStart, bandMinZ)
                val cEnd = min(run.zEnd, bandMaxZ)
                if (cEnd - cStart <= 1e-4f) continue

                var z0 = cStart
                while (z0 < cEnd - 1e-4f) {
                    val rawPhase = (z0 - run.zStart) % TILE_REPEAT_M
                    val phase = if (TILE_REPEAT_M - rawPhase < 1e-4f) 0f else rawPhase
                    val remainInTile = TILE_REPEAT_M - phase
                    val z1 = min(z0 + remainInTile, cEnd)
                    val u0Frac = phase / TILE_REPEAT_M
                    val u1Frac = (phase + (z1 - z0)) / TILE_REPEAT_M

                    val curbU0 = CURB_U_MIN + (CURB_U_MAX - CURB_U_MIN) * u0Frac
                    val curbU1 = CURB_U_MIN + (CURB_U_MAX - CURB_U_MIN) * u1Frac
                    val tacU0 = TACTILE_U_MIN + (TACTILE_U_MAX - TACTILE_U_MIN) * u0Frac
                    val tacU1 = TACTILE_U_MIN + (TACTILE_U_MAX - TACTILE_U_MIN) * u1Frac

                    when (run.side) {
                        PlatformEdgeSide.WEST_FACING_RAILS -> {
                            val curbX0 = run.edgeX
                            val curbX1 = curbX0 + CURB_WIDTH_M
                            val tacX1 = curbX1 + TACTILE_WIDTH_M
                            addFloorQuad(
                                out, ModularPieceRole.PLATFORM_EDGE_FLOOR, cellIdx, "${run.tag}_curb",
                                curbX0, curbX1, z0, z1, curbU0, curbU1, CURB_V_TRACK, CURB_V_INNER
                            )
                            addFloorQuad(
                                out, ModularPieceRole.PLATFORM_EDGE_FLOOR, cellIdx, "${run.tag}_tactile",
                                curbX1, tacX1, z0, z1, tacU0, tacU1, TACTILE_V_TRACK, TACTILE_V_INNER
                            )
                        }
                        PlatformEdgeSide.EAST_FACING_RAILS -> {
                            val curbX1 = run.edgeX
                            val curbX0 = curbX1 - CURB_WIDTH_M
                            val tacX0 = curbX0 - TACTILE_WIDTH_M
                            addFloorQuad(
                                out, ModularPieceRole.PLATFORM_EDGE_FLOOR, cellIdx, "${run.tag}_curb",
                                curbX0, curbX1, z0, z1, curbU0, curbU1, CURB_V_INNER, CURB_V_TRACK
                            )
                            addFloorQuad(
                                out, ModularPieceRole.PLATFORM_EDGE_FLOOR, cellIdx, "${run.tag}_tactile",
                                tacX0, curbX0, z0, z1, tacU0, tacU1, TACTILE_V_INNER, TACTILE_V_TRACK
                            )
                        }
                    }
                    z0 = z1
                }
            }
        }
        return out
    }

    fun buildPlainFloorQuads(doorwayBaysZ: List<Pair<Double, Double>>): List<LiningQuadSpec> {
        require(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.PLAIN_FLOOR))
        val out = ArrayList<LiningQuadSpec>(256)
        val innerX = FLOOR_MIN_X + EDGE_STRIP_TOTAL_WIDTH_M
        val clearZones = buildDoorwayClearZones(doorwayBaysZ)

        for ((cellIdx, bandMinZ, bandMaxZ) in CELL_BANDS) {
            var zStart = bandMinZ
            while (zStart < bandMaxZ - 1e-4f) {
                val zEnd = min(zStart + TILE_REPEAT_M, bandMaxZ)
                val zFrac = (zEnd - zStart) / TILE_REPEAT_M
                val uMax = FLOOR_U_MIN + (FLOOR_U_MAX - FLOOR_U_MIN) * zFrac

                var xStart = innerX
                while (xStart < FLOOR_MAX_X - 1e-4f) {
                    val xEnd = min(xStart + TILE_STRIP_WIDTH_M, FLOOR_MAX_X)
                    val xFrac = (xEnd - xStart) / TILE_STRIP_WIDTH_M
                    addFloorQuad(
                        out, ModularPieceRole.PLAIN_FLOOR, cellIdx, "plain_tile",
                        xStart, xEnd, zStart, zEnd,
                        FLOOR_U_MIN, uMax,
                        FLOOR_V_TRACK, FLOOR_V_TRACK + (FLOOR_V_EAST - FLOOR_V_TRACK) * xFrac
                    )
                    xStart = xEnd
                }
                zStart = zEnd
            }

            for ((czMin, czMax) in clearZones) {
                val z0 = max(czMin, bandMinZ)
                val z1 = min(czMax, bandMaxZ)
                if (z1 - z0 <= 1e-4f) continue
                val zFrac = ((z1 - z0) / TILE_REPEAT_M).coerceAtMost(1f)
                val xFrac = EDGE_STRIP_TOTAL_WIDTH_M / TILE_STRIP_WIDTH_M
                addFloorQuad(
                    out, ModularPieceRole.PLAIN_FLOOR, cellIdx, "doorway_plain_tile",
                    FLOOR_MIN_X, innerX, z0, z1,
                    FLOOR_U_MIN, FLOOR_U_MIN + (FLOOR_U_MAX - FLOOR_U_MIN) * zFrac,
                    FLOOR_V_TRACK, FLOOR_V_TRACK + (FLOOR_V_EAST - FLOOR_V_TRACK) * xFrac
                )
            }
        }
        return out
    }

    /** Stage 2: Builds full-height [ModularPieceRole.WALL_ACCENT] mouth panels + lintels (cropped seamless tile). */
    fun buildWallAccentQuads(): List<LiningQuadSpec> {
        require(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.WALL_ACCENT))
        val out = ArrayList<LiningQuadSpec>(16)
        for (seg in WALL_ACCENT_SEGMENTS) {
            emitWallSegment(
                out = out,
                seg = seg,
                role = ModularPieceRole.WALL_ACCENT,
                tileWidthM = WALL_ACCENT_TILE_WIDTH_M,
                tileHeightM = WALL_ACCENT_TILE_HEIGHT_M,
                repeating = true,
                uMin = WALL_U_MIN,
                uMax = WALL_U_MAX
            )
        }
        return out
    }

    /**
     * Stage 2: Builds full-height [ModularPieceRole.WALL_PLAIN] long runs textured with `textures/wall_plain.jpg`
     * using repeating UVs scaled to [WALL_PLAIN_TILE_WIDTH_M] x [WALL_PLAIN_TILE_HEIGHT_M].
     */
    fun buildWallPlainQuads(): List<LiningQuadSpec> {
        require(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.WALL_PLAIN))
        val out = ArrayList<LiningQuadSpec>(24)
        for (seg in WALL_PLAIN_SEGMENTS) {
            emitWallSegment(
                out = out,
                seg = seg,
                role = ModularPieceRole.WALL_PLAIN,
                tileWidthM = WALL_PLAIN_TILE_WIDTH_M,
                tileHeightM = WALL_PLAIN_TILE_HEIGHT_M,
                repeating = true,
                uMin = 0f,
                uMax = 1f
            )
        }
        return out
    }

    private fun emitWallSegment(
        out: MutableList<LiningQuadSpec>,
        seg: WallRunSegment,
        role: ModularPieceRole,
        tileWidthM: Float,
        tileHeightM: Float,
        repeating: Boolean,
        uMin: Float,
        uMax: Float
    ) {
        val baseY = seg.baseY
        val topY = seg.topY
        val vTop = 0f
        val vBottom = (topY - baseY) / tileHeightM
        if (seg.axisAlongZ) {
            for ((cellIdx, bandMinZ, bandMaxZ) in CELL_BANDS) {
                val cStart = max(seg.spanStart, bandMinZ)
                val cEnd = min(seg.spanEnd, bandMaxZ)
                if (cEnd - cStart <= 1e-4f) continue
                val x = seg.fixedCoord
                if (repeating) {
                    val u0 = (cStart - seg.spanStart) / tileWidthM
                    val u1 = (cEnd - seg.spanStart) / tileWidthM
                    out.add(
                        LiningQuadSpec(
                            role = role, cellZIndex = cellIdx, subTag = seg.tag,
                            x0 = x, y0 = baseY, z0 = cStart, u0 = u0, v0 = vBottom,
                            x1 = x, y1 = baseY, z1 = cEnd, u1 = u1, v1 = vBottom,
                            x2 = x, y2 = topY, z2 = cEnd, u2 = u1, v2 = vTop,
                            x3 = x, y3 = topY, z3 = cStart, u3 = u0, v3 = vTop,
                            nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = 0f, ty = 0f, tz = 1f
                        )
                    )
                } else {
                    var z0 = cStart
                    while (z0 < cEnd - 1e-4f) {
                        val z1 = min(z0 + tileWidthM, cEnd)
                        val u1 = uMin + (uMax - uMin) * ((z1 - z0) / tileWidthM)
                        out.add(
                            LiningQuadSpec(
                                role = role, cellZIndex = cellIdx, subTag = seg.tag,
                                x0 = x, y0 = baseY, z0 = z0, u0 = uMin, v0 = vBottom,
                                x1 = x, y1 = baseY, z1 = z1, u1 = u1, v1 = vBottom,
                                x2 = x, y2 = topY, z2 = z1, u2 = u1, v2 = vTop,
                                x3 = x, y3 = topY, z3 = z0, u3 = uMin, v3 = vTop,
                                nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = 0f, ty = 0f, tz = 1f
                            )
                        )
                        z0 = z1
                    }
                }
            }
        } else {
            val cellIdx = cellIndexForZ(seg.fixedCoord)
            val z = seg.fixedCoord
            if (repeating) {
                val uLen = (seg.spanEnd - seg.spanStart) / tileWidthM
                if (seg.normalZ > 0f) {
                    out.add(
                        LiningQuadSpec(
                            role = role, cellZIndex = cellIdx, subTag = seg.tag,
                            x0 = seg.spanStart, y0 = baseY, z0 = z, u0 = 0f, v0 = vBottom,
                            x1 = seg.spanEnd, y1 = baseY, z1 = z, u1 = uLen, v1 = vBottom,
                            x2 = seg.spanEnd, y2 = topY, z2 = z, u2 = uLen, v2 = vTop,
                            x3 = seg.spanStart, y3 = topY, z3 = z, u3 = 0f, v3 = vTop,
                            nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = 1f, ty = 0f, tz = 0f
                        )
                    )
                } else {
                    out.add(
                        LiningQuadSpec(
                            role = role, cellZIndex = cellIdx, subTag = seg.tag,
                            x0 = seg.spanEnd, y0 = baseY, z0 = z, u0 = 0f, v0 = vBottom,
                            x1 = seg.spanStart, y1 = baseY, z1 = z, u1 = uLen, v1 = vBottom,
                            x2 = seg.spanStart, y2 = topY, z2 = z, u2 = uLen, v2 = vTop,
                            x3 = seg.spanEnd, y3 = topY, z3 = z, u3 = 0f, v3 = vTop,
                            nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = -1f, ty = 0f, tz = 0f
                        )
                    )
                }
            } else {
                var x0 = seg.spanStart
                while (x0 < seg.spanEnd - 1e-4f) {
                    val x1 = min(x0 + tileWidthM, seg.spanEnd)
                    val u1 = uMin + (uMax - uMin) * ((x1 - x0) / tileWidthM)
                    if (seg.normalZ > 0f) {
                        out.add(
                            LiningQuadSpec(
                                role = role, cellZIndex = cellIdx, subTag = seg.tag,
                                x0 = x0, y0 = baseY, z0 = z, u0 = uMin, v0 = vBottom,
                                x1 = x1, y1 = baseY, z1 = z, u1 = u1, v1 = vBottom,
                                x2 = x1, y2 = topY, z2 = z, u2 = u1, v2 = vTop,
                                x3 = x0, y3 = topY, z3 = z, u3 = uMin, v3 = vTop,
                                nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = 1f, ty = 0f, tz = 0f
                            )
                        )
                    } else {
                        out.add(
                            LiningQuadSpec(
                                role = role, cellZIndex = cellIdx, subTag = seg.tag,
                                x0 = x1, y0 = baseY, z0 = z, u0 = uMin, v0 = vBottom,
                                x1 = x0, y1 = baseY, z1 = z, u1 = u1, v1 = vBottom,
                                x2 = x0, y2 = topY, z2 = z, u2 = u1, v2 = vTop,
                                x3 = x1, y3 = topY, z3 = z, u3 = uMin, v3 = vTop,
                                nx = seg.normalX, ny = 0f, nz = seg.normalZ, tx = -1f, ty = 0f, tz = 0f
                            )
                        )
                    }
                    x0 = x1
                }
            }
        }
    }

    /** Returns combined active gameplay placement output (strictly allowed roles only). */
    fun buildAllGameplayQuads(doorwayBaysZ: List<Pair<Double, Double>>): List<LiningQuadSpec> {
        val all = ArrayList<LiningQuadSpec>(320)
        all.addAll(buildPlatformEdgeFloorQuads(buildCentralMetroEdgeRuns(doorwayBaysZ)))
        all.addAll(buildPlainFloorQuads(doorwayBaysZ))
        all.addAll(buildWallAccentQuads())
        all.addAll(buildWallPlainQuads())
        return all.filter { MetroModularRoleCatalog.isAllowedInGameplay(it.role) }
    }

    private fun addFloorQuad(
        out: MutableList<LiningQuadSpec>,
        role: ModularPieceRole,
        cellIdx: Int,
        subTag: String,
        xMin: Float,
        xMax: Float,
        zMin: Float,
        zMax: Float,
        uMin: Float,
        uMax: Float,
        vWest: Float,
        vEast: Float
    ) {
        if (xMax - xMin <= 1e-4f || zMax - zMin <= 1e-4f) return
        out.add(
            LiningQuadSpec(
                role = role,
                cellZIndex = cellIdx,
                subTag = subTag,
                x0 = xMin, y0 = FLOOR_TOP_Y, z0 = zMin, u0 = uMin, v0 = vWest,
                x1 = xMin, y1 = FLOOR_TOP_Y, z1 = zMax, u1 = uMax, v1 = vWest,
                x2 = xMax, y2 = FLOOR_TOP_Y, z2 = zMax, u2 = uMax, v2 = vEast,
                x3 = xMax, y3 = FLOOR_TOP_Y, z3 = zMin, u3 = uMin, v3 = vEast,
                nx = 0f, ny = 1f, nz = 0f,
                tx = 0f, ty = 0f, tz = 1f
            )
        )
    }

    fun overlaps(aMin: Float, aMax: Float, bMin: Float, bMax: Float, eps: Float = 1e-4f): Boolean =
        min(aMax, bMax) - max(aMin, bMin) > eps

    fun normalLengthError(q: LiningQuadSpec): Float {
        val len = sqrt(q.nx * q.nx + q.ny * q.ny + q.nz * q.nz)
        return abs(len - 1f)
    }
}
