package com.example.graphics

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin math, sizing, culling, preset-isolation, UE2 analytical basin depth,
 * dispersive wave-packet ripples, liquid optics, and capillary wetness policy
 * for ULTRA-tier planar reflection water (zero android.* / Filament imports).
 */
enum class UltraWaterMode(val label: String) {
    PLANAR("PLANAR"),
    STD("STD")
}

enum class EffectiveWaterTier {
    LOW_OPAQUE,
    STANDARD_TRANSPARENT,
    ULTRA_PLANAR
}

data class PlanarCameraPose(
    val eyeX: Double,
    val eyeY: Double,
    val eyeZ: Double,
    val targetX: Double,
    val targetY: Double,
    val targetZ: Double,
    val upX: Double,
    val upY: Double,
    val upZ: Double
)

data class ReflectionTargetSize(
    val width: Int,
    val height: Int
) {
    val isValid: Boolean get() = width > 0 && height > 0
}

data class RelativeBox2D(
    val minX: Float,
    val minZ: Float,
    val maxX: Float,
    val maxZ: Float
) {
    companion object {
        /** Sentinel placed 10 km away so unused uniform slots never feather valid water. */
        val INACTIVE = RelativeBox2D(10_000f, 10_000f, 10_001f, 10_001f)
    }
}

/**
 * Camera-relative stair portal anchor passed to `UltraWaterShader` (`portal0..3`)
 * so analytical basin depth tracks exact `-0.60 m` / `-0.80 m` / `-1.00 m` steps.
 */
data class PortalUniformData(
    val relX: Float,
    val relZ: Float,
    val dirX: Float,
    val dirZ: Float
) {
    companion object {
        /** Sentinel placed 10 km away so unused portal slots always report deep basin floor. */
        val INACTIVE = PortalUniformData(10_000f, 10_000f, 0f, 1f)
    }
}

/**
 * Camera-relative solid vertical wall/pillar/stair-cheek AABB passed to `UltraWaterShader`
 * (`wallBox0..3`) for fragment-space wall-edge slosh, animated meniscus, and ripple bounce.
 */
data class WallBoxUniformData(
    val relCenterX: Float,
    val relCenterZ: Float,
    val halfW: Float,
    val halfD: Float
) {
    companion object {
        /** Sentinel placed 10 km away so unused wall slots never affect flooded corridors. */
        val INACTIVE = WallBoxUniformData(10_000f, 10_000f, 0.5f, 0.5f)
    }
}

data class SdfBoxResult(
    val dist: Float,
    val normalX: Float,
    val normalZ: Float
)

/**
 * Pure-Kotlin state tracker verifying cold-boot ULTRA/PLANAR startup readiness and
 * atomic preset/mode transitions (`ULTRA/PLANAR <-> HIGH <-> LOW`, `PLANAR <-> STD`)
 * so main-view layer visibility and valid material tiers are always preserved.
 */
class WaterPipelineStateTracker(
    initialPreset: String = "ULTRA",
    initialMode: UltraWaterMode = UltraWaterMode.PLANAR
) {
    var presetName: String = initialPreset
        private set
    var userMode: UltraWaterMode = initialMode
        private set
    var viewportReady: Boolean = false
        private set
    var dualTargetsReady: Boolean = false
        private set
    var reflectionHasValidFrame: Boolean = false
        private set
    var refractionHasValidFrame: Boolean = false
        private set
    var offscreenPassActive: Boolean = false
        private set
    var mainVisibleLayers: Int = PlanarWaterMath.MAIN_VISIBLE_LAYERS
        private set
    var effectiveTier: EffectiveWaterTier = EffectiveWaterTier.STANDARD_TRANSPARENT
        private set
    var wetBandStrength: Float = 0f
        private set
    var retryCooldownFrames: Int = 0
        private set

    fun onViewportSized(width: Int, height: Int, targetsBuiltOk: Boolean) {
        viewportReady = width > 0 && height > 0
        dualTargetsReady = viewportReady && targetsBuiltOk
        if (!dualTargetsReady) {
            reflectionHasValidFrame = false
            refractionHasValidFrame = false
            offscreenPassActive = false
        } else {
            retryCooldownFrames = 0
        }
    }

    fun onSurfaceChanged() {
        retryCooldownFrames = 0
        reflectionHasValidFrame = false
        refractionHasValidFrame = false
        offscreenPassActive = false
    }

    var lastReboundBeforeStop: Boolean = false
        private set

    fun onPresetOrModeChanged(nextPreset: String, nextMode: UltraWaterMode) {
        presetName = nextPreset
        userMode = nextMode
        mainVisibleLayers = PlanarWaterMath.MAIN_VISIBLE_LAYERS
        if (nextPreset.equals("ULTRA", ignoreCase = true) && nextMode == UltraWaterMode.PLANAR) {
            retryCooldownFrames = 0
            lastReboundBeforeStop = false
        } else {
            // Rebind slabs to non-ultra material strictly BEFORE halting offscreen passes.
            val nextTier = PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = nextPreset,
                userMode = nextMode,
                renderTargetAvailable = dualTargetsReady,
                ultraMaterialCompiled = true
            )
            effectiveTier = nextTier
            lastReboundBeforeStop = true
            offscreenPassActive = false
            wetBandStrength = 0f
        }
    }

    fun evaluateFrame(
        isTransitMode: Boolean,
        hasFloodedChunk: Boolean,
        nearestFloodedDistM: Double,
        camEyeWorldY: Double,
        ultraMaterialCompiled: Boolean,
        passRenderSucceeded: Boolean
    ): Pair<Float, Float> {
        mainVisibleLayers = PlanarWaterMath.MAIN_VISIBLE_LAYERS
        val shouldRun = PlanarWaterMath.shouldRenderPlanarPass(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = dualTargetsReady,
            isTransitMode = isTransitMode,
            hasLoadedFloodedChunk = hasFloodedChunk,
            nearestFloodedDistM = nearestFloodedDistM,
            camEyeWorldY = camEyeWorldY,
            ultraMaterialCompiled = ultraMaterialCompiled
        )
        if (!shouldRun) {
            offscreenPassActive = false
            effectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = presetName,
                userMode = userMode,
                renderTargetAvailable = false,
                ultraMaterialCompiled = ultraMaterialCompiled
            )
            wetBandStrength = 0f
            return 0f to 0f
        }
        if (passRenderSucceeded) {
            reflectionHasValidFrame = true
            refractionHasValidFrame = true
            offscreenPassActive = true
            retryCooldownFrames = 0
            effectiveTier = EffectiveWaterTier.ULTRA_PLANAR
            wetBandStrength = 1f
            return 1f to 1f
        }
        reflectionHasValidFrame = false
        refractionHasValidFrame = false
        offscreenPassActive = false
        retryCooldownFrames = 60
        effectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = false,
            ultraMaterialCompiled = ultraMaterialCompiled
        )
        wetBandStrength = 0f
        return 0f to 0f
    }
}

