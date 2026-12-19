package com.example.world

import com.example.world.blueprint.EraTag
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RockStabilityClass
import kotlin.math.PI

/**
 * Pure-Kotlin chunk topology data models shared across ChunkLayoutGenerator,
 * CanonicalEdgeResolver, EnvironmentalPass, ChunkGeometryBuilder, and streaming.
 */
data class ChunkCoord(val cx: Int, val cz: Int)

enum class EdgeAxis {
    NORTH_SOUTH,
    EAST_WEST
}

enum class DistrictType(val id: String, val hudLabel: String) {
    ABANDONED_METRO("ABANDONED_METRO", "ABANDONED METRO"),
    FLOODED_MAINTENANCE("FLOODED_MAINTENANCE", "FLOODED MAINT."),
    DEEP_BUNKER("DEEP_BUNKER", "DEEP BUNKER")
}

enum class CellArchetype {
    CORRIDOR,
    CHAMBER_2X2,
    MAINTENANCE_ALCOVE,
    STAIRWELL_STUB
}

enum class PropType {
    BENCH,
    CEILING_SIGN,
    BREAKER_CABINET,
    BARRICADE_CRATE
}

/**
 * Infrastructure-meaningful prop types placed in blueprint-aware generation mode (UNI 4v 4A).
 * Legacy PropType stays untouched so ChunkGeometryBuilder and golden hashes remain exact.
 */
enum class InfraPropKind {
    PUMP,
    VALVE,
    TURNSTILE,
    BUFFER_STOP,
    INTERCOM,
    KM_MARKER,
    BREAKER_CABINET
}

data class BlueprintPropPlacement(
    val entityKey: String,
    val kind: InfraPropKind,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val regionId: String,
    val eraTag: EraTag?,
    val stability: RockStabilityClass,
    val rationale: String
)

enum class CardinalSide(val dx: Int, val dz: Int, val yawRad: Float) {
    NORTH(0, -1, 0f),
    SOUTH(0, 1, PI.toFloat()),
    WEST(-1, 0, (PI * 0.5).toFloat()),
    EAST(1, 0, (-PI * 0.5).toFloat())
}

data class CanonicalSharedEdgeKey(
    val worldSeed: Long,
    val axis: EdgeAxis,
    val canonicalX: Int,
    val canonicalZ: Int,
    val slotIndex: Int
)

data class EdgePortalState(
    val isOpen: Boolean,
    val isPinned: Boolean,
    val exclusionBlocked: Boolean
)

data class TunnelCellLayout(
    val gx: Int,
    val gz: Int,
    val localCenterX: Double,
    val localCenterZ: Double,
    val worldCenterX: Double,
    val worldCenterZ: Double,
    val isExcluded: Boolean,
    val isActive: Boolean,
    val isSpine: Boolean,
    val openN: Boolean,
    val openS: Boolean,
    val openW: Boolean,
    val openE: Boolean,
    val archetype: CellArchetype = CellArchetype.CORRIDOR,
    val alcoveSide: CardinalSide? = null
)

data class Chamber2x2Spec(
    val baseGx: Int,
    val baseGz: Int,
    val localCenterX: Double,
    val localCenterZ: Double,
    val worldCenterX: Double,
    val worldCenterZ: Double,
    val district: DistrictType
)

data class LockedDoorPlacement(
    val doorId: String,
    val cx: Int,
    val cz: Int,
    val gx: Int,
    val gz: Int,
    val axis: EdgeAxis,
    val localX: Double,
    val localZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val isLocked: Boolean = true
)

data class StairwellStubAnchor(
    val connectorId: String,
    val cx: Int,
    val cz: Int,
    val gx: Int,
    val gz: Int,
    val side: CardinalSide,
    val localCellX: Double,
    val localCellZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val targetSubLevel: Int,
    val district: DistrictType
)

