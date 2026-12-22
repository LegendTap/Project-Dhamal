package com.example

import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.EffectiveWaterTier
import com.example.graphics.EngineTeardownGuard
import com.example.graphics.FootstepRippleRingBuffer
import com.example.graphics.HdrTargetFormat
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.PortalUniformData
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import com.example.graphics.UltraWaterShader
import com.example.world.FloodedBasinLayout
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

class Phase5DWaterUE2Test {

    @Test
    fun ultraTier_staysUltraPlanarInsideRecessedBasinAndRejectsV7Cache() {
        val groundY = FloodedBasinLayout.FLOODED_FLOOR_Y // -1.00 m
        val eyeY = groundY + 1.44 // 0.44 m world eye Y (+1.02 m above -0.58 m water)
        assertEquals(-1.00f, groundY, 1e-6f)
        assertEquals(-0.58, PlanarWaterMath.WATER_PLANE_Y_M, 1e-6)
        assertEquals(0.42f, FloodedBasinLayout.waterDepthAt(groundY), 1e-5f)

        assertEquals(
            EffectiveWaterTier.ULTRA_PLANAR,
            PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                renderTargetAvailable = true,
                ultraMaterialCompiled = true
            )
        )
        assertTrue(
            PlanarWaterMath.shouldRenderPlanarPass(
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                renderTargetAvailable = true,
                isTransitMode = false,
                hasLoadedFloodedChunk = true,
                nearestFloodedDistM = 0.0,
                camEyeWorldY = eyeY,
                ultraMaterialCompiled = true
            )
        )

        // Schema v8 rejects and deletes stale v7 cache blobs.
        assertEquals(8, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV8 = RuntimeMaterialCache.encode(byteArrayOf(42, 7, 13, 99))
        val forgedV7 = validV8.copyOf()
        ByteBuffer.wrap(forgedV7).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 7)
        assertNull("v7 payload must fail under schema v8", RuntimeMaterialCache.decodeAndValidate(forgedV7))

