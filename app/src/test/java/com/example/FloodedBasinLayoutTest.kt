package com.example

import com.example.audio.EnvironmentAudioController
import com.example.audio.SurfaceMaterialType
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterShader
import com.example.world.CardinalSide
import com.example.world.ChunkCoord
import com.example.world.ChunkLayoutGenerator
import com.example.world.FloodedBasinLayout
import com.example.world.blueprint.RegionCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs

/**
 * Pure-Kotlin unit tests for UNI 5D sunken flooded basins:
 * -1.00 m recessed floor, -0.58 m water surface (0.42 m depth),
 * 5-step modular placeholder stairs (bottom steps submerged),
 * C1 bevelled ramp elevation sampling, mirrored reflection plane,
 * wet-wall capillary band relative to -0.58 m, wading drag & audio,
 * cache schema v7 bump, and zero stale 0.026f/0.019f water heights.
 */
class FloodedBasinLayoutTest {

    @Test
    fun constantsAndWaterDepthMatchSunkenBasinContract() {
        assertEquals(0.0f, FloodedBasinLayout.UPPER_FLOOR_Y, 1e-6f)
        assertEquals(-1.00f, FloodedBasinLayout.FLOODED_FLOOR_Y, 1e-6f)
        assertEquals(-0.58f, FloodedBasinLayout.WATER_SURFACE_Y, 1e-6f)
        assertEquals(0.42f, FloodedBasinLayout.WATER_DEPTH_M, 1e-5f)
        assertEquals(-0.58, PlanarWaterMath.WATER_PLANE_Y_M, 1e-6)
        assertEquals(
            FloodedBasinLayout.WATER_SURFACE_Y,
            FloodedBasinLayout.WATER_SLAB_CENTER_Y + FloodedBasinLayout.WATER_SLAB_THICKNESS_M * 0.5f,
            1e-6f
        )
        assertTrue(FloodedBasinLayout.PLACEHOLDER_STAIRS_ENABLED)
    }

    @Test
    fun groundHeight_isDryZeroOnDryChunksAndSmoothlyDescendsAllFourCardinalSides() {
        val chunkSize = ChunkLayoutGenerator.CHUNK_SIZE.toFloat()

        // Dry chunks always stay strictly at 0.00 m regardless of position or edge set.
        assertEquals(
            0.0f,
            FloodedBasinLayout.sampleGroundHeight(0.0f, 0.0f, false, setOf(CardinalSide.NORTH)),
            1e-6f
        )
        assertEquals(
            0.0f,
            FloodedBasinLayout.sampleGroundHeight(chunkSize * 0.5f, chunkSize * 0.5f, false, emptySet()),
            1e-6f
        )

        // Flooded interior with no dry edges is strictly -1.00 m.
        assertEquals(
            -1.00f,
            FloodedBasinLayout.sampleGroundHeight(chunkSize * 0.5f, chunkSize * 0.5f, true, emptySet()),
            1e-6f
        )

        // Test monotonic C1 bevelled ramp across all 4 cardinal directions.
        val sampleCount = 150
        for (side in CardinalSide.entries) {
            var prevY = 0.0f
            var maxDelta = 0.0f
            for (i in 0..sampleCount) {
                val dist = (i.toFloat() / sampleCount) * FloodedBasinLayout.STAIR_TOTAL_RUN_M
                val (lx, lz) = when (side) {
                    CardinalSide.NORTH -> chunkSize * 0.5f to dist
                    CardinalSide.SOUTH -> chunkSize * 0.5f to (chunkSize - dist)
                    CardinalSide.WEST -> dist to chunkSize * 0.5f
                    CardinalSide.EAST -> (chunkSize - dist) to chunkSize * 0.5f
                }
                val y = FloodedBasinLayout.sampleGroundHeight(lx, lz, true, setOf(side), chunkSize)
                assertTrue("Side $side non-monotonic at dist=$dist: prev=$prevY, cur=$y", y <= prevY + 1e-6f)
                maxDelta = maxOf(maxDelta, abs(y - prevY))
                prevY = y
            }
            assertEquals("Side $side must end at -1.00 m", -1.00f, prevY, 1e-5f)
            assertTrue("Side $side max 1cm step delta must stay smooth (got $maxDelta)", maxDelta < 0.02f)

            // Exact midpoint must hit -0.50 m due to symmetric bevel profile.
            val midDist = FloodedBasinLayout.STAIR_TOTAL_RUN_M * 0.5f
            val (mx, mz) = when (side) {
                CardinalSide.NORTH -> chunkSize * 0.5f to midDist
                CardinalSide.SOUTH -> chunkSize * 0.5f to (chunkSize - midDist)
                CardinalSide.WEST -> midDist to chunkSize * 0.5f
                CardinalSide.EAST -> (chunkSize - midDist) to chunkSize * 0.5f
            }
            assertEquals(
                -0.50f,
                FloodedBasinLayout.sampleGroundHeight(mx, mz, true, setOf(side), chunkSize),
                1e-5f
            )
        }
    }

