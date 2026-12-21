package com.example.graphics

import kotlin.math.sqrt

/**
 * Pure-Kotlin math, sizing, culling, preset-isolation, and capillary wetness policy for
 * ULTRA-tier planar reflection water (zero android.* / Filament imports).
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

object PlanarWaterMath {
    /** Exact top Y of flooded corridor water slabs in ChunkGeometryBuilder (centerY 0.019 + halfH 0.007). */
    const val WATER_PLANE_Y_M = 0.026

    /** Filament RenderableManager layer bits: bit 0 = world/characters, bit 1 = water, bit 2 = flooded floor slab. */
    const val WORLD_LAYER_BIT = 0x01
    const val WATER_LAYER_BIT = 0x02
    const val SUB_WATER_FLOOR_LAYER_BIT = 0x04
    const val MAIN_VISIBLE_LAYERS = WORLD_LAYER_BIT or WATER_LAYER_BIT or SUB_WATER_FLOOR_LAYER_BIT
    const val REFLECTION_VISIBLE_LAYERS = WORLD_LAYER_BIT

    /** Strictly clamped screen-space UV bounds to avoid border bleeding on wave distortion. */
    const val REFLECTION_UV_MIN = 0.002f
    const val REFLECTION_UV_MAX = 0.998f

    /** Half-resolution safety caps so tablet/high-DPI screens never blow VRAM budgets. */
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
    const val WET_WALL_ROUGHNESS = 0.22f

    /** Schlick Fresnel dielectric base reflectance for water (IOR ~ 1.333 => F0 ~ 0.02). */
    const val WATER_FRESNEL_F0 = 0.02f

    fun resolveEffectiveWaterTier(
        presetName: String,
        userMode: UltraWaterMode,
        renderTargetAvailable: Boolean
    ): EffectiveWaterTier = when {
        presetName.equals("LOW", ignoreCase = true) -> EffectiveWaterTier.LOW_OPAQUE
        presetName.equals("ULTRA", ignoreCase = true) &&
            userMode == UltraWaterMode.PLANAR &&
            renderTargetAvailable -> EffectiveWaterTier.ULTRA_PLANAR
        else -> EffectiveWaterTier.STANDARD_TRANSPARENT
    }

    fun computeHalfResSize(viewWidth: Int, viewHeight: Int): ReflectionTargetSize {
        if (viewWidth <= 0 || viewHeight <= 0) return ReflectionTargetSize(0, 0)
        val w = (viewWidth / 2).coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_WIDTH)
        val h = (viewHeight / 2).coerceIn(MIN_REFLECTION_DIM, MAX_REFLECTION_HEIGHT)
        return ReflectionTargetSize(w, h)
    }

    fun clampReflectionUvComponent(v: Float): Float =
        if (v.isNaN()) 0.5f else v.coerceIn(REFLECTION_UV_MIN, REFLECTION_UV_MAX)

    fun clampReflectionUv(u: Float, v: Float): Pair<Float, Float> =
        clampReflectionUvComponent(u) to clampReflectionUvComponent(v)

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
        camEyeWorldY: Double
    ): Boolean {
        if (resolveEffectiveWaterTier(presetName, userMode, renderTargetAvailable) != EffectiveWaterTier.ULTRA_PLANAR) {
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

    /**
     * Smooth capillary darkening factor (`1.0` at waterline, fading smoothly to `0.0` at [bandHeightM]).
     */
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

    /** Live diagnostic status string for `POS DBG`. */
    fun formatWaterStatusLine(
        visibleWaterEntities: Int,
        effectiveTier: EffectiveWaterTier,
        passActive: Boolean,
        rtLabel: String,
        fallbackReason: String?
    ): String {
        val state = if (visibleWaterEntities > 0) "ON(n=$visibleWaterEntities)" else "OFF(n=0)"
        return when {
            fallbackReason != null -> "WTR: $state FALLBACK: $fallbackReason"
            effectiveTier == EffectiveWaterTier.ULTRA_PLANAR ->
                "WTR: $state PLANAR RT=$rtLabel ${if (passActive) "OK" else "IDLE"}"
            effectiveTier == EffectiveWaterTier.LOW_OPAQUE -> "WTR: $state LOW_OPAQUE"
            else -> "WTR: $state STD"
        }
    }
}
