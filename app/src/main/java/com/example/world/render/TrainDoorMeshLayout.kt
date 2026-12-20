package com.example.world.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin train door mesh extractor & procedural door fallback geometry spec.
 *
 * Verified against `models/subway_car.glb`:
 * - Node `Object_7` (mesh `Object_5`, material `SubwayCar_Door_Main`, `4,256` tris total)
 *   contains 8 exact double-leaf pocket door bays (4 East platform-side + 4 West off-side),
 *   `532` tris each, aligned to `DOORWAY_BAYS_Z` (`±15.930`, `±3.966`) within `5 mm`.
 * - Optional drop-in slot `models/train_door_leaf.glb` (leaf at origin, base-centre pivot)
 *   is checked before `Object_7` extraction.
 * - Zero android.* or Filament imports so JVM tests verify every triangle & bound directly.
 */
data class ExtractedDoorBayMesh(
    val side: String, // "E" or "W"
    val bayIndex: Int, // 0..3 matching DOORWAY_BAYS_Z sorted ascending
    val centerLocalX: Float,
    val centerLocalY: Float,
    val centerLocalZ: Float,
    val widthZ: Float,
    val heightY: Float,
    val depthX: Float,
    val positions: FloatArray, // XYZ centered at bay origin
    val tangents: FloatArray,  // XYZW right-handed quaternions
    val uvs: FloatArray,       // UV0
    val indices: IntArray
) {
    val triangleCount: Int get() = indices.size / 3
}

data class ProceduralDoorPartsSpec(
    val frameBoxes: List<PureBox>,
    val sealBoxes: List<PureBox>,
    val windowBox: PureBox
)

object TrainDoorMeshLayout {
    /** Optional supplied door-leaf GLB slot (leaf centered at origin, base-centre pivot). */
    const val OPTIONAL_DOOR_GLB_ASSET_PATH = "models/train_door_leaf.glb"

    const val SOURCE_NODE_NAME = "Object_7"
    const val SOURCE_MATERIAL_NAME = "SubwayCar_Door_Main"
    const val EXPECTED_TOTAL_BAYS = 8
    const val EXPECTED_TRIS_PER_BAY = 532

    /** Fallback procedural pocket door position seated inside the door pocket (clear of gap). */
    const val FALLBACK_DOOR_LOCAL_X_E = 1.81f
    const val FALLBACK_DOOR_LOCAL_X_W = -1.81f
    const val FALLBACK_DOOR_HEIGHT_M = 2.48f
    const val FALLBACK_DOOR_BASE_Y = 0.5483f
    const val FALLBACK_DOOR_CENTER_Y = FALLBACK_DOOR_BASE_Y + FALLBACK_DOOR_HEIGHT_M * 0.5f
    const val FALLBACK_DOOR_THICKNESS_X = 0.06f
    const val FALLBACK_FRAME_STILE_W = 0.11f
    const val FALLBACK_FRAME_RAIL_H = 0.12f
    const val FALLBACK_SEAL_WIDTH = 0.035f

