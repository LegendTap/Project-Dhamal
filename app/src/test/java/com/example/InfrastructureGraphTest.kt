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
        assertEquals(11, busIds.size)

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
        println("SOFT_LOCK_SCENARIOS_CHECKED=${audit.entries.size} FAILURES=${audit.failures.size}")
        for (e in nominalEntries) {
            println("  BRIDGE ${e.verticalLinkId}: fullBridge=${e.isGraphBridgeFull} noRestBridge=${e.isGraphBridgeNoRestricted} manualBypass=${e.hasManualBypass}")
        }
    }
}