    @Test
    fun bevelledRampProgress_hasZeroEndSlopesAndExactSymmetry() {
        assertEquals(0.0f, FloodedBasinLayout.bevelledRampProgress(0.0f), 1e-6f)
        assertEquals(0.5f, FloodedBasinLayout.bevelledRampProgress(0.5f), 1e-6f)
        assertEquals(1.0f, FloodedBasinLayout.bevelledRampProgress(1.0f), 1e-6f)

        val eps = 0.001f
        val startSlope = FloodedBasinLayout.bevelledRampProgress(eps) / eps
        val endSlope = (1.0f - FloodedBasinLayout.bevelledRampProgress(1.0f - eps)) / eps
        assertTrue("Expected near-zero start slope, got $startSlope", startSlope < 0.01f)
        assertTrue("Expected near-zero end slope, got $endSlope", endSlope < 0.01f)

        for (step in 1..9) {
            val t = step * 0.1f
            val sum = FloodedBasinLayout.bevelledRampProgress(t) + FloodedBasinLayout.bevelledRampProgress(1.0f - t)
            assertEquals("Ramp must be antisymmetric around (0.5, 0.5)", 1.0f, sum, 1e-5f)
        }
    }

    @Test
    fun stairStepSpecs_submergeBottomStepsAndMatchTotalRise() {
        val specs = FloodedBasinLayout.buildStairStepSpecs()
        assertEquals(5, specs.size)
        assertEquals(-0.20f, specs[0].topY, 1e-5f)
        assertEquals(-0.40f, specs[1].topY, 1e-5f)
        assertEquals(-0.60f, specs[2].topY, 1e-5f)
        assertEquals(-0.80f, specs[3].topY, 1e-5f)
        assertEquals(-1.00f, specs[4].topY, 1e-5f)

        // Upper 2 steps stay dry above -0.58 m; lower 3 steps sit beneath water surface.
        assertFalse(specs[0].isSubmerged)
        assertFalse(specs[1].isSubmerged)
        assertTrue(specs[2].isSubmerged)
        assertTrue(specs[3].isSubmerged)
        assertTrue(specs[4].isSubmerged)

        assertEquals(0.0f, specs.first().startDistM, 1e-5f)
        assertEquals(FloodedBasinLayout.STAIR_TOTAL_RUN_M, specs.last().endDistM, 1e-5f)
    }

    @Test
    fun collectBoundaryStairAnchors_findsRealOpenDryFloodedPortalsAndIgnoresDryChunks() {
        val seed = 0x554E4B4EL
        val dryLayout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(1, 0), seed)
        assertFalse(FloodedBasinLayout.isChunkFlooded(1, 0, dryLayout.district))
        assertTrue(FloodedBasinLayout.collectBoundaryStairAnchors(dryLayout).isEmpty())

