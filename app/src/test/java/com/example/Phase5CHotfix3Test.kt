package com.example

import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.EffectiveWaterTier
import com.example.graphics.EngineTeardownGuard
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class Phase5CHotfix3Test {

    @Test
    fun teardownOrder_andGuardPreventDoubleDestroyAndEnforceSafeSequence() {
        val order = BackendSwitchBreadcrumb.SAFE_TEARDOWN_ORDER
        assertEquals(BackendSwitchBreadcrumb.STEP_DESTROY_STOP_LOOP, order.first())
        assertEquals(BackendSwitchBreadcrumb.STEP_DESTROY_ENGINE, order.last())
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_FLUSH) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_SWAPCHAIN))
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_TRAIN) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_LINING))
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_WORLD) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_MATERIALS))
        assertTrue(
            "MaterialInstances referencing reflectionMap MUST be destroyed strictly before PlanarWaterReflectionController textures",
            order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_MATERIALS) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR)
        )
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_VIEW_SCENE))
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_VIEW_SCENE) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_ENGINE))

        val guard = EngineTeardownGuard()
        assertFalse(guard.isTearingDown)
        assertTrue(guard.beginTeardown())
        assertTrue(guard.isTearingDown)
        assertFalse("Concurrent teardown entry must be rejected", guard.beginTeardown())

        assertTrue("First SwapChain destroy succeeds", guard.markSwapChainDestroyedOnce())
        assertFalse("Second SwapChain destroy must be blocked", guard.markSwapChainDestroyedOnce())

        order.forEach { guard.recordStep(it) }
        assertEquals(order, guard.steps)

        guard.endTeardownAfterRecreate()
        assertFalse(guard.isTearingDown)
        assertTrue(guard.steps.isEmpty())
        assertTrue(guard.beginTeardown())
        assertTrue(guard.markSwapChainDestroyedOnce())

        val recovery = BackendSwitchBreadcrumb.evaluateStartupRecovery(
            BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR,
            "OPENGL_ES"
        )
        assertTrue(recovery.previousLaunchAborted)
        assertTrue(recovery.forceFallbackToVulkan)
        assertEquals("PREV ABORT @ DESTROY_PLANAR (OPENGL_ES)", recovery.diagnosticLabel)
    }

    @Test
    fun waterVisibility_layerMasksAndFallbackStatusExposeEveryModeCleanly() {
        // Main view MUST include world (0x01), water (0x02), AND flooded floor slab (0x04).
        assertTrue((PlanarWaterMath.MAIN_VISIBLE_LAYERS and PlanarWaterMath.WORLD_LAYER_BIT) != 0)
        assertTrue((PlanarWaterMath.MAIN_VISIBLE_LAYERS and PlanarWaterMath.WATER_LAYER_BIT) != 0)
        assertTrue((PlanarWaterMath.MAIN_VISIBLE_LAYERS and PlanarWaterMath.SUB_WATER_FLOOR_LAYER_BIT) != 0)

        // Reflection view MUST include world (0x01) and EXCLUDE water (0x02) + flooded floor underside (0x04).
        assertTrue((PlanarWaterMath.REFLECTION_VISIBLE_LAYERS and PlanarWaterMath.WORLD_LAYER_BIT) != 0)
        assertEquals(0, PlanarWaterMath.REFLECTION_VISIBLE_LAYERS and PlanarWaterMath.WATER_LAYER_BIT)
        assertEquals(0, PlanarWaterMath.REFLECTION_VISIBLE_LAYERS and PlanarWaterMath.SUB_WATER_FLOOR_LAYER_BIT)

        // Toggle & fallback invariants never drop into an invisible/hidden state.
        assertEquals(
            EffectiveWaterTier.ULTRA_PLANAR,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.PLANAR, renderTargetAvailable = true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.STD, renderTargetAvailable = true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.PLANAR, renderTargetAvailable = false)
        )
        assertEquals(
            EffectiveWaterTier.LOW_OPAQUE,
            PlanarWaterMath.resolveEffectiveWaterTier("LOW", UltraWaterMode.PLANAR, renderTargetAvailable = true)
        )

        assertEquals(
            "WTR: ON(n=9) PLANAR 5-TAP d=0.28 RT=1200x540 OK",
            PlanarWaterMath.formatWaterStatusLine(9, EffectiveWaterTier.ULTRA_PLANAR, true, "1200x540", null)
        )
        assertEquals(
            "WTR: ON(n=9) STD",
            PlanarWaterMath.formatWaterStatusLine(9, EffectiveWaterTier.STANDARD_TRANSPARENT, false, "1200x540", null)
        )
        assertEquals(
            "WTR: ON(n=9) FALLBACK: RT_INIT_FAILED",
            PlanarWaterMath.formatWaterStatusLine(9, EffectiveWaterTier.STANDARD_TRANSPARENT, false, "FALLBACK", "RT_INIT_FAILED")
        )
    }

    @Test
    fun mirroredCamera_mirrorsActualEyeHeightNotFeet() {
        val eyeHeight = 1.44
        val mirrored = PlanarWaterMath.computeMirroredCamera(
            eyeX = 0.0,
            eyeY = eyeHeight,
            eyeZ = 0.0,
            fwdX = 0.0,
            fwdY = -0.25,
            fwdZ = -0.968,
            upX = 0.0,
            upY = 0.968,
            upZ = -0.25,
            planeY = PlanarWaterMath.WATER_PLANE_Y_M
        )
        val expectedEyeY = 2.0 * PlanarWaterMath.WATER_PLANE_Y_M - eyeHeight
        assertEquals(expectedEyeY, mirrored.eyeY, 1e-6)
        assertTrue("Mirrored eye must sit well below water plane (got ${mirrored.eyeY})", mirrored.eyeY < -1.0)
    }

    @Test
    fun wetWallMath_staysWithinLowBrickCourseBandAndStrictlyDryAboveHalfMeter() {
        val bandMin = PlanarWaterMath.wetWallBandTop(0f)
        val bandMax = PlanarWaterMath.wetWallBandTop(1f)
        assertEquals(0.24f, bandMin, 1e-6f)
        assertEquals(0.36f, bandMax, 1e-6f)

        // Full natural soaking right at waterline (h = 0.0 m).
        assertEquals(PlanarWaterMath.WET_WALL_ALBEDO_FACTOR, PlanarWaterMath.wetWallAlbedoMultiplier(0.0f), 1e-5f)
        assertEquals(1.0f, PlanarWaterMath.wetWallFactor(0.0f, bandMax), 1e-5f)

        // Monotonic fade across the 0.0 -> 0.36 m band (roughly 2-3 brick courses).
        val a05 = PlanarWaterMath.wetWallAlbedoMultiplier(0.05f, bandMax)
        val a18 = PlanarWaterMath.wetWallAlbedoMultiplier(0.18f, bandMax)
        val a30 = PlanarWaterMath.wetWallAlbedoMultiplier(0.30f, bandMax)
        assertTrue(a05 < a18 && a18 < a30 && a30 < 1.0f)

        // Strictly dry (1.0x albedo, 0.0 factor) above band top and at mid-wall heights.
        for (dryH in listOf(0.36f, 0.50f, 1.0f, 1.5f)) {
            assertEquals("Expected zero wetness at h=$dryH", 0.0f, PlanarWaterMath.wetWallFactor(dryH, bandMax), 1e-6f)
            assertEquals("Expected 1.0x albedo at h=$dryH", 1.0f, PlanarWaterMath.wetWallAlbedoMultiplier(dryH, bandMax), 1e-6f)
        }
    }

    @Test
    fun runtimeMaterialCache_bumpedToV4AndRejectsV3Blob() {
        assertEquals(4, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val vk = RuntimeMaterialCache.keyFor("VULKAN", "UndergroundWaterUltraPlanar", "opt", "void material(){}", "VULKAN", "MOBILE")
        val gl = RuntimeMaterialCache.keyFor("OPENGL", "UndergroundWaterUltraPlanar", "opt", "void material(){}", "OPENGL", "MOBILE")
        assertNotEquals(vk.toDigest(), gl.toDigest())

        val rawV4 = RuntimeMaterialCache.encode(byteArrayOf(7, 8, 9, 10))
        val forgedV3 = rawV4.copyOf()
        ByteBuffer.wrap(forgedV3).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 3)
        assertNull(RuntimeMaterialCache.decodeAndValidate(forgedV3))

        val tmp = Files.createTempDirectory("fmat_v4_test").toFile()
        try {
            val cache = RuntimeMaterialCache(tmp)
            val staleFile = java.io.File(tmp, "${vk.toDigest()}.fmat")
            staleFile.writeBytes(forgedV3)
            assertNull(cache.load(vk))
            assertFalse(staleFile.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
