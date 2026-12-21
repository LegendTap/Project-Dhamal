package com.example.world.render

import com.example.graphics.WaterSurfaceVariant
import com.example.world.DistrictType
import com.example.world.infra.InfrastructureGraph

/**
 * Presentation-layer authoritative environment profile table covering ALL 6 regions and ALL 21 buses.
 * Pure Kotlin (zero android.*, Filament, or asset imports). Consumed uniformly by LightingRig,
 * MaterialFactory, and AudioEngine so visual mood, water feel, and acoustics never drift apart.
 */
enum class AcousticFamily {
    TILED_HUM,
    METALLIC_DRONE,
    DRIP_SLOSH,
    DEAD_AIR_VENT,
    CAVERN_STONE,
    TUBE_GRAVEL
}

data class RegionEnvironmentProfile(
    val regionId: String,
    val compatibleDistrict: DistrictType,
    val displayLabel: String,
    // Fog & atmosphere (linear RGB, restrained dark underground palette)
    val fogR: Float,
    val fogG: Float,
    val fogB: Float,
    val fogDensityScale: Float,
    // Directional ambient bounce
    val ambientR: Float,
    val ambientG: Float,
    val ambientB: Float,
    val ambientIntensity: Float,
    // Dominant fixture color temperature & intensity scale
    val fixtureR: Float,
    val fixtureG: Float,
    val fixtureB: Float,
    val fixtureIntensityScale: Float,
    // Subtle exposure/contrast/saturation grading deltas
    val exposureDelta: Float,
    val contrast: Float,
    val saturation: Float,
    // Material & water hints
    val waterVariant: WaterSurfaceVariant?,
    val wallTintR: Float,
    val wallTintG: Float,
    val wallTintB: Float,
    val floorPuddleCoverage: Float,
    val grimeAmount: Float,
    // Audio identity
    val acousticFamily: AcousticFamily,
    val reverbWetness: Float,
    val humGain: Float,
    val dripRateHz: Float
)

data class BusEnvironmentOverlay(
    val busId: String,
    val regionId: String,
    val accentR: Float,
    val accentG: Float,
    val accentB: Float,
    val intensityMultiplier: Float,
    val electricalHumMultiplier: Float
)

object EnvironmentProfileCatalog {