        val tmp = Files.createTempDirectory("water_ue2_v8").toFile()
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
            f.writeBytes(forgedV7)
            assertNull(cache.load(key))
            assertFalse("Stale v7 blob must be purged", f.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun analyticalBasinDepth_snellPath_andAboveWaterRefractionMask_matchStairSteps() {
        val northPortal = PortalUniformData(relX = 0f, relZ = 0f, dirX = 0f, dirZ = 1f)
        val portals = listOf(northPortal)

        // Upper dry step lip (< 0.60 m) clamps minimal wet edge.
        assertEquals(0.01f, PlanarWaterMath.evaluateAnalyticalBasinDepthM(0f, 0.40f, portals), 1e-4f)
        // Step 2 (-0.60 m beneath -0.58 m => 0.02 m).
        assertEquals(0.02f, PlanarWaterMath.evaluateAnalyticalBasinDepthM(0f, 0.72f, portals), 1e-4f)
        // Step 3 (-0.80 m beneath -0.58 m => 0.22 m).
        assertEquals(0.22f, PlanarWaterMath.evaluateAnalyticalBasinDepthM(0f, 1.05f, portals), 1e-4f)
        // Basin floor (-1.00 m beneath -0.58 m => 0.42 m).
        assertEquals(0.42f, PlanarWaterMath.evaluateAnalyticalBasinDepthM(0f, 1.45f, portals), 1e-4f)
        // Far away from portal or laterally outside corridor stays deep 0.42 m.
        assertEquals(0.42f, PlanarWaterMath.evaluateAnalyticalBasinDepthM(4.0f, 0.72f, portals), 1e-4f)

        // Snell optical path length is longer at grazing angles and safely clamped <= 2.5 m.
        val vertical = PlanarWaterMath.computeSnellOpticalPathLength(0.42f, 1.0f)
        val oblique = PlanarWaterMath.computeSnellOpticalPathLength(0.42f, 0.35f)
        val grazingClamped = PlanarWaterMath.computeSnellOpticalPathLength(0.42f, 0.01f)
        assertEquals(0.42f, vertical, 1e-4f)
        assertTrue(oblique > vertical)
        assertTrue(grazingClamped <= 2.5f && grazingClamped >= oblique)

        // Above-water refraction mask rejects screen borders, shallow lips, and bright wall jumps.
        val good = PlanarWaterMath.computeAboveWaterRefractionBlend(refrLuma = 0.14f, dryLuma = 0.15f, depthM = 0.35f, edgeSafe01 = 1.0f)
        val wallJump = PlanarWaterMath.computeAboveWaterRefractionBlend(refrLuma = 0.65f, dryLuma = 0.15f, depthM = 0.35f, edgeSafe01 = 1.0f)
        val dryEdge = PlanarWaterMath.computeAboveWaterRefractionBlend(refrLuma = 0.14f, dryLuma = 0.14f, depthM = 0.01f, edgeSafe01 = 1.0f)
        val border = PlanarWaterMath.computeAboveWaterRefractionBlend(refrLuma = 0.14f, dryLuma = 0.14f, depthM = 0.35f, edgeSafe01 = 0.0f)
        assertTrue("Clean submerged sample should blend refraction ($good)", good > 0.85f)
        assertEquals("Bright wall luminance jump must block smear", 0f, wallJump, 1e-4f)
        assertEquals("Dry lip must block smear", 0f, dryEdge, 1e-4f)
        assertEquals("Viewport border must block smear", 0f, border, 1e-4f)
    }

    @Test
    fun dispersiveStepPackets_depthScaling_oilSheenCap_reflectionRt_andStatusLine() {
        val shallowMult = PlanarWaterMath.depthSplashMultiplier(0.02f)
        val midMult = PlanarWaterMath.depthSplashMultiplier(0.22f)
        val deepMult = PlanarWaterMath.depthSplashMultiplier(0.42f)
        assertEquals(0f, PlanarWaterMath.depthSplashMultiplier(0f), 1e-6f)
        assertTrue(shallowMult < midMult && midMult < deepMult)
        assertEquals(1.0f, deepMult, 1e-4f)

        val bufShallow = FootstepRippleRingBuffer()
        bufShallow.tickAndMaybeSpawn(0.05f, 0.0, 0.0, inFloodedZone = true, waterDepthM = 0.02f)
        bufShallow.tickAndMaybeSpawn(0.05f, 1.2, 0.0, inFloodedZone = true, waterDepthM = 0.02f)
        val bufDeep = FootstepRippleRingBuffer()
        bufDeep.tickAndMaybeSpawn(0.05f, 0.0, 0.0, inFloodedZone = true, waterDepthM = 0.42f)
        bufDeep.tickAndMaybeSpawn(0.05f, 1.2, 0.0, inFloodedZone = true, waterDepthM = 0.42f)
        assertTrue(bufDeep.snapshot().single().strength > bufShallow.snapshot().single().strength)

        // Dispersive wave packet peaks behind expanding front and stays 0 outside envelope.
        val insidePacket = PlanarWaterMath.evaluateDispersiveStepPacket(distM = 0.65f, ageSec = 0.6f, strength = 1.0f, depthM = 0.42f)
        val aheadOfFront = PlanarWaterMath.evaluateDispersiveStepPacket(distM = 3.0f, ageSec = 0.4f, strength = 1.0f, depthM = 0.42f)
        assertEquals(0f, aheadOfFront, 1e-6f)
        assertTrue("Dispersive packet should oscillate cleanly inside envelope", abs(insidePacket) > 0f && abs(insidePacket) <= 1f)

        // Restrained oil sheen (~46% lower than 0.024f from 96458.jpg).
        assertEquals(0.013f, PlanarWaterMath.OIL_SHEEN_MAX_GAIN, 1e-6f)
        assertTrue(PlanarWaterMath.OIL_SHEEN_MAX_GAIN < PlanarWaterMath.PRIOR_OIL_SHEEN_GAIN * 0.6f)

        // 0.58x reflection RT clamped to MAX_REFLECTION_WIDTH (1280).
        val phoneRefl = PlanarWaterMath.computeReflectionSize(2400, 1080)
        assertEquals(1280, phoneRefl.width)
        assertEquals(626, phoneRefl.height)
        val smallRefl = PlanarWaterMath.computeReflectionSize(1600, 900)
        assertEquals(928, smallRefl.width)
        assertEquals(522, smallRefl.height)

        assertEquals(
            "WTR: ON(n=8) UE2 PLANAR+REFR DEPTH=ANA R11F RT=1280x626 REF=1200x540 STEPS=2 OK",
            PlanarWaterMath.formatWaterStatusLine(
                visibleWaterEntities = 8,
                effectiveTier = EffectiveWaterTier.ULTRA_PLANAR,
                passActive = true,
                rtLabel = "1280x626",
                fallbackReason = null,
                refractionRtLabel = "1200x540",
                hdrFormatLabel = HdrTargetFormat.R11F_G11F_B10F.shortLabel,
                activeStepRipples = 2,
                depthModeLabel = PlanarWaterMath.DEPTH_MODE_ANALYTICAL
            )
        )
    }

    @Test
    fun ultraWaterShader_singleUserWorldPos_oilCap_noDoubleFog_andTeardownGuard() {
        val src = UltraWaterShader.FRAGMENT_SOURCE
        // Single getUserWorldPosition() read avoids duplicate mobile filamat intrinsic calls.
        val posCalls = Regex("""getUserWorldPosition\(""").findAll(src).count()
        assertEquals("Expected exactly 1 getUserWorldPosition() call in UltraWaterShader", 1, posCalls)

        // Analytical portal depth & restrained oil sheen wired cleanly.
        assertTrue(src.contains("uPortalStepDepth"))
        assertTrue(src.contains("materialParams.portal0"))
        assertTrue(src.contains("materialParams.portal3"))
        assertTrue(src.contains("petrolTint * slickMask * 0.013"))
        assertFalse("Prior stronger 0.024 oil sheen gain must not remain", src.contains("slickMask * 0.024"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("depth=ANA"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("ue2_basin=-0.58"))

        // Double-fog disabled on offscreen passes inside PlanarWaterReflectionController.
        val ctrlFile = File("src/main/java/com/example/graphics/PlanarWaterReflectionController.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/PlanarWaterReflectionController.kt")
        assertTrue(ctrlFile.isFile)
        val ctrlSrc = ctrlFile.readText()
        assertTrue("Offscreen passes must disable fog to avoid double-fogging", ctrlSrc.contains("View.FogOptions().apply { enabled = false }"))
        assertTrue("Reflection RT must use 0.58x computeReflectionSize", ctrlSrc.contains("PlanarWaterMath.computeReflectionSize("))
        assertTrue("Controller must clear fallbackReason on successful render", ctrlSrc.contains("}.onSuccess {"))

        // Wet darkening covers flooded concrete floors & uses 0.18 wet roughness.
        val mfFile = File("src/main/java/com/example/graphics/MaterialFactory.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/MaterialFactory.kt")
        val mfSrc = mfFile.readText()
        assertTrue(mfSrc.contains("roughVal = mix(roughVal, 0.18, wBand)"))
        assertTrue(mfSrc.contains("tileRough = mix(tileRough, 0.18, wBand)"))
        assertTrue(mfSrc.contains("FloodedConcreteFloor"))
        assertTrue(mfSrc.contains("floodedWallInstances.add(it)"))

        // Hotfix-3 safe teardown invariants remain locked.
        val order = BackendSwitchBreadcrumb.SAFE_TEARDOWN_ORDER
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_MATERIALS) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR))
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_VIEW_SCENE))
        val guard = EngineTeardownGuard()
        assertTrue(guard.beginTeardown())
        assertFalse(guard.beginTeardown())
    }
}
