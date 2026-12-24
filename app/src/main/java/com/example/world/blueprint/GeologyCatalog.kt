package com.example.world.blueprint

/**
 * Natural geology, hydrology, stability classes, and deterministic overlap resolution
 * matching docs/GEOLOGY_AND_DEPTH.md exactly (zero Android / Filament / float-trig imports).
 */
enum class Lithology(val id: String) {
    LIMESTONE_KARST("LIMESTONE_KARST"),
    DENSE_BASALT_GRANITE("DENSE_BASALT_GRANITE"),
    FRACTURED_SHALE("FRACTURED_SHALE"),
    MASSIVE_LIMESTONE("MASSIVE_LIMESTONE"),
    SANDSTONE_AQUIFER("SANDSTONE_AQUIFER"),
    ALLUVIAL_GRAVEL("ALLUVIAL_GRAVEL"),
    IRON_SHALE_ORE("IRON_SHALE_ORE"),
    CONTACT_FAULT_BRECCIA("CONTACT_FAULT_BRECCIA")
}

enum class RockStabilityClass(
    val id: String,
    val severityRank: Int,
    val liningThicknessCm: Int,
    val bracingSpacingM: Int,
    val liningProfile: String
) {
    CLASS_A_MONOLITH("CLASS_A_MONOLITH", 1, 20, 16, "SHOTCRETE_MONOLITH"),
    CLASS_B_COMPETENT("CLASS_B_COMPETENT", 2, 35, 12, "TILED_BRICK_VAULT"),
    CLASS_C_FRACTURED("CLASS_C_FRACTURED", 3, 60, 6, "RIBBED_GROUT_CONCRETE"),
    CLASS_D_UNSTABLE("CLASS_D_UNSTABLE", 4, 90, 3, "DOUBLE_IBEAM_STEEL_LAG")
}

data class GeologicalVolume(
    val geoId: String,
    val lithology: Lithology,
    val minDepthM: Int,
    val maxDepthM: Int,
    val waterTableQ16: Int,
    val faultStressQ16: Int,
    val stability: RockStabilityClass,
    val polygonChunks: List<Pair<Int, Int>>,
    val polygonQ16: List<PointQ16> = polygonChunks.map { (x, z) ->
        PointQ16(ChunkQ16.fromChunks(x), ChunkQ16.fromChunks(z))
    }
) {
    fun containsChunkAtDepth(cx: Int, cz: Int, depthM: Int): Boolean {
        if (depthM < minDepthM || depthM > maxDepthM) return false
        return FixedQ16.pointInPolygonQ16(
            ChunkQ16.fromChunkCenter(cx),
            ChunkQ16.fromChunkCenter(cz),
            polygonQ16
        )
    }
}

data class GeologySample(
    val primaryGeoId: String,
    val overlappingGeoIds: List<String>,
    val lithology: Lithology,
    val stability: RockStabilityClass,
    val waterTableQ16: Int,
    val faultStressQ16: Int,
    val hasStandingWater: Boolean,
    val seepageLevelQ16: Int,
    val liningProfile: String,
    val liningThicknessCm: Int,
    val bracingSpacingM: Int,
    val maxExcavationSpanM: Int,
    val isContactTransition: Boolean
)

object GeologyCatalog {
    const val FAULT_FRACTURE_THRESHOLD_Q16: Int = 42_000
    const val PRESSURIZED_WATER_THRESHOLD_Q16: Int = 32_768
    const val SEEPAGE_WATER_THRESHOLD_Q16: Int = 4_096
    const val LITHOSTATIC_PRESSURE_DEPTH_M: Int = 1_350

