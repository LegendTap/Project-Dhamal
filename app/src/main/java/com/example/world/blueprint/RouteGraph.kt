package com.example.world.blueprint

/**
 * Authoritative Railway Network matching docs/RAILWAY_NETWORK.md exactly:
 * 38 nodes, 39 horizontal routes (39.087 km, METRO_MAIN 12.864 km, max grade 3.90%),
 * 7 vertical links (6 active, 1 collapsed stub), 4 barriers, 6 dockable major stations (>=48 m).
 * Uses integer-only length math (isqrtLong in mm^2) — zero floating-point trig/sqrt/hypot.
 * Betti-1 cycle rank formula: mu = E - V + P (with actual connected component count P).
 */
enum class RailwayNodeType {
    MAJOR_STATION,
    INTERCHANGE,
    PORTAL_EXISTING,
    PORTAL_FUTURE,
    LANDMARK,
    KEY_FACILITY,
    DEPOT
}

enum class RouteType(val code: Int) {
    METRO_MAIN(1),
    CARGO_ROUTE(2),
    RAIL_SECONDARY(3),
    SERVICE_TUNNEL(4),
    PEDESTRIAN_LINK(5),
    EVACUATION_ROUTE(6),
    RESTRICTED_ACCESS(7)
}

enum class RouteStatus {
    ACTIVE,
    RESTRICTED,
    COLLAPSED
}

data class RailwayNode(
    val id: String,
    val type: RailwayNodeType,
    val worldX: Double,
    val worldZ: Double,
    val tier: RenderTier,
    val metroDock: Boolean = false,
    val dockClearLengthM: Double = 0.0
)

data class RailwayEdge(
    val routeId: String,
    val type: RouteType,
    val fromNode: String,
    val toNode: String,
    val waypointsChunk: List<Pair<Int, Int>>,
    val declaredLengthM: Double,
    val maxGradePct: Double,
    val powerBus: String,
    val status: RouteStatus
) {
    /**
     * Exact polyline length in millimeters computed via integer-only isqrtLong.
     */
    fun computedLengthMm(): Long {
        var totalMm = 0L
        for (i in 0 until waypointsChunk.size - 1) {
            val (c0x, c0z) = waypointsChunk[i]
            val (c1x, c1z) = waypointsChunk[i + 1]
            val dxMm = (c1x - c0x).toLong() * 64_000L
            val dzMm = (c1z - c0z).toLong() * 64_000L
            val distSq = Math.addExact(Math.multiplyExact(dxMm, dxMm), Math.multiplyExact(dzMm, dzMm))
            totalMm += isqrtLong(distSq)
        }
        return totalMm
    }

    fun computedLengthM(): Double = computedLengthMm().toDouble() / 1000.0
}

data class GeographicBarrier(
    val id: String,
    val kind: String,
    val worldX: Double,
    val worldZ: Double,
    val stateFlag: String
)

data class GraphBridgeInfo(
    val edgeId: String,
    val fromNode: String,
    val toNode: String,
    val isVertical: Boolean
)

data class GraphTopologyReport(
    val horizontalV: Int,
    val horizontalE: Int,
    val horizontalP: Int,
    val horizontalMu: Int,
    val fullV: Int,
    val fullE: Int,
    val fullP: Int,
    val fullMu: Int,
    val restrictedRemovedP: Int,
    val isolatedMajorStations: List<String>,
    val bridgesFull: List<GraphBridgeInfo>,
    val articulationPointsFull: List<String>,
    val criticalStationSingleEdges: Map<String, List<String>>
)

object RouteGraph {
    const val MIN_METRO_DOCK_M: Double = 48.0
    const val WEST_TRACK_PIT_MIN_X: Double = -12.500
    const val WEST_TRAIN_WEST_EDGE_X: Double = -6.025 // -3.90 - 4.25/2
    const val WEST_TRACK_PIT_STRIP_M: Double = 6.475
    const val RAIL_BED_TOP_Y: Double = -0.78
    const val WEST_UNDERPASS_Y: Double = -6.0
    const val WEST_UNDERPASS_CLEARANCE_M: Double = 5.22

