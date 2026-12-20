package com.example.world.render

/**
 * Distinct functional pure-Kotlin builders for all 12 TIER_2_MAJOR landmarks.
 */
object MajorLandmarkLayouts {

    fun build(placement: ResolvedLandmarkPlacement, ring: StreamingRing): RealizedLandmarkSpec {
        if (ring == StreamingRing.RING_2_METADATA_ONLY) {
            return LandmarkSpecAccumulator(placement, ring).build()
        }
        val acc = LandmarkSpecAccumulator(placement, ring)

        if (ring == StreamingRing.RING_1_SILHOUETTE) {
            val w = (placement.footprint.widthM.toFloat() * 0.22f).coerceIn(12f, 24f)
            val l = (placement.footprint.lengthM.toFloat() * 0.22f).coerceIn(12f, 24f)
            val h = if (placement.id == "VENT_MEGA_CHIMNEY") 24f else 10f
            acc.box("sil_hull", 0f, h * 0.5f, 0f, w, h, l, MeshMaterialRole.DARK_SILHOUETTE, 0.1f, collide = false, shadow = false)
            return acc.build()
        }

        when (placement.id) {
            "TURBINE_POWER_COMPLEX" -> {
                acc.addPerimeterShell(14f, 16f, 11f, openEast = true, openNorth = false, openSouth = true)
                for (i in 0 until 3) {
                    acc.cyl("stator_drum_$i", -5f + i * 5f, 4.2f, -3f, 2.1f, 8.4f, PureAxis.Y, 12, MeshMaterialRole.RAIL_METAL)
                }
                acc.propBox("busbar_deck", 0f, 7.6f, -3f, 16f, 0.6f, 2.0f, MeshMaterialRole.RUSTED_METAL)
                acc.sign("TURBINE GEN", 0f, 4.2f, 14.8f, PureAxis.Z, false)
            }
            "VENT_MEGA_CHIMNEY" -> {
                acc.addPerimeterShell(11f, 11f, 22f, openNorth = false, openSouth = true)
                acc.octagon("chimney_core", 0f, 10.5f, 0f, 7.2f, 0.8f, 21f, MeshMaterialRole.CONCRETE_WALL, collide = false)
                acc.cyl("impeller_hub", 0f, 14f, 0f, 1.8f, 1.6f, PureAxis.Y, 10, MeshMaterialRole.RUSTED_METAL)
                acc.ramp("vent_stairs_1", 5.2f, 0f, 0f, 4.0f, 1.6f, 8.0f, 12, alongZ = true)
                acc.sign("VENT T0-T3", 0f, 4.6f, 9.8f, PureAxis.Z, false)
            }
            "WEST_RAIL_MARSHALLING_YARD" -> {
                acc.addPerimeterShell(18f, 12f, 8.5f, openEast = true, openWest = true, openNorth = false, openSouth = false)
                for ((i, tz) in listOf(-6f, 0f, 6f).withIndex()) {
                    acc.propBox("yard_rail_n_$i", 0f, 0.08f, tz - 0.72f, 34f, 0.16f, 0.14f, MeshMaterialRole.RAIL_METAL)
                    acc.propBox("yard_rail_s_$i", 0f, 0.08f, tz + 0.72f, 34f, 0.16f, 0.14f, MeshMaterialRole.RAIL_METAL)
                }
                acc.propBox("flatcar_1", -6f, 0.85f, -6f, 10f, 1.0f, 3.0f, MeshMaterialRole.RUSTED_METAL, collide = true)
                acc.propBox("flatcar_2", 7f, 0.85f, 6f, 10f, 1.0f, 3.0f, MeshMaterialRole.RUSTED_METAL, collide = true)
                acc.sign("WEST YARD", 16.8f, 4.2f, 0f, PureAxis.X, false)
            }
            "COLLAPSED_TRI_JUNCTION" -> {
                acc.addPerimeterShell(14f, 14f, 10f, openEast = true, openNorth = false, openSouth = false, openWest = false)
                // Buckled shear blocks & sealed VL_STAGE2_COLLAPSED_STUB rubble drop
                acc.box("rubble_block_1", -4.5f, 2.2f, 1.5f, 6.2f, 4.4f, 5.2f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                acc.box("rubble_block_2", -2.0f, 1.5f, -5.0f, 8.0f, 3.0f, 4.5f, MeshMaterialRole.RUSTED_METAL, collide = true)
                acc.propBox("buckled_girder", 1.5f, 4.8f, 0f, 10f, 0.7f, 0.9f, MeshMaterialRole.RAIL_METAL)
                acc.sign("SEALED DROP", 12.8f, 4.0f, 0f, PureAxis.X, false)
            }
            "SUB_PLATFORM_DEPOT" -> {
                acc.addPerimeterShell(14f, 12f, 8f, openEast = true, openNorth = false, openSouth = true)
                // Recessed bogie inspection pit flanked by workshop rails
                acc.propBox("pit_lip_n", 0f, 0.45f, -2.1f, 22f, 0.9f, 0.6f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                acc.propBox("pit_lip_s", 0f, 0.45f, 2.1f, 22f, 0.9f, 0.6f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                acc.propBox("jack_gantry", -6f, 2.0f, 0f, 1.4f, 4.0f, 5.8f, MeshMaterialRole.RUSTED_METAL)
                acc.sign("BOGIE PIT", 12.8f, 4.0f, 0f, PureAxis.X, false)
            }
            "ACOUSTIC_LISTENING_GALLERY" -> {
                acc.addPerimeterShell(11f, 15f, 10f, openNorth = true, openSouth = false)
                acc.octagon("parabolic_shell", 0f, 5.0f, -2f, 8.0f, 0.8f, 10f, MeshMaterialRole.CONCRETE_WALL, collide = false)
                acc.cyl("sensor_column", 0f, 4.5f, -2f, 0.7f, 9f, PureAxis.Y, 10, MeshMaterialRole.STATUS_GREEN_LED)
                acc.propBox("baffle_w", -4.8f, 3.0f, 4f, 0.35f, 5.0f, 6.0f, MeshMaterialRole.RUSTED_METAL)
                acc.propBox("baffle_e", 4.8f, 3.0f, 4f, 0.35f, 5.0f, 6.0f, MeshMaterialRole.RUSTED_METAL)
                acc.sign("ACOUSTIC T3", 0f, 4.2f, -13.8f, PureAxis.Z, true)
            }
            "AQUIFER_DAM_SPILLWAY" -> {
                acc.addPerimeterShell(16f, 12f, 12f, openNorth = false, openSouth = true, openEast = false, openWest = true)
                acc.box("dam_wall", 0f, 4.5f, -4.5f, 30f, 9.0f, 2.4f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                acc.propBox("spillway_water", 0f, 0.35f, 4.5f, 30f, 0.14f, 10f, MeshMaterialRole.WATER_FILM)
                acc.propBox("weir_gantry", 0f, 9.4f, -4.5f, 28f, 1.0f, 3.2f, MeshMaterialRole.RUSTED_METAL)
                acc.sign("AQUIFER DAM", 0f, 4.8f, 10.8f, PureAxis.Z, false)
            }
            "SUNKEN_WATER_CONTROL" -> {
                acc.addPerimeterShell(14f, 12f, 9f, openWest = true, openSouth = true)
                for (i in 0 until 3) {
                    acc.cyl("manifold_$i", -4f + i * 4f, 3.6f, -3f, 0.9f, 12f, PureAxis.Z, 10, MeshMaterialRole.RUSTED_METAL)
                }
                acc.propBox("siphon_lock_door", 0f, 2.4f, 10.2f, 4.8f, 4.8f, 0.6f, MeshMaterialRole.RAIL_METAL, collide = true)
                acc.sign("WATER CTRL", 0f, 4.2f, -10.8f, PureAxis.Z, true)
            }
            "SUBMERGED_FREIGHT_PORT" -> {
                acc.addPerimeterShell(16f, 16f, 11f, openWest = true, openNorth = true)
                acc.propBox("dock_water", 0f, 0.32f, 0f, 30f, 0.14f, 30f, MeshMaterialRole.WATER_FILM)
                acc.propBox("quay_wall", -10f, 1.4f, 0f, 6.0f, 2.8f, 28f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                acc.propBox("barge_hull", 5.0f, 0.9f, 2.0f, 7.5f, 1.8f, 18f, MeshMaterialRole.RUSTED_METAL)
                acc.propBox("dock_crane_boom", -8.0f, 6.5f, 0f, 14f, 1.1f, 1.4f, MeshMaterialRole.RAIL_METAL)
                acc.sign("FREIGHT PORT", -14.8f, 4.4f, 0f, PureAxis.X, true)
            }
            "DEEP_CONTAINMENT_LAB" -> {
                acc.addPerimeterShell(13f, 13f, 9f, openNorth = true)
                // Clean observation wing with BLEND glass + pressurized airlock bulkhead
                acc.propBox("airlock_ring", 0f, 2.3f, -10.2f, 5.2f, 4.6f, 1.2f, MeshMaterialRole.RAIL_METAL)
                acc.box("obs_divider_l", -7.5f, 3.5f, 2f, 9.0f, 7.0f, 0.45f, MeshMaterialRole.TILE_WALL, collide = true)
                acc.box("obs_divider_r", 7.5f, 3.5f, 2f, 9.0f, 7.0f, 0.45f, MeshMaterialRole.TILE_WALL, collide = true)
                acc.propBox("obs_glass", 0f, 2.2f, 2f, 6.0f, 2.6f, 0.06f, MeshMaterialRole.GLASS_BLEND)
                acc.propBox("containment_led", 0f, 3.9f, 2f, 3.2f, 0.25f, 0.14f, MeshMaterialRole.STATUS_GREEN_LED)
                acc.sign("LAB T4", 0f, 4.8f, -11.8f, PureAxis.Z, true)
            }
            "BURIED_CIVIC_ARCHIVE" -> {
                acc.addPerimeterShell(14f, 16f, 10f, openEast = true, openNorth = true)
                for (rx in listOf(-8f, -4f, 4f, 8f)) {
                    acc.box("stack_${rx.toInt()}", rx, 3.2f, 0f, 1.2f, 6.4f, 18f, MeshMaterialRole.CONCRETE_WALL, collide = true)
                }
                acc.propBox("mezzanine", 0f, 4.0f, -11f, 24f, 0.4f, 4.0f, MeshMaterialRole.TILE_WALL)
                acc.sign("CIVIC ARCHIVE", 0f, 4.8f, -14.8f, PureAxis.Z, true)
            }
            "KARST_CATHEDRAL_CHAMBER" -> {
                acc.addPerimeterShell(15f, 15f, 14f, openWest = true)
                acc.propBox("survey_bridge", 0f, 2.0f, 0f, 26f, 0.45f, 3.4f, MeshMaterialRole.RUSTED_METAL)
                for ((sx, sz) in listOf(-6f to -7f, 4f to -8f, -2f to 8f, 7f to 6f)) {
                    acc.cyl("stalactite_${sx.toInt()}_${sz.toInt()}", sx, 10.5f, sz, 1.1f, 7.0f, PureAxis.Y, 8, MeshMaterialRole.CONCRETE_WALL)
                }
                acc.sign("KARST CAVE", -13.8f, 4.5f, 0f, PureAxis.X, true)
            }
            else -> acc.addPerimeterShell(12f, 12f, 8f, openNorth = true, openSouth = true)
        }
        acc.light(0f, 7.6f, 0f, emergency = acc.arch.lightRole == MeshMaterialRole.EMERGENCY_LIGHT, nodeId = placement.linkedInfraNodeIds.firstOrNull())
        return acc.build()
    }
}
