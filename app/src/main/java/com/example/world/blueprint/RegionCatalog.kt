package com.example.world.blueprint

import com.example.world.DistrictType

/**
 * Six construction eras matching docs/WORLD_HISTORY.md exactly.
 */
enum class EraTag(val id: String, val yearBand: String) {
    ERA_0_PREHISTORY("ERA_0_PREHISTORY", "Pre-1890"),
    ERA_1_MINING_SURVEY("ERA_1_MINING_SURVEY", "1890-1924"),
    ERA_2_METRO_CIVIC("ERA_2_METRO_CIVIC", "1925-1958"),
    ERA_3_INDUSTRIAL_WORKS("ERA_3_INDUSTRIAL_WORKS", "1959-1981"),
    ERA_4_BUNKER_SETTLEMENT("ERA_4_BUNKER_SETTLEMENT", "1982-2004"),
    ERA_5_FRACTURE_ABANDON("ERA_5_FRACTURE_ABANDON", "2005-Present")
}

enum class SubMoodBiome(val id: String) {
    HUB_CONCOURSE("HUB_CONCOURSE"),
    INDUSTRIAL_FOUNDRY("INDUSTRIAL_FOUNDRY"),
    FLOODED_CISTERN("FLOODED_CISTERN"),
    MONOLITH_BUNKER("MONOLITH_BUNKER"),
    LIMESTONE_CITADEL("LIMESTONE_CITADEL"),
    SHEAR_CUT_COVER("SHEAR_CUT_COVER")
}

data class RegionDefinition(
    val id: String,
    val expectedChunks: Int,
    val districts: List<String>,
    val minDepthM: Int,
    val maxDepthM: Int,
    val polygonChunks: List<Pair<Int, Int>>,
    val eraStack: List<EraTag>,
    val compatibleDistrict: DistrictType,
    val subMood: SubMoodBiome,
    val corridorProfileId: String,
    val acousticProfileId: String,
    val borderGateType: String,
    val polygonQ16: List<PointQ16> = polygonChunks.map { (x, z) ->
        PointQ16(ChunkQ16.fromChunks(x), ChunkQ16.fromChunks(z))
    }
) {
    fun containsChunk(cx: Int, cz: Int): Boolean =
        FixedQ16.pointInPolygonQ16(
            ChunkQ16.fromChunkCenter(cx),
            ChunkQ16.fromChunkCenter(cz),
            polygonQ16
        )
}

/**
 * Authoritative 6-region partition tiling all 64x64 = 4,096 chunks with 0 gaps and 0 overlaps.
 * Coordinates match docs/MASTER_GEOGRAPHICAL_ATLAS.md byte-for-byte.
 */
object RegionCatalog {
    const val TOTAL_CHUNKS = 4096

