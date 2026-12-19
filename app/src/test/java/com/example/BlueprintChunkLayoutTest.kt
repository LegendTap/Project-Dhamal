package com.example

import com.example.world.ChunkCoord
import com.example.world.ChunkLayoutGenerator
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprintGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintChunkLayoutTest {

    @Test
    fun testBlueprintModeGeneratesReservedCorridorsAndPropsWithoutSeveredRoutes() {
        val blueprint = WorldBlueprintGenerator.generate(
            persistentWorldSeed = 0x554E4B4EL,
            eagerRasterAllTiers = false
        )
        val raster = blueprint.reservations
        var reservedChecked = 0
        var propsSeen = 0

        // Sample reserved chunks across origin and nearby METRO_MAIN route corridor
        val sampleCoords = listOf(
            ChunkCoord(0, 0),
            ChunkCoord(1, 0),
            ChunkCoord(0, -1),
            ChunkCoord(1, -1),
            ChunkCoord(0, -2),
            ChunkCoord(1, -14)
        )
        for (coord in sampleCoords) {
            val layout = ChunkLayoutGenerator.generateChunkLayout(
                coord = coord,
                worldSeed = 0x554E4B4EL,
                blueprint = blueprint,
                tier = RenderTier.T1
            )
            val meta = layout.blueprintMeta
            assertTrue("Expected blueprintMeta on chunk $coord", meta != null)
            assertEquals("Zero reserved routes may be severed on chunk $coord", 0, meta!!.reservedRoutesSevered)
            propsSeen += meta.infraProps.size
            if (raster.isChunkReserved(RenderTier.T1, coord.cx, coord.cz)) {
                reservedChecked++
                val activeCount = (0 until ChunkLayoutGenerator.GRID_DIM).sumOf { gx ->
                    (0 until ChunkLayoutGenerator.GRID_DIM).count { gz ->
                        layout.getCell(gx, gz).isActive
                    }
                }
                assertTrue("Reserved chunk $coord must contain active cells", activeCount > 0)
            }
        }
        assertTrue("Expected at least one reserved route chunk in sample", reservedChecked > 0)
        assertTrue("Expected blueprint-driven environmental props across sample chunks", propsSeen > 0)
        assertEquals(16, blueprint.fingerprintSha256.take(16).length)
    }
}
