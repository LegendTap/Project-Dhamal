package com.example

import com.example.world.StationGeometryLayout
import com.example.world.WorldChunkManager
import com.example.world.render.MetroModularAssetCache
import com.example.world.render.MetroModularLiningLayout
import com.example.world.render.MetroModularRoleCatalog
import com.example.world.render.ModularPieceRole
import com.example.world.render.PlatformEdgeRun
import com.example.world.render.PlatformEdgeSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-JVM audit tests for Central Metro modular floor & wall lining role split:
 * 1. Role catalog resolves strictly by name (never index) with WALL_PLAIN active (wall_plain.jpg).
 * 2. TRACK_BED, CEILING, and UNKNOWN never appear in gameplay placement output.
 * 3. Yellow tactile strip (PLATFORM_EDGE_FLOOR) ONLY appears on rail-facing platform edges
 *    (mirrored cleanly for far-side island platforms), NEVER in PLAIN_FLOOR.
 * 4. Strip NEVER appears within 0.50 m of any doorway bay or portal.
 * 5. Strip runs are continuous across tile joins (including across 16 m cell boundaries).
 * 6. WALL_ACCENT frames station mouths ONLY; WALL_PLAIN handles long runs with repeating UVs.
 * 7. Both WALL_ACCENT and WALL_PLAIN clear east/north portals, BAR_SOUTH_SHUTTER, and 3.6 m corridors.
 * 8. On-disk metro_floor_wall.glb and textures/wall_plain.jpg match exact allowlisted size/SHA-256.
 */
class MetroModularRoleCatalogTest {

    @Test
    fun testRoleResolutionUsesNamesNeverIndex() {
        assertEquals(
            ModularPieceRole.PLATFORM_EDGE_FLOOR,
            MetroModularRoleCatalog.resolveRole(null, "SueloModularModular_LP_SueloModular_0", "SueloModular")
        )
        assertEquals(
            ModularPieceRole.WALL_ACCENT,
            MetroModularRoleCatalog.resolveRole(null, "ParedModular_LP_ParedesModulares_0", "ParedesModulares")
        )
        assertEquals(
            ModularPieceRole.TRACK_BED,
            MetroModularRoleCatalog.resolveRole(null, "SueloVias_LP_SueloVias_0", "SueloVias")
        )
        assertEquals(
            ModularPieceRole.TRACK_BED,
            MetroModularRoleCatalog.resolveRole(null, "SueloViasTunel_LP.010_SueloVias_0", "SueloVias")
        )
        assertEquals(
            ModularPieceRole.CEILING,
            MetroModularRoleCatalog.resolveRole(null, "TechoModularVias_LP_Techos Modulares_0", "Techos_Modulares")
        )
        assertEquals(ModularPieceRole.UNKNOWN, MetroModularRoleCatalog.resolveRole(null, null, null))
        assertEquals(ModularPieceRole.UNKNOWN, MetroModularRoleCatalog.resolveRole("RandomProp_0", "CustomMesh", "UnknownMat"))
        // Arbitrary node/mesh names still resolve strictly by material name
        assertEquals(ModularPieceRole.WALL_ACCENT, MetroModularRoleCatalog.resolveRole("node_99", "renamed_mesh", "ParedesModulares"))
        assertEquals(ModularPieceRole.PLATFORM_EDGE_FLOOR, MetroModularRoleCatalog.resolveRole("node_42", "renamed_mesh", "SueloModular"))
        assertEquals(ModularPieceRole.WALL_PLAIN, MetroModularRoleCatalog.resolveRole("wall_plain.jpg"))
    }

