package com.example

import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.BackendSwitchState
import com.example.graphics.EffectiveWaterTier
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.sqrt

class Phase5CHotfix2Test {

    @Test
    fun runtimeMaterialCache_usesSchemaV6AndRejectsOldPayload() {
        assertEquals(10, MaterialCacheKey.CACHE_SCHEMA_VERSION)

        val payload = byteArrayOf(10, 20, 30, 40, 50)
        val encodedV6 = RuntimeMaterialCache.encode(payload)
        val decodedV6 = RuntimeMaterialCache.decodeAndValidate(encodedV6)
        assertNotNull(decodedV6)
        assertTrue(payload.contentEquals(decodedV6!!))

        // Corrupt the schemaVersion field from 6 to 5 and confirm rejection.
        val forgedV5 = encodedV6.copyOf()
        ByteBuffer.wrap(forgedV5).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 5)
        assertNull("v5 cache payload must be rejected under schema v6", RuntimeMaterialCache.decodeAndValidate(forgedV5))

        val tmpDir = Files.createTempDirectory("fmat_v5_test").toFile()
        try {
            val cache = RuntimeMaterialCache(tmpDir)
            val key = RuntimeMaterialCache.keyFor(
                backend = "OPENGL",
                materialName = "TestMat",
                optionsSignature = "opt=1",
                fragmentSource = "void material(){}",
                targetApi = "OPENGL",
                platform = "MOBILE"
            )
            val file = java.io.File(tmpDir, "${key.toDigest()}.fmat")
            file.writeBytes(forgedV5)

            assertNull("v5 file on disk must miss and be deleted", cache.load(key))
            assertFalse("Stale v5 file should have been purged", file.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
            assertEquals(1, cache.getStats().misses)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun runtimeMaterialCache_keyDigestIncludesTargetApiAndPlatformAndValidatesBoth() {
        val base = RuntimeMaterialCache.keyFor(
            backend = "VULKAN",
            materialName = "WaterUltra",
            optionsSignature = "blend=transparent",
            fragmentSource = "void material(){}",
            targetApi = "VULKAN",
            platform = "MOBILE"
        )
        val diffTargetApi = RuntimeMaterialCache.keyFor(
            backend = "VULKAN",
            materialName = "WaterUltra",
            optionsSignature = "blend=transparent",
            fragmentSource = "void material(){}",
            targetApi = "OPENGL",
            platform = "MOBILE"
        )
        val diffPlatform = RuntimeMaterialCache.keyFor(
            backend = "VULKAN",
            materialName = "WaterUltra",
            optionsSignature = "blend=transparent",
            fragmentSource = "void material(){}",
            targetApi = "VULKAN",
            platform = "DESKTOP"
        )
        assertNotEquals(base.toDigest(), diffTargetApi.toDigest())
        assertNotEquals(base.toDigest(), diffPlatform.toDigest())

        for (bad in listOf("", "  ", "AUTO", "AUTO_VULKAN", "METAL")) {
            val badBackend = runCatching {
                RuntimeMaterialCache.keyFor(bad, "M", "o", "s")
            }.isFailure
            assertTrue("Expected backend '$bad' to fail", badBackend)

            val badTargetApi = runCatching {
                RuntimeMaterialCache.keyFor("VULKAN", "M", "o", "s", targetApi = bad)
            }.isFailure
            assertTrue("Expected targetApi '$bad' to fail", badTargetApi)
        }

        val badPlatform = runCatching {
            RuntimeMaterialCache.keyFor("VULKAN", "M", "o", "s", targetApi = "VULKAN", platform = "  ")
        }.isFailure
        assertTrue("Expected blank platform to fail", badPlatform)
    }

    @Test
    fun backendSwitchBreadcrumb_evaluatesStartupRecoveryDecisions() {
        val clean = BackendSwitchBreadcrumb.evaluateStartupRecovery(null, null)
        assertFalse(clean.previousLaunchAborted)
        assertFalse(clean.forceFallbackToVulkan)
        assertNull(clean.diagnosticLabel)

        val ok = BackendSwitchBreadcrumb.evaluateStartupRecovery(
            BackendSwitchBreadcrumb.STEP_FIRST_FRAME_OK,
            "OPENGL"
        )
        assertFalse(ok.previousLaunchAborted)
        assertFalse(ok.forceFallbackToVulkan)
        assertNull(ok.diagnosticLabel)

        val abortedGles = BackendSwitchBreadcrumb.evaluateStartupRecovery(
            BackendSwitchBreadcrumb.STEP_CREATE_ENGINE,
            "OPENGL"
        )
        assertTrue(abortedGles.previousLaunchAborted)
        assertTrue(abortedGles.forceFallbackToVulkan)
        val glesLabel = checkNotNull(abortedGles.diagnosticLabel)
        assertTrue(glesLabel.contains("CREATE_ENGINE"))
        assertTrue(glesLabel.contains("OPENGL"))

        val abortedVulkan = BackendSwitchBreadcrumb.evaluateStartupRecovery(
            BackendSwitchBreadcrumb.STEP_INIT_WORLD,
            "VULKAN"
        )
        assertTrue(abortedVulkan.previousLaunchAborted)
        assertFalse(abortedVulkan.forceFallbackToVulkan)
        assertTrue(abortedVulkan.diagnosticLabel!!.contains("INIT_WORLD"))

        val abortedUnknown = BackendSwitchBreadcrumb.evaluateStartupRecovery(
            BackendSwitchBreadcrumb.STEP_DESTROY_OLD,
            null
        )
        assertTrue(abortedUnknown.previousLaunchAborted)
        assertFalse(abortedUnknown.forceFallbackToVulkan)
        assertTrue(abortedUnknown.diagnosticLabel!!.contains("UNKNOWN"))
    }

    @Test
    fun backendSwitchState_deferredSwitchPreventsReentryAndRecoversOnError() {
        val state = BackendSwitchState()
        assertFalse(state.isSwitching)
        assertTrue(state.beginDeferredSwitch())
        assertTrue(state.isSwitching)
        assertFalse("Second deferred begin must be rejected while switching", state.beginDeferredSwitch())
        assertNull("runSwitch must be blocked while deferred switch active", state.runSwitch { 1 })

        state.finishDeferredSwitch(IllegalStateException("GLES init aborted"))
        assertFalse(state.isSwitching)
        assertEquals("GLES init aborted", state.lastError)

        assertTrue(state.beginDeferredSwitch())
        state.finishDeferredSwitch(null)
        assertFalse(state.isSwitching)
        assertNull(state.lastError)
    }

    @Test
    fun planarWaterMath_computeMirroredCameraPreservesHandednessAndOrthogonality() {
        val poses = listOf(
            // Level forward camera looking -Z
            Triple(doubleArrayOf(0.0, 1.65, 5.0), doubleArrayOf(0.0, 0.0, -1.0), doubleArrayOf(0.0, 1.0, 0.0)),
            // Pitched down diagonal camera
            Triple(doubleArrayOf(-3.2, 1.50, -12.4), doubleArrayOf(0.42, -0.35, -0.84), doubleArrayOf(0.0, 1.0, 0.0)),
            // Pitched up slightly looking +Z
            Triple(doubleArrayOf(1.1, 0.90, 2.0), doubleArrayOf(-0.25, 0.22, 0.94), doubleArrayOf(0.0, 1.0, 0.0))
        )

        for ((eye, rawFwd, rawUp) in poses) {
            val fLen = sqrt(rawFwd[0] * rawFwd[0] + rawFwd[1] * rawFwd[1] + rawFwd[2] * rawFwd[2])
            val fx = rawFwd[0] / fLen
            val fy = rawFwd[1] / fLen
            val fz = rawFwd[2] / fLen

            val origRightX = fy * rawUp[2] - fz * rawUp[1]
            val origRightY = fz * rawUp[0] - fx * rawUp[2]
            val origRightZ = fx * rawUp[1] - fy * rawUp[0]
            val rLen = sqrt(origRightX * origRightX + origRightY * origRightY + origRightZ * origRightZ)

            val mirrored = PlanarWaterMath.computeMirroredCamera(
                eyeX = eye[0], eyeY = eye[1], eyeZ = eye[2],
                fwdX = rawFwd[0], fwdY = rawFwd[1], fwdZ = rawFwd[2],
                upX = rawUp[0], upY = rawUp[1], upZ = rawUp[2]
            )

            // Eye Y mirrored strictly across PlanarWaterMath.WATER_PLANE_Y_M (-0.58 m sunken basin).
            val expectedEyeY = 2.0 * PlanarWaterMath.WATER_PLANE_Y_M - eye[1]
            assertEquals(eye[0], mirrored.eyeX, 1e-9)
            assertEquals(expectedEyeY, mirrored.eyeY, 1e-9)
            assertEquals(eye[2], mirrored.eyeZ, 1e-9)

            val mFx = mirrored.targetX - mirrored.eyeX
            val mFy = mirrored.targetY - mirrored.eyeY
            val mFz = mirrored.targetZ - mirrored.eyeZ
            val dot = mFx * mirrored.upX + mFy * mirrored.upY + mFz * mirrored.upZ
            assertTrue("Mirrored fwd and up must stay orthogonal (dot=$dot)", abs(dot) < 1e-6)

            val upLen = sqrt(mirrored.upX * mirrored.upX + mirrored.upY * mirrored.upY + mirrored.upZ * mirrored.upZ)
            assertEquals(1.0, upLen, 1e-6)

            // Handedness check: right' = fwd' x up' matches +right (mirrored Y negated => determinant +1).
            val mRightX = mFy * mirrored.upZ - mFz * mirrored.upY
            val mRightY = mFz * mirrored.upX - mFx * mirrored.upZ
            val mRightZ = mFx * mirrored.upY - mFy * mirrored.upX
            val mRightLen = sqrt(mRightX * mRightX + mRightY * mRightY + mRightZ * mRightZ)
            assertEquals(1.0, mRightLen, 1e-6)

            val detSign =
                (mRightX / mRightLen) * (origRightX / rLen) +
                    (mRightY / mRightLen) * (-origRightY / rLen) +
                    (mRightZ / mRightLen) * (origRightZ / rLen)
            assertTrue("Mirrored frame must remain right-handed (detSign=$detSign)", detSign > 0.99)
        }
    }

    @Test
    fun planarWaterMath_computeHalfResSizeClampsAndHandlesDegenerateInputs() {
        val zero = PlanarWaterMath.computeHalfResSize(0, 1080)
        assertFalse(zero.isValid)
        assertEquals(0, zero.width)
        assertEquals(0, zero.height)

        val neg = PlanarWaterMath.computeHalfResSize(2400, -10)
        assertFalse(neg.isValid)

        val phone = PlanarWaterMath.computeHalfResSize(2400, 1080)
        assertTrue(phone.isValid)
        assertEquals(1200, phone.width)
        assertEquals(540, phone.height)

        val tablet = PlanarWaterMath.computeHalfResSize(3840, 2160)
        assertEquals(PlanarWaterMath.MAX_REFLECTION_WIDTH, tablet.width)
        assertEquals(PlanarWaterMath.MAX_REFLECTION_HEIGHT, tablet.height)

        val tiny = PlanarWaterMath.computeHalfResSize(10, 8)
        assertEquals(PlanarWaterMath.MIN_REFLECTION_DIM, tiny.width)
        assertEquals(PlanarWaterMath.MIN_REFLECTION_DIM, tiny.height)
    }

    @Test
    fun planarWaterMath_clampReflectionUvKeepsBoundsStrictAndHandlesNaN() {
        val low = PlanarWaterMath.clampReflectionUv(-0.5f, 0.0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MIN, low.first, 0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MIN, low.second, 0f)

        val high = PlanarWaterMath.clampReflectionUv(1.0f, 3.2f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MAX, high.first, 0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MAX, high.second, 0f)

        val nan = PlanarWaterMath.clampReflectionUv(Float.NaN, 0.4f)
        assertEquals(0.5f, nan.first, 0f)
        assertEquals(0.4f, nan.second, 0f)
    }

    @Test
    fun planarWaterMath_tierIsolationAndCullingMatchPolicy() {
        assertEquals(
            EffectiveWaterTier.LOW_OPAQUE,
            PlanarWaterMath.resolveEffectiveWaterTier("LOW", UltraWaterMode.PLANAR, true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("MEDIUM", UltraWaterMode.PLANAR, true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("HIGH", UltraWaterMode.PLANAR, true)
        )
        assertEquals(
            EffectiveWaterTier.ULTRA_PLANAR,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.PLANAR, true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.STD, true)
        )
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier("ULTRA", UltraWaterMode.PLANAR, false)
        )

        assertTrue(
            PlanarWaterMath.shouldRenderPlanarPass(
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                renderTargetAvailable = true,
                isTransitMode = false,
                hasLoadedFloodedChunk = true,
                nearestFloodedDistM = 12.0,
                camEyeWorldY = 1.44
            )
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("HIGH", UltraWaterMode.PLANAR, true, false, true, 12.0, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.STD, true, false, true, 12.0, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.PLANAR, false, false, true, 12.0, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.PLANAR, true, true, true, 12.0, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.PLANAR, true, false, false, 12.0, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.PLANAR, true, false, true, 64.1, 1.65)
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass("ULTRA", UltraWaterMode.PLANAR, true, false, true, 12.0, PlanarWaterMath.WATER_PLANE_Y_M + 0.01)
        )
    }

    @Test
    fun planarWaterMath_wetWallFactorSmoothlyDecaysOverBandHeight() {
        assertEquals(1f, PlanarWaterMath.wetWallFactor(-0.1f), 1e-6f)
        assertEquals(1f, PlanarWaterMath.wetWallFactor(0f), 1e-6f)
        val q1 = PlanarWaterMath.wetWallFactor(0.075f)
        val mid = PlanarWaterMath.wetWallFactor(0.15f)
        val q3 = PlanarWaterMath.wetWallFactor(0.225f)
        assertTrue(q1 > mid && mid > q3)
        assertEquals(0.5f, mid, 1e-5f)
        assertEquals(0f, PlanarWaterMath.wetWallFactor(0.30f), 1e-6f)
        assertEquals(0f, PlanarWaterMath.wetWallFactor(1.5f), 1e-6f)
    }
}