        var foundAnchorCount = 0
        var testedBorderChunk = false
        for (cx in -12..12) {
            for (cz in -12..12) {
                if (!RegionCatalog.regionForChunk(cx, cz).id.equals(FloodedBasinLayout.FLOODED_REGION_ID)) {
                    continue
                }
                val adjDry = !FloodedBasinLayout.isChunkFlooded(cx, cz - 1) ||
                    !FloodedBasinLayout.isChunkFlooded(cx, cz + 1) ||
                    !FloodedBasinLayout.isChunkFlooded(cx - 1, cz) ||
                    !FloodedBasinLayout.isChunkFlooded(cx + 1, cz)
                if (!adjDry) continue
                testedBorderChunk = true
                val layout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed)
                val anchors = FloodedBasinLayout.collectBoundaryStairAnchors(layout)
                foundAnchorCount += anchors.size
                for (a in anchors) {
                    assertEquals(0.0f, a.upperY, 1e-6f)
                    assertEquals(-1.00f, a.lowerY, 1e-6f)
                    assertEquals(1.50f, a.runM, 1e-6f)
                    // At portal threshold (dist = 0), opening-accurate sampler must return 0.00 m.
                    assertEquals(
                        0.0f,
                        FloodedBasinLayout.sampleGroundHeightForAnchors(a.worldX, a.worldZ, true, anchors),
                        1e-4f
                    )
                    // Far beyond stair run inside basin, sampler must return -1.00 m.
                    val deepX = a.worldX + when (a.side) {
                        CardinalSide.WEST -> 4.0
                        CardinalSide.EAST -> -4.0
                        else -> 0.0
                    }
                    val deepZ = a.worldZ + when (a.side) {
                        CardinalSide.NORTH -> 4.0
                        CardinalSide.SOUTH -> -4.0
                        else -> 0.0
                    }
                    assertEquals(
                        -1.00f,
                        FloodedBasinLayout.sampleGroundHeightForAnchors(deepX, deepZ, true, anchors),
                        1e-4f
                    )
                }
                if (foundAnchorCount > 0) break
            }
            if (foundAnchorCount > 0) break
        }
        assertTrue("Expected at least one FLOODED_INFRASTRUCTURE border chunk", testedBorderChunk)
        assertTrue("Expected open DRY <-> FLOODED stair anchors on border chunks", foundAnchorCount > 0)
    }

    @Test
    fun planarReflectionMirrorsCorrectlyAcrossLoweredWaterPlane() {
        // Upper dry floor player (groundY = 0.0, eyeY = 1.44): mirror = 2*(-0.58) - 1.44 = -2.60 m.
        val upper = PlanarWaterMath.computeMirroredCamera(
            eyeX = 0.0, eyeY = 1.44, eyeZ = 0.0,
            fwdX = 0.0, fwdY = -0.2, fwdZ = -0.98,
            upX = 0.0, upY = 0.98, upZ = -0.2
        )
        assertEquals(-2.60, upper.eyeY, 1e-6)

        // Wading basin player (groundY = -1.00, eyeY = 0.44): mirror = 2*(-0.58) - 0.44 = -1.60 m.
        val wading = PlanarWaterMath.computeMirroredCamera(
            eyeX = 0.0, eyeY = 0.44, eyeZ = 0.0,
            fwdX = 0.0, fwdY = -0.2, fwdZ = -0.98,
            upX = 0.0, upY = 0.98, upZ = -0.2
        )
        assertEquals(-1.60, wading.eyeY, 1e-6)
    }

    @Test
    fun wetWallBandTracksLoweredWaterLineStrictly() {
        // At -0.58 m waterline (hAbove = 0.0), wall is fully soaked.
        val hWater = (-0.58f - PlanarWaterMath.WATER_PLANE_Y_M.toFloat())
        assertEquals(1.0f, PlanarWaterMath.wetWallFactor(hWater), 1e-5f)
        assertEquals(PlanarWaterMath.WET_WALL_ALBEDO_FACTOR, PlanarWaterMath.wetWallAlbedoMultiplier(hWater), 1e-5f)

        // At -0.10 m (hAbove = 0.48 m above -0.58 m waterline), wall is strictly dry.
        val hDry = (-0.10f - PlanarWaterMath.WATER_PLANE_Y_M.toFloat())
        assertEquals(0.0f, PlanarWaterMath.wetWallFactor(hDry), 1e-6f)
        assertEquals(1.0f, PlanarWaterMath.wetWallAlbedoMultiplier(hDry), 1e-6f)
    }

    @Test
    fun wadingDragAudioClassificationAndDebugStatusWorkAcrossSteps() {
        assertEquals(0.0f, FloodedBasinLayout.waterDepthAt(0.0f), 1e-6f)
        assertEquals(0.0f, FloodedBasinLayout.waterDepthAt(-0.40f), 1e-6f)
        assertEquals(0.02f, FloodedBasinLayout.waterDepthAt(-0.60f), 1e-5f)
        assertEquals(0.42f, FloodedBasinLayout.waterDepthAt(-1.00f), 1e-5f)

        assertEquals(1.0f, FloodedBasinLayout.wadingSpeedMultiplier(0.0f), 1e-6f)
        assertEquals(0.85f, FloodedBasinLayout.wadingSpeedMultiplier(0.42f), 1e-5f)

        assertEquals(
            SurfaceMaterialType.CONCRETE,
            EnvironmentAudioController.classifyBasinSurface(false, false, false, playerGroundY = -0.20f)
        )
        assertEquals(
            SurfaceMaterialType.CONCRETE,
            EnvironmentAudioController.classifyBasinSurface(false, false, false, playerGroundY = -0.40f)
        )
        assertEquals(
            SurfaceMaterialType.WATER,
            EnvironmentAudioController.classifyBasinSurface(false, false, false, playerGroundY = -0.60f)
        )
        assertEquals(
            SurfaceMaterialType.WATER,
            EnvironmentAudioController.classifyBasinSurface(false, false, false, playerGroundY = -1.00f)
        )
        assertEquals(
            SurfaceMaterialType.TRAIN_METAL,
            EnvironmentAudioController.classifyBasinSurface(true, false, false, playerGroundY = -1.00f)
        )

        assertEquals("BASIN: y=0.00 depth=0.00m", FloodedBasinLayout.formatDebugStatus(0.0f))
        assertEquals("BASIN: y=-1.00 depth=0.42m", FloodedBasinLayout.formatDebugStatus(-1.00f))
    }

    @Test
    fun cacheSchemaBumpedToV7RejectsV6BlobAndShaderSignatureTracksBasin() {
        assertEquals(11, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("ue3_edge_basin=-0.58"))

        val validV7 = RuntimeMaterialCache.encode(byteArrayOf(5, 10, 15, 20))
        val forgedV6 = validV7.copyOf()
        ByteBuffer.wrap(forgedV6).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 6)
        assertNull("v6 cache payload must be rejected under schema v7", RuntimeMaterialCache.decodeAndValidate(forgedV6))

        val tmp = Files.createTempDirectory("basin_cache_v7").toFile()
        try {
            val cache = RuntimeMaterialCache(tmp)
            val key = RuntimeMaterialCache.keyFor(
                backend = "VULKAN",
                materialName = UltraWaterShader.MATERIAL_NAME,
                optionsSignature = UltraWaterShader.OPTIONS_SIGNATURE,
                fragmentSource = UltraWaterShader.FRAGMENT_SOURCE,
                targetApi = "VULKAN",
                platform = "MOBILE"
            )
            val f = File(tmp, "${key.toDigest()}.fmat")
            f.writeBytes(forgedV6)
            assertNull(cache.load(key))
            assertFalse("Stale v6 blob must be deleted", f.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun noStaleWaterPlaneHeightsRemainInGeometryOrPlanarWaterMath() {
        val cgb = File("src/main/java/com/example/world/ChunkGeometryBuilder.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/world/ChunkGeometryBuilder.kt")
        val pwm = File("src/main/java/com/example/graphics/PlanarWaterMath.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/PlanarWaterMath.kt")
        assertTrue(cgb.isFile && pwm.isFile)
        val cgbSrc = cgb.readText()
        val pwmSrc = pwm.readText()
        assertFalse("ChunkGeometryBuilder must not use stale 0.026f water height", cgbSrc.contains("0.026f"))
        assertFalse("ChunkGeometryBuilder must not use stale 0.019f water slab height", cgbSrc.contains("0.019f"))
        assertFalse("PlanarWaterMath must not hardcode 0.026", pwmSrc.contains("0.026"))
    }
}
