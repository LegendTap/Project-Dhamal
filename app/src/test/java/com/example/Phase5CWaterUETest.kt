package com.example

import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.EffectiveWaterTier
import com.example.graphics.EngineTeardownGuard
import com.example.graphics.FootstepRippleRingBuffer
import com.example.graphics.HdrTargetFormat
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import com.example.graphics.UltraWaterShader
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
import kotlin.math.hypot

class Phase5CWaterUETest {

    @Test
    fun cacheSchemaV6_rejectsAndDeletesV5Blob() {
        assertEquals(11, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV6 = RuntimeMaterialCache.encode(byteArrayOf(3, 14, 15, 92, 65))
        val forgedV5 = validV6.copyOf()
        ByteBuffer.wrap(forgedV5).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 5)
        assertNull("v5 payload must fail under v6", RuntimeMaterialCache.decodeAndValidate(forgedV5))

        val tmp = Files.createTempDirectory("water_ue_v6").toFile()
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
            file.writeBytes(forgedV5)
            assertNull(cache.load(key))
            assertFalse("Stale v5 blob must be deleted", file.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun footstepRippleRingBuffer_handlesCapacityFifoExpiryDryGuardAndTeleportGuard() {
        val buf = FootstepRippleRingBuffer()
        assertEquals(0, buf.activeCount())

        // Never spawn outside flooded zone.
        assertFalse(buf.spawn(1.0, 2.0, strength = 1.0f, inFloodedZone = false))
        assertEquals(0, buf.activeCount())

        // Fill past MAX_SLOTS (6) and confirm FIFO eviction.
        for (i in 1..8) {
            assertTrue(buf.spawn(i.toDouble(), i * 2.0, strength = 0.9f, inFloodedZone = true))
        }
        assertEquals(FootstepRippleRingBuffer.MAX_SLOTS, buf.activeCount())
        val snap = buf.snapshot()
        assertEquals(3.0, snap.first().worldX, 1e-9)
        assertEquals(8.0, snap.last().worldX, 1e-9)

        // Advance past lifetimeSec (2.4 s) in safe dt steps (<= 0.25 s) -> all expired.
        repeat(11) {
            buf.tickAndMaybeSpawn(0.24f, 8.0, 16.0, inFloodedZone = true)
        }
        assertEquals(0, buf.activeCount())

        // Teleport guard: jump > MAX_TELEPORT_STEP_M (6.0 m) spawns zero ripples.
        buf.tickAndMaybeSpawn(0.016f, 0.0, 0.0, inFloodedZone = true)
        buf.tickAndMaybeSpawn(0.016f, 25.0, 0.0, inFloodedZone = true)
        assertEquals(0, buf.activeCount())

        // Walking past DEFAULT_STRIDE_M (0.92 m) inside flooded zone spawns exactly one ripple.
        buf.tickAndMaybeSpawn(0.10f, 25.6, 0.0, inFloodedZone = true)
        assertEquals(0, buf.activeCount())
        buf.tickAndMaybeSpawn(0.10f, 26.1, 0.0, inFloodedZone = true)
        assertEquals(1, buf.activeCount())

        // Moving outside flooded zone spawns zero new ripples.
        buf.tickAndMaybeSpawn(0.10f, 27.5, 0.0, inFloodedZone = false)
        assertEquals(1, buf.activeCount())

        // Wake velocity clamping prevents runaway streaks.
        val (cvx, cvz) = PlanarWaterMath.clampWakeVelocity(12.0f, 16.0f)
        assertEquals(PlanarWaterMath.MAX_WAKE_SPEED_MPS, hypot(cvx, cvz), 1e-4f)
        assertEquals(0f to 0f, PlanarWaterMath.clampWakeVelocity(Float.NaN, 1.0f))
    }

    @Test
    fun refractionLayerMaskHdrPriorityAndDiagnosticStatusLine_matchContract() {
        // Refraction pass captures world (0x01) + flooded floor (0x04), strictly excluding water (0x02).
        assertEquals(0x05, PlanarWaterMath.REFRACTION_VISIBLE_LAYERS)
        assertTrue((PlanarWaterMath.REFRACTION_VISIBLE_LAYERS and PlanarWaterMath.WORLD_LAYER_BIT) != 0)
        assertTrue((PlanarWaterMath.REFRACTION_VISIBLE_LAYERS and PlanarWaterMath.SUB_WATER_FLOOR_LAYER_BIT) != 0)
        assertEquals(0, PlanarWaterMath.REFRACTION_VISIBLE_LAYERS and PlanarWaterMath.WATER_LAYER_BIT)

        assertEquals(
            listOf(HdrTargetFormat.R11F_G11F_B10F, HdrTargetFormat.RGBA16F, HdrTargetFormat.RGBA8),
            PlanarWaterMath.HDR_FORMAT_PRIORITY
        )

        val (rUv, gUv, bUv) = PlanarWaterMath.computeChromaticRefractionUvs(
            vpU = 0.998f,
            vpV = 0.002f,
            slopeX = 1.0f,
            slopeY = -1.0f,
            puddleFactor = 1.0f,
            rippleEnergy = 1.0f
        )
        assertEquals(PlanarWaterMath.REFLECTION_UV_MAX, rUv.first, 0f)
        assertEquals(PlanarWaterMath.REFLECTION_UV_MIN, rUv.second, 0f)
        assertEquals(0.998f, gUv.first, 0f)
        assertEquals(0.002f, gUv.second, 0f)
        assertTrue(bUv.first < gUv.first && bUv.second > gUv.second)

        assertEquals(
            "WTR: ON(n=6) PLANAR+REFR R11F 5-TAP RT=1200x540 REF=1200x540 STEPS=3 OK",
            PlanarWaterMath.formatWaterStatusLine(
                visibleWaterEntities = 6,
                effectiveTier = EffectiveWaterTier.ULTRA_PLANAR,
                passActive = true,
                rtLabel = "1200x540",
                fallbackReason = null,
                refractionRtLabel = "1200x540",
                hdrFormatLabel = HdrTargetFormat.R11F_G11F_B10F.shortLabel,
                activeStepRipples = 3
            )
        )

        // Confirm Hotfix-3 teardown sequence and EngineTeardownGuard invariants remain untouched.
        val order = BackendSwitchBreadcrumb.SAFE_TEARDOWN_ORDER
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_MATERIALS) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR))
        assertTrue(order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR) < order.indexOf(BackendSwitchBreadcrumb.STEP_DESTROY_VIEW_SCENE))
        val guard = EngineTeardownGuard()
        assertTrue(guard.beginTeardown())
        assertFalse(guard.beginTeardown())
    }

    @Test
    fun quinticNoiseShoreline3ZoneAndWetWallBand_areContinuousAndOrdered() {
        val eps = 0.001f
        for (bx in listOf(0.0f, -64.0f, 64.0f, 128.0f)) {
            val l = PlanarWaterMath.evaluateQuinticNoise((bx - eps) * 0.31f + 6.4f, 19.7f * 0.31f + 1.9f)
            val r = PlanarWaterMath.evaluateQuinticNoise((bx + eps) * 0.31f + 6.4f, 19.7f * 0.31f + 1.9f)
            assertTrue("Quintic noise jumped at x=$bx: $l vs $r", abs(l - r) < 0.005f)
            assertTrue(l in 0f..1f && r in 0f..1f)
        }

        // Outer fringe: damp halo starts wet BEFORE liquid puddle builds up.
        val fringe = PlanarWaterMath.evaluateShoreline3Zone(minDryEdgeDistM = -0.6f, shoreNoise01 = 0.5f)
        assertTrue("Damp halo must lead puddle at outer fringe ($fringe)", fringe.dampRim > fringe.puddle)
        assertTrue(fringe.dampRim in 0.1f..0.9f)

        // Deep flooded zone: dampRim=1, puddle=1, meniscus decayed to 0.
        val deep = PlanarWaterMath.evaluateShoreline3Zone(minDryEdgeDistM = 6.0f, shoreNoise01 = 0.5f)
        assertEquals(1f, deep.dampRim, 1e-6f)
        assertEquals(1f, deep.puddle, 1e-6f)
        assertEquals(0f, deep.meniscus, 1e-6f)

        // Wet-wall band regression guard (0.24..0.36 m).
        assertEquals(0.24f, PlanarWaterMath.wetWallBandTop(0f), 1e-6f)
        assertEquals(0.36f, PlanarWaterMath.wetWallBandTop(1f), 1e-6f)
    }

    @Test
    fun ultraWaterShader_contractBindsEveryUniformSamplerHighpAndRenderTargetUv() {
        val src = UltraWaterShader.FRAGMENT_SOURCE
        for (uniform in UltraWaterShader.ALL_UNIFORMS) {
            assertTrue(
                "Uniform '$uniform' missing as materialParams.$uniform (would be pruned by filamat)",
                src.contains("materialParams.$uniform")
            )
        }
        assertTrue(src.contains("materialParams_${UltraWaterShader.SAMPLER_REFLECTION}"))
        assertTrue(src.contains("materialParams_${UltraWaterShader.SAMPLER_REFRACTION}"))
        assertTrue("Shader must flip/convert viewport UV via uvToRenderTargetUV", src.contains("uvToRenderTargetUV("))
        assertTrue("Shader must declare explicit highp precision", src.contains("highp float uNoiseC2"))
        assertTrue("Shader must discard non-upward addBox side faces", src.contains("getWorldGeometricNormalVector().y < 0.5"))
        assertTrue("Options signature must declare UNLIT + OPAQUE + dw=true + req=TANGENTS",
            UltraWaterShader.OPTIONS_SIGNATURE.contains("UNLIT") &&
                UltraWaterShader.OPTIONS_SIGNATURE.contains("OPAQUE") &&
                UltraWaterShader.OPTIONS_SIGNATURE.contains("dw=true") &&
                UltraWaterShader.OPTIONS_SIGNATURE.contains("req=TANGENTS")
        )
    }

    @Test
    fun ultraWaterShader_staticGlslLintCatchesUnlitTangentsAndSyntaxContracts() {
        val src = UltraWaterShader.FRAGMENT_SOURCE

        // 1. Balanced delimiters.
        assertEquals("Unbalanced braces", src.count { it == '{' }, src.count { it == '}' })
        assertEquals("Unbalanced parens", src.count { it == '(' }, src.count { it == ')' })
        assertEquals("Unbalanced brackets", src.count { it == '[' }, src.count { it == ']' })

        // 2. Pure ASCII GLSL source (no stray UTF-8 punctuation in comments/code).
        val nonAscii = src.filter { it.code > 127 }
        assertTrue("GLSL source must be pure ASCII, found: $nonAscii", nonAscii.isEmpty())

        // 3. prepareMaterial(material); must run BEFORE discard; inside material().
        val matIdx = src.indexOf("void material(inout MaterialInputs material)")
        assertTrue(matIdx >= 0)
        val prepIdx = src.indexOf("prepareMaterial(material);", startIndex = matIdx)
        val discardIdx = src.indexOf("discard;", startIndex = matIdx)
        assertTrue("prepareMaterial(material) must appear before discard", prepIdx in (matIdx + 1) until discardIdx)

        // 4. Zero Shading.UNLIT-incompatible MaterialInputs fields or helpers.
        val forbiddenUnlitTokens = listOf(
            "material.roughness",
            "material.metallic",
            "material.reflectance",
            "material.normal",
            "material.ambientOcclusion",
            "material.clearCoat",
            "getWorldNormalVector(",
            "getWorldReflectedVector(",
            "getNdotV("
        )
        for (tok in forbiddenUnlitTokens) {
            assertFalse("Forbidden UNLIT token found in UltraWaterShader: $tok", src.contains(tok))
        }

        // 5. Unique helper names with zero collision against common Filament preamble identifiers.
        val helperRegex = Regex("""\b(?:highp\s+|mediump\s+|lowp\s+)?(?:void|float|int|bool|vec[234]|mat[234])\s+([A-Za-z_]\w*)\s*\(""")
        val defined = helperRegex.findAll(src).map { it.groupValues[1] }.toList()
        assertEquals("Duplicate GLSL function names: $defined", defined.size, defined.toSet().size)
        val reservedCollisions = setOf("hash", "noise", "saturate", "PI", "TAU", "mod", "luminance", "dot", "fog")
        for (fn in defined) {
            assertFalse("Helper '$fn' collides with Filament preamble", fn in reservedCollisions)
        }

        // 6. Exact parity between referenced materialParams.* / materialParams_* and declared constants.
        val dotRefs = Regex("""materialParams\.([A-Za-z_]\w*)""").findAll(src).map { it.groupValues[1] }.toSet()
        assertEquals(UltraWaterShader.ALL_UNIFORMS.toSet(), dotRefs)
        val samplerRefs = Regex("""materialParams_([A-Za-z_]\w*)""").findAll(src).map { it.groupValues[1] }.toSet()
        assertEquals(setOf(UltraWaterShader.SAMPLER_REFLECTION, UltraWaterShader.SAMPLER_REFRACTION), samplerRefs)

        // 7. Regression guard for the exact real-device crash:
        //    If getWorldGeometricNormalVector() is called under Shading.UNLIT, MaterialFactory MUST
        //    explicitly call .require(MaterialBuilder.VertexAttribute.TANGENTS) and wrap compile safely.
        val mfFile = File("src/main/java/com/example/graphics/MaterialFactory.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/example/graphics/MaterialFactory.kt")
        assertTrue("MaterialFactory.kt not found from test cwd ${File(".").absolutePath}", mfFile.isFile)
        val mfSrc = mfFile.readText()
        val compileStart = mfSrc.indexOf("private fun compileUltraPlanarWaterMaterial(")
        val compileEnd = mfSrc.indexOf("fun updateFluorescentFlicker(")
        assertTrue(compileStart >= 0 && compileEnd > compileStart)
        val compileBlock = mfSrc.substring(compileStart, compileEnd)
        if (src.contains("getWorldGeometricNormalVector(")) {
            assertTrue(
                "Shading.UNLIT using getWorldGeometricNormalVector() MUST call .require(MaterialBuilder.VertexAttribute.TANGENTS)",
                compileBlock.contains(".require(MaterialBuilder.VertexAttribute.TANGENTS)")
            )
        }
        assertTrue("compileUltraPlanarWaterMaterial must use non-fatal try/catch fallback", compileBlock.contains("catch (t: Throwable)"))
        assertTrue("World/time uniforms must be declared HIGH precision", compileBlock.contains("ParameterPrecision.HIGH"))
    }

    @Test
    fun ultraCompileFallback_keepsAppRunningOnStdWaterAndFormatsReason() {
        // Even on ULTRA + PLANAR + valid RT, failed compile falls back cleanly to WATER: STD.
        assertEquals(
            EffectiveWaterTier.STANDARD_TRANSPARENT,
            PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                renderTargetAvailable = true,
                ultraMaterialCompiled = false
            )
        )
        assertFalse(
            PlanarWaterMath.shouldRenderPlanarPass(
                presetName = "ULTRA",
                userMode = UltraWaterMode.PLANAR,
                renderTargetAvailable = true,
                isTransitMode = false,
                hasLoadedFloodedChunk = true,
                nearestFloodedDistM = 4.0,
                camEyeWorldY = 1.44,
                ultraMaterialCompiled = false
            )
        )

        val formatted = PlanarWaterMath.formatUltraCompileFallbackStatus("Failed to compile\nUndergroundWaterUltraPlanar")
        assertTrue(formatted.startsWith("WTR: FALLBACK(ULTRA_COMPILE_FAIL: "))
        assertTrue(formatted.endsWith(")"))
        assertFalse("Status line must be single-line", formatted.contains('\n'))

        assertEquals(
            "WTR: FALLBACK(ULTRA_COMPILE_FAIL: Failed to compile)",
            PlanarWaterMath.formatWaterStatusLine(
                visibleWaterEntities = 4,
                effectiveTier = EffectiveWaterTier.STANDARD_TRANSPARENT,
                passActive = false,
                rtLabel = "FALLBACK",
                fallbackReason = "ULTRA_COMPILE_FAIL: Failed to compile"
            )
        )
    }
}
