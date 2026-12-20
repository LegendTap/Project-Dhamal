package com.example.world.render

import com.example.world.AabbCollider

/**
 * Pure-Kotlin detail layer for the Central Metro west pit strip, SOUTH_PORTAL shutter,
 * and WEST_EXPANSION y=-6.0 m underpass socket.
 *
 * Geometry bounds reconciled strictly against live TransitController constants:
 *   - Cave west inner wall:      x = -12.200 (outer shell -12.500)
 *   - West structural curb face: x = -10.600 (matches TRACK_CAVE_WEST_INNER_X)
 *   - Train west peak-sway edge: x = -6.038  (-3.90 - 2.125 - 0.013)
 *   - Raised service gallery:    x in [-12.200, -10.600]
 *   - Dark siding track & drain: x in [-10.450, -6.550] (strictly clear of -6.038!)
 */
data class TrackCaveDetailSpec(
    val boxes: List<PureBox>,
    val colliders: List<AabbCollider>,
    val signAnchors: List<PureSignAnchor>
)

object TrackCaveDetailBuilder {

    const val WEST_OUTER_X = -12.500
    const val WEST_CURB_FACE_X = -10.600
    const val TRAIN_WEST_PEAK_SWAY_X =
        com.example.world.MetroTrainGeometrySpec.ORIGIN_X -
            com.example.world.MetroTrainGeometrySpec.HALF_WIDTH_X -
            com.example.world.MetroTrainGeometrySpec.SWAY_MAX_X // -5.9201 m
    const val SIDING_MAX_X = -6.550
    const val SOUTH_PORTAL_Z = 36.0
    const val WEST_UNDERPASS_Y = -6.0

    fun buildTrackCaveDetails(): TrackCaveDetailSpec {
        val boxes = ArrayList<PureBox>(48)
        val colliders = ArrayList<AabbCollider>(12)
        val signs = ArrayList<PureSignAnchor>(4)

        // 1. Raised west service gallery walkway tucked strictly inside [-12.20, -10.60]
        boxes.add(
            PureBox(
                "west_service_gallery_deck", -11.40f, 1.65f, 0f,
                1.56f, 0.18f, 144.0f, 0.45f,
                MeshMaterialRole.RUSTED_METAL, emitsCollider = false, castShadows = false
            )
        )
        // Gallery handrail lip along x = -10.66 (behind curb face -10.60)
        boxes.add(
            PureBox(
                "west_service_gallery_rail", -10.66f, 2.35f, 0f,
                0.08f, 0.08f, 144.0f, 0.8f,
                MeshMaterialRole.RAIL_METAL, emitsCollider = false, castShadows = false
            )
        )

        // 2. Dark maintenance siding rails, sleepers, & drainage channel strictly inside [-10.45, -6.55]
        val drop = com.example.world.MetroTrainGeometrySpec.PIT_DROP_M.toFloat() // 0.5969 m
        val sidingCenterX = -8.50f
        val sidingRailA = sidingCenterX - 0.72f // -9.22
        val sidingRailB = sidingCenterX + 0.72f // -7.78
        boxes.add(PureBox("siding_rail_west", sidingRailA, -0.69f - drop, 0f, 0.12f, 0.18f, 144.0f, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
        boxes.add(PureBox("siding_rail_east", sidingRailB, -0.69f - drop, 0f, 0.12f, 0.18f, 144.0f, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
        for (zt in -66..66 step 6) {
            boxes.add(PureBox("siding_tie_$zt", sidingCenterX, -0.75f - drop, zt.toFloat(), 2.6f, 0.08f, 0.28f, 0.8f, MeshMaterialRole.CONCRETE_WALL, false, castShadows = false))
        }
        // Shallow drainage grate strip along x = -10.10 (completely clear of peak sway -5.9201)
        boxes.add(PureBox("west_drainage_strip", -10.10f, -0.76f - drop, 0f, 0.45f, 0.04f, 144.0f, 0.6f, MeshMaterialRole.WATER_FILM, false, castShadows = false))

        // 3. SOUTH_PORTAL — BAR_SOUTH_SHUTTER sealed blast shutter at (20.0, 36.0)
        val shutter = PureBox(
            "BAR_SOUTH_SHUTTER", 20.0f, 1.85f, 35.88f,
            4.8f, 3.7f, 0.24f, 0.5f,
            MeshMaterialRole.RUSTED_METAL, emitsCollider = true, colliderTag = "BAR_SOUTH_SHUTTER", castShadows = true
        )
        boxes.add(shutter)
        colliders.add(shutter.toCollider())
        boxes.add(PureBox("BAR_SOUTH_SHUTTER_frame_w", 17.35f, 1.85f, 35.88f, 0.50f, 3.9f, 0.42f, 0.5f, MeshMaterialRole.RAIL_METAL, false))
        boxes.add(PureBox("BAR_SOUTH_SHUTTER_frame_e", 22.65f, 1.85f, 35.88f, 0.50f, 3.9f, 0.42f, 0.5f, MeshMaterialRole.RAIL_METAL, false))
        signs.add(PureSignAnchor("SOUTH SEALED", 20.0, 3.92, 35.70, PureAxis.Z, false, 0.032f, MeshMaterialRole.SIGNAGE_AMBER, "SOUTH OPEN"))

        // 4. WEST_EXPANSION — BAR_WEST_UNDERPASS_GATE socket at (-12.5, 0.0), y = -6.0 m
        val gate = PureBox(
            "BAR_WEST_UNDERPASS_GATE", -12.12f, -4.4f, 0.0f,
            0.28f, 3.2f, 4.4f, 0.5f,
            MeshMaterialRole.RAIL_METAL, emitsCollider = true, colliderTag = "BAR_WEST_UNDERPASS_GATE", castShadows = false
        )
        boxes.add(gate)
        colliders.add(gate.toCollider())
        boxes.add(PureBox("west_underpass_collar_n", -12.12f, -4.4f, -2.5f, 0.48f, 3.4f, 0.6f, 0.5f, MeshMaterialRole.CONCRETE_WALL, false, castShadows = false))
        boxes.add(PureBox("west_underpass_collar_s", -12.12f, -4.4f, 2.5f, 0.48f, 3.4f, 0.6f, 0.5f, MeshMaterialRole.CONCRETE_WALL, false, castShadows = false))
        signs.add(PureSignAnchor("WEST -6M", -11.90, -2.4, 0.0, PureAxis.X, true, 0.040f, MeshMaterialRole.SIGNAGE_CYAN))

        return TrackCaveDetailSpec(boxes, colliders, signs)
    }
}
