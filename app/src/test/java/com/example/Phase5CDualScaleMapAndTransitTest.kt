package com.example

import com.example.game.DualScaleMapModel
import com.example.game.TransitEligibility
import com.example.world.ChunkCoord
import com.example.world.blueprint.LandmarkCatalog
import com.example.world.blueprint.RouteGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5CDualScaleMapAndTransitTest {

    @Test
    fun dualScaleMapUsesAuthoritativeA1ToH8GridAll21LandmarksAndRealRoutes() {
        val discovered = setOf(ChunkCoord(0, 0), ChunkCoord(1, 0), ChunkCoord(0, -1))
        val snap = DualScaleMapModel.buildSnapshot(
            playerWorldX = 1.2,
            playerWorldZ = 3.9,
            playerYawRad = 0f,
            discoveredChunks = discovered,
            loadedDoors = emptyList(),
            lockedDoorStates = emptyMap(),
            highlightedRouteId = "R_MAIN_N"
        )

        assertEquals(64, snap.sectors.size)
        assertEquals("A1", snap.sectors.first().sheetId)
        assertEquals("H8", snap.sectors.last().sheetId)
        assertEquals(LandmarkCatalog.landmarks.size, snap.landmarks.size)
        assertEquals(21, snap.landmarks.size)
        assertEquals(RouteGraph.routes.size, snap.routes.size)
        assertEquals("CENTRAL_METRO_CORE", snap.currentRegionId)
        assertEquals(1, snap.routes.count { it.highlighted && it.routeId == "R_MAIN_N" })
        assertTrue(snap.verticalLinks.isNotEmpty())
        assertTrue(snap.landmarks.first { it.id == "CENTRAL_METRO_STATION" }.isDiscovered)
    }

    @Test
    fun transitSelectorMarksCurrentAvailableLockedDisconnectedMidTransitAndDuplicate() {
        val nominal = DualScaleMapModel.buildTransitDestinations(
            currentStationId = "CENTRAL_METRO_STATION",
            isTransitActive = false
        )
        assertEquals(RouteGraph.majorStations.size, nominal.size)
        assertEquals(6, nominal.size)

        val current = nominal.first { it.stationId == "CENTRAL_METRO_STATION" }
        assertEquals(TransitEligibility.CURRENT, current.eligibility)
        assertFalse(current.canDepart)

        val north = nominal.first { it.stationId == "NORTH_JUNCTION" }
        assertEquals(TransitEligibility.AVAILABLE, north.eligibility)
        assertTrue(north.canDepart)
        assertNotNull(north.routeDistanceM)
        assertTrue(north.routeDistanceM!! > 100.0)

        // Locked station rejected
        assertEquals(
            TransitEligibility.LOCKED,
            DualScaleMapModel.evaluateSelection(
                targetStationId = "BUNKER_GATE",
                currentStationId = "CENTRAL_METRO_STATION",
                isTransitActive = false,
                lockedStationIds = setOf("BUNKER_GATE")
            )
        )

        // Disconnected station rejected when all feeding METRO_MAIN routes are blocked
        assertEquals(
            TransitEligibility.DISCONNECTED,
            DualScaleMapModel.evaluateSelection(
                targetStationId = "BURIED_CITY_PLAZA",
                currentStationId = "CENTRAL_METRO_STATION",
                isTransitActive = false,
                blockedRouteIds = setOf("R_MAIN_SW_LOOP", "R_MAIN_CITY_BNK")
            )
        )

        // Mid-transit rejected
        assertEquals(
            TransitEligibility.MID_TRANSIT,
            DualScaleMapModel.evaluateSelection(
                targetStationId = "NORTH_JUNCTION",
                currentStationId = "CENTRAL_METRO_STATION",
                isTransitActive = true
            )
        )

        // Duplicate tap / in-flight rejected
        assertEquals(
            TransitEligibility.DUPLICATE_REJECTED,
            DualScaleMapModel.evaluateSelection(
                targetStationId = "NORTH_JUNCTION",
                currentStationId = "CENTRAL_METRO_STATION",
                isTransitActive = false,
                inFlightRequest = true
            )
        )

        // Unknown station rejected
        assertEquals(
            TransitEligibility.DISCONNECTED,
            DualScaleMapModel.evaluateSelection(
                targetStationId = "NONEXISTENT_STATION",
                currentStationId = "CENTRAL_METRO_STATION",
                isTransitActive = false
            )
        )
    }
}
