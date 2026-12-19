package com.example

import com.example.world.ChunkCoord
import com.example.world.ChunkLayoutGenerator
import com.example.world.TransitController
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprintGenerator
import com.example.world.render.MetroKit
import com.example.world.render.MetroKitPart
import com.example.world.streaming.StreamingQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroKitTest {

    @Test
    fun testStationPropsDeterministicBudgetedClearOfPathsAndLowReduced() {
        val low1 = MetroKit.resolveStationProps(StreamingQuality.LOW)
        val low2 = MetroKit.resolveStationProps(StreamingQuality.LOW)
        val med = MetroKit.resolveStationProps(StreamingQuality.MEDIUM)
        val high = MetroKit.resolveStationProps(StreamingQuality.HIGH)

        assertEquals("LOW station props must be deterministic", low1, low2)
        assertTrue("LOW budget exceeded: ${low1.size}", low1.size <= MetroKit.MAX_PROPS_LOW)
        assertTrue("MEDIUM budget exceeded: ${med.size}", med.size <= MetroKit.MAX_PROPS_MEDIUM)
        assertTrue("HIGH budget exceeded: ${high.size}", high.size <= MetroKit.MAX_PROPS_HIGH)
        assertTrue("LOW must spawn fewer props than HIGH", low1.size < high.size)

        assertTrue("LOW must omit TRASH_CAN and VENDING_MACHINE", low1.none {
            it.part == MetroKitPart.TRASH_CAN || it.part == MetroKitPart.VENDING_MACHINE
        })

        for (spec in high) {
            val coll = spec.collider
            if (coll != null) {
                assertFalse("Prop ${spec.entityKey} overlaps train swept volume", TransitController.overlapsTrainSweptVolume(coll))
                // Must never block the East entrance doorway opening (x ~ 42.5, z in -2.2..2.2)
                val blocksEastDoor = coll.maxX > 40.5 && coll.minZ < 2.2 && coll.maxZ > -2.2
                assertFalse("Prop ${spec.entityKey} blocks east entrance path", blocksEastDoor)
            }
            // Grounded props must sit flush on floor (Y = seatedCenterY)
            if (spec.part != MetroKitPart.METRO_MAP && spec.part != MetroKitPart.CEILING_LIGHT) {
                assertEquals(spec.part.seatedCenterY, spec.worldY, 1e-6)
            }
        }
    }

    @Test
    fun testChunkPropsDeterministicFromEnvironmentalPassAndRespectLowQuality() {
        val seed = 0x554E4B4EL
        val bp = WorldBlueprintGenerator.generate(seed, eagerRasterAllTiers = false)
        val layout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, 0), seed, bp, RenderTier.T1)

        val a = MetroKit.resolveChunkProps(layout, StreamingQuality.MEDIUM)
        val b = MetroKit.resolveChunkProps(layout, StreamingQuality.MEDIUM)
        val low = MetroKit.resolveChunkProps(layout, StreamingQuality.LOW)

        assertEquals("Chunk MetroKit resolution must be deterministic", a, b)
        assertTrue(a.size <= MetroKit.MAX_PROPS_MEDIUM)
        assertTrue(low.size <= MetroKit.MAX_PROPS_LOW)
        assertTrue(low.none { it.part == MetroKitPart.TRASH_CAN || it.part == MetroKitPart.VENDING_MACHINE })
        for (spec in a) {
            spec.collider?.let {
                assertFalse("Chunk prop overlaps train swept volume", TransitController.overlapsTrainSweptVolume(it))
            }
        }
    }
}
