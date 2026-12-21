package com.example.game

import com.example.world.ChunkCoord
import com.example.world.ChunkLayoutGenerator
import com.example.world.LockedDoorPlacement
import com.example.world.blueprint.FixedQ16
import com.example.world.blueprint.RegionCatalog
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.RouteStatus
import com.example.world.blueprint.RouteType
import com.example.world.blueprint.StratumSystem
import com.example.world.render.LandmarkPlacementResolver

/**
 * Pure-Kotlin dual-scale map projection and transit eligibility model (zero android.* / Compose).
 * Reads exclusively from authoritative world registries:
 *   - RegionCatalog (A1..H8 sheets, 6 regions over 64x64 chunks)
 *   - RouteGraph (nodes, METRO_MAIN/secondary corridors, statuses)
 *   - LandmarkPlacementResolver (21 atlas landmarks)
 *   - StratumSystem (active vertical connections)
 */
enum class MapScaleMode {
    REGIONAL,
    LOCAL
}

enum class TransitEligibility {
    AVAILABLE,
    CURRENT,
    LOCKED,
    DISCONNECTED,
    MID_TRANSIT,
    DUPLICATE_REJECTED
}

data class SectorCellInfo(
    val sheetId: String,
    val col: Int, // 0..7 (A..H)
    val row: Int, // 0..7 (1..8)
    val dominantRegionId: String,
    val discoveredChunkCount: Int,
    val totalChunkCount: Int = 64,
    val landmarkCount: Int,
    val hasMajorStation: Boolean
) {
    val isDiscovered: Boolean get() = discoveredChunkCount > 0
}

data class MapLandmarkMarker(
    val id: String,
    val regionId: String,
    val sheetId: String,
    val worldX: Double,
    val worldZ: Double,
    val isMajorStation: Boolean,
    val isDiscovered: Boolean,
    val connectedRouteIds: List<String>
)

data class MapRouteSegment(
    val routeId: String,
    val fromNode: String,
    val toNode: String,
    val type: RouteType,
    val status: RouteStatus,
    val worldPoints: List<Pair<Double, Double>>,
    val highlighted: Boolean
)

data class MapVerticalMarker(
    val id: String,
    val fromNode: String,
    val toNode: String,
    val worldX: Double,
    val worldZ: Double,
    val powerBus: String
)

data class TransitDestinationState(
    val stationId: String,
    val displayName: String,
    val regionId: String,
    val sheetId: String,
    val dockLengthM: Double,
    val routeDistanceM: Double?,
    val eligibility: TransitEligibility,
    val reasonLabel: String
) {
    val canDepart: Boolean get() = eligibility == TransitEligibility.AVAILABLE
}

data class DualScaleMapSnapshot(
    val currentRegionId: String,
    val currentSheetId: String,
    val playerWorldX: Double,
    val playerWorldZ: Double,
    val playerYawRad: Float,
    val sectors: List<SectorCellInfo>,
    val landmarks: List<MapLandmarkMarker>,
    val routes: List<MapRouteSegment>,
    val verticalLinks: List<MapVerticalMarker>,
    val loadedDoors: List<LockedDoorPlacement>,
    val lockedDoorStates: Map<String, Boolean>,
    val discoveredChunksCount: Int
)

object DualScaleMapModel {
    const val WORLD_MIN_X = ChunkLayoutGenerator.TUNNEL_ORIGIN_X + FixedQ16.CX_MIN * ChunkLayoutGenerator.CHUNK_SIZE
    const val WORLD_MAX_X = ChunkLayoutGenerator.TUNNEL_ORIGIN_X + (FixedQ16.CX_MAX + 1) * ChunkLayoutGenerator.CHUNK_SIZE
    const val WORLD_MIN_Z = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + FixedQ16.CZ_MIN * ChunkLayoutGenerator.CHUNK_SIZE
    const val WORLD_MAX_Z = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + (FixedQ16.CZ_MAX + 1) * ChunkLayoutGenerator.CHUNK_SIZE
    const val SHEET_GRID_DIM = 8

    fun sheetIdForWorldPos(worldX: Double, worldZ: Double): String {
        val c = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        return RegionCatalog.sheetIdFor(c.cx, c.cz)
    }

    fun normalizeWorldToUnit(worldX: Double, worldZ: Double): Pair<Float, Float> {
        val u = ((worldX - WORLD_MIN_X) / (WORLD_MAX_X - WORLD_MIN_X)).toFloat().coerceIn(0f, 1f)
        val v = ((worldZ - WORLD_MIN_Z) / (WORLD_MAX_Z - WORLD_MIN_Z)).toFloat().coerceIn(0f, 1f)
        return u to v
    }

