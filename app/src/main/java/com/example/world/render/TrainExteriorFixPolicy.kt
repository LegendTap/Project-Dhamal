package com.example.world.render

/**
 * Shared platform-fixture spotlight specs reserved OUTSIDE the dynamic light pool so they stay
 * active on ALL presets including QualityPreset.LOW (consumed directly by untouched LightingRig.kt).
 */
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
    val doorVisualMode: String = "R46_SPLIT"
)

object TrainExteriorFixPolicy {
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
}