    val nodes: List<RailwayNode> = listOf(
        RailwayNode("CENTRAL_METRO_STATION", RailwayNodeType.MAJOR_STATION, 20.5, 0.0, RenderTier.T1, metroDock = true, dockClearLengthM = 72.0),
        RailwayNode("NORTH_JUNCTION", RailwayNodeType.MAJOR_STATION, 74.5, -904.0, RenderTier.T1, metroDock = true, dockClearLengthM = 64.0),
        RailwayNode("INDUSTRIAL_DEPOT", RailwayNodeType.MAJOR_STATION, -1077.5, -1288.0, RenderTier.T1, metroDock = true, dockClearLengthM = 64.0),
        RailwayNode("RESERVOIR_TERMINAL", RailwayNodeType.MAJOR_STATION, 970.5, -1288.0, RenderTier.T1, metroDock = true, dockClearLengthM = 64.0),
        RailwayNode("BUNKER_GATE", RailwayNodeType.MAJOR_STATION, 1226.5, 504.0, RenderTier.T1, metroDock = true, dockClearLengthM = 64.0),
        RailwayNode("BURIED_CITY_PLAZA", RailwayNodeType.MAJOR_STATION, -181.5, 1016.0, RenderTier.T1, metroDock = true, dockClearLengthM = 64.0),
        RailwayNode("INT_EAST", RailwayNodeType.INTERCHANGE, 586.5, -8.0, RenderTier.T1),
        RailwayNode("INT_WEST", RailwayNodeType.INTERCHANGE, -437.5, -8.0, RenderTier.T1),
        RailwayNode("PORTAL_NORTH", RailwayNodeType.PORTAL_EXISTING, 74.5, -1928.0, RenderTier.T1),
        RailwayNode("PORTAL_EAST", RailwayNodeType.PORTAL_EXISTING, 1994.5, -72.0, RenderTier.T1),
        RailwayNode("PORTAL_SOUTH_FUTURE", RailwayNodeType.PORTAL_FUTURE, 10.5, 1912.0, RenderTier.T1),
        RailwayNode("PORTAL_WEST_EXPANSION", RailwayNodeType.PORTAL_FUTURE, -1845.5, -8.0, RenderTier.T1),
        RailwayNode("GRAND_INDUSTRIAL_HALL", RailwayNodeType.LANDMARK, -1269.5, -1352.0, RenderTier.T1),
        RailwayNode("FREIGHT_CATHEDRAL", RailwayNodeType.KEY_FACILITY, -693.5, -904.0, RenderTier.T1),
        RailwayNode("TURBINE_POWER_COMPLEX", RailwayNodeType.KEY_FACILITY, -1653.5, -1736.0, RenderTier.T1),
        RailwayNode("VENT_MEGA_CHIMNEY", RailwayNodeType.KEY_FACILITY, -181.5, -1736.0, RenderTier.T1),
        RailwayNode("VENT_MEGA_CHIMNEY_T3", RailwayNodeType.KEY_FACILITY, -181.5, -1736.0, RenderTier.T3),
        RailwayNode("RESERVOIR_COMPLEX", RailwayNodeType.LANDMARK, 1034.5, -1416.0, RenderTier.T1),
        RailwayNode("RESERVOIR_T2", RailwayNodeType.KEY_FACILITY, 1098.5, -1416.0, RenderTier.T2),
        RailwayNode("DROWNED_INTERCHANGE", RailwayNodeType.INTERCHANGE, 330.5, -648.0, RenderTier.T1),
        RailwayNode("AQUIFER_DAM_SPILLWAY", RailwayNodeType.KEY_FACILITY, 1610.5, -1672.0, RenderTier.T2),
        RailwayNode("SUNKEN_WATER_CONTROL", RailwayNodeType.KEY_FACILITY, 1546.5, -904.0, RenderTier.T2),
        RailwayNode("SUBMERGED_FREIGHT_PORT", RailwayNodeType.DEPOT, 1290.5, -584.0, RenderTier.T2),
        RailwayNode("TRANSIT_SPIRE", RailwayNodeType.INTERCHANGE, 1034.5, -8.0, RenderTier.T1),
        RailwayNode("TRANSIT_SPIRE_T4", RailwayNodeType.INTERCHANGE, 1034.5, -8.0, RenderTier.T4),
        RailwayNode("BUNKER_CORE", RailwayNodeType.LANDMARK, 1482.5, 760.0, RenderTier.T3),
        RailwayNode("BUNKER_CORE_T4", RailwayNodeType.LANDMARK, 1482.5, 824.0, RenderTier.T4),
        RailwayNode("FAULTLINE_CAVERN", RailwayNodeType.LANDMARK, 842.5, 1016.0, RenderTier.T2),
        RailwayNode("FAULTLINE_CAVERN_T3", RailwayNodeType.LANDMARK, 842.5, 1016.0, RenderTier.T3),
        RailwayNode("DEEP_CONTAINMENT_LAB", RailwayNodeType.KEY_FACILITY, 1610.5, 1528.0, RenderTier.T4),
        RailwayNode("UNDERGROUND_CITADEL", RailwayNodeType.LANDMARK, -245.5, 1208.0, RenderTier.T1),
        RailwayNode("UNDERGROUND_CITADEL_T2", RailwayNodeType.LANDMARK, -245.5, 1208.0, RenderTier.T2),
        RailwayNode("BURIED_CIVIC_ARCHIVE", RailwayNodeType.LANDMARK, -629.5, 1528.0, RenderTier.T1),
        RailwayNode("KARST_CATHEDRAL_CHAMBER", RailwayNodeType.LANDMARK, 266.5, 1528.0, RenderTier.T2),
        RailwayNode("WEST_RAIL_MARSHALLING_YARD", RailwayNodeType.DEPOT, -1653.5, 120.0, RenderTier.T1),
        RailwayNode("COLLAPSED_TRI_JUNCTION", RailwayNodeType.INTERCHANGE, -629.5, -8.0, RenderTier.T1),
        RailwayNode("SUB_PLATFORM_DEPOT", RailwayNodeType.DEPOT, -1077.5, 632.0, RenderTier.T1),
        RailwayNode("ACOUSTIC_LISTENING_GALLERY", RailwayNodeType.KEY_FACILITY, -1653.5, 1400.0, RenderTier.T3)
    )

