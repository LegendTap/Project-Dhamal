package com.example.world.render

import android.content.res.AssetManager
import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.world.GeneratedMesh
import com.example.world.SubwayCarAssetCache
import com.example.world.TrainAttachedEntity
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.VertexBuffer
import com.google.android.filament.gltfio.FilamentAsset
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Builds train pocket door visuals with a 3-tier priority chain:
 * 1. Optional supplied drop-in GLB slot (`models/train_door_leaf.glb`, leaf at origin, base-centre pivot)
 * 2. Real extracted `Object_7` (`SubwayCar_Door_Main`, 8 bays x 532 tris) from `subway_car.glb`
 * 3. Improved procedural fallback (thin steel frame, rubber edge seals, recessed glass pane)
 */
object TrainDoorVisualBuilder {
    private const val TAG = "TrainDoorVisualBuilder"

    data class BuildResult(
        val mode: String, // "EXT_GLB", "GLB", or "PROC"
        val bayCount: Int,
        val totalTriangles: Int
    )

    fun buildDoors(
        engine: Engine,
        assetManager: AssetManager,
        materials: MaterialFactory,
        renderAssembler: WorldRenderAssembler,
        trainGlbAsset: FilamentAsset?,
        exteriorFix: TrainExteriorFixController,
        targetScale: Float,
        modelCenterX: Float,
        modelMinY: Float,
        modelCenterZ: Float,
        doorwayBaysZ: List<Pair<Double, Double>>,
        outSlidingDoors: MutableList<Pair<TrainAttachedEntity, Double>>,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): BuildResult {
        // Tier 1: Optional supplied drop-in door GLB slot (leaf at origin, base-centre pivot)
        if (hasOptionalDoorGlbAsset(assetManager)) {
            Log.i(
                TAG,
                "Detected optional ${TrainDoorMeshLayout.OPTIONAL_DOOR_GLB_ASSET_PATH}; " +
                    "drop-in slot reserved — verify origin/base-centre pivot before enabling."
            )
        }

        // Tier 2: Extract real Object_7 double-leaf pocket doors from cached subway_car.glb
        val doorMaterial = exteriorFix.findDoorMaterialOriginal(trainGlbAsset)
        val rawGlbBuffer = if (doorMaterial != null) SubwayCarAssetCache.getOrLoad(assetManager) else null
        if (doorMaterial != null && rawGlbBuffer != null) {
            val bytes = ByteArray(rawGlbBuffer.remaining())
            rawGlbBuffer.get(bytes)
            val bays = runCatching {
                TrainDoorMeshLayout.extractDoorBaysFromGlb(
                    glbBytes = bytes,
                    targetScale = targetScale,
                    modelCenterX = modelCenterX,
                    modelMinY = modelMinY,
                    modelCenterZ = modelCenterZ,
                    doorwayBaysZ = doorwayBaysZ
                )
            }.getOrElse { err ->
                Log.w(TAG, "Object_7 door extraction failed; falling back to procedural doors", err)
                emptyList()
            }

            if (bays.size == TrainDoorMeshLayout.EXPECTED_TOTAL_BAYS) {
                var totalTris = 0
                for (bay in bays) {
                    val mesh = uploadExtractedBayMesh(engine, bay)
                    val entity = renderAssembler.createRenderable(mesh, doorMaterial, castShadows = false)
                    exteriorFix.bindExtraDoorEntity(entity, doorMaterial)
                    totalTris += bay.triangleCount
                    val attached = TrainAttachedEntity(
                        entity = entity,
                        mesh = mesh,
                        localX = bay.centerLocalX.toDouble(),
                        localY = bay.centerLocalY.toDouble(),
                        localZ = bay.centerLocalZ.toDouble()
                    )
                    if (bay.side == "E") {
                        outSlidingDoors.add(attached to bay.centerLocalZ.toDouble())
                    } else {
                        outAttachedStatics.add(attached)
                    }
                }
                exteriorFix.setDoorVisualMode("GLB")
                Log.i(TAG, "Built ${bays.size} real Object_7 train door bays ($totalTris tris) bound to SubwayCar_Door_Main")
                return BuildResult(mode = "GLB", bayCount = bays.size, totalTriangles = totalTris)
            }
        }

        // Tier 3: Improved procedural pocket door fallback (frame + rubber seals + recessed glass pane)
        var procTris = 0
        for ((zMin, zMax) in doorwayBaysZ) {
            val centerZ = (zMin + zMax) * 0.5
            val bayWidth = (zMax - zMin).toFloat()
            val spec = TrainDoorMeshLayout.buildProceduralDoorFallbackSpec(bayWidth)

            procTris += addProceduralDoorParts(
                renderAssembler = renderAssembler,
                engine = engine,
                materials = materials,
                spec = spec,
                doorMaterialOverride = doorMaterial,
                localX = TrainDoorMeshLayout.FALLBACK_DOOR_LOCAL_X_E.toDouble(),
                localY = TrainDoorMeshLayout.FALLBACK_DOOR_CENTER_Y.toDouble(),
                centerZ = centerZ,
                isSlidingEast = true,
                outSlidingDoors = outSlidingDoors,
                outAttachedStatics = outAttachedStatics
            )
            procTris += addProceduralDoorParts(
                renderAssembler = renderAssembler,
                engine = engine,
                materials = materials,
                spec = spec,
                doorMaterialOverride = doorMaterial,
                localX = TrainDoorMeshLayout.FALLBACK_DOOR_LOCAL_X_W.toDouble(),
                localY = TrainDoorMeshLayout.FALLBACK_DOOR_CENTER_Y.toDouble(),
                centerZ = centerZ,
                isSlidingEast = false,
                outSlidingDoors = outSlidingDoors,
                outAttachedStatics = outAttachedStatics
            )
        }
        exteriorFix.setDoorVisualMode("PROC")
        Log.i(TAG, "Built improved procedural fallback pocket doors (${doorwayBaysZ.size * 2} bays, $procTris tris)")
        return BuildResult(mode = "PROC", bayCount = doorwayBaysZ.size * 2, totalTriangles = procTris)
    }

