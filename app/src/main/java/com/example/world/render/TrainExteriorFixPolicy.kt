package com.example.world.render

/**
 * Pure-Kotlin runtime override policy for `subway_car.glb` exterior materials
 * (`SubwayCar_External`, `SubwayCar_Back`, `SubwayCar_Door_Main`) plus the 2 dedicated
 * platform-fixture light slots aimed at the train's east side (kept active even on LOW).
 *
 * Verified GLB defaults causing near-black exterior rendering:
 * - `SubwayCar_External` (Object_8, 12,196 tris): mean baseColor (80,81,82), MR rough med=0.208, metal p90=1.0 (44.4% > 0.5)
 * - `SubwayCar_Back` (Object_3..5, 13,173 tris): mean baseColor (134,133,132), MR rough med=0.200, metal med=1.0 (88.6% > 0.5)
 * - `SubwayCar_Door_Main` (Object_6..7, 4,266 tris): mean baseColor (106,106,106), MR rough med=0.200, metal med=0.996 (74.5% > 0.5)
 *
 * Zero android.* or Filament imports so JVM tests verify every invariant directly.
 */
data class TrainExteriorMaterialOverride(
    val materialName: String,
    val targetMetallic: Float,
    val targetRoughness: Float,
    val baseColorLiftR: Float,
    val baseColorLiftG: Float,
    val baseColorLiftB: Float,
    val reflectance: Float
)

data class PlatformTrainLightSpec(
    val id: String,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val dirX: Float,
    val dirY: Float,
    val dirZ: Float,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensity: Float,
    val falloffM: Float,
    val innerConeRad: Float,
    val outerConeRad: Float
)

data class TrainExteriorFixSnapshot(
    val enabled: Boolean = true,
    val tunedMaterialCount: Int = 0,
    val platformLightsReserved: Int = TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size,
    val doorVisualMode: String = "GLB"
)

object TrainExteriorFixPolicy {
    val EXTERIOR_MATERIAL_OVERRIDES: List<TrainExteriorMaterialOverride> = listOf(
        TrainExteriorMaterialOverride(
            materialName = "SubwayCar_External",
            targetMetallic = 0.22f,
            targetRoughness = 0.78f,
            baseColorLiftR = 1.65f,
            baseColorLiftG = 1.68f,
            baseColorLiftB = 1.72f,
            reflectance = 0.35f
        ),
        TrainExteriorMaterialOverride(
            materialName = "SubwayCar_Back",
            targetMetallic = 0.25f,
            targetRoughness = 0.76f,
            baseColorLiftR = 1.28f,
            baseColorLiftG = 1.30f,
            baseColorLiftB = 1.33f,
            reflectance = 0.36f
        ),
        TrainExteriorMaterialOverride(
            materialName = "SubwayCar_Door_Main",
            targetMetallic = 0.25f,
            targetRoughness = 0.74f,
            baseColorLiftR = 1.42f,
            baseColorLiftG = 1.44f,
            baseColorLiftB = 1.48f,
            reflectance = 0.38f
        )
    )

    val TARGET_MATERIAL_NAMES: Set<String> = EXTERIOR_MATERIAL_OVERRIDES.map { it.materialName }.toSet()

    fun overrideForMaterial(name: String?): TrainExteriorMaterialOverride? =
        if (name == null) null else EXTERIOR_MATERIAL_OVERRIDES.firstOrNull { it.materialName == name }

    /**
     * Two dedicated platform-side fixture spot lights reserved OUTSIDE the dynamic light pool
     * so they stay active on ALL presets including QualityPreset.LOW (maxPooledLights = 6).
     */
    val PLATFORM_FIXTURE_LIGHTS: List<PlatformTrainLightSpec> = listOf(
        PlatformTrainLightSpec(
            id = "plat_train_fixture_n",
            worldX = -0.35, worldY = 3.85, worldZ = -9.5,
            dirX = -0.85f, dirY = -0.52f, dirZ = 0.0f,
            colorR = 0.86f, colorG = 0.94f, colorB = 0.93f,
            intensity = 2_400_000.0f,
            falloffM = 22.0f,
            innerConeRad = 0.55f,
            outerConeRad = 1.15f
        ),
        PlatformTrainLightSpec(
            id = "plat_train_fixture_s",
            worldX = -0.35, worldY = 3.85, worldZ = 9.5,
            dirX = -0.85f, dirY = -0.52f, dirZ = 0.0f,
            colorR = 0.86f, colorG = 0.94f, colorB = 0.93f,
            intensity = 2_400_000.0f,
            falloffM = 22.0f,
            innerConeRad = 0.55f,
            outerConeRad = 1.15f
        )
    )

    /** Packs linear metallic-roughness texture bytes in glTF order (R=AO 255, G=roughness, B=metallic, A=255). */
    fun packNeutralMrRgba(metallic: Float, roughness: Float): ByteArray {
        val g = (roughness.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
        val b = (metallic.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
        return byteArrayOf(0xFF.toByte(), g, b, 0xFF.toByte())
    }
}
