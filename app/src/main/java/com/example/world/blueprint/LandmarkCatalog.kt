package com.example.world.blueprint

/**
 * Authoritative 21-landmark registry (9 TIER_1_HERO + 12 TIER_2_MAJOR)
 * matching docs/LANDMARK_REGISTRY.md exactly.
 * Pure Kotlin, zero Android / Filament / float-trig imports.
 */
enum class LandmarkTier(val id: String) {
    TIER_1_HERO("TIER_1_HERO"),
    TIER_2_MAJOR("TIER_2_MAJOR")
}

data class LandmarkFootprint(
    val id: String,
    val tier: LandmarkTier,
    val regionId: String,
    val borderLandmark: Boolean,
    val minCx: Int,
    val maxCx: Int,
    val minCz: Int,
    val maxCz: Int,
    val minWorldX: Double,
    val maxWorldX: Double,
    val minWorldZ: Double,
    val maxWorldZ: Double,
    val minDepthM: Int,
    val maxDepthM: Int,
    val renderTiers: List<RenderTier>,
    val powerBus: String,
    val eras: List<EraTag>,
    val silhouetteTag: String,
    val isDockableHub: Boolean,
    val portalSlots: Int
) {
    val widthM: Double get() = maxWorldX - minWorldX
    val lengthM: Double get() = maxWorldZ - minWorldZ

    fun containsChunk(cx: Int, cz: Int): Boolean =
        cx in minCx..maxCx && cz in minCz..maxCz

    fun overlapsHorizontally(other: LandmarkFootprint): Boolean =
        minWorldX < other.maxWorldX &&
            maxWorldX > other.minWorldX &&
            minWorldZ < other.maxWorldZ &&
            maxWorldZ > other.minWorldZ

    fun overlapsDepth(other: LandmarkFootprint): Boolean =
        minDepthM < other.maxDepthM && maxDepthM > other.minDepthM

    /**
     * Exact AABB edge-to-edge squared distance in Q16 millimeters-squared (integer only, no sqrt/hypot).
     * Returns 0L when overlapping or touching.
     */
    fun edgeDistanceSqMm(other: LandmarkFootprint): Long {
        val ax0 = Math.round(minWorldX * 1000.0)
        val ax1 = Math.round(maxWorldX * 1000.0)
        val az0 = Math.round(minWorldZ * 1000.0)
        val az1 = Math.round(maxWorldZ * 1000.0)
        val bx0 = Math.round(other.minWorldX * 1000.0)
        val bx1 = Math.round(other.maxWorldX * 1000.0)
        val bz0 = Math.round(other.minWorldZ * 1000.0)
        val bz1 = Math.round(other.maxWorldZ * 1000.0)
        val dx = maxOf(0L, maxOf(ax0 - bx1, bx0 - ax1))
        val dz = maxOf(0L, maxOf(az0 - bz1, bz0 - az1))
        return Math.addExact(Math.multiplyExact(dx, dx), Math.multiplyExact(dz, dz))
    }

    /**
     * Integer AABB edge-to-edge clearance in meters (via integer square root on mm^2).
     */
    fun edgeDistanceMeters(other: LandmarkFootprint): Double =
        isqrtLong(edgeDistanceSqMm(other)).toDouble() / 1000.0
}

internal fun isqrtLong(value: Long): Long {
    require(value >= 0L) { "Cannot take integer sqrt of negative value: $value" }
    if (value < 2L) return value
    var x = value
    var y = (x + 1L) ushr 1
    while (y < x) {
        x = y
        y = (x + value / x) ushr 1
    }
    return x
}