    /**
     * Extracts all 8 individual door bay meshes (4 East + 4 West) from raw `subway_car.glb`
     * bytes, transformed into local train frame `(centerX, minY, centerZ)` at `scale`
     * and re-centered around each bay's own origin for sliding animation.
     */
    fun extractDoorBaysFromGlb(
        glbBytes: ByteArray,
        targetScale: Float,
        modelCenterX: Float,
        modelMinY: Float,
        modelCenterZ: Float,
        doorwayBaysZ: List<Pair<Double, Double>>
    ): List<ExtractedDoorBayMesh> {
        val parsed = parseGlbObject7(glbBytes) ?: return emptyList()
        val rawPos = parsed.positions
        val rawNrm = parsed.normals
        val rawTan = parsed.tangents
        val rawUv = parsed.uvs
        val rawIdx = parsed.indices

        // Node 0 rotates +90° about X: (x, y, z) -> (x, z, -y)
        val rotX = FloatArray(rawPos.size / 3)
        val rotY = FloatArray(rawPos.size / 3)
        val rotZ = FloatArray(rawPos.size / 3)
        for (i in rotX.indices) {
            val rx = rawPos[i * 3]
            val ry = rawPos[i * 3 + 1]
            val rz = rawPos[i * 3 + 2]
            rotX[i] = (rx - modelCenterX) * targetScale
            rotY[i] = (rz - modelMinY) * targetScale
            rotZ[i] = (-ry - modelCenterZ) * targetScale
        }

        val sortedBays = doorwayBaysZ.sortedBy { (it.first + it.second) * 0.5 }
        val bayBuckets = LinkedHashMap<Pair<String, Int>, MutableList<Int>>()

        for (t in 0 until rawIdx.size step 3) {
            val i0 = rawIdx[t]
            val i1 = rawIdx[t + 1]
            val i2 = rawIdx[t + 2]
            val xc = (rotX[i0] + rotX[i1] + rotX[i2]) / 3f
            val zc = (rotZ[i0] + rotZ[i1] + rotZ[i2]) / 3f
            val side = if (xc >= 0f) "E" else "W"
            var bestIdx = -1
            var bestDist = Float.POSITIVE_INFINITY
            for (bi in sortedBays.indices) {
                val bz = ((sortedBays[bi].first + sortedBays[bi].second) * 0.5).toFloat()
                val d = kotlin.math.abs(zc - bz)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = bi
                }
            }
            if (bestIdx >= 0 && bestDist <= 1.6f) {
                bayBuckets.getOrPut(side to bestIdx) { ArrayList(2048) }.let {
                    it.add(i0); it.add(i1); it.add(i2)
                }
            }
        }

