package com.example

import com.example.world.TransitController
import com.example.world.blueprint.RegionCatalog
import com.example.world.render.CorridorProfileBuilder
import com.example.world.render.CorridorProfileType
import com.example.world.render.LandmarkGeometryCatalog
import com.example.world.render.RegionBorderBuilder
import com.example.world.render.RegionalTransitionResolver
import com.example.world.render.TrackCaveDetailBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorridorAndCaveGeometryTest {

    @Test
    fun testAllFiveCorridorProfilesEmitValidMeshesAndExactClearances() {
        assertEquals(5, CorridorProfileType.entries.size)
        assertEquals(4.4f, CorridorProfileType.METRO_PASSENGER.clearWidthM, 1e-4f)
        assertEquals(3.6f, CorridorProfileType.METRO_PASSENGER.clearHeightM, 1e-4f)
        assertEquals(5.2f, CorridorProfileType.INDUSTRIAL_SERVICE.clearWidthM, 1e-4f)
        assertEquals(4.6f, CorridorProfileType.INDUSTRIAL_SERVICE.clearHeightM, 1e-4f)

        for (profile in CorridorProfileType.entries) {
            val boxes = CorridorProfileBuilder.buildCorridorBay(profile, 0f, 0f, 0f, 18f, alongZ = true)
            val batched = LandmarkGeometryCatalog.batchByRole(boxes, emptyList(), profile.name)
            assertTrue("Corridor ${profile.name} must emit >= 1 batched mesh", batched.isNotEmpty())
            for (m in batched) {
                val r = LandmarkGeometryCatalog.validateMesh(m)
                assertTrue("Invalid corridor mesh ${m.label}: $r", r.isValid)
            }
            if (profile.hasRailOverlay) {
                assertTrue("Corridor ${profile.name} must emit rails", boxes.any { it.tag.contains("_rail_") })
            }
            if (profile.hasDrainageTrough) {
                assertTrue("Corridor ${profile.name} must emit drainage trough", boxes.any { it.tag.contains("_drain_water") })
            }
        }
    }

    @Test
    fun testRegionalTransitionResolverAndAllSixBorderCollars() {
        RegionalTransitionResolver.clearCache()
        val hub = RegionalTransitionResolver.resolveChunk(0, 0)
        assertEquals("CENTRAL_METRO_CORE", hub.regionId)
        assertTrue("Hub chunk (0,0) must detect east border into adjacent region", hub.isBorderChunk)

        val seenGateTypes = LinkedHashSet<String>()
        for (region in RegionCatalog.regions) {
            seenGateTypes.add(region.borderGateType)
            val edge = com.example.world.render.RegionBorderEdge(
                fromRegionId = "CENTRAL_METRO_CORE",
                toRegionId = region.id,
                dirX = 1, dirZ = 0,
                gateType = region.borderGateType,
                collarWorldX = 100.0, collarWorldZ = 0.0
            )
            val collarBoxes = RegionBorderBuilder.buildBorderCollarBoxes(edge)
            assertTrue("Border gate ${region.borderGateType} must emit collar boxes", collarBoxes.size >= 4)
            for (m in LandmarkGeometryCatalog.batchByRole(collarBoxes, emptyList(), region.borderGateType)) {
                val r = LandmarkGeometryCatalog.validateMesh(m)
                assertTrue("Invalid border collar mesh ${m.label}: $r", r.isValid)
            }
        }
        assertEquals(6, seenGateTypes.size)
    }

    @Test
    fun testTrackCaveWestStripPeakSwayClearanceAndPortals() {
        val details = TrackCaveDetailBuilder.buildTrackCaveDetails()
        val boxByTag = details.boxes.associateBy { it.tag }

        // 1. Reconcile west curb & peak sway against live TransitController constants
        val trainWestPeak = TransitController.TRAIN_ORIGIN_X - TransitController.TRAIN_HALF_WIDTH_X - TransitController.MAX_SWAY_PEAK_X
        assertEquals(TrackCaveDetailBuilder.TRAIN_WEST_PEAK_SWAY_X, trainWestPeak, 0.005)
        assertEquals(TransitController.TRACK_CAVE_WEST_INNER_X, TrackCaveDetailBuilder.WEST_CURB_FACE_X, 1e-4)

        // 2. Service gallery tucked inside [-12.20, -10.60]
        val gallery = boxByTag.getValue("west_service_gallery_deck")
        assertTrue("Service gallery maxX ${gallery.maxX} must stay behind -10.60 curb", gallery.maxX <= TrackCaveDetailBuilder.WEST_CURB_FACE_X)
        assertTrue("Service gallery minX ${gallery.minX} must stay inside -12.20 inner wall", gallery.minX >= -12.22)

        // 3. Siding rails, sleepers, drainage strictly clear of -5.9201 peak sway
        val sidingTags = listOf("siding_rail_west", "siding_rail_east", "west_drainage_strip")
        for (tag in sidingTags) {
            val b = boxByTag.getValue(tag)
            assertTrue("$tag maxX=${b.maxX} must clear peak sway $trainWestPeak", b.maxX < trainWestPeak - 0.50)
        }

        // 4. BAR_SOUTH_SHUTTER & BAR_WEST_UNDERPASS_GATE sockets exist with colliders
        val colliderTags = details.colliders.map { it.tag }.toSet()
        assertTrue("BAR_SOUTH_SHUTTER collider missing", "BAR_SOUTH_SHUTTER" in colliderTags)
        assertTrue("BAR_WEST_UNDERPASS_GATE collider missing", "BAR_WEST_UNDERPASS_GATE" in colliderTags)
        val southShutter = boxByTag.getValue("BAR_SOUTH_SHUTTER")
        assertEquals(20.0, southShutter.cx.toDouble(), 0.05)
        assertEquals(36.0, southShutter.cz.toDouble(), 0.20)
        val westGate = boxByTag.getValue("BAR_WEST_UNDERPASS_GATE")
        assertEquals(-12.12, westGate.cx.toDouble(), 0.05)
        assertTrue("West underpass gate must descend to y=-6.0 socket", westGate.minY <= TrackCaveDetailBuilder.WEST_UNDERPASS_Y + 0.05)

        // 5. All TrackCaveDetail meshes valid
        for (m in LandmarkGeometryCatalog.batchByRole(details.boxes, emptyList(), "track_cave_detail")) {
            val r = LandmarkGeometryCatalog.validateMesh(m)
            assertTrue("Invalid track cave mesh ${m.label}: $r", r.isValid)
        }
    }
}
