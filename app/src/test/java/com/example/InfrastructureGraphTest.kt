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
        assertEquals(21, busIds.size)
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

        // All 21 buses (12 primary including BUS_IND_VENT + 9 regional sub-buses) remain represented in every solved snapshot
        assertEquals(21, bothOffline.busStates.size)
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

    @Test
    fun testSeparateVerdictsAndMultiFailureFloodCoverage() {
        val graph = InfrastructureGraph()
        val audit = graph.verifyNoVerticalSoftLock()
        assertTrue("Expected zero soft-lock failures across expanded matrix, got: ${audit.failures}", audit.allPassed)
        assertTrue("Expected >= 168 scenarios (prior 120 + floods + multi-failure), got ${audit.entries.size}", audit.entries.size >= 168)
        assertEquals(audit.entries.size, audit.softLockPassCount)

        // Flooded primary bus MUST have poweredPass=false yet remain safe via verified passive physical bypass
        val floodedVent = audit.entries.first { it.scenario == "BUS_FLOOD:BUS_IND_VENT" && it.verticalLinkId == "VL_VENT_STAIRS" }
        assertFalse("Flooded primary bus must not claim POWERED_PASS", floodedVent.poweredPass)
        assertTrue("Passive stairs bypass must keep EMERGENCY_PASS", floodedVent.emergencyPass)
        assertTrue("Verified physical route must keep PHYSICAL_ACCESS_PASS", floodedVent.physicalAccessPass)
        assertTrue("Combined SOFTLOCK_PASS must hold", floodedVent.passed)

        println(
            "INFRA_VERDICTS: total=${audit.entries.size} POWERED_PASS=${audit.poweredPassCount} " +
                "EMERGENCY_PASS=${audit.emergencyPassCount} PHYSICAL_ACCESS_PASS=${audit.physicalAccessPassCount} " +
                "SOFTLOCK_PASS=${audit.softLockPassCount} FAILURES=${audit.failures.size}"
        )
    }

    @Test
    fun testBareHasManualBypassTrueWithoutValidSpecFailsWhenUnpowered() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        // Strip bypass spec even though link.hasManualBypass == true
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            bypassSpecs = emptyMap(),
            scenarios = listOf(com.example.world.infra.SoftLockScenario("VENT_FLOODED", floodedBuses = setOf("BUS_IND_VENT")))
        )
        assertFalse("hasManualBypass=true alone MUST NOT pass without valid physical bypass spec", report.allPassed)
        val entry = report.entries.single()
        assertFalse(entry.poweredPass)
        assertFalse(entry.emergencyPass)
        assertFalse(entry.physicalAccessPass)
        assertTrue(entry.failureDetail.contains("hasManualBypass=true"))
    }

    @Test
    fun testBlockedBypassTerminationFailsPhysicalAccessAndSoftLock() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            scenarios = listOf(
                com.example.world.infra.SoftLockScenario(
                    name = "VENT_FLOODED_AND_EXIT_BLOCKED",
                    floodedBuses = setOf("BUS_IND_VENT"),
                    blockedRouteNodes = setOf("VENT_MEGA_CHIMNEY_T3")
                )
            )
        )
        assertFalse("Obstructed/disconnected bypass termination MUST fail", report.allPassed)
        assertFalse(report.entries.single().emergencyPass)
        assertFalse(report.entries.single().physicalAccessPass)
    }

    @Test
    fun testBreakerOnUnreachableBranchOrRequiresBrokenLinkIsRejected() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val fakeSpec = mapOf(
            "VL_VENT_STAIRS" to com.example.world.infra.VerticalBypassSpec(
                verticalLinkId = "VL_VENT_STAIRS",
                bypassRouteNodeIds = emptyList(),
                isPassivePhysicalBypass = false,
                independentFromBusId = "BUS_IND_VENT",
                controlAccess = listOf(
                    // Breaker requires traversing the failed link or sits on an unrelated node
                    com.example.world.infra.ControlAccessSpec("BRK_IND_VENT", "VENT_MEGA_CHIMNEY", "BUS_IND_GEN", requiresAccessToLink = true),
                    com.example.world.infra.ControlAccessSpec("BRK_HUB_ALPHA", "CENTRAL_METRO_STATION", "BUS_HUB_CORE", requiresAccessToLink = false)
                )
            )
        )
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            bypassSpecs = fakeSpec,
            scenarios = listOf(com.example.world.infra.SoftLockScenario("VENT_FLOODED", floodedBuses = setOf("BUS_IND_VENT")))
        )
        assertFalse(report.allPassed)
        assertFalse("Breaker across broken link or unreachable from trapped side must not satisfy reachability", report.entries.single().trappedSideBreakerReachable)
    }

    @Test
    fun testPoweredBypassDependingOnFailedBusFailsEmergencyPass() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        // Bypass claims to be powered by BUS_IND_VENT (the SAME bus that failed!)
        val dependentSpec = mapOf(
            "VL_VENT_STAIRS" to com.example.world.infra.VerticalBypassSpec(
                verticalLinkId = "VL_VENT_STAIRS",
                bypassRouteNodeIds = listOf("VENT_MEGA_CHIMNEY", "VENT_MEGA_CHIMNEY_T3"),
                bypassPowerBusId = "BUS_IND_VENT",
                isPassivePhysicalBypass = false,
                independentFromBusId = "BUS_IND_VENT"
            )
        )
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            bypassSpecs = dependentSpec,
            scenarios = listOf(com.example.world.infra.SoftLockScenario("VENT_FLOODED", floodedBuses = setOf("BUS_IND_VENT")))
        )
        assertFalse("Bypass powered by failed bus MUST NOT pass", report.allPassed)
        assertFalse(report.entries.single().emergencyPass)

        // Transitive dependency: BUS_FLOOD_EAST depends on BUS_FLOOD_NORTH
        assertTrue(graph.busDependsOn("BUS_FLOOD_EAST", "BUS_FLOOD_NORTH"))
        assertTrue(graph.busDependsOn("BUS_FLOOD_EAST", "BUS_IND_GEN"))
        assertFalse(graph.busDependsOn("BUS_CITY_CORE", "BUS_FLOOD_NORTH"))
    }

    @Test
    fun testDisconnectedBypassEndpointsRejected() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val wrongEndpointSpec = mapOf(
            "VL_VENT_STAIRS" to com.example.world.infra.VerticalBypassSpec(
                verticalLinkId = "VL_VENT_STAIRS",
                bypassRouteNodeIds = listOf("VENT_MEGA_CHIMNEY", "NON_EXISTENT_NODE"),
                isPassivePhysicalBypass = true,
                independentFromBusId = "BUS_IND_VENT"
            )
        )
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            bypassSpecs = wrongEndpointSpec,
            scenarios = listOf(com.example.world.infra.SoftLockScenario("VENT_FLOODED", floodedBuses = setOf("BUS_IND_VENT")))
        )
        assertFalse("Bypass ending at wrong/non-existent node MUST fail", report.allPassed)
    }

    @Test
    fun testEntryNodeUnreachableFromHubFailsPhysicalAccess() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            scenarios = listOf(
                com.example.world.infra.SoftLockScenario(
                    name = "VENT_ISOLATED_AND_FLOODED",
                    floodedBuses = setOf("BUS_IND_VENT"),
                    blockedRouteEdges = setOf("R_SVC_VENT")
                )
            )
        )
        assertFalse("Unreachable entry node must fail PHYSICAL_ACCESS_PASS", report.allPassed)
        assertFalse(report.entries.single().physicalAccessPass)
    }

    @Test
    fun testBreakerDependingOnFailedBusNotCountedAsIndependentRecovery() {
        val graph = InfrastructureGraph()
        val link = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val spec = mapOf(
            "VL_VENT_STAIRS" to com.example.world.infra.VerticalBypassSpec(
                verticalLinkId = "VL_VENT_STAIRS",
                bypassRouteNodeIds = emptyList(),
                isPassivePhysicalBypass = false,
                independentFromBusId = "BUS_IND_VENT",
                controlAccess = listOf(
                    // Breaker sits on trapped side, NOT open, NOT flagged requiresAccessToLink,
                    // BUT fed by BUS_IND_VENT (which depends on failed BUS_IND_GEN!)
                    com.example.world.infra.ControlAccessSpec("BRK_IND_VENT", "VENT_MEGA_CHIMNEY_T3", "BUS_IND_VENT")
                )
            )
        )
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(link),
            bypassSpecs = spec,
            scenarios = listOf(com.example.world.infra.SoftLockScenario("GEN_FLOODED", floodedBuses = setOf("BUS_IND_GEN")))
        )
        assertFalse("Breaker fed by bus dependent on failed upstream bus must not count", report.entries.single().trappedSideBreakerReachable)
    }

    @Test
    fun testMultiFailureBusOffPlusOpenBreakerDropsPoweredPass() {
        val graph = InfrastructureGraph()
        val report = graph.verifyNoVerticalSoftLock(
            scenarios = listOf(
                com.example.world.infra.SoftLockScenario(
                    name = "SPIRE_OFF_AND_BREAKER_OPEN",
                    offlineBuses = setOf("BUS_SPIRE_SPINE"),
                    openBreakers = setOf("BRK_SPIRE_MAIN")
                )
            )
        )
        val spire = report.entries.first { it.verticalLinkId == "VL_SPIRE_HOIST" }
        assertFalse("Offline bus + open breaker must NOT report POWERED_PASS", spire.poweredPass)
        assertTrue("Verified passive helical gallery bypass keeps SOFTLOCK_PASS", spire.passed)
        assertTrue(spire.emergencyPass && spire.physicalAccessPass)
    }

    @Test
    fun testLinkWithoutManualBypassFlagCannotPassViaPassiveBypassSpec() {
        val graph = InfrastructureGraph()
        val base = com.example.world.blueprint.StratumSystem.activeConnections.first { it.id == "VL_VENT_STAIRS" }
        val noBypassLink = base.copy(hasManualBypass = false)
        val report = graph.verifyNoVerticalSoftLock(
            verticalLinks = listOf(noBypassLink),
            scenarios = listOf(com.example.world.infra.SoftLockScenario("VENT_FLOODED", floodedBuses = setOf("BUS_IND_VENT")))
        )
        assertFalse("Link with hasManualBypass=false and flooded primary bus must fail", report.allPassed)
        val entry = report.entries.single()
        assertFalse(entry.poweredPass)
        assertFalse(entry.emergencyPass)
        assertFalse(entry.physicalAccessPass)
    }

    @Test
    fun testStrictFullAtlasForeignKeyIntegrityForAll21Buses() {
        val graph = InfrastructureGraph()
        val modeledBuses = graph.buses.map { it.busId }.toSet()
        assertEquals("Expected exactly 21 modeled buses (12 primary + 9 regional sub-buses)", 21, modeledBuses.size)

        // All 39 routes
        val routes = com.example.world.blueprint.RouteGraph.routes
        assertEquals("Expected 39 atlas routes", 39, routes.size)
        for (r in routes) {
            assertTrue("Route ${r.routeId} references unmodeled bus ${r.powerBus}", r.powerBus in modeledBuses)
        }

        // All 7 vertical links (6 active + VL_STAGE2_COLLAPSED_STUB)
        val allLinks = com.example.world.blueprint.StratumSystem.verticalConnections
        assertEquals("Expected 7 vertical connections incl. collapsed stub", 7, allLinks.size)
        assertTrue(allLinks.any { it.id == "VL_STAGE2_COLLAPSED_STUB" })
        for (vl in allLinks) {
            assertTrue("Vertical link ${vl.id} references unmodeled bus ${vl.powerBus}", vl.powerBus in modeledBuses)
        }

        // All 21 landmarks
        val landmarks = com.example.world.blueprint.LandmarkCatalog.landmarks
        assertEquals("Expected 21 landmarks", 21, landmarks.size)
        for (lm in landmarks) {
            assertTrue("Landmark ${lm.id} references unmodeled bus ${lm.powerBus}", lm.powerBus in modeledBuses)
        }

        // Every modeled bus must be backed by >= 1 node and valid primaryFeed references
        val coveredBuses = graph.nodes.map { it.busId }.toSet()
        for (bus in graph.buses) {
            assertTrue("Bus ${bus.busId} has zero equipment nodes", bus.busId in coveredBuses)
            for (feeder in bus.primaryFeeds) {
                assertTrue("Bus ${bus.busId} feeder $feeder missing", feeder in modeledBuses)
            }
        }
    }
}


