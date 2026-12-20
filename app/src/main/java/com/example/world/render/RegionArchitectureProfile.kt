package com.example.world.render

import com.example.world.blueprint.EraTag
import com.example.world.blueprint.GeologySample
import com.example.world.blueprint.RegionCatalog
import com.example.world.blueprint.RockStabilityClass

/**
 * Pure-Kotlin architectural grammar for all 6 atlas regions and geology-driven lining adaptation.
 */
data class RegionArchitecture(
    val regionId: String,
    val corridorProfileId: String,
    val borderGateType: String,
    val eraStack: List<EraTag>,
    val primaryWallRole: MeshMaterialRole,
    val floorRole: MeshMaterialRole,
    val ribRole: MeshMaterialRole,
    val trimRole: MeshMaterialRole,
    val lightRole: MeshMaterialRole,
    val signageRole: MeshMaterialRole,
    val defaultWaterFilm: Boolean
)

data class GeologyAdaptation(
    val liningRole: MeshMaterialRole,
    val ribSpacingM: Float,
    val liningThicknessM: Float,
    val requiresSteelLagging: Boolean,
    val hasStandingWater: Boolean,
    val isContactCollar: Boolean
)

object RegionArchitectureProfile {

    val allProfiles: List<RegionArchitecture> = listOf(
        RegionArchitecture(
            regionId = "CENTRAL_METRO_CORE",
            corridorProfileId = "PROFILE_METRO_TILED_44X36",
            borderGateType = "BULKHEAD_COLLAR_STEEL",
            eraStack = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.TILE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.CONCRETE_WALL,
            trimRole = MeshMaterialRole.RAIL_METAL,
            lightRole = MeshMaterialRole.FLUORESCENT,
            signageRole = MeshMaterialRole.SIGNAGE_AMBER,
            defaultWaterFilm = false
        ),
        RegionArchitecture(
            regionId = "INDUSTRIAL_NETWORK",
            corridorProfileId = "PROFILE_IBEAM_TRUSS_52X48",
            borderGateType = "ROLLING_CARGO_SHUTTER",
            eraStack = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.CONCRETE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.RUSTED_METAL,
            trimRole = MeshMaterialRole.RAIL_METAL,
            lightRole = MeshMaterialRole.EMERGENCY_LIGHT,
            signageRole = MeshMaterialRole.SIGNAGE_AMBER,
            defaultWaterFilm = false
        ),
        RegionArchitecture(
            regionId = "FLOODED_INFRASTRUCTURE",
            corridorProfileId = "PROFILE_RIBBED_DRAIN_48X40",
            borderGateType = "FLOODGATE_SLUICE",
            eraStack = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.CONCRETE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.CONCRETE_WALL,
            trimRole = MeshMaterialRole.RUSTED_METAL,
            lightRole = MeshMaterialRole.EMERGENCY_LIGHT,
            signageRole = MeshMaterialRole.SIGNAGE_CYAN,
            defaultWaterFilm = true
        ),
        RegionArchitecture(
            regionId = "DEEP_BUNKER",
            corridorProfileId = "PROFILE_OCTAGON_MONOLITH_40X34",
            borderGateType = "PRESSURIZED_BLAST_AIRLOCK",
            eraStack = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.CONCRETE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.RAIL_METAL,
            trimRole = MeshMaterialRole.RUSTED_METAL,
            lightRole = MeshMaterialRole.FLUORESCENT,
            signageRole = MeshMaterialRole.SIGNAGE_CYAN,
            defaultWaterFilm = false
        ),
        RegionArchitecture(
            regionId = "BURIED_CITY",
            corridorProfileId = "PROFILE_STEPPED_CIVIC_60X56",
            borderGateType = "MASONRY_ARCH_CUT",
            eraStack = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.TILE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.CONCRETE_WALL,
            trimRole = MeshMaterialRole.RUSTED_METAL,
            lightRole = MeshMaterialRole.FLUORESCENT,
            signageRole = MeshMaterialRole.SIGNAGE_AMBER,
            defaultWaterFilm = false
        ),
        RegionArchitecture(
            regionId = "ABANDONED_METRO",
            corridorProfileId = "PROFILE_CRACKED_CUTCOVER_44X36",
            borderGateType = "BUCKLED_SHEAR_BULKHEAD",
            eraStack = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            primaryWallRole = MeshMaterialRole.TILE_WALL,
            floorRole = MeshMaterialRole.CONCRETE_FLOOR,
            ribRole = MeshMaterialRole.RUSTED_METAL,
            trimRole = MeshMaterialRole.CONCRETE_WALL,
            lightRole = MeshMaterialRole.EMERGENCY_LIGHT,
            signageRole = MeshMaterialRole.SIGNAGE_AMBER,
            defaultWaterFilm = false
        )
    )

    private val byRegionId: Map<String, RegionArchitecture> = allProfiles.associateBy { it.regionId }

    fun forRegion(regionId: String): RegionArchitecture =
        byRegionId[regionId] ?: byRegionId.getValue("CENTRAL_METRO_CORE")

    fun forChunk(cx: Int, cz: Int): RegionArchitecture =
        forRegion(RegionCatalog.regionForChunk(cx, cz).id)

    fun adaptToGeology(region: RegionArchitecture, geology: GeologySample): GeologyAdaptation {
        val steelLagging = geology.stability == RockStabilityClass.CLASS_D_UNSTABLE
        val liningRole = when (geology.stability) {
            RockStabilityClass.CLASS_D_UNSTABLE -> MeshMaterialRole.RUSTED_METAL
            RockStabilityClass.CLASS_C_FRACTURED -> MeshMaterialRole.CONCRETE_WALL
            RockStabilityClass.CLASS_B_COMPETENT -> region.primaryWallRole
            RockStabilityClass.CLASS_A_MONOLITH -> MeshMaterialRole.CONCRETE_WALL
        }
        return GeologyAdaptation(
            liningRole = liningRole,
            ribSpacingM = geology.bracingSpacingM.toFloat().coerceIn(3f, 16f),
            liningThicknessM = (geology.liningThicknessCm / 100f).coerceIn(0.20f, 0.90f),
            requiresSteelLagging = steelLagging,
            hasStandingWater = region.defaultWaterFilm || geology.hasStandingWater,
            isContactCollar = geology.isContactTransition
        )
    }
}
