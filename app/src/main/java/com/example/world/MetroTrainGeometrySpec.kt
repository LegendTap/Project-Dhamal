package com.example.world

/**
 * Pure-Kotlin single source of truth for `models/metro_train.glb` (R46 2-car consist, 1.0x scale).
 *
 * Every constant below is measured directly from the on-disk GLB binary
 * (24,529,560 B, SHA-256 8405d09543cb8bf98fecbb2aa4f6843a7ef876dafc6a73fca9925a5368e721b5)
 * and reconciled with Central Metro's lowered track pit (-0.5969 m) for flush y = 0.0 boarding.
 */
data class EmissiveClampSpec(
    val materialName: String,
    val originalStrength: Float,
    val clampedFactor: Float
)

object MetroTrainGeometrySpec {
    const val ASSET_PATH = "models/metro_train.glb"
    const val EXPECTED_BYTES = 24_529_560
    const val EXPECTED_SHA256 =
        "8405d09543cb8bf98fecbb2aa4f6843a7ef876dafc6a73fca9925a5368e721b5"

    // 1.0x uniform scale, centered at X = -3.90 m, seated so SueloInterior (0.1345 m) is flush at y = 0.0 m.
    const val MODEL_SCALE = 1.0f
    const val ORIGIN_X = -3.90
    const val ORIGIN_Y = -0.1345
    const val FLOOR_OFFSET_Y = 0.1345
    const val FLOOR_Y = 0.0

    // Raw model AABB bounds (centered around origin in X and Z, wheel flange minY = -1.0224 m)
    const val HALF_WIDTH_X = 2.0071
    const val HALF_LENGTH_Z = 24.9564
    const val LENGTH_Z = HALF_LENGTH_Z * 2.0 // 49.9128 m
    const val SWAY_MAX_X = 0.013

    // Track pit drop & vertical alignment (lowering Central Metro pit by 0.5969 m)
    const val PIT_DROP_M = 0.5969
    const val MODEL_WHEEL_BOTTOM_Y = -1.0224
    const val WHEEL_BOTTOM_Y = ORIGIN_Y + MODEL_WHEEL_BOTTOM_Y // -1.1569 m (top of rail)
    const val RAIL_HEIGHT_M = 0.22
    const val RAIL_CENTER_Y = WHEEL_BOTTOM_Y - RAIL_HEIGHT_M * 0.5 // -1.2669 m
    const val PIT_BED_Y = WHEEL_BOTTOM_Y - RAIL_HEIGHT_M // -1.3769 m (cave_floor top)
    const val PIT_FLOOR_THICKNESS_M = 0.30
    const val PIT_FLOOR_CENTER_Y = PIT_BED_Y - PIT_FLOOR_THICKNESS_M * 0.5 // -1.5269 m
    const val PIT_FLOOR_BOTTOM_Y = PIT_BED_Y - PIT_FLOOR_THICKNESS_M // -1.6769 m
    const val TIE_HEIGHT_M = 0.10
    const val TIE_CENTER_Y = PIT_BED_Y + TIE_HEIGHT_M * 0.5 // -1.3269 m

    // Measured steel wheel tread/flange contact patch (y < -1.00 m inside BajosExterioresTren)
    const val WHEEL_TREAD_EAST_X = 1.2711
    const val WHEEL_TREAD_WEST_X = -1.2711
    const val MODEL_WHEEL_GAUGE_M = WHEEL_TREAD_EAST_X - WHEEL_TREAD_WEST_X // 2.5422 m
    const val STATION_RAIL_WEST_X = -4.84
    const val STATION_RAIL_EAST_X = -2.96
    const val STATION_RAIL_GAUGE_M = STATION_RAIL_EAST_X - STATION_RAIL_WEST_X // 1.88 m

    // Interior & roof vertical extents (world Y when docked)
    const val MODEL_ROOF_TOP_Y = 3.3205
    const val ROOF_TOP_Y = ORIGIN_Y + MODEL_ROOF_TOP_Y // 3.1860 m
    const val MODEL_CEILING_MIN_Y = 2.5019
    const val HEADROOM_Y = MODEL_CEILING_MIN_Y - FLOOR_OFFSET_Y // 2.3674 m
    const val AISLE_HALF_WIDTH_X = 0.5374 // 1.0748 m clear aisle between seats
    const val FLOOR_HALF_WIDTH_X = 1.8341