    val regions: List<RegionEnvironmentProfile> = listOf(
        RegionEnvironmentProfile(
            regionId = "CENTRAL_METRO_CORE",
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            displayLabel = "CENTRAL METRO CORE",
            fogR = 0.011f, fogG = 0.014f, fogB = 0.016f, fogDensityScale = 1.00f,
            ambientR = 0.66f, ambientG = 0.76f, ambientB = 0.80f, ambientIntensity = 26_000f,
            fixtureR = 0.78f, fixtureG = 0.94f, fixtureB = 0.89f, fixtureIntensityScale = 1.00f,
            exposureDelta = 0.00f, contrast = 1.06f, saturation = 0.88f,
            waterVariant = null,
            wallTintR = 0.30f, wallTintG = 0.31f, wallTintB = 0.29f,
            floorPuddleCoverage = 0.38f, grimeAmount = 0.55f,
            acousticFamily = AcousticFamily.TILED_HUM,
            reverbWetness = 0.36f, humGain = 0.62f, dripRateHz = 0.12f
        ),
        RegionEnvironmentProfile(
            regionId = "INDUSTRIAL_NETWORK",
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            displayLabel = "INDUSTRIAL NETWORK",
            fogR = 0.015f, fogG = 0.013f, fogB = 0.011f, fogDensityScale = 1.06f,
            ambientR = 0.76f, ambientG = 0.66f, ambientB = 0.52f, ambientIntensity = 22_000f,
            fixtureR = 0.94f, fixtureG = 0.78f, fixtureB = 0.56f, fixtureIntensityScale = 0.96f,
            exposureDelta = -0.02f, contrast = 1.08f, saturation = 0.84f,
            waterVariant = WaterSurfaceVariant.DAMP_FILM,
            wallTintR = 0.28f, wallTintG = 0.25f, wallTintB = 0.22f,
            floorPuddleCoverage = 0.24f, grimeAmount = 0.74f,
            acousticFamily = AcousticFamily.METALLIC_DRONE,
            reverbWetness = 0.44f, humGain = 0.88f, dripRateHz = 0.18f
        ),
        RegionEnvironmentProfile(
            regionId = "FLOODED_INFRASTRUCTURE",
            compatibleDistrict = DistrictType.FLOODED_MAINTENANCE,
            displayLabel = "FLOODED INFRASTRUCTURE",
            fogR = 0.008f, fogG = 0.016f, fogB = 0.019f, fogDensityScale = 1.10f,
            ambientR = 0.44f, ambientG = 0.68f, ambientB = 0.74f, ambientIntensity = 18_000f,
            fixtureR = 0.60f, fixtureG = 0.88f, fixtureB = 0.86f, fixtureIntensityScale = 0.88f,
            exposureDelta = -0.03f, contrast = 1.07f, saturation = 0.86f,
            waterVariant = WaterSurfaceVariant.SHALLOW_WATER,
            wallTintR = 0.19f, wallTintG = 0.25f, wallTintB = 0.26f,
            floorPuddleCoverage = 0.90f, grimeAmount = 0.90f,
            acousticFamily = AcousticFamily.DRIP_SLOSH,
            reverbWetness = 0.58f, humGain = 0.34f, dripRateHz = 1.45f
        ),
        RegionEnvironmentProfile(
            regionId = "DEEP_BUNKER",
            compatibleDistrict = DistrictType.DEEP_BUNKER,
            displayLabel = "DEEP BUNKER",
            fogR = 0.018f, fogG = 0.009f, fogB = 0.009f, fogDensityScale = 1.12f,
            ambientR = 0.74f, ambientG = 0.44f, ambientB = 0.38f, ambientIntensity = 16_500f,
            fixtureR = 0.95f, fixtureG = 0.54f, fixtureB = 0.34f, fixtureIntensityScale = 0.86f,
            exposureDelta = -0.04f, contrast = 1.11f, saturation = 0.82f,
            waterVariant = null,
            wallTintR = 0.18f, wallTintG = 0.17f, wallTintB = 0.17f,
            floorPuddleCoverage = 0.18f, grimeAmount = 0.72f,
            acousticFamily = AcousticFamily.DEAD_AIR_VENT,
            reverbWetness = 0.24f, humGain = 0.52f, dripRateHz = 0.04f
        ),
        RegionEnvironmentProfile(
            regionId = "BURIED_CITY",
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            displayLabel = "BURIED CITY",
            fogR = 0.012f, fogG = 0.013f, fogB = 0.015f, fogDensityScale = 1.04f,
            ambientR = 0.68f, ambientG = 0.70f, ambientB = 0.66f, ambientIntensity = 20_500f,
            fixtureR = 0.88f, fixtureG = 0.84f, fixtureB = 0.72f, fixtureIntensityScale = 0.92f,
            exposureDelta = 0.01f, contrast = 1.05f, saturation = 0.85f,
            waterVariant = WaterSurfaceVariant.DAMP_FILM,
            wallTintR = 0.29f, wallTintG = 0.28f, wallTintB = 0.25f,
            floorPuddleCoverage = 0.32f, grimeAmount = 0.64f,
            acousticFamily = AcousticFamily.CAVERN_STONE,
            reverbWetness = 0.66f, humGain = 0.28f, dripRateHz = 0.42f
        ),
        RegionEnvironmentProfile(
            regionId = "ABANDONED_METRO",
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            displayLabel = "ABANDONED METRO",
            fogR = 0.010f, fogG = 0.012f, fogB = 0.013f, fogDensityScale = 1.08f,
            ambientR = 0.54f, ambientG = 0.62f, ambientB = 0.60f, ambientIntensity = 18_500f,
            fixtureR = 0.68f, fixtureG = 0.82f, fixtureB = 0.76f, fixtureIntensityScale = 0.82f,
            exposureDelta = -0.05f, contrast = 1.09f, saturation = 0.78f,
            waterVariant = WaterSurfaceVariant.DAMP_FILM,
            wallTintR = 0.24f, wallTintG = 0.25f, wallTintB = 0.23f,
            floorPuddleCoverage = 0.48f, grimeAmount = 0.82f,
            acousticFamily = AcousticFamily.TUBE_GRAVEL,
            reverbWetness = 0.48f, humGain = 0.40f, dripRateHz = 0.55f
        )
    )

    private val regionById: Map<String, RegionEnvironmentProfile> =
        regions.associateBy { it.regionId }

