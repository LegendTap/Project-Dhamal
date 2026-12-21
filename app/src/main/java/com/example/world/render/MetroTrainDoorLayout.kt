package com.example.world.render

import com.example.world.MetroTrainGeometrySpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Pure-Kotlin runtime GLB splitter for `metro_train.glb` doors & door glass:
 * - Splits `train_PuertasLaterales` (21,376 tris) into 16 doorway bays x 2 sliding leaves = 32 leaf
 *   meshes (exact 668 tris per leaf, 0 straddling triangles across bay centers).
 * - Splits `train_glass` (7,216 tris) into 32 matching doorway glass panes (12 tris each = 384 tris)
 *   plus fixed glass (6,784 tris, stripping the two 12-tri cab partition door glass panes AND both
 *   12-tri inter-car gangway door glass panes while keeping both outer storm door windows,
 *   windshields, and car-end flanking windows).
 * - Filters `train_PuertaDelantera` (26,432 tris) to omit the 2 gangway doors (8,992 tris) AND both
 *   cab partition doors (-Z: 4,224 tris, +Z: 4,224 tris), preserving BOTH outer end storm doors
 *   (8,992 tris kept).
 * - Extracts embedded PNG/JPEG texture payloads by glTF material name so Filament uploads use
 *   dedicated MaterialBuilder shaders instead of reusing UbershaderProvider MaterialInstances.
 */
enum class TrainGlassMode(val spec: TrainGlassSpec) {
    CLEAR(
        TrainGlassSpec(
            blendingModeName = "FADE",
            baseColorR = 0.015f,
            baseColorG = 0.022f,
            baseColorB = 0.026f,
            alpha = 0.10f,
            metallic = 0.0f,
            roughness = 0.045f,
            reflectance = 0.32f,
            doubleSided = false,
            depthWrite = false
        )
    ),
    LIGHT(
        TrainGlassSpec(
            blendingModeName = "FADE",
            baseColorR = 0.025f,
            baseColorG = 0.036f,
            baseColorB = 0.042f,
            alpha = 0.16f,
            metallic = 0.0f,
            roughness = 0.06f,
            reflectance = 0.38f,
            doubleSided = false,
            depthWrite = false
        )
    ),
    CURRENT(
        TrainGlassSpec(
            blendingModeName = "FADE",
            baseColorR = 0.04f,
            baseColorG = 0.06f,
            baseColorB = 0.07f,
            alpha = 0.28f,
            metallic = 0.0f,
            roughness = 0.08f,
            reflectance = 0.50f,
            doubleSided = true,
            depthWrite = false
        )
    );