    // Player capsule radii
    const val PLAYER_RADIUS = 0.24
    const val TRAIN_PLAYER_RADIUS = 0.22

    // Station / cave envelope constants
    const val TRACK_CAVE_WEST_INNER_X = -10.60
    const val TRACK_CAVE_EAST_INNER_X = -1.26
    const val TRACK_CAVE_BEAM_BOTTOM_Y = 6.175
    const val TRACK_CAVE_NORTH_INNER_Z = -75.70
    const val TRACK_CAVE_SOUTH_INNER_Z = 75.70
    const val PLATFORM_OVERHANG_INNER_X = -1.74
    const val TRANSIT_NOSE_SAFETY_MARGIN = 2.0

    // 8 symmetrical doorway bays per side (16 total; 4 per car per side, 1.561 m wide)
    val DOORWAY_BAYS_Z: List<Pair<Double, Double>> = listOf(
        -21.516 to -19.955,
        -16.006 to -14.445,
        -10.496 to -8.935,
        -4.986 to -3.425,
        3.425 to 4.986,
        8.935 to 10.496,
        14.445 to 16.006,
        19.955 to 21.516
    )

    // 9 platform edge piers around the 8 doorway bays (~0.04 m margin on each side)
    val PLATFORM_PIERS_Z: List<Pair<Double, Double>> = listOf(
        -36.20 to -21.556,
        -19.915 to -16.046,
        -14.405 to -10.536,
        -8.895 to -5.026,
        -3.385 to 3.385,
        5.026 to 8.895,
        10.536 to 14.405,
        16.046 to 19.915,
        21.556 to 36.20
    )

    // Sliding side door leaf travel into adjacent wall pocket (3.949 m between bays, 2.263 m outer ends)
    const val DOOR_SLIDE_TRAVEL_M = 0.76
    const val DOOR_MASK_CUTOFF = 0.82f

    // Inter-car gangway gap in SueloInterior
    const val GANGWAY_GAP_MIN_Z = -0.8619
    const val GANGWAY_GAP_MAX_Z = 0.8619
    const val GANGWAY_GAP_WIDTH_M = GANGWAY_GAP_MAX_Z - GANGWAY_GAP_MIN_Z // 1.7238 m
    const val GANGWAY_BELLOWS_HALF_WIDTH_X = 1.18

    // PuertaDelantera Z-clusters removed so player can walk Car 1 <-> Car 2 and reach -Z [CMD] cab
    val GANGWAY_DOOR_STRIP_Z_RANGES: List<ClosedFloatingPointRange<Double>> = listOf(
        -0.971..-0.520,
        0.520..0.971
    )
    val CAB_NEG_PARTITION_STRIP_Z_RANGE: ClosedFloatingPointRange<Double> = -22.352..-22.135
    const val OPEN_CAB_NEG_PARTITION_DOOR = true

    // Lead [CMD] driver console (inside -Z cab; actual DriverCabin console band Z in [-24.393..-22.628])
    const val CMD_CONSOLE_POS_X = 0.0
    const val CMD_CONSOLE_POS_Y = 1.0
    const val CMD_CONSOLE_POS_Z = -23.5
    const val CMD_REACH_MAX_LOCAL_Z = -19.5
    const val CMD_PLATFORM_BAY_MIN_Z = -21.7
    const val CMD_PLATFORM_BAY_MAX_Z = -19.8

    // Shadow-casting split (193,198 tris = 48.52% OFF; 204,960 tris = 51.48% ON)
    val SHADOW_DISABLED_MESHES: Set<String> = setOf(
        "train_AsientosInteriores",
        "train_DriverCabin",
        "train_LateralesInteriores",
        "train_TechoInterior",
        "train_SueloInterior",
        "train_glass",
        "train_Maleta",
        "train_material",
        "train_JoinedDecals"
    )
    val SHADOW_ENABLED_MESHES: Set<String> = setOf(
        "train_CabezaTren",
        "train_LateralTren",
        "train_TechoTren",
        "train_PuertasLaterales",
        "train_BajosExterioresTren",
        "train_PuertaDelantera",
        "train_Black"
    )

    // Non-blooming MaterialInstance emissiveFactor clamps (leaves LightingRig.kt untouched)
    val EMISSIVE_CLAMPS: List<EmissiveClampSpec> = listOf(
        EmissiveClampSpec("DriverCabin", originalStrength = 7.8919f, clampedFactor = 0.35f),
        EmissiveClampSpec("CabezaTren", originalStrength = 1.6367f, clampedFactor = 0.65f)
    )