    val volumes: List<GeologicalVolume> = listOf(
        GeologicalVolume(
            geoId = "GEO_KARST_BASIN_NE",
            lithology = Lithology.LIMESTONE_KARST,
            minDepthM = 80,
            maxDepthM = 1150,
            waterTableQ16 = 49152,
            faultStressQ16 = 24000,
            stability = RockStabilityClass.CLASS_C_FRACTURED,
            polygonChunks = listOf(2 to -32, 32 to -32, 32 to -4, 20 to -4, 14 to -8, 4 to -10, 2 to -20)
        ),
        GeologicalVolume(
            geoId = "GEO_BASALT_BATHOLITH_SE",
            lithology = Lithology.DENSE_BASALT_GRANITE,
            minDepthM = 700,
            maxDepthM = 2100,
            waterTableQ16 = -16384,
            faultStressQ16 = 12000,
            stability = RockStabilityClass.CLASS_A_MONOLITH,
            polygonChunks = listOf(10 to -2, 32 to -2, 32 to 32, 12 to 32, 10 to 18, 8 to 8)
        ),
        GeologicalVolume(
            geoId = "GEO_SHALE_SHEAR_BELT",
            lithology = Lithology.FRACTURED_SHALE,
            minDepthM = 150,
            maxDepthM = 1050,
            waterTableQ16 = 8192,
            faultStressQ16 = 54000,
            stability = RockStabilityClass.CLASS_D_UNSTABLE,
            polygonChunks = listOf(-22 to -24, -14 to -24, -8 to -6, -4 to 14, -10 to 16, -16 to -2, -22 to -14)
        ),
        GeologicalVolume(
            geoId = "GEO_LIMESTONE_DOME_S",
            lithology = Lithology.MASSIVE_LIMESTONE,
            minDepthM = 40,
            maxDepthM = 920,
            waterTableQ16 = 12288,
            faultStressQ16 = 28000,
            stability = RockStabilityClass.CLASS_B_COMPETENT,
            polygonChunks = listOf(-16 to 4, 10 to 4, 12 to 28, 4 to 32, -14 to 32, -18 to 20)
        ),
        GeologicalVolume(
            geoId = "GEO_DEEP_AQUIFER_E",
            lithology = Lithology.SANDSTONE_AQUIFER,
            minDepthM = 420,
            maxDepthM = 1280,
            waterTableQ16 = 57344,
            faultStressQ16 = 31000,
            stability = RockStabilityClass.CLASS_C_FRACTURED,
            polygonChunks = listOf(0 to -26, 30 to -26, 30 to 4, 18 to 6, 10 to 2, 0 to -10)
        ),
        GeologicalVolume(
            geoId = "GEO_PALEORIVER_CHANNEL",
            lithology = Lithology.ALLUVIAL_GRAVEL,
            minDepthM = 220,
            maxDepthM = 840,
            waterTableQ16 = 40960,
            faultStressQ16 = 36000,
            stability = RockStabilityClass.CLASS_C_FRACTURED,
            polygonChunks = listOf(18 to -32, 24 to -32, 12 to -12, 2 to -6, -6 to -2, -10 to 4, -14 to 2, -4 to -8, 8 to -16)
        ),
        GeologicalVolume(
            geoId = "GEO_IRON_SHALE_NW",
            lithology = Lithology.IRON_SHALE_ORE,
            minDepthM = 60,
            maxDepthM = 780,
            waterTableQ16 = -4096,
            faultStressQ16 = 21000,
            stability = RockStabilityClass.CLASS_B_COMPETENT,
            polygonChunks = listOf(-32 to -32, 0 to -32, 0 to -12, -8 to -6, -24 to -6, -32 to -10)
        ),
        GeologicalVolume(
            geoId = "GEO_RIFT_FAULTLINE_S",
            lithology = Lithology.CONTACT_FAULT_BRECCIA,
            minDepthM = 520,
            maxDepthM = 1620,
            waterTableQ16 = 16384,
            faultStressQ16 = 59000,
            stability = RockStabilityClass.CLASS_D_UNSTABLE,
            polygonChunks = listOf(4 to 8, 14 to 8, 16 to 26, 12 to 32, 6 to 32, 6 to 20)
        )
    )

    private val byId: Map<String, GeologicalVolume> = LinkedHashMap<String, GeologicalVolume>().apply {
        for (v in volumes) put(v.geoId, v)
    }

