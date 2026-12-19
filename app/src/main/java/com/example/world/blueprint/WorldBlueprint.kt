package com.example.world.blueprint

import java.security.MessageDigest
import java.util.Locale

enum class WorldGenerationVersion(val code: Int) {
    LEGACY_STAGE2(0),
    UNI4V_BLUEPRINT_V1(1)
}

data class WorldBounds(
    val minX: Double,
    val maxX: Double,
    val minZ: Double,
    val maxZ: Double,
    val minCx: Int,
    val maxCx: Int,
    val minCz: Int,
    val maxCz: Int
)

/**
 * Immutable authoritative deterministic universe blueprint rooted in [persistentWorldSeed].
 * Pure Kotlin (Java 11 compatible, zero android.* / Filament / float-trig imports).
 */
class WorldBlueprint internal constructor(
    val persistentWorldSeed: Long,
    val version: WorldGenerationVersion,
    val bounds: WorldBounds,
    val regions: List<RegionDefinition>,
    val geology: List<GeologicalVolume>,
    val landmarks: List<LandmarkFootprint>,
    val nodes: List<RailwayNode>,
    val routes: List<RailwayEdge>,
    val verticalLinks: List<VerticalConnection>,
    val barriers: List<GeographicBarrier>,
    val reservations: ReservationRaster,
    val topologyReport: GraphTopologyReport,
    val regionCounts: Map<String, Int>,
    val regionRowMajorSha256: String,
    val fingerprintSha256: String
) {
    val shortFingerprint: String
        get() = fingerprintSha256.take(16)

    fun regionForChunk(cx: Int, cz: Int): RegionDefinition = RegionCatalog.regionForChunk(cx, cz)
    fun geologyAt(cx: Int, cz: Int, depthM: Int): GeologySample = GeologyCatalog.sampleGeology(cx, cz, depthM)
    fun landmarkAt(tier: RenderTier, cx: Int, cz: Int): LandmarkFootprint? = LandmarkCatalog.landmarkAt(tier, cx, cz)
    fun sheetIdFor(cx: Int, cz: Int): String = RegionCatalog.sheetIdFor(cx, cz)

    /**
     * Generates a full deterministic ASCII atlas report from the ACTUAL blueprint data (Locale.ROOT, LF newlines).
     */
    fun exportAsciiAtlasReport(): String = buildString {
        appendLine("=== PROJECT: UNKNOWN | UNI 4v GENERATED WORLD ATLAS ===")
        appendLine("SEED=0x${persistentWorldSeed.toULong().toString(16).uppercase(Locale.ROOT)}")
        appendLine("WORLD_GEN_VERSION=${version.name}(${version.code})")
        appendLine("BLUEPRINT_FINGERPRINT_SHA256=$fingerprintSha256")
        appendLine("REGION_ROW_MAJOR_SHA256=$regionRowMajorSha256")
        appendLine(
            String.format(
                Locale.ROOT,
                "BOUNDS_X=[%.1f, %.1f] BOUNDS_Z=[%.1f, %.1f] AREA_KM2=%.6f",
                bounds.minX, bounds.maxX, bounds.minZ, bounds.maxZ,
                ((bounds.maxX - bounds.minX) * (bounds.maxZ - bounds.minZ)) / 1_000_000.0
            )
        )
        appendLine("RASTER_BYTES=${reservations.allocatedBytes()} (${reservations.bytesPerCell} B/cell)")
        appendLine()
        appendLine("--- REGION HISTOGRAM ---")
        for ((rid, cnt) in regionCounts) {
            appendLine(String.format(Locale.ROOT, "  %-24s : %4d chunks (%.6f km2)", rid, cnt, cnt * 4096.0 / 1_000_000.0))
        }
        appendLine()
        appendLine("--- GEOLOGY SUMMARY (${geology.size}) ---")
        for (g in geology) {
            appendLine("  ${g.geoId} | ${g.lithology.id} | ${g.minDepthM}-${g.maxDepthM}m | ${g.stability.id} | water=${g.waterTableQ16} | stress=${g.faultStressQ16}")
        }
        appendLine()
        appendLine("--- LANDMARK REGISTRY (${landmarks.size}) ---")
        for (lm in landmarks) {
            appendLine("  ${lm.id} | ${lm.tier.id} | ${lm.regionId} | cx=[${lm.minCx},${lm.maxCx}] cz=[${lm.minCz},${lm.maxCz}] | ${lm.minDepthM}-${lm.maxDepthM}m | ${lm.powerBus}")
        }
        appendLine()
        appendLine("--- RAILWAY TOPOLOGY ---")
        appendLine("  HORIZONTAL: V=${topologyReport.horizontalV} E=${topologyReport.horizontalE} P=${topologyReport.horizontalP} MU=${topologyReport.horizontalMu}")
        appendLine("  FULL_MULTI: V=${topologyReport.fullV} E=${topologyReport.fullE} P=${topologyReport.fullP} MU=${topologyReport.fullMu}")
        appendLine(String.format(Locale.ROOT, "  TOTAL_KM=%.3f METRO_MAIN_KM=%.3f MAX_GRADE=%.2f%%", RouteGraph.totalRouteMeters() / 1000.0, RouteGraph.metroMainMeters() / 1000.0, RouteGraph.maxGradePct()))
        appendLine("  BRIDGES_FULL=${topologyReport.bridgesFull.size}: ${topologyReport.bridgesFull.joinToString(", ") { it.edgeId }}")
        appendLine("  ISOLATED_MAJOR_NO_RESTRICTED=${topologyReport.isolatedMajorStations}")
        appendLine()
        appendLine("--- BARRIERS (${barriers.size}) ---")
        for (b in barriers) {
            appendLine(String.format(Locale.ROOT, "  %s | %s @ (%.1f, %.1f) | flag=%s", b.id, b.kind, b.worldX, b.worldZ, b.stateFlag))
        }
        appendLine()
        appendLine("--- TIER MAPS (32x32, 128m/char) ---")
        for (tier in RenderTier.ALL) {
            appendLine("[${tier.id}] physicalY=${tier.physicalY}m depth=${tier.minDepthM}-${tier.maxDepthM}m reservedCells=${reservations.countReservedCells(tier)}")
            appendTierAscii(this, tier)
        }
    }

    private fun appendTierAscii(sb: StringBuilder, tier: RenderTier) {
        val regionChar = mapOf(
            "CENTRAL_METRO_CORE" to 'H',
            "INDUSTRIAL_NETWORK" to 'I',
            "FLOODED_INFRASTRUCTURE" to 'F',
            "ABANDONED_METRO" to 'A',
            "DEEP_BUNKER" to 'B',
            "BURIED_CITY" to 'C'
        )
        for (rz in 0 until 32) {
            val cz0 = FixedQ16.CZ_MIN + rz * 2
            val row = CharArray(32) { rx ->
                val cx0 = FixedQ16.CX_MIN + rx * 2
                var hasHero = false
                var hasMajor = false
                var hasVert = false
                var hasRoute = false
                var ch = ' '
                for (dz in 0..1) {
                    for (dx in 0..1) {
                        val lm = LandmarkCatalog.landmarkAt(tier, cx0 + dx, cz0 + dz)
                        if (lm != null) {
                            if (lm.id == "CENTRAL_METRO_STATION") ch = 'H'
                            else if (lm.tier == LandmarkTier.TIER_1_HERO) hasHero = true
                            else hasMajor = true
                        }
                        val cell = reservations.getCell(tier, cx0 + dx, cz0 + dz, 1, 1)
                        if (cell.isVerticalPad) hasVert = true
                        val routeCell = reservations.getCell(tier, cx0 + dx, cz0 + dz, 0, 2)
                        if (routeCell.routeTypeCode != 0) hasRoute = true
                    }
                }
                when {
                    ch == 'H' -> 'H'
                    hasVert -> 'V'
                    hasHero -> '*'
                    hasMajor -> 'o'
                    hasRoute -> '='
                    else -> regionChar[RegionCatalog.regionForChunk(cx0, cz0).id] ?: '.'
                }
            }
            sb.append("  ").append(String(row)).append('\n')
        }
    }
}

