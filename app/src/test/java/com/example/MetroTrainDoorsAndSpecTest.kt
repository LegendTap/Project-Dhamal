package com.example

import com.example.world.MetroTrainGeometrySpec
import com.example.world.StationGeometryLayout
import com.example.world.render.MetroTrainDoorLayout
import com.example.world.render.MetroTrainGangwayLayout
import com.example.world.render.TrackCaveDetailBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Binary-level verification of `models/metro_train.glb` runtime door split, pocket clearance,
 * inter-car gangway bridge, lead -Z cab partition opening, shadow split, emissive clamps,
 * and pit-drop clearances.
 */
class MetroTrainDoorsAndSpecTest {

    private val glbBytes: ByteArray by lazy {
        val file = File("src/main/assets/${MetroTrainGeometrySpec.ASSET_PATH}")
        assertTrue("Missing ${file.path}", file.isFile)
        file.readBytes()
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
    fun testSideDoorsSplitInto32LeavesWithExactTrianglesAndClearPocketSlide() {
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
    }

    @Test
    fun testFilteredEndDoorsOpenGangwayAndLeadCabWhilePreservingRearAndOuterEnds() {
        val filtered = MetroTrainDoorLayout.extractFilteredEndDoors(glbBytes, stripCabNegPartition = true)
        assertNotNull(filtered)
        filtered!!
        assertEquals(MetroTrainDoorLayout.EXPECTED_KEPT_END_DOORS_TRIS, filtered.triangleCount)
        assertEquals(8_992, filtered.strippedGangwayTris)
        assertEquals(4_224, filtered.strippedCabNegTris)
        assertEquals(8_992, filtered.keptOuterEndTris)
        assertEquals(4_224, filtered.keptCabPosTris)
        assertEquals(
            MetroTrainDoorLayout.EXPECTED_END_DOORS_TOTAL_TRIS,
            filtered.triangleCount + filtered.strippedGangwayTris + filtered.strippedCabNegTris
        )

        val keepCabNeg = MetroTrainDoorLayout.extractFilteredEndDoors(glbBytes, stripCabNegPartition = false)!!
        assertEquals(0, keepCabNeg.strippedCabNegTris)
        assertEquals(13_216 + 4_224, keepCabNeg.triangleCount)
    }

    @Test
    fun testGangwayBridgeSpansGapFlushAtWorldZeroAndAisleFitsPlayer() {
        val spec = MetroTrainGangwayLayout.buildGangwaySpec()
        assertEquals(MetroTrainGeometrySpec.FLOOR_OFFSET_Y.toFloat(), spec.floorTopLocalY, 1e-4f)
        assertEquals(0.0, MetroTrainGeometrySpec.ORIGIN_Y + spec.floorTopLocalY, 1e-4)
        assertTrue("Gangway floor must cover -0.8619..+0.8619", spec.floorZMin <= -0.8618f && spec.floorZMax >= 0.8618f)
        assertTrue("Gangway clear width must comfortably exceed player diameter", spec.clearWidthX >= 2.20f)

        val bridge = spec.boxes.first { it.tag == "gangway_floor_bridge" }
        assertTrue(bridge.minZ <= -0.8619 && bridge.maxZ >= 0.8619)
        assertEquals(0.0, MetroTrainGeometrySpec.ORIGIN_Y + bridge.maxY, 1e-4)

        val aisleWidth = MetroTrainGeometrySpec.AISLE_HALF_WIDTH_X * 2.0
        assertTrue("Center aisle ($aisleWidth m) must exceed 0.48 m player diameter", aisleWidth >= 1.0)
    }

    @Test
    fun testShadowSplitEmissiveClampsPitDropAndCmdReachability() {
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
        assertFalse(MetroTrainGeometrySpec.buildTrainLocalStaticColliders().any { it.tag == "train_cab_neg_closed" })
        assertEquals(8, MetroTrainGeometrySpec.buildTrainDoorColliders().size)
    }
}
