package com.example

import com.example.graphics.GraphicsSettingsManager
import com.example.player.FirstPersonController
import com.example.world.blueprint.GeologyCatalog
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RockStabilityClass
import com.example.world.render.FaultlineCavernBuilder
import com.example.world.render.LandmarkBuilder
import com.example.world.render.LandmarkGeometryCatalog
import com.example.world.render.LandmarkPlacementResolver
import com.example.world.render.MeshMaterialRole
import com.example.world.render.ProceduralSignageBuilder
import com.example.world.render.StreamingRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Phase5EFaultlineCavernTest {

    @Test
    fun testLithostaticDepthClampMonotonicAcrossAllStabilityClasses() {
        val depths = listOf(500, 700, 780, 1250, 1349, 1350, 1351, 1380, 1420, 1620)
        // Representative chunk inside each governing stability class
        // CLASS_D: GEO_RIFT_FAULTLINE_S (12, 16), CLASS_C: GEO_DEEP_AQUIFER_E (22, -10),
        // CLASS_B: GEO_LIMESTONE_DOME_S (-2, 10), CLASS_A: GEO_BASALT_BATHOLITH_SE (24, 18)
        val sites = listOf(
            RockStabilityClass.CLASS_D_UNSTABLE to (12 to 16),
            RockStabilityClass.CLASS_C_FRACTURED to (22 to -10),
            RockStabilityClass.CLASS_B_COMPETENT to (-2 to 10),
            RockStabilityClass.CLASS_A_MONOLITH to (24 to 18)
        )

        for ((expectedClass, coord) in sites) {
            var prevSpan = Int.MAX_VALUE
            for (d in depths) {
                val sample = GeologyCatalog.sampleGeology(coord.first, coord.second, d)
                if (sample.stability == expectedClass) {
                    assertTrue(
                        "Span must be monotonically non-increasing for ${expectedClass.id} at ${d}m (prev=$prevSpan cur=${sample.maxExcavationSpanM})",
                        sample.maxExcavationSpanM <= prevSpan
                    )
                    prevSpan = sample.maxExcavationSpanM
                }
            }
        }

        // Exact FAULTLINE_CAVERN inversion check: CLASS_D stays 14m across 1351..1420m
        for (d in listOf(700, 780, 1250, 1350, 1351, 1380, 1420, 1620)) {
            val fcSample = GeologyCatalog.sampleGeology(12, 16, d)
            assertEquals(RockStabilityClass.CLASS_D_UNSTABLE, fcSample.stability)
            assertEquals("CLASS_D must remain 14m at ${d}m", 14, fcSample.maxExcavationSpanM)
            assertFalse("FAULTLINE_CAVERN has seepage, no standing flood", fcSample.hasStandingWater)
            assertEquals(8192, fcSample.seepageLevelQ16)
            assertTrue("Must register contact transition with basalt", fcSample.isContactTransition)
        }

        // CLASS_A monolith unchanged across 1350m boundary
        val aAbove = GeologyCatalog.sampleGeology(24, 18, 1350)
        val aBelow = GeologyCatalog.sampleGeology(24, 18, 1420)
        assertEquals(RockStabilityClass.CLASS_A_MONOLITH, aAbove.stability)
        assertEquals(RockStabilityClass.CLASS_A_MONOLITH, aBelow.stability)
        assertEquals(48, aAbove.maxExcavationSpanM)
        assertEquals(48, aBelow.maxExcavationSpanM)
    }

    @Test
    fun testFaultlineCavernBoundsReliefNoStandingWaterAndValidMeshes() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)
        assertNotNull("FAULTLINE_CAVERN placement missing", placement)
        val spec = LandmarkBuilder.buildLandmarkSpec(placement!!, StreamingRing.RING_0_FULL)

        assertEquals(810.5, FaultlineCavernBuilder.MIN_X, 1e-6)
        assertEquals(938.5, FaultlineCavernBuilder.MAX_X, 1e-6)
        assertEquals(920.0, FaultlineCavernBuilder.MIN_Z, 1e-6)
        assertEquals(1048.0, FaultlineCavernBuilder.MAX_Z, 1e-6)
        assertEquals(-12.0f, spec.originY, 1e-4f)
        assertFalse("Must have zero standing water plane", spec.hasStandingWaterPlane)
        assertTrue(
            "Must contain zero WATER_FILM geometry",
            spec.boxes.none { it.role == MeshMaterialRole.WATER_FILM } &&
                spec.extraMeshes.none { it.role == MeshMaterialRole.WATER_FILM }
        )

        // Confirm west MASONRY_ARCH_CUT (TILE_WALL) & east PRESSURIZED_BLAST_AIRLOCK (east_airlock_leaf, CAVERN_STEEL)
        assertTrue(spec.boxes.any { it.tag.startsWith("west_masonry") && it.role == MeshMaterialRole.TILE_WALL })
        assertTrue(spec.boxes.any { it.tag.startsWith("east_airlock_leaf") && it.role == MeshMaterialRole.CAVERN_STEEL })
        assertTrue(spec.boxes.count { it.tag.startsWith("west_lag_") } >= 6)
        assertTrue(spec.boxes.count { it.tag.startsWith("east_lag_") } >= 6)

        // Confirm Level 0/1/2 + damaged bay + VL_FAULT_DROP + T3 gallery tags
        assertTrue(spec.boxes.any { it.tag == "l0_girder_n" })
        assertTrue(spec.boxes.any { it.tag == "l1_deck" })
        assertTrue(spec.boxes.any { it.tag == "l1_rail_n" } && spec.boxes.any { it.tag == "l1_rail_s" })
        assertTrue(spec.boxes.any { it.tag == "l2_mezz_deck" })
        assertTrue(spec.boxes.any { it.tag == "vl_catwalk_t2" })
        assertTrue(spec.boxes.any { it.tag == "vl_stalled_cage_floor" })
        assertTrue(spec.boxes.any { it.tag == "t3_gallery_deck" })
        assertTrue(FaultlineCavernBuilder.MAX_BAY_SPAN_M <= 14.0)

        // Validate every batched mesh (finiteness, unit normals, CCW winding, no degenerates)
        val meshes = spec.buildBatchedMeshes()
        assertTrue("Expected batched meshes", meshes.isNotEmpty())
        var minRockX = Float.POSITIVE_INFINITY
        var maxRockX = Float.NEGATIVE_INFINITY
        var minCeilY = Float.POSITIVE_INFINITY
        var maxCeilY = Float.NEGATIVE_INFINITY
        for (m in meshes) {
            val report = LandmarkGeometryCatalog.validateMesh(m)
            assertTrue("Invalid mesh ${m.label}: $report", report.isValid)
        }
        // Check relief variance on extra rock meshes (non-box sculpted walls & irregular ceiling)
        for (m in spec.extraMeshes) {
            for (v in m.vertices) {
                if (v.x < minRockX) minRockX = v.x
                if (v.x > maxRockX) maxRockX = v.x
                if (v.y > 8f) {
                    if (v.y < minCeilY) minCeilY = v.y
                    if (v.y > maxCeilY) maxCeilY = v.y
                }
            }
        }
        assertTrue("Rock span must span cavern width", (maxRockX - minRockX) >= 95.0f)
        assertTrue("Ceiling must be irregular (height variance >= 6m)", (maxCeilY - minCeilY) >= 6.0f)

        // Verify distant far-shell macro proxy extent >= 280 m (360 m N-S target)
        var fMinZ = Float.POSITIVE_INFINITY
        var fMaxZ = Float.NEGATIVE_INFINITY
        var farTris = 0
        for (m in spec.farShellMeshes) {
            farTris += m.triangleCount
            for (v in m.vertices) {
                if (v.z < fMinZ) fMinZ = v.z
                if (v.z > fMaxZ) fMaxZ = v.z
            }
        }
        assertTrue("Far-shell extent must be >= 280m (actual=${fMaxZ - fMinZ})", (fMaxZ - fMinZ) >= 280.0f)
        assertTrue("Far-shell must stay low-poly", farTris in 10..400)
    }

    @Test
    fun testFixedWorldYInvarianceAndWalkableStairContinuity() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val spec = FaultlineCavernBuilder.buildSpec(placement, StreamingRing.RING_0_FULL)
        // Base world Y is fixed to T2 (-12.0 m) regardless of active tier
        assertEquals(-12.0f, spec.originY, 1e-4f)
        val t2Deck = spec.boxes.first { it.tag == "l1_deck" }
        val t3Deck = spec.boxes.first { it.tag == "t3_gallery_deck" }
        assertEquals(-12.0, t2Deck.maxY, 1e-3)
        assertEquals(-24.0, t3Deck.maxY, 1e-3)

        // Walkable height continuity: Route node -> catwalk -> VL_FAULT_DROP pad -> switchback -> T3 gallery
        assertEquals(-12.0, FaultlineCavernBuilder.sampleWalkableHeight(842.5, 1016.0, -12.0)!!, 1e-4)
        assertEquals(-12.0, FaultlineCavernBuilder.sampleWalkableHeight(834.5, 1008.0, -12.0)!!, 1e-4)
        assertEquals(-15.0, FaultlineCavernBuilder.sampleWalkableHeight(832.0, 1000.0, -15.0)!!, 1e-4)
        assertEquals(-18.0, FaultlineCavernBuilder.sampleWalkableHeight(834.5, 993.0, -18.0)!!, 1e-4)
        assertEquals(-21.0, FaultlineCavernBuilder.sampleWalkableHeight(837.0, 1000.0, -21.0)!!, 1e-4)
        assertEquals(-24.0, FaultlineCavernBuilder.sampleWalkableHeight(842.0, 1014.0, -24.0)!!, 1e-4)

        // Level 2 mezzanine & access stair
        assertEquals(-9.6, FaultlineCavernBuilder.sampleWalkableHeight(845.0, 1011.2, -9.6)!!, 1e-4)
        assertEquals(-7.2, FaultlineCavernBuilder.sampleWalkableHeight(865.0, 1011.2, -7.2)!!, 1e-4)

        // No 2D collider blocks the bridge -> catwalk -> VL_FAULT_DROP -> T3 walking seam
        val testPoints = listOf(
            842.5 to 1016.0,
            838.5 to 1012.0,
            834.5 to 1008.0,
            832.0 to 1000.0,
            834.5 to 993.0,
            837.0 to 1000.0,
            842.0 to 1014.0,
            865.0 to 1011.2,
            880.0 to 1016.0
        )
        for ((px, pz) in testPoints) {
            for (c in spec.colliders) {
                val blocked = px + 0.35 > c.minX && px - 0.35 < c.maxX && pz + 0.35 > c.minZ && pz - 0.35 < c.maxZ
                assertFalse("Walkable point ($px,$pz) blocked by collider ${c.tag}", blocked)
            }
        }
    }

    @Test
    fun testCavernAtmosphereIsolationClipRatioAndDebugJumpReset() {
        // Central Metro & FLOODED_INFRASTRUCTURE strictly unaffected (weight == 0)
        assertEquals(0f, FaultlineCavernBuilder.cavernAtmosphereWeight(1.2, 4.2, 0.0, RenderTier.T1), 1e-5f)
        assertEquals(0f, FaultlineCavernBuilder.cavernAtmosphereWeight(120.0, -120.0, -1.0, RenderTier.T1), 1e-5f)
        // Inside FAULTLINE_CAVERN on T2 & T3: full blend (weight == 1)
        assertEquals(1f, FaultlineCavernBuilder.cavernAtmosphereWeight(842.5, 1016.0, -12.0, RenderTier.T2), 1e-5f)
        assertEquals(1f, FaultlineCavernBuilder.cavernAtmosphereWeight(842.5, 1016.0, -24.0, RenderTier.T3), 1e-5f)

        // Camera far/near depth ratio healthy (<= 4000:1)
        val cavernRatio = GraphicsSettingsManager.CAVERN_CAMERA_FAR_M / GraphicsSettingsManager.CAMERA_NEAR_M
        assertTrue("Cavern far/near ratio too extreme: $cavernRatio", cavernRatio <= 4000.0)
        assertTrue(GraphicsSettingsManager.CAVERN_FOG_CUTOFF_M >= 300.0f)
        assertTrue(GraphicsSettingsManager.CAVERN_FOG_DENSITY < GraphicsSettingsManager.STANDARD_MIN_FOG_DENSITY)

        // Debug jump & return state reset
        val controller = FirstPersonController()
        controller.debugTeleportTo(
            FaultlineCavernBuilder.DEBUG_JUMP_X,
            FaultlineCavernBuilder.DEBUG_JUMP_Y,
            FaultlineCavernBuilder.DEBUG_JUMP_Z,
            FaultlineCavernBuilder.DEBUG_JUMP_YAW_RAD,
            FaultlineCavernBuilder.DEBUG_JUMP_PITCH_RAD
        )
        assertEquals(842.5, controller.worldX, 1e-6)
        assertEquals(-12.0, controller.worldY, 1e-6)
        assertEquals(1016.0, controller.worldZ, 1e-6)
        assertEquals(0f, controller.currentSpeedMps, 1e-6f)
        assertTrue(abs(controller.moveInputX) < 1e-6f && abs(controller.moveInputY) < 1e-6f)

        controller.respawnAtStation()
        assertEquals(1.2, controller.worldX, 1e-6)
        assertEquals(0.0, controller.worldY, 1e-6)
        assertEquals(4.2, controller.worldZ, 1e-6)
        assertEquals(0f, controller.currentSpeedMps, 1e-6f)
    }

    @Test
    fun testPrintFaultlineGeometryStats() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val r0 = LandmarkBuilder.buildLandmarkSpec(placement, StreamingRing.RING_0_FULL)
        val r1 = LandmarkBuilder.buildLandmarkSpec(placement, StreamingRing.RING_1_SILHOUETTE)
        val r0Meshes = r0.buildBatchedMeshes()
        val r1Meshes = r1.buildBatchedMeshes()
        val r0Verts = r0Meshes.sumOf { it.vertexCount }
        val r0Tris = r0Meshes.sumOf { it.triangleCount }
        val farVerts = r0.farShellMeshes.sumOf { it.vertexCount }
        val farTris = r0.farShellMeshes.sumOf { it.triangleCount }
        val r1Tris = r1Meshes.sumOf { it.triangleCount }
        println(
            "FAULTLINE_STATS R0_DRAW_CALLS=${r0Meshes.size} R0_VERTS=$r0Verts R0_TRIS=$r0Tris " +
                "FAR_DRAW_CALLS=${r0.farShellMeshes.size} FAR_VERTS=$farVerts FAR_TRIS=$farTris " +
                "R1_DRAW_CALLS=${r1Meshes.size} R1_TRIS=$r1Tris COLLIDERS=${r0.colliders.size} " +
                "SIGNS=${r0.signAnchors.size} LIGHTS=${r0.lightAnchors.size}"
        )
        assertTrue(r0Tris > 500)
        assertTrue(r1Meshes.isNotEmpty())
    }

    @Test
    fun testPortalSillsGroundedSteelLegsAndNeighborExclusionRing() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val spec = FaultlineCavernBuilder.buildSpec(placement, StreamingRing.RING_0_FULL)
        val t2Y = FaultlineCavernBuilder.T2_DECK_Y

        // Neighbor exclusion ring suppresses floating Y=0 corridors & border arches across (11..14, 14..17)
        for (cx in 11..14) {
            for (cz in 14..17) {
                assertTrue("Chunk ($cx,$cz) must be in cavern exclusion ring", FaultlineCavernBuilder.isCavernExclusionChunk(cx, cz))
            }
        }
        assertFalse(FaultlineCavernBuilder.isCavernExclusionChunk(10, 16))
        assertFalse(FaultlineCavernBuilder.isCavernExclusionChunk(15, 16))
        assertFalse(FaultlineCavernBuilder.isCavernExclusionChunk(12, 13))
        assertFalse(FaultlineCavernBuilder.isCavernExclusionChunk(12, 18))

        // Portal sills flush on T2=-12.0m (zero +12m floating arch offset)
        for (tag in listOf("west_masonry_n", "west_masonry_s", "east_bulk_n", "east_bulk_s", "east_airlock_leaf_n", "east_airlock_leaf_s")) {
            val box = spec.boxes.first { it.tag == tag }
            assertEquals("$tag sill must sit flush at T2=-12.0m", t2Y, box.minY, 0.05)
        }

        // Every steel lag leg seated flush at T2=-12.0m and strictly inside +/-3.2m bridge deck width
        val lagLegs = spec.boxes.filter { (it.tag.startsWith("west_lag_") || it.tag.startsWith("east_lag_")) && !it.tag.endsWith("_top") }
        assertEquals("Expected 12 west + 12 east steel lag legs", 24, lagLegs.size)
        for (leg in lagLegs) {
            assertEquals("${leg.tag} must sit flush on T2 deck", t2Y, leg.minY, 0.05)
            assertTrue(
                "${leg.tag} Z bounds [${leg.minZ}, ${leg.maxZ}] must stay inside bridge deck [${FaultlineCavernBuilder.BRIDGE_MIN_Z}, ${FaultlineCavernBuilder.BRIDGE_MAX_Z}]",
                leg.minZ >= FaultlineCavernBuilder.BRIDGE_MIN_Z - 0.02 && leg.maxZ <= FaultlineCavernBuilder.BRIDGE_MAX_Z + 0.02
            )
        }

        // Level 2 gantry south posts run full height down to T2 deck; north posts sit flush on mezzanine deck
        val southPosts = spec.boxes.filter { it.tag.startsWith("l2_post_s_") }
        val northPosts = spec.boxes.filter { it.tag.startsWith("l2_post_n_") }
        assertEquals(3, southPosts.size)
        assertEquals(3, northPosts.size)
        for (p in southPosts) assertEquals("${p.tag} must reach T2 deck", t2Y, p.minY, 0.05)
        for (p in northPosts) assertEquals("${p.tag} must sit flush on L2 mezzanine deck", FaultlineCavernBuilder.LEVEL2_Y, p.minY, 0.05)
    }

    @Test
    fun testClearRailwayCorridorAndContinuingTunnelSleeves() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val spec = FaultlineCavernBuilder.buildSpec(placement, StreamingRing.RING_0_FULL)

        // Entire track corridor along Z=1016.0 across bridge + west/east portal mouths must be collider-free
        var x = FaultlineCavernBuilder.MIN_X - 14.0
        while (x <= FaultlineCavernBuilder.MAX_X + 14.0) {
            val h = FaultlineCavernBuilder.sampleWalkableHeight(x, FaultlineCavernBuilder.BRIDGE_Z, FaultlineCavernBuilder.T2_DECK_Y)
            assertNotNull("Expected walkable track height at x=$x inside tunnel/bridge", h)
            assertEquals(FaultlineCavernBuilder.T2_DECK_Y, h!!, 1e-4)
            for (c in spec.colliders) {
                val blocksTrack = x + 0.35 > c.minX && x - 0.35 < c.maxX &&
                    FaultlineCavernBuilder.BRIDGE_Z + 1.8 > c.minZ && FaultlineCavernBuilder.BRIDGE_Z - 1.8 < c.maxZ
                assertFalse("Track corridor at x=$x blocked by collider ${c.tag}", blocksTrack)
            }
            x += 4.0
        }

        // Zero rock wall/rib vertices protruding into the open railway clearance envelope along Z=1016.0
        for (m in spec.extraMeshes) {
            for (v in m.vertices) {
                val inPortalBand = v.x in (FaultlineCavernBuilder.MIN_X + 0.5)..(FaultlineCavernBuilder.MAX_X - 0.5) &&
                    v.z in (FaultlineCavernBuilder.BRIDGE_Z - 1.8)..(FaultlineCavernBuilder.BRIDGE_Z + 1.8) &&
                    v.y in (FaultlineCavernBuilder.T2_DECK_Y + 0.5)..(FaultlineCavernBuilder.T2_DECK_Y + 4.8)
                assertFalse("Mesh ${m.label} intrudes into track clearance at (${v.x}, ${v.y}, ${v.z})", inPortalBand)
            }
        }
        // No tall non-track relay cabinets sitting on Level 1 railway deck
        for (b in spec.boxes.filter { it.tag.startsWith("relay_") }) {
            assertTrue("${b.tag} must sit on Level 2 mezzanine, not on Level 1 rails", b.minY >= FaultlineCavernBuilder.LEVEL2_Y - 0.05)
        }
    }

    @Test
    fun testInteriorFacingNormalsAndZeroBrickOnRock() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val spec = FaultlineCavernBuilder.buildSpec(placement, StreamingRing.RING_0_FULL)

        // Zero TILE_WALL brick on rock/extra/far-shell meshes; zero DARK_SILHOUETTE on Ring 0 cavern/far-shell
        assertTrue(
            "Rock extraMeshes must never use TILE_WALL subway brick",
            spec.extraMeshes.none { it.role == MeshMaterialRole.TILE_WALL }
        )
        assertTrue(
            "Far-shell meshes must never use TILE_WALL subway brick",
            spec.farShellMeshes.none { it.role == MeshMaterialRole.TILE_WALL }
        )
        assertTrue(
            "Ring 0 rock extraMeshes must not use DARK_SILHOUETTE",
            spec.extraMeshes.none { it.role == MeshMaterialRole.DARK_SILHOUETTE }
        )
        assertTrue(
            "Ring 0 far-shell meshes must not use DARK_SILHOUETTE",
            spec.farShellMeshes.none { it.role == MeshMaterialRole.DARK_SILHOUETTE }
        )
        // Only west MASONRY_ARCH_CUT uses TILE_WALL among all boxes
        assertTrue(
            "Only west_masonry_* boxes may use TILE_WALL brick",
            spec.boxes.filter { it.role == MeshMaterialRole.TILE_WALL }.all { it.tag.startsWith("west_masonry_") }
        )

        // Verify interior-facing triangle normals across canyon walls, ceiling, floor, and far-shell endcaps
        var westWallFaces = 0
        var eastWallFaces = 0
        var ceilFaces = 0
        var floorFaces = 0
        for (m in spec.extraMeshes) {
            if (m.role != MeshMaterialRole.BASALT_ROCK && m.role != MeshMaterialRole.DAMP_BASALT && m.role != MeshMaterialRole.BRECCIA_ROCK) continue
            var i = 0
            while (i + 2 < m.indices.size) {
                val a = m.vertices[m.indices[i]]
                val b = m.vertices[m.indices[i + 1]]
                val c = m.vertices[m.indices[i + 2]]
                val cx = (a.x + b.x + c.x) / 3f
                val cy = (a.y + b.y + c.y) / 3f
                // Only check main shell panels (exclude ribs/mounds)
                if (cx < FaultlineCavernBuilder.MIN_X + 20f && cy in -28f..12f && a.nx > 0.7f) westWallFaces++
                if (cx > FaultlineCavernBuilder.MAX_X - 20f && cy in -28f..12f && a.nx < -0.7f) eastWallFaces++
                if (cy > 11f && a.ny < -0.7f) ceilFaces++
                if (cy < -24f && a.ny > 0.7f) floorFaces++
                i += 3
            }
        }
        assertTrue("Expected interior-facing west wall faces (+X), got $westWallFaces", westWallFaces >= 40)
        assertTrue("Expected interior-facing east wall faces (-X), got $eastWallFaces", eastWallFaces >= 40)
        assertTrue("Expected downward-facing ceiling faces (-Y), got $ceilFaces", ceilFaces >= 40)
        assertTrue("Expected upward-facing chasm floor faces (+Y), got $floorFaces", floorFaces >= 40)

        var northEndcapOk = false
        var southEndcapOk = false
        for (m in spec.farShellMeshes) {
            var i = 0
            while (i + 2 < m.indices.size) {
                val a = m.vertices[m.indices[i]]
                if (a.z <= FaultlineCavernBuilder.FAR_SHELL_MIN_Z + 0.5f && a.nz > 0.9f) northEndcapOk = true
                if (a.z >= FaultlineCavernBuilder.FAR_SHELL_MAX_Z - 0.5f && a.nz < -0.9f) southEndcapOk = true
                i += 3
            }
        }
        assertTrue("Far-shell north endcap must face +Z into cavern", northEndcapOk)
        assertTrue("Far-shell south endcap must face -Z into cavern", southEndcapOk)
    }

    @Test
    fun testSignPlatesAnchoredLightsAndAbyssContainment() {
        val placement = LandmarkPlacementResolver.getById(FaultlineCavernBuilder.LANDMARK_ID)!!
        val spec = FaultlineCavernBuilder.buildSpec(placement, StreamingRing.RING_0_FULL)

        // All 4 signs have valid SIGN_BACKPLATE backing plates plus physical steel mounting posts/brackets
        assertEquals(4, spec.signAnchors.size)
        spec.signAnchors.forEachIndexed { idx, anchor ->
            val plate = ProceduralSignageBuilder.buildSignBackingPlate(anchor, "fc_sign_$idx")
            assertEquals(MeshMaterialRole.SIGN_BACKPLATE, plate.role)
            assertTrue("Sign plate must be valid mesh", LandmarkGeometryCatalog.validateMesh(plate).isValid)
        }
        assertTrue(spec.boxes.any { it.tag == "sign_post_0" && it.minY <= FaultlineCavernBuilder.T2_DECK_Y + 0.05 })
        assertTrue(spec.boxes.any { it.tag == "sign_post_1" && it.minY <= FaultlineCavernBuilder.T2_DECK_Y + 0.05 })
        assertTrue(spec.boxes.any { it.tag == "sign_brkt_2" })
        assertTrue(spec.boxes.any { it.tag == "sign_brkt_3" })

        // Every luminaire in lightAnchors has a matching physical steel stanchion pole & head housing
        assertEquals(8, spec.lightAnchors.size)
        assertEquals(spec.lightAnchors.size, spec.boxes.count { it.tag.startsWith("lt_pole_") })
        assertEquals(spec.lightAnchors.size, spec.boxes.count { it.tag.startsWith("lt_head_") })
        assertEquals(spec.lightAnchors.size, spec.boxes.count { it.tag.startsWith("lt_bulb_") })

        // Full guardrail containment colliders + enforceWalkableBounds blocks stepping into abyss
        assertTrue("Expected >= 18 guard/sleeve colliders (got ${spec.colliders.size})", spec.colliders.size >= 18)
        val clampedBridge = FaultlineCavernBuilder.enforceWalkableBounds(880.0, 1016.0, 880.0, 1022.0, -12.0)
        assertEquals(1016.0, clampedBridge.second, 1e-6)
        val clampedMezz = FaultlineCavernBuilder.enforceWalkableBounds(870.0, 1011.2, 870.0, 1007.0, -7.2)
        assertEquals(1011.2, clampedMezz.second, 1e-6)
        val clampedT3 = FaultlineCavernBuilder.enforceWalkableBounds(842.0, 1014.0, 842.0, 1026.0, -24.0)
        assertEquals(1014.0, clampedT3.second, 1e-6)
    }
}