    val routes: List<RailwayEdge> = listOf(
        RailwayEdge("R_MAIN_N", RouteType.METRO_MAIN, "CENTRAL_METRO_STATION", "NORTH_JUNCTION", listOf(0 to -1, 0 to -14), 832.0, 0.0, "BUS_HUB_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_E", RouteType.METRO_MAIN, "CENTRAL_METRO_STATION", "INT_EAST", listOf(0 to 0, 8 to 0), 512.0, 0.0, "BUS_HUB_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_NE", RouteType.METRO_MAIN, "NORTH_JUNCTION", "RESERVOIR_TERMINAL", listOf(0 to -14, 6 to -14, 6 to -20, 14 to -20), 1280.0, 0.5, "BUS_FLOOD_NORTH", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_NW", RouteType.METRO_MAIN, "NORTH_JUNCTION", "INDUSTRIAL_DEPOT", listOf(0 to -14, -10 to -14, -10 to -20, -18 to -20), 1536.0, 0.4, "BUS_IND_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_EB", RouteType.METRO_MAIN, "INT_EAST", "BUNKER_GATE", listOf(8 to 0, 12 to 0, 12 to 8, 18 to 8), 1152.0, 0.8, "BUS_BUNKER_MAIN", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_SW_LOOP", RouteType.METRO_MAIN, "CENTRAL_METRO_STATION", "BURIED_CITY_PLAZA", listOf(-1 to 1, -4 to 1, -4 to 16), 1152.0, 0.3, "BUS_CITY_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_IND_SW", RouteType.METRO_MAIN, "INDUSTRIAL_DEPOT", "INT_WEST", listOf(-18 to -20, -18 to -6, -8 to -6, -8 to 0), 1920.0, 0.6, "BUS_ABN_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_W_HUB", RouteType.METRO_MAIN, "CENTRAL_METRO_STATION", "INT_WEST", listOf(-1 to 0, -8 to 0), 448.0, 0.2, "BUS_HUB_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_CITY_BNK", RouteType.METRO_MAIN, "BURIED_CITY_PLAZA", "BUNKER_GATE", listOf(-4 to 16, 8 to 16, 8 to 12, 18 to 12, 18 to 8), 1920.0, 0.7, "BUS_CITY_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_RES_EAST", RouteType.METRO_MAIN, "RESERVOIR_TERMINAL", "INT_EAST", listOf(14 to -20, 14 to -8, 8 to -8, 8 to 0), 1664.0, 0.6, "BUS_FLOOD_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_MAIN_SPIRE", RouteType.METRO_MAIN, "INT_EAST", "TRANSIT_SPIRE", listOf(8 to 0, 15 to 0), 448.0, 0.0, "BUS_SPIRE_SPINE", RouteStatus.ACTIVE),
        RailwayEdge("R_CARGO_IND", RouteType.CARGO_ROUTE, "TURBINE_POWER_COMPLEX", "GRAND_INDUSTRIAL_HALL", listOf(-27 to -27, -21 to -27, -21 to -21), 768.0, 1.2, "BUS_IND_GEN", RouteStatus.ACTIVE),
        RailwayEdge("R_CARGO_YARD", RouteType.CARGO_ROUTE, "GRAND_INDUSTRIAL_HALL", "FREIGHT_CATHEDRAL", listOf(-21 to -21, -12 to -21, -12 to -14), 1024.0, 0.8, "BUS_IND_CARGO", RouteStatus.ACTIVE),
        RailwayEdge("R_CARGO_SPIRE", RouteType.CARGO_ROUTE, "FREIGHT_CATHEDRAL", "TRANSIT_SPIRE", listOf(-12 to -14, 1 to -14, 1 to -3, 15 to -3, 15 to -1), 2560.0, 0.5, "BUS_IND_CARGO", RouteStatus.ACTIVE),
        RailwayEdge("R_CARGO_PORT", RouteType.CARGO_ROUTE, "TRANSIT_SPIRE", "SUBMERGED_FREIGHT_PORT", listOf(15 to -1, 19 to -1, 19 to -9), 768.0, 1.8, "BUS_FLOOD_PORT", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_N_PORTAL", RouteType.RAIL_SECONDARY, "NORTH_JUNCTION", "PORTAL_NORTH", listOf(0 to -14, 0 to -30), 1024.0, 0.0, "BUS_HUB_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_E_PORTAL", RouteType.RAIL_SECONDARY, "INT_EAST", "PORTAL_EAST", listOf(8 to 0, 15 to 0, 15 to -1, 30 to -1), 1472.0, 0.0, "BUS_SPIRE_SPINE", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_DROWNED", RouteType.RAIL_SECONDARY, "NORTH_JUNCTION", "DROWNED_INTERCHANGE", listOf(0 to -14, 4 to -14, 4 to -10), 512.0, 1.4, "BUS_FLOOD_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_DROWNED_E", RouteType.RAIL_SECONDARY, "DROWNED_INTERCHANGE", "INT_EAST", listOf(4 to -10, 8 to -10, 8 to 0), 896.0, 1.4, "BUS_FLOOD_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_WEST_YARD", RouteType.RAIL_SECONDARY, "INT_WEST", "WEST_RAIL_MARSHALLING_YARD", listOf(-8 to 0, -14 to 0, -14 to 2, -27 to 2), 1344.0, 0.4, "BUS_ABN_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SEC_WEST_EXP", RouteType.SERVICE_TUNNEL, "WEST_RAIL_MARSHALLING_YARD", "PORTAL_WEST_EXPANSION", listOf(-27 to 2, -30 to 2, -30 to 0), 320.0, 0.2, "BUS_ABN_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_UNDERPASS", RouteType.SERVICE_TUNNEL, "CENTRAL_METRO_STATION", "SUB_PLATFORM_DEPOT", listOf(-1 to 0, -4 to 0, -4 to 10, -18 to 10), 1728.0, 2.2, "BUS_ABN_SOUTH", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_DEPOT_YARD", RouteType.SERVICE_TUNNEL, "SUB_PLATFORM_DEPOT", "WEST_RAIL_MARSHALLING_YARD", listOf(-18 to 10, -27 to 10, -27 to 2), 1088.0, 1.5, "BUS_ABN_SOUTH", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_VENT", RouteType.SERVICE_TUNNEL, "NORTH_JUNCTION", "VENT_MEGA_CHIMNEY", listOf(0 to -14, -4 to -14, -4 to -27), 1088.0, 0.3, "BUS_IND_VENT", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_DAM", RouteType.SERVICE_TUNNEL, "RESERVOIR_COMPLEX", "AQUIFER_DAM_SPILLWAY", listOf(16 to -22, 24 to -22, 24 to -26), 768.0, 1.6, "BUS_FLOOD_DAM", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_WATER", RouteType.SERVICE_TUNNEL, "SUBMERGED_FREIGHT_PORT", "SUNKEN_WATER_CONTROL", listOf(19 to -9, 23 to -9, 23 to -14), 576.0, 1.0, "BUS_FLOOD_EAST", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_RES_LINK", RouteType.SERVICE_TUNNEL, "RESERVOIR_TERMINAL", "RESERVOIR_COMPLEX", listOf(14 to -20, 15 to -22), 143.1, 0.6, "BUS_FLOOD_NORTH", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_IND_HALL", RouteType.SERVICE_TUNNEL, "INDUSTRIAL_DEPOT", "GRAND_INDUSTRIAL_HALL", listOf(-18 to -20, -21 to -21), 202.4, 0.3, "BUS_IND_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_CITY_CIT", RouteType.PEDESTRIAN_LINK, "BURIED_CITY_PLAZA", "UNDERGROUND_CITADEL", listOf(-4 to 16, -5 to 19), 202.4, 0.8, "BUS_CITY_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_ARCHIVE", RouteType.PEDESTRIAN_LINK, "UNDERGROUND_CITADEL", "BURIED_CIVIC_ARCHIVE", listOf(-5 to 19, -11 to 19, -11 to 24), 704.0, 1.1, "BUS_CITY_WEST", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_KARST", RouteType.PEDESTRIAN_LINK, "UNDERGROUND_CITADEL", "KARST_CATHEDRAL_CHAMBER", listOf(-5 to 19, 3 to 19, 3 to 24), 832.0, 2.1, "BUS_CITY_EAST", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_FAULT", RouteType.SERVICE_TUNNEL, "BURIED_CITY_PLAZA", "FAULTLINE_CAVERN", listOf(-4 to 16, 12 to 16), 1024.0, 3.2, "BUS_BUNKER_RIFT", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_FAULT_BNK", RouteType.SERVICE_TUNNEL, "FAULTLINE_CAVERN", "BUNKER_GATE", listOf(12 to 16, 18 to 16, 18 to 8), 896.0, 2.8, "BUS_BUNKER_RIFT", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_ACOUSTIC", RouteType.SERVICE_TUNNEL, "SUB_PLATFORM_DEPOT", "ACOUSTIC_LISTENING_GALLERY", listOf(-18 to 10, -27 to 10, -27 to 22), 1344.0, 3.6, "BUS_ABN_DEEP", RouteStatus.ACTIVE),
        RailwayEdge("R_EVAC_S_PORTAL", RouteType.EVACUATION_ROUTE, "UNDERGROUND_CITADEL", "PORTAL_SOUTH_FUTURE", listOf(-5 to 19, -1 to 19, -1 to 30), 960.0, 0.4, "BUS_CITY_CORE", RouteStatus.ACTIVE),
        RailwayEdge("R_EVAC_TRI_COLLAPSE", RouteType.RESTRICTED_ACCESS, "INT_WEST", "COLLAPSED_TRI_JUNCTION", listOf(-8 to 0, -11 to 0), 192.0, 0.0, "BUS_ABN_CORE", RouteStatus.COLLAPSED),
        RailwayEdge("R_REST_SIPHON", RouteType.RESTRICTED_ACCESS, "RESERVOIR_T2", "BUNKER_CORE_T4", listOf(16 to -22, 22 to -22, 22 to 12), 2560.0, 0.0, "BUS_FLOOD_EAST", RouteStatus.RESTRICTED),
        RailwayEdge("R_REST_BUNKER_LAB", RouteType.RESTRICTED_ACCESS, "BUNKER_CORE_T4", "DEEP_CONTAINMENT_LAB", listOf(22 to 13, 24 to 24), 715.5, 0.9, "BUS_BUNKER_LAB", RouteStatus.ACTIVE),
        RailwayEdge("R_SVC_GATE_CORE", RouteType.SERVICE_TUNNEL, "BUNKER_GATE", "BUNKER_CORE", listOf(18 to 8, 22 to 8, 22 to 12), 512.0, 3.9, "BUS_BUNKER_MAIN", RouteStatus.ACTIVE)
    )