    val regions: List<RegionDefinition> = listOf(
        RegionDefinition(
            id = "CENTRAL_METRO_CORE",
            expectedChunks = 6,
            districts = listOf("DIST_HUB_CONCOURSE", "DIST_HUB_TRACK_CAVE", "DIST_HUB_NORTH_ANNEX"),
            minDepthM = 150,
            maxDepthM = 260,
            polygonChunks = listOf(-1 to -1, 1 to -1, 1 to 2, -1 to 2),
            eraStack = listOf(EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            subMood = SubMoodBiome.HUB_CONCOURSE,
            corridorProfileId = "PROFILE_METRO_TILED_44X36",
            acousticProfileId = "ACOUSTIC_TILED_HUM",
            borderGateType = "BULKHEAD_COLLAR_STEEL"
        ),
        RegionDefinition(
            id = "INDUSTRIAL_NETWORK",
            expectedChunks = 895,
            districts = listOf("DIST_IND_FOUNDRY", "DIST_IND_POWER_RIDGE", "DIST_IND_FREIGHT_SPINE", "DIST_IND_VENT_SHAFT"),
            minDepthM = 30,
            maxDepthM = 1180,
            polygonChunks = listOf(
                -32 to -32, 2 to -32, 2 to -26, 4 to -26, 4 to -19, 0 to -19,
                0 to -12, 3 to -12, 3 to -6, 1 to -6, 1 to -1, -1 to -1,
                -1 to -3, -7 to -3, -7 to -8, -13 to -8, -13 to -5, -20 to -5,
                -20 to -9, -26 to -9, -26 to -6, -32 to -6
            ),
            eraStack = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_3_INDUSTRIAL_WORKS, EraTag.ERA_5_FRACTURE_ABANDON),
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            subMood = SubMoodBiome.INDUSTRIAL_FOUNDRY,
            corridorProfileId = "PROFILE_IBEAM_TRUSS_52X48",
            acousticProfileId = "ACOUSTIC_METALLIC_DRONE",
            borderGateType = "ROLLING_CARGO_SHUTTER"
        ),
        RegionDefinition(
            id = "FLOODED_INFRASTRUCTURE",
            expectedChunks = 865,
            districts = listOf("DIST_FLOOD_RESERVOIR", "DIST_FLOOD_DROWNED_LINE", "DIST_FLOOD_DAM_WEIR", "DIST_FLOOD_BARGE_PORT"),
            minDepthM = 220,
            maxDepthM = 920,
            polygonChunks = listOf(
                1 to -1, 1 to -6, 3 to -6, 3 to -12, 0 to -12, 0 to -19,
                4 to -19, 4 to -26, 2 to -26, 2 to -32, 32 to -32, 32 to -1,
                28 to -1, 28 to -3, 23 to -3, 23 to -6, 17 to -6, 17 to -2,
                11 to -2, 11 to -4, 5 to -4, 5 to -1
            ),
            eraStack = listOf(
                EraTag.ERA_0_PREHISTORY,
                EraTag.ERA_2_METRO_CIVIC,
                EraTag.ERA_3_INDUSTRIAL_WORKS,
                EraTag.ERA_5_FRACTURE_ABANDON
            ),
            compatibleDistrict = DistrictType.FLOODED_MAINTENANCE,
            subMood = SubMoodBiome.FLOODED_CISTERN,
            corridorProfileId = "PROFILE_RIBBED_DRAIN_48X40",
            acousticProfileId = "ACOUSTIC_DRIP_SLOSH",
            borderGateType = "FLOODGATE_SLUICE"
        ),
        RegionDefinition(
            id = "DEEP_BUNKER",
            expectedChunks = 790,
            districts = listOf("DIST_BNK_EAST_ENTRY", "DIST_BNK_BLAST_RING", "DIST_BNK_MONOLITH_CORE", "DIST_BNK_CONTAINMENT"),
            minDepthM = 200,
            maxDepthM = 2000,
            polygonChunks = listOf(
                1 to -1, 5 to -1, 5 to -4, 11 to -4, 11 to -2, 17 to -2,
                17 to -6, 23 to -6, 23 to -3, 28 to -3, 28 to -1, 32 to -1,
                32 to 32, 14 to 32, 14 to 25, 11 to 25, 11 to 19, 13 to 19,
                13 to 13, 10 to 13, 10 to 7, 5 to 7, 5 to 2, 1 to 2
            ),
            eraStack = listOf(EraTag.ERA_0_PREHISTORY, EraTag.ERA_4_BUNKER_SETTLEMENT, EraTag.ERA_5_FRACTURE_ABANDON),
            compatibleDistrict = DistrictType.DEEP_BUNKER,
            subMood = SubMoodBiome.MONOLITH_BUNKER,
            corridorProfileId = "PROFILE_OCTAGON_MONOLITH_40X34",
            acousticProfileId = "ACOUSTIC_DEAD_AIR_VENT",
            borderGateType = "PRESSURIZED_BLAST_AIRLOCK"
        ),
        RegionDefinition(
            id = "BURIED_CITY",
            expectedChunks = 770,
            districts = listOf("DIST_CITY_CIVIC_DOME", "DIST_CITY_ARCHIVE_ROW", "DIST_CITY_KARST_RIM", "DIST_CITY_SOUTH_LOCK"),
            minDepthM = 180,
            maxDepthM = 920,
            polygonChunks = listOf(
                1 to 2, 5 to 2, 5 to 7, 10 to 7, 10 to 13, 13 to 13,
                13 to 19, 11 to 19, 11 to 25, 14 to 25, 14 to 32, -17 to 32,
                -17 to 24, -19 to 24, -19 to 17, -15 to 17, -15 to 11, -12 to 11,
                -12 to 6, -6 to 6, -6 to 2, -1 to 2
            ),
            eraStack = listOf(
                EraTag.ERA_0_PREHISTORY,
                EraTag.ERA_2_METRO_CIVIC,
                EraTag.ERA_4_BUNKER_SETTLEMENT,
                EraTag.ERA_5_FRACTURE_ABANDON
            ),
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            subMood = SubMoodBiome.LIMESTONE_CITADEL,
            corridorProfileId = "PROFILE_STEPPED_CIVIC_60X56",
            acousticProfileId = "ACOUSTIC_CAVERN_STONE",
            borderGateType = "MASONRY_ARCH_CUT"
        ),
        RegionDefinition(
            id = "ABANDONED_METRO",
            expectedChunks = 770,
            districts = listOf("DIST_ABN_OLD_CUTCOVER", "DIST_ABN_SHEAR_FAULT", "DIST_ABN_MARSHALL_YARD", "DIST_ABN_DEEP_ACOUSTIC"),
            minDepthM = 200,
            maxDepthM = 1360,
            polygonChunks = listOf(
                -32 to -6, -26 to -6, -26 to -9, -20 to -9, -20 to -5, -13 to -5,
                -13 to -8, -7 to -8, -7 to -3, -1 to -3, -1 to -1, -1 to 2,
                -6 to 2, -6 to 6, -12 to 6, -12 to 11, -15 to 11, -15 to 17,
                -19 to 17, -19 to 24, -17 to 24, -17 to 32, -32 to 32
            ),
            eraStack = listOf(EraTag.ERA_1_MINING_SURVEY, EraTag.ERA_2_METRO_CIVIC, EraTag.ERA_5_FRACTURE_ABANDON),
            compatibleDistrict = DistrictType.ABANDONED_METRO,
            subMood = SubMoodBiome.SHEAR_CUT_COVER,
            corridorProfileId = "PROFILE_CRACKED_CUTCOVER_44X36",
            acousticProfileId = "ACOUSTIC_TUBE_GRAVEL",
            borderGateType = "BUCKLED_SHEAR_BULKHEAD"
        )
    )