    /**
     * Explicit overlays for all 21 authoritative InfrastructureGraph buses.
     */
    val busOverlays: List<BusEnvironmentOverlay> = listOf(
        // Core & Industrial (5)
        BusEnvironmentOverlay("BUS_HUB_CORE", "CENTRAL_METRO_CORE", 0.78f, 0.94f, 0.89f, 1.00f, 0.85f),
        BusEnvironmentOverlay("BUS_IND_GEN", "INDUSTRIAL_NETWORK", 0.98f, 0.78f, 0.48f, 1.06f, 1.25f),
        BusEnvironmentOverlay("BUS_IND_VENT", "INDUSTRIAL_NETWORK", 0.86f, 0.84f, 0.70f, 0.92f, 1.12f),
        BusEnvironmentOverlay("BUS_IND_WEST", "INDUSTRIAL_NETWORK", 0.92f, 0.74f, 0.52f, 0.95f, 1.08f),
        BusEnvironmentOverlay("BUS_IND_CARGO", "INDUSTRIAL_NETWORK", 0.88f, 0.76f, 0.58f, 0.90f, 0.98f),
        // Flooded Infrastructure (5)
        BusEnvironmentOverlay("BUS_FLOOD_NORTH", "FLOODED_INFRASTRUCTURE", 0.58f, 0.88f, 0.86f, 0.92f, 0.90f),
        BusEnvironmentOverlay("BUS_FLOOD_EAST", "FLOODED_INFRASTRUCTURE", 0.48f, 0.78f, 0.82f, 0.78f, 0.72f),
        BusEnvironmentOverlay("BUS_FLOOD_DAM", "FLOODED_INFRASTRUCTURE", 0.54f, 0.84f, 0.80f, 0.88f, 1.15f),
        BusEnvironmentOverlay("BUS_FLOOD_WEST", "FLOODED_INFRASTRUCTURE", 0.62f, 0.86f, 0.84f, 0.86f, 0.82f),
        BusEnvironmentOverlay("BUS_FLOOD_PORT", "FLOODED_INFRASTRUCTURE", 0.46f, 0.74f, 0.78f, 0.74f, 0.68f),
        // Deep Bunker & Spire (4)
        BusEnvironmentOverlay("BUS_SPIRE_SPINE", "DEEP_BUNKER", 0.92f, 0.62f, 0.42f, 0.94f, 1.05f),
        BusEnvironmentOverlay("BUS_BUNKER_MAIN", "DEEP_BUNKER", 0.95f, 0.52f, 0.34f, 0.88f, 0.95f),
        BusEnvironmentOverlay("BUS_BUNKER_LAB", "DEEP_BUNKER", 0.82f, 0.68f, 0.52f, 0.96f, 1.10f),
        BusEnvironmentOverlay("BUS_BUNKER_RIFT", "DEEP_BUNKER", 0.96f, 0.44f, 0.28f, 0.80f, 0.86f),
        // Abandoned Metro (4)
        BusEnvironmentOverlay("BUS_ABN_SOUTH", "ABANDONED_METRO", 0.70f, 0.82f, 0.76f, 0.82f, 0.74f),
        BusEnvironmentOverlay("BUS_ABN_CORE", "ABANDONED_METRO", 0.74f, 0.76f, 0.68f, 0.76f, 0.68f),
        BusEnvironmentOverlay("BUS_ABN_WEST", "ABANDONED_METRO", 0.68f, 0.80f, 0.74f, 0.84f, 0.78f),
        BusEnvironmentOverlay("BUS_ABN_DEEP", "ABANDONED_METRO", 0.58f, 0.70f, 0.68f, 0.70f, 0.62f),
        // Buried City (3)
        BusEnvironmentOverlay("BUS_CITY_CORE", "BURIED_CITY", 0.90f, 0.84f, 0.70f, 0.96f, 0.72f),
        BusEnvironmentOverlay("BUS_CITY_WEST", "BURIED_CITY", 0.86f, 0.80f, 0.66f, 0.88f, 0.66f),
        BusEnvironmentOverlay("BUS_CITY_EAST", "BURIED_CITY", 0.82f, 0.82f, 0.74f, 0.84f, 0.76f)
    )

    private val busById: Map<String, BusEnvironmentOverlay> =
        busOverlays.associateBy { it.busId }

    fun forRegion(regionId: String): RegionEnvironmentProfile =
        regionById[regionId] ?: regionById.getValue("CENTRAL_METRO_CORE")

    fun forDistrictFallback(district: DistrictType): RegionEnvironmentProfile = when (district) {
        DistrictType.ABANDONED_METRO -> forRegion("CENTRAL_METRO_CORE")
        DistrictType.FLOODED_MAINTENANCE -> forRegion("FLOODED_INFRASTRUCTURE")
        DistrictType.DEEP_BUNKER -> forRegion("DEEP_BUNKER")
    }

    fun forBus(busId: String): BusEnvironmentOverlay? = busById[busId]

    fun defaultBusForRegion(regionId: String): String = when (regionId) {
        "CENTRAL_METRO_CORE" -> "BUS_HUB_CORE"
        "INDUSTRIAL_NETWORK" -> "BUS_IND_GEN"
        "FLOODED_INFRASTRUCTURE" -> "BUS_FLOOD_NORTH"
        "DEEP_BUNKER" -> "BUS_BUNKER_MAIN"
        "BURIED_CITY" -> "BUS_CITY_CORE"
        "ABANDONED_METRO" -> "BUS_ABN_SOUTH"
        else -> "BUS_HUB_CORE"
    }

    fun allRequiredBusIdsCovered(): Boolean =
        InfrastructureGraph.REQUIRED_BUS_IDS.all { it in busById }
}