data class DripRingSample(
    val slopeX: Float,
    val slopeY: Float,
    val envelope: Float
)

data class BeerLambertTransmittance(
    val r: Float,
    val g: Float,
    val b: Float
)

enum class HdrTargetFormat(val shortLabel: String) {
    R11F_G11F_B10F("R11F"),
    RGBA16F("RGBA16F"),
    RGBA8("RGBA8")
}

data class FootstepRipple(
    val worldX: Double,
    val worldZ: Double,
    val ageSec: Float,
    val strength: Float,
    val depthM: Float = PlanarWaterMath.BASIN_MAX_DEPTH_M
)

data class Shoreline3Zone(
    val dampRim: Float,
    val meniscus: Float,
    val puddle: Float
)

/**
 * Bounded pure-Kotlin ring buffer tracking up to [MAX_SLOTS] active footstep water ripples.
 * Zero ripples spawn outside flooded zones; expired impacts (> [LIFETIME_SEC]) are culled cleanly.
 * Amplitude scales with physical [depthM] (`0.42 m` deep wade > `0.22 m` step > `0.02 m` lip).
 */
class FootstepRippleRingBuffer(
    private val maxSlots: Int = MAX_SLOTS,
    private val lifetimeSec: Float = LIFETIME_SEC
) {
    private val slots = ArrayDeque<FootstepRipple>(maxSlots)
    private var stepAccumDistM = 0.0
    private var lastX = Double.NaN
    private var lastZ = Double.NaN

    fun tickAndMaybeSpawn(
        dt: Float,
        playerWorldX: Double,
        playerWorldZ: Double,
        inFloodedZone: Boolean,
        strideDistM: Double = DEFAULT_STRIDE_M,
        waterDepthM: Float = PlanarWaterMath.BASIN_MAX_DEPTH_M
    ) {
        val safeDt = dt.coerceIn(0f, 0.25f)
        if (slots.isNotEmpty()) {
            val aged = ArrayList<FootstepRipple>(slots.size)
            for (r in slots) {
                val nextAge = r.ageSec + safeDt
                if (nextAge < lifetimeSec) {
                    aged.add(r.copy(ageSec = nextAge))
                }
            }
            slots.clear()
            slots.addAll(aged)
        }

        if (lastX.isNaN() || lastZ.isNaN()) {
            lastX = playerWorldX
            lastZ = playerWorldZ
            return
        }
        val moveDist = hypot(playerWorldX - lastX, playerWorldZ - lastZ)
        lastX = playerWorldX
        lastZ = playerWorldZ
        if (!inFloodedZone || moveDist > MAX_TELEPORT_STEP_M) {
            stepAccumDistM = 0.0
            return
        }
        stepAccumDistM += moveDist
        if (stepAccumDistM >= strideDistM) {
            stepAccumDistM %= strideDistM
            val speedBonus = (moveDist / safeDt.coerceAtLeast(1e-3f)).toFloat() * 0.10f
            val baseStrength = (0.65f + speedBonus).coerceIn(0.65f, 1.15f)
            val depthScale = PlanarWaterMath.depthSplashMultiplier(waterDepthM)
            spawn(
                worldX = playerWorldX,
                worldZ = playerWorldZ,
                strength = baseStrength * depthScale,
                inFloodedZone = true,
                depthM = waterDepthM
            )
        }
    }

    fun spawn(
        worldX: Double,
        worldZ: Double,
        strength: Float = 1.0f,
        inFloodedZone: Boolean = true,
        depthM: Float = PlanarWaterMath.BASIN_MAX_DEPTH_M
    ): Boolean {
        if (!inFloodedZone) return false
        while (slots.size >= maxSlots) {
            slots.removeFirst()
        }
        slots.addLast(
            FootstepRipple(
                worldX = worldX,
                worldZ = worldZ,
                ageSec = 0f,
                strength = strength.coerceIn(0.08f, 1.5f),
                depthM = depthM.coerceIn(0f, 1.5f)
            )
        )
        return true
    }

    fun activeCount(): Int = slots.size

    fun snapshot(): List<FootstepRipple> = slots.toList()

    fun clear() {
        slots.clear()
        stepAccumDistM = 0.0
        lastX = Double.NaN
        lastZ = Double.NaN
    }

    companion object {
        const val MAX_SLOTS = 6
        const val LIFETIME_SEC = 2.4f
        const val DEFAULT_STRIDE_M = 0.92
        const val MAX_TELEPORT_STEP_M = 6.0
    }
}

object PlanarWaterMath {
    /** Exact top Y of recessed flooded basin water slabs (-0.58 m over -1.00 m floor => 0.42 m depth). */
    const val WATER_PLANE_Y_M = com.example.world.FloodedBasinLayout.WATER_SURFACE_Y.toDouble()

    /** Physical basin column depths matching FloodedBasinLayout 5-step stairs. */
    const val SUBMERGED_STEP_2_DEPTH_M = 0.02f // -0.60 m tread beneath -0.58 m waterline
    const val SUBMERGED_STEP_3_DEPTH_M = 0.22f // -0.80 m tread beneath -0.58 m waterline
    const val BASIN_MAX_DEPTH_M = 0.42f        // -1.00 m basin floor beneath -0.58 m waterline
    const val MAX_PORTAL_UNIFORMS = 4
    const val DEPTH_MODE_ANALYTICAL = "ANA"