    fun parseChunkCoords(keys: Set<String>): Set<ChunkCoord> {
        val out = HashSet<ChunkCoord>(keys.size)
        for (k in keys) {
            val comma = k.indexOf(',')
            if (comma <= 0 || comma >= k.lastIndex) continue
            val cx = k.substring(0, comma).toIntOrNull() ?: continue
            val cz = k.substring(comma + 1).toIntOrNull() ?: continue
            out.add(ChunkCoord(cx, cz))
        }
        return out
    }

    fun buildSnapshot(
        playerWorldX: Double,
        playerWorldZ: Double,
        playerYawRad: Float,
        discoveredChunks: Set<ChunkCoord>,
        loadedDoors: List<LockedDoorPlacement>,
        lockedDoorStates: Map<String, Boolean>,
        highlightedRouteId: String? = null
    ): DualScaleMapSnapshot {
        val playerChunk = ChunkLayoutGenerator.chunkCoordForWorldPos(playerWorldX, playerWorldZ)
        val currentRegion = RegionCatalog.regionForChunk(playerChunk.cx, playerChunk.cz).id
        val currentSheet = RegionCatalog.sheetIdFor(playerChunk.cx, playerChunk.cz)

        // Pre-count discovered chunks per A1..H8 sheet
        val discoveredBySheet = HashMap<String, Int>()
        for (cc in discoveredChunks) {
            val sid = RegionCatalog.sheetIdFor(cc.cx, cc.cz)
            discoveredBySheet[sid] = (discoveredBySheet[sid] ?: 0) + 1
        }

        val majorIds = RouteGraph.majorStations.map { it.id }.toSet()
        val landmarkMarkers = LandmarkPlacementResolver.allPlacements.map { p ->
            val cc = ChunkLayoutGenerator.chunkCoordForWorldPos(p.centerWorldX, p.centerWorldZ)
            val sheet = RegionCatalog.sheetIdFor(cc.cx, cc.cz)
            val discovered = discoveredChunks.any { it.cx in (p.footprint.minCx - 1)..(p.footprint.maxCx + 1) && it.cz in (p.footprint.minCz - 1)..(p.footprint.maxCz + 1) } ||
                p.id == "CENTRAL_METRO_STATION"
            MapLandmarkMarker(
                id = p.id,
                regionId = p.footprint.regionId,
                sheetId = sheet,
                worldX = p.centerWorldX,
                worldZ = p.centerWorldZ,
                isMajorStation = p.id in majorIds,
                isDiscovered = discovered,
                connectedRouteIds = p.connectedRouteIds
            )
        }

        val landmarksBySheet = landmarkMarkers.groupBy { it.sheetId }
        val sectors = ArrayList<SectorCellInfo>(64)
        for (row in 0 until SHEET_GRID_DIM) {
            for (col in 0 until SHEET_GRID_DIM) {
                val baseCx = FixedQ16.CX_MIN + col * 8
                val baseCz = FixedQ16.CZ_MIN + row * 8
                val sheetId = "${('A'.code + col).toChar()}${row + 1}"
                val domRegion = RegionCatalog.regionForChunk(baseCx + 4, baseCz + 4).id
                val lmList = landmarksBySheet[sheetId].orEmpty()
                sectors.add(
                    SectorCellInfo(
                        sheetId = sheetId,
                        col = col,
                        row = row,
                        dominantRegionId = domRegion,
                        discoveredChunkCount = discoveredBySheet[sheetId] ?: 0,
                        landmarkCount = lmList.size,
                        hasMajorStation = lmList.any { it.isMajorStation }
                    )
                )
            }
        }

        val routes = RouteGraph.routes.map { r ->
            val pts = r.waypointsChunk.map { (cx, cz) ->
                (ChunkLayoutGenerator.TUNNEL_ORIGIN_X + (cx + 0.5) * ChunkLayoutGenerator.CHUNK_SIZE) to
                    (ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + (cz + 0.5) * ChunkLayoutGenerator.CHUNK_SIZE)
            }
            MapRouteSegment(
                routeId = r.routeId,
                fromNode = r.fromNode,
                toNode = r.toNode,
                type = r.type,
                status = r.status,
                worldPoints = pts,
                highlighted = r.routeId == highlightedRouteId
            )
        }

        val verticalMarkers = StratumSystem.activeConnections.mapNotNull { vl ->
            val node = RouteGraph.getNode(vl.fromNode) ?: return@mapNotNull null
            MapVerticalMarker(
                id = vl.id,
                fromNode = vl.fromNode,
                toNode = vl.toNode,
                worldX = node.worldX,
                worldZ = node.worldZ,
                powerBus = vl.powerBus
            )
        }

        return DualScaleMapSnapshot(
            currentRegionId = currentRegion,
            currentSheetId = currentSheet,
            playerWorldX = playerWorldX,
            playerWorldZ = playerWorldZ,
            playerYawRad = playerYawRad,
            sectors = sectors,
            landmarks = landmarkMarkers,
            routes = routes,
            verticalLinks = verticalMarkers,
            loadedDoors = loadedDoors,
            lockedDoorStates = lockedDoorStates,
            discoveredChunksCount = discoveredChunks.size
        )
    }

