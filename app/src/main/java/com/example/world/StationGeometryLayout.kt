package com.example.world

/**
 * Pure-Kotlin single source of truth for Central Metro Station, North connector,
 * ribbed track cave, and repeating transit cave sleeve geometry + colliders.
 *
 * Consumed directly by [StationGeometryBuilder] (rendering) and JVM audit tests
 * (zero duplicated box coordinates or collider literals in tests).
 */
enum class StationMaterialGroup {
    CONCRETE,
    FLOOR,
    TILE,
    PIPE,
    RAIL,
    FLUORESCENT,
    EMERGENCY
}

enum class StationAxis {
    X,
    Y,
    Z
}

data class StationBoxSpec(
    val tag: String,
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val uvScale: Float,
    val material: StationMaterialGroup
) {
    val minX: Double get() = cx.toDouble() - sx.toDouble() * 0.5
    val maxX: Double get() = cx.toDouble() + sx.toDouble() * 0.5
    val minY: Double get() = cy.toDouble() - sy.toDouble() * 0.5
    val maxY: Double get() = cy.toDouble() + sy.toDouble() * 0.5
    val minZ: Double get() = cz.toDouble() - sz.toDouble() * 0.5
    val maxZ: Double get() = cz.toDouble() + sz.toDouble() * 0.5

    fun toAabbCollider(): AabbCollider = AabbCollider(minX, maxX, minZ, maxZ, tag)
}

data class StationCylinderSpec(
    val tag: String,
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val radius: Float,
    val length: Float,
    val axis: StationAxis,
    val segments: Int,
    val uvScale: Float,
    val material: StationMaterialGroup
)

data class CentralMetroSpec(
    val boxes: List<StationBoxSpec>,
    val cylinders: List<StationCylinderSpec>,
    val staticColliders: List<AabbCollider>,
    val dockedBarrierColliders: List<AabbCollider>,
    val lightAnchors: List<Triple<Double, Double, Double>>
)

object StationGeometryLayout {

