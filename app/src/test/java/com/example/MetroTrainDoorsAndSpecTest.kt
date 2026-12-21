package com.example

import com.example.world.AabbCollider
import com.example.world.MetroTrainGeometrySpec
import com.example.world.StationGeometryLayout
import com.example.world.TransitController
import com.example.world.render.MetroTrainDoorLayout
import com.example.world.render.MetroTrainGangwayLayout
import com.example.world.render.TrackCaveDetailBuilder
import com.example.world.render.TrainGlassMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Binary-level verification of `models/metro_train.glb` runtime door split, paired doorway glass,
 * pocket clearance, open inter-car gangway, BOTH -Z and +Z cab accessibility, piecewise seat-bay
 * leg-room pocket walkability, outer storm doors, shadow split, emissive clamps, and pit-drop clearances.
 */
class MetroTrainDoorsAndSpecTest {

    private val glbBytes: ByteArray by lazy {
        val file = File("src/main/assets/${MetroTrainGeometrySpec.ASSET_PATH}")
        assertTrue("Missing ${file.path}", file.isFile)
        file.readBytes()
    }

    private fun hitsAny(px: Double, pz: Double, r: Double, colliders: List<AabbCollider>): Boolean =
        colliders.any { c ->
            px + r > c.minX && px - r < c.maxX && pz + r > c.minZ && pz - r < c.maxZ
        }