    fun next(): TrainGlassMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class TrainGlassSpec(
    val blendingModeName: String,
    val baseColorR: Float,
    val baseColorG: Float,
    val baseColorB: Float,
    val alpha: Float,
    val metallic: Float,
    val roughness: Float,
    val reflectance: Float,
    val doubleSided: Boolean,
    val depthWrite: Boolean
) {
    fun effectiveAlphaForFaces(faceCount: Int): Float {
        if (faceCount <= 0) return 0f
        var trans = 1.0
        repeat(faceCount) { trans *= (1.0 - alpha.toDouble()) }
        return (1.0 - trans).toFloat()
    }

    /** Effective alpha when looking through one closed glass pane (2 faces if doubleSided, 1 if single-sided). */
    val singlePaneEffectiveAlpha: Float
        get() = effectiveAlphaForFaces(if (doubleSided) 2 else 1)

    /** Effective alpha when looking straight across the car through two opposite glass panes. */
    val twoPaneEffectiveAlpha: Float
        get() = effectiveAlphaForFaces(if (doubleSided) 4 else 2)
}

data class MetroDoorLeafMesh(
    val side: String,       // "E" (+X platform side) or "W" (-X cave side)
    val bayIndex: Int,      // 0..7 matching MetroTrainGeometrySpec.DOORWAY_BAYS_Z
    val leafSign: Int,      // -1 (north / -Z leaf) or +1 (south / +Z leaf)
    val centerLocalX: Float,
    val centerLocalY: Float,
    val centerLocalZ: Float,
    val widthZ: Float,
    val heightY: Float,
    val depthX: Float,
    val positions: FloatArray, // XYZ centered at leaf origin
    val tangents: FloatArray,  // XYZW right-handed quaternions
    val uvs: FloatArray,       // UV0
    val indices: IntArray
) {
    val triangleCount: Int get() = indices.size / 3
    val slidesWhenDocked: Boolean get() = side == "E"
    val maxOpenDeltaZ: Float get() = leafSign * MetroTrainGeometrySpec.DOOR_SLIDE_TRAVEL_M.toFloat()
}

data class MetroFilteredDoorMesh(
    val name: String,
    val positions: FloatArray,
    val tangents: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val strippedGangwayTris: Int,
    val strippedCabNegTris: Int,
    val strippedCabPosTris: Int,
    val keptOuterEndTris: Int,
    val keptCabPosTris: Int
) {
    val triangleCount: Int get() = indices.size / 3
}

data class MetroSplitGlassResult(
    val doorGlassLeaves: List<MetroDoorLeafMesh>,
    val fixedGlassPositions: FloatArray,
    val fixedGlassTangents: FloatArray,
    val fixedGlassUvs: FloatArray,
    val fixedGlassIndices: IntArray,
    val strippedCabNegGlassTris: Int,
    val strippedCabPosGlassTris: Int,
    val strippedGangwayNegGlassTris: Int,
    val strippedGangwayPosGlassTris: Int
) {
    val doorGlassTotalTris: Int get() = doorGlassLeaves.sumOf { it.triangleCount }
    val fixedGlassTriangleCount: Int get() = fixedGlassIndices.size / 3
}

data class GlbMaterialTextures(
    val materialName: String,
    val baseColorBytes: ByteArray,
    val normalBytes: ByteArray?,
    val metallicRoughnessBytes: ByteArray?,
    val alphaCutoff: Float
)

data class DoorPocketClearanceReport(
    val leavesChecked: Int,
    val adjacentOverlapCount: Int,
    val endOverhangCount: Int,
    val minAdjacentOpenGapM: Float,
    val minEndMarginM: Float
) {
    val allClear: Boolean get() = adjacentOverlapCount == 0 && endOverhangCount == 0
}

object MetroTrainDoorLayout {
    const val SIDE_DOORS_NODE_NAME = "train_PuertasLaterales"
    const val SIDE_DOORS_MATERIAL_NAME = "PuertasLaterales"
    const val END_DOORS_NODE_NAME = "train_PuertaDelantera"
    const val END_DOORS_MATERIAL_NAME = "PuertaDelantera"
    const val GLASS_NODE_NAME = "train_glass"

    const val EXPECTED_BAYS_PER_SIDE = 8
    const val EXPECTED_TOTAL_LEAVES = 32
    const val EXPECTED_SIDE_TOTAL_TRIS = 21_376
    const val EXPECTED_TRIS_PER_LEAF = 668
    const val EXPECTED_DOOR_GLASS_TRIS_PER_LEAF = 12
    const val EXPECTED_DOOR_GLASS_TOTAL_TRIS = 384
    const val EXPECTED_STRIPPED_GANGWAY_GLASS_TRIS = 24
    const val EXPECTED_FIXED_GLASS_TRIS = 6_784
    const val EXPECTED_GLASS_TOTAL_TRIS = 7_216
    const val EXPECTED_END_DOORS_TOTAL_TRIS = 26_432
    const val EXPECTED_KEPT_END_DOORS_TRIS = 8_992

