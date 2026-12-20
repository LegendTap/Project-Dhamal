package com.example.world.render

import com.example.world.ChunkLayoutGenerator
import com.example.world.blueprint.RegionCatalog
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin position-based (x, z) regional transition & border resolver with chunk-key caching.
 */
data class RegionBorderEdge(
    val fromRegionId: String,
    val toRegionId: String,
    val dirX: Int,
    val dirZ: Int,
    val gateType: String,
    val collarWorldX: Double,
    val collarWorldZ: Double
)

data class ResolvedRegionTransition(
    val cx: Int,
    val cz: Int,
    val regionId: String,
    val architecture: RegionArchitecture,
    val borderEdges: List<RegionBorderEdge>
) {
    val isBorderChunk: Boolean get() = borderEdges.isNotEmpty()
}

object RegionalTransitionResolver {

    private val cache = ConcurrentHashMap<Long, ResolvedRegionTransition>()

    private fun packKey(cx: Int, cz: Int): Long =
        (cx.toLong() shl 32) xor (cz.toLong() and 0xFFFFFFFFL)

    fun clearCache() = cache.clear()

    fun resolveChunk(cx: Int, cz: Int): ResolvedRegionTransition =
        cache.getOrPut(packKey(cx, cz)) { computeChunk(cx, cz) }

    fun resolveWorldPos(worldX: Double, worldZ: Double): ResolvedRegionTransition {
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        return resolveChunk(coord.cx, coord.cz)
    }

    private fun computeChunk(cx: Int, cz: Int): ResolvedRegionTransition {
        val here = RegionCatalog.regionForChunk(cx, cz)
        val arch = RegionArchitectureProfile.forRegion(here.id)
        val originX = ChunkLayoutGenerator.TUNNEL_ORIGIN_X + cx * ChunkLayoutGenerator.CHUNK_SIZE
        val originZ = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + cz * ChunkLayoutGenerator.CHUNK_SIZE
        val half = ChunkLayoutGenerator.CHUNK_SIZE * 0.5

        val borders = ArrayList<RegionBorderEdge>(2)
        for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
            val nx = cx + dx
            val nz = cz + dz
            if (nx !in -32..31 || nz !in -32..31) continue
            val nb = RegionCatalog.regionForChunk(nx, nz)
            if (nb.id != here.id) {
                val bx = originX + half + dx * half
                val bz = originZ + half + dz * half
                borders.add(
                    RegionBorderEdge(
                        fromRegionId = here.id,
                        toRegionId = nb.id,
                        dirX = dx,
                        dirZ = dz,
                        gateType = nb.borderGateType,
                        collarWorldX = bx,
                        collarWorldZ = bz
                    )
                )
            }
        }
        return ResolvedRegionTransition(cx, cz, here.id, arch, borders)
    }
}