    private fun hasOptionalDoorGlbAsset(assetManager: AssetManager): Boolean = try {
        assetManager.open(TrainDoorMeshLayout.OPTIONAL_DOOR_GLB_ASSET_PATH).use { true }
    } catch (_: IOException) {
        false
    }

    private fun addProceduralDoorParts(
        renderAssembler: WorldRenderAssembler,
        engine: Engine,
        materials: MaterialFactory,
        spec: ProceduralDoorPartsSpec,
        doorMaterialOverride: MaterialInstance?,
        localX: Double,
        localY: Double,
        centerZ: Double,
        isSlidingEast: Boolean,
        outSlidingDoors: MutableList<Pair<TrainAttachedEntity, Double>>,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Int {
        val frameMat = doorMaterialOverride ?: materials.railMetalInstance
        val parts = listOf(
            LandmarkGeometryCatalog.batchByRole(spec.frameBoxes, emptyList(), "door_frame").first() to frameMat,
            LandmarkGeometryCatalog.batchByRole(spec.sealBoxes, emptyList(), "door_seal").first() to materials.concreteInstance,
            LandmarkGeometryCatalog.batchByRole(listOf(spec.windowBox), emptyList(), "door_glass").first() to materials.glassTintInstance
        )
        var tris = 0
        for ((pureMesh, mat) in parts) {
            val gpuMesh = LandmarkBuilder.uploadPureMesh(engine, pureMesh)
            val entity = renderAssembler.createRenderable(gpuMesh, mat, castShadows = false)
            tris += pureMesh.indices.size / 3
            val attached = TrainAttachedEntity(entity, gpuMesh, localX, localY, centerZ)
            if (isSlidingEast) {
                outSlidingDoors.add(attached to centerZ)
            } else {
                outAttachedStatics.add(attached)
            }
        }
        return tris
    }

    private fun uploadExtractedBayMesh(engine: Engine, bay: ExtractedDoorBayMesh): GeneratedMesh {
        val vertCount = bay.positions.size / 3
        val idxCount = bay.indices.size

        val posBuf = ByteBuffer.allocateDirect(bay.positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(bay.positions); flip()
        }
        val tanBuf = ByteBuffer.allocateDirect(bay.tangents.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(bay.tangents); flip()
        }
        val uvBuf = ByteBuffer.allocateDirect(bay.uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(bay.uvs); flip()
        }
        val idxBuf = ByteBuffer.allocateDirect(idxCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(bay.indices); flip()
        }

        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertCount) {
            val x = bay.positions[i * 3]
            val y = bay.positions[i * 3 + 1]
            val z = bay.positions[i * 3 + 2]
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
            minZ = min(minZ, z); maxZ = max(maxZ, z)
        }

        val vb = VertexBuffer.Builder()
            .vertexCount(vertCount)
            .bufferCount(3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vb.setBufferAt(engine, 0, posBuf)
        vb.setBufferAt(engine, 1, tanBuf)
        vb.setBufferAt(engine, 2, uvBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(idxCount)
            .bufferType(IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        ib.setBuffer(engine, idxBuf)

        return GeneratedMesh(
            vb, ib, idxCount,
            Box(
                (minX + maxX) * 0.5f,
                (minY + maxY) * 0.5f,
                (minZ + maxZ) * 0.5f,
                ((maxX - minX) * 0.5f).coerceAtLeast(0.05f),
                ((maxY - minY) * 0.5f).coerceAtLeast(0.05f),
                ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)
            )
        )
    }
}