    /** Filament RenderableManager layer bits: bit 0 = world/characters, bit 1 = water, bit 2 = flooded floor slab. */
    const val WORLD_LAYER_BIT = 0x01
    const val WATER_LAYER_BIT = 0x02
    const val SUB_WATER_FLOOR_LAYER_BIT = 0x04
    const val MAIN_VISIBLE_LAYERS = WORLD_LAYER_BIT or WATER_LAYER_BIT or SUB_WATER_FLOOR_LAYER_BIT
    const val REFLECTION_VISIBLE_LAYERS = WORLD_LAYER_BIT
    /** Refraction RT captures world + flooded floor slab, strictly excluding the water surface itself. */
    const val REFRACTION_VISIBLE_LAYERS = WORLD_LAYER_BIT or SUB_WATER_FLOOR_LAYER_BIT

    /** Linear HDR format fallback order (preferring compact 32-bit R11F_G11F_B10F). */
    val HDR_FORMAT_PRIORITY: List<HdrTargetFormat> = listOf(
        HdrTargetFormat.R11F_G11F_B10F,
        HdrTargetFormat.RGBA16F,
        HdrTargetFormat.RGBA8
    )

    const val MAX_WAKE_SPEED_MPS = 8.0f
    const val CHROMA_OFFSET_BASE = 0.0008f
    const val CHROMA_OFFSET_RIPPLE = 0.0009f

    /** Strictly clamped screen-space UV bounds to avoid border bleeding on wave distortion. */
    const val REFLECTION_UV_MIN = 0.002f
    const val REFLECTION_UV_MAX = 0.998f

    /** Reflection RT scale (0.50x capped to 1080px wide, aspect-preserving) & safety caps. */
    const val REFLECTION_RT_SCALE = 0.50f
    const val MAX_REFLECTION_RT_WIDTH = 1080
    const val MAX_REFLECTION_WIDTH = 1280
    const val MAX_REFLECTION_HEIGHT = 720
    const val MIN_REFLECTION_DIM = 16

    /** Planar reflection pass is skipped if nearest loaded flooded chunk exceeds this distance. */
    const val MAX_REFLECTION_ACTIVE_DIST_M = 64.0

    /** Physical minimum eye clearance above water plane before planar reflection runs. */
    const val MIN_CAMERA_CLEARANCE_M = 0.02

    /** Organic wet-wall capillary darkening band above flooded corridor waterline (2-3 brick courses). */
    const val WET_WALL_BAND_MIN_HEIGHT_M = 0.24f
    const val WET_WALL_BAND_HEIGHT_M = 0.30f
    const val WET_WALL_BAND_MAX_HEIGHT_M = 0.36f
    const val WET_WALL_ALBEDO_FACTOR = 0.52f
    const val WET_WALL_ROUGHNESS = 0.18f

    /** Schlick Fresnel dielectric base reflectance for water (IOR ~ 1.333 => F0 ~ 0.02). */
    const val WATER_FRESNEL_F0 = 0.02f

    /** UE2 restrained thin-film petrol sheen max gain (~46% lower than 0.024 in 96458.jpg). */
    const val OIL_SHEEN_MAX_GAIN = 0.013f
    const val PRIOR_OIL_SHEEN_GAIN = 0.024f

    /** UNI 5C-WATER-LIQUID / UE2 tuning constants shared between GLSL shader & JVM tests. */
    const val REFLECTION_TAP_COUNT = 5
    const val REFLECTION_DISTORTION_NEAR = 0.28f
    const val REFLECTION_DISTORTION_FAR = 0.14f
    const val REFLECTION_BLUR_RADIUS_BASE = 0.0028f
    const val REFLECTION_BLUR_RADIUS_MAX = 0.0052f
    const val WATER_ROUGHNESS_MIN = 0.065f
    const val WATER_ROUGHNESS_MAX = 0.115f
    /** Filament reflectance mapping: 0.16 * 0.35^2 = 0.0196 ≈ physical water F0 0.02. */
    const val WATER_FILAMENT_REFLECTANCE = 0.35f
    const val WATER_REFL_MIX_MIN = 0.26f
    const val WATER_REFL_MIX_MAX = 0.78f
    const val DRIP_RING_CELL_SIZE_M = 3.5f
    const val DRIP_RING_NORMAL_GAIN = 0.14f
    const val WATER_SHORE_FEATHER_WIDTH_M = 2.8f
    const val WATER_SHORE_NOISE_AMP_M = 2.2f
    const val MAX_DRY_BORDER_BOXES = 4
    const val MAX_WALL_BOX_UNIFORMS = 4
    const val MAX_WALL_SELECT_DIST_M = 28.0f
    const val WALL_EDGE_INFLUENCE_M = 0.65f
    const val WALL_MENISCUS_WIDTH_M = 0.14f
    const val WALL_EDDY_WIDTH_M = 0.22f
    const val WALL_BOUNCE_DAMPING = 0.48f
    const val WALL_LAP_MIN_HEIGHT_M = 0.008f
    const val WALL_LAP_MAX_HEIGHT_M = 0.042f
    const val CAUSTICS_STRENGTH = 0.105f

    fun resolveEffectiveWaterTier(
        presetName: String,
        userMode: UltraWaterMode,
        renderTargetAvailable: Boolean,
        ultraMaterialCompiled: Boolean = true
    ): EffectiveWaterTier = when {
        presetName.equals("LOW", ignoreCase = true) -> EffectiveWaterTier.LOW_OPAQUE
        presetName.equals("ULTRA", ignoreCase = true) &&
            userMode == UltraWaterMode.PLANAR &&
            renderTargetAvailable &&
            ultraMaterialCompiled -> EffectiveWaterTier.ULTRA_PLANAR
        else -> EffectiveWaterTier.STANDARD_TRANSPARENT
    }

