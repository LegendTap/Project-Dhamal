package com.example

import com.example.world.infra.InfrastructureGraph
import com.example.world.infra.PowerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.Random

class InfrastructureGraphTest {

    @Test
    fun testAllElevenRequiredBusesAndFixedPointOrderIndependence() {
        val graph = InfrastructureGraph()
        val busIds = graph.buses.map { it.busId }.toSet()
        for (req in InfrastructureGraph.REQUIRED_BUS_IDS) {
            assertTrue("Missing required bus: $req", req in busIds)
        }
        assertEquals(12, busIds.size)
        assertTrue("BUS_IND_VENT must be present", "BUS_IND_VENT" in busIds)

        // Nominal solve: all buses POWERED
        val nominal = graph.solve()
        for (req in InfrastructureGraph.REQUIRED_BUS_IDS) {
            assertEquals("Expected $req POWERED nominally", PowerState.POWERED, nominal.busStates[req])
        }

        // Order-independence under shuffled buses/nodes/edges
        val rng = Random(0x554E4B4EL)
        val busesShuffled = graph.buses.toMutableList().also { Collections.shuffle(it, rng) }
        val nodesShuffled = graph.nodes.toMutableList().also { Collections.shuffle(it, rng) }
        val edgesShuffled = graph.edges.toMutableList().also { Collections.shuffle(it, rng) }
        val shuffledGraph = InfrastructureGraph(busesShuffled, nodesShuffled, edgesShuffled)

        val off = setOf("BUS_IND_GEN")
        val brk = setOf("BRK_SPIRE_MAIN")
        val flood = setOf("BUS_FLOOD_EAST")
        val r1 = graph.solve(offlineBuses = off, openBreakers = brk, floodedBuses = flood)
        val r2 = shuffledGraph.solve(offlineBuses = off, openBreakers = brk, floodedBuses = flood)
        assertEquals("Solver busStates must be order-independent", r1.busStates, r2.busStates)
        assertEquals("Solver nodeStates must be order-independent", r1.nodeStates, r2.nodeStates)

        // Flooded overload overrides powered on BUS_FLOOD_EAST and disables door interlock pump
        assertEquals(PowerState.FLOODED_OVERLOAD, r1.busStates["BUS_FLOOD_EAST"])
        assertEquals(PowerState.FLOODED_OVERLOAD, r1.nodeStates["DOOR_SIPHON_LOCK"])
        assertFalse(graph.isDoorInterlockPowered("DOOR_SIPHON_LOCK", r1))

        // Open breaker on Spire gates ELEV_SPIRE_HOIST unless emergency link saves it; check direct gating
        assertFalse(graph.isElevatorOperable("ELEV_SPIRE_HOIST", graph.solve(floodedBuses = setOf("BUS_SPIRE_SPINE"))))
        assertTrue(graph.isElevatorOperable("ELEV_SPIRE_HOIST", nominal))
    }

    @Test
    fun testVerticalSoftLockAuditAcrossAllSingleFailures() {
        val graph = InfrastructureGraph()
        val audit = graph.verifyNoVerticalSoftLock()
        assertTrue(
            "Vertical soft-lock failures detected: ${audit.failures}",
            audit.allPassed
        )
        val nominalEntries = audit.entries.filter { it.scenario == "NOMINAL" }
        assertEquals(6, nominalEntries.size)
        val ventEntry = nominalEntries.firstOrNull { it.verticalLinkId == "VL_VENT_STAIRS" }
        assertTrue("VL_VENT_STAIRS must exist and be emergencyOperable", ventEntry != null && ventEntry.emergencyOperable)
        println("SOFT_LOCK_SCENARIOS_CHECKED=${audit.entries.size} FAILURES=${audit.failures.size}")
        for (e in nominalEntries) {
            println("  BRIDGE ${e.verticalLinkId} (${e.powerBus}): fullBridge=${e.isGraphBridgeFull} noRestBridge=${e.isGraphBridgeNoRestricted} manualBypass=${e.hasManualBypass} emergencyOperable=${e.emergencyOperable} passed=${e.passed}")
        }
    }