    val barriers: List<GeographicBarrier> = listOf(
        GeographicBarrier("BAR_SOUTH_SHUTTER", "SEALED_BLAST_SHUTTER", 20.0, 36.0, "portal_south_unlocked"),
        GeographicBarrier("BAR_SIPHON_LOCK", "FLOODGATE_BULKHEAD", 1450.0, -760.0, "siphon_floodgate_open"),
        GeographicBarrier("BAR_SHEAR_RUBBLE", "COLLAPSED_RUBBLE", -580.0, -8.0, "tri_junction_upper_blocked"),
        GeographicBarrier("BAR_WEST_UNDERPASS_GATE", "SERVICE_AIRLOCK", -12.5, 0.0, "west_underpass_open")
    )

    val verticalLinks: List<VerticalConnection> get() = StratumSystem.verticalConnections

    val majorStations: List<RailwayNode>
        get() = nodes.filter { it.type == RailwayNodeType.MAJOR_STATION }

    private val nodeById: Map<String, RailwayNode> = LinkedHashMap<String, RailwayNode>().apply {
        for (n in nodes) put(n.id, n)
    }

    fun getNode(id: String): RailwayNode? = nodeById[id]

    fun barrierIndexOneBased(id: String): Int =
        barriers.indexOfFirst { it.id == id }.let { if (it < 0) 0 else it + 1 }