    @Test
    fun testMetroTrainGlbIntegrityMatchesSpecAndAllowlist() {
        assertEquals(MetroTrainGeometrySpec.EXPECTED_BYTES, glbBytes.size)
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(glbBytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
        assertEquals(MetroTrainGeometrySpec.EXPECTED_SHA256, sha)
    }

    @Test
    fun testSideDoorsAndGlassSplitInto32PairedLeavesWithLockstepTravelAndClearPocketSlide() {
        val leaves = MetroTrainDoorLayout.extractSlidingDoorLeaves(glbBytes)
        assertEquals(MetroTrainDoorLayout.EXPECTED_TOTAL_LEAVES, leaves.size)
        assertEquals(MetroTrainDoorLayout.EXPECTED_SIDE_TOTAL_TRIS, leaves.sumOf { it.triangleCount })
        assertEquals(16, leaves.count { it.slidesWhenDocked })
        assertEquals(16, leaves.count { !it.slidesWhenDocked })

        for (leaf in leaves) {
            assertEquals(
                "Leaf ${leaf.side} bay=${leaf.bayIndex} sign=${leaf.leafSign} tris mismatch",
                MetroTrainDoorLayout.EXPECTED_TRIS_PER_LEAF,
                leaf.triangleCount
            )
            assertEquals(leaf.positions.size / 3 * 4, leaf.tangents.size)
            assertEquals(leaf.positions.size / 3 * 2, leaf.uvs.size)
        }

        val report = MetroTrainDoorLayout.validatePocketSlideClearance(leaves)
        assertTrue("Door pocket slide clearance failed: $report", report.allClear)
        assertEquals(32, report.leavesChecked)
        assertEquals(0, report.adjacentOverlapCount)
        assertEquals(0, report.endOverhangCount)
        assertTrue("Open adjacent leaf gap must be > 0.50 m (got ${report.minAdjacentOpenGapM})", report.minAdjacentOpenGapM > 0.50f)
        assertTrue("Outer leaf margin to car end must be > 1.0 m (got ${report.minEndMarginM})", report.minEndMarginM > 1.0f)

        // Paired train_glass extraction: 32 panes x 12 tris = 384, both cab partition panes stripped (24),
        // both inter-car gangway door panes stripped (24), 6,784 fixed kept -> total 7,216
        val splitGlass = MetroTrainDoorLayout.extractSplitTrainGlass(glbBytes)
        assertNotNull(splitGlass)
        splitGlass!!
        assertEquals(MetroTrainDoorLayout.EXPECTED_TOTAL_LEAVES, splitGlass.doorGlassLeaves.size)
        assertEquals(MetroTrainDoorLayout.EXPECTED_DOOR_GLASS_TOTAL_TRIS, splitGlass.doorGlassTotalTris)
        assertEquals(12, splitGlass.strippedCabNegGlassTris)
        assertEquals(12, splitGlass.strippedCabPosGlassTris)
        assertEquals(12, splitGlass.strippedGangwayNegGlassTris)
        assertEquals(12, splitGlass.strippedGangwayPosGlassTris)
        assertEquals(
            MetroTrainDoorLayout.EXPECTED_STRIPPED_GANGWAY_GLASS_TRIS,
            splitGlass.strippedGangwayNegGlassTris + splitGlass.strippedGangwayPosGlassTris
        )
        assertEquals(MetroTrainDoorLayout.EXPECTED_FIXED_GLASS_TRIS, splitGlass.fixedGlassTriangleCount)
        assertEquals(
            MetroTrainDoorLayout.EXPECTED_GLASS_TOTAL_TRIS,
            splitGlass.fixedGlassTriangleCount +
                splitGlass.doorGlassTotalTris +
                splitGlass.strippedCabNegGlassTris +
                splitGlass.strippedCabPosGlassTris +
                splitGlass.strippedGangwayNegGlassTris +
                splitGlass.strippedGangwayPosGlassTris
        )

        // Verify 0 remaining glass tris inside the open inter-car gangway door aperture (|Z|<=1.0, |X|<=0.45, Y in 0.2..2.5)
        val fPos = splitGlass.fixedGlassPositions
        val fIdx = splitGlass.fixedGlassIndices
        var gangwayResidual = 0
        var flankingFixedCount = 0
        var outerStormNegCount = 0
        var outerStormPosCount = 0
        for (t in 0 until fIdx.size step 3) {
            val i0 = fIdx[t]; val i1 = fIdx[t + 1]; val i2 = fIdx[t + 2]
            val xc = (fPos[i0 * 3] + fPos[i1 * 3] + fPos[i2 * 3]) / 3f
            val yc = (fPos[i0 * 3 + 1] + fPos[i1 * 3 + 1] + fPos[i2 * 3 + 1]) / 3f
            val zc = (fPos[i0 * 3 + 2] + fPos[i1 * 3 + 2] + fPos[i2 * 3 + 2]) / 3f
            val ax = kotlin.math.abs(xc)
            val az = kotlin.math.abs(zc)
            if (az <= 1.0f && ax <= 0.45f && yc in 0.2f..2.5f) gangwayResidual++
            if (az in 0.52f..0.97f && ax in 0.70f..1.60f && yc in 1.10f..2.50f) flankingFixedCount++
            if (ax <= 0.40f && zc in -24.42f..-24.08f && yc in 1.20f..2.40f) outerStormNegCount++
            if (ax <= 0.40f && zc in 24.08f..24.42f && yc in 1.20f..2.40f) outerStormPosCount++
        }
        assertEquals("Inter-car gangway door aperture must have 0 glass tris", 0, gangwayResidual)
        assertEquals("Flanking car-end fixed windows (4 x 12 tris) must remain intact", 48, flankingFixedCount)
        assertEquals("Outer -Z storm door glass must remain intact", 12, outerStormNegCount)
        assertEquals("Outer +Z storm door glass must remain intact", 12, outerStormPosCount)

        for (gLeaf in splitGlass.doorGlassLeaves) {
            val lp = gLeaf.positions
            val li = gLeaf.indices
            for (t in 0 until li.size step 3) {
                val i0 = li[t]; val i1 = li[t + 1]; val i2 = li[t + 2]
                val wx = gLeaf.centerLocalX + (lp[i0 * 3] + lp[i1 * 3] + lp[i2 * 3]) / 3f
                val wy = gLeaf.centerLocalY + (lp[i0 * 3 + 1] + lp[i1 * 3 + 1] + lp[i2 * 3 + 1]) / 3f
                val wz = gLeaf.centerLocalZ + (lp[i0 * 3 + 2] + lp[i1 * 3 + 2] + lp[i2 * 3 + 2]) / 3f
                assertFalse(
                    "Door leaf glass leaked into gangway aperture at ($wx,$wy,$wz)",
                    kotlin.math.abs(wz) <= 1.0f && kotlin.math.abs(wx) <= 0.45f && wy in 0.2f..2.5f
                )
            }
        }

        val steelByKey = leaves.associateBy { Triple(it.side, it.bayIndex, it.leafSign) }
        for (gLeaf in splitGlass.doorGlassLeaves) {
            assertEquals(MetroTrainDoorLayout.EXPECTED_DOOR_GLASS_TRIS_PER_LEAF, gLeaf.triangleCount)
            val sLeaf = steelByKey.getValue(Triple(gLeaf.side, gLeaf.bayIndex, gLeaf.leafSign))
            // Lockstep displacement: 0.0 (closed) -> 1.0 (open ±0.76 m East, 0.0 m West) -> 0.0
            assertEquals(sLeaf.slidesWhenDocked, gLeaf.slidesWhenDocked)
            assertEquals(sLeaf.maxOpenDeltaZ, gLeaf.maxOpenDeltaZ, 1e-6f)
            if (sLeaf.slidesWhenDocked) {
                assertEquals(MetroTrainGeometrySpec.DOOR_SLIDE_TRAVEL_M, kotlin.math.abs(gLeaf.maxOpenDeltaZ.toDouble()), 1e-5)
            }
        }

        // Embedded door PNG/JPEG texture extraction succeeds for BOTH door materials
        val sideTex = MetroTrainDoorLayout.extractMaterialTextures(glbBytes, MetroTrainDoorLayout.SIDE_DOORS_MATERIAL_NAME)
        val endTex = MetroTrainDoorLayout.extractMaterialTextures(glbBytes, MetroTrainDoorLayout.END_DOORS_MATERIAL_NAME)
        assertNotNull(sideTex); assertNotNull(sideTex!!.normalBytes); assertNotNull(sideTex.metallicRoughnessBytes)
        assertEquals(1_256_250, sideTex.baseColorBytes.size)
        assertEquals(0.82f, sideTex.alphaCutoff, 1e-4f)
        assertNotNull(endTex); assertNotNull(endTex!!.normalBytes); assertNotNull(endTex.metallicRoughnessBytes)
        assertEquals(1_539_948, endTex.baseColorBytes.size)
        assertEquals(0.82f, endTex.alphaCutoff, 1e-4f)
    }

    @Test
    fun testFilteredEndDoorsKeepOnlyBothOuterStormDoorsAndOpenBothCabsAndGangway() {
        val filtered = MetroTrainDoorLayout.extractFilteredEndDoors(glbBytes)
        assertNotNull(filtered)
        filtered!!
        assertEquals(MetroTrainDoorLayout.EXPECTED_KEPT_END_DOORS_TRIS, filtered.triangleCount)
        assertEquals(8_992, filtered.keptOuterEndTris)
        assertEquals(8_992, filtered.strippedGangwayTris)
        assertEquals(4_224, filtered.strippedCabNegTris)
        assertEquals(4_224, filtered.strippedCabPosTris)
        assertEquals(0, filtered.keptCabPosTris)
        assertEquals(
            MetroTrainDoorLayout.EXPECTED_END_DOORS_TOTAL_TRIS,
            filtered.triangleCount +
                filtered.strippedGangwayTris +
                filtered.strippedCabNegTris +
                filtered.strippedCabPosTris
        )

        // Verify optional flags still allow restoring either cab partition
        val keepBoth = MetroTrainDoorLayout.extractFilteredEndDoors(
            glbBytes,
            stripCabNegPartition = false,
            stripCabPosPartition = false
        )!!
        assertEquals(0, keepBoth.strippedCabNegTris)
        assertEquals(0, keepBoth.strippedCabPosTris)
        assertEquals(4_224, keepBoth.keptCabPosTris)
        assertEquals(8_992 + 4_224 + 4_224, keepBoth.triangleCount)
    }

    @Test
    fun testGangwayIsOpenGapWithNoSolidBoxesAndHasSideGuardrails() {
        val spec = MetroTrainGangwayLayout.buildGangwaySpec()
        assertEquals(MetroTrainGeometrySpec.FLOOR_OFFSET_Y.toFloat(), spec.floorTopLocalY, 1e-4f)
        assertEquals(0.0, MetroTrainGeometrySpec.ORIGIN_Y + spec.floorTopLocalY, 1e-4)
        assertTrue("Open inter-car gap must emit zero grey boxes", spec.boxes.isEmpty())

        // Invisible walk corridor across Z in [-0.862..+0.862] at X = 0, blocked at |X| > 0.45 m
        val colliders = MetroTrainGeometrySpec.buildTrainLocalStaticColliders()
        val r = MetroTrainGeometrySpec.TRAIN_PLAYER_RADIUS
        for (z in listOf(-0.85, -0.4, 0.0, 0.4, 0.85)) {
            assertFalse("Gangway center X=0 Z=$z must be walkable", hitsAny(0.0, z, r, colliders))
            assertTrue("Gangway guardrail W must block X=-0.55 Z=$z", hitsAny(-0.55, z, r, colliders))
            assertTrue("Gangway guardrail E must block X=+0.55 Z=$z", hitsAny(0.55, z, r, colliders))
        }
    }

    @Test
    fun testBothDriverCabsEnterableAndBlockedByStormDoorsAndConsoles() {
        val colliders = MetroTrainGeometrySpec.buildTrainLocalStaticColliders()
        val r = MetroTrainGeometrySpec.TRAIN_PLAYER_RADIUS
        assertFalse(colliders.any { it.tag == "train_cab_neg_closed" })
        assertFalse(colliders.any { it.tag == "train_cab_pos_closed" })

        // Walk cleanly straight through -Z cab partition (Z=-22.25) all the way inside cab to Z=-23.80
        var z = -21.0
        while (z >= -23.80) {
            assertFalse("-Z cab path blocked at Z=$z", hitsAny(0.0, z, r, colliders))
            z -= 0.15
        }
        // Stopped by closed -Z outer storm door (-24.08) and right-side console (+X 0.55..1.85)
        assertTrue("-Z outer storm door must block Z=-23.95", hitsAny(0.0, -23.95, r, colliders))
        assertTrue("-Z driver console (+X) must block X=+0.90, Z=-23.2", hitsAny(0.90, -23.2, r, colliders))

        // Walk cleanly straight through +Z cab partition (Z=+22.25) all the way inside rear cab to Z=+23.80
        z = 21.0
        while (z <= 23.80) {
            assertFalse("+Z cab path blocked at Z=$z", hitsAny(0.0, z, r, colliders))
            z += 0.15
        }
        // Stopped by closed +Z outer storm door (+24.08) and left-side console (-X -1.85..-0.55)
        assertTrue("+Z outer storm door must block Z=+23.95", hitsAny(0.0, 23.95, r, colliders))
        assertTrue("+Z driver console (-X) must block X=-0.90, Z=+23.2", hitsAny(-0.90, 23.2, r, colliders))
    }

    @Test
    fun testFacingSeatLegRoomPocketsAndDoorwayVestibulesAreWalkable() {
        val colliders = MetroTrainGeometrySpec.buildTrainLocalStaticColliders()
        val r = MetroTrainGeometrySpec.TRAIN_PLAYER_RADIUS

        // All 4 facing-seat leg-room pocket centers (both E/W and both -Z/+Z cars = 16 pockets!)
        val pocketCentersZ = listOf(6.0425, 7.8860, 17.0575, 18.9015)
        for (cz in pocketCentersZ) {
            for (sign in listOf(-1.0, 1.0)) {
                for (sideX in listOf(-1.10, 1.10)) {
                    assertFalse(
                        "Seat pocket X=$sideX Z=${sign * cz} must be walkable without clipping benches",
                        hitsAny(sideX, sign * cz, r, colliders)
                    )
                }
            }
        }
        // Solid bench centers still block the player capsule
        assertTrue("Inner bench center must block", hitsAny(1.10, 6.96, r, colliders))
        assertTrue("Outer bench center must block", hitsAny(-1.10, -17.98, r, colliders))

        // Standing room next to longitudinal benches is wide open (|X| = 0.85 clear vs old 0.5374 wall!)
        for (lz in listOf(-12.6, -2.2, 2.2, 12.6)) {
            assertFalse("Longitudinal standing space E Z=$lz must be open", hitsAny(0.85, lz, r, colliders))
            assertFalse("Longitudinal standing space W Z=$lz must be open", hitsAny(-0.85, lz, r, colliders))
        }

        // All 8 East doorway vestibules open cleanly from center aisle out to X = 1.55
        for ((z0, z1) in MetroTrainGeometrySpec.DOORWAY_BAYS_Z) {
            val midZ = (z0 + z1) * 0.5
            for (x in listOf(0.0, 0.6, 1.2, 1.50)) {
                assertFalse("Vestibule bay Z=$midZ X=$x must be open", hitsAny(x, midZ, r, colliders))
            }
        }

        // Both suitcases block at their actual compact footprints
        assertTrue("Maleta E -Z must block", hitsAny(1.44, -10.78, r, colliders))
        assertTrue("Maleta W +Z must block", hitsAny(-1.44, 10.78, r, colliders))
    }

    @Test
    fun testShadowSplitEmissiveClampsPitDropDoorTimingAndCmdReachability() {
        val off = MetroTrainGeometrySpec.SHADOW_DISABLED_MESHES
        val on = MetroTrainGeometrySpec.SHADOW_ENABLED_MESHES
        assertEquals(9, off.size)
        assertEquals(7, on.size)
        assertTrue("Shadow ON/OFF sets must be disjoint", off.intersect(on).isEmpty())

        val clamps = MetroTrainGeometrySpec.EMISSIVE_CLAMPS.associateBy { it.materialName }
        assertEquals(0.35f, clamps.getValue("DriverCabin").clampedFactor, 1e-4f)
        assertEquals(0.65f, clamps.getValue("CabezaTren").clampedFactor, 1e-4f)
        assertTrue(clamps.getValue("DriverCabin").clampedFactor < clamps.getValue("DriverCabin").originalStrength)
        assertTrue(clamps.getValue("CabezaTren").clampedFactor < clamps.getValue("CabezaTren").originalStrength)

        // Smooth door animation duration inside 0.8-1.2 s range, starts OPEN (0f) when docked
        assertTrue(TransitController.DOOR_ANIM_SEC in 0.8f..1.2f)
        assertEquals(0f, TransitController(persistentWorldSeed = 1L).doorClosedFraction, 1e-6f)

        // Pit drop extends platform_overhang riser to -1.3769 and stays above BAR_WEST_UNDERPASS_GATE (-2.80 maxY)
        val station = StationGeometryLayout.buildCentralMetroSpec(MetroTrainGeometrySpec.DOORWAY_BAYS_Z)
        val overhang = station.boxes.first { it.tag == "platform_overhang" }
        assertEquals(MetroTrainGeometrySpec.PIT_BED_Y, overhang.minY, 1e-4)
        assertEquals(0.0, overhang.maxY, 1e-4)

        val westGate = TrackCaveDetailBuilder.buildTrackCaveDetails().boxes.first { it.tag == "BAR_WEST_UNDERPASS_GATE" }
        assertTrue(
            "Lowered cave_floor bottom (${MetroTrainGeometrySpec.PIT_FLOOR_BOTTOM_Y}) must clear west underpass gate (${westGate.maxY})",
            MetroTrainGeometrySpec.PIT_FLOOR_BOTTOM_Y > westGate.maxY + 1.0
        )

        // Lead [CMD] console reachable from both interior aisle and Bay 0 on the platform
        val bay0 = MetroTrainGeometrySpec.DOORWAY_BAYS_Z.first()
        assertTrue(MetroTrainGeometrySpec.CMD_REACH_MAX_LOCAL_Z > -22.60)
        assertTrue(MetroTrainGeometrySpec.CMD_PLATFORM_BAY_MIN_Z <= bay0.first)
        assertTrue(MetroTrainGeometrySpec.CMD_PLATFORM_BAY_MAX_Z >= bay0.second - 0.20)
        assertEquals(8, MetroTrainGeometrySpec.buildTrainDoorColliders().size)
    }

    @Test
    fun testTrainGlassBlendingModeAndPresetsMatchTargets() {
        val clear = TrainGlassMode.CLEAR.spec
        assertEquals("FADE", clear.blendingModeName)
        assertEquals(0.015f, clear.baseColorR, 1e-5f)
        assertEquals(0.022f, clear.baseColorG, 1e-5f)
        assertEquals(0.026f, clear.baseColorB, 1e-5f)
        assertEquals(0.10f, clear.alpha, 1e-5f)
        assertEquals(0.0f, clear.metallic, 1e-5f)
        assertTrue("CLEAR roughness must be in 0.04..0.05", clear.roughness in 0.04f..0.05f)
        assertTrue("CLEAR reflectance must be in 0.30..0.35", clear.reflectance in 0.30f..0.35f)
        assertFalse("CLEAR glass must be single-sided to avoid double-blending thin box panes", clear.doubleSided)
        assertFalse("CLEAR glass must disable depthWrite", clear.depthWrite)
        assertEquals(0.10f, clear.singlePaneEffectiveAlpha, 1e-5f)
        assertEquals(0.19f, clear.twoPaneEffectiveAlpha, 1e-5f)

        val light = TrainGlassMode.LIGHT.spec
        assertEquals("FADE", light.blendingModeName)
        assertFalse(light.doubleSided)
        assertFalse(light.depthWrite)
        assertTrue(light.alpha > clear.alpha && light.alpha < TrainGlassMode.CURRENT.spec.alpha)
        assertEquals(0.16f, light.singlePaneEffectiveAlpha, 1e-5f)
        assertEquals(0.2944f, light.twoPaneEffectiveAlpha, 1e-4f)

        val current = TrainGlassMode.CURRENT.spec
        assertEquals("FADE", current.blendingModeName)
        assertEquals(0.28f, current.alpha, 1e-5f)
        assertTrue(current.doubleSided)
        assertFalse(current.depthWrite)
        assertEquals(0.4816f, current.singlePaneEffectiveAlpha, 1e-4f)
        assertEquals(0.731264f, current.twoPaneEffectiveAlpha, 1e-4f)

        assertEquals(TrainGlassMode.LIGHT, TrainGlassMode.CLEAR.next())
        assertEquals(TrainGlassMode.CURRENT, TrainGlassMode.LIGHT.next())
        assertEquals(TrainGlassMode.CLEAR, TrainGlassMode.CURRENT.next())
    }
}
