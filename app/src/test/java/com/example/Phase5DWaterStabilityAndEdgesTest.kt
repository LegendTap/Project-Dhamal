package com.example

import com.example.graphics.EffectiveWaterTier
import com.example.graphics.HdrTargetFormat
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import com.example.graphics.UltraWaterShader
import com.example.graphics.WallBoxUniformData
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
import kotlin.math.abs

class Phase5DWaterStabilityAndEdgesTest {

    @Test
    fun coldBootVulkanPlanarSequence_gatesReadyFlagsUntilPassSucceedsAndRecoversOnSurfaceChange() {
        val tracker = WaterPipelineStateTracker(initialPreset = "ULTRA", initialMode = UltraWaterMode.PLANAR)

        // Frame 0: before viewport is sized, readyFlags stay (0, 0) and main view shows all 3 layers.
        val preVp = tracker.evaluateFrame(
            isTransitMode = false,
            hasFloodedChunk = true,
            nearestFloodedDistM = 0.0,
            camEyeWorldY = 0.44,
            ultraMaterialCompiled = true,
            passRenderSucceeded = false
        )
        assertEquals(0f to 0f, preVp)
        assertFalse(tracker.offscreenPassActive)
        assertEquals(PlanarWaterMath.MAIN_VISIBLE_LAYERS, tracker.mainVisibleLayers)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)

        // Viewport sized + dual HDR RTs created: readyFlags still (0, 0) if no flooded chunk yet.
        tracker.onViewportSized(2400, 1080, targetsBuiltOk = true)
        val noChunk = tracker.evaluateFrame(
            isTransitMode = false,
            hasFloodedChunk = false,
            nearestFloodedDistM = Double.POSITIVE_INFINITY,
            camEyeWorldY = 1.44,
            ultraMaterialCompiled = true,
            passRenderSucceeded = false
        )
        assertEquals(0f to 0f, noChunk)
        assertFalse(tracker.reflectionHasValidFrame)

        // First flooded frame renders Pass A & B successfully -> straight to ULTRA_PLANAR (1, 1) with ZERO backend bounce!
        val firstPass = tracker.evaluateFrame(
            isTransitMode = false,
            hasFloodedChunk = true,
            nearestFloodedDistM = 0.0,
            camEyeWorldY = 0.44,
            ultraMaterialCompiled = true,
            passRenderSucceeded = true
        )
        assertEquals(1f to 1f, firstPass)
        assertTrue(tracker.offscreenPassActive)
        assertTrue(tracker.reflectionHasValidFrame)
        assertTrue(tracker.refractionHasValidFrame)
        assertEquals(EffectiveWaterTier.ULTRA_PLANAR, tracker.effectiveTier)
        assertEquals(1f, tracker.wetBandStrength, 1e-6f)