    /** Splits `train_PuertasLaterales` into 32 individual sliding leaf meshes (8 bays x 2 sides x 2 leaves). */
    fun extractSlidingDoorLeaves(
        glbBytes: ByteArray,
        doorwayBaysZ: List<Pair<Double, Double>> = MetroTrainGeometrySpec.DOORWAY_BAYS_Z
    ): List<MetroDoorLeafMesh> {
        val parsed = parseGlbMeshByNodeName(glbBytes, SIDE_DOORS_NODE_NAME) ?: return emptyList()
        val sortedBays = doorwayBaysZ.sortedBy { (it.first + it.second) * 0.5 }
        val buckets = LinkedHashMap<Triple<String, Int, Int>, MutableList<Int>>()

        val pos = parsed.positions
        val idx = parsed.indices
        for (t in 0 until idx.size step 3) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            val xc = (pos[i0 * 3] + pos[i1 * 3] + pos[i2 * 3]) / 3f
            val zc = (pos[i0 * 3 + 2] + pos[i1 * 3 + 2] + pos[i2 * 3 + 2]) / 3f
            val side = if (xc >= 0f) "E" else "W"
            val (bestBay, bestDist) = nearestBay(zc, sortedBays)
            if (bestBay < 0 || bestDist > 1.5f) continue
            val bayCenter = ((sortedBays[bestBay].first + sortedBays[bestBay].second) * 0.5).toFloat()
            val leafSign = if (zc < bayCenter) -1 else 1
            buckets.getOrPut(Triple(side, bestBay, leafSign)) { ArrayList(2048) }.let {
                it.add(i0); it.add(i1); it.add(i2)
            }
        }
        return buildLeafList(parsed, buckets)
    }