    @Test
    fun testExcludedRolesNeverAppearInGameplayOutputAndWallPlainIsActive() {
        assertTrue(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.PLATFORM_EDGE_FLOOR))
        assertTrue(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.PLAIN_FLOOR))
        assertTrue(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.WALL_ACCENT))
        assertTrue(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.WALL_PLAIN))
        assertFalse(ModularPieceRole.WALL_PLAIN.requiresOfflineTextureCrop)
        assertFalse(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.TRACK_BED))
        assertFalse(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.CEILING))
        assertFalse(MetroModularRoleCatalog.isAllowedInGameplay(ModularPieceRole.UNKNOWN))

        val filtered = MetroModularRoleCatalog.filterGameplayAllowed(MetroModularRoleCatalog.METRO_MODULES_CATALOG)
        assertEquals(2, filtered.size)
        assertTrue(filtered.none { it.role == ModularPieceRole.TRACK_BED || it.role == ModularPieceRole.CEILING || it.role == ModularPieceRole.UNKNOWN })

        val gameplayQuads = MetroModularLiningLayout.buildAllGameplayQuads(WorldChunkManager.DOORWAY_BAYS_Z)
        assertTrue(gameplayQuads.isNotEmpty())
        assertTrue(gameplayQuads.none { it.role == ModularPieceRole.TRACK_BED })
        assertTrue(gameplayQuads.none { it.role == ModularPieceRole.CEILING })
        assertTrue(gameplayQuads.none { it.role == ModularPieceRole.UNKNOWN })
        assertEquals(
            setOf(
                ModularPieceRole.PLATFORM_EDGE_FLOOR,
                ModularPieceRole.PLAIN_FLOOR,
                ModularPieceRole.WALL_ACCENT,
                ModularPieceRole.WALL_PLAIN
            ),
            gameplayQuads.map { it.role }.toSet()
        )
    }

    @Test
    fun testCanonicalScaleMatchesThreeTilesPerSixteenMeterCell() {
        assertEquals(1.0667f, MetroModularLiningLayout.CANONICAL_SCALE, 1e-5f)
        val threeTilesM = MetroModularLiningLayout.TILE_REPEAT_M * 3f
        assertTrue("3 tiles must equal ~16.0005 m (got $threeTilesM)", abs(threeTilesM - 16.0005f) < 0.002f)
    }

    @Test
    fun testTactileStripNeverAppearsAwayFromRailEdgeOrInsidePlainFloor() {
        val doorways = WorldChunkManager.DOORWAY_BAYS_Z
        val edgeRuns = MetroModularLiningLayout.buildCentralMetroEdgeRuns(doorways)
        val edgeQuads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(edgeRuns)
        val plainQuads = MetroModularLiningLayout.buildPlainFloorQuads(doorways)

        val expectedEdgeMaxX = MetroModularLiningLayout.FLOOR_MIN_X + MetroModularLiningLayout.EDGE_STRIP_TOTAL_WIDTH_M
        assertTrue(edgeQuads.isNotEmpty())
        for (q in edgeQuads) {
            assertEquals(ModularPieceRole.PLATFORM_EDGE_FLOOR, q.role)
            assertTrue("Strip wandered west into cave/train volume: minX=${q.minX}", q.minX >= MetroModularLiningLayout.FLOOR_MIN_X - 1e-4f)
            assertTrue("Strip wandered away from rail edge into concourse: maxX=${q.maxX}", q.maxX <= expectedEdgeMaxX + 1e-4f)
        }

        // PLAIN_FLOOR must NEVER sample the yellow tactile/curb UV region (v >= 0.7029)
        assertTrue(plainQuads.isNotEmpty())
        for (q in plainQuads) {
            assertEquals(ModularPieceRole.PLAIN_FLOOR, q.role)
            for (v in listOf(q.v0, q.v1, q.v2, q.v3)) {
                assertTrue(
                    "PLAIN_FLOOR sampled strip UV (v=$v >= 0.7029) on ${q.subTag}",
                    v <= MetroModularLiningLayout.FLOOR_V_TRACK + 1e-4f && v >= MetroModularLiningLayout.FLOOR_V_EAST - 1e-4f
                )
            }
        }

        // Combined floor still covers full StationGeometryLayout.station_floor exactly
        val spec = StationGeometryLayout.buildCentralMetroSpec(doorways)
        val stationFloor = spec.boxes.first { it.tag == "station_floor" }
        val allFloor = edgeQuads + plainQuads
        assertEquals(stationFloor.minX.toFloat(), allFloor.minOf { it.minX }, 1e-3f)
        assertEquals(stationFloor.maxX.toFloat(), allFloor.maxOf { it.maxX }, 1e-3f)
        assertEquals(stationFloor.minZ.toFloat(), allFloor.minOf { it.minZ }, 1e-3f)
        assertEquals(stationFloor.maxZ.toFloat(), allFloor.maxOf { it.maxZ }, 1e-3f)
    }

    @Test
    fun testTactileStripNeverWithinHalfMeterOfDoorwaysOrPortals() {
        val margin = MetroModularLiningLayout.DOORWAY_PORTAL_CLEARANCE_M
        assertEquals(0.50f, margin, 1e-5f)

        val doorways = WorldChunkManager.DOORWAY_BAYS_Z
        val edgeRuns = MetroModularLiningLayout.buildCentralMetroEdgeRuns(doorways)
        val edgeQuads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(edgeRuns)

        for (q in edgeQuads) {
            // Check every doorway bay +/- 0.50 m
            for ((zMin, zMax) in doorways) {
                assertFalse(
                    "Strip quad [${q.minZ}, ${q.maxZ}] violated 0.50m margin around doorway [$zMin, $zMax]",
                    MetroModularLiningLayout.overlaps(
                        q.minZ, q.maxZ,
                        zMin.toFloat() - margin, zMax.toFloat() + margin
                    )
                )
            }
            // Check east portal (x=42.5, z in [-2.2, 2.2]) >= 0.50 m away in XY/XZ plane
            val distToEastPortal = abs(42.50f - q.maxX)
            assertTrue("Strip too close to east portal: $distToEastPortal m", distToEastPortal >= margin)
            // Check north portal (x in [17.8, 22.2], z=-36.0) >= 0.50 m away
            val distToNorthPortal = abs(17.80f - q.maxX)
            assertTrue("Strip too close to north portal: $distToNorthPortal m", distToNorthPortal >= margin)
            // Check BAR_SOUTH_SHUTTER (x in [17.6, 22.4], z=35.88) >= 0.50 m away
            val distToSouthShutter = abs(17.60f - q.maxX)
            assertTrue("Strip too close to south shutter: $distToSouthShutter m", distToSouthShutter >= margin)
        }
    }

    @Test
    fun testTactileStripRunsAreContinuousAcrossTileJoinsAndCellBoundaries() {
        val edgeRuns = MetroModularLiningLayout.buildCentralMetroEdgeRuns(WorldChunkManager.DOORWAY_BAYS_Z)
        val edgeQuads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(edgeRuns)

        assertEquals(5, edgeRuns.size)
        for (run in edgeRuns) {
            val tactile = edgeQuads
                .filter { it.subTag == "${run.tag}_tactile" }
                .sortedBy { it.minZ }
            assertTrue("Run ${run.tag} must emit tactile quads", tactile.isNotEmpty())
            assertEquals("Run ${run.tag} must start at zStart", run.zStart, tactile.first().minZ, 1e-4f)
            assertEquals("Run ${run.tag} must end at zEnd", run.zEnd, tactile.last().maxZ, 1e-4f)

            for (i in 0 until tactile.size - 1) {
                val a = tactile[i]
                val b = tactile[i + 1]
                // Zero spatial gap across tile joins & cell boundaries
                assertEquals(
                    "Gap in strip run ${run.tag} between tile $i and ${i + 1}",
                    a.maxZ, b.minZ, 1e-4f
                )
                // Verify UV continuity (either advances monotonically within a tile or wraps cleanly from U_MAX to U_MIN)
                val continued = abs(b.u0 - a.u1) < 1e-3f
                val wrappedCleanly = abs(a.u1 - MetroModularLiningLayout.TACTILE_U_MAX) < 1e-3f &&
                    abs(b.u0 - MetroModularLiningLayout.TACTILE_U_MIN) < 1e-3f
                assertTrue(
                    "UV seam break in ${run.tag} between u1=${a.u1} and u0=${b.u0}",
                    continued || wrappedCleanly
                )
            }
        }
    }

    @Test
    fun testIslandPlatformMirroringPlacesEastFacingStripOnPlusXEdge() {
        val eastRun = listOf(PlatformEdgeRun("island_e", 12.0f, PlatformEdgeSide.EAST_FACING_RAILS, -10.0f, 10.0f))
        val quads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(eastRun)
        val curb = quads.filter { it.subTag == "island_e_curb" }
        val tactile = quads.filter { it.subTag == "island_e_tactile" }
        assertTrue(curb.isNotEmpty() && tactile.isNotEmpty())
        // Mirrored: curb hugs x = 12.0 (rightmost), tactile sits just west of curb
        for (c in curb) {
            assertEquals(12.0f, c.maxX, 1e-4f)
            assertEquals(12.0f - MetroModularLiningLayout.CURB_WIDTH_M, c.minX, 1e-4f)
            assertEquals(MetroModularLiningLayout.CURB_V_TRACK, c.v2, 1e-4f)
            assertEquals(MetroModularLiningLayout.CURB_V_INNER, c.v0, 1e-4f)
        }
        for (t in tactile) {
            assertEquals(12.0f - MetroModularLiningLayout.CURB_WIDTH_M, t.maxX, 1e-4f)
            assertEquals(12.0f - MetroModularLiningLayout.EDGE_STRIP_TOTAL_WIDTH_M, t.minX, 1e-4f)
        }
    }

    @Test
    fun testStage2WallAccentMouthsOnlyAndWallPlainLongRunsClearPortalsShutterAndCorridors() {
        val accentQuads = MetroModularLiningLayout.buildWallAccentQuads()
        val plainQuads = MetroModularLiningLayout.buildWallPlainQuads()
        assertTrue(accentQuads.isNotEmpty())
        assertTrue(plainQuads.isNotEmpty())

        // WALL_ACCENT strictly limited to the 6 station-mouth panels + 3 matching portal/shutter lintels
        val expectedMouthTags = setOf("east_mouth_n", "east_mouth_s", "north_mouth_w", "north_mouth_e", "south_mouth_w", "south_mouth_e")
        val expectedLintelTags = setOf("east_lintel", "north_lintel", "south_lintel")
        assertEquals(
            expectedMouthTags + expectedLintelTags,
            accentQuads.map { it.subTag }.toSet()
        )
        for (seg in MetroModularLiningLayout.WALL_ACCENT_SEGMENTS) {
            if (seg.tag in expectedMouthTags) {
                assertEquals(MetroModularLiningLayout.TILE_REPEAT_M, seg.spanEnd - seg.spanStart, 1e-3f)
            } else {
                val expectedSpan = if (seg.tag == "south_lintel") 5.8f else 6.0f
                assertEquals(expectedSpan, seg.spanEnd - seg.spanStart, 1e-3f)
            }
        }

        // WALL_PLAIN strictly handles long runs with repeating UVs sized to 1.80x physical tile constants
        assertEquals(
            setOf("east_plain_n", "east_plain_s", "north_plain_w", "north_plain_e", "south_plain_w", "south_plain_e"),
            plainQuads.map { it.subTag }.toSet()
        )
        assertEquals(
            MetroModularLiningLayout.WALL_HEIGHT_M * MetroModularLiningLayout.WALL_PLAIN_SCALE_MULTIPLIER,
            MetroModularLiningLayout.WALL_PLAIN_TILE_HEIGHT_M,
            1e-4f
        )
        for (q in plainQuads) {
            assertEquals(ModularPieceRole.WALL_PLAIN, q.role)
            val spanM = if (q.subTag.startsWith("east_")) (q.maxZ - q.minZ) else (q.maxX - q.minX)
            val expectedDeltaU = spanM / MetroModularLiningLayout.WALL_PLAIN_TILE_WIDTH_M
            assertEquals("WALL_PLAIN repeating U mismatch on ${q.subTag}", expectedDeltaU, q.u1 - q.u0, 1e-3f)
            val expectedVBottom = (q.maxY - q.minY) / MetroModularLiningLayout.WALL_PLAIN_TILE_HEIGHT_M
            assertEquals("WALL_PLAIN vTop must be 0", 0f, q.v2, 1e-4f)
            assertEquals("WALL_PLAIN vBottom must match height ratio", expectedVBottom, q.v0, 1e-3f)
        }

        // Verify zero overlap between WALL_ACCENT and WALL_PLAIN along every wall face
        for (a in MetroModularLiningLayout.WALL_ACCENT_SEGMENTS) {
            for (p in MetroModularLiningLayout.WALL_PLAIN_SEGMENTS) {
                if (a.axisAlongZ == p.axisAlongZ && abs(a.fixedCoord - p.fixedCoord) < 1e-3f &&
                    a.normalX == p.normalX && a.normalZ == p.normalZ
                ) {
                    assertFalse(
                        "WALL_ACCENT '${a.tag}' overlapped WALL_PLAIN '${p.tag}'",
                        MetroModularLiningLayout.overlaps(a.spanStart, a.spanEnd, p.spanStart, p.spanEnd)
                    )
                }
            }
        }

        // Shared clearance, ground/soffit-height, normal, and corridor checks for both wall roles
        for (q in accentQuads + plainQuads) {
            assertTrue("Wall normal must be unit length", MetroModularLiningLayout.normalLengthError(q) < 1e-4f)
            val isLintel = q.subTag.endsWith("_lintel")
            val expectedBaseY = when (q.subTag) {
                "east_lintel", "north_lintel" -> MetroModularLiningLayout.PORTAL_LINTEL_BASE_Y
                "south_lintel" -> MetroModularLiningLayout.SOUTH_SHUTTER_LINTEL_BASE_Y
                else -> 0.0f
            }
            val expectedTopY = if (q.subTag.startsWith("east_")) {
                MetroModularLiningLayout.EAST_WALL_TOP_Y
            } else {
                MetroModularLiningLayout.NORTH_SOUTH_WALL_TOP_Y
            }
            assertEquals("Wall bottom mismatch on ${q.subTag}", expectedBaseY, q.minY, 1e-3f)
            assertEquals("Wall top mismatch on ${q.subTag}", expectedTopY, q.maxY, 1e-3f)
            assertTrue("Wall lining must not enter north corridor (z < -36.0)", q.minZ >= -36.0001f)
            assertTrue("Wall lining must stay inside south wall (z <= 36.0)", q.maxZ <= 36.0001f)
            assertTrue("Wall lining must stay clear of track cave (x >= -1.26)", q.minX >= -1.2601f)
            assertTrue("Wall lining must stay inside east wall (x <= 42.50)", q.maxX <= 42.5001f)

            when {
                q.subTag.startsWith("east_") -> {
                    if (!isLintel) assertFalse(MetroModularLiningLayout.overlaps(q.minZ, q.maxZ, -3.0f, 3.0f))
                    else assertTrue(q.minY >= 4.80f - 1e-4f)
                    assertTrue(q.nx < -0.999f)
                }
                q.subTag.startsWith("north_") -> {
                    if (!isLintel) assertFalse(MetroModularLiningLayout.overlaps(q.minX, q.maxX, 17.0f, 23.0f))
                    else assertTrue(q.minY >= 4.80f - 1e-4f)
                    assertTrue(q.nz > 0.999f)
                }
                q.subTag.startsWith("south_") -> {
                    if (!isLintel) assertFalse(MetroModularLiningLayout.overlaps(q.minX, q.maxX, 17.10f, 22.90f))
                    else assertTrue(q.minY >= 3.80f - 1e-4f)
                    assertTrue(q.nz < -0.999f)
                }
            }
        }
    }

    @Test
    fun testOnDiskMetroFloorWallGlbMatchesAllowlistAndExcludesTrackBedAndCeiling() {
        val file = File("src/main/assets/${MetroModularAssetCache.ASSET_PATH}")
        assertTrue("Missing ${file.path}", file.isFile)
        val bytes = file.readBytes()
        assertEquals(MetroModularAssetCache.EXPECTED_BYTES, bytes.size)
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
        assertEquals(MetroModularAssetCache.EXPECTED_SHA256, sha)

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, buf.int)
        assertEquals(2, buf.int)
        buf.int
        val jsonLen = buf.int
        assertEquals(0x4E4F534A, buf.int)
        val jsonText = String(bytes, 20, jsonLen, Charsets.UTF_8)

        assertTrue(jsonText.contains("SueloModular"))
        assertTrue(jsonText.contains("ParedesModulares"))
        assertFalse(jsonText.contains("SueloVias"))
        assertFalse(jsonText.contains("Techos_Modulares"))
        assertFalse(jsonText.contains("Techos Modulares"))
    }

    @Test
    fun testOnDiskWallPlainJpgMatchesAllowlist() {
        val file = File("src/main/assets/${MetroModularLiningLayout.WALL_PLAIN_TEXTURE_PATH}")
        assertTrue("Missing ${file.path}", file.isFile)
        val bytes = file.readBytes()
        assertEquals(MetroModularLiningLayout.WALL_PLAIN_EXPECTED_BYTES, bytes.size)
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
        assertEquals(MetroModularLiningLayout.WALL_PLAIN_EXPECTED_SHA256, sha)
    }
}