    fun buildCentralMetroSpec(doorwayBaysZ: List<Pair<Double, Double>>): CentralMetroSpec {
        val boxes = ArrayList<StationBoxSpec>(160)
        val cylinders = ArrayList<StationCylinderSpec>(16)
        val staticColliders = ArrayList<AabbCollider>(48)
        val dockedBarriers = ArrayList<AabbCollider>(8)
        val lightAnchors = ArrayList<Triple<Double, Double, Double>>(24)

        fun box(tag: String, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, uv: Float, mat: StationMaterialGroup) {
            boxes.add(StationBoxSpec(tag, cx, cy, cz, sx, sy, sz, uv, mat))
        }

        fun cyl(tag: String, cx: Float, cy: Float, cz: Float, r: Float, len: Float, axis: StationAxis, seg: Int, uv: Float, mat: StationMaterialGroup) {
            cylinders.add(StationCylinderSpec(tag, cx, cy, cz, r, len, axis, seg, uv, mat))
        }

        // Station floor, extended concrete track-side pit riser (-1.3769..0.0) & tactile edge strip
        val pitBedY = MetroTrainGeometrySpec.PIT_BED_Y.toFloat() // -1.3769 m
        val pitFloorCy = MetroTrainGeometrySpec.PIT_FLOOR_CENTER_Y.toFloat() // -1.5269 m
        val railCy = MetroTrainGeometrySpec.RAIL_CENTER_Y.toFloat() // -1.2669 m
        val tieCy = MetroTrainGeometrySpec.TIE_CENTER_Y.toFloat() // -1.3269 m
        val riserH = -pitBedY
        box("station_floor", 20.5f, -0.15f, 0f, 44.0f, 0.30f, 72.0f, 0.32f, StationMaterialGroup.FLOOR)
        box("platform_overhang", -1.62f, pitBedY * 0.5f, 0f, 0.24f, riserH, 72.0f, 0.5f, StationMaterialGroup.CONCRETE)
        box("platform_tactile_strip", -1.46f, 0.005f, 0f, 0.10f, 0.02f, 72.0f, 0.8f, StationMaterialGroup.RAIL)

        // Track cave slab, perimeter walls, shifted east cave walls & portal columns, roof & end caps
        box("cave_floor", -6.65f, pitFloorCy, 0f, 11.9f, 0.30f, 152.0f, 0.32f, StationMaterialGroup.CONCRETE)
        box("cave_west_wall", -12.5f, 3.90f, 0f, 0.60f, 11.20f, 152.0f, 0.28f, StationMaterialGroup.CONCRETE)
        box("cave_east_wall_n", -0.975f, 3.00f, -56.18f, 0.45f, 9.40f, 39.64f, 0.3f, StationMaterialGroup.CONCRETE)
        box("cave_east_wall_s", -0.975f, 3.00f, 56.18f, 0.45f, 9.40f, 39.64f, 0.3f, StationMaterialGroup.CONCRETE)
        box("cave_portal_col_n", -1.02f, 3.75f, -36.18f, 0.48f, 10.90f, 0.36f, 0.35f, StationMaterialGroup.CONCRETE)
        box("cave_portal_col_s", -1.02f, 3.75f, 36.18f, 0.48f, 10.90f, 0.36f, 0.35f, StationMaterialGroup.CONCRETE)
        box("cave_roof_n", -6.70f, 7.10f, -56.0f, 12.0f, 0.50f, 40.0f, 0.3f, StationMaterialGroup.CONCRETE)
        box("cave_roof_s", -6.70f, 7.10f, 56.0f, 12.0f, 0.50f, 40.0f, 0.3f, StationMaterialGroup.CONCRETE)
        box("cave_north_end", -6.70f, 3.00f, -76.0f, 12.0f, 9.40f, 0.60f, 0.3f, StationMaterialGroup.CONCRETE)
        box("cave_south_end", -6.70f, 3.00f, 76.0f, 12.0f, 9.40f, 0.60f, 0.3f, StationMaterialGroup.CONCRETE)

        // Structural ribs every 6 m; east corner piers & emergency lights in enclosed ends
        for (rz in -72..72 step 6) {
            val fz = rz.toFloat()
            box("cave_rib_west_col_$rz", -11.7f, 3.70f, fz, 1.10f, 10.80f, 0.85f, 0.4f, StationMaterialGroup.CONCRETE)
            box("cave_rib_west_haunch_$rz", -10.4f, 7.90f, fz, 2.20f, 1.60f, 0.85f, 0.4f, StationMaterialGroup.CONCRETE)
            box("cave_rib_west_curb_$rz", -11.4f, -0.025f, fz, 1.60f, 3.35f, 1.05f, 0.4f, StationMaterialGroup.CONCRETE)
            val beamY = if (rz < -36 || rz > 36) 6.55f else 8.65f
            box("cave_beam_$rz", -6.625f, beamY, fz, 11.75f, 0.75f, 0.75f, 0.4f, StationMaterialGroup.CONCRETE)
            if (rz < -36 || rz > 36) {
                box("cave_east_pier_$rz", -0.925f, 2.65f, fz, 0.65f, 8.70f, 0.80f, 0.4f, StationMaterialGroup.CONCRETE)
                if (rz % 12 == 0) {
                    box("cave_emerg_light_$rz", -11.05f, 2.60f, fz, 0.14f, 0.42f, 0.24f, 1.0f, StationMaterialGroup.EMERGENCY)
                }
            }
        }

        // Cave utility pipes & running rails/ties (top of rail at -1.1569 m)
        cyl("cave_pipe_upper", -11.05f, 5.20f, 0f, 0.22f, 148.0f, StationAxis.Z, 10, 0.4f, StationMaterialGroup.PIPE)
        cyl("cave_pipe_lower", -11.05f, 4.55f, 0f, 0.14f, 148.0f, StationAxis.Z, 8, 0.4f, StationMaterialGroup.PIPE)
        cyl("cave_pipe_roof_n", -7.0f, 6.05f, -56.0f, 0.16f, 40.0f, StationAxis.Z, 8, 0.4f, StationMaterialGroup.PIPE)
        cyl("cave_pipe_roof_s", -7.0f, 6.05f, 56.0f, 0.16f, 40.0f, StationAxis.Z, 8, 0.4f, StationMaterialGroup.PIPE)

        box("track_rail_west", -4.84f, railCy, 0f, 0.12f, 0.22f, 148.0f, 1.0f, StationMaterialGroup.RAIL)
        box("track_rail_east", -2.96f, railCy, 0f, 0.12f, 0.22f, 148.0f, 1.0f, StationMaterialGroup.RAIL)
        for (zTie in -72..72 step 2) {
            box("track_tie_$zTie", -3.90f, tieCy, zTie.toFloat(), 3.0f, 0.10f, 0.30f, 0.8f, StationMaterialGroup.CONCRETE)
        }

        // Station ceiling & transverse girders
        box("station_ceiling", 15.0f, 9.45f, 0f, 56.0f, 0.50f, 72.0f, 0.25f, StationMaterialGroup.CONCRETE)
        for (gz in -36..36 step 12) {
            box("station_girder_$gz", 20.5f, 8.75f, gz.toFloat(), 44.0f, 0.90f, 0.85f, 0.35f, StationMaterialGroup.CONCRETE)
        }

        // East station wall & portal frame (opening z in [-2.20, +2.20])
        box("station_east_wall_n", 42.68f, 4.60f, -19.5f, 0.36f, 9.20f, 33.0f, 0.35f, StationMaterialGroup.TILE)
        box("station_east_wall_s", 42.68f, 4.60f, 19.5f, 0.36f, 9.20f, 33.0f, 0.35f, StationMaterialGroup.TILE)
        box("station_east_lintel_tile", 42.68f, 7.00f, 0f, 0.36f, 4.40f, 6.0f, 0.35f, StationMaterialGroup.TILE)
        box("east_portal_header", 42.55f, 4.20f, 0f, 0.70f, 1.20f, 6.0f, 0.4f, StationMaterialGroup.CONCRETE)
        box("east_portal_jamb_n", 42.55f, 1.80f, -2.60f, 0.70f, 3.60f, 0.80f, 0.4f, StationMaterialGroup.CONCRETE)
        box("east_portal_jamb_s", 42.55f, 1.80f, 2.60f, 0.70f, 3.60f, 0.80f, 0.4f, StationMaterialGroup.CONCRETE)
        box("east_portal_trim_n", 42.55f, 1.80f, -2.25f, 0.76f, 3.60f, 0.12f, 0.5f, StationMaterialGroup.PIPE)
        box("east_portal_trim_s", 42.55f, 1.80f, 2.25f, 0.76f, 3.60f, 0.12f, 0.5f, StationMaterialGroup.PIPE)
        box("east_portal_trim_top", 42.55f, 3.65f, 0f, 0.76f, 0.14f, 4.62f, 0.5f, StationMaterialGroup.PIPE)

        // North station wall & portal frame (opening x in [17.80, 22.20])
        box("station_north_wall_w", 7.87f, 4.60f, -36.18f, 18.26f, 9.20f, 0.36f, 0.35f, StationMaterialGroup.TILE)
        box("station_north_wall_e", 32.75f, 4.60f, -36.18f, 19.5f, 9.20f, 0.36f, 0.35f, StationMaterialGroup.TILE)
        box("station_north_lintel_tile", 20.0f, 7.00f, -36.18f, 6.0f, 4.40f, 0.36f, 0.35f, StationMaterialGroup.TILE)
        box("north_portal_header", 20.0f, 4.20f, -36.05f, 6.0f, 1.20f, 0.70f, 0.4f, StationMaterialGroup.CONCRETE)
        box("north_portal_jamb_w", 17.40f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f, StationMaterialGroup.CONCRETE)
        box("north_portal_jamb_e", 22.60f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f, StationMaterialGroup.CONCRETE)
        box("north_portal_trim_w", 17.75f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f, StationMaterialGroup.PIPE)
        box("north_portal_trim_e", 22.25f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f, StationMaterialGroup.PIPE)
        box("north_portal_trim_top", 20.0f, 3.65f, -36.05f, 4.62f, 0.14f, 0.76f, 0.5f, StationMaterialGroup.PIPE)

        // North connector tunnel segments & corner room (mirrors ChunkGeometryBuilder.addTunnelSegment)
        addTunnelSegmentSpec(
            tagPrefix = "north_leg",
            cx = 20.0f, cz = -40.9f, length = 9.8f, alongZ = true, halfW = 2.2f,
            openNorth = true, openSouth = true, openEast = false, openWest = false,
            boxes = boxes, cylinders = cylinders, colliders = staticColliders, lights = lightAnchors
        )
        box("north_corner_floor", 20.0f, -0.15f, -48.0f, 5.1f, 0.30f, 5.1f, 0.4f, StationMaterialGroup.FLOOR)
        box("north_corner_ceiling", 20.0f, 3.75f, -48.0f, 5.1f, 0.30f, 5.1f, 0.4f, StationMaterialGroup.CONCRETE)
        box("north_corner_n_wall", 20.0f, 1.80f, -50.375f, 4.4f, 3.60f, 0.35f, 0.4f, StationMaterialGroup.TILE)
        box("north_corner_w_wall", 17.625f, 1.80f, -48.0f, 0.35f, 3.60f, 4.4f, 0.4f, StationMaterialGroup.TILE)
        box("north_corner_light", 20.0f, 3.55f, -48.0f, 0.8f, 0.06f, 0.8f, 1.0f, StationMaterialGroup.FLUORESCENT)
        lightAnchors.add(Triple(20.0, 3.15, -48.0))
        staticColliders.add(AabbCollider(17.8, 22.2, -50.55, -50.2, "north_corner_n"))
        staticColliders.add(AabbCollider(17.45, 17.8, -50.2, -45.8, "north_corner_w"))
        addTunnelSegmentSpec(
            tagPrefix = "north_east_leg",
            cx = 32.35f, cz = -48.0f, length = 20.3f, alongZ = false, halfW = 2.2f,
            openNorth = false, openSouth = false, openEast = true, openWest = true,
            boxes = boxes, cylinders = cylinders, colliders = staticColliders, lights = lightAnchors
        )

        // South wall, concourse pillars, islands & benches
        box("station_south_wall", 20.62f, 4.60f, 36.18f, 43.76f, 9.20f, 0.36f, 0.35f, StationMaterialGroup.TILE)
        for (pz in listOf(-24.0f, -12.0f, 0.0f, 12.0f, 24.0f)) {
            for (px in listOf(11.5f, 27.5f)) {
                val pTag = "pillar_${px.toInt()}_${pz.toInt()}"
                box("${pTag}_shaft", px, 4.60f, pz, 1.15f, 9.20f, 1.15f, 0.45f, StationMaterialGroup.CONCRETE)
                box("${pTag}_plinth", px, 0.35f, pz, 1.45f, 0.70f, 1.45f, 0.45f, StationMaterialGroup.CONCRETE)
                box("${pTag}_cap", px, 8.70f, pz, 1.55f, 0.70f, 1.55f, 0.45f, StationMaterialGroup.CONCRETE)
                staticColliders.add(AabbCollider(px - 0.72, px + 0.72, pz - 0.72, pz + 0.72, "pillar"))
            }
        }
        for (bz in listOf(-18.0f, 18.0f)) {
            box("concourse_island_${bz.toInt()}", 19.5f, 0.50f, bz, 1.4f, 1.0f, 6.0f, 0.5f, StationMaterialGroup.CONCRETE)
            staticColliders.add(AabbCollider(18.8, 20.2, bz - 3.0, bz + 3.0, "concourse_island"))
            addBenchSpec("bench_w_${bz.toInt()}", 18.3f, 0f, bz, false, boxes)
            addBenchSpec("bench_e_${bz.toInt()}", 20.7f, 0f, bz, false, boxes)
            staticColliders.add(AabbCollider(17.95, 18.65, bz - 1.15, bz + 1.15, "station_bench"))
            staticColliders.add(AabbCollider(20.35, 21.05, bz - 1.15, bz + 1.15, "station_bench"))
        }
        addCeilingSignSpec("sign_east", 40.2f, 4.30f, 0f, true, 9.20f, boxes, cylinders)
        addCeilingSignSpec("sign_north", 20.0f, 4.30f, -33.7f, false, 9.20f, boxes, cylinders)

        // Overhead utility pipes
        cyl("station_pipe_w1", 3.2f, 8.20f, 0f, 0.20f, 71.0f, StationAxis.Z, 10, 0.4f, StationMaterialGroup.PIPE)
        cyl("station_pipe_w2", 3.9f, 8.38f, 0f, 0.13f, 71.0f, StationAxis.Z, 8, 0.4f, StationMaterialGroup.PIPE)
        cyl("station_pipe_e", 39.8f, 8.10f, 0f, 0.22f, 71.0f, StationAxis.Z, 10, 0.4f, StationMaterialGroup.PIPE)
        cyl("station_pipe_x_n", 20.5f, 8.45f, -24.0f, 0.16f, 43.0f, StationAxis.X, 8, 0.4f, StationMaterialGroup.PIPE)
        cyl("station_pipe_x_s", 20.5f, 8.45f, 24.0f, 0.16f, 43.0f, StationAxis.X, 8, 0.4f, StationMaterialGroup.PIPE)

        // Fluorescent ceiling strips
        val lightPositions = listOf(
            Triple(5.0, 8.55, -24.0), Triple(5.0, 8.55, -8.0), Triple(5.0, 8.55, 8.0), Triple(5.0, 8.55, 24.0),
            Triple(19.5, 8.55, -24.0), Triple(19.5, 8.55, -8.0), Triple(19.5, 8.55, 8.0), Triple(19.5, 8.55, 24.0),
            Triple(35.0, 8.55, -16.0), Triple(35.0, 8.55, 0.0), Triple(35.0, 8.55, 16.0),
            Triple(-1.5, 6.20, -16.0), Triple(-1.5, 6.20, 0.0), Triple(-1.5, 6.20, 16.0)
        )
        lightPositions.forEachIndexed { idx, (lx, ly, lz) ->
            box("station_light_$idx", lx.toFloat(), ly.toFloat(), lz.toFloat(), 0.28f, 0.10f, 3.2f, 1.0f, StationMaterialGroup.FLUORESCENT)
            box("station_light_housing_$idx", lx.toFloat(), (ly + 0.10).toFloat(), lz.toFloat(), 0.42f, 0.10f, 3.4f, 0.8f, StationMaterialGroup.PIPE)
            lightAnchors.add(Triple(lx, if (lx < 0.0) ly - 1.2 else ly - 1.8, lz))
        }

        // 9 platform-edge piers around the 8 symmetrical R46 doorway bays (~0.04 m margin per side).
        MetroTrainGeometrySpec.PLATFORM_PIERS_Z.forEachIndexed { idx, (zMin, zMax) ->
            staticColliders.add(AabbCollider(-1.82, -1.48, zMin, zMax, "platform_edge_${idx + 1}"))
        }

        doorwayBaysZ.forEach { (zMin, zMax) ->
            dockedBarriers.add(AabbCollider(-1.82, -1.48, zMin - 0.06, zMax + 0.06, "platform_door_lock"))
        }

        staticColliders.add(AabbCollider(42.20, 42.90, -36.20, -2.20, "station_east_n"))
        staticColliders.add(AabbCollider(42.20, 42.90, 2.20, 36.20, "station_east_s"))
        staticColliders.add(AabbCollider(-1.80, 17.80, -36.40, -35.70, "station_north_w"))
        staticColliders.add(AabbCollider(22.20, 42.90, -36.40, -35.70, "station_north_e"))
        staticColliders.add(AabbCollider(-1.80, 42.90, 35.80, 36.40, "station_south"))
        // Shifted track-cave east walls (-0.975 +/- 0.225; piers -1.25..-0.60; portal cols -1.26..-0.78)
        staticColliders.add(AabbCollider(-1.26, -0.60, -76.0, -36.0, "cave_east_wall_n"))
        staticColliders.add(AabbCollider(-1.26, -0.60, 36.0, 76.0, "cave_east_wall_s"))
        staticColliders.add(AabbCollider(-12.80, -10.60, -76.0, 76.0, "cave_west_wall"))
        staticColliders.add(AabbCollider(-12.80, -0.60, -76.30, -75.70, "cave_north_end"))
        staticColliders.add(AabbCollider(-12.80, -0.60, 75.70, 76.30, "cave_south_end"))

        return CentralMetroSpec(boxes, cylinders, staticColliders, dockedBarriers, lightAnchors)
    }

