package com.example.world.blueprint

/**
 * Five overlapping 2D RenderTier envelopes + vertical connections.
 * Strictly separates physicalY, geologicalDepthM, and narrativeDepthM.
 * Matches docs/GEOLOGY_AND_DEPTH.md and docs/RAILWAY_NETWORK.md.
 */
enum class RenderTier(
    val index: Int,
    val id: String,
    val physicalY: Double,
    val minDepthM: Int,
    val maxDepthM: Int,
    val overlapPrevM: Int,
    val overlapNextM: Int,
    val nominalDepthM: Int
) {
    T0(0, "T0", 12.0, 0, 160, 0, 40, 80),
    T1(1, "T1", 0.0, 120, 520, 40, 70, 220),
    T2(2, "T2", -12.0, 450, 1020, 70, 70, 700),
    T3(3, "T3", -24.0, 950, 1540, 70, 90, 1250),
    T4(4, "T4", -36.0, 1450, 2100, 90, 0, 1750);

    companion object {
        val ALL: List<RenderTier> = entries.toList()
        const val COUNT: Int = 5

        fun fromIndex(index: Int): RenderTier = entries.firstOrNull { it.index == index }
            ?: throw IllegalArgumentException("Invalid RenderTier index: $index")

        fun fromId(id: String): RenderTier = entries.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Invalid RenderTier id: $id")
    }
}

data class ChunkAddress(
    val tier: RenderTier,
    val cx: Int,
    val cz: Int
) {
    val isInCanonicalBounds: Boolean
        get() = cx in FixedQ16.CX_MIN..FixedQ16.CX_MAX && cz in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX

    /**
     * Compact flat index across all 5 * 64 * 64 = 20,480 canonical chunk addresses.
     */
    fun flatIndex(): Int {
        require(isInCanonicalBounds) { "ChunkAddress out of canonical bounds: $this" }
        val local = (cz - FixedQ16.CZ_MIN) * 64 + (cx - FixedQ16.CX_MIN)
        return tier.index * 4096 + local
    }

    companion object {
        const val TOTAL_ADDRESSES = 5 * 64 * 64 // 20,480

        fun fromFlatIndex(index: Int): ChunkAddress {
            require(index in 0 until TOTAL_ADDRESSES) { "Flat index out of range: $index" }
            val tierIdx = index / 4096
            val rem = index % 4096
            val cz = FixedQ16.CZ_MIN + (rem / 64)
            val cx = FixedQ16.CX_MIN + (rem % 64)
            return ChunkAddress(RenderTier.fromIndex(tierIdx), cx, cz)
        }
    }
}

data class VerticalElevation(
    val physicalY: Double,
    val geologicalDepthM: Int,
    val narrativeDepthM: Int
)

enum class VerticalLinkKind {
    FREIGHT_ELEVATOR,
    PASSENGER_ELEVATOR,
    SPIRAL_STAIRCASE,
    SERVICE_LADDER,
    VERTICAL_SHAFT,
    COLLAPSED_DROP
}

enum class VerticalLinkState {
    ACTIVE,
    COLLAPSED
}

data class VerticalConnection(
    val id: String,
    val kind: VerticalLinkKind,
    val fromNode: String,
    val toNode: String,
    val fromTier: RenderTier,
    val toTier: RenderTier,
    val fromDepthM: Int,
    val toDepthM: Int,
    val entryPadCx: Int,
    val entryPadCz: Int,
    val exitPadCx: Int,
    val exitPadCz: Int,
    val powerBus: String,
    val state: VerticalLinkState,
    val hasManualBypass: Boolean
)

object StratumSystem {
    const val MIN_COLLAR_HEIGHT_M: Double = 8.0