object LandmarkCatalog {
    val landmarks: List<LandmarkFootprint> = listOf(
        // --- 9 TIER_1_HERO ---
        LandmarkFootprint(
            id = "CENTRAL_METRO_STATION",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "CENTRAL_METRO_CORE",
            borderLandmark = false,
            minCx = -1, maxCx = 0, minCz = -1, maxCz = 1,
            minWorldX = -12.5, maxWorldX = 42.5, minWorldZ = -76.0, maxWorldZ = 76.0,
            minDepthM = 180, maxDepthM = 210,
            renderTiers = listOf(RenderTier.T1),
            powerBus = "BUS_HUB_CORE",
            eras = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "CONCOURSE_10_PILLAR_ISLANDS",
            isDockableHub = true,
            portalSlots = 4
        ),
        LandmarkFootprint(
            id = "GRAND_INDUSTRIAL_HALL",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "INDUSTRIAL_NETWORK",
            borderLandmark = false,
            minCx = -22, maxCx = -20, minCz = -22, maxCz = -21,
            minWorldX = -1365.5, maxWorldX = -1173.5, minWorldZ = -1448.0, maxWorldZ = -1320.0,
            minDepthM = 210, maxDepthM = 520,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_IND_WEST",
            eras = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "TWIN_CRANE_GANTRY_VAULT",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "FREIGHT_CATHEDRAL",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "INDUSTRIAL_NETWORK",
            borderLandmark = false,
            minCx = -13, maxCx = -11, minCz = -14, maxCz = -14,
            minWorldX = -789.5, maxWorldX = -597.5, minWorldZ = -936.0, maxWorldZ = -872.0,
            minDepthM = 190, maxDepthM = 250,
            renderTiers = listOf(RenderTier.T1),
            powerBus = "BUS_IND_CARGO",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "SIGNAL_BRIDGE_CLASSIFICATION_YARD",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "RESERVOIR_COMPLEX",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "FLOODED_INFRASTRUCTURE",
            borderLandmark = false,
            minCx = 15, maxCx = 16, minCz = -23, maxCz = -21,
            minWorldX = 1002.5, maxWorldX = 1130.5, minWorldZ = -1512.0, maxWorldZ = -1320.0,
            minDepthM = 320, maxDepthM = 780,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_FLOOD_NORTH",
            eras = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "OCTAGON_CISTERN_PUMP_TOWER",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "DROWNED_INTERCHANGE",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "FLOODED_INFRASTRUCTURE",
            borderLandmark = false,
            minCx = 4, maxCx = 5, minCz = -10, maxCz = -9,
            minWorldX = 298.5, maxWorldX = 426.5, minWorldZ = -680.0, maxWorldZ = -552.0,
            minDepthM = 240, maxDepthM = 580,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_FLOOD_WEST",
            eras = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "FLOODED_CROSS_PLATFORM_CATWALKS",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "TRANSIT_SPIRE",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "DEEP_BUNKER",
            borderLandmark = true,
            minCx = 15, maxCx = 16, minCz = -1, maxCz = 0,
            minWorldX = 1002.5, maxWorldX = 1130.5, minWorldZ = -104.0, maxWorldZ = 24.0,
            minDepthM = 200, maxDepthM = 1950,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2, RenderTier.T3, RenderTier.T4),
            powerBus = "BUS_SPIRE_SPINE",
            eras = listOf(EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "HELICAL_MEGASHAFT_HOIST",
            isDockableHub = false,
            portalSlots = 4
        ),
        LandmarkFootprint(
            id = "BUNKER_CORE",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "DEEP_BUNKER",
            borderLandmark = false,
            minCx = 21, maxCx = 23, minCz = 12, maxCz = 14,
            minWorldX = 1386.5, maxWorldX = 1578.5, minWorldZ = 728.0, maxWorldZ = 920.0,
            minDepthM = 1350, maxDepthM = 1980,
            renderTiers = listOf(RenderTier.T3, RenderTier.T4),
            powerBus = "BUS_BUNKER_MAIN",
            eras = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_4_BUNKER_SETTLEMENT),
            silhouetteTag = "TRIPLE_OCTAGON_BLAST_RINGS",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "FAULTLINE_CAVERN",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "DEEP_BUNKER",
            borderLandmark = true,
            minCx = 12, maxCx = 13, minCz = 15, maxCz = 16,
            minWorldX = 810.5, maxWorldX = 938.5, minWorldZ = 920.0, maxWorldZ = 1048.0,
            minDepthM = 780, maxDepthM = 1420,
            renderTiers = listOf(RenderTier.T2, RenderTier.T3),
            powerBus = "BUS_BUNKER_RIFT",
            eras = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "CANTILEVER_RIFT_RELAY",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "UNDERGROUND_CITADEL",
            tier = LandmarkTier.TIER_1_HERO,
            regionId = "BURIED_CITY",
            borderLandmark = false,
            minCx = -6, maxCx = -4, minCz = 18, maxCz = 20,
            minWorldX = -341.5, maxWorldX = -149.5, minWorldZ = 1112.0, maxWorldZ = 1304.0,
            minDepthM = 260, maxDepthM = 760,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_CITY_CORE",
            eras = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_4_BUNKER_SETTLEMENT),
            silhouetteTag = "SUNKEN_LIMESTONE_DOME_PLAZA",
            isDockableHub = false,
            portalSlots = 4
        ),
        // --- 12 TIER_2_MAJOR ---
        LandmarkFootprint(
            id = "TURBINE_POWER_COMPLEX",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "INDUSTRIAL_NETWORK",
            borderLandmark = false,
            minCx = -28, maxCx = -27, minCz = -28, maxCz = -27,
            minWorldX = -1749.5, maxWorldX = -1621.5, minWorldZ = -1832.0, maxWorldZ = -1704.0,
            minDepthM = 260, maxDepthM = 610,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_IND_GEN",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "VERTICAL_STATOR_DRUMS",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "VENT_MEGA_CHIMNEY",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "INDUSTRIAL_NETWORK",
            borderLandmark = false,
            minCx = -4, maxCx = -4, minCz = -27, maxCz = -27,
            minWorldX = -213.5, maxWorldX = -149.5, minWorldZ = -1768.0, maxWorldZ = -1704.0,
            minDepthM = 30, maxDepthM = 1180,
            renderTiers = listOf(RenderTier.T0, RenderTier.T1, RenderTier.T2, RenderTier.T3),
            powerBus = "BUS_IND_VENT",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_4_BUNKER_SETTLEMENT),
            silhouetteTag = "UPDRAFT_STACK_SPIRAL_STAIRS",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "WEST_RAIL_MARSHALLING_YARD",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "ABANDONED_METRO",
            borderLandmark = false,
            minCx = -28, maxCx = -26, minCz = 2, maxCz = 2,
            minWorldX = -1749.5, maxWorldX = -1557.5, minWorldZ = 88.0, maxWorldZ = 152.0,
            minDepthM = 220, maxDepthM = 290,
            renderTiers = listOf(RenderTier.T1),
            powerBus = "BUS_ABN_WEST",
            eras = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "MULTI_TRACK_FLATCAR_YARD",
            isDockableHub = false,
            portalSlots = 3
        ),
        LandmarkFootprint(
            id = "COLLAPSED_TRI_JUNCTION",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "ABANDONED_METRO",
            borderLandmark = false,
            minCx = -12, maxCx = -11, minCz = -1, maxCz = 0,
            minWorldX = -725.5, maxWorldX = -597.5, minWorldZ = -104.0, maxWorldZ = 24.0,
            minDepthM = 230, maxDepthM = 540,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_ABN_CORE",
            eras = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "BUCKLED_SHEAR_TRI_LEVEL",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "SUB_PLATFORM_DEPOT",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "ABANDONED_METRO",
            borderLandmark = false,
            minCx = -19, maxCx = -18, minCz = 10, maxCz = 10,
            minWorldX = -1173.5, maxWorldX = -1045.5, minWorldZ = 600.0, maxWorldZ = 664.0,
            minDepthM = 280, maxDepthM = 460,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_ABN_SOUTH",
            eras = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "DEEP_BOGIE_INSPECTION_PIT",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "ACOUSTIC_LISTENING_GALLERY",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "ABANDONED_METRO",
            borderLandmark = false,
            minCx = -27, maxCx = -27, minCz = 22, maxCz = 23,
            minWorldX = -1685.5, maxWorldX = -1621.5, minWorldZ = 1368.0, maxWorldZ = 1496.0,
            minDepthM = 980, maxDepthM = 1360,
            renderTiers = listOf(RenderTier.T2, RenderTier.T3),
            powerBus = "BUS_ABN_DEEP",
            eras = listOf(EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "PARABOLIC_SEISMIC_CHAMBER",
            isDockableHub = false,
            portalSlots = 1
        ),
        LandmarkFootprint(
            id = "AQUIFER_DAM_SPILLWAY",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "FLOODED_INFRASTRUCTURE",
            borderLandmark = false,
            minCx = 24, maxCx = 25, minCz = -26, maxCz = -26,
            minWorldX = 1578.5, maxWorldX = 1706.5, minWorldZ = -1704.0, maxWorldZ = -1640.0,
            minDepthM = 490, maxDepthM = 860,
            renderTiers = listOf(RenderTier.T2),
            powerBus = "BUS_FLOOD_DAM",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "ARCH_DAM_WEIR_GANTRY",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "SUNKEN_WATER_CONTROL",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "FLOODED_INFRASTRUCTURE",
            borderLandmark = false,
            minCx = 23, maxCx = 24, minCz = -14, maxCz = -14,
            minWorldX = 1514.5, maxWorldX = 1642.5, minWorldZ = -936.0, maxWorldZ = -872.0,
            minDepthM = 360, maxDepthM = 720,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_FLOOD_EAST",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "SIPHON_MANIFOLD_LOCK_STATION",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "SUBMERGED_FREIGHT_PORT",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "FLOODED_INFRASTRUCTURE",
            borderLandmark = false,
            minCx = 19, maxCx = 20, minCz = -10, maxCz = -9,
            minWorldX = 1258.5, maxWorldX = 1386.5, minWorldZ = -680.0, maxWorldZ = -552.0,
            minDepthM = 510, maxDepthM = 820,
            renderTiers = listOf(RenderTier.T2),
            powerBus = "BUS_FLOOD_PORT",
            eras = listOf(EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "TILTED_BARGE_CRANE_DOCK",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "DEEP_CONTAINMENT_LAB",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "DEEP_BUNKER",
            borderLandmark = false,
            minCx = 24, maxCx = 25, minCz = 24, maxCz = 25,
            minWorldX = 1578.5, maxWorldX = 1706.5, minWorldZ = 1496.0, maxWorldZ = 1624.0,
            minDepthM = 1320, maxDepthM = 1860,
            renderTiers = listOf(RenderTier.T3, RenderTier.T4),
            powerBus = "BUS_BUNKER_LAB",
            eras = listOf(EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "AIRLOCK_OBSERVATION_WING",
            isDockableHub = false,
            portalSlots = 1
        ),
        LandmarkFootprint(
            id = "BURIED_CIVIC_ARCHIVE",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "BURIED_CITY",
            borderLandmark = false,
            minCx = -12, maxCx = -11, minCz = 24, maxCz = 25,
            minWorldX = -725.5, maxWorldX = -597.5, minWorldZ = 1496.0, maxWorldZ = 1624.0,
            minDepthM = 290, maxDepthM = 640,
            renderTiers = listOf(RenderTier.T1, RenderTier.T2),
            powerBus = "BUS_CITY_WEST",
            eras = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "TIERED_RECORDS_OSSUARY",
            isDockableHub = false,
            portalSlots = 2
        ),
        LandmarkFootprint(
            id = "KARST_CATHEDRAL_CHAMBER",
            tier = LandmarkTier.TIER_2_MAJOR,
            regionId = "BURIED_CITY",
            borderLandmark = false,
            minCx = 3, maxCx = 4, minCz = 24, maxCz = 25,
            minWorldX = 234.5, maxWorldX = 362.5, minWorldZ = 1496.0, maxWorldZ = 1624.0,
            minDepthM = 480, maxDepthM = 890,
            renderTiers = listOf(RenderTier.T2),
            powerBus = "BUS_CITY_EAST",
            eras = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            silhouetteTag = "STALACTITE_SURVEY_BRIDGE",
            isDockableHub = false,
            portalSlots = 1
        )
    )

    private val byId: Map<String, LandmarkFootprint> = LinkedHashMap<String, LandmarkFootprint>().apply {
        for (lm in landmarks) put(lm.id, lm)
    }

    fun getById(id: String): LandmarkFootprint? = byId[id]

    fun landmarkAt(tier: RenderTier, cx: Int, cz: Int): LandmarkFootprint? =
        landmarks.firstOrNull { tier in it.renderTiers && it.containsChunk(cx, cz) }

    fun indexOneBased(id: String): Int =
        landmarks.indexOfFirst { it.id == id }.let { if (it < 0) 0 else it + 1 }

    fun byIndexOneBased(index: Int): LandmarkFootprint? =
        if (index in 1..landmarks.size) landmarks[index - 1] else null
}
