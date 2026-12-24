package com.example.world.render

import com.example.world.blueprint.GeologyCatalog
import com.example.world.blueprint.GeologySample
import com.example.world.blueprint.LandmarkCatalog
import com.example.world.blueprint.LandmarkFootprint
import com.example.world.blueprint.LandmarkTier
import com.example.world.blueprint.RegionCatalog
import com.example.world.blueprint.RouteGraph
import com.example.world.infra.InfrastructureGraph

/**
 * Pure-Kotlin placement, chunk reservation, geology sampling, and Ring 0/1/2 resolution
 * across all 21 atlas landmarks. Zero Filament or Android dependencies.
 */
data class ResolvedLandmarkPlacement(
    val footprint: LandmarkFootprint,
    val centerWorldX: Double,
    val centerWorldZ: Double,
    val baseElevationY: Double,
    val primaryDepthM: Int,
    val geology: GeologySample,
    val architecture: RegionArchitecture,
    val adaptation: GeologyAdaptation,
    val connectedRouteIds: List<String>,
    val linkedInfraNodeIds: List<String>,
    val hasVerifiedBus: Boolean
) {
    val id: String get() = footprint.id
    val tier: LandmarkTier get() = footprint.tier
    val preservesExistingStation: Boolean get() = footprint.id == "CENTRAL_METRO_STATION"
}

object LandmarkPlacementResolver {

    const val RING_0_RADIUS_CHUNKS: Int = 2
    const val RING_1_RADIUS_CHUNKS: Int = 5

    private val infraNodeIdsByBus: Map<String, List<String>> by lazy {
        val g = InfrastructureGraph()
        g.nodes.groupBy({ it.busId }, { it.id })
    }

    private val allBusIds: Set<String> by lazy {
        InfrastructureGraph().buses.map { it.busId }.toSet()
    }

    val allPlacements: List<ResolvedLandmarkPlacement> by lazy {
        LandmarkCatalog.landmarks.map(::resolveSingle)
    }

    private val byId: Map<String, ResolvedLandmarkPlacement> by lazy {
        allPlacements.associateBy { it.id }
    }

    fun getById(id: String): ResolvedLandmarkPlacement? = byId[id]

    fun resolveSingle(lm: LandmarkFootprint): ResolvedLandmarkPlacement {
        val centerX = (lm.minWorldX + lm.maxWorldX) * 0.5
        val centerZ = (lm.minWorldZ + lm.maxWorldZ) * 0.5
        val centerCx = (lm.minCx + lm.maxCx) / 2
        val centerCz = (lm.minCz + lm.maxCz) / 2
        val depthM = (lm.minDepthM + lm.maxDepthM) / 2
        val geo = GeologyCatalog.sampleGeology(centerCx, centerCz, depthM)
        val arch = RegionArchitectureProfile.forRegion(lm.regionId)
        val adaptation = RegionArchitectureProfile.adaptToGeology(arch, geo)

        val connectedRoutes = RouteGraph.routes
            .filter { it.fromNode == lm.id || it.toNode == lm.id || it.fromNode.startsWith("${lm.id}_") || it.toNode.startsWith("${lm.id}_") }
            .map { it.routeId }
            .sorted()

        val linkedInfra = infraNodeIdsByBus[lm.powerBus].orEmpty().sorted()

        // Vertical datum: preserve Central Metro at y=0.0; anchor FAULTLINE_CAVERN to exact T2 physicalY (-12.0 m)
        val baseY = when (lm.id) {
            "CENTRAL_METRO_STATION" -> 0.0
            "FAULTLINE_CAVERN" -> com.example.world.blueprint.RenderTier.T2.physicalY
            else -> -((lm.minDepthM - 180).coerceAtLeast(0) / 100.0).coerceAtMost(12.0)
        }

        return ResolvedLandmarkPlacement(
            footprint = lm,
            centerWorldX = centerX,
            centerWorldZ = centerZ,
            baseElevationY = baseY,
            primaryDepthM = depthM,
            geology = geo,
            architecture = arch,
            adaptation = adaptation,
            connectedRouteIds = connectedRoutes,
            linkedInfraNodeIds = linkedInfra,
            hasVerifiedBus = lm.powerBus in allBusIds
        )
    }

    /**
     * Classifies a landmark's streaming ring from player chunk coordinate (cx, cz).
     * Never eagerly builds all 21 landmarks.
     */
    fun classifyRing(placement: ResolvedLandmarkPlacement, playerCx: Int, playerCz: Int): StreamingRing {
        val fp = placement.footprint
        val dx = when {
            playerCx < fp.minCx -> fp.minCx - playerCx
            playerCx > fp.maxCx -> playerCx - fp.maxCx
            else -> 0
        }
        val dz = when {
            playerCz < fp.minCz -> fp.minCz - playerCz
            playerCz > fp.maxCz -> playerCz - fp.maxCz
            else -> 0
        }
        val cheb = maxOf(dx, dz)
        return when {
            cheb <= RING_0_RADIUS_CHUNKS -> StreamingRing.RING_0_FULL
            cheb <= RING_1_RADIUS_CHUNKS -> StreamingRing.RING_1_SILHOUETTE
            else -> StreamingRing.RING_2_METADATA_ONLY
        }
    }

    fun landmarksInRing(playerCx: Int, playerCz: Int, ring: StreamingRing): List<ResolvedLandmarkPlacement> =
        allPlacements.filter { classifyRing(it, playerCx, playerCz) == ring }

    fun findUnintendedHorizontalOverlaps(): List<Pair<String, String>> {
        val overlaps = ArrayList<Pair<String, String>>()
        val list = LandmarkCatalog.landmarks
        for (i in list.indices) {
            for (j in i + 1 until list.size) {
                val a = list[i]
                val b = list[j]
                if (a.overlapsHorizontally(b) && a.overlapsDepth(b)) {
                    overlaps.add(a.id to b.id)
                }
            }
        }
        return overlaps
    }

    fun isChunkReservedForLandmark(cx: Int, cz: Int): String? =
        LandmarkCatalog.landmarks.firstOrNull { it.containsChunk(cx, cz) }?.id

    fun verifyRegionMembership(placement: ResolvedLandmarkPlacement): Boolean {
        if (placement.footprint.borderLandmark) return true
        val fp = placement.footprint
        val centerCx = (fp.minCx + fp.maxCx) / 2
        val centerCz = (fp.minCz + fp.maxCz) / 2
        return RegionCatalog.regionForChunk(centerCx, centerCz).id == fp.regionId
    }
}
