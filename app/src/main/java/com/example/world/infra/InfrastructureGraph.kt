package com.example.world.infra

import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.RouteStatus
import com.example.world.blueprint.RouteType
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.VerticalConnection
import com.example.world.blueprint.VerticalLinkState

/**
 * Deterministic power/hydraulic/interlock infrastructure graph covering all 12 primary buses.
 * Pure Kotlin: zero android.*, Filament, float trig/sqrt/hypot, Random, or nanoTime dependencies.
 *
 * Solver Fixed-Point Semantics (order-independent, converges with cycles):
 * 1. State precedence for buses:
 *    - If a bus has an active water breach / unsealed floodgate overload -> FLOODED_OVERLOAD
 *      (takes precedence over POWERED because standing water shorts main traction).
 *    - Else if fed by at least one active POWERED substation through closed breakers -> POWERED.
 *    - Else if fed by an intact emergency backup diesel/battery bank -> EMERGENCY.
 *    - Else -> DARK.
 * 2. Soft-lock validation separates four independent verdicts:
 *    - POWERED_PASS: primary bus & required elevator drive are POWERED.
 *    - EMERGENCY_PASS: primary is on EMERGENCY, OR a real, valid, unobstructed bypass/alternate
 *      route exists that is independent of the failed primary bus.
 *    - PHYSICAL_ACCESS_PASS: entry side is reachable from CENTRAL_METRO_STATION AND the far/trapped
 *      side can physically reach the hub, entry side, an unobstructed bypass, or an independent
 *      closed control breaker on the actual RouteGraph.
 *    - SOFTLOCK_PASS (passed): POWERED_PASS || (EMERGENCY_PASS && PHYSICAL_ACCESS_PASS).
 *    A bare `hasManualBypass = true` flag or unrelated breaker sharing a busId string is NOT sufficient.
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

data class ControlAccessSpec(
    val breakerId: String,
    val hostNodeId: String,
    val feedBusId: String,
    val requiresAccessToLink: Boolean = false
)

data class VerticalBypassSpec(
    val verticalLinkId: String,
    val requiredDriveNodeId: String? = null,
    val bypassRouteNodeIds: List<String>,
    val bypassPowerBusId: String? = null,
    val isPassivePhysicalBypass: Boolean = true,
    val independentFromBusId: String,
    val controlAccess: List<ControlAccessSpec> = emptyList()
)

data class InfraSolvedState(
    val busStates: Map<String, PowerState>,
    val nodeStates: Map<String, PowerState>,
    val iterationsToConverge: Int
)

data class SoftLockScenario(
    val name: String,
    val offlineBuses: Set<String> = emptySet(),
    val openBreakers: Set<String> = emptySet(),
    val floodedBuses: Set<String> = emptySet(),
    val blockedRouteNodes: Set<String> = emptySet(),
    val blockedRouteEdges: Set<String> = emptySet()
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
    val poweredPass: Boolean,
    val emergencyPass: Boolean,
    val physicalAccessPass: Boolean,
    val passed: Boolean,
    val scenario: String,
    val failureDetail: String = "OK"
)

data class SoftLockAuditReport(
    val entries: List<VerticalSoftLockEntry>,
    val failures: List<VerticalSoftLockEntry>
) {
    val allPassed: Boolean get() = failures.isEmpty()
    val poweredPassCount: Int get() = entries.count { it.poweredPass }
    val emergencyPassCount: Int get() = entries.count { it.emergencyPass }
    val physicalAccessPassCount: Int get() = entries.count { it.physicalAccessPass }
    val softLockPassCount: Int get() = entries.count { it.passed }
}

class InfrastructureGraph(
    val buses: List<PowerBusDef> = defaultBuses(),
    val nodes: List<InfraNodeDef> = defaultNodes(),
    val edges: List<InfraEdgeDef> = defaultEdges()
) {
    private val nodeById: Map<String, InfraNodeDef> = LinkedHashMap<String, InfraNodeDef>().apply {
        for (n in nodes.sortedBy { it.id }) put(n.id, n)
    }

    private val busById: Map<String, PowerBusDef> = LinkedHashMap<String, PowerBusDef>().apply {
        for (b in buses.sortedBy { it.busId }) put(b.busId, b)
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
                        nodeState[dst.id] = if (busById[dst.busId]?.hasEmergencyBackup == true) {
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
     * Checks whether [busId] transitively depends on [failedBusId] via primaryFeeds (with cycle guard).
     */
    fun busDependsOn(busId: String, failedBusId: String): Boolean {
        if (busId == failedBusId) return true
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(busId)
        visited.add(busId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val def = busById[cur] ?: continue
            for (feeder in def.primaryFeeds) {
                if (feeder == failedBusId) return true
                if (visited.add(feeder)) queue.addLast(feeder)
            }
        }
        return false
    }

    /**
     * Pure-Kotlin BFS reachability across RouteGraph excluding collapsed/restricted/blocked edges
     * and blocked nodes.
     */
    fun computeReachableGraphNodes(
        startNodeId: String,
        activeVerticalLinks: List<VerticalConnection>,
        excludedEdgeIds: Set<String> = emptySet(),
        blockedNodeIds: Set<String> = emptySet(),
        allowRestricted: Boolean = true
    ): Set<String> {
        if (startNodeId in blockedNodeIds || RouteGraph.getNode(startNodeId) == null) return emptySet()
        val adj = LinkedHashMap<String, MutableList<String>>()
        for (n in RouteGraph.nodes) adj[n.id] = ArrayList()
        for (r in RouteGraph.routes) {
            if (r.status == RouteStatus.COLLAPSED) continue
            if (!allowRestricted && r.type == RouteType.RESTRICTED_ACCESS) continue
            if (r.routeId in excludedEdgeIds) continue
            if (r.fromNode in blockedNodeIds || r.toNode in blockedNodeIds) continue
            adj.getValue(r.fromNode).add(r.toNode)
            adj.getValue(r.toNode).add(r.fromNode)
        }
        for (vl in activeVerticalLinks) {
            if (vl.state != VerticalLinkState.ACTIVE) continue
            if (vl.id in excludedEdgeIds) continue
            if (vl.fromNode in blockedNodeIds || vl.toNode in blockedNodeIds) continue
            adj.getValue(vl.fromNode).add(vl.toNode)
            adj.getValue(vl.toNode).add(vl.fromNode)
        }
        val visited = LinkedHashSet<String>()
        val q = ArrayDeque<String>()
        q.addLast(startNodeId)
        visited.add(startNodeId)
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            for (nb in adj.getValue(cur)) {
                if (visited.add(nb)) q.addLast(nb)
            }
        }
        return visited
    }

    /**
     * Audits all active vertical bridges across nominal state, every single-bus outage,
     * every single-breaker trip, and representative multi-failure/flood scenarios.
     * Separately reports POWERED_PASS, EMERGENCY_PASS, PHYSICAL_ACCESS_PASS, and SOFTLOCK_PASS.
     */
    fun verifyNoVerticalSoftLock(
        verticalLinks: List<VerticalConnection> = StratumSystem.activeConnections,
        bypassSpecs: Map<String, VerticalBypassSpec> = defaultBypassSpecs(),
        scenarios: List<SoftLockScenario> = buildDefaultScenarios()
    ): SoftLockAuditReport {
        val fullBridgeIds = RouteGraph.analyzeTopology().bridgesFull.filter { it.isVertical }.map { it.edgeId }.toSet()
        val noRestBridgeIds = RouteGraph.findBridgesWithoutRestricted().filter { it.isVertical }.map { it.edgeId }.toSet()
        val knownRouteNodes = RouteGraph.nodes.map { it.id }.toSet()
        val entries = ArrayList<VerticalSoftLockEntry>(scenarios.size * verticalLinks.size)

        for (sc in scenarios) {
            val solved = solve(
                offlineBuses = sc.offlineBuses,
                openBreakers = sc.openBreakers,
                floodedBuses = sc.floodedBuses
            )
            val failedPrimaryBuses = sc.offlineBuses + sc.floodedBuses

            for (vl in verticalLinks) {
                val spec = bypassSpecs[vl.id]
                val busSt = solved.busStates[vl.powerBus] ?: PowerState.DARK
                val driveSt = spec?.requiredDriveNodeId?.let { solved.nodeStates[it] } ?: busSt

                val poweredPass = busSt == PowerState.POWERED && driveSt == PowerState.POWERED
                val primaryEmergencyOperable =
                    (busSt == PowerState.POWERED || busSt == PowerState.EMERGENCY) &&
                        (driveSt == PowerState.POWERED || driveSt == PowerState.EMERGENCY)

                // Check graph alternate route independent of vl.id and blocked items
                val reachableFromToWithoutLink = computeReachableGraphNodes(
                    startNodeId = vl.toNode,
                    activeVerticalLinks = verticalLinks,
                    excludedEdgeIds = sc.blockedRouteEdges + vl.id,
                    blockedNodeIds = sc.blockedRouteNodes,
                    allowRestricted = true
                )
                val alternateGraphRouteExists =
                    vl.fromNode in reachableFromToWithoutLink || "CENTRAL_METRO_STATION" in reachableFromToWithoutLink

                // Validate explicit manual/emergency bypass strictly — never trust hasManualBypass boolean alone
                val bypassValid = if (spec != null && spec.bypassRouteNodeIds.size >= 2) {
                    val endpointsMatch = spec.bypassRouteNodeIds.first() == vl.fromNode &&
                        spec.bypassRouteNodeIds.last() == vl.toNode
                    val allNodesExist = spec.bypassRouteNodeIds.all { it in knownRouteNodes }
                    val unobstructed = spec.bypassRouteNodeIds.none { it in sc.blockedRouteNodes }
                    val powerOk = if (spec.isPassivePhysicalBypass) {
                        true
                    } else {
                        val bBus = spec.bypassPowerBusId
                        bBus != null &&
                            bBus != vl.powerBus &&
                            bBus !in failedPrimaryBuses &&
                            !busDependsOn(bBus, vl.powerBus) &&
                            (solved.busStates[bBus] == PowerState.POWERED || solved.busStates[bBus] == PowerState.EMERGENCY)
                    }
                    endpointsMatch && allNodesExist && unobstructed && powerOk && vl.hasManualBypass
                } else {
                    false
                }

                // Physical reachability from the safe hub to entry side
                val reachableFromHubWithoutLink = computeReachableGraphNodes(
                    startNodeId = "CENTRAL_METRO_STATION",
                    activeVerticalLinks = verticalLinks,
                    excludedEdgeIds = sc.blockedRouteEdges + vl.id,
                    blockedNodeIds = sc.blockedRouteNodes,
                    allowRestricted = true
                )
                val entryReachableFromHub = vl.fromNode in reachableFromHubWithoutLink

                // Physically reachable recovery control breaker from the trapped/far side (independent of failed bus)
                val independentBreakerReachable = spec?.controlAccess?.any { ctrl ->
                    val breakerDef = nodeById[ctrl.breakerId] ?: return@any false
                    if (breakerDef.type != InfraNodeType.BREAKER) return@any false
                    if (ctrl.requiresAccessToLink) return@any false
                    if (ctrl.breakerId in sc.openBreakers) return@any false
                    if (ctrl.hostNodeId in sc.blockedRouteNodes) return@any false
                    if (ctrl.hostNodeId !in reachableFromToWithoutLink) return@any false
                    val feedSt = solved.busStates[ctrl.feedBusId] ?: PowerState.DARK
                    val independentOfFailure = failedPrimaryBuses.none { failedBus ->
                        busDependsOn(ctrl.feedBusId, failedBus)
                    }
                    val feedAlive = feedSt == PowerState.POWERED || feedSt == PowerState.EMERGENCY
                    independentOfFailure && feedAlive
                } ?: false

                val emergencyPass = primaryEmergencyOperable || alternateGraphRouteExists || bypassValid
                val physicalAccessPass = entryReachableFromHub && (
                    alternateGraphRouteExists || bypassValid || independentBreakerReachable
                    )
                val passed = poweredPass || (emergencyPass && physicalAccessPass)

                val detail = when {
                    passed -> "OK"
                    !entryReachableFromHub -> "Entry node ${vl.fromNode} unreachable from CENTRAL_METRO_STATION"
                    !emergencyPass && vl.hasManualBypass && spec == null ->
                        "hasManualBypass=true but no physical bypass route spec modeled"
                    !emergencyPass && vl.hasManualBypass && !bypassValid ->
                        "Manual bypass route obstructed, disconnected, or dependent on failed bus ${vl.powerBus}"
                    !emergencyPass -> "Primary bus ${vl.powerBus}=$busSt and no valid emergency route or bypass"
                    !physicalAccessPass -> "No alternate graph path, unobstructed bypass, or independent reachable breaker from ${vl.toNode}"
                    else -> "Soft-lock detected"
                }

                entries.add(
                    VerticalSoftLockEntry(
                        verticalLinkId = vl.id,
                        fromNode = vl.fromNode,
                        toNode = vl.toNode,
                        powerBus = vl.powerBus,
                        isGraphBridgeFull = vl.id in fullBridgeIds,
                        isGraphBridgeNoRestricted = vl.id in noRestBridgeIds,
                        hasManualBypass = vl.hasManualBypass,
                        emergencyOperable = primaryEmergencyOperable,
                        trappedSideBreakerReachable = independentBreakerReachable,
                        poweredPass = poweredPass,
                        emergencyPass = emergencyPass,
                        physicalAccessPass = physicalAccessPass,
                        passed = passed,
                        scenario = sc.name,
                        failureDetail = detail
                    )
                )
            }
        }
        return SoftLockAuditReport(entries = entries, failures = entries.filter { !it.passed })
    }

    fun buildDefaultScenarios(): List<SoftLockScenario> {
        val scenarios = ArrayList<SoftLockScenario>()
        scenarios.add(SoftLockScenario("NOMINAL"))
        for (b in buses.sortedBy { it.busId }) {
            scenarios.add(SoftLockScenario("BUS_OFF:${b.busId}", offlineBuses = setOf(b.busId)))
        }
        val breakerIds = nodes.filter { it.type == InfraNodeType.BREAKER }.map { it.id }.sorted()
        for (brk in breakerIds) {
            scenarios.add(SoftLockScenario("BREAKER_OPEN:$brk", openBreakers = setOf(brk)))
        }
        // Multi-failure & flood scenarios across active vertical buses
        for (b in listOf("BUS_SPIRE_SPINE", "BUS_FLOOD_NORTH", "BUS_BUNKER_MAIN", "BUS_IND_VENT", "BUS_BUNKER_RIFT", "BUS_CITY_CORE")) {
            scenarios.add(SoftLockScenario("BUS_FLOOD:$b", floodedBuses = setOf(b)))
        }
        scenarios.add(SoftLockScenario("MULTI:BUS_IND_GEN_OFF+BRK_IND_VENT_OPEN", offlineBuses = setOf("BUS_IND_GEN"), openBreakers = setOf("BRK_IND_VENT")))
        scenarios.add(SoftLockScenario("MULTI:BUS_HUB_CORE_OFF+BRK_SPIRE_MAIN_OPEN", offlineBuses = setOf("BUS_HUB_CORE"), openBreakers = setOf("BRK_SPIRE_MAIN")))
        scenarios.add(SoftLockScenario("MULTI:BUS_FLOOD_NORTH_FLOOD+BRK_IND_FEED_OPEN", floodedBuses = setOf("BUS_FLOOD_NORTH"), openBreakers = setOf("BRK_IND_FEED")))
        return scenarios
    }

    companion object {
        val REQUIRED_BUS_IDS: List<String> = listOf(
            // 12 primary buses (including BUS_IND_VENT)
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
            "BUS_CITY_CORE",
            // 9 regional sub-buses grounded in LandmarkCatalog & RouteGraph
            "BUS_IND_WEST",
            "BUS_IND_CARGO",
            "BUS_FLOOD_WEST",
            "BUS_FLOOD_PORT",
            "BUS_ABN_CORE",
            "BUS_ABN_WEST",
            "BUS_ABN_DEEP",
            "BUS_CITY_WEST",
            "BUS_CITY_EAST"
        )

        fun defaultBypassSpecs(): Map<String, VerticalBypassSpec> = linkedMapOf(
            "VL_SPIRE_HOIST" to VerticalBypassSpec(
                verticalLinkId = "VL_SPIRE_HOIST",
                requiredDriveNodeId = "ELEV_SPIRE_HOIST",
                bypassRouteNodeIds = listOf("TRANSIT_SPIRE", "TRANSIT_SPIRE_T4"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // helical inspection galleries alongside hoist cables
                independentFromBusId = "BUS_SPIRE_SPINE",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_SPIRE_MAIN", "TRANSIT_SPIRE", "BUS_SPIRE_SPINE")
                )
            ),
            "VL_RESERVOIR_STAIRS" to VerticalBypassSpec(
                verticalLinkId = "VL_RESERVOIR_STAIRS",
                requiredDriveNodeId = null,
                bypassRouteNodeIds = listOf("RESERVOIR_COMPLEX", "RESERVOIR_T2"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // passive spiral staircase
                independentFromBusId = "BUS_FLOOD_NORTH",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_IND_FEED", "RESERVOIR_COMPLEX", "BUS_IND_GEN")
                )
            ),
            "VL_BUNKER_LIFT" to VerticalBypassSpec(
                verticalLinkId = "VL_BUNKER_LIFT",
                requiredDriveNodeId = "ELEV_BUNKER_LIFT",
                bypassRouteNodeIds = listOf("BUNKER_CORE", "BUNKER_CORE_T4"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // parallel emergency escape stairwell
                independentFromBusId = "BUS_BUNKER_MAIN",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_BUNKER_LAB", "BUNKER_CORE_T4", "BUS_BUNKER_LAB")
                )
            ),
            "VL_VENT_STAIRS" to VerticalBypassSpec(
                verticalLinkId = "VL_VENT_STAIRS",
                requiredDriveNodeId = null,
                bypassRouteNodeIds = listOf("VENT_MEGA_CHIMNEY", "VENT_MEGA_CHIMNEY_T3"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // exterior spiral service stairs
                independentFromBusId = "BUS_IND_VENT",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_IND_VENT", "VENT_MEGA_CHIMNEY", "BUS_IND_VENT")
                )
            ),
            "VL_FAULT_DROP" to VerticalBypassSpec(
                verticalLinkId = "VL_FAULT_DROP",
                requiredDriveNodeId = null,
                bypassRouteNodeIds = listOf("FAULTLINE_CAVERN", "FAULTLINE_CAVERN_T3"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // cantilevered maintenance ladderway inside rift
                independentFromBusId = "BUS_BUNKER_RIFT",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_CITY_SOUTH", "BURIED_CITY_PLAZA", "BUS_CITY_CORE")
                )
            ),
            "VL_CITADEL_RAMPS" to VerticalBypassSpec(
                verticalLinkId = "VL_CITADEL_RAMPS",
                requiredDriveNodeId = null,
                bypassRouteNodeIds = listOf("UNDERGROUND_CITADEL", "UNDERGROUND_CITADEL_T2"),
                bypassPowerBusId = null,
                isPassivePhysicalBypass = true, // passive stepped concrete ramps
                independentFromBusId = "BUS_CITY_CORE",
                controlAccess = listOf(
                    ControlAccessSpec("BRK_CITY_SOUTH", "UNDERGROUND_CITADEL", "BUS_CITY_CORE")
                )
            )
        )

        fun defaultBuses(): List<PowerBusDef> = listOf(
            // Core & Industrial primary
            PowerBusDef("BUS_HUB_CORE", "Central Metro Core", hasEmergencyBackup = true),
            PowerBusDef("BUS_IND_GEN", "Turbine Power Complex", hasEmergencyBackup = true),
            PowerBusDef("BUS_IND_VENT", "Ventilation Mega Chimney", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN")),
            // Industrial regional sub-buses
            PowerBusDef("BUS_IND_WEST", "Grand Industrial Hall Feed", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN")),
            PowerBusDef("BUS_IND_CARGO", "Freight Cathedral Classification Bus", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN", "BUS_IND_WEST")),
            // Flooded Infrastructure primary + sub-buses
            PowerBusDef("BUS_FLOOD_NORTH", "Reservoir Pump Ring", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_IND_GEN")),
            PowerBusDef("BUS_FLOOD_EAST", "Sunken Water Control", hasEmergencyBackup = false, primaryFeeds = listOf("BUS_FLOOD_NORTH")),
            PowerBusDef("BUS_FLOOD_DAM", "Aquifer Dam Spillway", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_FLOOD_NORTH", "BUS_IND_GEN")),
            PowerBusDef("BUS_FLOOD_WEST", "Drowned Interchange Traction", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_FLOOD_NORTH", "BUS_HUB_CORE")),
            PowerBusDef("BUS_FLOOD_PORT", "Submerged Freight Port Dock", hasEmergencyBackup = false, primaryFeeds = listOf("BUS_FLOOD_NORTH", "BUS_SPIRE_SPINE")),
            // Deep Bunker & Spire spine
            PowerBusDef("BUS_SPIRE_SPINE", "Transit Spire Hoist Spine", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE", "BUS_BUNKER_MAIN")),
            PowerBusDef("BUS_BUNKER_MAIN", "Bunker Core Continuity Bus", hasEmergencyBackup = true),
            PowerBusDef("BUS_BUNKER_LAB", "Deep Containment Lab", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_BUNKER_MAIN")),
            PowerBusDef("BUS_BUNKER_RIFT", "Faultline Cavern Relay", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_BUNKER_MAIN", "BUS_CITY_CORE")),
            // Abandoned Metro primary + sub-buses
            PowerBusDef("BUS_ABN_SOUTH", "West Underpass & Depot", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE")),
            PowerBusDef("BUS_ABN_CORE", "Collapsed Tri-Junction Sector", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE", "BUS_IND_WEST")),
            PowerBusDef("BUS_ABN_WEST", "West Rail Marshalling Yard", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_ABN_SOUTH", "BUS_HUB_CORE")),
            PowerBusDef("BUS_ABN_DEEP", "Acoustic Listening Gallery", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_ABN_SOUTH")),
            // Buried City primary + sub-buses
            PowerBusDef("BUS_CITY_CORE", "Buried City Civic Dome", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_HUB_CORE")),
            PowerBusDef("BUS_CITY_WEST", "Buried Civic Archive Wing", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_CITY_CORE")),
            PowerBusDef("BUS_CITY_EAST", "Karst Cathedral Survey Line", hasEmergencyBackup = true, primaryFeeds = listOf("BUS_CITY_CORE", "BUS_BUNKER_RIFT"))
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
            // Industrial sub-bus equipment
            InfraNodeDef("BRK_IND_WEST", InfraNodeType.BREAKER, "BUS_IND_WEST", "Grand Hall Gantry Breaker"),
            InfraNodeDef("LIGHT_IND_HALL", InfraNodeType.LIGHT_BANK, "BUS_IND_WEST", "Industrial Hall Bay Lights"),
            InfraNodeDef("BRK_IND_CARGO", InfraNodeType.BREAKER, "BUS_IND_CARGO", "Freight Cathedral Breaker"),
            InfraNodeDef("SIG_FREIGHT_YARD", InfraNodeType.SIGNAL_ARRAY, "BUS_IND_CARGO", "Freight Signal Bridge"),
            // Flooded primary + sub-bus equipment
            InfraNodeDef("PUMP_RES_NORTH", InfraNodeType.FLOODGATE_PUMP, "BUS_FLOOD_NORTH", "Reservoir Dewatering Pump", requiresPumpDry = true),
            InfraNodeDef("BRK_FLOOD_LOCK", InfraNodeType.BREAKER, "BUS_FLOOD_EAST", "Siphon Lock Breaker"),
            InfraNodeDef("DOOR_SIPHON_LOCK", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_FLOOD_EAST", "Siphon Bulkhead Gate", requiresPumpDry = true),
            InfraNodeDef("PUMP_DAM_SPILLWAY", InfraNodeType.FLOODGATE_PUMP, "BUS_FLOOD_DAM", "Spillway Weir Gate", requiresPumpDry = true),
            InfraNodeDef("BRK_FLOOD_WEST", InfraNodeType.BREAKER, "BUS_FLOOD_WEST", "Drowned Interchange Breaker"),
            InfraNodeDef("PUMP_DROWNED_SUMP", InfraNodeType.FLOODGATE_PUMP, "BUS_FLOOD_WEST", "Interchange Catwalk Sump", requiresPumpDry = true),
            InfraNodeDef("BRK_FLOOD_PORT", InfraNodeType.BREAKER, "BUS_FLOOD_PORT", "Freight Port Crane Breaker"),
            InfraNodeDef("LIGHT_FREIGHT_PORT", InfraNodeType.LIGHT_BANK, "BUS_FLOOD_PORT", "Submerged Port Beacons"),
            // Spire & Bunker equipment
            InfraNodeDef("ELEV_SPIRE_HOIST", InfraNodeType.ELEVATOR_DRIVE, "BUS_SPIRE_SPINE", "Spire Freight Cage Drive"),
            InfraNodeDef("BRK_SPIRE_MAIN", InfraNodeType.BREAKER, "BUS_SPIRE_SPINE", "Spire Traction Breaker"),
            InfraNodeDef("SUB_BUNKER_REACTOR", InfraNodeType.SUBSTATION, "BUS_BUNKER_MAIN", "Bunker Continuity Core"),
            InfraNodeDef("ELEV_BUNKER_LIFT", InfraNodeType.ELEVATOR_DRIVE, "BUS_BUNKER_MAIN", "Bunker Core Passenger Lift"),
            InfraNodeDef("BRK_BUNKER_LAB", InfraNodeType.BREAKER, "BUS_BUNKER_LAB", "Containment Airlock Breaker"),
            InfraNodeDef("DOOR_LAB_AIRLOCK", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_BUNKER_LAB", "Containment Airlock"),
            InfraNodeDef("SIG_RIFT_RELAY", InfraNodeType.SIGNAL_ARRAY, "BUS_BUNKER_RIFT", "Faultline Relay Array"),
            // Abandoned Metro equipment
            InfraNodeDef("DOOR_WEST_UNDERPASS", InfraNodeType.BLAST_DOOR_INTERLOCK, "BUS_ABN_SOUTH", "West Underpass Airlock"),
            InfraNodeDef("BRK_ABN_CORE", InfraNodeType.BREAKER, "BUS_ABN_CORE", "Tri-Junction Shear Breaker"),
            InfraNodeDef("SIG_TRI_COLLAPSE", InfraNodeType.SIGNAL_ARRAY, "BUS_ABN_CORE", "Collapsed Drop Warning Signal"),
            InfraNodeDef("BRK_ABN_WEST", InfraNodeType.BREAKER, "BUS_ABN_WEST", "West Yard Semaphore Breaker"),
            InfraNodeDef("SIG_WEST_YARD", InfraNodeType.SIGNAL_ARRAY, "BUS_ABN_WEST", "Marshalling Yard Semaphores"),
            InfraNodeDef("BRK_ABN_DEEP", InfraNodeType.BREAKER, "BUS_ABN_DEEP", "Acoustic Gallery Breaker"),
            InfraNodeDef("SIG_ACOUSTIC_ARRAY", InfraNodeType.SIGNAL_ARRAY, "BUS_ABN_DEEP", "Seismic Monitor Array"),
            // Buried City equipment
            InfraNodeDef("LIGHT_CITY_CITADEL", InfraNodeType.LIGHT_BANK, "BUS_CITY_CORE", "Citadel Dome Lights"),
            InfraNodeDef("BRK_CITY_SOUTH", InfraNodeType.BREAKER, "BUS_CITY_CORE", "City Civic Breaker"),
            InfraNodeDef("BRK_CITY_WEST", InfraNodeType.BREAKER, "BUS_CITY_WEST", "Civic Archive Breaker"),
            InfraNodeDef("LIGHT_CITY_ARCHIVE", InfraNodeType.LIGHT_BANK, "BUS_CITY_WEST", "Archive Stack Lights"),
            InfraNodeDef("BRK_CITY_EAST", InfraNodeType.BREAKER, "BUS_CITY_EAST", "Karst Survey Breaker"),
            InfraNodeDef("LIGHT_KARST_BRIDGE", InfraNodeType.LIGHT_BANK, "BUS_CITY_EAST", "Survey Bridge Beacons")
        )

        fun defaultEdges(): List<InfraEdgeDef> = listOf(
            InfraEdgeDef("SUB_HUB_DIESEL", "BRK_HUB_ALPHA"),
            InfraEdgeDef("BRK_HUB_ALPHA", "SIG_HUB_NORTH"),
            InfraEdgeDef("BRK_HUB_ALPHA", "DOOR_SOUTH_SHUTTER"),
            InfraEdgeDef("BRK_HUB_ALPHA", "LIGHT_HUB_CONCOURSE"),
            InfraEdgeDef("SUB_IND_TURBINE", "BRK_IND_FEED"),
            InfraEdgeDef("BRK_IND_FEED", "BRK_IND_VENT"),
            InfraEdgeDef("BRK_IND_VENT", "LIGHT_VENT_SHAFT"),
            InfraEdgeDef("BRK_IND_FEED", "BRK_IND_WEST"),
            InfraEdgeDef("BRK_IND_WEST", "LIGHT_IND_HALL"),
            InfraEdgeDef("BRK_IND_FEED", "BRK_IND_CARGO"),
            InfraEdgeDef("BRK_IND_WEST", "BRK_IND_CARGO", isEmergencyLink = true),
            InfraEdgeDef("BRK_IND_CARGO", "SIG_FREIGHT_YARD"),
            InfraEdgeDef("BRK_IND_FEED", "PUMP_RES_NORTH"),
            InfraEdgeDef("PUMP_RES_NORTH", "BRK_FLOOD_LOCK"),
            InfraEdgeDef("BRK_FLOOD_LOCK", "DOOR_SIPHON_LOCK"),
            InfraEdgeDef("BRK_IND_FEED", "PUMP_DAM_SPILLWAY"),
            InfraEdgeDef("PUMP_RES_NORTH", "BRK_FLOOD_WEST"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_FLOOD_WEST", isEmergencyLink = true),
            InfraEdgeDef("BRK_FLOOD_WEST", "PUMP_DROWNED_SUMP"),
            InfraEdgeDef("PUMP_RES_NORTH", "BRK_FLOOD_PORT"),
            InfraEdgeDef("BRK_SPIRE_MAIN", "BRK_FLOOD_PORT", isEmergencyLink = true),
            InfraEdgeDef("BRK_FLOOD_PORT", "LIGHT_FREIGHT_PORT"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_SPIRE_MAIN"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "BRK_SPIRE_MAIN", isEmergencyLink = true),
            InfraEdgeDef("BRK_SPIRE_MAIN", "ELEV_SPIRE_HOIST"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "ELEV_BUNKER_LIFT"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "BRK_BUNKER_LAB"),
            InfraEdgeDef("BRK_BUNKER_LAB", "DOOR_LAB_AIRLOCK"),
            InfraEdgeDef("SUB_BUNKER_REACTOR", "SIG_RIFT_RELAY"),
            InfraEdgeDef("BRK_HUB_ALPHA", "DOOR_WEST_UNDERPASS"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_ABN_CORE"),
            InfraEdgeDef("BRK_IND_WEST", "BRK_ABN_CORE", isEmergencyLink = true),
            InfraEdgeDef("BRK_ABN_CORE", "SIG_TRI_COLLAPSE"),
            InfraEdgeDef("DOOR_WEST_UNDERPASS", "BRK_ABN_WEST"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_ABN_WEST", isEmergencyLink = true),
            InfraEdgeDef("BRK_ABN_WEST", "SIG_WEST_YARD"),
            InfraEdgeDef("DOOR_WEST_UNDERPASS", "BRK_ABN_DEEP"),
            InfraEdgeDef("BRK_ABN_DEEP", "SIG_ACOUSTIC_ARRAY"),
            InfraEdgeDef("BRK_HUB_ALPHA", "BRK_CITY_SOUTH"),
            InfraEdgeDef("BRK_CITY_SOUTH", "LIGHT_CITY_CITADEL"),
            InfraEdgeDef("BRK_CITY_SOUTH", "BRK_CITY_WEST"),
            InfraEdgeDef("BRK_CITY_WEST", "LIGHT_CITY_ARCHIVE"),
            InfraEdgeDef("BRK_CITY_SOUTH", "BRK_CITY_EAST"),
            InfraEdgeDef("SIG_RIFT_RELAY", "BRK_CITY_EAST", isEmergencyLink = true),
            InfraEdgeDef("BRK_CITY_EAST", "LIGHT_KARST_BRIDGE")
        )
    }
}
