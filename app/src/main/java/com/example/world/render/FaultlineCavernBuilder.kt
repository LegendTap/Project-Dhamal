package com.example.world.render

import com.example.world.AabbCollider
import com.example.world.blueprint.FixedQ16
import com.example.world.blueprint.GeologyCatalog
import com.example.world.blueprint.RenderTier
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin architectural & geological proof of concept for Phase 5E-1:
 * FAULTLINE_CAVERN along GEO_RIFT_FAULTLINE_S (T2 <-> T3 railway breach).
 *
 * World-space contract (fixed Y independent of active RenderTier):
 * - Footprint: cx in [12, 13], cz in [15, 16] => X=[810.5, 938.5], Z=[920.0, 1048.0] (128x128 m).
 * - T2 main railway viaduct deck: Y = -12.0 m (RouteGraph node FAULTLINE_CAVERN at (842.5, 1016.0)).
 * - VL_FAULT_DROP pad: (834.5, 1008.0) connected via catwalk to (842.5, 1016.0), switchback stairs to T3.
 * - T3 lower rift relay/observation gallery: Y = -24.0 m.
 * - Deep fault fissure floor: Y = -40.0 m; irregular natural ceiling: Y = +10.0..+24.0 m.
 * - Zero standing flooded water (hasStandingWater = false, seepageLevelQ16 = 8192).
 * - Far-shell macro proxy extends N-S along fault strike across Z=[804.0, 1164.0] (360 m total).
 */
object FaultlineCavernBuilder {

    const val LANDMARK_ID = "FAULTLINE_CAVERN"
    const val MIN_CX = 12
    const val MAX_CX = 13
    const val MIN_CZ = 15
    const val MAX_CZ = 16

    const val MIN_X = FixedQ16.TUNNEL_ORIGIN_X + MIN_CX * FixedQ16.CHUNK_SIZE_METERS      // 810.5
    const val MAX_X = FixedQ16.TUNNEL_ORIGIN_X + (MAX_CX + 1) * FixedQ16.CHUNK_SIZE_METERS // 938.5
    const val MIN_Z = FixedQ16.TUNNEL_ORIGIN_Z + MIN_CZ * FixedQ16.CHUNK_SIZE_METERS      // 920.0
    const val MAX_Z = FixedQ16.TUNNEL_ORIGIN_Z + (MAX_CZ + 1) * FixedQ16.CHUNK_SIZE_METERS // 1048.0

    const val CENTER_X = (MIN_X + MAX_X) * 0.5 // 874.5
    const val CENTER_Z = (MIN_Z + MAX_Z) * 0.5 // 984.0
    const val SPAN_X = MAX_X - MIN_X           // 128.0
    const val SPAN_Z = MAX_Z - MIN_Z           // 128.0

    // Exact blueprint coordinates
    const val ROUTE_NODE_X = 842.5
    const val ROUTE_NODE_Z = 1016.0
    const val BRIDGE_Z = 1016.0
    const val VL_PAD_X = 834.5
    const val VL_PAD_Z = 1008.0

    // Fixed world Y datum (invariant across RenderTier.T2 and RenderTier.T3)
    const val T2_DECK_Y = -12.0      // RenderTier.T2.physicalY
    const val T3_GALLERY_Y = -24.0   // RenderTier.T3.physicalY
    const val LEVEL2_Y = -7.2        // T2 + 4.8 m upper maintenance gantry / relay mezzanine
    const val MID_LANDING_Y = -18.0  // VL_FAULT_DROP switchback mid-landing
    const val CHASM_FLOOR_Y = -40.0  // Deep fault fissure floor
    const val CEILING_MIN_Y = 10.0   // +22 m above T2
    const val CEILING_MAX_Y = 24.0   // +36 m above T2

    // Engineering constraints from GeologyCatalog (CLASS_D_UNSTABLE)
    const val MAX_BAY_SPAN_M = 12.8  // 10 bays across 128 m (<= 14 m cap)
    const val BAY_COUNT = 10
    const val STEEL_LAG_SPACING_M = 3.0
    const val STEEL_LAG_COLLAR_M = 0.90

    // Deck & stair footprints (world meters, shared by geometry, colliders, and height sampling)
    const val BRIDGE_HALF_W = 3.2
    const val BRIDGE_MIN_Z = BRIDGE_Z - BRIDGE_HALF_W // 1012.8
    const val BRIDGE_MAX_Z = BRIDGE_Z + BRIDGE_HALF_W // 1019.2

    const val CATWALK_MIN_X = 831.0
    const val CATWALK_MAX_X = 844.2
    const val CATWALK_MIN_Z = 1005.0
    const val CATWALK_MAX_Z = 1013.2

    const val L2_STAIR_MIN_X = 841.0
    const val L2_STAIR_MAX_X = 849.0
    const val L2_STAIR_MIN_Z = 1009.8
    const val L2_STAIR_MAX_Z = 1012.8
    const val L2_MEZZ_MIN_X = 849.0
    const val L2_MEZZ_MAX_X = 896.0
    const val L2_MEZZ_MIN_Z = 1009.6
    const val L2_MEZZ_MAX_Z = 1012.8

    const val VL_UPPER_FLIGHT_MIN_X = 830.5
    const val VL_UPPER_FLIGHT_MAX_X = 833.5
    const val VL_LOWER_FLIGHT_MIN_X = 835.5
    const val VL_LOWER_FLIGHT_MAX_X = 838.5
    const val VL_FLIGHT_START_Z = 1005.0
    const val VL_FLIGHT_END_Z = 995.0
    const val VL_MID_MIN_X = 830.5
    const val VL_MID_MAX_X = 838.5
    const val VL_MID_MIN_Z = 991.5
    const val VL_MID_MAX_Z = 995.0

    const val T3_GALLERY_MIN_X = 828.0
    const val T3_GALLERY_MAX_X = 858.0
    const val T3_GALLERY_MIN_Z = 1004.5
    const val T3_GALLERY_MAX_Z = 1022.0

    // Far-shell macro proxy extent along N-S GEO_RIFT_FAULTLINE_S strike (360 m total)
    const val FAR_SHELL_MIN_Z = MIN_Z - 116.0 // 804.0
    const val FAR_SHELL_MAX_Z = MAX_Z + 116.0 // 1164.0
    const val FAR_SHELL_SPAN_Z = FAR_SHELL_MAX_Z - FAR_SHELL_MIN_Z // 360.0

    // Debug jump / sightline defaults (also tuned in GraphicsSettings/MainActivity)
    const val DEBUG_JUMP_X = ROUTE_NODE_X
    const val DEBUG_JUMP_Y = T2_DECK_Y
    const val DEBUG_JUMP_Z = ROUTE_NODE_Z
    const val DEBUG_JUMP_YAW_RAD = -0.06f
    const val DEBUG_JUMP_PITCH_RAD = -0.04f
    const val CAVERN_PROXIMITY_RADIUS_M = 110.0

    fun isCavernChunk(cx: Int, cz: Int): Boolean =
        cx in MIN_CX..MAX_CX && cz in MIN_CZ..MAX_CZ

    /**
     * Includes the immediate 1-chunk neighbor ring (11..14, 14..17) so floating Y=0.0m procedural
     * corridors and RegionBorderBuilder arches never appear suspended above the T2=-12.0m cavern.
     */
    fun isCavernExclusionChunk(cx: Int, cz: Int): Boolean =
        cx in (MIN_CX - 1)..(MAX_CX + 1) && cz in (MIN_CZ - 1)..(MAX_CZ + 1)

    fun isInsideCavernBounds(worldX: Double, worldZ: Double, marginM: Double = 4.0): Boolean =
        worldX in (MIN_X - marginM)..(MAX_X + marginM) &&
            worldZ in (MIN_Z - marginM)..(MAX_Z + marginM)

    /**
     * Multi-level abyss-edge containment preventing falls from overlapping decks
     * (T2 bridge, Level 2 mezzanine, VL_FAULT_DROP switchback, T3 gallery).
     */
    fun enforceWalkableBounds(prevX: Double, prevZ: Double, nextX: Double, nextZ: Double, currentY: Double): Pair<Double, Double> {
        if (!isInsideCavernBounds(prevX, prevZ, marginM = 20.0)) return nextX to nextZ
        val rx = if (sampleWalkableHeight(nextX, prevZ, currentY) != null) nextX else prevX
        val rz = if (sampleWalkableHeight(rx, nextZ, currentY) != null) nextZ else prevZ
        return rx to rz
    }

    /**
     * Smooth [0..1] proximity factor for cavern-local atmospheric fog and far-clip transitions.
     * Strictly zero in Central Metro and FLOODED_INFRASTRUCTURE.
     */
    fun cavernAtmosphereWeight(
        worldX: Double,
        worldZ: Double,
        worldY: Double,
        activeTier: RenderTier
    ): Float {
        if (activeTier != RenderTier.T2 && activeTier != RenderTier.T3 && worldY > -6.0) return 0f
        val dx = worldX - CENTER_X
        val dz = worldZ - CENTER_Z
        val dist = sqrt(dx * dx + dz * dz)
        if (dist >= CAVERN_PROXIMITY_RADIUS_M) return 0f
        val inner = 68.0
        if (dist <= inner) return 1f
        val t = ((CAVERN_PROXIMITY_RADIUS_M - dist) / (CAVERN_PROXIMITY_RADIUS_M - inner)).coerceIn(0.0, 1.0)
        return (t * t * (3.0 - 2.0 * t)).toFloat()
    }