    // Walkable interior Z envelope inside train-local coordinates (Car 1 cab -> Car 2 rear bulkhead)
    const val TRAIN_WALK_MIN_Z = -22.60
    const val TRAIN_WALK_MAX_Z = 22.05
    const val TRAIN_SAFE_MAX_X = 1.40
    const val TRAIN_SAFE_MIN_X = -1.55

    // Transit swept-volume helper
    fun overlapsTrainSweptVolume(
        collider: AabbCollider,
        maxNorthDisplacement: Double,
        maxSouthDisplacement: Double
    ): Boolean {
        val sweptMinX = ORIGIN_X - HALF_WIDTH_X - SWAY_MAX_X
        val sweptMaxX = ORIGIN_X + HALF_WIDTH_X + SWAY_MAX_X
        val sweptMinZ = -maxNorthDisplacement - HALF_LENGTH_Z
        val sweptMaxZ = maxSouthDisplacement + HALF_LENGTH_Z
        return collider.maxX > sweptMinX &&
            collider.minX < sweptMaxX &&
            collider.maxZ > sweptMinZ &&
            collider.minZ < sweptMaxZ
    }

    /** Builds static interior colliders in train-local space matching metro_train.glb geometry. */
    fun buildTrainLocalStaticColliders(): List<AabbCollider> {
        val out = ArrayList<AabbCollider>(28)
        // Continuous west cave-side wall
        out.add(AabbCollider(-2.10, -1.78, -24.50, 24.50, "train_west_wall"))
        // 9 east wall piers matching the 8 doorway bays
        val eastSegments = listOf(
            -24.50 to -21.556,
            -19.915 to -16.046,
            -14.405 to -10.536,
            -8.895 to -5.026,
            -3.385 to 3.385,
            5.026 to 8.895,
            10.536 to 14.405,
            16.046 to 19.915,
            21.556 to 24.50
        )
        eastSegments.forEachIndexed { idx, (z0, z1) ->
            out.add(AabbCollider(1.78, 2.10, z0, z1, "train_east_seg${idx + 1}"))
        }
        // Lead (-Z) cab bulkhead open in center (|X| < 0.55) so player walks up to driver console
        if (OPEN_CAB_NEG_PARTITION_DOOR) {
            out.add(AabbCollider(-1.85, -0.55, -22.40, -22.10, "train_cab_neg_w"))
            out.add(AabbCollider(0.55, 1.85, -22.40, -22.10, "train_cab_neg_e"))
        } else {
            out.add(AabbCollider(-1.85, 1.85, -22.40, -22.10, "train_cab_neg_closed"))
        }
        // Driver console / windshield front stop
        out.add(AabbCollider(-1.85, 1.85, -24.50, -22.65, "train_car1_console"))
        // Rear (+Z) cab bulkhead stays closed
        out.add(AabbCollider(-1.85, 1.85, 22.05, 22.40, "train_car2_bulkhead"))

        // Side seat banks leaving 1.0748 m center aisle and wide doorway vestibules
        val seatRunsZ = listOf(
            -19.65 to -16.30,
            -14.15 to -10.80,
            -8.65 to -5.30,
            5.30 to 8.65,
            10.80 to 14.15,
            16.30 to 19.65
        )
        seatRunsZ.forEachIndexed { idx, (z0, z1) ->
            out.add(AabbCollider(-1.78, -AISLE_HALF_WIDTH_X, z0, z1, "train_seat_w_$idx"))
            out.add(AabbCollider(AISLE_HALF_WIDTH_X, 1.78, z0, z1, "train_seat_e_$idx"))
        }

        // Inter-car gangway bellows walls (leaves 2.10 m clear walk-through width across gap)
        out.add(AabbCollider(-1.85, -1.05, -1.05, 1.05, "train_gangway_w"))
        out.add(AabbCollider(1.05, 1.85, -1.05, 1.05, "train_gangway_e"))
        return out
    }

    /** Builds lockable door colliders across all 8 platform-side (+X) doorway bays. */
    fun buildTrainDoorColliders(): List<AabbCollider> =
        DOORWAY_BAYS_Z.map { (zMin, zMax) ->
            AabbCollider(1.66, 2.08, zMin - 0.06, zMax + 0.06, "train_door_bay")
        }
}
