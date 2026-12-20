package com.example

import com.example.world.SubwayCarAssetCache
import com.example.world.WorldChunkManager
import com.example.world.render.TrainDoorMeshLayout
import com.example.world.render.TrainExteriorFixPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Pure-JVM verification for Train Exterior Fix & real Object_7 pocket door extraction:
 * 1. Exterior material override policy covers SubwayCar_External, SubwayCar_Back, SubwayCar_Door_Main
 *    with lowered metallic, raised roughness, lifted base color, and glTF MR channel packing (R=255, G=rough, B=metal, A=255).
 * 2. Two dedicated platform-fixture spot lights are reserved outside dynamic light pooling (active on LOW).
 * 3. Real subway_car.glb Object_7 extracts 8 double-leaf pocket door bays x 532 tris aligned to DOORWAY_BAYS_Z.
 * 4. Improved procedural fallback door builds frame + rubber edge seals + recessed glass pane inside the pocket.
 */
class TrainExteriorAndDoorsFixTest {

    @Test
    fun testExteriorMaterialOverridesLowerMetallicRaiseRoughnessAndLiftBaseColor() {
        val names = TrainExteriorFixPolicy.EXTERIOR_MATERIAL_OVERRIDES.map { it.materialName }.toSet()
        assertEquals(
            setOf("SubwayCar_External", "SubwayCar_Back", "SubwayCar_Door_Main"),
            names
        )
        for (ov in TrainExteriorFixPolicy.EXTERIOR_MATERIAL_OVERRIDES) {
            assertTrue("${ov.materialName} metallic must be lowered <= 0.30", ov.targetMetallic <= 0.30f)
            assertTrue("${ov.materialName} roughness must be raised >= 0.70", ov.targetRoughness >= 0.70f)
            assertTrue("${ov.materialName} baseColor must be lifted > 1.20", ov.baseColorLiftR > 1.20f && ov.baseColorLiftG > 1.20f && ov.baseColorLiftB > 1.20f)
            val packed = TrainExteriorFixPolicy.packNeutralMrRgba(ov.targetMetallic, ov.targetRoughness)
            assertEquals(4, packed.size)
            assertEquals(0xFF, packed[0].toInt() and 0xFF)
            assertEquals(0xFF, packed[3].toInt() and 0xFF)
            val gRough = (packed[1].toInt() and 0xFF) / 255f
            val bMetal = (packed[2].toInt() and 0xFF) / 255f
            assertEquals(ov.targetRoughness, gRough, 0.01f)
            assertEquals(ov.targetMetallic, bMetal, 0.01f)
        }
    }

    @Test
    fun testTwoPlatformFixtureSpotLightsReservedAimedAtTrainEastSide() {
        val lights = TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS
        assertEquals(2, lights.size)
        for (l in lights) {
            assertTrue("Fixture ${l.id} must sit on platform side (x > -1.5)", l.worldX > -1.5)
            assertTrue("Fixture ${l.id} must aim westward at train side (dirX < -0.5)", l.dirX < -0.5f)
            assertTrue("Fixture ${l.id} must aim downward (dirY < 0)", l.dirY < 0f)
            assertTrue("Fixture ${l.id} must have non-zero intensity", l.intensity > 500_000f)
            assertTrue("Fixture ${l.id} outer cone > inner cone", l.outerConeRad > l.innerConeRad)
        }
    }