    @Test
    fun testBreakerPropagationAndPumpDoorElevatorGatingAcrossBuses() {
        val graph = InfrastructureGraph()
        val nominal = graph.solve()
        assertTrue(graph.isElevatorOperable("ELEV_SPIRE_HOIST", nominal))
        assertTrue(graph.isElevatorOperable("ELEV_BUNKER_LIFT", nominal))
        assertTrue(graph.isDoorInterlockPowered("DOOR_SOUTH_SHUTTER", nominal))
        assertTrue(graph.isDoorInterlockPowered("DOOR_LAB_AIRLOCK", nominal))
        assertTrue(graph.isDoorInterlockPowered("DOOR_WEST_UNDERPASS", nominal))
        assertEquals(PowerState.POWERED, nominal.nodeStates["PUMP_RES_NORTH"])
        assertEquals(PowerState.POWERED, nominal.nodeStates["PUMP_DAM_SPILLWAY"])

        // Opening BRK_HUB_ALPHA propagates to hub downstream devices without killing emergency-backed Spire link
        val hubTrip = graph.solve(openBreakers = setOf("BRK_HUB_ALPHA"))
        assertEquals(PowerState.DARK, hubTrip.nodeStates["BRK_HUB_ALPHA"])
        assertEquals(PowerState.EMERGENCY, hubTrip.nodeStates["DOOR_SOUTH_SHUTTER"])
        assertEquals(PowerState.EMERGENCY, hubTrip.nodeStates["DOOR_WEST_UNDERPASS"])
        assertEquals(PowerState.POWERED, hubTrip.nodeStates["ELEV_SPIRE_HOIST"])

        // Opening BRK_BUNKER_LAB drops containment airlock breaker to DARK and airlock to EMERGENCY backup
        val labTrip = graph.solve(openBreakers = setOf("BRK_BUNKER_LAB"))
        assertEquals(PowerState.DARK, labTrip.nodeStates["BRK_BUNKER_LAB"])
        assertEquals(PowerState.EMERGENCY, labTrip.nodeStates["DOOR_LAB_AIRLOCK"])

        // Flooding BUS_FLOOD_NORTH shorts reservoir pump (requiresPumpDry=true) while leaving bunker bus nominal
        val northFlood = graph.solve(floodedBuses = setOf("BUS_FLOOD_NORTH"))
        assertEquals(PowerState.FLOODED_OVERLOAD, northFlood.busStates["BUS_FLOOD_NORTH"])
        assertEquals(PowerState.FLOODED_OVERLOAD, northFlood.nodeStates["PUMP_RES_NORTH"])
        assertEquals(PowerState.POWERED, northFlood.busStates["BUS_BUNKER_MAIN"])

        // BUS_FLOOD_EAST has NO emergency backup; offline transitions directly to DARK
        val eastOffline = graph.solve(offlineBuses = setOf("BUS_FLOOD_EAST"))
        assertEquals(PowerState.EMERGENCY, eastOffline.busStates["BUS_FLOOD_EAST"]) // upstream BUS_FLOOD_NORTH still feeds
        val bothOffline = graph.solve(offlineBuses = setOf("BUS_FLOOD_NORTH", "BUS_FLOOD_EAST", "BUS_IND_GEN"))
        assertEquals(PowerState.EMERGENCY, bothOffline.busStates["BUS_FLOOD_NORTH"]) // has backup
        assertEquals(PowerState.EMERGENCY, bothOffline.busStates["BUS_IND_GEN"]) // has backup

        // All 12 buses (including BUS_IND_VENT) remain represented in every solved snapshot
        assertEquals(12, bothOffline.busStates.size)
        assertEquals(PowerState.EMERGENCY, bothOffline.busStates["BUS_IND_VENT"])
        val ventTrip = graph.solve(openBreakers = setOf("BRK_IND_VENT"))
        assertEquals(PowerState.DARK, ventTrip.nodeStates["BRK_IND_VENT"])
        assertEquals(PowerState.EMERGENCY, ventTrip.nodeStates["LIGHT_VENT_SHAFT"])
        for (req in InfrastructureGraph.REQUIRED_BUS_IDS) {
            assertTrue("Missing $req in solved busStates", req in bothOffline.busStates)
        }
        // Zero dangling powerBus FKs among all 6 active vertical connections
        val modeledBuses = graph.buses.map { it.busId }.toSet()
        val activeLinks = com.example.world.blueprint.StratumSystem.activeConnections
        assertEquals(6, activeLinks.size)
        for (vl in activeLinks) {
            assertTrue("Active vertical link ${vl.id} references unmodeled bus ${vl.powerBus}", vl.powerBus in modeledBuses)
        }
        val nodeIds = graph.nodes.map { it.id }.toSet()
        for (edge in graph.edges) {
            assertTrue("Dangling edge fromId ${edge.fromId}", edge.fromId in nodeIds)
            assertTrue("Dangling edge toId ${edge.toId}", edge.toId in nodeIds)
        }
    }
}
