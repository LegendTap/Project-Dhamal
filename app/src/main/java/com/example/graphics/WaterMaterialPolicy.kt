package com.example.graphics

/**
 * Pure-Kotlin specification for underground water surfaces (zero android.* / Filament imports).
 * Eliminates fake concrete water, prevents Z-fighting via explicit polygon offset + vertical
 * clearance, and defines the LOW-preset opaque fallback vs MEDIUM/HIGH/ULTRA Fresnel/ripple mode.
 */
enum class WaterSurfaceVariant(
    val tintR: Float,
    val tintG: Float,
    val tintB: Float,
    val opacity: Float,
    val roughness: Float,
    val reflectance: Float,
    val rippleStrength: Float,
    val rippleFreq: Float,
    val fresnelBoost: Float
) {
    /** Thin condensation / seepage film on tunnel floors and concrete margins. */
    DAMP_FILM(
        tintR = 0.032f,
        tintG = 0.052f,
        tintB = 0.058f,
        opacity = 0.42f,
        roughness = 0.09f,
        reflectance = 0.72f,
        rippleStrength = 0.028f,
        rippleFreq = 1.6f,
        fresnelBoost = 0.55f
    ),

    /** Ankle-deep flooded corridor water and drainage troughs. */
    SHALLOW_WATER(
        tintR = 0.024f,
        tintG = 0.048f,
        tintB = 0.054f,
        opacity = 0.72f,
        roughness = 0.06f,
        reflectance = 0.80f,
        rippleStrength = 0.065f,
        rippleFreq = 2.4f,
        fresnelBoost = 0.78f
    ),

    /** Still dark standing cisterns, basins, and flooded alcoves. */
    STANDING_WATER(
        tintR = 0.016f,
        tintG = 0.036f,
        tintB = 0.044f,
        opacity = 0.84f,
        roughness = 0.045f,
        reflectance = 0.86f,
        rippleStrength = 0.085f,
        rippleFreq = 1.9f,
        fresnelBoost = 0.90f
    ),

    /** Deep aquifer spillway, barge port, and flooded shaft sumps. */
    FLOODED_DEEP(
        tintR = 0.010f,
        tintG = 0.026f,
        tintB = 0.034f,
        opacity = 0.93f,
        roughness = 0.038f,
        reflectance = 0.92f,
        rippleStrength = 0.115f,
        rippleFreq = 2.8f,
        fresnelBoost = 1.00f
    )
}

data class ResolvedWaterShaderParams(
    val tintR: Float,
    val tintG: Float,
    val tintB: Float,
    val opacity: Float,
    val roughness: Float,
    val reflectance: Float,
    val rippleStrength: Float,
    val rippleFreq: Float,
    val fresnelBoost: Float,
    val useOpaqueFallback: Boolean
)

object WaterMaterialPolicy {
    /** Negative depth bias pulls water surfaces slightly ahead of coplanar concrete slabs. */
    const val POLYGON_OFFSET_FACTOR = -1.5f
    const val POLYGON_OFFSET_UNITS = -2.0f

    /** Minimum vertical clearance (meters) above underlying concrete floor top face (y = 0.00 m). */
    const val MIN_FLOOR_CLEARANCE_M = 0.012f

    /** Maximum allowed opacity on transparent underground water so floor edges remain legible. */
    const val MAX_TRANSPARENT_OPACITY = 0.95f

    /** Opaque fallback ignores alpha blending to protect frame time on LOW-tier mobile GPUs. */
    fun resolveParams(variant: WaterSurfaceVariant, presetName: String): ResolvedWaterShaderParams {
        val isLow = presetName.equals("LOW", ignoreCase = true)
        val isUltra = presetName.equals("ULTRA", ignoreCase = true)
        return if (isLow) {
            ResolvedWaterShaderParams(
                tintR = variant.tintR * 1.15f,
                tintG = variant.tintG * 1.15f,
                tintB = variant.tintB * 1.15f,
                opacity = 1.0f,
                roughness = (variant.roughness + 0.04f).coerceIn(0.04f, 0.25f),
                reflectance = 0.65f,
                rippleStrength = 0.0f,
                rippleFreq = variant.rippleFreq,
                fresnelBoost = 0.30f,
                useOpaqueFallback = true
            )
        } else {
            ResolvedWaterShaderParams(
                tintR = variant.tintR,
                tintG = variant.tintG,
                tintB = variant.tintB,
                opacity = variant.opacity.coerceIn(0.20f, MAX_TRANSPARENT_OPACITY),
                roughness = variant.roughness.coerceIn(0.025f, 0.18f),
                reflectance = variant.reflectance.coerceIn(0.55f, 0.96f),
                rippleStrength = if (isUltra) variant.rippleStrength * 1.15f else variant.rippleStrength,
                rippleFreq = variant.rippleFreq,
                fresnelBoost = if (isUltra) (variant.fresnelBoost * 1.08f).coerceAtMost(1.0f) else variant.fresnelBoost,
                useOpaqueFallback = false
            )
        }
    }
}
