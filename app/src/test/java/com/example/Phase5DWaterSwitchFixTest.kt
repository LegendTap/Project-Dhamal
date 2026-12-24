package com.example

import com.example.graphics.EffectiveWaterTier
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import com.example.graphics.UltraWaterShader
import com.example.graphics.WaterPipelineStateTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class Phase5DWaterSwitchFixTest {

    private fun resolveSource(relPath: String): File =
        File(relPath).takeIf { it.isFile } ?: File("app/$relPath")

    @Test
    fun wrapperIdentityFix_usesNativeObjectPointerAndChecksAllPrimitives() {
        val mfSrc = resolveSource("src/main/java/com/example/graphics/MaterialFactory.kt").readText()
        val ctrlSrc = resolveSource("src/main/java/com/example/graphics/PlanarWaterReflectionController.kt").readText()

        assertFalse(
            "MaterialFactory must not track Filament MaterialInstance wrappers via IdentityHashMap",
            mfSrc.contains("IdentityHashMap<MaterialInstance, WaterSurfaceVariant>")
        )
        assertTrue(mfSrc.contains("waterInstanceNativePtrs"))
        assertTrue(mfSrc.contains(".nativeObject"))
        assertTrue(mfSrc.contains("fun isWaterMaterialInstance(mi: MaterialInstance?)"))
        assertTrue(mfSrc.contains("fun isSameMaterialInstance(a: MaterialInstance?, b: MaterialInstance?)"))
        assertTrue(mfSrc.contains("fun ensureUltraSamplersInitialized(fallbackTex: Texture)"))
        assertTrue(mfSrc.contains("boundReflectionTex?.nativeObject != reflectionTex.nativeObject"))
        assertTrue(mfSrc.contains("forceRebindSamplers: Boolean = false"))

        assertTrue(ctrlSrc.contains("fun attachMaterialFactory(materialFactory: MaterialFactory)"))
        assertTrue(ctrlSrc.contains("fun rebindAllWaterRenderables("))
        assertTrue(ctrlSrc.contains("val primCount = rm.getPrimitiveCount(rInst)"))
        assertTrue(ctrlSrc.contains("for (p in 0 until primCount)"))
        assertTrue(ctrlSrc.contains("materialFactory.isWaterMaterialInstance(currentMat)"))
        assertTrue(ctrlSrc.contains("materialFactory.isSameMaterialInstance(currentMat, desiredMat)"))
        assertTrue(ctrlSrc.contains("effectiveMat.material.name"))
        assertTrue(ctrlSrc.contains("fun performStartupSelfCheck("))
    }

    @Test
    fun rebindBeforeStop_orderEnforcedInControllerAndStateTracker() {
        val tracker = WaterPipelineStateTracker(initialPreset = "ULTRA", initialMode = UltraWaterMode.PLANAR)
        tracker.onViewportSized(2400, 1080, targetsBuiltOk = true)
        assertEquals(
            1f to 1f,
            tracker.evaluateFrame(false, true, 0.0, 0.44, true, passRenderSucceeded = true)
        )
        tracker.onPresetOrModeChanged("HIGH", UltraWaterMode.PLANAR)
        assertTrue("State tracker must mark rebind-before-stop on exit from ULTRA/PLANAR", tracker.lastReboundBeforeStop)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)
        assertFalse(tracker.offscreenPassActive)

        tracker.onPresetOrModeChanged("ULTRA", UltraWaterMode.STD)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)
        assertFalse(tracker.offscreenPassActive)

        val ctrlSrc = resolveSource("src/main/java/com/example/graphics/PlanarWaterReflectionController.kt").readText()
        val fnStart = ctrlSrc.indexOf("fun onPresetOrModeChanged(")
        assertTrue("Missing onPresetOrModeChanged", fnStart >= 0)
        val fnBody = ctrlSrc.substring(fnStart, ctrlSrc.indexOf("fun toggleMode(", fnStart))
        val rebindIdx = fnBody.indexOf("rebindAllWaterRenderables(worldManager, materialFactory, tier)")
        val stopIdx = fnBody.indexOf("isPassActiveThisFrame = false")
        assertTrue(
            "rebindAllWaterRenderables must run strictly BEFORE stopping Pass A/B",
            rebindIdx in 0 until stopIdx
        )
        assertTrue(fnBody.contains("SWITCH_BEFORE"))
        assertTrue(fnBody.contains("SWITCH_AFTER"))
        assertTrue(fnBody.contains("forceRebindSamplers = true"))
    }

    @Test
    fun coldBootDelayedRtSequence_promotesStdToUltraWithoutBackendBounce() {
        val tracker = WaterPipelineStateTracker(initialPreset = "ULTRA", initialMode = UltraWaterMode.PLANAR)
        // Frame 0: slabs start STD before viewport/RT exist.
        assertEquals(
            0f to 0f,
            tracker.evaluateFrame(false, true, 0.0, 0.44, true, passRenderSucceeded = false)
        )
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)

        // Viewport sized + Pass A/B succeed on Frame 1 -> straight to ULTRA_PLANAR.
        tracker.onViewportSized(2400, 1080, targetsBuiltOk = true)
        assertEquals(
            1f to 1f,
            tracker.evaluateFrame(false, true, 0.0, 0.44, true, passRenderSucceeded = true)
        )
        assertEquals(EffectiveWaterTier.ULTRA_PLANAR, tracker.effectiveTier)
        assertTrue(tracker.reflectionHasValidFrame && tracker.refractionHasValidFrame)

        val mainSrc = resolveSource("src/main/java/com/example/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("attachMaterialFactory(materialFactory)"))
        assertTrue(mainSrc.contains("performStartupSelfCheck("))
        assertTrue(mainSrc.contains("waterDiagFrameCount == 1 || waterDiagFrameCount == 2 || waterDiagFrameCount == 5 || waterDiagFrameCount == 10"))
        assertTrue(mainSrc.contains("BACKEND_SWITCH"))
        assertTrue(mainSrc.contains("waterStatus.contains(\"fail:\")"))
        assertTrue(mainSrc.contains("waterStatus.contains(\"SLABS=0/0\")"))
    }

    @Test
    fun waterDiagLineFormatting_matchesSpecForVulkanGlAndFallbacks() {
        assertEquals("VK", PlanarWaterMath.shortBackendTag("VULKAN"))
        assertEquals("GL", PlanarWaterMath.shortBackendTag("OPENGL ES 3.2"))

        assertEquals(
            "WTR: VK ULTRA/PLANAR MAT=UndergroundWaterUltraPlanar SLABS=6/6 RT=ok PASS=1/1 RF=1,1 WALLS=4",
            PlanarWaterMath.formatWaterDiagLine(
                backendLabel = "VULKAN",
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                actualMaterialName = "UndergroundWaterUltraPlanar",
                boundSlabs = 6,
                totalSlabs = 6,
                fallbackReason = null,
                passAOk = true,
                passBOk = true,
                readyFlagX = 1,
                readyFlagY = 1,
                activeWallBoxes = 4
            )
        )

        assertEquals(
            "WTR: GL HIGH/PLANAR MAT=ShallowWater SLABS=6/6 RT=ok PASS=0/0 RF=0,0 WALLS=0",
            PlanarWaterMath.formatWaterDiagLine(
                backendLabel = "OPENGL ES 3.2",
                presetName = "HIGH",
                userMode = UltraWaterMode.PLANAR,
                actualMaterialName = "ShallowWater",
                boundSlabs = 6,
                totalSlabs = 6,
                fallbackReason = null,
                passAOk = false,
                passBOk = false,
                readyFlagX = 0,
                readyFlagY = 0,
                activeWallBoxes = 0
            )
        )

        val failLine = PlanarWaterMath.formatWaterDiagLine(
            backendLabel = "VULKAN",
            presetName = "ULTRA",
            userMode = UltraWaterMode.PLANAR,
            actualMaterialName = "ShallowWater",
            boundSlabs = 4,
            totalSlabs = 4,
            fallbackReason = "RT_PASS_FAILED: OOM",
            passAOk = true,
            passBOk = false,
            readyFlagX = 0,
            readyFlagY = 0,
            activeWallBoxes = 2
        )
        assertTrue(failLine.contains("RT=fail:RT_PASS_FAILED: OOM"))
        assertTrue(failLine.contains("PASS=1/0"))
    }

    @Test
    fun gpuRelief_wallTrimRippleLimitAspectRtAndSchemaV11() {
        // Aspect-preserving 0.50x max-1080w reflection sizing (~34.5% fewer pixels than 1280x626).
        val phone = PlanarWaterMath.computeReflectionSize(2400, 1080)
        assertEquals(1080, phone.width)
        assertEquals(486, phone.height)
        val tablet = PlanarWaterMath.computeReflectionSize(2560, 1440)
        assertEquals(1080, tablet.width)
        assertEquals(607, tablet.height)
        val small = PlanarWaterMath.computeReflectionSize(1600, 900)
        assertEquals(800, small.width)
        assertEquals(450, small.height)
        assertEquals(4, PlanarWaterMath.MAX_WALL_BOX_UNIFORMS)
        assertEquals(0.50f, PlanarWaterMath.REFLECTION_RT_SCALE, 1e-6f)

        // UltraWaterShader GPU-relief static GLSL lint.
        val src = UltraWaterShader.FRAGMENT_SOURCE
        assertEquals(1, Regex("""getUserWorldPosition\(""").findAll(src).count())
        assertEquals(src.count { it == '{' }, src.count { it == '}' })
        assertEquals(src.count { it == '(' }, src.count { it == ')' })
        assertEquals(src.count { it == '[' }, src.count { it == ']' })
        assertTrue(src.none { it.code > 127 })
        assertTrue(src.contains("highp "))
        assertEquals(23, UltraWaterShader.ALL_UNIFORMS.size)
        val dotRefs = Regex("""materialParams\.([A-Za-z_]\w*)""").findAll(src).map { it.groupValues[1] }.toSet()
        assertEquals(UltraWaterShader.ALL_UNIFORMS.toSet(), dotRefs)
        for (i in 0 until 4) {
            assertTrue("Missing wallBox$i", src.contains("materialParams.wallBox$i"))
        }
        for (i in 4 until 8) {
            assertFalse("Unexpected wallBox$i", src.contains("wallBox$i"))
        }
        assertTrue(src.contains("if (wallValid > 0.5 && dWall <= 0.65)"))
        assertTrue(src.contains("if (wallValid > 0.5 && dWall < 1.25)"))
        assertFalse("3rd mirrored bounce ripple should be trimmed", src.contains("uMirrorRippleAcrossWall(posXZ, materialParams.stepRipple2"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("walls=4"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("ue3_edge_basin=-0.58"))

        // Schema v11 rejects forged v10 blob.
        assertEquals(11, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV11 = RuntimeMaterialCache.encode(byteArrayOf(9, 8, 7, 6))
        val forgedV10 = validV11.copyOf()
        ByteBuffer.wrap(forgedV10).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 10)
        assertNull("v10 blob must be rejected under schema v11", RuntimeMaterialCache.decodeAndValidate(forgedV10))
        val tmp = Files.createTempDirectory("water_sw_fix_v11").toFile()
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
            f.writeBytes(forgedV10)
            assertNull(cache.load(key))
            assertFalse("Stale v10 blob must be deleted", f.exists())
        } finally {
            tmp.deleteRecursively()
        }
    }
}
