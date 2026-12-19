package com.example

import com.example.world.ChunkCoord
import com.example.world.ChunkLayout
import com.example.world.ChunkLayoutGenerator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest
import java.util.Locale

/**
 * Phase 0 Golden-Master regression baseline for PROJECT: UNKNOWN | UNI 1v.
 * Captures deterministic SHA-256 hashes of generated chunk layouts and geometry constants
 * for the station chunks, both pinned portals, and a 9 x 9 neighborhood (-4..4, -4..4)
 * under the default seed 0x554E4B4EL.
 *
 * Any later phase that intentionally alters layout output MUST update these hashes with
 * an explicit migration note explaining why.
 */
class GoldenMasterBaselineTest {

    @Test
    fun goldenMaster_constantsAndPortalChunks_seedDefault() {
        val constantsHash = sha256(buildConstantsCanonicalString())
        val stationPortalCoords = listOf(
            ChunkCoord(0, 0),
            ChunkCoord(-1, 0),
            ChunkCoord(0, -1),
            ChunkCoord(-1, -1)
        )
        val portalChunksHash = sha256(
            stationPortalCoords.joinToString("\n") { coord ->
                canonicalizeLayout(ChunkLayoutGenerator.generateChunkLayout(coord, DEFAULT_SEED))
            }
        )

        val neighborhoodBuilder = StringBuilder(65536)
        for (cx in -4..4) {
            for (cz in -4..4) {
                neighborhoodBuilder.append(
                    canonicalizeLayout(ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), DEFAULT_SEED))
                )
                neighborhoodBuilder.append('\n')
            }
        }
        val neighborhood9x9Hash = sha256(neighborhoodBuilder.toString())

        println("GOLDEN_CONSTANTS_SHA256=$constantsHash")
        println("GOLDEN_PORTAL_CHUNKS_SHA256=$portalChunksHash")
        println("GOLDEN_NEIGHBORHOOD_9X9_SHA256=$neighborhood9x9Hash")

        assertEquals(EXPECTED_CONSTANTS_SHA256, constantsHash)
        assertEquals(EXPECTED_PORTAL_CHUNKS_SHA256, portalChunksHash)
        assertEquals(EXPECTED_NEIGHBORHOOD_9X9_SHA256, neighborhood9x9Hash)
    }

    private fun buildConstantsCanonicalString(): String = buildString {
        append("CHUNK_SIZE=").append(fmt(ChunkLayoutGenerator.CHUNK_SIZE)).append(';')
        append("GRID_DIM=").append(ChunkLayoutGenerator.GRID_DIM).append(';')
        append("CELL_SIZE=").append(fmt(ChunkLayoutGenerator.CELL_SIZE)).append(';')
        append("CORRIDOR_HALF_WIDTH=").append(fmt(ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH)).append(';')
        append("CORRIDOR_HEIGHT=").append(fmt(ChunkLayoutGenerator.CORRIDOR_HEIGHT)).append(';')
        append("CHAMBER_HALF_SPAN=").append(fmt(ChunkLayoutGenerator.CHAMBER_HALF_SPAN)).append(';')
        append("CHAMBER_HEIGHT=").append(fmt(ChunkLayoutGenerator.CHAMBER_HEIGHT)).append(';')
        append("TUNNEL_ORIGIN_X=").append(fmt(ChunkLayoutGenerator.TUNNEL_ORIGIN_X)).append(';')
        append("TUNNEL_ORIGIN_Z=").append(fmt(ChunkLayoutGenerator.TUNNEL_ORIGIN_Z)).append(';')
        append("STATION=").append(
            listOf(
                ChunkLayoutGenerator.STATION_MIN_X,
                ChunkLayoutGenerator.STATION_MAX_X,
                ChunkLayoutGenerator.STATION_MIN_Z,
                ChunkLayoutGenerator.STATION_MAX_Z
            ).joinToString(",", transform = ::fmt)
        ).append(';')
        append("TRACK_CAVE=").append(
            listOf(
                ChunkLayoutGenerator.TRACK_CAVE_MIN_X,
                ChunkLayoutGenerator.TRACK_CAVE_MAX_X,
                ChunkLayoutGenerator.TRACK_CAVE_MIN_Z,
                ChunkLayoutGenerator.TRACK_CAVE_MAX_Z
            ).joinToString(",", transform = ::fmt)
        ).append(';')
        append("NORTH_ANNEX=").append(
            listOf(
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_X,
                ChunkLayoutGenerator.NORTH_ANNEX_MAX_X,
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_Z,
                ChunkLayoutGenerator.NORTH_ANNEX_MAX_Z
            ).joinToString(",", transform = ::fmt)
        )
    }

    private fun canonicalizeLayout(layout: ChunkLayout): String = buildString {
        append("C(").append(layout.coord.cx).append(',').append(layout.coord.cz).append(')')
        append("|D=").append(layout.district.id)
        append("|O=").append(fmt(layout.chunkOriginX)).append(',').append(fmt(layout.chunkOriginZ))
        append("|N=").append(bools(layout.northPortals))
        append("|S=").append(bools(layout.southPortals))
        append("|W=").append(bools(layout.westPortals))
        append("|E=").append(bools(layout.eastPortals))
        append("|R=").append(if (layout.allRequiredPortalsReachable) '1' else '0')
        append("|CELLS=")
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                val c = layout.getCell(gx, gz)
                append(gx).append(':').append(gz).append(':')
                append(if (c.isExcluded) 'X' else '.')
                append(if (c.isActive) 'A' else '.')
                append(if (c.isSpine) 'P' else '.')
                append(if (c.openN) 'N' else '.')
                append(if (c.openS) 'S' else '.')
                append(if (c.openW) 'W' else '.')
                append(if (c.openE) 'E' else '.')
                append(':').append(c.archetype.name)
                append(':').append(c.alcoveSide?.name ?: "NONE")
                append(';')
            }
        }
        append("|CH=").append(
            layout.chamber2x2?.let {
                "${it.baseGx},${it.baseGz},${fmt(it.worldCenterX)},${fmt(it.worldCenterZ)},${it.district.id}"
            } ?: "NONE"
        )
        append("|DOORS=").append(
            layout.lockedDoors.joinToString(";") {
                "${it.doorId}@${fmt(it.worldX)},${fmt(it.worldY)},${fmt(it.worldZ)},${it.axis.name},${it.isLocked}"
            }
        )
        append("|STAIRS=").append(
            layout.stairwellStubs.joinToString(";") {
                "${it.connectorId}@${fmt(it.worldX)},${fmt(it.worldZ)},${it.side.name},L${it.targetSubLevel}"
            }
        )
        append("|PROPS=").append(
            layout.props.joinToString(";") {
                "${it.entityKey}:${it.type.name}@${fmt(it.worldX)},${fmt(it.worldY)},${fmt(it.worldZ)},${if (it.hasCollider) 1 else 0}"
            }
        )
        append("|LIGHTS=").append(
            layout.lightFixtureAnchors.joinToString(";") { (x, y, z) ->
                "${fmt(x)},${fmt(y)},${fmt(z)}"
            }
        )
    }

    private fun bools(arr: BooleanArray): String =
        arr.joinToString("") { if (it) "1" else "0" }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.4f", v)

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_SEED = 0x554E4B4EL
        private const val EXPECTED_CONSTANTS_SHA256 =
            "3fe2d172981610ecedfb9616cea6b98a2fca21ba5dd9ebc3064b90aef4661a48"
        private const val EXPECTED_PORTAL_CHUNKS_SHA256 =
            "f0f140d3188ca2c7aeddbda26951e767416eaa9b9a29298af08020b2f9890447"
        private const val EXPECTED_NEIGHBORHOOD_9X9_SHA256 =
            "43cbccc3e0f922d869c972c8d37e93ef17db06898b1fa1cbbc1cd12335ff2de7"
    }
}