        // Transient pass failure drops cleanly to STD (0, 0) with cooldown, then onSurfaceChanged() resets immediately.
        val failedPass = tracker.evaluateFrame(
            isTransitMode = false,
            hasFloodedChunk = true,
            nearestFloodedDistM = 0.0,
            camEyeWorldY = 0.44,
            ultraMaterialCompiled = true,
            passRenderSucceeded = false
        )
        assertEquals(0f to 0f, failedPass)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)
        assertEquals(60, tracker.retryCooldownFrames)

        tracker.onSurfaceChanged()
        assertEquals(0, tracker.retryCooldownFrames)
        assertFalse(tracker.reflectionHasValidFrame)
        val recovered = tracker.evaluateFrame(
            isTransitMode = false,
            hasFloodedChunk = true,
            nearestFloodedDistM = 0.0,
            camEyeWorldY = 0.44,
            ultraMaterialCompiled = true,
            passRenderSucceeded = true
        )
        assertEquals(1f to 1f, recovered)
        assertEquals(EffectiveWaterTier.ULTRA_PLANAR, tracker.effectiveTier)
    }

    @Test
    fun modeAndPresetTransitions_neverLeaveBlackOrHiddenWaterAndGuardStdShader() {
        val tracker = WaterPipelineStateTracker(initialPreset = "ULTRA", initialMode = UltraWaterMode.PLANAR)
        tracker.onViewportSized(2400, 1080, targetsBuiltOk = true)
        assertEquals(
            1f to 1f,
            tracker.evaluateFrame(false, true, 0.0, 0.44, true, passRenderSucceeded = true)
        )

        // ULTRA/PLANAR -> HIGH
        tracker.onPresetOrModeChanged("HIGH", UltraWaterMode.PLANAR)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)
        assertFalse(tracker.offscreenPassActive)
        assertEquals(0f, tracker.wetBandStrength, 1e-6f)
        assertEquals(PlanarWaterMath.MAIN_VISIBLE_LAYERS, tracker.mainVisibleLayers)

        // HIGH -> LOW
        tracker.onPresetOrModeChanged("LOW", UltraWaterMode.PLANAR)
        assertEquals(EffectiveWaterTier.LOW_OPAQUE, tracker.effectiveTier)
        assertEquals(PlanarWaterMath.MAIN_VISIBLE_LAYERS, tracker.mainVisibleLayers)

        // LOW -> ULTRA/STD
        tracker.onPresetOrModeChanged("ULTRA", UltraWaterMode.STD)
        assertEquals(EffectiveWaterTier.STANDARD_TRANSPARENT, tracker.effectiveTier)
        assertFalse(tracker.offscreenPassActive)
        assertEquals(0f, tracker.wetBandStrength, 1e-6f)

        // ULTRA/STD -> ULTRA/PLANAR
        tracker.onPresetOrModeChanged("ULTRA", UltraWaterMode.PLANAR)
        assertEquals(0, tracker.retryCooldownFrames)
        assertEquals(
            1f to 1f,
            tracker.evaluateFrame(false, true, 0.0, 0.44, true, passRenderSucceeded = true)
        )
        assertEquals(EffectiveWaterTier.ULTRA_PLANAR, tracker.effectiveTier)

        // Source-level Bug A & Bug B regressions inside MaterialFactory & PlanarWaterReflectionController.
        val mfFile = File("src/main/java/com/example/graphics/MaterialFactory.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/MaterialFactory.kt")
        val ctrlFile = File("src/main/java/com/example/graphics/PlanarWaterReflectionController.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/PlanarWaterReflectionController.kt")
        val mfSrc = mfFile.readText()
        val ctrlSrc = ctrlFile.readText()

        assertFalse("Unguarded pow(1.0 - ndv, 3.5) can produce Vulkan NaN", mfSrc.contains("pow(1.0 - ndv, 3.5)"))
        assertTrue(mfSrc.contains("pow(max(1.0 - ndv, 1e-4), 3.5)"))
        assertTrue(mfSrc.contains("material.emissive = vec4((mineralBase * 0.32 + skyTint * 0.45) * alpha, 0.0);"))
        assertTrue(mfSrc.contains("clamp(materialParams.roughnessVal + 0.055, 0.095, 0.28)"))
        assertTrue(mfSrc.contains("hasParameter(\"waterTime\")"))
        assertTrue(mfSrc.contains("fun updateWaterQuality(presetName: String, preserveTime: Boolean = false)"))

        assertTrue(ctrlSrc.contains("view.setVisibleLayers(0xFF, visibleLayers)"))
        assertTrue(ctrlSrc.contains("rm.setLayerMask(rInst, 0xFF, PlanarWaterMath.WATER_LAYER_BIT)"))
        assertTrue(ctrlSrc.contains("rm.setReceiveShadows(rInst, false)"))
        assertTrue(ctrlSrc.contains("for (candidate in PlanarWaterMath.HDR_FORMAT_PRIORITY)"))
        assertTrue(ctrlSrc.contains("fun onPresetOrModeChanged("))
        assertTrue(ctrlSrc.contains("fun onSurfaceChanged()"))
        // Verify Pass A/B executes before setting readyFlags=1.
        val renderReflIdx = ctrlSrc.indexOf("renderer.render(reflectionView)")
        val bindStateIdx = ctrlSrc.indexOf("materialFactory.setUltraPlanarWaterState(\n            presetName = presetName,\n            userMode = userMode,\n            rtAvailable = hasDualTargets && (reflReady || !shouldRun)")
        assertTrue("Expected reflection render before readyFlags bind", renderReflIdx in 0 until bindStateIdx)
    }

    @Test
    fun wallEdgeMath_selectorSdfNeumannBounceLapClamp_andSchemaV10RejectsV9() {
        // Nearest-8 selection orders by outside distance and filters > 28 m.
        val candidates = (1..12).map { i ->
            WallBoxUniformData(relCenterX = i * 2.5f, relCenterZ = 0f, halfW = 0.25f, halfD = 1.0f)
        } + WallBoxUniformData(relCenterX = 40f, relCenterZ = 0f, halfW = 0.5f, halfD = 1.0f)
        val selected = PlanarWaterMath.selectNearestWallBoxes(candidates)
        assertEquals(4, selected.size)
        assertEquals(2.5f, selected.first().relCenterX, 1e-4f)
        assertEquals(10.0f, selected.last().relCenterX, 1e-4f)

        // SDF distance + corner-smoothed outward normal.
        val box = WallBoxUniformData(relCenterX = 0f, relCenterZ = 2f, halfW = 1f, halfD = 0.5f)
        val face = PlanarWaterMath.sdBoxOutside2D(0f, 0f, box)
        assertEquals(1.5f, face.dist, 1e-4f)
        assertEquals(0f, face.normalX, 1e-4f)
        assertEquals(-1f, face.normalZ, 1e-4f)
        val corner = PlanarWaterMath.sdBoxOutside2D(2f, 0.5f, box)
        assertTrue(corner.normalX > 0.5f && corner.normalZ < -0.5f)

        // Method-of-images Neumann reflection across x = 2.0 wall plane (normal -X).
        val (mx, mz) = PlanarWaterMath.mirrorPointAcrossWall(
            px = 1.0f,
            pz = 3.5f,
            wallPointX = 2.0f,
            wallPointZ = 0f,
            wallNormalX = -1f,
            wallNormalZ = 0f
        )
        assertEquals(3.0f, mx, 1e-4f)
        assertEquals(3.5f, mz, 1e-4f)

        // Edge lap height stays strictly inside [0.008..0.042] m across time/space/step spikes.
        for (ti in 0..40) {
            val hCalm = PlanarWaterMath.computeEdgeLapHeight(ti * 0.37f, ti * 0.81f, -ti * 0.43f, stepEnergy01 = 0f)
            val hSpike = PlanarWaterMath.computeEdgeLapHeight(ti * 0.37f, ti * 0.81f, -ti * 0.43f, stepEnergy01 = 3.0f)
            assertTrue("Lap height out of bounds: $hCalm", hCalm in 0.008f..0.042f)
            assertTrue("Spike lap height out of bounds: $hSpike", hSpike in 0.008f..0.042f)
            assertTrue(abs(hSpike) >= abs(hCalm))
        }

        // Compact UE3 POS DBG status line includes WALLS=<count>.
        assertEquals(
            "WTR: ON(n=6) UE3 PLANAR+REFR DEPTH=ANA R11F RT=1280x626 REF=1200x540 STEPS=1 WALLS=8 OK",
            PlanarWaterMath.formatWaterStatusLine(
                visibleWaterEntities = 6,
                effectiveTier = EffectiveWaterTier.ULTRA_PLANAR,
                passActive = true,
                rtLabel = "1280x626",
                fallbackReason = null,
                refractionRtLabel = "1200x540",
                hdrFormatLabel = HdrTargetFormat.R11F_G11F_B10F.shortLabel,
                activeStepRipples = 1,
                depthModeLabel = PlanarWaterMath.DEPTH_MODE_ANALYTICAL,
                activeWallBoxes = 8
            )
        )

        // Schema v11 rejects and purges stale v9/v10 blobs.
        assertEquals(11, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV10 = RuntimeMaterialCache.encode(byteArrayOf(1, 3, 5, 7, 9))
        val forgedV9 = validV10.copyOf()
        ByteBuffer.wrap(forgedV9).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 9)
        assertNull("v9 blob must be rejected under schema v10", RuntimeMaterialCache.decodeAndValidate(forgedV9))

        val tmp = Files.createTempDirectory("water_ue3_v10").toFile()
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
            val file = File(tmp, "${key.toDigest()}.fmat")
            file.writeBytes(forgedV9)
            assertNull(cache.load(key))
            assertFalse("Stale v9 blob must be deleted", file.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun ultraWaterShaderAndFloodedWalls_passStaticGlslLintAndPreserveCausticPolish() {
        val src = UltraWaterShader.FRAGMENT_SOURCE
        assertEquals("Expected exactly 1 getUserWorldPosition() call", 1, Regex("""getUserWorldPosition\(""").findAll(src).count())
        assertEquals("Unbalanced braces", src.count { it == '{' }, src.count { it == '}' })
        assertEquals("Unbalanced parens", src.count { it == '(' }, src.count { it == ')' })
        assertEquals("Unbalanced brackets", src.count { it == '[' }, src.count { it == ']' })
        assertTrue("GLSL source must be pure ASCII", src.none { it.code > 127 })

        val dotRefs = Regex("""materialParams\.([A-Za-z_]\w*)""").findAll(src).map { it.groupValues[1] }.toSet()
        assertEquals(UltraWaterShader.ALL_UNIFORMS.toSet(), dotRefs)
        assertEquals(23, UltraWaterShader.ALL_UNIFORMS.size)
        for (i in 0 until 4) {
            assertTrue("Missing wallBox$i", src.contains("materialParams.wallBox$i"))
        }

        // Wall-edge physics terms present.
        assertTrue(src.contains("uSdBoxGrad2D"))
        assertTrue(src.contains("uMirrorRippleAcrossWall"))
        assertTrue(src.contains("uEdgeLapWave"))
        assertTrue(src.contains("wallMeniscusZone"))
        assertTrue(src.contains("edgeEddy"))
        assertTrue(src.contains("cornerFactor"))

        // Caustic polish invariants preserved.
        assertTrue(src.contains("smoothstep(0.085, 0.008, edge)"))
        assertTrue(src.contains("causticUv * 3.60"))
        assertTrue(src.contains("causticUv * 5.65"))
        assertTrue(src.contains("vec3(0.20, 0.27, 0.23)"))
        assertTrue(src.contains("vec3(0.010, 0.018, 0.016)"))
        assertTrue(src.contains("vec2(blurAmp * 0.36, 0.0)"))
        assertTrue(src.contains("dust * 0.04;"))
        assertTrue(src.contains("petrolTint * slickMask * 0.013"))
        assertTrue(src.indexOf("underWaterHdr += causticColor;") < src.indexOf("mix(underWaterHdr, reflHdr * 0.90, reflMix)"))

        // Flooded-wall animated lapping strip in MaterialFactory.kt.
        val mfFile = File("src/main/java/com/example/graphics/MaterialFactory.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/MaterialFactory.kt")
        val mfSrc = mfFile.readText()
        assertEquals("Expected waterTime uniform in both concrete and tile shaders", 2, Regex("""uniformParameter\(MaterialBuilder\.UniformType\.FLOAT, "waterTime"\)""").findAll(mfSrc).count())
        assertTrue(mfSrc.contains("float lapTop = clamp(0.024 + lapWave, 0.008, 0.042);"))
        assertTrue(mfSrc.contains("roughVal = mix(roughVal, 0.14, wLap);"))
        assertTrue(mfSrc.contains("tileRough = mix(tileRough, 0.14, wLap);"))
        assertTrue(mfSrc.contains("ue3_lap=1"))
        assertTrue(mfSrc.contains("ue3_std=1"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("walls=4"))
        assertTrue(UltraWaterShader.OPTIONS_SIGNATURE.contains("ue3_edge_basin=-0.58"))
    }
}
