package com.example

import com.example.world.render.RenderTransforms
import com.example.world.render.TestModularLayout
import com.example.world.render.TestModularModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Guardrail preventing regression of the Metro.glb floating-prop bug:
 * 1. Floor-seated modular pieces & stacked ceiling must contact their support surface within 0.01 m.
 * 2. Metro.glb, MetroKit, MetroAssetCache, and MK= telemetry must stay absent from active code/assets.
 */
class GroundContactGuardTest {

    private fun transformY(m: FloatArray, x: Float, y: Float, z: Float): Float =
        m[1] * x + m[5] * y + m[9] * z + m[13]

    @Test
    fun testModularPiecesMeetSupportPlaneWithinOneCentimeter() {
        val toleranceM = 0.01f
        val m = FloatArray(16)
        for (scale in TestModularLayout.SUPPORTED_SCALES) {
            val slots = TestModularLayout.buildTiledSlots(scale)
            val floorY = TestModularLayout.FLOOR_LIFT_Y.toFloat()
            val expectedWallTopY = floorY + TestModularModule.WALL.sizeY * scale

            for (slot in slots) {
                val mod = slot.module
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
                val placedRefY = transformY(m, mod.centerX, mod.refY, mod.centerZ)
                when (mod) {
                    TestModularModule.FLOOR,
                    TestModularModule.TRACK_BED,
                    TestModularModule.TRACK_TUNNEL,
                    TestModularModule.WALL -> {
                        assertTrue(
                            "${mod.name} @ $scale floated/sank: refY=$placedRefY expected=$floorY",
                            abs(placedRefY - floorY) <= toleranceM
                        )
                    }
                    TestModularModule.CEILING -> {
                        assertTrue(
                            "CEILING @ $scale missed wall top: refY=$placedRefY expected=$expectedWallTopY",
                            abs(placedRefY - expectedWallTopY) <= toleranceM
                        )
                    }
                }
            }
        }
    }

    @Test
    fun testCentralMetroModularLiningContactsFloorWithinOneCentimeter() {
        val toleranceM = 0.01f
        val doorways = com.example.world.WorldChunkManager.DOORWAY_BAYS_Z
        val edgeRuns = com.example.world.render.MetroModularLiningLayout.buildCentralMetroEdgeRuns(doorways)
        val floorQuads =
            com.example.world.render.MetroModularLiningLayout.buildPlatformEdgeFloorQuads(edgeRuns) +
                com.example.world.render.MetroModularLiningLayout.buildPlainFloorQuads(doorways)
        assertTrue("Expected Stage 1 floor quads", floorQuads.isNotEmpty())
        for (q in floorQuads) {
            assertTrue(
                "${q.role} (${q.subTag}) top drifted from y=0.0: maxY=${q.maxY}",
                abs(q.maxY - 0.0f) <= toleranceM
            )
            assertTrue(
                "${q.role} (${q.subTag}) bottom drifted from y=0.0: minY=${q.minY}",
                abs(q.minY - 0.0f) <= toleranceM
            )
        }

        val wallQuads =
            com.example.world.render.MetroModularLiningLayout.buildWallAccentQuads() +
                com.example.world.render.MetroModularLiningLayout.buildWallPlainQuads()
        assertTrue("Expected Stage 2 WALL_ACCENT + WALL_PLAIN quads", wallQuads.isNotEmpty())
        val spec = com.example.world.StationGeometryLayout.buildCentralMetroSpec(doorways)
        val eastCeilingSoffitY = spec.boxes.first { it.tag == "station_ceiling" }.minY.toFloat()
        val northGirderSoffitY = spec.boxes.first { it.tag == "station_girder_-36" }.minY.toFloat()
        val southGirderSoffitY = spec.boxes.first { it.tag == "station_girder_36" }.minY.toFloat()
        val eastHeaderTopY = spec.boxes.first { it.tag == "east_portal_header" }.maxY.toFloat()
        val northHeaderTopY = spec.boxes.first { it.tag == "north_portal_header" }.maxY.toFloat()
        val southShutterCollarY = com.example.world.render.TrackCaveDetailBuilder
            .buildTrackCaveDetails().boxes.first { it.tag == "BAR_SOUTH_SHUTTER_frame_w" }.maxY.toFloat()
        for (q in wallQuads) {
            val expectedBaseY = when (q.subTag) {
                "east_lintel" -> eastHeaderTopY
                "north_lintel" -> northHeaderTopY
                "south_lintel" -> southShutterCollarY
                else -> 0.0f
            }
            val expectedTopY = when {
                q.subTag.startsWith("east_") -> eastCeilingSoffitY
                q.subTag.startsWith("north_") -> northGirderSoffitY
                q.subTag.startsWith("south_") -> southGirderSoffitY
                else -> error("Unexpected wall subTag: ${q.subTag}")
            }
            assertTrue(
                "${q.role} (${q.subTag}) bottom drifted from $expectedBaseY: minY=${q.minY}",
                abs(q.minY - expectedBaseY) <= toleranceM
            )
            assertTrue(
                "${q.role} (${q.subTag}) top drifted from $expectedTopY: maxY=${q.maxY}",
                abs(q.maxY - expectedTopY) <= toleranceM
            )
        }
    }

    @Test
    fun testMetroGlbAndMetroKitRemainRemovedFromActiveCodeAndAssets() {
        assertFalse("Metro.glb must remain deleted", File("src/main/assets/models/Metro.glb").exists())
        val allowlist = File("src/main/assets/ASSET_ALLOWLIST.json").readText(Charsets.UTF_8)
        assertFalse("ASSET_ALLOWLIST.json must not reference Metro.glb", allowlist.contains("Metro.glb"))
        assertEquals(30_000_000L, Regex(""""maxTotalActiveBytes"\s*:\s*(\d+)""").find(allowlist)!!.groupValues[1].toLong())

        val forbidden = listOf("Metro.glb", "MetroKit", "MetroAssetCache", "MK=")
        val hits = ArrayList<String>()
        File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                    for (tok in forbidden) {
                        if (line.contains(tok)) hits.add("${file.path}:${idx + 1} -> '$tok'")
                    }
                }
            }
        assertTrue("Stale Metro references found:\n${hits.joinToString("\n")}", hits.isEmpty())
    }

    @Test
    fun testMetroTrainFloorGangwayAndWheelsMeetSupportPlanesWithinOneCentimeter() {
        val tol = 0.01
        val spec = com.example.world.MetroTrainGeometrySpec
        val station = com.example.world.StationGeometryLayout.buildCentralMetroSpec(spec.DOORWAY_BAYS_Z)
        val railWest = station.boxes.first { it.tag == "track_rail_west" }
        val railEast = station.boxes.first { it.tag == "track_rail_east" }
        val caveFloor = station.boxes.first { it.tag == "cave_floor" }

        assertTrue("Train interior floor must align with y=0.0", abs((spec.ORIGIN_Y + spec.FLOOR_OFFSET_Y) - 0.0) <= tol)
        val bridge = com.example.world.render.MetroTrainGangwayLayout.buildGangwaySpec()
        assertTrue("Gangway bridge must align with y=0.0", abs((spec.ORIGIN_Y + bridge.floorTopLocalY) - 0.0) <= tol)
        assertTrue("West rail top must meet wheel bottom", abs(railWest.maxY - spec.WHEEL_BOTTOM_Y) <= tol)
        assertTrue("East rail top must meet wheel bottom", abs(railEast.maxY - spec.WHEEL_BOTTOM_Y) <= tol)
        assertTrue("Rail base must sit flush on lowered cave_floor", abs(railWest.minY - caveFloor.maxY) <= tol)
    }
}