    fun buildTransitCaveSleeveBaySpec(): List<StationBoxSpec> {
        val period = TransitController.CAVE_STRUCTURE_PERIOD_M.toFloat() // 12.0 m
        val boxes = ArrayList<StationBoxSpec>(24)
        fun box(tag: String, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, uv: Float, mat: StationMaterialGroup) {
            boxes.add(StationBoxSpec(tag, cx, cy, cz, sx, sy, sz, uv, mat))
        }
        val pitFloorCy = MetroTrainGeometrySpec.PIT_FLOOR_CENTER_Y.toFloat()
        val railCy = MetroTrainGeometrySpec.RAIL_CENTER_Y.toFloat()
        val tieCy = MetroTrainGeometrySpec.TIE_CENTER_Y.toFloat()
        box("sleeve_floor", -6.65f, pitFloorCy, 0f, 11.9f, 0.30f, period, 0.32f, StationMaterialGroup.CONCRETE)
        box("sleeve_west_wall", -12.5f, 3.90f, 0f, 0.60f, 11.20f, period, 0.28f, StationMaterialGroup.CONCRETE)
        box("sleeve_east_wall", -0.975f, 3.00f, 0f, 0.45f, 9.40f, period, 0.3f, StationMaterialGroup.CONCRETE)
        box("sleeve_roof", -6.70f, 7.10f, 0f, 12.0f, 0.50f, period, 0.3f, StationMaterialGroup.CONCRETE)
        for (rz in listOf(-6.0f, 0.0f)) {
            box("sleeve_rib_west_col_$rz", -11.7f, 3.70f, rz, 1.10f, 10.80f, 0.85f, 0.4f, StationMaterialGroup.CONCRETE)
            box("sleeve_rib_west_haunch_$rz", -10.4f, 7.90f, rz, 2.20f, 1.60f, 0.85f, 0.4f, StationMaterialGroup.CONCRETE)
            box("sleeve_rib_west_curb_$rz", -11.4f, -0.025f, rz, 1.60f, 3.35f, 1.05f, 0.4f, StationMaterialGroup.CONCRETE)
            box("sleeve_beam_$rz", -6.625f, 6.55f, rz, 11.75f, 0.75f, 0.75f, 0.4f, StationMaterialGroup.CONCRETE)
            box("sleeve_east_pier_$rz", -0.925f, 2.65f, rz, 0.65f, 8.70f, 0.80f, 0.4f, StationMaterialGroup.CONCRETE)
        }
        box("sleeve_rail_west", -4.84f, railCy, 0f, 0.12f, 0.22f, period, 1.0f, StationMaterialGroup.RAIL)
        box("sleeve_rail_east", -2.96f, railCy, 0f, 0.12f, 0.22f, period, 1.0f, StationMaterialGroup.RAIL)
        for (tz in listOf(-5f, -3f, -1f, 1f, 3f, 5f)) {
            box("sleeve_tie_$tz", -3.90f, tieCy, tz, 3.0f, 0.10f, 0.30f, 0.8f, StationMaterialGroup.CONCRETE)
        }
        box("sleeve_light_west", -11.05f, 2.35f, 0f, 0.16f, 0.42f, 1.2f, 1.0f, StationMaterialGroup.EMERGENCY)
        box("sleeve_light_east", -1.34f, 2.25f, 0f, 0.14f, 0.34f, 1.4f, 1.0f, StationMaterialGroup.EMERGENCY)
        return boxes
    }