    val verticalConnections: List<VerticalConnection> = listOf(
        VerticalConnection(
            id = "VL_SPIRE_HOIST",
            kind = VerticalLinkKind.FREIGHT_ELEVATOR,
            fromNode = "TRANSIT_SPIRE",
            toNode = "TRANSIT_SPIRE_T4",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T4,
            fromDepthM = 200,
            toDepthM = 1950,
            entryPadCx = 15,
            entryPadCz = -1,
            exitPadCx = 15,
            exitPadCz = -1,
            powerBus = "BUS_SPIRE_SPINE",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // helical inspection galleries alongside hoist cables
        ),
        VerticalConnection(
            id = "VL_RESERVOIR_STAIRS",
            kind = VerticalLinkKind.SPIRAL_STAIRCASE,
            fromNode = "RESERVOIR_COMPLEX",
            toNode = "RESERVOIR_T2",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T2,
            fromDepthM = 320,
            toDepthM = 720,
            entryPadCx = 15,
            entryPadCz = -22,
            exitPadCx = 16,
            exitPadCz = -22,
            powerBus = "BUS_FLOOD_NORTH",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // passive spiral stairs need zero power
        ),
        VerticalConnection(
            id = "VL_BUNKER_LIFT",
            kind = VerticalLinkKind.PASSENGER_ELEVATOR,
            fromNode = "BUNKER_CORE",
            toNode = "BUNKER_CORE_T4",
            fromTier = RenderTier.T3,
            toTier = RenderTier.T4,
            fromDepthM = 1350,
            toDepthM = 1820,
            entryPadCx = 22,
            entryPadCz = 12,
            exitPadCx = 22,
            exitPadCz = 13,
            powerBus = "BUS_BUNKER_MAIN",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // emergency escape stairwell parallel to lift shaft
        ),
        VerticalConnection(
            id = "VL_VENT_STAIRS",
            kind = VerticalLinkKind.SERVICE_LADDER,
            fromNode = "VENT_MEGA_CHIMNEY",
            toNode = "VENT_MEGA_CHIMNEY_T3",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T3,
            fromDepthM = 120,
            toDepthM = 1150,
            entryPadCx = -4,
            entryPadCz = -27,
            exitPadCx = -4,
            exitPadCz = -27,
            powerBus = "BUS_IND_VENT",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // exterior spiral service stairs
        ),
        VerticalConnection(
            id = "VL_FAULT_DROP",
            kind = VerticalLinkKind.VERTICAL_SHAFT,
            fromNode = "FAULTLINE_CAVERN",
            toNode = "FAULTLINE_CAVERN_T3",
            fromTier = RenderTier.T2,
            toTier = RenderTier.T3,
            fromDepthM = 820,
            toDepthM = 1380,
            entryPadCx = 12,
            entryPadCz = 16,
            exitPadCx = 12,
            exitPadCz = 16,
            powerBus = "BUS_BUNKER_RIFT",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // cantilevered maintenance ladderway inside rift
        ),
        VerticalConnection(
            id = "VL_CITADEL_RAMPS",
            kind = VerticalLinkKind.SPIRAL_STAIRCASE,
            fromNode = "UNDERGROUND_CITADEL",
            toNode = "UNDERGROUND_CITADEL_T2",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T2,
            fromDepthM = 280,
            toDepthM = 680,
            entryPadCx = -5,
            entryPadCz = 19,
            exitPadCx = -5,
            exitPadCz = 19,
            powerBus = "BUS_CITY_CORE",
            state = VerticalLinkState.ACTIVE,
            hasManualBypass = true // passive stepped concrete ramps
        ),
        VerticalConnection(
            id = "VL_STAGE2_COLLAPSED_STUB",
            kind = VerticalLinkKind.COLLAPSED_DROP,
            fromNode = "INT_WEST",
            toNode = "COLLAPSED_TRI_JUNCTION",
            fromTier = RenderTier.T1,
            toTier = RenderTier.T2,
            fromDepthM = 230,
            toDepthM = 510,
            entryPadCx = -8,
            entryPadCz = 0,
            exitPadCx = -11,
            exitPadCz = 0,
            powerBus = "BUS_ABN_CORE",
            state = VerticalLinkState.COLLAPSED,
            hasManualBypass = false
        )
    )

    val activeConnections: List<VerticalConnection>
        get() = verticalConnections.filter { it.state == VerticalLinkState.ACTIVE }

    private val byId: Map<String, VerticalConnection> = LinkedHashMap<String, VerticalConnection>().apply {
        for (vc in verticalConnections) put(vc.id, vc)
    }

    fun getById(id: String): VerticalConnection? = byId[id]

    fun elevationFor(tier: RenderTier, localYOffset: Double = 0.0, narrativeAnomalyDeltaM: Int = 0): VerticalElevation {
        val geoDepth = (tier.nominalDepthM - localYOffset.toInt()).coerceIn(0, 2100)
        val narDepth = (geoDepth + narrativeAnomalyDeltaM).coerceAtLeast(0)
        return VerticalElevation(
            physicalY = tier.physicalY + localYOffset,
            geologicalDepthM = geoDepth,
            narrativeDepthM = narDepth
        )
    }

    fun tiersAtDepth(depthM: Int): List<RenderTier> =
        RenderTier.ALL.filter { depthM in it.minDepthM..it.maxDepthM }

    fun validateAll(): List<String> {
        val errors = ArrayList<String>()
        for (vc in verticalConnections) {
            if (vc.fromDepthM >= vc.toDepthM) {
                errors.add("${vc.id}: fromDepthM (${vc.fromDepthM}) >= toDepthM (${vc.toDepthM})")
            }
            if (vc.fromTier.index >= vc.toTier.index) {
                errors.add("${vc.id}: fromTier (${vc.fromTier}) must be shallower than toTier (${vc.toTier})")
            }
            if (vc.entryPadCx !in FixedQ16.CX_MIN..FixedQ16.CX_MAX || vc.entryPadCz !in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
                errors.add("${vc.id}: entry pad out of bounds")
            }
            if (vc.exitPadCx !in FixedQ16.CX_MIN..FixedQ16.CX_MAX || vc.exitPadCz !in FixedQ16.CZ_MIN..FixedQ16.CZ_MAX) {
                errors.add("${vc.id}: exit pad out of bounds")
            }
            if (vc.powerBus.isBlank()) {
                errors.add("${vc.id}: empty powerBus")
            }
        }
        return errors
    }
}