    fun getById(geoId: String): GeologicalVolume? = byId[geoId]

    /**
     * Deterministic geological overlap resolution following docs/GEOLOGY_AND_DEPTH.md §2.1:
     * 1. Stability precedence: highest severityRank (CLASS_D_UNSTABLE overrides A/B/C), tie-break by geoId.
     * 2. Hydrology precedence: maximum waterTableQ16 across overlapping units.
     * 3. Fault stress: maximum faultStressQ16 across overlapping units.
     * 4. Lithostatic pressure floor: depth > 1,350 m caps open spans at 18 m unless CLASS_A_MONOLITH.
     */
    fun sampleGeology(cx: Int, cz: Int, depthM: Int): GeologySample {
        val hits = ArrayList<GeologicalVolume>(4)
        for (v in volumes) {
            if (v.containsChunkAtDepth(cx, cz, depthM)) hits.add(v)
        }
        if (hits.isEmpty()) {
            val defaultStability = if (depthM > LITHOSTATIC_PRESSURE_DEPTH_M) {
                RockStabilityClass.CLASS_A_MONOLITH
            } else {
                RockStabilityClass.CLASS_B_COMPETENT
            }
            return GeologySample(
                primaryGeoId = "HOST_BEDROCK",
                overlappingGeoIds = emptyList(),
                lithology = if (depthM > LITHOSTATIC_PRESSURE_DEPTH_M) Lithology.DENSE_BASALT_GRANITE else Lithology.MASSIVE_LIMESTONE,
                stability = defaultStability,
                waterTableQ16 = 0,
                faultStressQ16 = 16000,
                hasStandingWater = false,
                seepageLevelQ16 = 0,
                liningProfile = defaultStability.liningProfile,
                liningThicknessCm = defaultStability.liningThicknessCm,
                bracingSpacingM = defaultStability.bracingSpacingM,
                maxExcavationSpanM = if (depthM > LITHOSTATIC_PRESSURE_DEPTH_M) 18 else 36,
                isContactTransition = false
            )
        }

        // Deterministic sort: highest severity first, then highest fault stress, then lexicographical geoId
        hits.sortWith(
            compareByDescending<GeologicalVolume> { it.stability.severityRank }
                .thenByDescending { it.faultStressQ16 }
                .thenBy { it.geoId }
        )
        val governing = hits.first()
        val maxWater = hits.maxOf { it.waterTableQ16 }
        val maxFault = hits.maxOf { it.faultStressQ16 }
        val distinctLithologies = hits.map { it.lithology }.toSet().size
        val hasStandingWater = maxWater >= PRESSURIZED_WATER_THRESHOLD_Q16
        val seepage = when {
            maxWater >= PRESSURIZED_WATER_THRESHOLD_Q16 -> maxWater.coerceAtMost(65536)
            maxWater >= SEEPAGE_WATER_THRESHOLD_Q16 -> maxWater / 2
            else -> 0
        }
        val baseSpan = when (governing.stability) {
            RockStabilityClass.CLASS_D_UNSTABLE -> 14
            RockStabilityClass.CLASS_C_FRACTURED -> 28
            else -> 48
        }
        val maxSpan = if (depthM > LITHOSTATIC_PRESSURE_DEPTH_M && governing.stability != RockStabilityClass.CLASS_A_MONOLITH) {
            minOf(18, baseSpan)
        } else {
            baseSpan
        }

        return GeologySample(
            primaryGeoId = governing.geoId,
            overlappingGeoIds = hits.map { it.geoId },
            lithology = governing.lithology,
            stability = governing.stability,
            waterTableQ16 = maxWater,
            faultStressQ16 = maxFault,
            hasStandingWater = hasStandingWater,
            seepageLevelQ16 = seepage,
            liningProfile = governing.stability.liningProfile,
            liningThicknessCm = governing.stability.liningThicknessCm,
            bracingSpacingM = governing.stability.bracingSpacingM,
            maxExcavationSpanM = maxSpan,
            isContactTransition = distinctLithologies > 1
        )
    }
}