    /**
     * Multi-level walkable surface height resolver using player's current Y to distinguish
     * overlapping decks (Level 2 mezzanine, T2 bridge, VL_FAULT_DROP switchback, T3 gallery).
     * Returns null when outside any walkable cavern surface.
     */
    fun sampleWalkableHeight(worldX: Double, worldZ: Double, currentY: Double): Double? {
        if (!isInsideCavernBounds(worldX, worldZ, marginM = 16.5)) return null
        val candidates = ArrayList<Double>(4)

        // Level 1: Main railway bridge deck + 16m continuing west/east rock tunnel sleeves
        if (worldX in (MIN_X - 15.2)..(MAX_X + 15.2) && worldZ in BRIDGE_MIN_Z..BRIDGE_MAX_Z) {
            candidates.add(T2_DECK_Y)
        }
        // Level 1: Connecting catwalk from route node (842.5, 1016.0) to VL_FAULT_DROP pad (834.5, 1008.0)
        if (worldX in CATWALK_MIN_X..CATWALK_MAX_X && worldZ in CATWALK_MIN_Z..CATWALK_MAX_Z) {
            candidates.add(T2_DECK_Y)
        }
        // Level 2: Stair flight rising T2 (-12.0) -> Level 2 mezzanine (-7.2)
        if (worldX in L2_STAIR_MIN_X..L2_STAIR_MAX_X && worldZ in L2_STAIR_MIN_Z..L2_STAIR_MAX_Z) {
            val t = ((worldX - L2_STAIR_MIN_X) / (L2_STAIR_MAX_X - L2_STAIR_MIN_X)).coerceIn(0.0, 1.0)
            candidates.add(T2_DECK_Y + (LEVEL2_Y - T2_DECK_Y) * t)
        }
        // Level 2: Mezzanine deck
        if (worldX in L2_MEZZ_MIN_X..L2_MEZZ_MAX_X && worldZ in L2_MEZZ_MIN_Z..L2_MEZZ_MAX_Z) {
            candidates.add(LEVEL2_Y)
        }
        // VL_FAULT_DROP switchback upper flight (Z=1005 -> -12.0, Z=995 -> -18.0)
        if (worldX in VL_UPPER_FLIGHT_MIN_X..VL_UPPER_FLIGHT_MAX_X && worldZ in VL_FLIGHT_END_Z..VL_FLIGHT_START_Z) {
            val t = ((VL_FLIGHT_START_Z - worldZ) / (VL_FLIGHT_START_Z - VL_FLIGHT_END_Z)).coerceIn(0.0, 1.0)
            candidates.add(T2_DECK_Y + (MID_LANDING_Y - T2_DECK_Y) * t)
        }
        // VL_FAULT_DROP mid-landing
        if (worldX in VL_MID_MIN_X..VL_MID_MAX_X && worldZ in VL_MID_MIN_Z..VL_MID_MAX_Z) {
            candidates.add(MID_LANDING_Y)
        }
        // VL_FAULT_DROP switchback lower flight (Z=995 -> -18.0, Z=1005 -> -24.0)
        if (worldX in VL_LOWER_FLIGHT_MIN_X..VL_LOWER_FLIGHT_MAX_X && worldZ in VL_FLIGHT_END_Z..VL_FLIGHT_START_Z) {
            val t = ((worldZ - VL_FLIGHT_END_Z) / (VL_FLIGHT_START_Z - VL_FLIGHT_END_Z)).coerceIn(0.0, 1.0)
            candidates.add(MID_LANDING_Y + (T3_GALLERY_Y - MID_LANDING_Y) * t)
        }
        // T3 lower rift relay & observation gallery
        if (worldX in T3_GALLERY_MIN_X..T3_GALLERY_MAX_X && worldZ in T3_GALLERY_MIN_Z..T3_GALLERY_MAX_Z) {
            candidates.add(T3_GALLERY_Y)
        }

        if (candidates.isEmpty()) return null
        // Pick the closest walkable surface within reasonable vertical step tolerance
        return candidates.minByOrNull { abs(it - currentY) }
    }

    /**
     * Builds the complete fixed-world-Y RealizedLandmarkSpec for FAULTLINE_CAVERN.
     * Both active RenderTier.T2 and RenderTier.T3 receive identical world Y coordinates.
     */
    fun buildSpec(
        placement: ResolvedLandmarkPlacement,
        ring: StreamingRing
    ): RealizedLandmarkSpec {
        // Always anchor to exact T2 physicalY (-12.0 m) regardless of caller's active tier
        val fixedPlacement = placement.copy(
            centerWorldX = CENTER_X,
            centerWorldZ = CENTER_Z,
            baseElevationY = T2_DECK_Y
        )
        val acc = LandmarkSpecAccumulator(fixedPlacement, ring)
        val meshAcc = RoleMeshAccumulator()
        val farAcc = RoleMeshAccumulator()

        // Always build lightweight distant far-shell macro proxy (Ring 0 and Ring 1)
        buildFarShellMacroProxy(farAcc, silhouetteOnly = ring == StreamingRing.RING_1_SILHOUETTE)
        acc.farShellMeshes.addAll(farAcc.buildAll("faultline_far"))

        if (ring == StreamingRing.RING_1_SILHOUETTE) {
            // Lean silhouette canyon fins only — zero colliders or props
            return acc.build().copy(hasStandingWaterPlane = false)
        }

        // Verify blueprint grounding
        val geoT2 = GeologyCatalog.sampleGeology(12, 16, RenderTier.T2.nominalDepthM)
        val spanCap = minOf(geoT2.maxExcavationSpanM.toDouble(), MAX_BAY_SPAN_M)
        val bayCount = BAY_COUNT.coerceAtLeast(kotlin.math.ceil(SPAN_X / spanCap).toInt())
        val baySpan = SPAN_X / bayCount

        // A. Natural contact geology (asymmetric faceted canyon walls, shear bands, strata ledges, ceiling, talus)
        buildNaturalCanyonWalls(meshAcc)
        buildCavernCeilingAndFloor(meshAcc)
        buildShearBandsAndBasaltRibs(meshAcc)
        buildTalusAndScreeMounds(meshAcc)

        // B. Multi-level CANTILEVER_RIFT_RELAY (Levels 0, 1, 2 + damaged/failed strut + era border portals)
        buildLevel0StructuralSpine(acc, meshAcc, bayCount, baySpan)
        buildLevel1RailwayBridge(acc, meshAcc)
        buildWestBuriedCityPortal(acc, meshAcc)
        buildEastDeepBunkerAirlock(acc, meshAcc)
        buildLevel2RelayMezzanine(acc, meshAcc)

        // C. VL_FAULT_DROP vertical shaft, stalled cage, catwalk, switchback stairs & T3 gallery
        buildVlFaultDropAndT3Gallery(acc, meshAcc)

        // D. Exact non-blocking outer boundary colliders
        emitSafeGuardColliders(acc)

        // E. Portal anchors, mounted signage (with backing plate via WorldRenderAssembler + steel brackets), sparse anchored lighting
        acc.portal((-SPAN_X * 0.5).toFloat(), (BRIDGE_Z - CENTER_Z).toFloat())
        acc.portal((SPAN_X * 0.5).toFloat(), (BRIDGE_Z - CENTER_Z).toFloat())

        // FAULTLINE T2 sign mounted flush onto steel post on north edge of bridge deck
        val s0x = (ROUTE_NODE_X - CENTER_X).toFloat() - 2.0f
        val s0z = (BRIDGE_MIN_Z - CENTER_Z).toFloat() + 0.08f
        acc.box("sign_post_0", s0x, 1.9f, s0z - 0.14f, 0.16f, 3.8f, 0.16f, MeshMaterialRole.CAVERN_STEEL, 0.5f, shadow = false)
        acc.sign("FAULTLINE T2", s0x, 3.4f, s0z, PureAxis.Z, true)

        // DROP T3 sign mounted flush onto VL_FAULT_DROP north hoist headframe beam
        val s1x = (VL_PAD_X - CENTER_X).toFloat()
        val s1z = (VL_PAD_Z - CENTER_Z).toFloat() - 2.45f
        acc.box("sign_post_1", s1x, 1.85f, s1z - 0.14f, 0.16f, 3.7f, 0.16f, MeshMaterialRole.CAVERN_STEEL, 0.5f, shadow = false)
        acc.sign("DROP T3", s1x, 3.35f, s1z, PureAxis.Z, true)

        // BURIED CITY sign mounted onto west masonry arch brow
        val s2x = (MIN_X + 9.45 - CENTER_X).toFloat()
        val s2z = (BRIDGE_Z - CENTER_Z).toFloat()
        acc.box("sign_brkt_2", s2x - 0.16f, 4.95f, s2z, 0.24f, 0.22f, 2.2f, MeshMaterialRole.CAVERN_STEEL, 0.5f, shadow = false)
        acc.sign("BURIED CITY", s2x, 4.95f, s2z, PureAxis.X, true)

        // DEEP BUNKER sign mounted onto east blast bulkhead brow
        val s3x = (MAX_X - 9.65 - CENTER_X).toFloat()
        val s3z = (BRIDGE_Z - CENTER_Z).toFloat()
        acc.box("sign_brkt_3", s3x + 0.16f, 5.05f, s3z, 0.24f, 0.22f, 2.2f, MeshMaterialRole.CAVERN_STEEL, 0.5f, shadow = false)
        acc.sign("DEEP BUNKER", s3x, 5.05f, s3z, PureAxis.X, false)

        // Continuing dark basalt tunnel sleeves past west/east portals (tracks visually continue underground)
        buildContinuingPortalSleeves(acc)

        acc.extraMeshes.addAll(meshAcc.buildAll("faultline_r0"))

        val spec = acc.build()
        return spec.copy(
            originX = CENTER_X.toFloat(),
            originY = T2_DECK_Y.toFloat(),
            originZ = CENTER_Z.toFloat(),
            hasStandingWaterPlane = false // Damp mineral seepage only, zero standing basin water
        )
    }

    /**
     * Emits an emissive luminaire physically mounted on a steel stanchion/bracket so zero
     * glowing cream rectangles hover unsupported in the cavern.
     */
    private fun anchoredLight(
        acc: LandmarkSpecAccumulator,
        lx: Float,
        ly: Float,
        lz: Float,
        baseLy: Float,
        emergency: Boolean,
        nodeId: String
    ) {
        acc.lights.add(PureLightAnchor((acc.ox + lx).toDouble(), (acc.oy + ly).toDouble(), (acc.oz + lz).toDouble(), emergency, nodeId))
        val spanH = kotlin.math.abs(ly - baseLy).coerceAtLeast(0.25f)
        val midY = (ly + baseLy) * 0.5f
        acc.box("lt_pole_${acc.lights.size}", lx, midY, lz, 0.12f, spanH, 0.12f, MeshMaterialRole.CAVERN_STEEL, 0.5f, shadow = false)
        acc.box("lt_head_${acc.lights.size}", lx, ly, lz, 0.55f, 0.16f, 0.55f, MeshMaterialRole.SIGN_BACKPLATE, 0.5f, shadow = false)
        acc.box(
            "lt_bulb_${acc.lights.size}",
            lx, ly - 0.10f, lz,
            0.42f, 0.08f, 0.90f,
            if (emergency) MeshMaterialRole.EMERGENCY_LIGHT else MeshMaterialRole.FLUORESCENT,
            1.0f, shadow = false
        )
    }