    fun stationIndexOneBased(id: String): Int =
        majorStations.indexOfFirst { it.id == id }.let { if (it < 0) 0 else it + 1 }

    fun totalRouteMeters(): Double = routes.sumOf { it.computedLengthMm() }.toDouble() / 1000.0
    fun metroMainMeters(): Double = routes.filter { it.type == RouteType.METRO_MAIN }.sumOf { it.computedLengthMm() }.toDouble() / 1000.0
    fun maxGradePct(): Double = routes.maxOf { kotlin.math.abs(it.maxGradePct) }

    fun analyzeTopology(): GraphTopologyReport {
        val nodeIds = nodes.map { it.id }.sorted()
        val horizEdges = routes.map { Triple(it.routeId, it.fromNode, it.toNode) }
        val activeVertEdges = StratumSystem.activeConnections.map { Triple(it.id, it.fromNode, it.toNode) }
        val fullEdges = horizEdges + activeVertEdges

        val pHoriz = connectedComponents(nodeIds, horizEdges).size
        val muHoriz = horizEdges.size - nodeIds.size + pHoriz

        val pFull = connectedComponents(nodeIds, fullEdges).size
        val muFull = fullEdges.size - nodeIds.size + pFull

        val nonRestricted = routes.filter { it.type != RouteType.RESTRICTED_ACCESS && it.status != RouteStatus.COLLAPSED }
            .map { Triple(it.routeId, it.fromNode, it.toNode) } + activeVertEdges
        val compsNoRest = connectedComponents(nodeIds, nonRestricted)
        val hubComp = compsNoRest.firstOrNull { "CENTRAL_METRO_STATION" in it } ?: emptySet()
        val isolatedMajors = majorStations.map { it.id }.filter { it !in hubComp }.sorted()

        val verticalIds = StratumSystem.activeConnections.map { it.id }.toSet()
        val (bridges, aps) = findBridgesAndArticulationPoints(nodeIds, fullEdges, verticalIds)

        // Single-edge dependency audit for every MAJOR_STATION pair vs CENTRAL_METRO_STATION
        val criticalStationEdges = LinkedHashMap<String, List<String>>()
        for (station in majorStations) {
            if (station.id == "CENTRAL_METRO_STATION") continue
            val critical = ArrayList<String>()
            for ((eid, _, _) in fullEdges) {
                val filtered = fullEdges.filter { it.first != eid }
                val reachable = bfsReachable("CENTRAL_METRO_STATION", nodeIds, filtered)
                if (station.id !in reachable) critical.add(eid)
            }
            criticalStationEdges[station.id] = critical.sorted()
        }

        return GraphTopologyReport(
            horizontalV = nodeIds.size,
            horizontalE = horizEdges.size,
            horizontalP = pHoriz,
            horizontalMu = muHoriz,
            fullV = nodeIds.size,
            fullE = fullEdges.size,
            fullP = pFull,
            fullMu = muFull,
            restrictedRemovedP = compsNoRest.size,
            isolatedMajorStations = isolatedMajors,
            bridgesFull = bridges,
            articulationPointsFull = aps,
            criticalStationSingleEdges = criticalStationEdges
        )
    }