    /** Computes half-res RT dimensions (used by refraction RT & legacy callers). */
    fun computeHalfResSize(viewWidth: Int, viewHeight: Int): ReflectionTargetSize {
        if (viewWidth <= 0 || viewHeight <= 0) return ReflectionTargetSize(0, 0)
        val w = (viewWidth / 2).coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_WIDTH)
        val h = (viewHeight / 2).coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_HEIGHT)
        return ReflectionTargetSize(w, h)
    }

    /** Computes aspect-preserving reflection RT dimensions (default 0.50x, max width 1080px). */
    fun computeReflectionSize(
        viewWidth: Int,
        viewHeight: Int,
        scale: Float = REFLECTION_RT_SCALE
    ): ReflectionTargetSize {
        if (viewWidth <= 0 || viewHeight <= 0) return ReflectionTargetSize(0, 0)
        val baseScale = scale.coerceIn(0.25f, 0.65f)
        val capW = MAX_REFLECTION_RT_WIDTH.toFloat() / viewWidth.toFloat()
        val capH = MAX_REFLECTION_HEIGHT.toFloat() / viewHeight.toFloat()
        val s = minOf(baseScale, capW, capH)
        val w = (viewWidth * s).toInt().coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_RT_WIDTH)
        val h = (viewHeight * s).toInt().coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_HEIGHT)
        return ReflectionTargetSize(w, h)
    }

    /**
     * Exact stair-aware analytical basin column depth matching `FloodedBasinLayout`:
     * - `0.60..0.90 m` into portal: step 2 lip (`0.02 m` beneath `-0.58 m`)
     * - `0.90..1.20 m` into portal: step 3 tread (`0.22 m` beneath `-0.58 m`)
     * - `>= 1.20 m` or far from portals: basin floor (`0.42 m` beneath `-0.58 m`)
     */
    fun evaluateAnalyticalBasinDepthM(
        relX: Float,
        relZ: Float,
        portals: List<PortalUniformData>,
        halfWidthM: Float = 2.55f
    ): Float {
        var bestDepth = BASIN_MAX_DEPTH_M
        for (p in portals) {
            val dx = relX - p.relX
            val dz = relZ - p.relZ
            val along = dx * p.dirX + dz * p.dirZ
            val across = abs(dx * (-p.dirZ) + dz * p.dirX)
            if (across > halfWidthM || along < -0.25f || along > 1.35f) continue
            val stepBlend1 = smoothstep(0.87f, 0.93f, along)
            val stepBlend2 = smoothstep(1.17f, 1.23f, along)
            var d = SUBMERGED_STEP_2_DEPTH_M + (SUBMERGED_STEP_3_DEPTH_M - SUBMERGED_STEP_2_DEPTH_M) * stepBlend1
            d += (BASIN_MAX_DEPTH_M - SUBMERGED_STEP_3_DEPTH_M) * stepBlend2
            if (along < 0.60f) {
                d = 0.01f
            }
            if (d < bestDepth) bestDepth = d
        }
        return bestDepth.coerceIn(0.01f, BASIN_MAX_DEPTH_M)
    }

    /** View-angle Snell optical path length through the water column, safely clamped. */
    fun computeSnellOpticalPathLength(verticalDepthM: Float, absViewDirY: Float): Float {
        val safeDepth = verticalDepthM.coerceAtLeast(0f)
        val safeCos = absViewDirY.coerceIn(0.18f, 1.0f)
        return (safeDepth / safeCos).coerceIn(0f, 2.5f)
    }

    /**
     * UE5-style above-water refraction mask weight `[0..1]`: drops to `0` near dry upper
     * steps, screen edges, or sharp silhouette luminance jumps so walls never smear underwater.
     */
    fun computeAboveWaterRefractionBlend(
        refrLuma: Float,
        dryLuma: Float,
        depthM: Float,
        edgeSafe01: Float
    ): Float {
        val lumaJump = abs(refrLuma - dryLuma)
        val jumpMask = 1f - smoothstep(0.06f, 0.22f, lumaJump)
        val lipMask = smoothstep(0.015f, 0.075f, depthM)
        return (jumpMask * lipMask * edgeSafe01.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }

    /** Scales footstep splash amplitude by physical water depth (`0.42 m` wade > `0.22 m` > `0.02 m`). */
    fun depthSplashMultiplier(waterDepthM: Float): Float {
        val d = waterDepthM.coerceAtLeast(0f)
        if (d <= 0.005f) return 0f
        return (0.28f + 0.72f * (d / BASIN_MAX_DEPTH_M).coerceIn(0f, 1f)).coerceIn(0.28f, 1.0f)
    }

    /**
     * Evaluates a dispersive footstep wave packet (longer faster leading crest + tighter trailing ripples).
     */
    fun evaluateDispersiveStepPacket(
        distM: Float,
        ageSec: Float,
        strength: Float,
        depthM: Float = BASIN_MAX_DEPTH_M
    ): Float {
        if (strength <= 0.001f || ageSec < 0f || ageSec > FootstepRippleRingBuffer.LIFETIME_SEC) return 0f
        val r = distM.coerceAtLeast(0f)
        val front = 0.14f + ageSec * 1.02f
        val behind = front - r // > 0 inside trailing packet behind wave front
        if (behind < -0.25f || behind > 1.35f) return 0f
        val life = smoothstep(0f, 0.05f, ageSec) * smoothstep(FootstepRippleRingBuffer.LIFETIME_SEC, 0.28f, ageSec)
        val env = exp(-behind * behind * 4.8f - max(behind, 0f) * 1.8f) * life / (1f + r * 0.55f)
        val leadWeight = smoothstep(-0.22f, 0.08f, behind)
        val phase = behind * (18f + 14f * max(behind, 0f))
        val depthGain = depthSplashMultiplier(depthM)
        return sin(phase) * env * leadWeight * strength * depthGain * 0.19f
    }

    fun clampReflectionUvComponent(v: Float): Float =
        if (v.isNaN()) 0.5f else v.coerceIn(REFLECTION_UV_MIN, REFLECTION_UV_MAX)

    fun clampReflectionUv(u: Float, v: Float): Pair<Float, Float> =
        clampReflectionUvComponent(u) to clampReflectionUvComponent(v)

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Exact positive-outside 2D Euclidean distance from point (px, pz) to an axis-aligned box. */
    fun computeDryBorderBoxDist(
        px: Float,
        pz: Float,
        box: RelativeBox2D
    ): Float {
        val cx = (box.minX + box.maxX) * 0.5f
        val cz = (box.minZ + box.maxZ) * 0.5f
        val hx = (box.maxX - box.minX) * 0.5f
        val hz = (box.maxZ - box.minZ) * 0.5f
        val dx = max(abs(px - cx) - hx, 0f)
        val dz = max(abs(pz - cz) - hz, 0f)
        return hypot(dx, dz)
    }

    /** Deterministic world-space hash matching GLSL `waveHash(vec2)`. */
    fun waveHash(px: Float, pz: Float): Float {
        var x = fract(px * 0.1031f)
        var y = fract(pz * 0.1031f)
        var z = fract(px * 0.1031f)
        val d = x * (y + 33.33f) + y * (z + 33.33f) + z * (x + 33.33f)
        x += d; y += d; z += d
        return fract((x + y) * z)
    }

    /** Seamless continuous world-space value noise (periodic every 64 units for FP stability). */
    fun waveNoise(px: Float, pz: Float): Float {
        val ix = mod64(floor(px))
        val iz = mod64(floor(pz))
        val fx = px - floor(px)
        val fz = pz - floor(pz)
        val ux = fx * fx * (3f - 2f * fx)
        val uz = fz * fz * (3f - 2f * fz)
        val a = waveHash(ix, iz)
        val b = waveHash(ix + 1f, iz)
        val c = waveHash(ix, iz + 1f)
        val d = waveHash(ix + 1f, iz + 1f)
        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uz
    }

    /** Evaluates the continuous multi-octave rotated liquid wave slope at world-space (x, z). */
    fun evaluateWaveFieldSlope(worldX: Float, worldZ: Float, timeSec: Float): Pair<Float, Float> {
        val calm = 0.38f + (1.25f - 0.38f) * waveNoise(worldX * 0.16f + 3.7f, worldZ * 0.16f + 7.1f)
        val p1x = (worldX * 0.848f - worldZ * 0.530f) * 1.93f + timeSec * 0.42f
        val p1y = (worldX * 0.530f + worldZ * 0.848f) * 1.93f - timeSec * 0.27f
        val p2x = (worldX * 0.588f + worldZ * 0.809f) * 3.47f - timeSec * 0.31f
        val p2y = (-worldX * 0.809f + worldZ * 0.588f) * 3.47f + timeSec * 0.53f
        val p3x = (worldX * 0.951f + worldZ * 0.309f) * 6.13f + timeSec * 0.67f
        val p3y = (-worldX * 0.309f + worldZ * 0.951f) * 6.13f + timeSec * 0.39f
        val p4x = (-worldX * 0.292f + worldZ * 0.956f) * 11.17f - timeSec * 0.83f
        val p4y = (-worldX * 0.956f - worldZ * 0.292f) * 11.17f - timeSec * 0.59f
        val sx = (sin(p1x) * 0.056f + cos(p2x + p2y * 0.37f) * 0.041f + sin(p3y) * 0.025f + cos(p4x) * 0.014f) * calm
        val sy = (cos(p1y) * 0.056f + sin(p2y - p2x * 0.37f) * 0.041f + cos(p3x) * 0.025f + sin(p4y) * 0.014f) * calm
        return sx to sy
    }

    /** Evaluates one staggered concentric ceiling-drip ring layer in continuous world-space XZ. */
    fun evaluateDripRingContribution(
        worldX: Float,
        worldZ: Float,
        timeSec: Float,
        phaseOffset: Float = 0f,
        cellSizeM: Float = DRIP_RING_CELL_SIZE_M
    ): DripRingSample {
        val inv = 1f / cellSizeM.coerceAtLeast(0.5f)
        val cx = floor(worldX * inv)
        val cz = floor(worldZ * inv)
        val lx = worldX * inv - cx - 0.5f
        val lz = worldZ * inv - cz - 0.5f
        val seed = waveHash(cx + phaseOffset * 13.7f, cz - phaseOffset * 9.3f)
        val phase = fract(timeSec * 0.34f + seed * 7.3f + phaseOffset)
        val ox = (waveHash(cx + 1.3f, cz + 4.7f) - 0.5f) * 0.52f
        val oz = (waveHash(cx + 8.1f, cz + 2.9f) - 0.5f) * 0.52f
        val dx = lx - ox
        val dz = lz - oz
        val r = hypot(dx, dz)
        val radius = phase * 0.44f
        val env = exp(-abs(r - radius) * 18.0f) * smoothstep(0.0f, 0.08f, phase) * (1.0f - phase)
        val wave = sin((r - radius) * 58.0f) * env
        val len = r.coerceAtLeast(1e-4f)
        return DripRingSample(
            slopeX = (dx / len) * wave * DRIP_RING_NORMAL_GAIN,
            slopeY = (dz / len) * wave * DRIP_RING_NORMAL_GAIN,
            envelope = env.coerceIn(0f, 1f)
        )
    }

    /** Dual-layer continuous world-space interference/cellular caustics in `[0..1]`. */
    fun evaluateCausticsIntensity(worldX: Float, worldZ: Float, timeSec: Float): Float {
        val c1 = cellularWeb(worldX * 1.45f + timeSec * 0.18f, worldZ * 1.45f - timeSec * 0.12f)
        val c2 = cellularWeb(worldX * 2.15f - timeSec * 0.14f + 3.7f, worldZ * 2.15f + timeSec * 0.19f - 2.1f)
        val combined = minOf(c1, c2)
        val ridge = smoothstep(0.18f, 0.72f, combined)
        return (ridge * ridge).coerceIn(0f, 1f)
    }

    /** Smooth feathered shoreline factor (`0` at dry edge -> `1` deep inside flooded corridor). */
    fun evaluateShorelineFactor(minDryEdgeDistM: Float, shoreNoise01: Float): Float {
        val perturbed = minDryEdgeDistM + (shoreNoise01.coerceIn(0f, 1f) - 0.5f) * (WATER_SHORE_NOISE_AMP_M * 2f)
        return smoothstep(-0.35f, WATER_SHORE_FEATHER_WIDTH_M, perturbed)
    }

    /** Beer-Lambert murky absorption transmittance (`r,g,b` strictly in `(0..1]`). */
    fun evaluateMurkyDepthAbsorption(depth01: Float, ndv: Float): BeerLambertTransmittance {
        val clampedDepth = depth01.coerceIn(0f, 1f)
        val clampedNdv = ndv.coerceIn(0f, 1f)
        val opticalDepth = (0.25f + (2.15f - 0.25f) * clampedDepth) + (1f - clampedNdv) * 0.85f
        return BeerLambertTransmittance(
            r = exp(-2.80f * opticalDepth).coerceIn(0.0001f, 1f),
            g = exp(-1.55f * opticalDepth).coerceIn(0.0001f, 1f),
            b = exp(-1.32f * opticalDepth).coerceIn(0.0001f, 1f)
        )
    }

    /** Distance-attenuated planar reflection UV distortion clamped safely to `[0.002..0.998]`. */
    fun computeDistortedReflectionUv(
        vpU: Float,
        vpV: Float,
        slopeX: Float,
        slopeY: Float,
        distM: Float
    ): Pair<Float, Float> {
        val t = smoothstep(2.0f, 22.0f, distM)
        val distortScale = REFLECTION_DISTORTION_NEAR + (REFLECTION_DISTORTION_FAR - REFLECTION_DISTORTION_NEAR) * t
        val rawU = vpU + slopeX * distortScale
        val rawV = (1f - vpV) + slopeY * distortScale
        return clampReflectionUv(rawU, rawV)
    }

    private fun cellularWeb(px: Float, pz: Float): Float {
        val ix = floor(px)
        val iz = floor(pz)
        val fx = px - ix
        val fz = pz - iz
        var minDist = 8f
        for (oz in -1..1) {
            for (ox in -1..1) {
                val nx = ix + ox.toFloat()
                val nz = iz + oz.toFloat()
                val jx = ox.toFloat() + waveHash(nx, nz) * 0.78f - fx
                val jz = oz.toFloat() + waveHash(nx + 7.3f, nz + 3.1f) * 0.78f - fz
                val d = sqrt(jx * jx + jz * jz)
                if (d < minDist) minDist = d
            }
        }
        return minDist.coerceIn(0f, 1.5f)
    }

    private fun fract(v: Float): Float = v - floor(v)

    private fun mod64(v: Float): Float {
        val r = v % 64f
        return if (r < 0f) r + 64f else r
    }

    /**
     * Computes a right-handed planar-mirrored camera across horizontal plane `y = planeY`.
     * Uses `fwd' = (fx, -fy, fz)` and `up' = (-ux, uy, -uz)` so handedness stays +1 (no
     * triangle winding inversion required on Vulkan or OpenGL ES 3.2), and the rendered
     * buffer matches the main view vertically inverted (`uv.y = 1.0 - screenUV.y`).
     */
    fun computeMirroredCamera(
        eyeX: Double,
        eyeY: Double,
        eyeZ: Double,
        fwdX: Double,
        fwdY: Double,
        fwdZ: Double,
        upX: Double,
        upY: Double,
        upZ: Double,
        planeY: Double = WATER_PLANE_Y_M
    ): PlanarCameraPose {
        val mEyeY = 2.0 * planeY - eyeY
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ).coerceAtLeast(1e-9)
        val mFx = fwdX / fLen
        val mFy = -fwdY / fLen
        val mFz = fwdZ / fLen

        val rawUx = -upX
        val rawUy = upY
        val rawUz = -upZ
        // Gram-Schmidt orthogonalize up' against fwd' to eliminate floating-point drift.
        val proj = rawUx * mFx + rawUy * mFy + rawUz * mFz
        var ox = rawUx - mFx * proj
        var oy = rawUy - mFy * proj
        var oz = rawUz - mFz * proj
        val oLen = sqrt(ox * ox + oy * oy + oz * oz)
        if (oLen < 1e-6) {
            ox = 0.0
            oy = 1.0
            oz = 0.0
        } else {
            ox /= oLen
            oy /= oLen
            oz /= oLen
        }
        return PlanarCameraPose(
            eyeX = eyeX,
            eyeY = mEyeY,
            eyeZ = eyeZ,
            targetX = eyeX + mFx,
            targetY = mEyeY + mFy,
            targetZ = eyeZ + mFz,
            upX = ox,
            upY = oy,
            upZ = oz
        )
    }

    fun shouldRenderPlanarPass(
        presetName: String,
        userMode: UltraWaterMode,
        renderTargetAvailable: Boolean,
        isTransitMode: Boolean,
        hasLoadedFloodedChunk: Boolean,
        nearestFloodedDistM: Double,
        camEyeWorldY: Double,
        ultraMaterialCompiled: Boolean = true
    ): Boolean {
        if (resolveEffectiveWaterTier(presetName, userMode, renderTargetAvailable, ultraMaterialCompiled) != EffectiveWaterTier.ULTRA_PLANAR) {
            return false
        }
        if (isTransitMode || !hasLoadedFloodedChunk) return false
        if (!nearestFloodedDistM.isFinite() || nearestFloodedDistM > MAX_REFLECTION_ACTIVE_DIST_M) return false
        return camEyeWorldY >= WATER_PLANE_Y_M + MIN_CAMERA_CLEARANCE_M
    }

    /** Computes world-space capillary wick height in `[0.24..0.36] m` from low-freq noise `[0..1]`. */
    fun wetWallBandTop(noise01: Float): Float =
        WET_WALL_BAND_MIN_HEIGHT_M +
            (WET_WALL_BAND_MAX_HEIGHT_M - WET_WALL_BAND_MIN_HEIGHT_M) * noise01.coerceIn(0f, 1f)

    /** Smooth capillary darkening factor (`1.0` at waterline, fading smoothly to `0.0` at [bandHeightM]). */
    fun wetWallFactor(
        heightAboveWaterM: Float,
        bandHeightM: Float = WET_WALL_BAND_HEIGHT_M
    ): Float {
        if (bandHeightM <= 0f || heightAboveWaterM >= bandHeightM) return 0f
        if (heightAboveWaterM <= 0f) return 1f
        val t = 1f - (heightAboveWaterM / bandHeightM).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Albedo darkening multiplier at [heightAboveWaterM] (`~0.52` at `h=0`, strictly `1.0` above [bandHeightM]). */
    fun wetWallAlbedoMultiplier(
        heightAboveWaterM: Float,
        bandHeightM: Float = WET_WALL_BAND_MAX_HEIGHT_M
    ): Float {
        val f = wetWallFactor(heightAboveWaterM, bandHeightM)
        return 1f - f * (1f - WET_WALL_ALBEDO_FACTOR)
    }

    /** C2-continuous quintic value noise matching GLSL `uNoiseC2(vec2)`. */
    fun evaluateQuinticNoise(px: Float, pz: Float): Float {
        val ix = floor(px)
        val iz = floor(pz)
        val fx = px - ix
        val fz = pz - iz
        val ux = fx * fx * fx * (fx * (fx * 6f - 15f) + 10f)
        val uz = fz * fz * fz * (fz * (fz * 6f - 15f) + 10f)
        val a = waveHash(ix, iz)
        val b = waveHash(ix + 1f, iz)
        val c = waveHash(ix, iz + 1f)
        val d = waveHash(ix + 1f, iz + 1f)
        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uz
    }

    /** 3-zone flooded-to-dry transition: damp concrete rim -> thin meniscus -> liquid puddle. */
    fun evaluateShoreline3Zone(minDryEdgeDistM: Float, shoreNoise01: Float): Shoreline3Zone {
        val shoreDist = minDryEdgeDistM + (shoreNoise01.coerceIn(0f, 1f) - 0.5f) * (WATER_SHORE_NOISE_AMP_M * 2f)
        val dampRim = smoothstep(-1.65f, 0.35f, shoreDist)
        val meniscus = smoothstep(-0.25f, 0.85f, shoreDist) * (1f - smoothstep(0.85f, 2.35f, shoreDist))
        val puddle = smoothstep(-0.20f, 2.75f, shoreDist)
        return Shoreline3Zone(dampRim = dampRim, meniscus = meniscus, puddle = puddle)
    }

    /** Computes RGB chromatic refraction sample UVs clamped strictly to `[0.002..0.998]`. */
    fun computeChromaticRefractionUvs(
        vpU: Float,
        vpV: Float,
        slopeX: Float,
        slopeY: Float,
        puddleFactor: Float,
        rippleEnergy: Float
    ): Triple<Pair<Float, Float>, Pair<Float, Float>, Pair<Float, Float>> {
        val len = hypot(slopeX, slopeY).coerceAtLeast(1e-4f)
        val amt = (CHROMA_OFFSET_BASE + CHROMA_OFFSET_RIPPLE * rippleEnergy.coerceIn(0f, 1f)) * puddleFactor.coerceIn(0f, 1f)
        val dx = (slopeX / len) * amt
        val dy = (slopeY / len) * amt
        val rUv = clampReflectionUv(vpU + dx, vpV + dy)
        val gUv = clampReflectionUv(vpU, vpV)
        val bUv = clampReflectionUv(vpU - dx, vpV - dy)
        return Triple(rUv, gUv, bUv)
    }

    /** Clamps player wake velocity vector to prevent runaway wake streaks during teleports/spikes. */
    fun clampWakeVelocity(vx: Float, vz: Float): Pair<Float, Float> {
        val spd = hypot(vx, vz)
        if (!spd.isFinite() || spd <= 0f) return 0f to 0f
        return if (spd > MAX_WAKE_SPEED_MPS) {
            val scale = MAX_WAKE_SPEED_MPS / spd
            vx * scale to vz * scale
        } else {
            vx to vz
        }
    }

    fun sanitizeFallbackReason(raw: String?, maxLen: Int = 48): String {
        val cleaned = (raw ?: "UNKNOWN")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .ifEmpty { "UNKNOWN" }
        return if (cleaned.length > maxLen) cleaned.take(maxLen - 3) + "..." else cleaned
    }

    /** Formats the non-fatal ULTRA compile fallback diagnostic for `POS DBG`. */
    fun formatUltraCompileFallbackStatus(shortReason: String?): String =
        "WTR: FALLBACK(ULTRA_COMPILE_FAIL: ${sanitizeFallbackReason(shortReason)})"

    /**
     * Exact 2D Euclidean outside distance to a camera-relative wall box plus C1 corner-smoothed
     * outward unit normal `(normalX, normalZ)` matching GLSL `uSdBoxGrad2D`.
     */
    fun sdBoxOutside2D(
        px: Float,
        pz: Float,
        box: WallBoxUniformData,
        cornerRadiusM: Float = 0.03f
    ): SdfBoxResult {
        val qx = abs(px - box.relCenterX) - box.halfW
        val qz = abs(pz - box.relCenterZ) - box.halfD
        val ox = max(qx, 0f)
        val oz = max(qz, 0f)
        val outsideLen = hypot(ox, oz)
        val insideDist = minOf(max(qx, qz), 0f)
        val rawDist = outsideLen + insideDist - cornerRadiusM
        val signX = if (px >= box.relCenterX) 1f else -1f
        val signZ = if (pz >= box.relCenterZ) 1f else -1f
        val nx: Float
        val nz: Float
        if (outsideLen > 1e-5f) {
            nx = (ox / outsideLen) * signX
            nz = (oz / outsideLen) * signZ
        } else if (qx >= qz) {
            nx = signX
            nz = 0f
        } else {
            nx = 0f
            nz = signZ
        }
        return SdfBoxResult(dist = max(rawDist + cornerRadiusM, 0f), normalX = nx, normalZ = nz)
    }

    /** Selects up to [maxCount] nearest active wall AABBs relative to the player `(0, 0)`. */
    fun selectNearestWallBoxes(
        candidates: List<WallBoxUniformData>,
        maxCount: Int = MAX_WALL_BOX_UNIFORMS,
        maxDistM: Float = MAX_WALL_SELECT_DIST_M
    ): List<WallBoxUniformData> {
        if (candidates.isEmpty() || maxCount <= 0) return emptyList()
        val filtered = ArrayList<Pair<Float, WallBoxUniformData>>(candidates.size)
        for (box in candidates) {
            val dist = sdBoxOutside2D(0f, 0f, box).dist
            if (dist.isFinite() && dist <= maxDistM) {
                filtered.add(dist to box)
            }
        }
        filtered.sortBy { it.first }
        val limit = minOf(maxCount, filtered.size)
        val out = ArrayList<WallBoxUniformData>(limit)
        for (i in 0 until limit) {
            out.add(filtered[i].second)
        }
        return out
    }

    /**
     * Method-of-images Neumann wall reflection: mirrors point `(px, pz)` across the plane passing
     * through `(wallPointX, wallPointZ)` with outward unit normal `(wallNormalX, wallNormalZ)`.
     */
    fun mirrorPointAcrossWall(
        px: Float,
        pz: Float,
        wallPointX: Float,
        wallPointZ: Float,
        wallNormalX: Float,
        wallNormalZ: Float
    ): Pair<Float, Float> {
        val nLen = hypot(wallNormalX, wallNormalZ).coerceAtLeast(1e-6f)
        val nx = wallNormalX / nLen
        val nz = wallNormalZ / nLen
        val signedDist = (px - wallPointX) * nx + (pz - wallPointZ) * nz
        return (px - 2f * signedDist * nx) to (pz - 2f * signedDist * nz)
    }

    /**
     * Bounded animated wet-brick lapping height in `[0.008..0.042] m`, aligned with the GLSL
     * `uEdgeLapWave` slosh frequency and flooded-wall animated strip in `MaterialFactory.kt`.
     */
    fun computeEdgeLapHeight(
        timeSec: Float,
        worldX: Float,
        worldZ: Float,
        stepEnergy01: Float = 0f
    ): Float {
        val t = timeSec % 628.3185f
        val waveA = sin(worldX * 3.1f + worldZ * 2.7f + t * 2.4f)
        val waveB = sin(worldX * 7.3f - worldZ * 5.9f - t * 3.8f)
        val stepBoost = stepEnergy01.coerceIn(0f, 1f) * 0.012f
        val h = 0.022f + waveA * 0.010f + waveB * 0.006f + stepBoost
        return h.coerceIn(WALL_LAP_MIN_HEIGHT_M, WALL_LAP_MAX_HEIGHT_M)
    }

    /** Live diagnostic status string for `POS DBG`. */
    fun formatWaterStatusLine(
        visibleWaterEntities: Int,
        effectiveTier: EffectiveWaterTier,
        passActive: Boolean,
        rtLabel: String,
        fallbackReason: String?,
        refractionRtLabel: String? = null,
        hdrFormatLabel: String = HdrTargetFormat.R11F_G11F_B10F.shortLabel,
        activeStepRipples: Int = 0,
        depthModeLabel: String? = null,
        activeWallBoxes: Int? = null
    ): String {
        val state = if (visibleWaterEntities > 0) "ON(n=$visibleWaterEntities)" else "OFF(n=0)"
        return when {
            fallbackReason != null && fallbackReason.startsWith("ULTRA_COMPILE_FAIL:") ->
                "WTR: FALLBACK($fallbackReason)"
            fallbackReason != null -> "WTR: $state FALLBACK: $fallbackReason"
            effectiveTier == EffectiveWaterTier.ULTRA_PLANAR -> {
                val refPart = if (refractionRtLabel != null) " REF=$refractionRtLabel" else ""
                val modePart = when {
                    depthModeLabel != null && refractionRtLabel != null && activeWallBoxes != null ->
                        "UE3 PLANAR+REFR DEPTH=$depthModeLabel $hdrFormatLabel"
                    depthModeLabel != null && refractionRtLabel != null ->
                        "UE2 PLANAR+REFR DEPTH=$depthModeLabel $hdrFormatLabel"
                    refractionRtLabel != null -> "PLANAR+REFR $hdrFormatLabel"
                    else -> "PLANAR"
                }
                val stepsPart = if (refractionRtLabel != null) " STEPS=$activeStepRipples" else ""
                val wallsPart = if (activeWallBoxes != null) " WALLS=$activeWallBoxes" else ""
                val tapPart = if (depthModeLabel != null) "" else " ${REFLECTION_TAP_COUNT}-TAP"
                "WTR: $state $modePart$tapPart RT=$rtLabel$refPart$stepsPart$wallsPart ${if (passActive) "OK" else "IDLE"}"
            }
            effectiveTier == EffectiveWaterTier.LOW_OPAQUE -> "WTR: $state LOW_OPAQUE"
            else -> "WTR: $state STD"
        }
    }

    /** Short backend tag (`VK` or `GL`) for compact `WATER_DIAG` log/HUD lines. */
    fun shortBackendTag(backendLabel: String): String =
        if (backendLabel.contains("VULKAN", ignoreCase = true) || backendLabel.equals("VK", ignoreCase = true)) {
            "VK"
        } else {
            "GL"
        }

    /** Exact `WATER_DIAG` / `POS DBG` live water telemetry line. */
    fun formatWaterDiagLine(
        backendLabel: String,
        presetName: String,
        userMode: UltraWaterMode,
        actualMaterialName: String,
        boundSlabs: Int,
        totalSlabs: Int,
        fallbackReason: String?,
        passAOk: Boolean,
        passBOk: Boolean,
        readyFlagX: Int,
        readyFlagY: Int,
        activeWallBoxes: Int
    ): String {
        val api = shortBackendTag(backendLabel)
        val rt = if (fallbackReason.isNullOrBlank()) "ok" else "fail:${sanitizeFallbackReason(fallbackReason)}"
        val passA = if (passAOk) 1 else 0
        val passB = if (passBOk) 1 else 0
        return "WTR: $api ${presetName.uppercase()}/${userMode.label} " +
            "MAT=$actualMaterialName SLABS=$boundSlabs/$totalSlabs " +
            "RT=$rt PASS=$passA/$passB RF=$readyFlagX,$readyFlagY WALLS=$activeWallBoxes"
    }
}