object WorldBlueprintGenerator {
    const val DEFAULT_PERSISTENT_WORLD_SEED: Long = 0x554E4B4EL

    fun generate(
        persistentWorldSeed: Long = DEFAULT_PERSISTENT_WORLD_SEED,
        eagerRasterAllTiers: Boolean = true
    ): WorldBlueprint {
        val bounds = WorldBounds(
            minX = FixedQ16.WORLD_MIN_X,
            maxX = FixedQ16.WORLD_MAX_X,
            minZ = FixedQ16.WORLD_MIN_Z,
            maxZ = FixedQ16.WORLD_MAX_Z,
            minCx = FixedQ16.CX_MIN,
            maxCx = FixedQ16.CX_MAX,
            minCz = FixedQ16.CZ_MIN,
            maxCz = FixedQ16.CZ_MAX
        )

        val regionCounts = LinkedHashMap<String, Int>()
        for (r in RegionCatalog.regions) regionCounts[r.id] = 0
        val rowMajorSb = StringBuilder(64 * 64 * 20)
        for (cz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
            for (cx in FixedQ16.CX_MIN..FixedQ16.CX_MAX) {
                val rid = RegionCatalog.regionForChunk(cx, cz).id
                regionCounts[rid] = regionCounts.getValue(rid) + 1
                rowMajorSb.append(rid).append('\n')
            }
        }
        val regionSha = sha256Hex(rowMajorSb.toString())
        val reservations = ReservationRaster.build(eagerAllTiers = eagerRasterAllTiers)
        val topologyReport = RouteGraph.analyzeTopology()
        val fingerprint = computeCanonicalFingerprint(
            persistentWorldSeed = persistentWorldSeed,
            regionSha = regionSha,
            topologyReport = topologyReport
        )

        return WorldBlueprint(
            persistentWorldSeed = persistentWorldSeed,
            version = WorldGenerationVersion.UNI4V_BLUEPRINT_V1,
            bounds = bounds,
            regions = RegionCatalog.regions,
            geology = GeologyCatalog.volumes,
            landmarks = LandmarkCatalog.landmarks,
            nodes = RouteGraph.nodes,
            routes = RouteGraph.routes,
            verticalLinks = StratumSystem.verticalConnections,
            barriers = RouteGraph.barriers,
            reservations = reservations,
            topologyReport = topologyReport,
            regionCounts = regionCounts,
            regionRowMajorSha256 = regionSha,
            fingerprintSha256 = fingerprint
        )
    }

