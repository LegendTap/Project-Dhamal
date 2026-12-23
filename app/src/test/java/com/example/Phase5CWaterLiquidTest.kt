package com.example

import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RelativeBox2D
import com.example.graphics.RuntimeMaterialCache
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

class Phase5CWaterLiquidTest {

    @Test
    fun cacheSchemaV6_rejectsAndPurgesV5Blob() {
        assertEquals(10, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV6 = RuntimeMaterialCache.encode(byteArrayOf(11, 22, 33, 44, 55))
        val forgedV5 = validV6.copyOf()
        ByteBuffer.wrap(forgedV5).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 5)
        assertNull("v5 payload must be rejected under v6", RuntimeMaterialCache.decodeAndValidate(forgedV5))

        val tmp = Files.createTempDirectory("liquid_cache_v6").toFile()
        try {
            val cache = RuntimeMaterialCache(tmp)
            val key = RuntimeMaterialCache.keyFor(
                backend = "VULKAN",
                materialName = "UndergroundWaterUltraPlanar",
                optionsSignature = "SURFACE|LIT|ULTRA_LIQUID_5TAP",
                fragmentSource = "void material(){}",
                targetApi = "VULKAN",
                platform = "MOBILE"
            )
            val f = File(tmp, "${key.toDigest()}.fmat")
            f.writeBytes(forgedV5)
            assertNull(cache.load(key))
            assertFalse("Stale v5 file must be purged", f.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun worldSpaceContinuity_wavesCausticsAndShorelineHaveZeroChunkBorderJump() {
        val boundaries = listOf(0.0f, 64.0f, -64.0f, 128.0f)
        val eps = 0.001f
        val time = 4.35f
        for (bx in boundaries) {
            val z = 19.7f
            val (lx, ly) = PlanarWaterMath.evaluateWaveFieldSlope(bx - eps, z, time)
            val (rx, ry) = PlanarWaterMath.evaluateWaveFieldSlope(bx + eps, z, time)
            assertTrue("Wave slope X jumped at x=$bx: $lx vs $rx", abs(lx - rx) < 0.005f)
            assertTrue("Wave slope Y jumped at x=$bx: $ly vs $ry", abs(ly - ry) < 0.005f)

            val cLeft = PlanarWaterMath.evaluateCausticsIntensity(bx - eps, z, time)
            val cRight = PlanarWaterMath.evaluateCausticsIntensity(bx + eps, z, time)
            assertTrue("Caustics jumped at x=$bx: $cLeft vs $cRight", abs(cLeft - cRight) < 0.01f)

            val nLeft = PlanarWaterMath.waveNoise((bx - eps) * 0.31f + 6.4f, z * 0.31f + 1.9f)
            val nRight = PlanarWaterMath.waveNoise((bx + eps) * 0.31f + 6.4f, z * 0.31f + 1.9f)
            assertTrue("Shoreline noise jumped at x=$bx: $nLeft vs $nRight", abs(nLeft - nRight) < 0.01f)
        }
    }

    @Test
    fun dripRing_decaysSmoothlyAndIsContinuousWithinCell() {
        var maxMidEnv = 0f
        var endEnv = 1f
        for (i in 0..20) {
            val t = i * 0.14f
            val sample = PlanarWaterMath.evaluateDripRingContribution(1.75f, 1.75f, t, phaseOffset = 0f)
            if (sample.envelope > maxMidEnv) maxMidEnv = sample.envelope
            endEnv = sample.envelope
        }
        assertTrue("Expected drip ring envelope to activate mid-cycle", maxMidEnv > 0.05f)
        assertTrue("Expected drip ring envelope strictly bounded <= 1", maxMidEnv <= 1f && endEnv <= 1f)

        val (dLeft, dRight) =
            PlanarWaterMath.evaluateDripRingContribution(1.75f - 0.001f, 1.75f, 1.2f) to
                PlanarWaterMath.evaluateDripRingContribution(1.75f + 0.001f, 1.75f, 1.2f)
        assertTrue(abs(dLeft.envelope - dRight.envelope) < 0.05f)
    }

    @Test
    fun distortedReflectionUv_attenuatesWithDistanceAndClampsStrictly() {
        val near = PlanarWaterMath.computeDistortedReflectionUv(0.50f, 0.50f, 0.18f, -0.14f, distM = 3.0f)
        val far = PlanarWaterMath.computeDistortedReflectionUv(0.50f, 0.50f, 0.18f, -0.14f, distM = 25.0f)
        assertTrue("Near ripple distortion must exceed far distortion", abs(near.first - 0.50f) > abs(far.first - 0.50f))

        val edgeHigh = PlanarWaterMath.computeDistortedReflectionUv(0.99f, 0.01f, 2.0f, 2.0f, distM = 2.0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MAX, edgeHigh.first, 0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MAX, edgeHigh.second, 0f)

        val edgeLow = PlanarWaterMath.computeDistortedReflectionUv(0.01f, 0.99f, -2.0f, -2.0f, distM = 2.0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MIN, edgeLow.first, 0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MIN, edgeLow.second, 0f)

        val nanSafe = PlanarWaterMath.computeDistortedReflectionUv(Float.NaN, 0.5f, 0.1f, 0.1f, distM = 4.0f)
        assertEquals(0.5f, nanSafe.first, 0f)
    }

    @Test
    fun murkyDepthAbsorption_andShorelineFeather_matchLiquidWaterOptics() {
        val shallow = PlanarWaterMath.evaluateMurkyDepthAbsorption(depth01 = 0.08f, ndv = 0.9f)
        val deep = PlanarWaterMath.evaluateMurkyDepthAbsorption(depth01 = 0.95f, ndv = 0.25f)
        assertTrue(shallow.r in 0f..1f && shallow.g in 0f..1f && shallow.b in 0f..1f)
        assertTrue(deep.r in 0f..1f && deep.g in 0f..1f && deep.b in 0f..1f)
        assertTrue("Red must attenuate faster than green/blue in murky water", shallow.r < shallow.g && shallow.g < shallow.b)
        assertTrue("Deep water must transmit less light than shallow water", deep.g < shallow.g && deep.b < shallow.b)

        val dryBox = RelativeBox2D(minX = -64f, minZ = -10f, maxX = 0f, maxZ = 54f)
        assertEquals(0f, PlanarWaterMath.computeDryBorderBoxDist(-1f, 10f, dryBox), 1e-5f)
        assertEquals(3f, PlanarWaterMath.computeDryBorderBoxDist(3f, 10f, dryBox), 1e-5f)

        val edgeFade = PlanarWaterMath.evaluateShorelineFactor(minDryEdgeDistM = 0.0f, shoreNoise01 = 0.2f)
        val midFade = PlanarWaterMath.evaluateShorelineFactor(minDryEdgeDistM = 1.5f, shoreNoise01 = 0.5f)
        val deepFade = PlanarWaterMath.evaluateShorelineFactor(minDryEdgeDistM = 8.0f, shoreNoise01 = 0.5f)
        assertEquals(0f, edgeFade, 1e-6f)
        assertTrue(midFade in 0.05f..0.95f)
        assertEquals(1f, deepFade, 1e-6f)
    }

    @Test
    fun opticalConstants_killPlasticGlareAndPreserveWetWallBand() {
        val f0 = 0.16f * PlanarWaterMath.WATER_FILAMENT_REFLECTANCE * PlanarWaterMath.WATER_FILAMENT_REFLECTANCE
        assertEquals("Filament reflectance 0.35 must map to water F0 ~0.02", 0.02f, f0, 0.002f)
        assertTrue(PlanarWaterMath.WATER_ROUGHNESS_MIN >= 0.06f && PlanarWaterMath.WATER_ROUGHNESS_MAX <= 0.125f)
        assertEquals(5, PlanarWaterMath.REFLECTION_TAP_COUNT)
        assertEquals(0.24f, PlanarWaterMath.wetWallBandTop(0f), 1e-6f)
        assertEquals(0.36f, PlanarWaterMath.wetWallBandTop(1f), 1e-6f)
    }
}
