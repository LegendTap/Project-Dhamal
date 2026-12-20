package com.example.world.render

/**
 * Bespoke pure-Kotlin architecture builders for all 8 newly realized TIER_1_HERO landmarks.
 * CENTRAL_METRO_STATION is preserved untouched inside StationGeometryLayout.
 */
object HeroLandmarkLayouts {

    fun build(placement: ResolvedLandmarkPlacement, ring: StreamingRing): RealizedLandmarkSpec {
        if (placement.preservesExistingStation || ring == StreamingRing.RING_2_METADATA_ONLY) {
            return LandmarkSpecAccumulator(placement, ring).build()
        }
        val acc = LandmarkSpecAccumulator(placement, ring)
        val isRing1 = ring == StreamingRing.RING_1_SILHOUETTE

        if (isRing1) {
            // Lightweight unmistakable silhouette shell (zero colliders, zero props)
            val w = (placement.footprint.widthM.toFloat() * 0.25f).coerceIn(16f, 36f)
            val l = (placement.footprint.lengthM.toFloat() * 0.25f).coerceIn(16f, 36f)
            val h = if (placement.id == "TRANSIT_SPIRE" || placement.id == "RESERVOIR_COMPLEX") 22f else 13f
            acc.box("sil_hull", 0f, h * 0.5f, 0f, w, h, l, MeshMaterialRole.DARK_SILHOUETTE, 0.1f, collide = false, shadow = false)
            return acc.build()
        }

        when (placement.id) {
            "GRAND_INDUSTRIAL_HALL" -> buildGrandIndustrialHall(acc, placement)
            "FREIGHT_CATHEDRAL" -> buildFreightCathedral(acc, placement)
            "RESERVOIR_COMPLEX" -> buildReservoirComplex(acc, placement)
            "DROWNED_INTERCHANGE" -> buildDrownedInterchange(acc, placement)
            "TRANSIT_SPIRE" -> buildTransitSpire(acc, placement)
            "BUNKER_CORE" -> buildBunkerCore(acc, placement)
            "FAULTLINE_CAVERN" -> buildFaultlineCavern(acc, placement)
            "UNDERGROUND_CITADEL" -> buildUndergroundCitadel(acc, placement)
            else -> acc.addPerimeterShell(14f, 18f, 9f, openNorth = true, openSouth = true)
        }
        return acc.build()
    }

