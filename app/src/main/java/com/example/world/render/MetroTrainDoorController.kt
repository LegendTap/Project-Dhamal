package com.example.world.render

import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.world.EmissiveClampSpec
import com.example.world.GeneratedMesh
import com.example.world.MetroTrainGeometrySpec
import com.example.world.TrainAttachedEntity
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import com.google.android.filament.gltfio.FilamentAsset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Runtime controller for `metro_train.glb` doors, inter-car gangway bridge, shadow-casting split,
 * and non-blooming emissiveFactor clamps (`DriverCabin`, `CabezaTren`).
 *
 * Keeps `LightingRig.kt` untouched and preserves original gltfio MaterialInstances for clean
 * toggling via `TRAIN FIX ON/OFF`. If GLB door parsing ever fails, leaves the original merged
 * Filament entity visible rather than crashing or creating invisible gaps.
 */
class MetroTrainDoorController(
    private val engine: Engine,
    private val scene: Scene
) {
    private data class BoundEmissive(
        val entity: Int,
        val primIndex: Int,
        val spec: EmissiveClampSpec,
        val origMi: MaterialInstance,
        val clampedMi: MaterialInstance
    )

    private data class AnimatedLeaf(
        val item: TrainAttachedEntity,
        val closedCenterZ: Double,
        val slideDeltaZ: Double
    )

    private val boundEmissives = ArrayList<BoundEmissive>()
    private val createdEmissiveInstances = HashMap<String, MaterialInstance>()
    private val animatedEastLeaves = ArrayList<AnimatedLeaf>()

    var enabled: Boolean = true
        private set

    var doorVisualMode: String = "R46_SPLIT"
        private set

    var shadowDisabledMeshes: Int = 0
        private set

    var shadowEnabledMeshes: Int = 0
        private set

    var gangwayTriangles: Int = 0
        private set

    var splitDoorLeafCount: Int = 0
        private set

    fun snapshot(): TrainExteriorFixSnapshot = TrainExteriorFixSnapshot(
        enabled = enabled,
        tunedMaterialCount = boundEmissives.map { it.spec.materialName }.toSet().size,
        platformLightsReserved = TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size,
        doorVisualMode = doorVisualMode
    )

    /** Configures shadows, clamps over-bright emissives, splits doors, and builds gangway bridge. */
    fun attachAndBuild(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        materials: MaterialFactory,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ) {
        clearBindings()
        applyShadowSplit(asset)
        attachEmissiveClamps(asset)
        val sideOk = buildSplitSideDoors(asset, glbBytes, renderAssembler, outAttachedStatics)
        val endOk = buildFilteredEndDoors(asset, glbBytes, renderAssembler, outAttachedStatics)
        doorVisualMode = when {
            sideOk && endOk -> "R46_SPLIT"
            sideOk -> "R46_SIDE"
            else -> "GLB_MERGED"
        }
        gangwayTriangles = MetroTrainGangwayBuilder.buildAndAttach(
            engine, materials, renderAssembler, outAttachedStatics
        )
        Log.i(
            TAG,
            "Configured metro_train.glb: mode=$doorVisualMode leaves=$splitDoorLeafCount " +
                "shadowOff=$shadowDisabledMeshes shadowOn=$shadowEnabledMeshes " +
                "emissiveClamped=${boundEmissives.size} gangwayTris=$gangwayTriangles"
        )
    }

    /** Updates East (+X) sliding door leaves symmetrically into adjacent wall pockets. */
    fun updateDoors(doorClosedFraction: Float) {
        val openFrac = (1.0f - doorClosedFraction).coerceIn(0f, 1f).toDouble()
        for (leaf in animatedEastLeaves) {
            leaf.item.localZ = leaf.closedCenterZ + leaf.slideDeltaZ * openFrac
        }
    }

    fun setEnabled(newEnabled: Boolean): TrainExteriorFixSnapshot {
        if (enabled != newEnabled) {
            enabled = newEnabled
            applyEmissiveState()
            Log.i(TAG, "TRAIN FIX toggled -> enabled=$enabled mode=$doorVisualMode")
        }
        return snapshot()
    }

    private fun applyShadowSplit(asset: FilamentAsset) {
        val rm = engine.renderableManager
        shadowDisabledMeshes = 0
        shadowEnabledMeshes = 0
        for (name in MetroTrainGeometrySpec.SHADOW_DISABLED_MESHES) {
            for (entity in asset.getEntitiesByName(name)) {
                val rInst = rm.getInstance(entity)
                if (rInst != 0) {
                    rm.setCastShadows(rInst, false)
                    rm.setReceiveShadows(rInst, true)
                    shadowDisabledMeshes++
                }
            }
        }
        for (name in MetroTrainGeometrySpec.SHADOW_ENABLED_MESHES) {
            for (entity in asset.getEntitiesByName(name)) {
                val rInst = rm.getInstance(entity)
                if (rInst != 0) {
                    rm.setCastShadows(rInst, true)
                    rm.setReceiveShadows(rInst, true)
                    shadowEnabledMeshes++
                }
            }
        }
    }

    private fun attachEmissiveClamps(asset: FilamentAsset) {
        val rm = engine.renderableManager
        val clampByName = MetroTrainGeometrySpec.EMISSIVE_CLAMPS.associateBy { it.materialName }
        for (entity in asset.entities) {
            val rInst = rm.getInstance(entity)
            if (rInst == 0) continue
            for (p in 0 until rm.getPrimitiveCount(rInst)) {
                val origMi = rm.getMaterialInstanceAt(rInst, p)
                val spec = clampByName[origMi.name] ?: continue
                val mat = origMi.material
                if (!mat.hasParameter("emissiveFactor")) {
                    Log.w(TAG, "Material ${origMi.name} has no emissiveFactor parameter; skipping clamp")
                    continue
                }
                val clampedMi = createdEmissiveInstances.getOrPut(spec.materialName) {
                    MaterialInstance.duplicate(origMi, "${spec.materialName}_Clamped").apply {
                        setParameter("emissiveFactor", spec.clampedFactor, spec.clampedFactor, spec.clampedFactor)
                    }
                }
                boundEmissives.add(BoundEmissive(entity, p, spec, origMi, clampedMi))
                Log.i(
                    TAG,
                    "Clamped ${spec.materialName} emissiveFactor: ${spec.originalStrength} -> ${spec.clampedFactor}"
                )
            }
        }
        applyEmissiveState()
    }

    private fun applyEmissiveState() {
        val rm = engine.renderableManager
        for (be in boundEmissives) {
            val rInst = rm.getInstance(be.entity)
            if (rInst != 0 && be.primIndex < rm.getPrimitiveCount(rInst)) {
                rm.setMaterialInstanceAt(rInst, be.primIndex, if (enabled) be.clampedMi else be.origMi)
            }
        }
    }

    private fun buildSplitSideDoors(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Boolean {
        val sideDoorMat = findMaterialInstance(asset, MetroTrainDoorLayout.SIDE_DOORS_MATERIAL_NAME)
        if (sideDoorMat == null) {
            Log.w(TAG, "Missing ${MetroTrainDoorLayout.SIDE_DOORS_MATERIAL_NAME} material; keeping merged side doors")
            return false
        }
        val leaves = runCatching {
            MetroTrainDoorLayout.extractSlidingDoorLeaves(glbBytes)
        }.getOrElse { err ->
            Log.w(TAG, "Side door split failed; keeping merged train_PuertasLaterales", err)
            return false
        }
        if (leaves.size != MetroTrainDoorLayout.EXPECTED_TOTAL_LEAVES) {
            Log.w(TAG, "Unexpected leaf count=${leaves.size} (expected 32); keeping merged train_PuertasLaterales")
            return false
        }

        // Preserve MASK 0.82f cutoff on door leaves and hide original merged closed-door entity
        sideDoorMat.setMaskThreshold(MetroTrainGeometrySpec.DOOR_MASK_CUTOFF)
        val merged = asset.getEntitiesByName(MetroTrainDoorLayout.SIDE_DOORS_NODE_NAME)
        if (merged.isNotEmpty()) {
            scene.removeEntities(merged)
        }

        for (leaf in leaves) {
            val gpu = uploadSubmesh(leaf.positions, leaf.tangents, leaf.uvs, leaf.indices)
            val entity = renderAssembler.createRenderable(gpu, sideDoorMat, castShadows = true, receiveShadows = true)
            val attached = TrainAttachedEntity(
                entity = entity,
                mesh = gpu,
                localX = leaf.centerLocalX.toDouble(),
                localY = leaf.centerLocalY.toDouble(),
                localZ = leaf.centerLocalZ.toDouble()
            )
            outAttachedStatics.add(attached)
            if (leaf.slidesWhenDocked) {
                animatedEastLeaves.add(
                    AnimatedLeaf(attached, leaf.centerLocalZ.toDouble(), leaf.maxOpenDeltaZ.toDouble())
                )
            }
        }
        splitDoorLeafCount = leaves.size
        return true
    }

    private fun buildFilteredEndDoors(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Boolean {
        val endDoorMat = findMaterialInstance(asset, MetroTrainDoorLayout.END_DOORS_MATERIAL_NAME)
        if (endDoorMat == null) {
            Log.w(TAG, "Missing ${MetroTrainDoorLayout.END_DOORS_MATERIAL_NAME} material; keeping merged end doors")
            return false
        }
        val filtered = runCatching {
            MetroTrainDoorLayout.extractFilteredEndDoors(glbBytes)
        }.getOrElse { err ->
            Log.w(TAG, "End/gangway door filter failed; keeping merged train_PuertaDelantera", err)
            return false
        } ?: return false

        endDoorMat.setMaskThreshold(MetroTrainGeometrySpec.DOOR_MASK_CUTOFF)
        val merged = asset.getEntitiesByName(MetroTrainDoorLayout.END_DOORS_NODE_NAME)
        if (merged.isNotEmpty()) {
            scene.removeEntities(merged)
        }
        val gpu = uploadSubmesh(filtered.positions, filtered.tangents, filtered.uvs, filtered.indices)
        val entity = renderAssembler.createRenderable(gpu, endDoorMat, castShadows = true, receiveShadows = true)
        outAttachedStatics.add(TrainAttachedEntity(entity, gpu, 0.0, 0.0, 0.0))
        Log.i(
            TAG,
            "Filtered train_PuertaDelantera: kept=${filtered.triangleCount} tris " +
                "(strippedGangway=${filtered.strippedGangwayTris}, strippedCabNeg=${filtered.strippedCabNegTris})"
        )
        return true
    }

    private fun findMaterialInstance(asset: FilamentAsset, materialName: String): MaterialInstance? {
        val rm = engine.renderableManager
        for (entity in asset.entities) {
            val rInst = rm.getInstance(entity)
            if (rInst == 0) continue
            for (p in 0 until rm.getPrimitiveCount(rInst)) {
                val mi = rm.getMaterialInstanceAt(rInst, p)
                if (mi.name == materialName) return mi
            }
        }
        return null
    }

    private fun uploadSubmesh(
        positions: FloatArray,
        tangents: FloatArray,
        uvs: FloatArray,
        indices: IntArray
    ): GeneratedMesh {
        val vertCount = positions.size / 3
        val idxCount = indices.size
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(positions); flip()
        }
        val tanBuf = ByteBuffer.allocateDirect(tangents.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(tangents); flip()
        }
        val uvBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(uvs); flip()
        }
        val idxBuf = ByteBuffer.allocateDirect(idxCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(indices); flip()
        }
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertCount) {
            val x = positions[i * 3]; val y = positions[i * 3 + 1]; val z = positions[i * 3 + 2]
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

    private fun clearBindings() {
        animatedEastLeaves.clear()
        boundEmissives.clear()
        for (mi in createdEmissiveInstances.values) engine.destroyMaterialInstance(mi)
        createdEmissiveInstances.clear()
        splitDoorLeafCount = 0
        shadowDisabledMeshes = 0
        shadowEnabledMeshes = 0
        gangwayTriangles = 0
    }

    fun destroy() {
        clearBindings()
    }

    companion object {
        private const val TAG = "MetroTrainDoors"
    }
}
