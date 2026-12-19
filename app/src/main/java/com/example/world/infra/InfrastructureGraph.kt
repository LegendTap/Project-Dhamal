package com.example.world.infra

import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.VerticalLinkState

/**
 * Deterministic power/hydraulic/interlock infrastructure graph covering all 12 primary buses.
 *
 * Solver Fixed-Point Semantics (order-independent, converges with cycles):
 * 1. State precedence for buses:
 *    - If a bus has an active water breach / unsealed floodgate overload -> FLOODED_OVERLOAD
 *      (takes precedence over POWERED because standing water shorts main traction).
 *    - Else if fed by at least one active POWERED substation through closed breakers -> POWERED.
 *    - Else if fed by an intact emergency backup diesel/battery bank -> EMERGENCY.
 *    - Else -> DARK.
 * 2. Because the transition operator is monotone over {DARK < EMERGENCY < POWERED} with
 *    deterministic flood-overload override, iterating until no node changes always converges
 *    to a unique fixed point independent of node/edge order.
 */
enum class PowerState(val rank: Int) {
    DARK(0),
    EMERGENCY(1),
    POWERED(2),
    FLOODED_OVERLOAD(3)
}

enum class InfraNodeType {
    SUBSTATION,
    BREAKER,
    BLAST_DOOR_INTERLOCK,
    FLOODGATE_PUMP,
    LIGHT_BANK,
    ELEVATOR_DRIVE,
    SIGNAL_ARRAY
}

data class PowerBusDef(
    val busId: String,
    val label: String,
    val hasEmergencyBackup: Boolean,
    val primaryFeeds: List<String> = emptyList()
)

data class InfraNodeDef(
    val id: String,
    val type: InfraNodeType,
    val busId: String,
    val label: String,
    val requiresPumpDry: Boolean = false
)

data class InfraEdgeDef(
    val fromId: String,
    val toId: String,
    val isEmergencyLink: Boolean = false
)

data class InfraSolvedState(
    val busStates: Map<String, PowerState>,
    val nodeStates: Map<String, PowerState>,
    val iterationsToConverge: Int
)

data class VerticalSoftLockEntry(
    val verticalLinkId: String,
    val fromNode: String,
    val toNode: String,
    val powerBus: String,
    val isGraphBridgeFull: Boolean,
    val isGraphBridgeNoRestricted: Boolean,
    val hasManualBypass: Boolean,
    val emergencyOperable: Boolean,
    val trappedSideBreakerReachable: Boolean,
    val passed: Boolean,
    val scenario: String
)

data class SoftLockAuditReport(
    val entries: List<VerticalSoftLockEntry>,
    val failures: List<VerticalSoftLockEntry>
) {
    val allPassed: Boolean get() = failures.isEmpty()
}