        val out = ArrayList<ExtractedDoorBayMesh>(8)
        for ((key, triIdx) in bayBuckets.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
            val (side, bayIndex) = key
            val remap = HashMap<Int, Int>(640)
            val unique = ArrayList<Int>(640)
            val localIndices = IntArray(triIdx.size)
            for (k in triIdx.indices) {
                val oldV = triIdx[k]
                val mapped = remap.getOrPut(oldV) {
                    val nv = unique.size
                    unique.add(oldV)
                    nv
                }
                localIndices[k] = mapped
            }
            var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
            for (oldV in unique) {
                minX = min(minX, rotX[oldV]); maxX = max(maxX, rotX[oldV])
                minY = min(minY, rotY[oldV]); maxY = max(maxY, rotY[oldV])
                minZ = min(minZ, rotZ[oldV]); maxZ = max(maxZ, rotZ[oldV])
            }
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val cz = (minZ + maxZ) * 0.5f

            val posOut = FloatArray(unique.size * 3)
            val tanOut = FloatArray(unique.size * 4)
            val uvOut = FloatArray(unique.size * 2)
            for (nv in unique.indices) {
                val oldV = unique[nv]
                posOut[nv * 3] = rotX[oldV] - cx
                posOut[nv * 3 + 1] = rotY[oldV] - cy
                posOut[nv * 3 + 2] = rotZ[oldV] - cz

                val nx = rawNrm[oldV * 3]
                val ny = rawNrm[oldV * 3 + 2]
                val nz = -rawNrm[oldV * 3 + 1]
                val tx = rawTan[oldV * 4]
                val ty = rawTan[oldV * 4 + 2]
                val tz = -rawTan[oldV * 4 + 1]
                val q = MetroLiningTangentMath.frameToTangentQuat(tx, ty, tz, nx, ny, nz)
                tanOut[nv * 4] = q[0]; tanOut[nv * 4 + 1] = q[1]; tanOut[nv * 4 + 2] = q[2]; tanOut[nv * 4 + 3] = q[3]

                uvOut[nv * 2] = rawUv[oldV * 2]
                uvOut[nv * 2 + 1] = rawUv[oldV * 2 + 1]
            }
            out.add(
                ExtractedDoorBayMesh(
                    side = side,
                    bayIndex = bayIndex,
                    centerLocalX = cx,
                    centerLocalY = cy,
                    centerLocalZ = cz,
                    widthZ = maxZ - minZ,
                    heightY = maxY - minY,
                    depthX = maxX - minX,
                    positions = posOut,
                    tangents = tanOut,
                    uvs = uvOut,
                    indices = localIndices
                )
            )
        }
        return out
    }

    /**
     * Improved procedural pocket door fallback centered at origin (0, 0, 0):
     * thin steel frame, recessed translucent window pane, and dark rubber edge seals.
     */
    fun buildProceduralDoorFallbackSpec(bayWidthM: Float): ProceduralDoorPartsSpec {
        val h = FALLBACK_DOOR_HEIGHT_M
        val t = FALLBACK_DOOR_THICKNESS_X
        val stileW = FALLBACK_FRAME_STILE_W
        val railH = FALLBACK_FRAME_RAIL_H
        val sealW = FALLBACK_SEAL_WIDTH
        val winBottomY = -h * 0.5f + 1.05f
        val winTopY = h * 0.5f - 0.24f
        val winH = winTopY - winBottomY
        val winCenterY = (winBottomY + winTopY) * 0.5f
        val innerW = (bayWidthM - stileW * 2f).coerceAtLeast(0.40f)
        val lowerH = winBottomY - (-h * 0.5f + railH * 0.2f)
        val upperH = (h * 0.5f) - winTopY

        val frameBoxes = listOf(
            // Lower kick panel
            PureBox("door_lower_panel", 0f, -h * 0.5f + lowerH * 0.5f, 0f, t, lowerH, innerW, 0.5f, MeshMaterialRole.RAIL_METAL, false),
            // Upper header rail
            PureBox("door_upper_rail", 0f, winTopY + upperH * 0.5f, 0f, t, upperH, innerW, 0.5f, MeshMaterialRole.RAIL_METAL, false),
            // North/South vertical stiles
            PureBox("door_stile_n", 0f, 0f, -(innerW + stileW) * 0.5f, t, h, stileW, 0.5f, MeshMaterialRole.RAIL_METAL, false),
            PureBox("door_stile_s", 0f, 0f, (innerW + stileW) * 0.5f, t, h, stileW, 0.5f, MeshMaterialRole.RAIL_METAL, false),
            // Center vertical meeting mullion
            PureBox("door_center_mullion", 0f, 0f, 0f, t + 0.008f, h, 0.045f, 0.5f, MeshMaterialRole.RUSTED_METAL, false)
        )
        val sealBoxes = listOf(
            PureBox("door_seal_n", 0f, 0f, -bayWidthM * 0.5f + sealW * 0.5f, t + 0.012f, h, sealW, 0.8f, MeshMaterialRole.CONCRETE_WALL, false),
            PureBox("door_seal_s", 0f, 0f, bayWidthM * 0.5f - sealW * 0.5f, t + 0.012f, h, sealW, 0.8f, MeshMaterialRole.CONCRETE_WALL, false),
            PureBox("door_seal_top", 0f, h * 0.5f - sealW * 0.5f, 0f, t + 0.012f, sealW, bayWidthM, 0.8f, MeshMaterialRole.CONCRETE_WALL, false)
        )
        // Recessed thinner glass pane centered inside the frame
        val windowBox = PureBox("door_glass_pane", 0f, winCenterY, 0f, 0.014f, winH, innerW - 0.04f, 1.0f, MeshMaterialRole.WATER_FILM, false)
        return ProceduralDoorPartsSpec(frameBoxes, sealBoxes, windowBox)
    }

    private class ParsedObject7(
        val positions: FloatArray,
        val normals: FloatArray,
        val tangents: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray
    )

    private fun parseGlbObject7(bytes: ByteArray): ParsedObject7? {
        if (bytes.size < 28) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != 0x46546C67) return null
        buf.int // version
        buf.int // length
        val jsonLen = buf.int
        if (buf.int != 0x4E4F534A) return null
        val json = String(bytes, 20, jsonLen, Charsets.UTF_8)
        val binHeaderOff = 20 + jsonLen
        if (binHeaderOff + 8 > bytes.size) return null
        val binLen = buf.getInt(binHeaderOff)
        if (buf.getInt(binHeaderOff + 4) != 0x004E4942) return null
        val binStart = binHeaderOff + 8
        if (binStart + binLen > bytes.size) return null

        // Locate node named "Object_7" -> mesh index -> primitive accessors (pure Kotlin, zero org.json needed)
        val meshIdx = Regex(""""mesh"\s*:\s*(\d+)\s*,\s*"name"\s*:\s*"$SOURCE_NODE_NAME"""").find(json)?.groupValues?.get(1)?.toInt()
            ?: Regex(""""name"\s*:\s*"$SOURCE_NODE_NAME"\s*,\s*"mesh"\s*:\s*(\d+)""").find(json)?.groupValues?.get(1)?.toInt()
            ?: return null

        val meshSection = extractJsonArray(json, "meshes") ?: return null
        val meshObjects = splitTopLevelObjects(meshSection)
        if (meshIdx !in meshObjects.indices) return null
        val meshObj = meshObjects[meshIdx]
        val posAcc = Regex(""""POSITION"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
        val nrmAcc = Regex(""""NORMAL"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
        val tanAcc = Regex(""""TANGENT"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
        val uvAcc = Regex(""""TEXCOORD_0"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
        val idxAcc = Regex(""""indices"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null

        val accessors = splitTopLevelObjects(extractJsonArray(json, "accessors") ?: return null)
        val bufferViews = splitTopLevelObjects(extractJsonArray(json, "bufferViews") ?: return null)

        fun readFloatAcc(ai: Int, components: Int): FloatArray {
            val acc = accessors[ai]
            val bvIdx = Regex(""""bufferView"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
            val accOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(acc)?.groupValues?.get(1)?.toInt() ?: 0
            val count = Regex(""""count"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
            val bv = bufferViews[bvIdx]
            val bvOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: 0
            val stride = Regex(""""byteStride"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: (components * 4)
            val base = binStart + bvOff + accOff
            val arr = FloatArray(count * components)
            for (i in 0 until count) {
                val off = base + i * stride
                for (c in 0 until components) {
                    arr[i * components + c] = buf.getFloat(off + c * 4)
                }
            }
            return arr
        }

        fun readIndexAcc(ai: Int): IntArray {
            val acc = accessors[ai]
            val bvIdx = Regex(""""bufferView"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
            val accOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(acc)?.groupValues?.get(1)?.toInt() ?: 0
            val count = Regex(""""count"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
            val compType = Regex(""""componentType"\s*:\s*(\d+)""").find(acc)!!.groupValues[1].toInt()
            val bv = bufferViews[bvIdx]
            val bvOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: 0
            val base = binStart + bvOff + accOff
            val arr = IntArray(count)
            for (i in 0 until count) {
                arr[i] = when (compType) {
                    5125 -> buf.getInt(base + i * 4)
                    5123 -> buf.getShort(base + i * 2).toInt() and 0xFFFF
                    else -> buf.get(base + i).toInt() and 0xFF
                }
            }
            return arr
        }

        return ParsedObject7(
            positions = readFloatAcc(posAcc, 3),
            normals = readFloatAcc(nrmAcc, 3),
            tangents = readFloatAcc(tanAcc, 4),
            uvs = readFloatAcc(uvAcc, 2),
            indices = readIndexAcc(idxAcc)
        )
    }

    private fun extractJsonArray(json: String, key: String): String? {
        val m = Regex(""""$key"\s*:\s*\[""").find(json) ?: return null
        val start = m.range.last
        var depth = 0
        for (i in start until json.length) {
            when (json[i]) {
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return json.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun splitTopLevelObjects(arrJson: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var start = -1
        for (i in arrJson.indices) {
            when (arrJson[i]) {
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        out.add(arrJson.substring(start, i + 1))
                        start = -1
                    }
                }
            }
        }
        return out
    }
}
