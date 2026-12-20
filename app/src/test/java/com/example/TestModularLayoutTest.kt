package com.example

import com.example.graphics.AssetCredits
import com.example.world.TransitController
import com.example.world.render.RenderTransforms
import com.example.world.render.TestModularLayout
import com.example.world.render.TestModularModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TestModularLayoutTest {

    private fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12],
        m[1] * x + m[5] * y + m[9] * z + m[13],
        m[2] * x + m[6] * y + m[10] * z + m[14]
    )

    @Test
    fun testPivotRecenteringRotatesRepeatAxisOntoZAndTilesEndToEnd() {
        val m = FloatArray(16)
        for (scale in TestModularLayout.SUPPORTED_SCALES) {
            val slots = TestModularLayout.buildTiledSlots(scale)
            assertEquals(TestModularLayout.TOTAL_INSTANCES, slots.size)

            for (mod in TestModularModule.entries) {
                val modSlots = slots.filter { it.module == mod }.sortedBy { it.worldZ }
                assertEquals(TestModularLayout.TILE_COUNT, modSlots.size)

                val minZs = ArrayList<Float>()
                val maxZs = ArrayList<Float>()
                for (slot in modSlots) {
                    RenderTransforms.setPivotScaleYawTranslation(
                        out = m,
                        tx = slot.worldX.toFloat(),
                        ty = slot.worldY.toFloat(),
                        tz = slot.worldZ.toFloat(),
                        rotY = slot.rotYRad,
                        scale = slot.scale,
                        pivotX = mod.pivotOffsetX,
                        pivotY = mod.pivotOffsetY,
                        pivotZ = mod.pivotOffsetZ
                    )
                    // Recentered origin must map precisely to slot world position
                    val pCenter = transformPoint(m, mod.centerX, mod.refY, mod.centerZ)
                    assertEquals(slot.worldX.toFloat(), pCenter[0], 0.002f)
                    assertEquals(slot.worldY.toFloat(), pCenter[1], 0.002f)
                    assertEquals(slot.worldZ.toFloat(), pCenter[2], 0.002f)

                    // Corners of the module in glTF world space
                    val x0 = mod.centerX - mod.sizeX * 0.5f
                    val x1 = mod.centerX + mod.sizeX * 0.5f
                    val z0 = mod.centerZ - mod.sizeZ * 0.5f
                    val z1 = mod.centerZ + mod.sizeZ * 0.5f
                    val cornersZ = listOf(
                        transformPoint(m, x0, mod.refY, z0)[2],
                        transformPoint(m, x1, mod.refY, z0)[2],
                        transformPoint(m, x0, mod.refY, z1)[2],
                        transformPoint(m, x1, mod.refY, z1)[2]
                    )
                    val cornersX = listOf(
                        transformPoint(m, x0, mod.refY, z0)[0],
                        transformPoint(m, x1, mod.refY, z0)[0],
                        transformPoint(m, x0, mod.refY, z1)[0],
                        transformPoint(m, x1, mod.refY, z1)[0]
                    )
                    val spanZ = cornersZ.max() - cornersZ.min()
                    val spanX = cornersX.max() - cornersX.min()
                    assertEquals("5m repeat axis must run along Z", mod.sizeX * scale, spanZ, 0.005f)
                    assertEquals("Perpendicular span must run along X", mod.sizeZ * scale, spanX, 0.005f)
                    assertTrue("Preview must stay east of the train hull", cornersX.min() > TransitController.TRAIN_ORIGIN_X + TransitController.TRAIN_HALF_WIDTH_X + 1.0)
                    minZs.add(cornersZ.min())
                    maxZs.add(cornersZ.max())
                }

                // Adjacent tiles must meet end-to-end with zero gap/overlap (< 2mm)
                for (i in 0 until modSlots.size - 1) {
                    val gap = abs(minZs[i + 1] - maxZs[i])
                    assertTrue("Gap between tile $i and ${i + 1} for ${mod.name} @ $scale is $gap m", gap < 0.002f)
                }
                val totalSpanZ = maxZs.last() - minZs.first()
                assertEquals("3-tile transformed span for ${mod.name} @ $scale", mod.sizeX * scale * 3f, totalSpanZ, 0.01f)
                if (abs(scale - TestModularLayout.CANONICAL_SCALE) < 0.0001f) {
                    assertEquals("Canonical 3-tile span must match 16 m cell grid", 16.0f, totalSpanZ, 0.02f)
                }
            }
        }
        assertEquals(1.0667f, TestModularLayout.CANONICAL_SCALE, 0.0001f)
        assertEquals(TestModularLayout.CANONICAL_SCALE, TestModularLayout.DEFAULT_SCALE, 0.0001f)
        assertTrue("WALL height at canonical 1.0667x must stay under 3.6 m corridor ceiling", TestModularModule.WALL.sizeY * TestModularLayout.CANONICAL_SCALE < 3.6f)
    }

    @Test
    fun testTriangleCountsAndCreditsPresent() {
        assertEquals(164, TestModularLayout.UNIQUE_TRIANGLES)
        assertEquals(492, TestModularLayout.TILED_TRIANGLES)
        assertEquals(15, TestModularLayout.TOTAL_INSTANCES)
        assertFalse(AssetCredits.entries.isEmpty())
        val credit = AssetCredits.entries.first()
        assertTrue(credit.author.contains("Alex Murias"))
        assertTrue(credit.license.contains("CC-BY-4.0"))
        assertTrue(credit.modifications.contains("Modified", ignoreCase = true))
        assertTrue(credit.sourceUrl.startsWith("https://sketchfab.com/"))
    }
}
