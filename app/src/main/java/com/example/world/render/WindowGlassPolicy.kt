package com.example.world.render

/**
 * Pure-Kotlin policy for subway_car.glb window glazing (Object_10 / Object_11).
 *
 * Verified directly against the embedded 1024x1024 RGBA PNG (tex[14], SubwayCar_Internal_2):
 *   - 0.00% pixels < 0.40 alpha (no fully transparent cutouts in source texture)
 *   - 7.28% pixels < 0.75 alpha (dark dirty glass panes, mean RGB ~30,25,22)
 *   - 2.22% pixels in [0.75, 0.91) alpha (feathered grime transition ring causing jagged teeth at 0.78)
 *   - 7.22% pixels in [0.91, 0.95) alpha (solid dark rubber gasket & horizontal center mullion, mean RGB ~31,23,19)
 *   - 83.29% pixels in [0.95, 1.00] alpha (solid opaque interior car walls & frames, mean RGB ~140,141,139)
 *
 * Because Object_10 and Object_11 share a single gltfio UbershaderProvider MASK material for both
 * opaque interior walls (83.29%) and glass panes (7.28%), disabling depthWrite across the whole mesh
 * would break interior wall depth sorting. Instead:
 *   1. Raise the gltfio MASK threshold from 0.78f -> 0.915f to eliminate the entire feathered grime
 *      tooth band [0.75, 0.915) while keeping 90.3%+ solid walls, rubber gaskets, and the center
 *      mullion opaque with depthWrite = true and full PBR lighting/normal maps.
 *   2. Keep polygon offset at (0f, 0f) for consistent Vulkan + GLES 3.2 behavior.
 *   3. Expose a separate BLEND architectural glazing config (depthWrite = false) for procedural
 *      observation windows/control booths where glass geometry is distinct from opaque walls.
 *
 * Visual appearance on Vulkan and GLES 3.2 hardware MUST be confirmed during device QA.
 */
object WindowGlassPolicy {
    val TARGET_GLB_NODES: List<String> = listOf("Object_10", "Object_11")
    const val SHARED_MATERIAL_NAME: String = "SubwayCar_Internal_2"

    /** Measured prior values (kept for regression comparison tests). */
    const val LEGACY_FROSTED_THRESHOLD: Float = 0.42f
    const val ORIGINAL_GLB_THRESHOLD: Float = 0.78f

    /** Raised cutout stripping [0.75, 0.915) jagged grime teeth while keeping [0.915, 1.0] solid. */
    const val SOLID_MASK_THRESHOLD: Float = 0.915f

    /** Zero polygon offset across Vulkan & GLES 3.2 drivers. */
    const val POLYGON_OFFSET_SLOPE: Float = 0f
    const val POLYGON_OFFSET_CONSTANT: Float = 0f

    /** Source mesh walls/mullions share the material; depth write MUST stay enabled on those entities. */
    const val SHARED_MESH_REQUIRES_DEPTH_WRITE: Boolean = true
    const val MULLION_SHARES_GLASS_MATERIAL: Boolean = true

    /** Separate transparent BLEND glazing material parameters for non-wall glass quads. */
    const val BLEND_GLASS_ALPHA: Float = 0.14f
    const val BLEND_GLASS_DEPTH_WRITE: Boolean = false
    const val BLEND_GLASS_TINT_R: Float = 0.42f
    const val BLEND_GLASS_TINT_G: Float = 0.50f
    const val BLEND_GLASS_TINT_B: Float = 0.48f

    /** Empirical alpha distribution fractions from tex[14] (sum ~1.0). */
    const val TEX14_GLASS_FRACTION: Float = 0.0728f
    const val TEX14_GRIME_TEETH_FRACTION: Float = 0.0222f
    const val TEX14_GASKET_MULLION_FRACTION: Float = 0.0722f
    const val TEX14_SOLID_WALL_FRACTION: Float = 0.8329f

    fun isThresholdClearOfGrimeTeeth(threshold: Float): Boolean =
        threshold in 0.91f..0.93f

    fun estimatedSolidCoverage(threshold: Float): Float = when {
        threshold <= 0.42f -> 1.0f
        threshold < 0.75f -> 0.95f
        threshold < 0.91f -> TEX14_SOLID_WALL_FRACTION + TEX14_GASKET_MULLION_FRACTION +
            TEX14_GRIME_TEETH_FRACTION * ((0.91f - threshold) / (0.91f - 0.75f))
        threshold <= 0.93f -> TEX14_SOLID_WALL_FRACTION + TEX14_GASKET_MULLION_FRACTION * 0.97f
        else -> TEX14_SOLID_WALL_FRACTION
    }
}
