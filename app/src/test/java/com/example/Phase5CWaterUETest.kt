package com.example

import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.EffectiveWaterTier
import com.example.graphics.EngineTeardownGuard
import com.example.graphics.FootstepRippleRingBuffer
import com.example.graphics.HdrTargetFormat
import com.example.graphics.MaterialCacheKey
import com.example.graphics.PlanarWaterMath
import com.example.graphics.RuntimeMaterialCache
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
    fun cacheSchemaV5_rejectsAndDeletesV4Blob() {
        assertEquals(5, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        val validV5 = RuntimeMaterialCache.encode(byteArrayOf(3, 14, 15, 92, 65))
        val forgedV4 = validV5.copyOf()
        ByteBuffer.wrap(forgedV4).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 4)
        assertNull("v4 payload must fail under v5", RuntimeMaterialCache.decodeAndValidate(forgedV4))

        val tmp = Files.createTempDirectory("water_ue_v5").toFile()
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
            file.writeBytes(forgedV4)
            assertNull(cache.load(key))
            assertFalse("Stale v4 blob must be deleted", file.exists())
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
        assertTrue("Options signature must declare UNLIT + OPAQUE + dw=true", UltraWaterShader.OPTIONS_SIGNATURE.contains("UNLIT") && UltraWaterShader.OPTIONS_SIGNATURE.contains("OPAQUE") && UltraWaterShader.OPTIONS_SIGNATURE.contains("dw=true"))
    }
}