    private fun computeCanonicalFingerprint(
        persistentWorldSeed: Long,
        regionSha: String,
        topologyReport: GraphTopologyReport
    ): String {
        val sb = StringBuilder(8192)
        sb.append("SEED=").append(persistentWorldSeed).append('\n')
        sb.append("VER=").append(WorldGenerationVersion.UNI4V_BLUEPRINT_V1.code).append('\n')
        sb.append("REG_SHA=").append(regionSha).append('\n')
        for (g in GeologyCatalog.volumes.sortedBy { it.geoId }) {
            sb.append("GEO=").append(g.geoId).append(':').append(g.minDepthM).append('-').append(g.maxDepthM)
                .append(':').append(g.waterTableQ16).append(':').append(g.faultStressQ16).append('\n')
        }
        for (lm in LandmarkCatalog.landmarks.sortedBy { it.id }) {
            sb.append("LM=").append(lm.id).append(':').append(lm.minCx).append(',').append(lm.maxCx)
                .append(',').append(lm.minCz).append(',').append(lm.maxCz)
                .append(':').append(lm.minDepthM).append('-').append(lm.maxDepthM).append('\n')
        }
        for (r in RouteGraph.routes.sortedBy { it.routeId }) {
            sb.append("RT=").append(r.routeId).append(':').append(r.fromNode).append("->").append(r.toNode)
                .append(':').append(r.computedLengthMm()).append(':').append(r.status.name).append('\n')
        }
        for (vl in StratumSystem.verticalConnections.sortedBy { it.id }) {
            sb.append("VL=").append(vl.id).append(':').append(vl.fromNode).append("->").append(vl.toNode)
                .append(':').append(vl.fromDepthM).append('-').append(vl.toDepthM).append(':').append(vl.state.name).append('\n')
        }
        for (b in RouteGraph.barriers.sortedBy { it.id }) {
            sb.append("BR=").append(b.id).append(':').append(b.stateFlag).append('\n')
        }
        sb.append("GRAPH=").append(topologyReport.horizontalMu).append('/').append(topologyReport.fullMu)
            .append('/').append(topologyReport.fullP).append('\n')
        return sha256Hex(sb.toString())
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[b ushr 4]
            chars[i * 2 + 1] = hex[b and 0x0F]
        }
        return String(chars)
    }
}
