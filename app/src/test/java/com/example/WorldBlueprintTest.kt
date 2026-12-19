package com.example

import com.example.world.blueprint.ChunkAddress
import com.example.world.blueprint.FixedQ16
import com.example.world.blueprint.GeologyCatalog
import com.example.world.blueprint.LandmarkCatalog
import com.example.world.blueprint.LandmarkTier
import com.example.world.blueprint.RegionCatalog
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.WorldBlueprintGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class WorldBlueprintTest {

    @Suppress("UNCHECKED_CAST")
    private fun loadParityJson(): Map<String, Any?> {
        val stream = javaClass.classLoader!!.getResourceAsStream("atlas_parity.json")
            ?: error("Missing app/src/test/resources/atlas_parity.json")
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return TestJsonParser.parse(text) as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun testExactParityWithPythonAtlasOracle() {
        val parity = loadParityJson()
        val t0 = System.nanoTime()
        val bp = WorldBlueprintGenerator.generate(
            persistentWorldSeed = WorldBlueprintGenerator.DEFAULT_PERSISTENT_WORLD_SEED,
            eagerRasterAllTiers = true
        )
        val initMs = (System.nanoTime() - t0) / 1_000_000.0

        // 1. Exact row-major SHA-256 parity (Python vs Kotlin)
        val expectedRegionSha = parity["regionRowMajorSha256"] as String
        assertEquals("Region row-major SHA-256 MUST match Python oracle", expectedRegionSha, bp.regionRowMajorSha256)

        // 2. Every single chunk (4,096) matches atlas_parity.json exactly
        val expectedGrid = parity["regionGridRowMajor"] as List<String>
        assertEquals(4096, expectedGrid.size)
        var gridIdx = 0
        for (cz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
            for (cx in FixedQ16.CX_MIN..FixedQ16.CX_MAX) {
                assertEquals(
                    "Region mismatch at ($cx,$cz)",
                    expectedGrid[gridIdx],
                    bp.regionForChunk(cx, cz).id
                )
                gridIdx++
            }
        }

        // 3. Exact region counts
        val expectedCounts = parity["regionCounts"] as Map<String, Number>
        for ((rid, cnt) in expectedCounts) {
            assertEquals("Count mismatch for $rid", cnt.toInt(), bp.regionCounts[rid])
        }
        assertEquals(4096, bp.regionCounts.values.sum())

        // 4. Sheet IDs sample
        val sheetSample = parity["sheetIdsSample"] as Map<String, String>
        for ((coordKey, expectedSheet) in sheetSample) {
            val parts = coordKey.split(",")
            assertEquals(expectedSheet, bp.sheetIdFor(parts[0].toInt(), parts[1].toInt()))
        }

        // 5. Geology list & polygon simplicity
        val expectedGeo = parity["geology"] as List<Map<String, Any?>>
        assertEquals(expectedGeo.size, GeologyCatalog.volumes.size)
        for (g in GeologyCatalog.volumes) {
            assertTrue("Geology polygon not simple: ${g.geoId}", FixedQ16.isSimpleChunkPolygon(g.polygonChunks))
        }

        // 6. Landmarks parity & AABB clearance (with explicit named allow-list)
        val expectedLandmarks = parity["landmarks"] as List<Map<String, Any?>>
        assertEquals(expectedLandmarks.size, LandmarkCatalog.landmarks.size)
        assertEquals(9, LandmarkCatalog.landmarks.count { it.tier == LandmarkTier.TIER_1_HERO })
        assertEquals(12, LandmarkCatalog.landmarks.count { it.tier == LandmarkTier.TIER_2_MAJOR })
        val allowedCrossTierOverlaps: Set<Set<String>> = emptySet()
        for (i in LandmarkCatalog.landmarks.indices) {
            val a = LandmarkCatalog.landmarks[i]
            assertTrue("${a.id} outside bounds", a.minWorldX >= bp.bounds.minX && a.maxWorldX <= bp.bounds.maxX)
            assertTrue("${a.id} outside bounds", a.minWorldZ >= bp.bounds.minZ && a.maxWorldZ <= bp.bounds.maxZ)
            for (j in i + 1 until LandmarkCatalog.landmarks.size) {
                val b = LandmarkCatalog.landmarks[j]
                if (a.overlapsHorizontally(b)) {
                    val pair = setOf(a.id, b.id)
                    assertTrue(
                        "Unexpected horizontal overlap between ${a.id} and ${b.id}",
                        !a.overlapsDepth(b) && pair in allowedCrossTierOverlaps
                    )
                }
            }
        }

        // 7. Railway graph parity: nodes, routes, lengths, grade, cycle ranks, bridges
        val metrics = parity["metrics"] as Map<String, Any?>
        val topo = bp.topologyReport
        assertEquals((metrics["horizontalV"] as Number).toInt(), topo.horizontalV)
        assertEquals((metrics["horizontalE"] as Number).toInt(), topo.horizontalE)
        assertEquals((metrics["horizontalP"] as Number).toInt(), topo.horizontalP)
        assertEquals((metrics["horizontalMu"] as Number).toInt(), topo.horizontalMu)
        assertEquals((metrics["fullV"] as Number).toInt(), topo.fullV)
        assertEquals((metrics["fullE"] as Number).toInt(), topo.fullE)
        assertEquals((metrics["fullP"] as Number).toInt(), topo.fullP)
        assertEquals((metrics["fullMu"] as Number).toInt(), topo.fullMu)
        assertTrue("Major stations isolated: ${topo.isolatedMajorStations}", topo.isolatedMajorStations.isEmpty())

        assertEquals((metrics["totalRouteKm"] as Number).toDouble(), RouteGraph.totalRouteMeters() / 1000.0, 0.002)
        assertEquals((metrics["metroMainKm"] as Number).toDouble(), RouteGraph.metroMainMeters() / 1000.0, 0.002)
        assertEquals((metrics["maxGradePct"] as Number).toDouble(), RouteGraph.maxGradePct(), 0.001)

        // All 6 major stations satisfy >= 48m docking requirement
        assertEquals(6, RouteGraph.majorStations.size)
        for (st in RouteGraph.majorStations) {
            assertTrue("${st.id} dock ${st.dockClearLengthM} < 48.0", st.dockClearLengthM >= RouteGraph.MIN_METRO_DOCK_M)
        }

        // Per-route length check against oracle
        val expectedRouteLengths = parity["routeLengthsM"] as Map<String, Number>
        for (route in RouteGraph.routes) {
            val expectedLen = expectedRouteLengths[route.routeId]?.toDouble()
            assertNotNull("Missing oracle route length for ${route.routeId}", expectedLen)
            assertTrue(
                "Route ${route.routeId} length diff > 0.5m: ${route.computedLengthM()} vs $expectedLen",
                abs(route.computedLengthM() - expectedLen!!) <= 0.5
            )
        }

        // Bridge list parity
        val expectedBridges = (metrics["bridgesFull"] as List<Map<String, String>>).map { it["edgeId"]!! }.sorted()
        val actualBridges = topo.bridgesFull.map { it.edgeId }.sorted()
        assertEquals("Bridge set mismatch vs Python Tarjan", expectedBridges, actualBridges)

        // West strip & underpass clearances
        assertEquals(6.475, RouteGraph.WEST_TRACK_PIT_STRIP_M, 1e-6)
        assertEquals(5.22, RouteGraph.WEST_UNDERPASS_CLEARANCE_M, 1e-6)

        // 8. Sweep all 20,480 tier/chunk addresses
        val sweepStart = System.nanoTime()
        var totalReservedCells = 0
        for (flat in 0 until ChunkAddress.TOTAL_ADDRESSES) {
            val addr = ChunkAddress.fromFlatIndex(flat)
            assertEquals(flat, addr.flatIndex())
            assertNotNull(bp.regionForChunk(addr.cx, addr.cz))
            if (bp.reservations.isChunkReserved(addr.tier, addr.cx, addr.cz)) {
                totalReservedCells++
            }
        }
        val sweepMs = (System.nanoTime() - sweepStart) / 1_000_000.0
        assertTrue("Expected reserved chunks across 5 tiers", totalReservedCells > 100)

        // 9. Determinism & pinned blueprint hashes
        val bp2 = WorldBlueprintGenerator.generate(WorldBlueprintGenerator.DEFAULT_PERSISTENT_WORLD_SEED)
        assertEquals(bp.fingerprintSha256, bp2.fingerprintSha256)
        assertEquals(PINNED_REGION_SHA256, bp.regionRowMajorSha256)

        // Export ASCII atlas report
        val reportFile = File("build/reports/world_atlas.txt")
        reportFile.parentFile?.mkdirs()
        val atlasText = bp.exportAsciiAtlasReport()
        reportFile.writeText(atlasText, Charsets.UTF_8)
        assertTrue(reportFile.exists() && reportFile.length() > 1000L)

        // Also check deterministic atlas hash across runs
        val atlasHash = WorldBlueprintGenerator.sha256Hex(atlasText)
        val atlasHash2 = WorldBlueprintGenerator.sha256Hex(bp2.exportAsciiAtlasReport())
        assertEquals(atlasHash, atlasHash2)
        assertEquals(PINNED_BLUEPRINT_FINGERPRINT_SHA256, bp.fingerprintSha256)
        assertEquals(PINNED_ATLAS_REPORT_SHA256, atlasHash)

        println("BLUEPRINT_FINGERPRINT_SHA256=${bp.fingerprintSha256}")
        println("ATLAS_REPORT_SHA256=$atlasHash")
        println("REGION_ROW_MAJOR_SHA256=${bp.regionRowMajorSha256}")
        println("RASTER_BYTES=${bp.reservations.allocatedBytes()} (${bp.reservations.bytesPerCell} B/cell)")
        println("BLUEPRINT_INIT_MS=${"%.2f".format(initMs)}")
        println("SWEEP_20480_MS=${"%.2f".format(sweepMs)}")
        println("BRIDGES_FULL=${actualBridges.size} $actualBridges")
        println("BRIDGES_NO_RESTRICTED=${RouteGraph.findBridgesWithoutRestricted().filter { it.isVertical }.map { it.edgeId }}")
        println("CRITICAL_STATION_SINGLE_EDGES=${topo.criticalStationSingleEdges}")
        println("VERTICAL_ERRORS=${StratumSystem.validateAll()}")
        assertTrue(StratumSystem.validateAll().isEmpty())
    }

    @Test
    fun testShuffledGenerationAndLazyRasterEquivalence() {
        val eager = WorldBlueprintGenerator.generate(WorldBlueprintGenerator.DEFAULT_PERSISTENT_WORLD_SEED, eagerRasterAllTiers = true)
        val lazy = WorldBlueprintGenerator.generate(WorldBlueprintGenerator.DEFAULT_PERSISTENT_WORLD_SEED, eagerRasterAllTiers = false)
        assertEquals(eager.fingerprintSha256, lazy.fingerprintSha256)
        assertEquals(0L, lazy.reservations.allocatedBytes())

        // Touching only T1 allocates exactly 1 tier = 524,288 bytes
        val c = lazy.reservations.getCell(RenderTier.T1, 0, 0, 0, 2)
        assertEquals(eager.reservations.getCell(RenderTier.T1, 0, 0, 0, 2).bits, c.bits)
        assertEquals(524_288L, lazy.reservations.allocatedBytes())
        assertEquals(1, lazy.reservations.allocatedTiersCount())
    }

    companion object {
        private const val PINNED_REGION_SHA256 =
            "071339bb24c67a9ef88572e46fb9aa306c6bd99d0b92452671dd2c488acfce7d"
        private const val PINNED_BLUEPRINT_FINGERPRINT_SHA256 =
            "47ea79e470b3e3f5475056ffa27c748440d303624f2c9fe5594ab516b924ec02"
        private const val PINNED_ATLAS_REPORT_SHA256 =
            "e977946bf95ca1add3511807ada457b1c2c7c9a7a56f18538c81494c1fa51fde"
    }
}