    /**
     * Find all graph bridges when restricted/collapsed routes are excluded (surfaces VL_RESERVOIR_STAIRS & VL_BUNKER_LIFT too).
     */
    fun findBridgesWithoutRestricted(): List<GraphBridgeInfo> {
        val nodeIds = nodes.map { it.id }.sorted()
        val edges = routes.filter { it.type != RouteType.RESTRICTED_ACCESS && it.status != RouteStatus.COLLAPSED }
            .map { Triple(it.routeId, it.fromNode, it.toNode) } +
            StratumSystem.activeConnections.map { Triple(it.id, it.fromNode, it.toNode) }
        val verticalIds = StratumSystem.activeConnections.map { it.id }.toSet()
        return findBridgesAndArticulationPoints(nodeIds, edges, verticalIds).first
    }

    /**
     * Deterministic shortest node route via BFS (edge count, tie-break by sorted node/edge ID).
     */
    fun findRoutePath(fromNodeId: String, toNodeId: String, allowRestricted: Boolean = false): List<String>? {
        if (fromNodeId == toNodeId) return listOf(fromNodeId)
        if (fromNodeId !in nodeById || toNodeId !in nodeById) return null
        val adj = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (n in nodes) adj[n.id] = ArrayList()
        for (r in routes) {
            if (r.status == RouteStatus.COLLAPSED) continue
            if (!allowRestricted && r.type == RouteType.RESTRICTED_ACCESS) continue
            adj.getValue(r.fromNode).add(r.toNode to r.routeId)
            adj.getValue(r.toNode).add(r.fromNode to r.routeId)
        }
        for (vc in StratumSystem.activeConnections) {
            adj.getValue(vc.fromNode).add(vc.toNode to vc.id)
            adj.getValue(vc.toNode).add(vc.fromNode to vc.id)
        }
        for (list in adj.values) list.sortWith(compareBy({ it.first }, { it.second }))

        val queue = ArrayDeque<String>()
        val parent = LinkedHashMap<String, String?>()
        queue.addLast(fromNodeId)
        parent[fromNodeId] = null
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == toNodeId) {
                val path = ArrayList<String>()
                var step: String? = cur
                while (step != null) {
                    path.add(step)
                    step = parent[step]
                }
                path.reverse()
                return path
            }
            for ((nb, _) in adj.getValue(cur)) {
                if (nb !in parent) {
                    parent[nb] = cur
                    queue.addLast(nb)
                }
            }
        }
        return null
    }

    private fun connectedComponents(
        sortedNodes: List<String>,
        edges: List<Triple<String, String, String>>
    ): List<Set<String>> {
        val adj = LinkedHashMap<String, MutableList<String>>()
        for (n in sortedNodes) adj[n] = ArrayList()
        for ((_, u, v) in edges) {
            adj.getValue(u).add(v)
            adj.getValue(v).add(u)
        }
        for (list in adj.values) list.sort()
        val visited = LinkedHashSet<String>()
        val comps = ArrayList<Set<String>>()
        for (n in sortedNodes) {
            if (n in visited) continue
            val q = ArrayDeque<String>()
            val comp = LinkedHashSet<String>()
            q.addLast(n)
            visited.add(n)
            while (q.isNotEmpty()) {
                val cur = q.removeFirst()
                comp.add(cur)
                for (nb in adj.getValue(cur)) {
                    if (visited.add(nb)) q.addLast(nb)
                }
            }
            comps.add(comp)
        }
        return comps
    }

    private fun bfsReachable(
        start: String,
        sortedNodes: List<String>,
        edges: List<Triple<String, String, String>>
    ): Set<String> {
        val adj = LinkedHashMap<String, MutableList<String>>()
        for (n in sortedNodes) adj[n] = ArrayList()
        for ((_, u, v) in edges) {
            adj.getValue(u).add(v)
            adj.getValue(v).add(u)
        }
        val visited = LinkedHashSet<String>()
        val q = ArrayDeque<String>()
        q.addLast(start)
        visited.add(start)
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            for (nb in adj.getValue(cur)) {
                if (visited.add(nb)) q.addLast(nb)
            }
        }
        return visited
    }

    private fun findBridgesAndArticulationPoints(
        sortedNodes: List<String>,
        edges: List<Triple<String, String, String>>,
        verticalIds: Set<String>
    ): Pair<List<GraphBridgeInfo>, List<String>> {
        val adj = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (n in sortedNodes) adj[n] = ArrayList()
        for ((eid, u, v) in edges) {
            adj.getValue(u).add(v to eid)
            adj.getValue(v).add(u to eid)
        }
        for (list in adj.values) list.sortWith(compareBy({ it.first }, { it.second }))

        val disc = LinkedHashMap<String, Int>()
        val low = LinkedHashMap<String, Int>()
        val aps = LinkedHashSet<String>()
        val bridges = ArrayList<GraphBridgeInfo>()
        var timer = 0

        fun dfs(u: String, parentEdge: String?) {
            disc[u] = timer
            low[u] = timer
            timer++
            var children = 0
            for ((v, eid) in adj.getValue(u)) {
                if (eid == parentEdge) continue
                if (v !in disc) {
                    children++
                    dfs(v, eid)
                    low[u] = minOf(low.getValue(u), low.getValue(v))
                    if (low.getValue(v) > disc.getValue(u)) {
                        bridges.add(GraphBridgeInfo(eid, u, v, eid in verticalIds))
                    }
                    if (parentEdge != null && low.getValue(v) >= disc.getValue(u)) {
                        aps.add(u)
                    }
                } else {
                    low[u] = minOf(low.getValue(u), disc.getValue(v))
                }
            }
            if (parentEdge == null && children > 1) aps.add(u)
        }

        for (n in sortedNodes) {
            if (n !in disc) dfs(n, null)
        }
        bridges.sortBy { it.edgeId }
        return bridges to aps.sorted()
    }
}
