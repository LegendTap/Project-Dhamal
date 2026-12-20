package com.example

import com.example.world.TransitController
import com.example.world.TransitFailureReason
import com.example.world.TransitRequest
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.VerticalConnection
import com.example.world.blueprint.VerticalLinkKind
import com.example.world.blueprint.VerticalLinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies destination-specific vertical connection resolution (UNI 5v corrective pass item 1).
 */
class VerticalRouteIntegrityTest {

    @Test
    fun testT1ToT2ReservoirTerminalResolvesReservoirStairsOnly() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        val res = ctrl.resolveVerticalConnection(
            TransitRequest(destinationStationId = "RESERVOIR_TERMINAL", targetTier = RenderTier.T2)
        )
        assertEquals(TransitFailureReason.NONE, res.failureReason)
        assertEquals("VL_RESERVOIR_STAIRS", res.connection?.id)
        val path1 = res.routePath
        assertNotNull(path1)
        assertTrue(path1!!.contains("RESERVOIR_COMPLEX"))
        assertTrue(path1.contains("RESERVOIR_T2"))
    }

    @Test
    fun testT1ToT2BuriedCityPlazaResolvesCitadelRampsOnly() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        val res = ctrl.resolveVerticalConnection(
            TransitRequest(destinationStationId = "BURIED_CITY_PLAZA", targetTier = RenderTier.T2)
        )
        assertEquals(TransitFailureReason.NONE, res.failureReason)
        assertEquals("VL_CITADEL_RAMPS", res.connection?.id)
        val path2 = res.routePath
        assertNotNull(path2)
        assertTrue(path2!!.contains("UNDERGROUND_CITADEL"))
        assertTrue(path2.contains("UNDERGROUND_CITADEL_T2"))
    }

    @Test
    fun testMismatchedDestinationAndConnectionIdRejected() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        // BURIED_CITY_PLAZA cannot claim VL_RESERVOIR_STAIRS
        val res1 = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "BURIED_CITY_PLAZA",
                targetTier = RenderTier.T2,
                verticalConnectionId = "VL_RESERVOIR_STAIRS"
            )
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, res1.failureReason)

        // RESERVOIR_TERMINAL cannot claim VL_CITADEL_RAMPS
        val res2 = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "RESERVOIR_TERMINAL",
                targetTier = RenderTier.T2,
                verticalConnectionId = "VL_CITADEL_RAMPS"
            )
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, res2.failureReason)
    }

    @Test
    fun testMismatchedDestinationNodeIdAndConnectionRejected() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        val res = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "RESERVOIR_TERMINAL",
                targetTier = RenderTier.T2,
                destinationNodeId = "UNDERGROUND_CITADEL_T2",
                verticalConnectionId = "VL_RESERVOIR_STAIRS"
            )
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, res.failureReason)

        // Also wrong tier on destinationNodeId
        val resTier = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "RESERVOIR_TERMINAL",
                targetTier = RenderTier.T2,
                destinationNodeId = "TRANSIT_SPIRE_T4"
            )
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, resTier.failureReason)
    }

    @Test
    fun testCollapsedConnectionRejectedExplicitly() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        val res = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "CENTRAL_METRO_STATION",
                targetTier = RenderTier.T2,
                verticalConnectionId = "VL_STAGE2_COLLAPSED_STUB"
            )
        )
        assertEquals(TransitFailureReason.CONNECTION_COLLAPSED, res.failureReason)
    }

    @Test
    fun testUnpoweredIntendedConnectionRejectedAndEmergencyPolicyHonored() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        // Flood BUS_CITY_CORE -> VL_CITADEL_RAMPS rejected even though BUS_FLOOD_NORTH is powered!
        val floodedCity = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "BURIED_CITY_PLAZA",
                targetTier = RenderTier.T2,
                verticalConnectionId = "VL_CITADEL_RAMPS",
                floodedBuses = setOf("BUS_CITY_CORE")
            )
        )
        assertEquals(TransitFailureReason.ELEVATOR_POWER_LOSS, floodedCity.failureReason)
        assertEquals("VL_CITADEL_RAMPS", floodedCity.connection?.id)

        // Same scenario MUST NOT leak failure onto RESERVOIR_TERMINAL (different bus!)
        val reservoirOk = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "RESERVOIR_TERMINAL",
                targetTier = RenderTier.T2,
                floodedBuses = setOf("BUS_CITY_CORE")
            )
        )
        assertEquals(TransitFailureReason.NONE, reservoirOk.failureReason)
        assertEquals("VL_RESERVOIR_STAIRS", reservoirOk.connection?.id)

        // Emergency operation policy strictly gates EMERGENCY bus states
        val noEmergency = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "BURIED_CITY_PLAZA",
                targetTier = RenderTier.T2,
                offlineBuses = setOf("BUS_CITY_CORE"),
                allowEmergencyOperation = false
            )
        )
        assertEquals(TransitFailureReason.ELEVATOR_POWER_LOSS, noEmergency.failureReason)

        val withEmergency = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "BURIED_CITY_PLAZA",
                targetTier = RenderTier.T2,
                offlineBuses = setOf("BUS_CITY_CORE"),
                allowEmergencyOperation = true
            )
        )
        assertEquals(TransitFailureReason.NONE, withEmergency.failureReason)
    }

    @Test
    fun testAmbiguousSameStationTierPairRejectedUnlessExplicitlySelected() {
        val base = StratumSystem.verticalConnections
        val duplicateAtReservoir = VerticalConnection(
            id = "VL_RESERVOIR_ALT",
            kind = VerticalLinkKind.FREIGHT_ELEVATOR,
            fromNode = "RESERVOIR_COMPLEX",
            toNode = "RESERVOIR_T2",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T2,
            fromDepthM = 320,
            toDepthM = 720,
            entryPadCx = 15,
            entryPadCz = -22,
            exitPadCx = 16,
            exitPadCz = -22,
            powerBus = "BUS_FLOOD_DAM",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = false
        )
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            verticalConnectionsProvider = { base + duplicateAtReservoir }
        )

        // Without disambiguation, two equally valid T1->T2 connections at RESERVOIR_TERMINAL are rejected
        val ambiguous = ctrl.resolveVerticalConnection(
            TransitRequest(destinationStationId = "RESERVOIR_TERMINAL", targetTier = RenderTier.T2)
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, ambiguous.failureReason)

        // With explicit verticalConnectionId, deterministic selection succeeds
        val explicitAlt = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "RESERVOIR_TERMINAL",
                targetTier = RenderTier.T2,
                verticalConnectionId = "VL_RESERVOIR_ALT"
            )
        )
        assertEquals(TransitFailureReason.NONE, explicitAlt.failureReason)
        assertEquals("VL_RESERVOIR_ALT", explicitAlt.connection?.id)
    }

    @Test
    fun testRepeatedCallsDeterministicAndSameTierRejectsVerticalLink() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)
        val req = TransitRequest(destinationStationId = "NORTH_JUNCTION", targetTier = RenderTier.T3)
        val first = ctrl.resolveVerticalConnection(req)
        repeat(20) {
            val next = ctrl.resolveVerticalConnection(req)
            assertEquals(first.failureReason, next.failureReason)
            assertEquals(first.connection?.id, next.connection?.id)
            assertEquals(first.routePath, next.routePath)
        }
        assertEquals("VL_VENT_STAIRS", first.connection?.id)

        // Same-tier request must reject attaching an active vertical connection
        val wrongSameTier = ctrl.resolveVerticalConnection(
            TransitRequest(
                destinationStationId = "NORTH_JUNCTION",
                targetTier = RenderTier.T1,
                verticalConnectionId = "VL_VENT_STAIRS"
            )
        )
        assertEquals(TransitFailureReason.ROUTE_CONNECTION_MISMATCH, wrongSameTier.failureReason)
    }
}