    /**
     * Splits `train_glass` into 32 paired doorway glass panes (12 tris each) plus fixed glass
     * with both cab partition door glass panes AND both inter-car gangway door glass panes removed.
     * Preserves flanking car-end fixed windows (|X| in 0.72..1.57) and outer storm door glass.
     */
    fun extractSplitTrainGlass(
        glbBytes: ByteArray,
        doorwayBaysZ: List<Pair<Double, Double>> = MetroTrainGeometrySpec.DOORWAY_BAYS_Z
    ): MetroSplitGlassResult? {
        val parsed = parseGlbMeshByNodeName(glbBytes, GLASS_NODE_NAME) ?: return null
        val sortedBays = doorwayBaysZ.sortedBy { (it.first + it.second) * 0.5 }
        val doorBuckets = LinkedHashMap<Triple<String, Int, Int>, MutableList<Int>>()
        val fixedIdx = ArrayList<Int>(parsed.indices.size)
        var strippedCabNeg = 0
        var strippedCabPos = 0
        var strippedGangwayNeg = 0
        var strippedGangwayPos = 0

        val gangwayNegRange = MetroTrainGeometrySpec.GANGWAY_DOOR_STRIP_Z_RANGES[0]
        val gangwayPosRange = MetroTrainGeometrySpec.GANGWAY_DOOR_STRIP_Z_RANGES[1]

        val pos = parsed.positions
        val idx = parsed.indices
        for (t in 0 until idx.size step 3) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            val xc = (pos[i0 * 3] + pos[i1 * 3] + pos[i2 * 3]) / 3f
            val yc = (pos[i0 * 3 + 1] + pos[i1 * 3 + 1] + pos[i2 * 3 + 1]) / 3f
            val zc = (pos[i0 * 3 + 2] + pos[i1 * 3 + 2] + pos[i2 * 3 + 2]) / 3f
            val zcd = zc.toDouble()

            val absX = abs(xc)
            if (absX in 1.70f..1.95f && yc in 0.14f..2.52f) {
                val (bestBay, bestDist) = nearestBay(zc, sortedBays)
                if (bestBay >= 0 && bestDist <= 0.85f) {
                    val bayCenter = ((sortedBays[bestBay].first + sortedBays[bestBay].second) * 0.5).toFloat()
                    val side = if (xc >= 0f) "E" else "W"
                    val leafSign = if (zc < bayCenter) -1 else 1
                    doorBuckets.getOrPut(Triple(side, bestBay, leafSign)) { ArrayList(36) }.let {
                        it.add(i0); it.add(i1); it.add(i2)
                    }
                    continue
                }
            }
            if (absX <= 0.40f && zc in -22.35f..-22.14f) {
                strippedCabNeg++
                continue
            }
            if (absX <= 0.40f && zc in 22.14f..22.35f) {
                strippedCabPos++
                continue
            }
            if (absX <= 0.40f && yc in 0.13f..2.60f && zcd in gangwayNegRange) {
                strippedGangwayNeg++
                continue
            }
            if (absX <= 0.40f && yc in 0.13f..2.60f && zcd in gangwayPosRange) {
                strippedGangwayPos++
                continue
            }
            fixedIdx.add(i0); fixedIdx.add(i1); fixedIdx.add(i2)
        }
        val fixedBuilt = buildCenteredSubmesh(parsed, fixedIdx, recenter = false)
        return MetroSplitGlassResult(
            doorGlassLeaves = buildLeafList(parsed, doorBuckets),
            fixedGlassPositions = fixedBuilt.positions,
            fixedGlassTangents = fixedBuilt.tangents,
            fixedGlassUvs = fixedBuilt.uvs,
            fixedGlassIndices = fixedBuilt.indices,
            strippedCabNegGlassTris = strippedCabNeg,
            strippedCabPosGlassTris = strippedCabPos,
            strippedGangwayNegGlassTris = strippedGangwayNeg,
            strippedGangwayPosGlassTris = strippedGangwayPos
        )
    }

    /**
     * Filters `train_PuertaDelantera` to omit both inter-car gangway doors and both (-Z & +Z)
     * cab partition doors, preserving BOTH outer nose/tail storm doors closed.
     */
    fun extractFilteredEndDoors(
        glbBytes: ByteArray,
        stripCabNegPartition: Boolean = MetroTrainGeometrySpec.OPEN_CAB_NEG_PARTITION_DOOR,
        stripCabPosPartition: Boolean = MetroTrainGeometrySpec.OPEN_CAB_POS_PARTITION_DOOR
    ): MetroFilteredDoorMesh? {
        val parsed = parseGlbMeshByNodeName(glbBytes, END_DOORS_NODE_NAME) ?: return null
        val pos = parsed.positions
        val idx = parsed.indices
        val kept = ArrayList<Int>(idx.size)
        var strippedGangway = 0
        var strippedCabNeg = 0
        var strippedCabPos = 0
        var keptOuterEnd = 0
        var keptCabPos = 0

        for (t in 0 until idx.size step 3) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            val zc = ((pos[i0 * 3 + 2] + pos[i1 * 3 + 2] + pos[i2 * 3 + 2]) / 3f).toDouble()

            val inGangway = MetroTrainGeometrySpec.GANGWAY_DOOR_STRIP_Z_RANGES.any { zc in it }
            val inCabNeg = zc in MetroTrainGeometrySpec.CAB_NEG_PARTITION_STRIP_Z_RANGE
            val inCabPos = zc in MetroTrainGeometrySpec.CAB_POS_PARTITION_STRIP_Z_RANGE

            when {
                inGangway -> strippedGangway++
                inCabNeg && stripCabNegPartition -> strippedCabNeg++
                inCabPos && stripCabPosPartition -> strippedCabPos++
                inCabPos -> {
                    keptCabPos++
                    kept.add(i0); kept.add(i1); kept.add(i2)
                }
                else -> {
                    keptOuterEnd++
                    kept.add(i0); kept.add(i1); kept.add(i2)
                }
            }
        }
        val built = buildCenteredSubmesh(parsed, kept, recenter = false)
        return MetroFilteredDoorMesh(
            name = "train_PuertaDelantera_filtered",
            positions = built.positions,
            tangents = built.tangents,
            uvs = built.uvs,
            indices = built.indices,
            strippedGangwayTris = strippedGangway,
            strippedCabNegTris = strippedCabNeg,
            strippedCabPosTris = strippedCabPos,
            keptOuterEndTris = keptOuterEnd,
            keptCabPosTris = keptCabPos
        )
    }

    /** Extracts embedded PNG/JPEG texture payloads for a named glTF material inside the GLB binary. */
    fun extractMaterialTextures(glbBytes: ByteArray, materialName: String): GlbMaterialTextures? {
        val header = parseGlbHeader(glbBytes) ?: return null
        val json = header.json
        val materials = splitTopLevelObjects(extractJsonArray(json, "materials") ?: return null)
        val mat = materials.firstOrNull {
            Regex(""""name"\s*:\s*"${Regex.escape(materialName)}"""").containsMatchIn(it)
        } ?: return null
        val textures = splitTopLevelObjects(extractJsonArray(json, "textures") ?: return null)
        val images = splitTopLevelObjects(extractJsonArray(json, "images") ?: return null)
        val bufferViews = splitTopLevelObjects(extractJsonArray(json, "bufferViews") ?: return null)

        fun readImageBytesForKey(regex: Regex): ByteArray? {
            val texIdx = regex.find(mat)?.groupValues?.get(1)?.toInt() ?: return null
            if (texIdx !in textures.indices) return null
            val imgIdx = Regex(""""source"\s*:\s*(\d+)""").find(textures[texIdx])?.groupValues?.get(1)?.toInt()
                ?: return null
            if (imgIdx !in images.indices) return null
            val bvIdx = Regex(""""bufferView"\s*:\s*(\d+)""").find(images[imgIdx])?.groupValues?.get(1)?.toInt()
                ?: return null
            if (bvIdx !in bufferViews.indices) return null
            val bv = bufferViews[bvIdx]
            val bvOff = Regex(""""byteOffset"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: 0
            val bvLen = Regex(""""byteLength"\s*:\s*(\d+)""").find(bv)?.groupValues?.get(1)?.toInt() ?: return null
            val start = header.binStart + bvOff
            if (start < 0 || start + bvLen > glbBytes.size) return null
            return glbBytes.copyOfRange(start, start + bvLen)
        }

        val baseBytes = readImageBytesForKey(Regex(""""baseColorTexture"\s*:\s*\{\s*"index"\s*:\s*(\d+)"""))
            ?: return null
        val normalBytes = readImageBytesForKey(Regex(""""normalTexture"\s*:\s*\{\s*"index"\s*:\s*(\d+)"""))
        val mrBytes = readImageBytesForKey(Regex(""""metallicRoughnessTexture"\s*:\s*\{\s*"index"\s*:\s*(\d+)"""))
        val cutoff = Regex(""""alphaCutoff"\s*:\s*([0-9.eE+-]+)""").find(mat)?.groupValues?.get(1)?.toFloatOrNull()
            ?: MetroTrainGeometrySpec.DOOR_MASK_CUTOFF
        return GlbMaterialTextures(materialName, baseBytes, normalBytes, mrBytes, cutoff)
    }

    /** Verifies every open sliding leaf stays inside car ends and never overlaps its neighbour's open leaf. */
    fun validatePocketSlideClearance(
        leaves: List<MetroDoorLeafMesh>,
        halfLengthZ: Double = MetroTrainGeometrySpec.HALF_LENGTH_Z
    ): DoorPocketClearanceReport {
        var overlaps = 0
        var overhangs = 0
        var minGap = Float.POSITIVE_INFINITY
        var minEndMargin = Float.POSITIVE_INFINITY
        val endLimit = halfLengthZ.toFloat()

        for (side in listOf("E", "W")) {
            val sideLeaves = leaves.filter { it.side == side }
                .sortedBy { it.centerLocalZ + it.maxOpenDeltaZ }
            for (leaf in sideLeaves) {
                val openMinZ = leaf.centerLocalZ + leaf.maxOpenDeltaZ - leaf.widthZ * 0.5f
                val openMaxZ = leaf.centerLocalZ + leaf.maxOpenDeltaZ + leaf.widthZ * 0.5f
                val m = min(openMinZ - (-endLimit), endLimit - openMaxZ)
                if (m < minEndMargin) minEndMargin = m
                if (m < 0f) overhangs++
            }
            for (i in 0 until sideLeaves.size - 1) {
                val a = sideLeaves[i]
                val b = sideLeaves[i + 1]
                val gap = (b.centerLocalZ + b.maxOpenDeltaZ - b.widthZ * 0.5f) -
                    (a.centerLocalZ + a.maxOpenDeltaZ + a.widthZ * 0.5f)
                if (gap < minGap) minGap = gap
                if (gap < -0.001f) overlaps++
            }
        }
        return DoorPocketClearanceReport(
            leavesChecked = leaves.size,
            adjacentOverlapCount = overlaps,
            endOverhangCount = overhangs,
            minAdjacentOpenGapM = if (minGap.isFinite()) minGap else 0f,
            minEndMarginM = if (minEndMargin.isFinite()) minEndMargin else 0f
        )
    }

    private fun nearestBay(zc: Float, sortedBays: List<Pair<Double, Double>>): Pair<Int, Float> {
        var bestBay = -1
        var bestDist = Float.POSITIVE_INFINITY
        for (bi in sortedBays.indices) {
            val center = ((sortedBays[bi].first + sortedBays[bi].second) * 0.5).toFloat()
            val d = abs(zc - center)
            if (d < bestDist) {
                bestDist = d
                bestBay = bi
            }
        }
        return bestBay to bestDist
    }

    private fun buildLeafList(
        parsed: ParsedGlbMesh,
        buckets: Map<Triple<String, Int, Int>, MutableList<Int>>
    ): List<MetroDoorLeafMesh> {
        val out = ArrayList<MetroDoorLeafMesh>(buckets.size)
        val sortedKeys = buckets.keys.sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
        for (key in sortedKeys) {
            val (side, bayIndex, leafSign) = key
            val built = buildCenteredSubmesh(parsed, buckets.getValue(key), recenter = true)
            out.add(
                MetroDoorLeafMesh(
                    side = side,
                    bayIndex = bayIndex,
                    leafSign = leafSign,
                    centerLocalX = built.cx,
                    centerLocalY = built.cy,
                    centerLocalZ = built.cz,
                    widthZ = built.maxZ - built.minZ,
                    heightY = built.maxY - built.minY,
                    depthX = built.maxX - built.minX,
                    positions = built.positions,
                    tangents = built.tangents,
                    uvs = built.uvs,
                    indices = built.indices
                )
            )
        }
        return out
    }

    /** Generates a unit tangent perpendicular to normal (used because metro_train.glb lacks TANGENT). */
    private fun orthogonalTangentForNormal(nx: Float, ny: Float, nz: Float): FloatArray {
        val ax = if (abs(ny) < 0.9f) 0f else 1f
        val ay = if (abs(ny) < 0.9f) 1f else 0f
        return floatArrayOf(ay * nz, -ax * nz, ax * ny - ay * nx)
    }

    private class BuiltSubmesh(
        val cx: Float, val cy: Float, val cz: Float,
        val minX: Float, val maxX: Float,
        val minY: Float, val maxY: Float,
        val minZ: Float, val maxZ: Float,
        val positions: FloatArray,
        val tangents: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray
    )

    private fun buildCenteredSubmesh(
        parsed: ParsedGlbMesh,
        triIdx: List<Int>,
        recenter: Boolean
    ): BuiltSubmesh {
        val remap = HashMap<Int, Int>(triIdx.size / 2 + 16)
        val unique = ArrayList<Int>(triIdx.size / 2 + 16)
        val localIndices = IntArray(triIdx.size)
        for (k in triIdx.indices) {
            val oldV = triIdx[k]
            localIndices[k] = remap.getOrPut(oldV) {
                val nv = unique.size
                unique.add(oldV)
                nv
            }
        }
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        val srcPos = parsed.positions
        for (oldV in unique) {
            val x = srcPos[oldV * 3]; val y = srcPos[oldV * 3 + 1]; val z = srcPos[oldV * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val cx = if (recenter) (minX + maxX) * 0.5f else 0f
        val cy = if (recenter) (minY + maxY) * 0.5f else 0f
        val cz = if (recenter) (minZ + maxZ) * 0.5f else 0f

        val posOut = FloatArray(unique.size * 3)
        val tanOut = FloatArray(unique.size * 4)
        val uvOut = FloatArray(unique.size * 2)
        val srcNrm = parsed.normals
        val srcUv = parsed.uvs
        for (nv in unique.indices) {
            val oldV = unique[nv]
            posOut[nv * 3] = srcPos[oldV * 3] - cx
            posOut[nv * 3 + 1] = srcPos[oldV * 3 + 1] - cy
            posOut[nv * 3 + 2] = srcPos[oldV * 3 + 2] - cz

            val nx = srcNrm[oldV * 3]; val ny = srcNrm[oldV * 3 + 1]; val nz = srcNrm[oldV * 3 + 2]
            val tan = orthogonalTangentForNormal(nx, ny, nz)
            val q = MetroLiningTangentMath.frameToTangentQuat(tan[0], tan[1], tan[2], nx, ny, nz)
            tanOut[nv * 4] = q[0]; tanOut[nv * 4 + 1] = q[1]; tanOut[nv * 4 + 2] = q[2]; tanOut[nv * 4 + 3] = q[3]

            uvOut[nv * 2] = srcUv[oldV * 2]
            uvOut[nv * 2 + 1] = srcUv[oldV * 2 + 1]
        }
        return BuiltSubmesh(cx, cy, cz, minX, maxX, minY, maxY, minZ, maxZ, posOut, tanOut, uvOut, localIndices)
    }

    private class GlbHeader(val json: String, val binStart: Int, val buf: ByteBuffer)

    private fun parseGlbHeader(bytes: ByteArray): GlbHeader? {
        if (bytes.size < 28) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != 0x46546C67) return null
        buf.int; buf.int
        val jsonLen = buf.int
        if (buf.int != 0x4E4F534A) return null
        val json = String(bytes, 20, jsonLen, Charsets.UTF_8)
        val binHeaderOff = 20 + jsonLen
        if (binHeaderOff + 8 > bytes.size) return null
        val binLen = buf.getInt(binHeaderOff)
        if (buf.getInt(binHeaderOff + 4) != 0x004E4942) return null
        val binStart = binHeaderOff + 8
        if (binStart + binLen > bytes.size) return null
        return GlbHeader(json, binStart, buf)
    }

    private class ParsedGlbMesh(
        val positions: FloatArray,
        val normals: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray
    )

    private fun parseGlbMeshByNodeName(bytes: ByteArray, nodeName: String): ParsedGlbMesh? {
        val header = parseGlbHeader(bytes) ?: return null
        val json = header.json
        val buf = header.buf
        val binStart = header.binStart

        val nodes = splitTopLevelObjects(extractJsonArray(json, "nodes") ?: return null)
        val targetNode = nodes.firstOrNull {
            Regex(""""name"\s*:\s*"${Regex.escape(nodeName)}"""").containsMatchIn(it)
        } ?: return null
        val meshIdx = Regex(""""mesh"\s*:\s*(\d+)""").find(targetNode)?.groupValues?.get(1)?.toInt() ?: return null

        val meshObjects = splitTopLevelObjects(extractJsonArray(json, "meshes") ?: return null)
        if (meshIdx !in meshObjects.indices) return null
        val meshObj = meshObjects[meshIdx]
        val posAcc = Regex(""""POSITION"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
        val nrmAcc = Regex(""""NORMAL"\s*:\s*(\d+)""").find(meshObj)?.groupValues?.get(1)?.toInt() ?: return null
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
                for (c in 0 until components) arr[i * components + c] = buf.getFloat(off + c * 4)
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

        return ParsedGlbMesh(
            positions = readFloatAcc(posAcc, 3),
            normals = readFloatAcc(nrmAcc, 3),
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