    @Test
    fun testExtractRealObject7DoorBaysFromSubwayCarGlbMatchesAllDoorwayBays() {
        val glbFile = File("src/main/assets/${SubwayCarAssetCache.ASSET_PATH}")
        assertTrue("Missing ${glbFile.path}", glbFile.isFile)
        val bytes = glbFile.readBytes()
        assertEquals(SubwayCarAssetCache.EXPECTED_BYTES, bytes.size)

        // Exact transform params computed identically to WorldChunkManager.loadTrainGlbModel()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.int; buf.int; buf.int
        val jsonLen = buf.int
        buf.int
        val json = String(bytes, 20, jsonLen, Charsets.UTF_8)
        val (minX, maxX, minY, maxY, minZ, maxZ) = computeGlbWorldBoundsFromNode0(bytes, json)
        val rawSizeX = maxX - minX
        val rawSizeY = maxY - minY
        val rawSizeZ = maxZ - minZ
        val rawWidth = if (rawSizeX > rawSizeZ) rawSizeZ else rawSizeX
        val scale = WorldChunkManager.TRAIN_TARGET_WIDTH / rawWidth
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f

        val bays = TrainDoorMeshLayout.extractDoorBaysFromGlb(
            glbBytes = bytes,
            targetScale = scale,
            modelCenterX = cx,
            modelMinY = minY,
            modelCenterZ = cz,
            doorwayBaysZ = WorldChunkManager.DOORWAY_BAYS_Z
        )
        assertEquals(TrainDoorMeshLayout.EXPECTED_TOTAL_BAYS, bays.size)
        val eastBays = bays.filter { it.side == "E" }.sortedBy { it.centerLocalZ }
        val westBays = bays.filter { it.side == "W" }.sortedBy { it.centerLocalZ }
        assertEquals(4, eastBays.size)
        assertEquals(4, westBays.size)

        val expectedZCenters = WorldChunkManager.DOORWAY_BAYS_Z.map { (it.first + it.second) * 0.5 }.sorted()
        for (i in 0..3) {
            assertEquals(TrainDoorMeshLayout.EXPECTED_TRIS_PER_BAY, eastBays[i].triangleCount)
            assertEquals(TrainDoorMeshLayout.EXPECTED_TRIS_PER_BAY, westBays[i].triangleCount)
            assertTrue(
                "East bay $i Z (${eastBays[i].centerLocalZ}) drifted from ${expectedZCenters[i]}",
                abs(eastBays[i].centerLocalZ - expectedZCenters[i].toFloat()) < 0.01f
            )
            assertTrue(
                "East bay $i must sit inside real pocket [1.70, 1.92], got x=${eastBays[i].centerLocalX}",
                eastBays[i].centerLocalX in 1.70f..1.92f
            )
            assertEquals("East bay $i width should match ~1.80 m opening", 1.795f, eastBays[i].widthZ, 0.03f)
        }
    }

    @Test
    fun testProceduralDoorFallbackHasFrameSealsAndRecessedGlassPane() {
        val spec = TrainDoorMeshLayout.buildProceduralDoorFallbackSpec(1.80f)
        assertEquals(5, spec.frameBoxes.size)
        assertEquals(3, spec.sealBoxes.size)
        val frameThickness = spec.frameBoxes.first().sx
        assertTrue(
            "Recessed window pane must be thinner than frame",
            spec.windowBox.sx < frameThickness
        )
        assertTrue(
            "Fallback pocket door localX must sit inside pocket clear of platform gap",
            TrainDoorMeshLayout.FALLBACK_DOOR_LOCAL_X_E in 1.74f..1.88f
        )
    }

    private data class Bounds6(val minX: Float, val maxX: Float, val minY: Float, val maxY: Float, val minZ: Float, val maxZ: Float)

    private fun computeGlbWorldBoundsFromNode0(bytes: ByteArray, json: String): Bounds6 {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val jsonLen = buf.getInt(12)
        val binStart = 20 + jsonLen + 8
        fun arr(key: String): String {
            val m = Regex(""""$key"\s*:\s*\[""").find(json)!!
            val s = m.range.last
            var d = 0
            for (i in s until json.length) {
                if (json[i] == '[') d++ else if (json[i] == ']') { d--; if (d == 0) return json.substring(s, i + 1) }
            }
            error("Unclosed $key")
        }
        fun objs(a: String): List<String> {
            val o = ArrayList<String>(); var d = 0; var s = -1
            for (i in a.indices) {
                if (a[i] == '{') { if (d == 0) s = i; d++ }
                else if (a[i] == '}') { d--; if (d == 0) o.add(a.substring(s, i + 1)) }
            }
            return o
        }
        val meshes = objs(arr("meshes"))
        val accessors = objs(arr("accessors"))
        val bvs = objs(arr("bufferViews"))
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (mesh in meshes) {
            for (m in Regex(""""POSITION"\s*:\s*(\d+)""").findAll(mesh)) {
                val acc = accessors[m.groupValues[1].toInt()]
                val bv = bvs[Regex(""""bufferView"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()]
                val accOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(acc)?.groupValues?.get(1)?.toInt() ?: 0
                val bvOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: 0
                val count = Regex(""""count"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
                val stride = Regex(""""byteStride"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: 12
                val base = binStart + bvOff + accOff
                for (i in 0 until count) {
                    val rx = buf.getFloat(base + i * stride)
                    val ry = buf.getFloat(base + i * stride + 4)
                    val rz = buf.getFloat(base + i * stride + 8)
                    val wx = rx; val wy = rz; val wz = -ry
                    if (wx < minX) minX = wx; if (wx > maxX) maxX = wx
                    if (wy < minY) minY = wy; if (wy > maxY) maxY = wy
                    if (wz < minZ) minZ = wz; if (wz > maxZ) maxZ = wz
                }
            }
        }
        return Bounds6(minX, maxX, minY, maxY, minZ, maxZ)
    }
}