    private val byId: Map<String, RegionDefinition> = LinkedHashMap<String, RegionDefinition>().apply {
        for (r in regions) put(r.id, r)
    }

    // Precomputed 64x64 lookup table indexed by (cz - CZ_MIN) * 64 + (cx - CX_MIN) for O(1) runtime queries.
    private val regionTable: Array<RegionDefinition> = Array(TOTAL_CHUNKS) { idx ->
        val cz = FixedQ16.CZ_MIN + (idx / 64)
        val cx = FixedQ16.CX_MIN + (idx % 64)
        resolveRegionUncached(cx, cz)
    }

    fun getById(id: String): RegionDefinition? = byId[id]

    fun resolveRegionUncached(cx: Int, cz: Int): RegionDefinition {
        var found: RegionDefinition? = null
        for (r in regions) {
            if (r.containsChunk(cx, cz)) {
                check(found == null) { "Overlapping regions at ($cx,$cz): ${found?.id} and ${r.id}" }
                found = r
            }
        }
        return checkNotNull(found) { "Region gap at ($cx,$cz)" }
    }

    fun regionForChunk(cx: Int, cz: Int): RegionDefinition {
        if (cx in FixedQ16.CX_MIN..FixedQ16.CX_MAX && cz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
            val idx = (cz - FixedQ16.CZ_MIN) * 64 + (cx - FixedQ16.CX_MIN)
            return regionTable[idx]
        }
        // Outside canonical 4km grid: clamp to nearest boundary chunk deterministically
        val ccx = cx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
        val ccz = cz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
        return regionTable[(ccz - FixedQ16.CZ_MIN) * 64 + (ccx - FixedQ16.CX_MIN)]
    }

    /**
     * Exact A1..H8 sector sheet ID (512m x 512m = 8x8 chunks per sheet, matching sparse fog storage).
     */
    fun sheetIdFor(cx: Int, cz: Int): String {
        val ccx = cx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
        val ccz = cz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
        val col = (ccx - FixedQ16.CX_MIN) / 8
        val row = (ccz - FixedQ16.CZ_MIN) / 8 + 1
        return "${('A'.code + col).toChar()}$row"
    }

    fun sheetIndexFor(cx: Int, cz: Int): Int {
        val ccx = cx.coerceIn(FixedQ16.CX_MIN, FixedQ16.CX_MAX)
        val ccz = cz.coerceIn(FixedQ16.CZ_MIN, FixedQ16.CZ_MAX)
        val col = (ccx - FixedQ16.CX_MIN) / 8
        val row = (ccz - FixedQ16.CZ_MIN) / 8
        return row * 8 + col // 0..63
    }

    fun isRegionBorderChunk(cx: Int, cz: Int): Boolean {
        val here = regionForChunk(cx, cz).id
        for (dx in -1..1) {
            for (dz in -1..1) {
                if ((dx == 0) == (dz == 0)) continue // 4-neighbors only
                val nx = cx + dx
                val nz = cz + dz
                if (nx in FixedQ16.CX_MIN..FixedQ16.CX_MAX && nz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
                    if (regionForChunk(nx, nz).id != here) return true
                }
            }
        }
        return false
    }
}