data class ChunkPropPlacement(
    val entityKey: String,
    val type: PropType,
    val localX: Double,
    val localY: Double,
    val localZ: Double,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val district: DistrictType,
    val hasCollider: Boolean
)

/**
 * Optional blueprint-mode metadata attached to a ChunkLayout when generated with blueprint != null.
 */
data class ChunkBlueprintMeta(
    val tier: RenderTier,
    val regionId: String,
    val sheetId: String,
    val primaryEra: EraTag?,
    val reservedCellCount: Int,
    val reservedRoutesSevered: Int,
    val infraProps: List<BlueprintPropPlacement>
)

data class ChunkLayout(
    val coord: ChunkCoord,
    val worldSeed: Long,
    val district: DistrictType,
    val chunkOriginX: Double,
    val chunkOriginZ: Double,
    val northPortals: BooleanArray,
    val southPortals: BooleanArray,
    val westPortals: BooleanArray,
    val eastPortals: BooleanArray,
    val cells: Array<Array<TunnelCellLayout>>,
    val chamber2x2: Chamber2x2Spec?,
    val lockedDoors: List<LockedDoorPlacement>,
    val stairwellStubs: List<StairwellStubAnchor>,
    val props: List<ChunkPropPlacement>,
    val lightFixtureAnchors: List<Triple<Double, Double, Double>>,
    val allRequiredPortalsReachable: Boolean,
    val blueprintMeta: ChunkBlueprintMeta? = null
) {
    fun getCell(gx: Int, gz: Int): TunnelCellLayout = cells[gx][gz]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkLayout) return false
        return coord == other.coord &&
            worldSeed == other.worldSeed &&
            district == other.district &&
            northPortals.contentEquals(other.northPortals) &&
            southPortals.contentEquals(other.southPortals) &&
            westPortals.contentEquals(other.westPortals) &&
            eastPortals.contentEquals(other.eastPortals) &&
            chamber2x2 == other.chamber2x2 &&
            lockedDoors == other.lockedDoors &&
            stairwellStubs == other.stairwellStubs &&
            props == other.props &&
            allRequiredPortalsReachable == other.allRequiredPortalsReachable &&
            blueprintMeta == other.blueprintMeta &&
            cellsEqual(other.cells)
    }

    private fun cellsEqual(otherCells: Array<Array<TunnelCellLayout>>): Boolean {
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                if (cells[gx][gz] != otherCells[gx][gz]) return false
            }
        }
        return true
    }

    override fun hashCode(): Int {
        var result = coord.hashCode()
        result = 31 * result + worldSeed.hashCode()
        result = 31 * result + district.hashCode()
        result = 31 * result + northPortals.contentHashCode()
        result = 31 * result + southPortals.contentHashCode()
        result = 31 * result + westPortals.contentHashCode()
        result = 31 * result + eastPortals.contentHashCode()
        result = 31 * result + (chamber2x2?.hashCode() ?: 0)
        result = 31 * result + lockedDoors.hashCode()
        result = 31 * result + stairwellStubs.hashCode()
        result = 31 * result + props.hashCode()
        result = 31 * result + (blueprintMeta?.hashCode() ?: 0)
        return result
    }
}

data class TopologyAuditReport(
    val seedsTested: Int,
    val edgeMismatches: Int,
    val stationWallIntrusions: Int,
    val eastPortalConnected: Boolean,
    val northPortalConnected: Boolean,
    val orderInvariant: Boolean,
    val allPortalsReachable: Boolean
) {
    val isHealthy: Boolean
        get() = edgeMismatches == 0 &&
            stationWallIntrusions == 0 &&
            eastPortalConnected &&
            northPortalConnected &&
            orderInvariant &&
            allPortalsReachable

    fun toHudLine(): String = if (isHealthy) {
        "EDGE OK | MM=0 INTR=0 E+N=OK"
    } else {
        "EDGE ERR | MM=$edgeMismatches INTR=$stationWallIntrusions E=$eastPortalConnected N=$northPortalConnected"
    }
}