    private fun buildContinuingPortalSleeves(acc: LandmarkSpecAccumulator) {
        val zLocal = (BRIDGE_Z - CENTER_Z).toFloat()
        val sleeveLen = 16.0f
        // West sleeve extending X = 794.5 .. 810.5
        val wCx = (MIN_X - sleeveLen * 0.5 - CENTER_X).toFloat()
        acc.box("west_sleeve_floor", wCx, -0.25f, zLocal, sleeveLen, 0.5f, 7.6f, MeshMaterialRole.CONCRETE_FLOOR, 0.25f)
        acc.box("west_sleeve_rail_n", wCx, 0.14f, zLocal - 0.72f, sleeveLen, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.5f)
        acc.box("west_sleeve_rail_s", wCx, 0.14f, zLocal + 0.72f, sleeveLen, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.5f)
        acc.box("west_sleeve_n", wCx, 3.0f, zLocal - 3.9f, sleeveLen, 6.2f, 0.6f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("west_sleeve_s", wCx, 3.0f, zLocal + 3.9f, sleeveLen, 6.2f, 0.6f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("west_sleeve_top", wCx, 6.0f, zLocal, sleeveLen, 0.6f, 8.4f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("west_sleeve_cap", (MIN_X - sleeveLen - CENTER_X).toFloat(), 3.0f, zLocal, 0.6f, 6.4f, 8.4f, MeshMaterialRole.DAMP_BASALT, 0.22f)

        // East sleeve extending X = 938.5 .. 954.5
        val eCx = (MAX_X + sleeveLen * 0.5 - CENTER_X).toFloat()
        acc.box("east_sleeve_floor", eCx, -0.25f, zLocal, sleeveLen, 0.5f, 7.6f, MeshMaterialRole.CONCRETE_FLOOR, 0.25f)
        acc.box("east_sleeve_rail_n", eCx, 0.14f, zLocal - 0.72f, sleeveLen, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.5f)
        acc.box("east_sleeve_rail_s", eCx, 0.14f, zLocal + 0.72f, sleeveLen, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.5f)
        acc.box("east_sleeve_n", eCx, 3.0f, zLocal - 3.9f, sleeveLen, 6.2f, 0.6f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("east_sleeve_s", eCx, 3.0f, zLocal + 3.9f, sleeveLen, 6.2f, 0.6f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("east_sleeve_top", eCx, 6.0f, zLocal, sleeveLen, 0.6f, 8.4f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("east_sleeve_cap", (MAX_X + sleeveLen - CENTER_X).toFloat(), 3.0f, zLocal, 0.6f, 6.4f, 8.4f, MeshMaterialRole.DAMP_BASALT, 0.22f)
    }

    // -------------------------------------------------------------------------
    // A. Natural Contact Geology
    // -------------------------------------------------------------------------

    private fun wallReliefX(side: Double, z: Double, y: Double): Double {
        // side = -1 for west wall (recedes toward MIN_X), +1 for east wall (recedes toward MAX_X)
        val n1 = sin(z * 0.055 + y * 0.032 + side * 1.1) * 5.2
        val n2 = cos(z * 0.13 - y * 0.075 + side * 2.4) * 3.1
        val n3 = sin(z * 0.27 + y * 0.19) * 1.5
        val strataPhase = (y + z * 0.045) * 0.72
        val strata = (sin(strataPhase) * 1.45) + (sin(strataPhase * 2.0) * 0.55)
        val vaultArch = if (y > 4.0) ((y - 4.0) / 18.0) * 7.5 else 0.0
        val shearDist = abs((y + 14.0) - (z - CENTER_Z) * 0.34 - side * 4.0)
        val shearGroove = if (shearDist < 7.0) -(1.0 - shearDist / 7.0) * 3.6 else 0.0

        val baseHalfGap = 52.0 - vaultArch
        val raw = baseHalfGap + (n1 + n2 + n3 + strata) - shearGroove
        val sculpted = raw.coerceIn(33.0, 62.5)

        // Carve wide-open railway portal notches strictly clear of both tunnel collars along Z=1016.0
        val portalDist = abs(z - BRIDGE_Z)
        val bridgeYClear = y in (T2_DECK_Y - 1.5)..(T2_DECK_Y + 8.5)
        val finalHalfGap = if (portalDist < 9.5 && bridgeYClear) {
            maxOf(sculpted, 63.6)
        } else {
            sculpted
        }
        return CENTER_X + side * finalHalfGap
    }

    private fun buildNaturalCanyonWalls(meshAcc: RoleMeshAccumulator) {
        val zSteps = 18
        val ySteps = 10
        val yMin = CHASM_FLOOR_Y
        val yMax = CEILING_MAX_Y

        for (sideIdx in 0..1) {
            val side = if (sideIdx == 0) -1f else 1f
            val grid = Array(zSteps + 1) { iz ->
                val z = MIN_Z + (SPAN_Z * iz) / zSteps
                Array(ySteps + 1) { iy ->
                    val y = yMin + ((yMax - yMin) * iy) / ySteps
                    val x = wallReliefX(side.toDouble(), z, y)
                    floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat())
                }
            }
            for (iz in 0 until zSteps) {
                for (iy in 0 until ySteps) {
                    val p00 = grid[iz][iy]
                    val p10 = grid[iz + 1][iy]
                    val p01 = grid[iz][iy + 1]
                    val p11 = grid[iz + 1][iy + 1]
                    val midY = (p00[1] + p11[1]) * 0.5
                    val midZ = (p00[2] + p11[2]) * 0.5
                    // Contact transition: dark basalt, muted iron-oxide fault breccia, damp mineral seepage (ZERO subway brick!)
                    val shearDist = abs((midY + 14.0) - (midZ - CENTER_Z) * 0.34 - side * 4.0)
                    val role = when {
                        midY < -29.0 -> MeshMaterialRole.DAMP_BASALT
                        shearDist < 4.5 -> MeshMaterialRole.BRECCIA_ROCK
                        (iy == 3 || iy == 6) && (iz % 3 == 0) -> MeshMaterialRole.DAMP_BASALT
                        else -> MeshMaterialRole.BASALT_ROCK
                    }
                    if (side < 0f) {
                        // West wall: inward normal points +X
                        meshAcc.addFacetedTri(role, p00, p01, p11, 0.14f)
                        meshAcc.addFacetedTri(role, p00, p11, p10, 0.14f)
                    } else {
                        // East wall: inward normal points -X
                        meshAcc.addFacetedTri(role, p00, p11, p01, 0.14f)
                        meshAcc.addFacetedTri(role, p00, p10, p11, 0.14f)
                    }
                }
            }
        }
    }

    private fun ceilingHeightAt(x: Double, z: Double): Double {
        val nx = (x - CENTER_X) / (SPAN_X * 0.5)
        val arch = (1.0 - (nx * nx).coerceIn(0.0, 1.0)) * 9.5
        val ridge = sin(z * 0.085 + x * 0.04) * 2.8 + cos(x * 0.14 - z * 0.11) * 1.9
        val fissureDist = abs((x - CENTER_X) + sin(z * 0.04) * 6.0)
        val fissure = if (fissureDist < 12.0) (1.0 - fissureDist / 12.0) * 5.2 else 0.0
        return (CEILING_MIN_Y + arch + ridge + fissure).coerceIn(CEILING_MIN_Y, CEILING_MAX_Y)
    }

    private fun buildCavernCeilingAndFloor(meshAcc: RoleMeshAccumulator) {
        val xSteps = 12
        val zSteps = 12
        val ceilGrid = Array(xSteps + 1) { ix ->
            val x = MIN_X + (SPAN_X * ix) / xSteps
            Array(zSteps + 1) { iz ->
                val z = MIN_Z + (SPAN_Z * iz) / zSteps
                floatArrayOf(x.toFloat(), ceilingHeightAt(x, z).toFloat(), z.toFloat())
            }
        }
        val floorGrid = Array(xSteps + 1) { ix ->
            val x = MIN_X + (SPAN_X * ix) / xSteps
            Array(zSteps + 1) { iz ->
                val z = MIN_Z + (SPAN_Z * iz) / zSteps
                // Deep multi-tiered rift floor: central trench down to -42m stepping up to -24m basalt shelves
                val absNx = abs(x - CENTER_X) / (SPAN_X * 0.5)
                val shelfStep = when {
                    absNx < 0.22 -> -2.0
                    absNx < 0.45 -> 3.5
                    absNx < 0.72 -> 8.5
                    else -> 13.5
                }
                val rough = sin(x * 0.11 + z * 0.09) * 2.2 + cos(z * 0.18 - x * 0.13) * 1.4
                val y = (CHASM_FLOOR_Y + shelfStep + rough).coerceIn(-42.0, -24.0)
                floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat())
            }
        }
        for (ix in 0 until xSteps) {
            for (iz in 0 until zSteps) {
                // Ceiling (normal -Y downward)
                val c00 = ceilGrid[ix][iz]
                val c10 = ceilGrid[ix + 1][iz]
                val c11 = ceilGrid[ix + 1][iz + 1]
                val c01 = ceilGrid[ix][iz + 1]
                val cRole = if (abs((c00[0] + c11[0]) * 0.5 - CENTER_X) < 16.0) {
                    MeshMaterialRole.DAMP_BASALT
                } else {
                    MeshMaterialRole.BASALT_ROCK
                }
                meshAcc.addFacetedTri(cRole, c00, c10, c11, 0.12f)
                meshAcc.addFacetedTri(cRole, c00, c11, c01, 0.12f)

                // Deep fissure floor (normal +Y upward) — textured dark basalt/breccia, NOT flat unlit black/red
                val f00 = floorGrid[ix][iz]
                val f10 = floorGrid[ix + 1][iz]
                val f11 = floorGrid[ix + 1][iz + 1]
                val f01 = floorGrid[ix][iz + 1]
                val fMidX = (f00[0] + f11[0]) * 0.5
                val fRole = if (abs(fMidX - CENTER_X) < 16.0) MeshMaterialRole.DAMP_BASALT else MeshMaterialRole.BASALT_ROCK
                meshAcc.addFacetedTri(fRole, f00, f11, f10, 0.14f)
                meshAcc.addFacetedTri(fRole, f00, f01, f11, 0.14f)
            }
        }
    }

    private fun buildShearBandsAndBasaltRibs(meshAcc: RoleMeshAccumulator) {
        // Protruding basalt monolith buttresses — STRICTLY clear of Z=1016.0 railway corridor!
        val ribZs = listOf(936.0, 958.0, 982.0, 998.0, 1034.0)
        for ((i, rz) in ribZs.withIndex()) {
            val side = if (i % 2 == 0) -1.0 else 1.0
            val wallX = wallReliefX(side, rz, -10.0)
            meshAcc.addOrientedBeam(
                MeshMaterialRole.BASALT_ROCK,
                floatArrayOf((wallX + side * 4.5).toFloat(), -38f, rz.toFloat()),
                floatArrayOf((wallX - side * 8.0).toFloat(), 14f, (rz + side * 3.0).toFloat()),
                halfW = 3.2f,
                halfH = 3.8f,
                uvScale = 0.14f
            )
            // Opposite smaller basalt spur (skip near Z=1016 portal)
            val oppZ = rz + 6.0
            if (abs(oppZ - BRIDGE_Z) > 12.0) {
                val oppX = wallReliefX(-side, oppZ, -14.0)
                meshAcc.addOrientedBeam(
                    MeshMaterialRole.DAMP_BASALT,
                    floatArrayOf((oppX - side * 4.0).toFloat(), -36f, oppZ.toFloat()),
                    floatArrayOf((oppX + side * 6.5).toFloat(), 8f, (oppZ - 2.0).toFloat()),
                    halfW = 2.6f,
                    halfH = 2.8f,
                    uvScale = 0.14f
                )
            }
        }
        // Embedded contact fault-breccia shear bands seated firmly INTO rock walls (zero floating shards!)
        for (k in 0..2) {
            val zStart = 930.0 + k * 24.0
            val wx = wallReliefX(-1.0, zStart, -12.0) - 0.6
            meshAcc.addOrientedBeam(
                MeshMaterialRole.BRECCIA_ROCK,
                floatArrayOf(wx.toFloat(), -26f, zStart.toFloat()),
                floatArrayOf((wx + 1.8).toFloat(), -2f, (zStart + 16.0).toFloat()),
                halfW = 1.25f,
                halfH = 1.15f,
                uvScale = 0.16f
            )
            val ex = wallReliefX(1.0, zStart + 8.0, -12.0) + 0.6
            meshAcc.addOrientedBeam(
                MeshMaterialRole.BRECCIA_ROCK,
                floatArrayOf(ex.toFloat(), -22f, (zStart + 8.0).toFloat()),
                floatArrayOf((ex - 1.8).toFloat(), 4f, (zStart + 22.0).toFloat()),
                halfW = 1.15f,
                halfH = 1.05f,
                uvScale = 0.16f
            )
        }
    }

    private fun buildTalusAndScreeMounds(meshAcc: RoleMeshAccumulator) {
        val mounds = listOf(
            Triple(821.5, 1022.5, -24.5) to Triple(11.0, 7.5, 12.0),
            Triple(824.5, 962.0, -30.0) to Triple(12.0, 6.5, 16.0),
            Triple(925.0, 992.0, -29.0) to Triple(11.5, 7.0, 15.0),
            Triple(918.0, 1026.5, -27.5) to Triple(9.5, 5.5, 11.5),
            Triple(862.0, 996.0, -34.0) to Triple(6.5, 3.6, 5.5),
            Triple(888.0, 1028.0, -32.0) to Triple(7.5, 4.2, 6.0)
        )
        for ((idx, pair) in mounds.withIndex()) {
            val (pos, size) = pair
            val (mx, mz, my) = pos
            val (sx, sy, sz) = size
            val role = if (idx % 2 == 0) MeshMaterialRole.BRECCIA_ROCK else MeshMaterialRole.BASALT_ROCK
            meshAcc.addPyramidMound(
                role,
                mx.toFloat(), my.toFloat(), mz.toFloat(),
                sx.toFloat(), sy.toFloat(), sz.toFloat(),
                uvScale = 0.16f
            )
        }
    }

    // -------------------------------------------------------------------------
    // B. Multi-Level Engineering Landmark (CANTILEVER_RIFT_RELAY)
    // -------------------------------------------------------------------------

    private fun buildLevel0StructuralSpine(
        acc: LandmarkSpecAccumulator,
        meshAcc: RoleMeshAccumulator,
        bayCount: Int,
        baySpan: Double
    ) {
        val lx0 = (MIN_X - CENTER_X).toFloat()
        val deckSpan = SPAN_X.toFloat()
        val zLocalN = (BRIDGE_Z - 2.35 - CENTER_Z).toFloat()
        val zLocalS = (BRIDGE_Z + 2.35 - CENTER_Z).toFloat()

        // Heavy twin longitudinal truss box girders beneath Level 1 deck (matte CAVERN_STEEL, sane world-tiled UV scale)
        acc.box("l0_girder_n", 0f, -1.05f, zLocalN, deckSpan, 1.35f, 0.70f, MeshMaterialRole.CAVERN_STEEL, 0.12f)
        acc.box("l0_girder_s", 0f, -1.05f, zLocalS, deckSpan, 1.35f, 0.70f, MeshMaterialRole.CAVERN_STEEL, 0.12f)
        acc.box("l0_bottom_chord_n", 0f, -3.55f, zLocalN, deckSpan, 0.55f, 0.55f, MeshMaterialRole.CAVERN_STEEL, 0.12f)
        acc.box("l0_bottom_chord_s", 0f, -3.55f, zLocalS, deckSpan, 0.55f, 0.55f, MeshMaterialRole.CAVERN_STEEL, 0.12f)

        // K-brace bays strictly <= 14 m (10 bays x 12.8 m)
        for (i in 0 until bayCount) {
            val x0 = MIN_X + i * baySpan
            val x1 = x0 + baySpan
            val xm = (x0 + x1) * 0.5
            for (gz in listOf(BRIDGE_Z - 2.35, BRIDGE_Z + 2.35)) {
                meshAcc.addOrientedBeam(
                    MeshMaterialRole.CAVERN_STEEL,
                    floatArrayOf(x0.toFloat(), -15.55f, gz.toFloat()),
                    floatArrayOf(xm.toFloat(), -12.85f, gz.toFloat()),
                    halfW = 0.22f, halfH = 0.22f, uvScale = 0.22f
                )
                meshAcc.addOrientedBeam(
                    MeshMaterialRole.CAVERN_STEEL,
                    floatArrayOf(x1.toFloat(), -15.55f, gz.toFloat()),
                    floatArrayOf(xm.toFloat(), -12.85f, gz.toFloat()),
                    halfW = 0.22f, halfH = 0.22f, uvScale = 0.22f
                )
            }
            val lx = (x0 - CENTER_X).toFloat()
            acc.box("l0_xbeam_$i", lx, -2.35f, (BRIDGE_Z - CENTER_Z).toFloat(), 0.55f, 0.55f, 5.2f, MeshMaterialRole.CAVERN_STEEL, 0.20f)
            if (i in 1 until bayCount) {
                val pierX = x0
                val isWestHalf = pierX < CENTER_X
                val footX = if (isWestHalf) (pierX - 11.5).coerceAtLeast(MIN_X + 2.0) else (pierX + 11.5).coerceAtMost(MAX_X - 2.0)
                if (i == 4) {
                    // Geological damage: buckled/sheared strut stub + fallen girder resting on lower rock shelf
                    meshAcc.addOrientedBeam(
                        MeshMaterialRole.CAVERN_STEEL,
                        floatArrayOf(pierX.toFloat(), -15.5f, (BRIDGE_Z - 2.2).toFloat()),
                        floatArrayOf((pierX - 3.6).toFloat(), -19.8f, (BRIDGE_Z - 4.4).toFloat()),
                        halfW = 0.48f, halfH = 0.48f, uvScale = 0.20f
                    )
                    meshAcc.addOrientedBeam(
                        MeshMaterialRole.CAVERN_STEEL,
                        floatArrayOf((pierX - 7.5).toFloat(), -25.2f, (BRIDGE_Z + 1.8).toFloat()),
                        floatArrayOf((pierX + 4.8).toFloat(), -26.8f, (BRIDGE_Z + 5.2).toFloat()),
                        halfW = 0.44f, halfH = 0.44f, uvScale = 0.20f
                    )
                } else {
                    meshAcc.addOrientedBeam(
                        MeshMaterialRole.CAVERN_STEEL,
                        floatArrayOf(pierX.toFloat(), -15.55f, (BRIDGE_Z - 2.3).toFloat()),
                        floatArrayOf(footX.toFloat(), -35.5f, (BRIDGE_Z - 6.5).toFloat()),
                        halfW = 0.46f, halfH = 0.46f, uvScale = 0.16f
                    )
                    meshAcc.addOrientedBeam(
                        MeshMaterialRole.CAVERN_STEEL,
                        floatArrayOf(pierX.toFloat(), -15.55f, (BRIDGE_Z + 2.3).toFloat()),
                        floatArrayOf(footX.toFloat(), -35.5f, (BRIDGE_Z + 6.5).toFloat()),
                        halfW = 0.46f, halfH = 0.46f, uvScale = 0.16f
                    )
                }
            }
        }
        // Suspended cable tray & conduit pipe bundle under deck
        acc.cyl("l0_conduit_a", lx0 + deckSpan * 0.5f, -2.05f, zLocalN - 0.55f, 0.18f, deckSpan, PureAxis.X, 8, MeshMaterialRole.CAVERN_STEEL)
        acc.cyl("l0_conduit_b", lx0 + deckSpan * 0.5f, -2.45f, zLocalN - 0.55f, 0.14f, deckSpan, PureAxis.X, 8, MeshMaterialRole.CAVERN_STEEL)
        acc.cyl("l0_conduit_s", lx0 + deckSpan * 0.5f, -2.15f, zLocalS + 0.55f, 0.20f, deckSpan, PureAxis.X, 8, MeshMaterialRole.CAVERN_STEEL)
        // Sheared earlier-era cantilever stub anchored into west chasm wall
        meshAcc.addOrientedBeam(
            MeshMaterialRole.BASALT_ROCK,
            floatArrayOf(MIN_X.toFloat(), -17.5f, (BRIDGE_Z - 11.0).toFloat()),
            floatArrayOf((MIN_X + 14.5).toFloat(), -18.8f, (BRIDGE_Z - 9.2).toFloat()),
            halfW = 1.6f, halfH = 0.9f, uvScale = 0.16f
        )
    }

    private fun buildLevel1RailwayBridge(acc: LandmarkSpecAccumulator, meshAcc: RoleMeshAccumulator) {
        val zDeck = (BRIDGE_Z - CENTER_Z).toFloat()
        val span = SPAN_X.toFloat()

        // Main concrete/steel railway deck slab (top surface strictly at T2_DECK_Y = -12.0 m)
        acc.box("l1_deck", 0f, -0.25f, zDeck, span, 0.50f, (BRIDGE_HALF_W * 2.0).toFloat(), MeshMaterialRole.CONCRETE_FLOOR, 0.22f)
        // Maintenance walk aprons flanking track bed
        acc.box("l1_walk_n", 0f, 0.02f, zDeck - 2.45f, span, 0.06f, 1.40f, MeshMaterialRole.CAVERN_STEEL, 0.14f)
        acc.box("l1_walk_s", 0f, 0.02f, zDeck + 2.45f, span, 0.06f, 1.40f, MeshMaterialRole.CAVERN_STEEL, 0.14f)

        // Double-rail steel viaduct tracks (standard gauge 1.435 m)
        acc.box("l1_rail_n", 0f, 0.14f, zDeck - 0.72f, span, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.12f)
        acc.box("l1_rail_s", 0f, 0.14f, zDeck + 0.72f, span, 0.16f, 0.14f, MeshMaterialRole.CAVERN_STEEL, 0.12f)

        // Sleeper ties spaced cleanly every 4.8 m (keeps Ring 0 comfortably <= 6,000 tris)
        var sx = MIN_X + 2.4
        var tieIdx = 0
        while (sx < MAX_X - 1.5) {
            acc.box("tie_${tieIdx++}", (sx - CENTER_X).toFloat(), 0.05f, zDeck, 0.30f, 0.10f, 2.35f, MeshMaterialRole.BASALT_ROCK, 0.35f, shadow = false)
            sx += 4.8
        }

        // Safety railings along south edge (with damaged/bent gap around X=858..866)
        var rx = MIN_X + 2.0
        var rIdx = 0
        val railStep = 5.6
        while (rx < MAX_X - 2.0) {
            val damaged = rx in 858.0..866.0
            if (!damaged) {
                val lx = (rx - CENTER_X).toFloat()
                acc.box("rail_post_s_$rIdx", lx, 0.55f, zDeck + 3.05f, 0.10f, 1.10f, 0.10f, MeshMaterialRole.CAVERN_STEEL, 0.35f, shadow = false)
                if (rx + railStep < MAX_X - 2.0 && (rx + railStep) !in 858.0..866.0) {
                    acc.box("rail_bar_s_$rIdx", lx + (railStep * 0.5).toFloat(), 1.02f, zDeck + 3.05f, railStep.toFloat(), 0.08f, 0.08f, MeshMaterialRole.CAVERN_STEEL, 0.35f, shadow = false)
                }
            }
            if (rx < 830.5 || rx > 896.5) {
                val lx = (rx - CENTER_X).toFloat()
                acc.box("rail_post_n_$rIdx", lx, 0.55f, zDeck - 3.05f, 0.10f, 1.10f, 0.10f, MeshMaterialRole.CAVERN_STEEL, 0.35f, shadow = false)
                if (rx + railStep < 830.5 || (rx > 896.5 && rx + railStep < MAX_X - 2.0)) {
                    acc.box("rail_bar_n_$rIdx", lx + (railStep * 0.5).toFloat(), 1.02f, zDeck - 3.05f, railStep.toFloat(), 0.08f, 0.08f, MeshMaterialRole.CAVERN_STEEL, 0.35f, shadow = false)
                }
            }
            rx += railStep
            rIdx++
        }
        // Bent hanging rail marking the damaged gap
        meshAcc.addOrientedBeam(
            MeshMaterialRole.CAVERN_STEEL,
            floatArrayOf(857.5f, -11.0f, (BRIDGE_Z + 3.05).toFloat()),
            floatArrayOf(861.2f, -11.65f, (BRIDGE_Z + 4.10).toFloat()),
            halfW = 0.06f, halfH = 0.06f, uvScale = 0.4f
        )
        // Low hazard barrier + physically pole-mounted worklights bracketing the bridge & portals
        acc.box("hazard_bar_w", (856.5 - CENTER_X).toFloat(), 0.45f, zDeck + 2.75f, 2.2f, 0.9f, 0.18f, MeshMaterialRole.SIGNAGE_AMBER, 0.5f, shadow = false)
        anchoredLight(acc, (862.0 - CENTER_X).toFloat(), 2.9f, zDeck + 2.90f, baseLy = 0.0f, emergency = true, nodeId = "BUS_BUNKER_RIFT")
        anchoredLight(acc, (895.0 - CENTER_X).toFloat(), 3.2f, zDeck - 2.85f, baseLy = 0.0f, emergency = false, nodeId = "BUS_BUNKER_RIFT")
        anchoredLight(acc, (826.0 - CENTER_X).toFloat(), 3.4f, zDeck + 2.85f, baseLy = 0.0f, emergency = true, nodeId = "BUS_BUNKER_RIFT")
        anchoredLight(acc, (924.0 - CENTER_X).toFloat(), 3.4f, zDeck + 2.85f, baseLy = 0.0f, emergency = true, nodeId = "BUS_BUNKER_RIFT")
    }

    private fun buildWestBuriedCityPortal(acc: LandmarkSpecAccumulator, meshAcc: RoleMeshAccumulator) {
        // Older-era cut-stone MASONRY_ARCH_CUT (ONLY brick element in cavern!) seated flush at T2=-12.0m
        val zLocal = (BRIDGE_Z - CENTER_Z).toFloat()
        val xStart = MIN_X
        var step = 0
        while (step <= 5) {
            val wx = xStart + step * STEEL_LAG_SPACING_M
            // Legs at Z = 1016 +/- (5.5/2 + 0.22) = +/- 2.97m -> seated strictly on +/-3.2m bridge deck!
            LandmarkGeometryCatalog.addRibCollar(
                acc.boxes,
                "west_lag_$step",
                wx.toFloat(),
                T2_DECK_Y.toFloat(),
                BRIDGE_Z.toFloat(),
                clearWidth = 5.5f,
                clearHeight = 5.2f,
                ribDepth = STEEL_LAG_COLLAR_M.toFloat(),
                ribThickness = 0.44f,
                alongZ = false,
                role = MeshMaterialRole.CAVERN_STEEL,
                emitColliders = false
            )
            step++
        }
        // Cut-stone masonry arch flanking piers & brow (inner clear face = +/- 3.0m, flush on T2 deck)
        acc.box("west_masonry_n", (xStart + 4.5 - CENTER_X).toFloat(), 3.2f, zLocal - 4.1f, 9.5f, 6.4f, 2.2f, MeshMaterialRole.TILE_WALL, 0.25f)
        acc.box("west_masonry_s", (xStart + 4.5 - CENTER_X).toFloat(), 3.2f, zLocal + 4.1f, 9.5f, 6.4f, 2.2f, MeshMaterialRole.TILE_WALL, 0.25f)
        acc.box("west_masonry_top", (xStart + 4.5 - CENTER_X).toFloat(), 6.3f, zLocal, 9.5f, 1.8f, 10.4f, MeshMaterialRole.TILE_WALL, 0.25f)
        // Newer bunker bolted steel adapter collar clamped across old masonry seam
        acc.box("west_adapter_n", (xStart + 9.2 - CENTER_X).toFloat(), 2.9f, zLocal - 3.35f, 0.65f, 5.8f, 0.9f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("west_adapter_s", (xStart + 9.2 - CENTER_X).toFloat(), 2.9f, zLocal + 3.35f, 0.65f, 5.8f, 0.9f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        // Fallen rubble mound clear of tracks below west breach
        meshAcc.addPyramidMound(
            MeshMaterialRole.BRECCIA_ROCK,
            (xStart + 10.0).toFloat(), -13.2f, (BRIDGE_Z + 6.2).toFloat(),
            2.6f, 1.4f, 2.2f, 0.35f
        )
    }

    private fun buildEastDeepBunkerAirlock(acc: LandmarkSpecAccumulator, meshAcc: RoleMeshAccumulator) {
        // Newer-era heavy PRESSURIZED_BLAST_AIRLOCK recessed into east cliff face (flush at T2=-12.0m)
        val zLocal = (BRIDGE_Z - CENTER_Z).toFloat()
        val xEnd = MAX_X
        var step = 0
        while (step <= 5) {
            val wx = xEnd - step * STEEL_LAG_SPACING_M
            // Legs at Z = 1016 +/- 2.97m -> seated strictly on +/-3.2m bridge deck!
            LandmarkGeometryCatalog.addRibCollar(
                acc.boxes,
                "east_lag_$step",
                wx.toFloat(),
                T2_DECK_Y.toFloat(),
                BRIDGE_Z.toFloat(),
                clearWidth = 5.5f,
                clearHeight = 5.2f,
                ribDepth = STEEL_LAG_COLLAR_M.toFloat(),
                ribThickness = 0.44f,
                alongZ = false,
                role = MeshMaterialRole.CAVERN_STEEL,
                emitColliders = false
            )
            step++
        }
        // Heavy bulkhead surround & recessed blast airlock frame
        acc.box("east_bulk_n", (xEnd - 4.5 - CENTER_X).toFloat(), 3.2f, zLocal - 4.2f, 10.0f, 6.4f, 2.4f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("east_bulk_s", (xEnd - 4.5 - CENTER_X).toFloat(), 3.2f, zLocal + 4.2f, 10.0f, 6.4f, 2.4f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        acc.box("east_bulk_top", (xEnd - 4.5 - CENTER_X).toFloat(), 6.3f, zLocal, 10.0f, 1.8f, 10.8f, MeshMaterialRole.BASALT_ROCK, 0.22f)
        // Open twin blast doors parked cleanly OUTSIDE track clearance (inner face Z = +/-2.05m)
        acc.box("east_airlock_leaf_n", (xEnd - 1.2 - CENTER_X).toFloat(), 2.6f, zLocal - 2.95f, 0.55f, 5.2f, 1.8f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("east_airlock_leaf_s", (xEnd - 1.2 - CENTER_X).toFloat(), 2.6f, zLocal + 2.95f, 0.55f, 5.2f, 1.8f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("east_airlock_led", (xEnd - 9.45 - CENTER_X).toFloat(), 5.65f, zLocal, 0.25f, 0.25f, 2.4f, MeshMaterialRole.STATUS_GREEN_LED, 1.0f, shadow = false)
        // Heavy diagonal rock-anchor tiebacks on east bulkhead face
        meshAcc.addOrientedBeam(
            MeshMaterialRole.CAVERN_STEEL,
            floatArrayOf((xEnd - 9.0).toFloat(), -6.5f, (BRIDGE_Z - 4.0).toFloat()),
            floatArrayOf((xEnd - 1.5).toFloat(), -2.0f, (BRIDGE_Z - 7.5).toFloat()),
            halfW = 0.32f, halfH = 0.32f, uvScale = 0.25f
        )
    }

    private fun buildLevel2RelayMezzanine(acc: LandmarkSpecAccumulator, meshAcc: RoleMeshAccumulator) {
        val lyMezz = (LEVEL2_Y - T2_DECK_Y).toFloat() // +4.8 m above T2
        val mezzCx = (((L2_MEZZ_MIN_X + L2_MEZZ_MAX_X) * 0.5) - CENTER_X).toFloat()
        val mezzCz = (((L2_MEZZ_MIN_Z + L2_MEZZ_MAX_Z) * 0.5) - CENTER_Z).toFloat()
        val mezzW = (L2_MEZZ_MAX_X - L2_MEZZ_MIN_X).toFloat()
        val mezzD = (L2_MEZZ_MAX_Z - L2_MEZZ_MIN_Z).toFloat()

        // Mezzanine steel deck slab
        acc.box("l2_mezz_deck", mezzCx, lyMezz - 0.16f, mezzCz, mezzW, 0.32f, mezzD, MeshMaterialRole.CAVERN_STEEL, 0.16f)
        // Overhead utility / conduit gantry arches — north leg sits flush on mezzanine deck (with knee brace below to l0_girder_n),
        // south leg runs full height down to T2 deck!
        val fullPostH = lyMezz + 3.6f // 8.4m from T2 (0.0 local) to arch top (8.4 local)
        val upperPostH = 3.6f         // 3.6m from mezzanine top (lyMezz) to arch top (lyMezz + 3.6)
        for (gx in listOf(854.0, 870.0, 886.0)) {
            val lxg = (gx - CENTER_X).toFloat()
            acc.box("l2_post_n_${gx.toInt()}", lxg, lyMezz + upperPostH * 0.5f, mezzCz - mezzD * 0.45f, 0.38f, upperPostH, 0.38f, MeshMaterialRole.CAVERN_STEEL, 0.22f)
            acc.box("l2_post_s_${gx.toInt()}", lxg, fullPostH * 0.5f, (BRIDGE_Z + 2.85 - CENTER_Z).toFloat(), 0.38f, fullPostH, 0.38f, MeshMaterialRole.CAVERN_STEEL, 0.22f)
            acc.box("l2_arch_${gx.toInt()}", lxg, lyMezz + 3.6f, (BRIDGE_Z - 1.6 - CENTER_Z).toFloat(), 0.42f, 0.55f, 10.6f, MeshMaterialRole.CAVERN_STEEL, 0.20f)
            // Cantilever knee-brace tying mezzanine north edge back into l0_girder_n
            meshAcc.addOrientedBeam(
                MeshMaterialRole.CAVERN_STEEL,
                floatArrayOf(gx.toFloat(), -13.1f, (BRIDGE_Z - 2.35).toFloat()),
                floatArrayOf(gx.toFloat(), LEVEL2_Y.toFloat() - 0.16f, (L2_MEZZ_MIN_Z + 0.18).toFloat()),
                halfW = 0.18f, halfH = 0.18f, uvScale = 0.25f
            )
        }
        // Relay equipment cabinets strictly on Level 2 mezzanine (ZERO rail obstruction)
        for ((i, rx) in listOf(858.0, 864.0, 878.0, 888.0).withIndex()) {
            val lrx = (rx - CENTER_X).toFloat()
            acc.box("relay_cab_$i", lrx, lyMezz + 1.15f, mezzCz - 0.95f, 2.2f, 2.3f, 0.95f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
            acc.box("relay_led_$i", lrx, lyMezz + 1.75f, mezzCz - 0.45f, 0.55f, 0.16f, 0.08f, if (i % 2 == 0) MeshMaterialRole.STATUS_GREEN_LED else MeshMaterialRole.EMERGENCY_LIGHT, 1.0f, shadow = false)
        }
        acc.box("relay_transformer", (872.0 - CENTER_X).toFloat(), lyMezz + 1.3f, mezzCz - 0.8f, 3.0f, 2.6f, 1.6f, MeshMaterialRole.BASALT_ROCK, 0.30f)
        // Walkable steel stair flight rising T2 (841.0, -12.0) -> Level 2 (849.0, -7.2)
        LandmarkGeometryCatalog.addSteppedRamp(
            acc.boxes,
            "l2_access_stair",
            ((L2_STAIR_MIN_X + L2_STAIR_MAX_X) * 0.5).toFloat(),
            ((L2_STAIR_MIN_Z + L2_STAIR_MAX_Z) * 0.5).toFloat(),
            T2_DECK_Y.toFloat(),
            LEVEL2_Y.toFloat(),
            (L2_STAIR_MAX_Z - L2_STAIR_MIN_Z).toFloat(),
            (L2_STAIR_MAX_X - L2_STAIR_MIN_X).toFloat(),
            steps = 12,
            alongZ = false,
            role = MeshMaterialRole.CAVERN_STEEL
        )
        // Diagonal brace from mezzanine back into main bridge truss
        meshAcc.addOrientedBeam(
            MeshMaterialRole.CAVERN_STEEL,
            floatArrayOf(894.0f, LEVEL2_Y.toFloat(), 1011.2f),
            floatArrayOf(902.0f, T2_DECK_Y.toFloat(), 1013.6f),
            halfW = 0.24f, halfH = 0.24f, uvScale = 0.25f
        )
        // Mezzanine lamps physically hanging from overhead arch beams
        anchoredLight(acc, (866.0 - CENTER_X).toFloat(), lyMezz + 3.1f, mezzCz, baseLy = lyMezz + 3.6f, emergency = false, nodeId = "BUS_BUNKER_RIFT")
        anchoredLight(acc, (886.0 - CENTER_X).toFloat(), lyMezz + 3.1f, mezzCz, baseLy = lyMezz + 3.6f, emergency = true, nodeId = "BUS_BUNKER_RIFT")
    }

    // -------------------------------------------------------------------------
    // C. VL_FAULT_DROP Vertical Connection (T2 -12.0 m -> T3 -24.0 m)
    // -------------------------------------------------------------------------

    private fun buildVlFaultDropAndT3Gallery(acc: LandmarkSpecAccumulator, meshAcc: RoleMeshAccumulator) {
        val lxPad = (VL_PAD_X - CENTER_X).toFloat()
        val lzPad = (VL_PAD_Z - CENTER_Z).toFloat()

        // Connecting catwalk bridging the 11.3 m offset between (834.5, 1008.0) and RouteGraph node (842.5, 1016.0)
        acc.box(
            "vl_catwalk_t2",
            (((CATWALK_MIN_X + CATWALK_MAX_X) * 0.5) - CENTER_X).toFloat(),
            -0.20f,
            (((CATWALK_MIN_Z + CATWALK_MAX_Z) * 0.5) - CENTER_Z).toFloat(),
            (CATWALK_MAX_X - CATWALK_MIN_X).toFloat(),
            0.40f,
            (CATWALK_MAX_Z - CATWALK_MIN_Z).toFloat(),
            MeshMaterialRole.CAVERN_STEEL,
            0.22f
        )

        // Steel hoist headframe tower & guide rails spanning T2 (-12.0) down past T3 (-24.0)
        for ((dx, dz) in listOf(-2.2f to -2.2f, 2.2f to -2.2f, -2.2f to 2.2f, 2.2f to 2.2f)) {
            acc.box(
                "vl_guide_${dx.toInt()}_${dz.toInt()}",
                lxPad + dx, -2.0f, lzPad + dz,
                0.38f, 23.0f, 0.38f,
                MeshMaterialRole.CAVERN_STEEL, 0.22f
            )
        }
        acc.box("vl_crown", lxPad, 9.6f, lzPad, 5.4f, 0.95f, 5.4f, MeshMaterialRole.CAVERN_STEEL, 0.22f)
        // Stalled steel elevator cage suspended mid-shaft (Y = -17.5 m = local -5.5 m)
        acc.box("vl_stalled_cage_floor", lxPad, -7.2f, lzPad, 3.6f, 0.25f, 3.6f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("vl_stalled_cage_roof", lxPad, -3.9f, lzPad, 3.6f, 0.25f, 3.6f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("vl_stalled_cage_w", lxPad - 1.72f, -5.55f, lzPad, 0.16f, 3.3f, 3.5f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("vl_stalled_cage_e", lxPad + 1.72f, -5.55f, lzPad, 0.16f, 3.3f, 3.5f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("vl_cage_amber", lxPad, -4.1f, lzPad + 1.80f, 0.45f, 0.22f, 0.12f, MeshMaterialRole.EMERGENCY_LIGHT, 1.0f, shadow = false)
        acc.cyl("vl_hoist_cable", lxPad, 2.8f, lzPad, 0.08f, 13.6f, PureAxis.Y, 6, MeshMaterialRole.CAVERN_STEEL)

        // Manual bypass switchback stairs: T2 (-12.0) -> mid (-18.0) -> T3 (-24.0)
        LandmarkGeometryCatalog.addSteppedRamp(
            acc.boxes,
            "vl_flight_upper",
            ((VL_UPPER_FLIGHT_MIN_X + VL_UPPER_FLIGHT_MAX_X) * 0.5).toFloat(),
            ((VL_FLIGHT_END_Z + VL_FLIGHT_START_Z) * 0.5).toFloat(),
            MID_LANDING_Y.toFloat(),
            T2_DECK_Y.toFloat(),
            (VL_UPPER_FLIGHT_MAX_X - VL_UPPER_FLIGHT_MIN_X).toFloat(),
            (VL_FLIGHT_START_Z - VL_FLIGHT_END_Z).toFloat(),
            steps = 16,
            alongZ = true,
            role = MeshMaterialRole.CAVERN_STEEL
        )
        acc.box(
            "vl_mid_landing",
            (((VL_MID_MIN_X + VL_MID_MAX_X) * 0.5) - CENTER_X).toFloat(),
            (MID_LANDING_Y - T2_DECK_Y).toFloat() - 0.18f,
            (((VL_MID_MIN_Z + VL_MID_MAX_Z) * 0.5) - CENTER_Z).toFloat(),
            (VL_MID_MAX_X - VL_MID_MIN_X).toFloat(),
            0.36f,
            (VL_MID_MAX_Z - VL_MID_MIN_Z).toFloat(),
            MeshMaterialRole.CONCRETE_FLOOR,
            0.35f
        )
        LandmarkGeometryCatalog.addSteppedRamp(
            acc.boxes,
            "vl_flight_lower",
            ((VL_LOWER_FLIGHT_MIN_X + VL_LOWER_FLIGHT_MAX_X) * 0.5).toFloat(),
            ((VL_FLIGHT_END_Z + VL_FLIGHT_START_Z) * 0.5).toFloat(),
            MID_LANDING_Y.toFloat(),
            T3_GALLERY_Y.toFloat(),
            (VL_LOWER_FLIGHT_MAX_X - VL_LOWER_FLIGHT_MIN_X).toFloat(),
            (VL_FLIGHT_START_Z - VL_FLIGHT_END_Z).toFloat(),
            steps = 16,
            alongZ = true,
            role = MeshMaterialRole.CAVERN_STEEL
        )

        // T3 lower rift relay & observation gallery (fixed Y = -24.0 m)
        val lyT3 = (T3_GALLERY_Y - T2_DECK_Y).toFloat()
        val t3Cx = (((T3_GALLERY_MIN_X + T3_GALLERY_MAX_X) * 0.5) - CENTER_X).toFloat()
        val t3Cz = (((T3_GALLERY_MIN_Z + T3_GALLERY_MAX_Z) * 0.5) - CENTER_Z).toFloat()
        val t3W = (T3_GALLERY_MAX_X - T3_GALLERY_MIN_X).toFloat()
        val t3D = (T3_GALLERY_MAX_Z - T3_GALLERY_MIN_Z).toFloat()
        acc.box("t3_gallery_deck", t3Cx, lyT3 - 0.28f, t3Cz, t3W, 0.56f, t3D, MeshMaterialRole.CONCRETE_FLOOR, 0.26f)
        acc.box("t3_relay_a", t3Cx - 6.0f, lyT3 + 1.2f, t3Cz + 5.8f, 3.4f, 2.4f, 1.0f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("t3_relay_b", t3Cx + 4.5f, lyT3 + 1.2f, t3Cz + 5.8f, 3.4f, 2.4f, 1.0f, MeshMaterialRole.CAVERN_STEEL, 0.25f)
        acc.box("t3_led_strip", t3Cx - 6.0f, lyT3 + 1.8f, t3Cz + 5.2f, 1.2f, 0.16f, 0.08f, MeshMaterialRole.STATUS_GREEN_LED, 1.0f, shadow = false)
        acc.box("t3_rail_e", t3Cx + t3W * 0.49f, lyT3 + 0.55f, t3Cz, 0.12f, 1.1f, t3D, MeshMaterialRole.CAVERN_STEEL, 0.30f, shadow = false)
        acc.box("t3_rail_s", t3Cx, lyT3 + 0.55f, t3Cz + t3D * 0.49f, t3W, 1.1f, 0.12f, MeshMaterialRole.CAVERN_STEEL, 0.30f, shadow = false)
        meshAcc.addOrientedBeam(
            MeshMaterialRole.CAVERN_STEEL,
            floatArrayOf(T3_GALLERY_MAX_X.toFloat() - 2f, T3_GALLERY_Y.toFloat(), T3_GALLERY_MIN_Z.toFloat() + 2f),
            floatArrayOf((T3_GALLERY_MAX_X - 16.0).toFloat(), -38.0f, T3_GALLERY_MIN_Z.toFloat() + 4f),
            halfW = 0.45f, halfH = 0.45f, uvScale = 0.22f
        )
        meshAcc.addOrientedBeam(
            MeshMaterialRole.CAVERN_STEEL,
            floatArrayOf(T3_GALLERY_MAX_X.toFloat() - 2f, T3_GALLERY_Y.toFloat(), T3_GALLERY_MAX_Z.toFloat() - 2f),
            floatArrayOf((T3_GALLERY_MAX_X - 16.0).toFloat(), -38.0f, T3_GALLERY_MAX_Z.toFloat() - 4f),
            halfW = 0.45f, halfH = 0.45f, uvScale = 0.22f
        )
        anchoredLight(acc, t3Cx + 8.0f, lyT3 + 3.2f, t3Cz, baseLy = lyT3, emergency = true, nodeId = "BUS_BUNKER_RIFT")
        anchoredLight(acc, lxPad + 2.6f, lyT3 + 3.4f, lzPad, baseLy = lyT3, emergency = false, nodeId = "BUS_BUNKER_RIFT")
    }

    // -------------------------------------------------------------------------
    // D. Distant Far-Shell Macro Proxy (360 m N-S along GEO_RIFT_FAULTLINE_S)
    // -------------------------------------------------------------------------

    private fun buildFarShellMacroProxy(farAcc: RoleMeshAccumulator, silhouetteOnly: Boolean) {
        val rockRole = if (silhouetteOnly) MeshMaterialRole.DARK_SILHOUETTE else MeshMaterialRole.BASALT_ROCK
        val extensions = listOf(
            FAR_SHELL_MIN_Z to MIN_Z,
            MAX_Z to FAR_SHELL_MAX_Z
        )
        for ((z0, z1) in extensions) {
            val zMid = (z0 + z1) * 0.5
            for (sideIdx in 0..1) {
                val side = if (sideIdx == 0) -1.0 else 1.0
                val xNear = CENTER_X + side * 48.0
                val xFar = CENTER_X + side * 56.0
                val p0 = floatArrayOf(xNear.toFloat(), -44f, z0.toFloat())
                val p1 = floatArrayOf(xNear.toFloat(), 24f, z0.toFloat())
                val p2 = floatArrayOf(xFar.toFloat(), 26f, z1.toFloat())
                val p3 = floatArrayOf(xFar.toFloat(), -44f, z1.toFloat())
                if (side < 0.0) {
                    farAcc.addFacetedTri(rockRole, p0, p1, p2, 0.04f)
                    farAcc.addFacetedTri(rockRole, p0, p2, p3, 0.04f)
                } else {
                    farAcc.addFacetedTri(rockRole, p0, p2, p1, 0.04f)
                    farAcc.addFacetedTri(rockRole, p0, p3, p2, 0.04f)
                }
                farAcc.addOrientedBeam(
                    rockRole,
                    floatArrayOf((CENTER_X + side * 42.0).toFloat(), -42f, zMid.toFloat()),
                    floatArrayOf((CENTER_X + side * 50.0).toFloat(), 20f, (zMid + side * 8.0).toFloat()),
                    halfW = 5.5f, halfH = 6.5f, uvScale = 0.04f
                )
            }
            if (!silhouetteOnly) {
                // Faint distant suspended steel truss anchored between far-shell cliffs + attached beacon
                farAcc.addOrientedBeam(
                    MeshMaterialRole.CAVERN_STEEL,
                    floatArrayOf((CENTER_X - 48.0).toFloat(), -4.0f, zMid.toFloat()),
                    floatArrayOf((CENTER_X + 48.0).toFloat(), -7.5f, (zMid + 6.0).toFloat()),
                    halfW = 0.65f, halfH = 0.75f, uvScale = 0.08f
                )
                farAcc.addBox(
                    MeshMaterialRole.EMERGENCY_LIGHT,
                    CENTER_X.toFloat(), -5.75f, (zMid + 3.0).toFloat(),
                    1.6f, 0.9f, 1.6f, 1.0f
                )
            }
            // Deep far endcap facing strictly INTO the cavern (+Z at MIN_Z end, -Z at MAX_Z end)
            val zEnd = if (z0 < CENTER_Z) FAR_SHELL_MIN_Z else FAR_SHELL_MAX_Z
            val normalIntoChasm = if (z0 < CENTER_Z) 1f else -1f
            val e0 = floatArrayOf((CENTER_X - 60.0).toFloat(), -46f, zEnd.toFloat())
            val e1 = floatArrayOf((CENTER_X + 60.0).toFloat(), -46f, zEnd.toFloat())
            val e2 = floatArrayOf((CENTER_X + 60.0).toFloat(), 28f, zEnd.toFloat())
            val e3 = floatArrayOf((CENTER_X - 60.0).toFloat(), 28f, zEnd.toFloat())
            if (normalIntoChasm > 0f) {
                // (e1 - e0) x (e2 - e0) = (+X) x (+Y) = +Z (into chasm!)
                farAcc.addFacetedTri(rockRole, e0, e1, e2, 0.03f)
                farAcc.addFacetedTri(rockRole, e0, e2, e3, 0.03f)
            } else {
                // (e2 - e0) x (e1 - e0) = (+X,+Y) x (+X) = -Z (into chasm!)
                farAcc.addFacetedTri(rockRole, e0, e2, e1, 0.03f)
                farAcc.addFacetedTri(rockRole, e0, e3, e2, 0.03f)
            }
        }
    }

    // -------------------------------------------------------------------------
    // E. Safe Non-Overlapping Colliders (2D XZ aware)
    // -------------------------------------------------------------------------

    private fun emitSafeGuardColliders(acc: LandmarkSpecAccumulator) {
        if (!acc.budget.includeColliders) return
        // Far end caps of continuing west/east tunnel sleeves (leaving full X=[810.5..938.5] portals OPEN!)
        acc.colliders.add(AabbCollider(MIN_X - 16.2, MIN_X - 15.2, BRIDGE_MIN_Z - 1.2, BRIDGE_MAX_Z + 1.2, "fc_west_sleeve_cap"))
        acc.colliders.add(AabbCollider(MAX_X + 15.2, MAX_X + 16.2, BRIDGE_MIN_Z - 1.2, BRIDGE_MAX_Z + 1.2, "fc_east_sleeve_cap"))
        // Continuing tunnel north/south side walls
        acc.colliders.add(AabbCollider(MIN_X - 16.0, MIN_X, BRIDGE_MIN_Z - 1.2, BRIDGE_MIN_Z - 0.3, "fc_west_sleeve_n"))
        acc.colliders.add(AabbCollider(MIN_X - 16.0, MIN_X, BRIDGE_MAX_Z + 0.3, BRIDGE_MAX_Z + 1.2, "fc_west_sleeve_s"))
        acc.colliders.add(AabbCollider(MAX_X, MAX_X + 16.0, BRIDGE_MIN_Z - 1.2, BRIDGE_MIN_Z - 0.3, "fc_east_sleeve_n"))
        acc.colliders.add(AabbCollider(MAX_X, MAX_X + 16.0, BRIDGE_MAX_Z + 0.3, BRIDGE_MAX_Z + 1.2, "fc_east_sleeve_s"))
        // Bridge north/south guardrails (non-overlapping segments; overlapping decks guarded by enforceWalkableBounds)
        acc.colliders.add(AabbCollider(MIN_X, 827.5, BRIDGE_MIN_Z - 0.8, BRIDGE_MIN_Z, "fc_rail_n_west"))
        acc.colliders.add(AabbCollider(896.5, MAX_X, BRIDGE_MIN_Z - 0.8, BRIDGE_MIN_Z, "fc_rail_n_east"))
        acc.colliders.add(AabbCollider(MIN_X, 827.5, BRIDGE_MAX_Z, BRIDGE_MAX_Z + 0.8, "fc_rail_s_west"))
        acc.colliders.add(AabbCollider(858.5, MAX_X, BRIDGE_MAX_Z, BRIDGE_MAX_Z + 0.8, "fc_rail_s_east"))
        // Mezzanine back north edge & east end guardrail
        acc.colliders.add(AabbCollider(L2_MEZZ_MIN_X, L2_MEZZ_MAX_X, L2_MEZZ_MIN_Z - 0.7, L2_MEZZ_MIN_Z, "fc_l2_north_rail"))
        acc.colliders.add(AabbCollider(L2_MEZZ_MAX_X, L2_MEZZ_MAX_X + 0.7, L2_MEZZ_MIN_Z, L2_MEZZ_MAX_Z, "fc_l2_east_rail"))
        // Outer abyss rim bounds past T3 gallery / stair zone
        acc.colliders.add(AabbCollider(827.0, 827.8, 991.0, 1022.5, "fc_t3_west_rim"))
        acc.colliders.add(AabbCollider(830.0, 839.0, 990.5, 991.3, "fc_mid_north_rim"))
        acc.colliders.add(AabbCollider(827.5, 858.5, 1022.2, 1023.0, "fc_t3_south_rim"))
        acc.colliders.add(AabbCollider(839.0, 839.8, 991.0, 1004.2, "fc_vl_east_rim"))
        // West portal masonry jambs outside track clearance
        acc.colliders.add(AabbCollider(MIN_X, MIN_X + 9.2, BRIDGE_MIN_Z - 2.0, BRIDGE_MIN_Z - 0.2, "fc_west_jamb_n"))
        acc.colliders.add(AabbCollider(MIN_X, MIN_X + 9.2, BRIDGE_MAX_Z + 0.2, BRIDGE_MAX_Z + 2.0, "fc_west_jamb_s"))
        // East blast bulkhead jambs outside track clearance
        acc.colliders.add(AabbCollider(MAX_X - 9.2, MAX_X, BRIDGE_MIN_Z - 2.0, BRIDGE_MIN_Z - 0.2, "fc_east_jamb_n"))
        acc.colliders.add(AabbCollider(MAX_X - 9.2, MAX_X, BRIDGE_MAX_Z + 0.2, BRIDGE_MAX_Z + 2.0, "fc_east_jamb_s"))
    }
}

/**
 * Pure-Kotlin accumulator for arbitrary faceted triangles, oriented beams, and pyramidal scree mounds
 * batched strictly into 1 PureMesh per MeshMaterialRole (minimal draw calls).
 */
private class RoleMeshAccumulator {
    private val vertsByRole = LinkedHashMap<MeshMaterialRole, MutableList<PureVertex>>()
    private val idxByRole = LinkedHashMap<MeshMaterialRole, MutableList<Int>>()

    fun addFacetedTri(
        role: MeshMaterialRole,
        p0: FloatArray,
        p1: FloatArray,
        p2: FloatArray,
        uvScale: Float
    ) {
        val e1x = p1[0] - p0[0]; val e1y = p1[1] - p0[1]; val e1z = p1[2] - p0[2]
        val e2x = p2[0] - p0[0]; val e2y = p2[1] - p0[1]; val e2z = p2[2] - p0[2]
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt((nx * nx + ny * ny + nz * nz).toDouble()).toFloat()
        if (!len.isFinite() || len < 1e-4f) return
        nx /= len; ny /= len; nz /= len

        val vOut = vertsByRole.getOrPut(role) { ArrayList() }
        val iOut = idxByRole.getOrPut(role) { ArrayList() }
        val base = vOut.size
        val useZ = abs(nx) >= abs(nz)
        fun uOf(p: FloatArray): Float = (if (useZ) p[2] else p[0]) * uvScale
        fun vOf(p: FloatArray): Float = (if (abs(ny) > 0.7f) p[2] else p[1]) * uvScale

        vOut.add(PureVertex(p0[0], p0[1], p0[2], nx, ny, nz, uOf(p0), vOf(p0)))
        vOut.add(PureVertex(p1[0], p1[1], p1[2], nx, ny, nz, uOf(p1), vOf(p1)))
        vOut.add(PureVertex(p2[0], p2[1], p2[2], nx, ny, nz, uOf(p2), vOf(p2)))
        iOut.add(base); iOut.add(base + 1); iOut.add(base + 2)
    }

    fun addQuad(role: MeshMaterialRole, p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, uvScale: Float) {
        addFacetedTri(role, p0, p1, p2, uvScale)
        addFacetedTri(role, p0, p2, p3, uvScale)
    }

    fun addBox(role: MeshMaterialRole, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, uvScale: Float) {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val x0 = cx - hx; val x1 = cx + hx; val y0 = cy - hy; val y1 = cy + hy; val z0 = cz - hz; val z1 = cz + hz
        addQuad(role, floatArrayOf(x0, y0, z1), floatArrayOf(x1, y0, z1), floatArrayOf(x1, y1, z1), floatArrayOf(x0, y1, z1), uvScale)
        addQuad(role, floatArrayOf(x1, y0, z0), floatArrayOf(x0, y0, z0), floatArrayOf(x0, y1, z0), floatArrayOf(x1, y1, z0), uvScale)
        addQuad(role, floatArrayOf(x1, y0, z1), floatArrayOf(x1, y0, z0), floatArrayOf(x1, y1, z0), floatArrayOf(x1, y1, z1), uvScale)
        addQuad(role, floatArrayOf(x0, y0, z0), floatArrayOf(x0, y0, z1), floatArrayOf(x0, y1, z1), floatArrayOf(x0, y1, z0), uvScale)
        addQuad(role, floatArrayOf(x0, y1, z1), floatArrayOf(x1, y1, z1), floatArrayOf(x1, y1, z0), floatArrayOf(x0, y1, z0), uvScale)
        addQuad(role, floatArrayOf(x0, y0, z0), floatArrayOf(x1, y0, z0), floatArrayOf(x1, y0, z1), floatArrayOf(x0, y0, z1), uvScale)
    }

    fun addOrientedBeam(
        role: MeshMaterialRole,
        p0: FloatArray,
        p1: FloatArray,
        halfW: Float,
        halfH: Float,
        uvScale: Float
    ) {
        var dx = p1[0] - p0[0]; var dy = p1[1] - p0[1]; var dz = p1[2] - p0[2]
        val len = sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
        if (len < 0.05f) return
        dx /= len; dy /= len; dz /= len
        val refX = if (abs(dy) < 0.85f) 0f else 1f
        val refY = if (abs(dy) < 0.85f) 1f else 0f
        val refZ = 0f
        // right = normalize(dir x ref)
        var rx = dy * refZ - dz * refY
        var ry = dz * refX - dx * refZ
        var rz = dx * refY - dy * refX
        val rLen = sqrt((rx * rx + ry * ry + rz * rz).toDouble()).toFloat().coerceAtLeast(1e-4f)
        rx /= rLen; ry /= rLen; rz /= rLen
        // up = right x dir
        val ux = ry * dz - rz * dy
        val uy = rz * dx - rx * dz
        val uz = rx * dy - ry * dx

        fun corner(p: FloatArray, sR: Float, sU: Float): FloatArray = floatArrayOf(
            p[0] + rx * halfW * sR + ux * halfH * sU,
            p[1] + ry * halfW * sR + uy * halfH * sU,
            p[2] + rz * halfW * sR + uz * halfH * sU
        )
        val a0 = corner(p0, -1f, -1f); val a1 = corner(p0, 1f, -1f); val a2 = corner(p0, 1f, 1f); val a3 = corner(p0, -1f, 1f)
        val b0 = corner(p1, -1f, -1f); val b1 = corner(p1, 1f, -1f); val b2 = corner(p1, 1f, 1f); val b3 = corner(p1, -1f, 1f)

        addQuad(role, a0, b0, b1, a1, uvScale) // bottom
        addQuad(role, a1, b1, b2, a2, uvScale) // right
        addQuad(role, a2, b2, b3, a3, uvScale) // top
        addQuad(role, a3, b3, b0, a0, uvScale) // left
        addQuad(role, a0, a1, a2, a3, uvScale) // cap0
        addQuad(role, b3, b2, b1, b0, uvScale) // cap1
    }

    fun addPyramidMound(
        role: MeshMaterialRole,
        cx: Float,
        baseY: Float,
        cz: Float,
        sx: Float,
        height: Float,
        sz: Float,
        uvScale: Float
    ) {
        val hx = sx * 0.5f; val hz = sz * 0.5f
        val apex = floatArrayOf(cx + sx * 0.08f, baseY + height, cz - sz * 0.06f)
        val p0 = floatArrayOf(cx - hx, baseY, cz - hz)
        val p1 = floatArrayOf(cx + hx, baseY, cz - hz)
        val p2 = floatArrayOf(cx + hx, baseY, cz + hz)
        val p3 = floatArrayOf(cx - hx, baseY, cz + hz)
        // Outward-facing CCW triangles around apex
        addFacetedTri(role, p1, p0, apex, uvScale)
        addFacetedTri(role, p2, p1, apex, uvScale)
        addFacetedTri(role, p3, p2, apex, uvScale)
        addFacetedTri(role, p0, p3, apex, uvScale)
    }

    fun buildAll(prefix: String): List<PureMesh> =
        vertsByRole.keys.map { role ->
            PureMesh(role, vertsByRole.getValue(role), idxByRole.getValue(role), "${prefix}_${role.name}")
        }
}