    private fun addBenchSpec(
        tag: String, cx: Float, baseY: Float, cz: Float, alongX: Boolean,
        boxes: MutableList<StationBoxSpec>
    ) {
        if (alongX) {
            boxes.add(StationBoxSpec("${tag}_leg_a", cx - 0.78f, baseY + 0.20f, cz, 0.22f, 0.40f, 0.62f, 0.5f, StationMaterialGroup.CONCRETE))
            boxes.add(StationBoxSpec("${tag}_leg_b", cx + 0.78f, baseY + 0.20f, cz, 0.22f, 0.40f, 0.62f, 0.5f, StationMaterialGroup.CONCRETE))
            boxes.add(StationBoxSpec("${tag}_seat", cx, baseY + 0.44f, cz, 2.20f, 0.08f, 0.66f, 0.5f, StationMaterialGroup.PIPE))
        } else {
            boxes.add(StationBoxSpec("${tag}_leg_a", cx, baseY + 0.20f, cz - 0.78f, 0.62f, 0.40f, 0.22f, 0.5f, StationMaterialGroup.CONCRETE))
            boxes.add(StationBoxSpec("${tag}_leg_b", cx, baseY + 0.20f, cz + 0.78f, 0.62f, 0.40f, 0.22f, 0.5f, StationMaterialGroup.CONCRETE))
            boxes.add(StationBoxSpec("${tag}_seat", cx, baseY + 0.44f, cz, 0.66f, 0.08f, 2.20f, 0.5f, StationMaterialGroup.PIPE))
        }
    }