    private fun buildGrandIndustrialHall(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Twin crane gantry vaulted hall (36 x 52 x 14 m)
        acc.addPerimeterShell(18f, 26f, 14f, openNorth = false, openSouth = true, openEast = true, openWest = true)
        for (z in listOf(-18f, -6f, 6f, 18f)) {
            acc.rib("truss_${z.toInt()}", 0f, 0f, z, 34f, 13f, alongZ = true)
        }
        // Twin overhead gantry rails + crane bridge carriages
        acc.propBox("crane_rail_w", -13.5f, 9.8f, 0f, 0.65f, 0.85f, 50f, MeshMaterialRole.RAIL_METAL)
        acc.propBox("crane_rail_e", 13.5f, 9.8f, 0f, 0.65f, 0.85f, 50f, MeshMaterialRole.RAIL_METAL)
        acc.propBox("crane_bridge_1", 0f, 10.6f, -10f, 28f, 1.2f, 2.2f, MeshMaterialRole.RUSTED_METAL)
        acc.propBox("crane_bridge_2", 0f, 10.6f, 10f, 28f, 1.2f, 2.2f, MeshMaterialRole.RUSTED_METAL)
        acc.propBox("hoist_trolley_1", -5f, 9.4f, -10f, 2.4f, 1.1f, 1.8f, MeshMaterialRole.RAIL_METAL)
        acc.propBox("hoist_trolley_2", 6f, 9.4f, 10f, 2.4f, 1.1f, 1.8f, MeshMaterialRole.RAIL_METAL)
        // Foundry floor plinths & switchgear room (linked to BUS_IND_WEST)
        acc.propBox("switchgear_bay", -14.5f, 1.6f, -20f, 5.2f, 3.2f, 7.0f, MeshMaterialRole.CONCRETE_WALL, collide = true)
        acc.cyl("steam_header_w", -16.8f, 6.2f, 0f, 0.45f, 48f, PureAxis.Z, 10)
        acc.cyl("steam_header_e", 16.8f, 6.2f, 0f, 0.45f, 48f, PureAxis.Z, 10)
        acc.light(0f, 12.6f, -12f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.light(0f, 12.6f, 12f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("IND HALL", 0f, 5.0f, 24.8f, PureAxis.Z, false)
    }

    private fun buildFreightCathedral(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Multi-track classification yard with overhead signal bridge (34 x 56 x 12 m)
        acc.addPerimeterShell(17f, 28f, 12f, openNorth = true, openSouth = true, openEast = true, openWest = true)
        // Four parallel freight track beds
        for ((i, tx) in listOf(-10.5f, -3.5f, 3.5f, 10.5f).withIndex()) {
            acc.propBox("rail_a_$i", tx - 0.72f, 0.08f, 0f, 0.14f, 0.16f, 52f, MeshMaterialRole.RAIL_METAL)
            acc.propBox("rail_b_$i", tx + 0.72f, 0.08f, 0f, 0.14f, 0.16f, 52f, MeshMaterialRole.RAIL_METAL)
        }
        // Overhead signal gantry bridges
        for (bz in listOf(-12f, 12f)) {
            acc.box("sig_pier_w_${bz.toInt()}", -14.8f, 3.6f, bz, 0.9f, 7.2f, 0.9f, MeshMaterialRole.RUSTED_METAL, collide = true)
            acc.box("sig_pier_e_${bz.toInt()}", 14.8f, 3.6f, bz, 0.9f, 7.2f, 0.9f, MeshMaterialRole.RUSTED_METAL, collide = true)
            acc.propBox("sig_span_${bz.toInt()}", 0f, 6.8f, bz, 30.5f, 1.3f, 1.6f, MeshMaterialRole.RUSTED_METAL)
            acc.propBox("sig_aspect_${bz.toInt()}", 0f, 6.8f, bz + 0.85f, 0.6f, 0.9f, 0.12f, MeshMaterialRole.EMERGENCY_LIGHT)
        }
        // Control booth with standalone BLEND observation glass
        acc.propBox("ctrl_base", -13.0f, 1.4f, 0f, 4.0f, 2.8f, 6.0f, MeshMaterialRole.CONCRETE_WALL, collide = true)
        acc.propBox("ctrl_glass", -10.95f, 2.0f, 0f, 0.06f, 1.1f, 4.8f, MeshMaterialRole.GLASS_BLEND)
        acc.light(-3.5f, 10.6f, 0f, emergency = false, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.light(3.5f, 10.6f, -14f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("FREIGHT YARD", 0f, 7.9f, 13.0f, PureAxis.Z, true)
    }

    private fun buildReservoirComplex(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Octagon cistern pump tower + water basin + spiral stair bypass (VL_RESERVOIR_STAIRS)
        acc.addPerimeterShell(20f, 20f, 16f, openNorth = true, openSouth = true, openEast = true, openWest = false)
        acc.octagon("cistern_outer", 0f, 7.0f, 0f, 13.5f, 1.0f, 14f, MeshMaterialRole.CONCRETE_WALL, collide = false)
        // Central pump tower drum & dewatering standpipes
        acc.cyl("pump_tower", 0f, 7.0f, 0f, 2.4f, 14f, PureAxis.Y, 12, MeshMaterialRole.RUSTED_METAL)
        for (i in 0 until 4) {
            val sx = if (i % 2 == 0) -6.0f else 6.0f
            val sz = if (i < 2) -6.0f else 6.0f
            acc.cyl("riser_$i", sx, 6.5f, sz, 0.55f, 13f, PureAxis.Y, 8, MeshMaterialRole.RUSTED_METAL)
        }
        // Passive spiral staircase ramp flights connecting T1 -> T2 bypass
        acc.ramp("stair_leg_1", 9.0f, -5.0f, 0f, 3.2f, 2.2f, 9.0f, 12, alongZ = true)
        acc.ramp("stair_leg_2", 9.0f, 5.0f, 3.2f, 6.4f, 2.2f, 9.0f, 12, alongZ = false)
        acc.propBox("catwalk_n", 0f, 3.3f, -10.5f, 16f, 0.25f, 2.4f, MeshMaterialRole.RUSTED_METAL)
        acc.propBox("catwalk_s", 0f, 3.3f, 10.5f, 16f, 0.25f, 2.4f, MeshMaterialRole.RUSTED_METAL)
        acc.light(0f, 14.5f, 0f, emergency = false, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("RESERVOIR T1", 0f, 4.4f, 18.8f, PureAxis.Z, false)
    }

    private fun buildDrownedInterchange(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Flooded cross-platform interchange with elevated dry catwalks
        acc.addPerimeterShell(19f, 19f, 10f, openNorth = true, openSouth = true, openEast = true, openWest = true)
        // Standing flood basin above floor
        acc.propBox("basin_water", 0f, 0.35f, 0f, 36.5f, 0.12f, 36.5f, MeshMaterialRole.WATER_FILM)
        // Elevated dry cross-platforms above waterline
        acc.propBox("catwalk_ew", 0f, 1.35f, 0f, 36f, 0.30f, 3.6f, MeshMaterialRole.CONCRETE_FLOOR)
        acc.propBox("catwalk_ns", 0f, 1.35f, 0f, 3.6f, 0.30f, 36f, MeshMaterialRole.CONCRETE_FLOOR)
        for ((px, pz) in listOf(-8f to -8f, 8f to -8f, -8f to 8f, 8f to 8f)) {
            acc.box("pier_${px.toInt()}_${pz.toInt()}", px, 5.0f, pz, 1.6f, 10f, 1.6f, MeshMaterialRole.CONCRETE_WALL, collide = true)
        }
        acc.ramp("access_w", -13.5f, 0f, 0f, 1.35f, 3.0f, 5.0f, 6, alongZ = false)
        acc.propBox("sump_pump_unit", -12f, 1.9f, -12f, 3.2f, 2.2f, 2.6f, MeshMaterialRole.RUSTED_METAL, collide = true)
        acc.light(-8f, 8.8f, 0f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.light(8f, 8.8f, 0f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("DROWNED JCT", 0f, 4.1f, -17.8f, PureAxis.Z, true)
    }

    private fun buildTransitSpire(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Multi-tier helical megashaft hoist (T1..T4 vertical spine, VL_SPIRE_HOIST)
        acc.addPerimeterShell(16f, 16f, 22f, openNorth = true, openSouth = true, openEast = true, openWest = true)
        acc.octagon("shaft_ring_lo", 0f, 3.5f, 0f, 9.5f, 0.9f, 7f, MeshMaterialRole.RAIL_METAL, collide = false)
        acc.octagon("shaft_ring_mid", 0f, 11.0f, 0f, 9.5f, 0.9f, 6f, MeshMaterialRole.CONCRETE_WALL, collide = false)
        acc.octagon("shaft_ring_hi", 0f, 18.0f, 0f, 9.5f, 0.9f, 5f, MeshMaterialRole.RUSTED_METAL, collide = false)
        // Central freight elevator cage & hoist guide rails
        acc.propBox("hoist_cage", 0f, 2.4f, 0f, 4.6f, 4.2f, 4.6f, MeshMaterialRole.RAIL_METAL)
        acc.propBox("hoist_glass", 2.32f, 2.5f, 0f, 0.06f, 2.2f, 3.2f, MeshMaterialRole.GLASS_BLEND)
        for ((gx, gz) in listOf(-2.6f to -2.6f, 2.6f to -2.6f, -2.6f to 2.6f, 2.6f to 2.6f)) {
            acc.box("guide_${gx.toInt()}_${gz.toInt()}", gx, 11f, gz, 0.35f, 22f, 0.35f, MeshMaterialRole.RAIL_METAL, collide = false)
        }
        // Helical passive inspection galleries along shaft wall
        acc.ramp("helix_1", 7.2f, -3.5f, 0f, 4.5f, 1.8f, 10f, 14, alongZ = true)
        acc.ramp("helix_2", -7.2f, 3.5f, 4.5f, 9.0f, 1.8f, 10f, 14, alongZ = true)
        acc.light(0f, 20.5f, 0f, emergency = false, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("SPIRE T1-T4", 0f, 5.2f, 14.8f, PureAxis.Z, false)
    }

    private fun buildBunkerCore(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Triple concentric octagon blast rings (T3/T4 monolith, VL_BUNKER_LIFT)
        acc.addPerimeterShell(22f, 22f, 14f, openNorth = true, openSouth = true, openEast = false, openWest = true)
        acc.octagon("blast_outer", 0f, 6.5f, 0f, 16.5f, 1.2f, 13f, MeshMaterialRole.CONCRETE_WALL, collide = false)
        acc.octagon("blast_mid", 0f, 5.5f, 0f, 11.2f, 1.0f, 11f, MeshMaterialRole.RAIL_METAL, collide = false)
        acc.octagon("blast_inner", 0f, 4.5f, 0f, 6.0f, 0.85f, 9f, MeshMaterialRole.CONCRETE_WALL, collide = false)
        // Reactor continuity drum & status LED ring
        acc.cyl("reactor_core", 0f, 5.5f, 0f, 2.6f, 11f, PureAxis.Y, 12, MeshMaterialRole.RAIL_METAL)
        acc.propBox("reactor_status_led", 2.7f, 2.4f, 0f, 0.14f, 1.4f, 0.8f, MeshMaterialRole.STATUS_GREEN_LED)
        acc.propBox("bunker_lift_bay", -14.5f, 2.4f, 0f, 4.2f, 4.8f, 4.2f, MeshMaterialRole.RUSTED_METAL, collide = true)
        acc.light(0f, 12.6f, 0f, emergency = false, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("BUNKER CORE", 0f, 4.8f, -20.8f, PureAxis.Z, true)
    }

    private fun buildFaultlineCavern(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Cantilevered relay bridge spanning tectonic rift fissure (CLASS_D_UNSTABLE steel lagging)
        acc.addPerimeterShell(16f, 20f, 14f, openNorth = false, openSouth = true, openEast = true, openWest = true)
        // Twin steep rock-cut fault buttresses framing central chasm
        acc.box("rift_wall_w", -11.5f, 6.5f, 0f, 6.5f, 13f, 36f, MeshMaterialRole.RUSTED_METAL, collide = true)
        acc.box("rift_wall_e", 11.5f, 6.5f, 0f, 6.5f, 13f, 36f, MeshMaterialRole.RUSTED_METAL, collide = true)
        // Cantilevered steel relay deck crossing the rift
        acc.propBox("cantilever_deck", 0f, 2.2f, 0f, 18f, 0.55f, 4.6f, MeshMaterialRole.RAIL_METAL)
        acc.propBox("relay_rack_n", 0f, 3.6f, -1.6f, 5.5f, 2.2f, 0.85f, MeshMaterialRole.RUSTED_METAL)
        acc.propBox("relay_rack_s", 0f, 3.6f, 1.6f, 5.5f, 2.2f, 0.85f, MeshMaterialRole.STATUS_GREEN_LED)
        // Diagonal brace struts under deck
        for (sx in listOf(-6.5f, 6.5f)) {
            acc.rib("rift_brace_${sx.toInt()}", sx, 0f, 0f, 4.2f, 9f, alongZ = false)
        }
        acc.light(0f, 11.8f, 0f, emergency = true, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("FAULTLINE", 0f, 4.8f, 18.8f, PureAxis.Z, false)
    }

    private fun buildUndergroundCitadel(acc: LandmarkSpecAccumulator, p: ResolvedLandmarkPlacement) {
        // Sunken limestone dome plaza with stepped civic amphitheater ramps (VL_CITADEL_RAMPS)
        acc.addPerimeterShell(22f, 22f, 16f, openNorth = true, openSouth = true, openEast = true, openWest = true)
        // Civic colonnade pillars forming inner limestone ring
        for (i in 0 until 8) {
            val angle = i * (kotlin.math.PI / 4.0)
            val px = (13.0 * kotlin.math.cos(angle)).toFloat()
            val pz = (13.0 * kotlin.math.sin(angle)).toFloat()
            acc.box("colonnade_$i", px, 7.5f, pz, 1.7f, 15f, 1.7f, MeshMaterialRole.TILE_WALL, collide = true)
        }
        // Sunken plaza stepped seating / descent ramps
        acc.ramp("plaza_ramp_n", 0f, -10.0f, 0f, 2.8f, 8.0f, 8.0f, 10, alongZ = true)
        acc.ramp("plaza_ramp_s", 0f, 10.0f, 2.8f, 0f, 8.0f, 8.0f, 10, alongZ = true)
        acc.propBox("dome_lantern_ring", 0f, 14.2f, 0f, 12f, 1.2f, 12f, MeshMaterialRole.CONCRETE_WALL)
        acc.propBox("civic_obelisk", 0f, 3.0f, 0f, 1.8f, 6.0f, 1.8f, MeshMaterialRole.TILE_WALL, collide = true)
        acc.light(0f, 13.0f, 0f, emergency = false, nodeId = p.linkedInfraNodeIds.firstOrNull())
        acc.sign("CITADEL PLAZA", 0f, 5.1f, -20.8f, PureAxis.Z, true)
    }
}