    /**
     * Computes authoritative METRO_MAIN route reachability & eligibility for all 6 major stations.
     * Rejects current station, locked stations, disconnected stations, mid-transit state,
     * and rapid duplicate requests.
     */
    fun buildTransitDestinations(
        currentStationId: String,
        isTransitActive: Boolean,
        lockedStationIds: Set<String> = emptySet(),
        blockedRouteIds: Set<String> = emptySet(),
        inFlightRequest: Boolean = false
    ): List<TransitDestinationState> {
        val distances = computeMetroMainDistances(currentStationId, blockedRouteIds)
        return RouteGraph.majorStations.map { st ->
            val cc = ChunkLayoutGenerator.chunkCoordForWorldPos(st.worldX, st.worldZ)
            val regionId = RegionCatalog.regionForChunk(cc.cx, cc.cz).id
            val sheetId = RegionCatalog.sheetIdFor(cc.cx, cc.cz)
            val dist = distances[st.id]

            val (eligibility, reason) = when {
                isTransitActive -> TransitEligibility.MID_TRANSIT to "IN TRANSIT"
                inFlightRequest -> TransitEligibility.DUPLICATE_REJECTED to "BUSY"
                st.id == currentStationId -> TransitEligibility.CURRENT to "CURRENT"
                st.id in lockedStationIds -> TransitEligibility.LOCKED to "LOCKED"
                dist == null -> TransitEligibility.DISCONNECTED to "NO ROUTE"
                else -> TransitEligibility.AVAILABLE to "READY"
            }

            TransitDestinationState(
                stationId = st.id,
                displayName = formatLabel(st.id),
                regionId = regionId,
                sheetId = sheetId,
                dockLengthM = st.dockClearLengthM,
                routeDistanceM = dist,
                eligibility = eligibility,
                reasonLabel = reason
            )
        }
    }

    fun evaluateSelection(
        targetStationId: String,
        currentStationId: String,
        isTransitActive: Boolean,
        lockedStationIds: Set<String> = emptySet(),
        blockedRouteIds: Set<String> = emptySet(),
        inFlightRequest: Boolean = false
    ): TransitEligibility {
        val list = buildTransitDestinations(
            currentStationId = currentStationId,
            isTransitActive = isTransitActive,
            lockedStationIds = lockedStationIds,
            blockedRouteIds = blockedRouteIds,
            inFlightRequest = inFlightRequest
        )
        return list.firstOrNull { it.stationId == targetStationId }?.eligibility
            ?: TransitEligibility.DISCONNECTED
    }

    fun formatLabel(id: String): String =
        id.replace('_', ' ')

    private fun computeMetroMainDistances(
        startId: String,
        blockedRouteIds: Set<String>
    ): Map<String, Double> {
        val adj = HashMap<String, MutableList<Pair<String, Double>>>()
        for (r in RouteGraph.routes) {
            if (r.type != RouteType.METRO_MAIN) continue
            if (r.status == RouteStatus.COLLAPSED) continue
            if (r.routeId in blockedRouteIds) continue
            val len = r.computedLengthM()
            adj.getOrPut(r.fromNode) { ArrayList() }.add(r.toNode to len)
            adj.getOrPut(r.toNode) { ArrayList() }.add(r.fromNode to len)
        }
        val best = HashMap<String, Double>()
        val queue = ArrayDeque<Pair<String, Double>>()
        best[startId] = 0.0
        queue.addLast(startId to 0.0)
        while (queue.isNotEmpty()) {
            val (cur, d) = queue.removeFirst()
            val curBest = best[cur] ?: Double.POSITIVE_INFINITY
            if (d > curBest + 1e-6) continue
            for ((nb, w) in adj[cur].orEmpty()) {
                val nd = d + w
                if (nd < (best[nb] ?: Double.POSITIVE_INFINITY)) {
                    best[nb] = nd
                    queue.addLast(nb to nd)
                }
            }
        }
        return best
    }
}