    private fun addCeilingSignSpec(
        tag: String, cx: Float, cy: Float, cz: Float, spanAlongZ: Boolean, ceilingY: Float,
        boxes: MutableList<StationBoxSpec>,
        cylinders: MutableList<StationCylinderSpec>
    ) {
        val rodH = (ceilingY - cy).coerceAtLeast(0.25f)
        val rodCenterY = cy + rodH * 0.5f
        if (spanAlongZ) {
            boxes.add(StationBoxSpec("${tag}_body", cx, cy, cz, 0.08f, 0.42f, 2.20f, 0.5f, StationMaterialGroup.PIPE))
            boxes.add(StationBoxSpec("${tag}_glow", cx, cy - 0.16f, cz, 0.11f, 0.06f, 1.90f, 1.0f, StationMaterialGroup.FLUORESCENT))
            cylinders.add(StationCylinderSpec("${tag}_rod_a", cx, rodCenterY, cz - 0.85f, 0.03f, rodH, StationAxis.Y, 6, 0.5f, StationMaterialGroup.PIPE))
            cylinders.add(StationCylinderSpec("${tag}_rod_b", cx, rodCenterY, cz + 0.85f, 0.03f, rodH, StationAxis.Y, 6, 0.5f, StationMaterialGroup.PIPE))
        } else {
            boxes.add(StationBoxSpec("${tag}_body", cx, cy, cz, 2.20f, 0.42f, 0.08f, 0.5f, StationMaterialGroup.PIPE))
            boxes.add(StationBoxSpec("${tag}_glow", cx, cy - 0.16f, cz, 1.90f, 0.06f, 0.11f, 1.0f, StationMaterialGroup.FLUORESCENT))
            cylinders.add(StationCylinderSpec("${tag}_rod_a", cx - 0.85f, rodCenterY, cz, 0.03f, rodH, StationAxis.Y, 6, 0.5f, StationMaterialGroup.PIPE))
            cylinders.add(StationCylinderSpec("${tag}_rod_b", cx + 0.85f, rodCenterY, cz, 0.03f, rodH, StationAxis.Y, 6, 0.5f, StationMaterialGroup.PIPE))
        }
    }