class InfrastructureGraph(
    val buses: List<PowerBusDef> = defaultBuses(),
    val nodes: List<InfraNodeDef> = defaultNodes(),
    val edges: List<InfraEdgeDef> = defaultEdges()
) {
    private val nodeById: Map<String, InfraNodeDef> = LinkedHashMap<String, InfraNodeDef>().apply {
        for (n in nodes.sortedBy { it.id }) put(n.id, n)
    }

    /**
     * Order-independent fixed-point power propagation solver.
     */
    fun solve(
        offlineBuses: Set<String> = emptySet(),
        openBreakers: Set<String> = emptySet(),
        floodedBuses: Set<String> = emptySet(),
        emergencyOnlyBuses: Set<String> = emptySet()
    ): InfraSolvedState {
        val sortedBuses = buses.sortedBy { it.busId }
        val sortedNodes = nodes.sortedBy { it.id }
        val sortedEdges = edges.sortedWith(compareBy({ it.fromId }, { it.toId }, { it.isEmergencyLink }))

        val busState = LinkedHashMap<String, PowerState>(sortedBuses.size)
        for (b in sortedBuses) {
            busState[b.busId] = when {
                b.busId in floodedBuses -> PowerState.FLOODED_OVERLOAD
                b.busId in offlineBuses -> if (b.hasEmergencyBackup) PowerState.EMERGENCY else PowerState.DARK
                b.busId in emergencyOnlyBuses -> PowerState.EMERGENCY
                else -> PowerState.POWERED
            }
        }

        // Fixed-point propagation across bus dependencies (handle cycles deterministically)
        var iter = 0
        var changed = true
        while (changed && iter < 32) {
            changed = false
            iter++
            for (b in sortedBuses) {
                if (b.busId in floodedBuses) {
                    if (busState[b.busId] != PowerState.FLOODED_OVERLOAD) {
                        busState[b.busId] = PowerState.FLOODED_OVERLOAD
                        changed = true
                    }
                    continue
                }
                if (b.busId in offlineBuses) {
                    // Check if any non-flooded upstream feeder can hold it on EMERGENCY
                    val hasUpstream = b.primaryFeeds.any { feeder ->
                        val st = busState[feeder]
                        st == PowerState.POWERED || st == PowerState.EMERGENCY
                    }
                    val target = if (b.hasEmergencyBackup || hasUpstream) PowerState.EMERGENCY else PowerState.DARK
                    if (busState[b.busId] != target) {
                        busState[b.busId] = target
                        changed = true
                    }
                    continue
                }
                if (b.primaryFeeds.isNotEmpty() && b.busId !in emergencyOnlyBuses) {
                    val anyPowered = b.primaryFeeds.any { busState[it] == PowerState.POWERED }
                    val anyEmergency = b.primaryFeeds.any { busState[it] == PowerState.EMERGENCY }
                    val anyFlooded = b.primaryFeeds.any { busState[it] == PowerState.FLOODED_OVERLOAD }
                    val next = when {
                        anyPowered -> PowerState.POWERED
                        anyEmergency || b.hasEmergencyBackup -> PowerState.EMERGENCY
                        anyFlooded -> PowerState.FLOODED_OVERLOAD
                        else -> PowerState.DARK
                    }
                    if (busState[b.busId] != next) {
                        busState[b.busId] = next
                        changed = true
                    }
                }
            }
        }

        // Propagate bus states across infra nodes + edges (breakers gate downstream power)
        val nodeState = LinkedHashMap<String, PowerState>(sortedNodes.size)
        for (n in sortedNodes) {
            val base = busState[n.busId] ?: PowerState.DARK
            nodeState[n.id] = when {
                n.type == InfraNodeType.BREAKER && n.id in openBreakers -> PowerState.DARK
                base == PowerState.FLOODED_OVERLOAD && n.requiresPumpDry -> PowerState.FLOODED_OVERLOAD
                base == PowerState.FLOODED_OVERLOAD && n.type == InfraNodeType.ELEVATOR_DRIVE -> PowerState.FLOODED_OVERLOAD
                else -> base
            }
        }

        var nodeChanged = true
        while (nodeChanged && iter < 64) {
            nodeChanged = false
            iter++
            for (e in sortedEdges) {
                val src = nodeById[e.fromId] ?: continue
                val dst = nodeById[e.toId] ?: continue
                if (src.type == InfraNodeType.BREAKER && src.id in openBreakers) {
                    if (!e.isEmergencyLink && nodeState[dst.id] == PowerState.POWERED) {
                        nodeState[dst.id] = if (buses.firstOrNull { it.busId == dst.busId }?.hasEmergencyBackup == true) {
                            PowerState.EMERGENCY
                        } else {
                            PowerState.DARK
                        }
                        nodeChanged = true
                    }
                    continue
                }
                val sState = nodeState.getValue(src.id)
                val dState = nodeState.getValue(dst.id)
                if (sState == PowerState.DARK && !e.isEmergencyLink && dState == PowerState.POWERED) {
                    nodeState[dst.id] = PowerState.DARK
                    nodeChanged = true
                }
            }
        }

        return InfraSolvedState(
            busStates = busState,
            nodeStates = nodeState,
            iterationsToConverge = iter
        )
    }

    fun isElevatorOperable(elevatorDriveNodeId: String, state: InfraSolvedState): Boolean {
        val st = state.nodeStates[elevatorDriveNodeId] ?: return false
        return st == PowerState.POWERED || st == PowerState.EMERGENCY
    }

    fun isDoorInterlockPowered(interlockNodeId: String, state: InfraSolvedState): Boolean {
        val st = state.nodeStates[interlockNodeId] ?: return false
        return st == PowerState.POWERED || st == PowerState.EMERGENCY
    }

    /**
     * Audits all 6 active vertical bridges across nominal state, every single-bus outage,
     * and every single-breaker trip. Never permits a permanent soft-lock.
     */
    fun verifyNoVerticalSoftLock(): SoftLockAuditReport {
        val fullBridgeIds = RouteGraph.analyzeTopology().bridgesFull.filter { it.isVertical }.map { it.edgeId }.toSet()
        val noRestBridgeIds = RouteGraph.findBridgesWithoutRestricted().filter { it.isVertical }.map { it.edgeId }.toSet()
        val activeLinks = StratumSystem.verticalConnections.filter { it.state == VerticalLinkState.ACTIVE }
        val breakerIds = nodes.filter { it.type == InfraNodeType.BREAKER }.map { it.id }.sorted()
        val entries = ArrayList<VerticalSoftLockEntry>()

        // Scenarios: NOMINAL + every single bus failure + every single breaker trip
        val scenarios = ArrayList<Triple<String, Set<String>, Set<String>>>()
        scenarios.add(Triple("NOMINAL", emptySet(), emptySet()))
        for (b in buses.sortedBy { it.busId }) {
            scenarios.add(Triple("BUS_OFF:${b.busId}", setOf(b.busId), emptySet()))
        }
        for (brk in breakerIds) {
            scenarios.add(Triple("BREAKER_OPEN:$brk", emptySet(), setOf(brk)))
        }

        for ((scenarioName, offBuses, openBrks) in scenarios) {
            val solved = solve(offlineBuses = offBuses, openBreakers = openBrks)
            for (vl in activeLinks) {
                val busSt = solved.busStates[vl.powerBus] ?: PowerState.DARK
                val emergencyOperable = busSt == PowerState.POWERED || busSt == PowerState.EMERGENCY
                val sideBreakerReachable = breakerIds.any { it !in openBrks && nodeById[it]?.busId == vl.powerBus }
                val passed = vl.hasManualBypass || emergencyOperable || sideBreakerReachable
                entries.add(
                    VerticalSoftLockEntry(
                        verticalLinkId = vl.id,
                        fromNode = vl.fromNode,
                        toNode = vl.toNode,
                        powerBus = vl.powerBus,
                        isGraphBridgeFull = vl.id in fullBridgeIds,
                        isGraphBridgeNoRestricted = vl.id in noRestBridgeIds,
                        hasManualBypass = vl.hasManualBypass,
                        emergencyOperable = emergencyOperable,
                        trappedSideBreakerReachable = sideBreakerReachable,
                        passed = passed,
                        scenario = scenarioName
                    )
                )
            }
        }
        return SoftLockAuditReport(entries = entries, failures = entries.filter { !it.passed })
    }

    companion object {
        val REQUIRED_BUS_IDS: List<String> = listOf(
            "BUS_HUB_CORE",
            "BUS_IND_GEN",
            "BUS_IND_VENT",
            "BUS_FLOOD_NORTH",
            "BUS_FLOOD_EAST",
            "BUS_FLOOD_DAM",
            "BUS_SPIRE_SPINE",
            "BUS_BUNKER_MAIN",
            "BUS_BUNKER_LAB",
            "BUS_BUNKER_RIFT",
            "BUS_ABN_SOUTH",
            "BUS_CITY_CORE"
        )

        fun defaultBuses(): List<PowerBusDef> = listOf(
            PowerBusDef("BUS_HUB_CORE", "Central Metro Core", hasEmergencyBackup = true),
            PowerBusDef("BUS_IND_GEN", "Turbine Power Complex", hasEmergencyBackup = true),
            PowerBusDef("BUS_IND_VENT", "Ventilation Mega Chimney", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN")),
            PowerBusDef("BUS_FLOOD_NORTH", "Reservoir Pump Ring", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN")),
            PowerBusDef("BUS_FLOOD_EAST", "Sunken Water Control", hasEmergencyBackup = false, primaryFeeds = listOf("BUS_FLOOD_NORTH")),
            PowerBusDef("BUS_FLOOD_DAM", "Aquifer Dam Spillway", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_FLOOD_NORTH", "BUS_IND_GEN")),
            PowerBusDef("BUS_SPIRE_SPINE", "Transit Spire Hoist Spine", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE", "BUS_BUNKER_MAIN")),
            PowerBusDef("BUS_BUNKER_MAIN", "Bunker Core Continuity Bus", hasEmergencyBackup = true),
            PowerBusDef("BUS_BUNKER_LAB", "Deep Containment Lab", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_BUNKER_MAIN")),
            PowerBusDef("BUS_BUNKER_RIFT", "Faultline Cavern Relay", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_BUNKER_MAIN", "BUS_CITY_CORE")),
            PowerBusDef("BUS_ABN_SOUTH", "West Underpass & Depot", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE")),
            PowerBusDef("BUS_CITY_CORE", "Buried City Civic Dome", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE"))
        )

        fun defaultNodes(): List<InfraNodeDef> = listOf(
            InfraNodeDef("SUB_HUB_DIESEL", InfraNodeType.SUBSTATION, "BUS_HUB_CORE", "Hub Diesel Bank"),
            InfraNodeDef("BRK_HUB_ALPHA", InfraNodeType.BREAKER, "BUS_HUB_CORE", "Hub Breaker Alpha"),
            InfraNodeDef("SIG_HUB_NORTH", InfraNodeType.SIGNAL_ARRAY, "BUS_HUB_CORE", "North Portal Signal"),
            InfraNodeDef("DOOR_SOUTH_SHUTTER", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_HUB_CORE", "South Blast Shutter"),
            InfraNodeDef("LIGHT_HUB_CONCOURSE", InfraNodeType.LIGHT_BANK, "BUS_HUB_CORE", "Concourse Lights"),
            InfraNodeDef("SUB_IND_TURBINE", InfraNodeType.SUBSTATION, "BUS_IND_GEN", "Primary Stator Bank"),
            InfraNodeDef("BRK_IND_FEED", InfraNodeType.BREAKER, "BUS_IND_GEN", "Industrial Feed Breaker"),
            InfraNodeDef("BRK_IND_VENT", InfraNodeType.BREAKER, "BUS_IND_VENT", "Vent Chimney Breaker"),
            InfraNodeDef("LIGHT_VENT_SHAFT", InfraNodeType.LIGHT_BANK, "BUS_IND_VENT", "Ventilation Shaft Emergency Lights"),
            InfraNodeDef("PUMP_RES_NORTH", InfraNodeType.FLOODGATE_PUMP, "BUS_FLOOD_NORTH", "Reservoir Dewatering Pump", requiresPumpDry = true),
            InfraNodeDef("BRK_FLOOD_LOCK", InfraNodeType.BREAKER, "BUS_FLOOD_EAST", "Siphon Lock Breaker"),
            InfraNodeDef("DOOR_SIPHON_LOCK", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_FLOOD_EAST", "Siphon Bulkhead Gate", requiresPumpDry = true),
            InfraNodeDef("PUMP_DAM_SPILLWAY", InfraNodeType.FLOODGATE_PUMP, "BUS_FLOOD_DAM", "Spillway Weir Gate", requiresPumpDry = true),
            InfraNodeDef("ELEV_SPIRE_HOIST", InfraNodeType.ELEVATOR_DRIVE, "BUS_SPIRE_SPINE", "Spire Freight Cage Drive"),
            InfraNodeDef("BRK_SPIRE_MAIN", InfraNodeType.BREAKER, "BUS_SPIRE_SPINE", "Spire Traction Breaker"),
            InfraNodeDef("SUB_BUNKER_REACTOR", InfraNodeType.SUBSTATION, "BUS_BUNKER_MAIN", "Bunker Continuity Core"),
            InfraNodeDef("ELEV_BUNKER_LIFT", InfraNodeType.ELEVATOR_DRIVE, "BUS_BUNKER_MAIN", "Bunker Core Passenger Lift"),
            InfraNodeDef("BRK_BUNKER_LAB", InfraNodeType.BREAKER, "BUS_BUNKER_LAB", "Containment Airlock Breaker"),
            InfraNodeDef("DOOR_LAB_AIRLOCK", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_BUNKER_LAB", "Containment Airlock"),
            InfraNodeDef("SIG_RIFT_RELAY", InfraNodeType.SIGNAL_ARRAY, "BUS_BUNKER_RIFT", "Faultline Relay Array"),
            InfraNodeDef("DOOR_WEST_UNDERPASS", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_ABN_SOUTH", "West Underpass Airlock"),
            InfraNodeDef("LIGHT_CITY_CITADEL", InfraNodeType.LIGHT_BANK, "BUS_CITY_CORE", "Citadel Dome Lights"),
            InfraNodeDef("BRK_CITY_SOUTH", InfraNodeType.BREAKER, "BUS_CITY_CORE", "City Civic Breaker")
        )

        fun defaultEdges(): List<InfraEdgeDef> = listOf(
            InfraEdgeDef("SUB_HUB_DIESEL", "BRK_HUB_ALPHA"),
            InfraEdgeDef("BRK_HUB_ALPHA", "SIG_HUB_NORTH"),
            InfraEdgeDef("BRK_HUB_ALPHA", "DOOR_SOUTH_SHUTTER"),
            InfraEdgeDef("BRK_HUB_ALPHA", "LIGHT_HUB_CONCOURSE"),
            InfraEdgeDef("SUB_IND_TURBINE", "BRK_IND_FEED"),
            InfraEdgeDef("BRK_IND_FEED", "BRK_IND_VENT"),
            InfraEdgeDef("BRK_IND_VENT", "LIGHT_VENT_SHAFT"),
            InfraEdgeDef("BRK_IND_FEED", "PUMP_RES_NORTH"),
            InfraEdgeDef("PUMP_RES_NORTH", "BRK_FLOOD_LOCK"),
            InfraEdgeDef("BRK_FLOOD_LOCK", "DOOR_SIPHON_LOCK"),
            InfraEdgeDef("BRK_IND_FEED", "PUMP_DAM_SPILLWAY"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_SPIRE_MAIN"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "BRK_SPIRE_MAIN", isEmergencyLink = true),
            InfraEdgeDef("BRK_SPIRE_MAIN", "ELEV_SPIRE_HOIST"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "ELEV_BUNKER_LIFT"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "BRK_BUNKER_LAB"),
            InfraEdgeDef("BRK_BUNKER_LAB", "DOOR_LAB_AIRLOCK"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "SIG_RIFT_RELAY"),
            InfraEdgeDef("BRK_HUB_ALPHA", "DOOR_WEST_UNDERPASS"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_CITY_SOUTH"),
            InfraEdgeDef("BRK_CITY_SOUTH", "LIGHT_CITY_CITADEL")
        )
    }
}