    private fun addTunnelSegmentSpec(
        tagPrefix: String,
        cx: Float,
        cz: Float,
        length: Float,
        alongZ: Boolean,
        halfW: Float,
        openNorth: Boolean,
        openSouth: Boolean,
        openEast: Boolean,
        openWest: Boolean,
        boxes: MutableList<StationBoxSpec>,
        cylinders: MutableList<StationCylinderSpec>,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>
    ) {
        val h = 3.6f
        val wallThick = 0.35f
        val width = halfW * 2f

        if (alongZ) {
            boxes.add(StationBoxSpec("${tagPrefix}_floor", cx, -0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f, StationMaterialGroup.FLOOR))
            boxes.add(StationBoxSpec("${tagPrefix}_roof", cx, h + 0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f, StationMaterialGroup.CONCRETE))
            if (!openWest) {
                boxes.add(StationBoxSpec("${tagPrefix}_wall_w", cx - halfW - wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f, StationMaterialGroup.TILE))
                colliders.add(AabbCollider((cx - halfW - wallThick).toDouble(), (cx - halfW).toDouble(), cz - length * 0.5, cz + length * 0.5, "tunnel_w"))
            }
            if (!openEast) {
                boxes.add(StationBoxSpec("${tagPrefix}_wall_e", cx + halfW + wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f, StationMaterialGroup.TILE))
                colliders.add(AabbCollider((cx + halfW).toDouble(), (cx + halfW + wallThick).toDouble(), cz - length * 0.5, cz + length * 0.5, "tunnel_e"))
            }
            cylinders.add(StationCylinderSpec("${tagPrefix}_pipe", cx - halfW + 0.25f, h - 0.35f, cz, 0.11f, length, StationAxis.Z, 8, 0.5f, StationMaterialGroup.PIPE))
            boxes.add(StationBoxSpec("${tagPrefix}_light", cx, h - 0.05f, cz, 0.20f, 0.06f, 1.8f, 1.0f, StationMaterialGroup.FLUORESCENT))
            lights.add(Triple(cx.toDouble(), h - 0.45, cz.toDouble()))
        } else {
            boxes.add(StationBoxSpec("${tagPrefix}_floor", cx, -0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f, StationMaterialGroup.FLOOR))
            boxes.add(StationBoxSpec("${tagPrefix}_roof", cx, h + 0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f, StationMaterialGroup.CONCRETE))
            if (!openNorth) {
                boxes.add(StationBoxSpec("${tagPrefix}_wall_n", cx, h * 0.5f, cz - halfW - wallThick * 0.5f, length, h, wallThick, 0.4f, StationMaterialGroup.TILE))
                colliders.add(AabbCollider(cx - length * 0.5, cx + length * 0.5, (cz - halfW - wallThick).toDouble(), (cz - halfW).toDouble(), "tunnel_n"))
            }
            if (!openSouth) {
                boxes.add(StationBoxSpec("${tagPrefix}_wall_s", cx, h * 0.5f, cz + halfW + wallThick * 0.5f, length, h, wallThick, 0.4f, StationMaterialGroup.TILE))
                colliders.add(AabbCollider(cx - length * 0.5, cx + length * 0.5, (cz + halfW).toDouble(), (cz + halfW + wallThick).toDouble(), "tunnel_s"))
            }
            cylinders.add(StationCylinderSpec("${tagPrefix}_pipe", cx, h - 0.35f, cz - halfW + 0.25f, 0.11f, length, StationAxis.X, 8, 0.5f, StationMaterialGroup.PIPE))
            boxes.add(StationBoxSpec("${tagPrefix}_light", cx, h - 0.05f, cz, 1.8f, 0.06f, 0.20f, 1.0f, StationMaterialGroup.FLUORESCENT))
            lights.add(Triple(cx.toDouble(), h - 0.45, cz.toDouble()))
        }
    }
}
