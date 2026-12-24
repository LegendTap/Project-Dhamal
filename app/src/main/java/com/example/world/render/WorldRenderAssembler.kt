package com.example.world.render

import com.example.world.GeneratedMesh
import com.example.world.TrainAttachedEntity
import com.example.world.TrainPose
import com.example.world.WorldRenderEntity
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.FilamentAsset
import kotlin.math.cos
import kotlin.math.sin

/**
 * Thin Filament render assembly layer extracted from WorldChunkManager (UNI 5v Phase 5B-0).
 * Owns:
 * - Procedural Renderable creation/disposal with balanced GPU entity bookkeeping
 * - Camera-relative floating-origin transform updates for world, train-attached, and Phase 5B overlay entities
 */
class WorldRenderAssembler(
    private val engine: Engine,
    private val scene: Scene
) {
    private val transformMatrix = FloatArray(16)

    // Phase 5B runtime-attached auxiliary render layers (landmarks, borders, cave detail, stencil signage)
    private val auxiliaryWorldEntities = ArrayList<WorldRenderEntity>()

    var allocatedEntities: Long = 0L
        private set
    var destroyedEntities: Long = 0L
        private set

    fun createRenderable(
        mesh: GeneratedMesh,
        material: MaterialInstance,
        castShadows: Boolean,
        receiveShadows: Boolean = true,
        attachToScene: Boolean = true
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(
                0,
                RenderableManager.PrimitiveType.TRIANGLES,
                mesh.vertexBuffer,
                mesh.indexBuffer,
                0,
                mesh.indexCount
            )
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .build(engine, entity)
        if (attachToScene) {
            scene.addEntity(entity)
        }
        allocatedEntities++
        return entity
    }

    fun destroyEntity(entity: Int, mesh: GeneratedMesh) {
        scene.remove(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
        mesh.destroy(engine)
        destroyedEntities++
    }

    fun destroyRenderEntities(list: List<WorldRenderEntity>) {
        for (item in list) {
            destroyEntity(item.entity, item.mesh)
        }
    }

    fun registerAuxiliaryEntities(items: List<WorldRenderEntity>, visible: Boolean) {
        auxiliaryWorldEntities.addAll(items)
        if (visible) {
            for (item in items) scene.addEntity(item.entity)
        }
    }

    fun setAuxiliaryVisibility(visible: Boolean) {
        for (item in auxiliaryWorldEntities) {
            if (visible) scene.addEntity(item.entity) else scene.remove(item.entity)
        }
        for (list in activeLandmarkEntities.values) {
            for (item in list) if (visible) scene.addEntity(item.entity) else scene.remove(item.entity)
        }
        for (list in activeBorderEntities.values) {
            for (item in list) if (visible) scene.addEntity(item.entity) else scene.remove(item.entity)
        }
    }

    fun clearAuxiliaryEntities() {
        destroyRenderEntities(auxiliaryWorldEntities)
        auxiliaryWorldEntities.clear()
    }

    fun updateWorldEntity(item: WorldRenderEntity, camX: Double, camY: Double, camZ: Double) {
        val tm = engine.transformManager
        val inst = tm.getInstance(item.entity)
        if (inst == 0) return
        RenderTransforms.setTranslation(
            transformMatrix,
            (item.worldX - camX).toFloat(),
            (item.worldY - camY).toFloat(),
            (item.worldZ - camZ).toFloat()
        )
        tm.setTransform(inst, transformMatrix)
    }

    fun updateTrainAttachedEntity(
        item: TrainAttachedEntity,
        camX: Double,
        camY: Double,
        camZ: Double,
        pose: TrainPose
    ) {
        val tm = engine.transformManager
        val inst = tm.getInstance(item.entity)
        if (inst == 0) return
        val c = cos(pose.yawRad.toDouble())
        val s = sin(pose.yawRad.toDouble())
        val wx = pose.originX + c * item.localX + s * item.localZ
        val wz = pose.originZ - s * item.localX + c * item.localZ
        RenderTransforms.setYawTranslation(
            transformMatrix,
            (wx - camX).toFloat() + pose.swayOffsetX,
            (pose.originY + item.localY - camY).toFloat(),
            (wz - camZ).toFloat(),
            pose.yawRad
        )
        tm.setTransform(inst, transformMatrix)
    }

    fun updateTrainGlbRoot(
        asset: FilamentAsset,
        camX: Double,
        camY: Double,
        camZ: Double,
        pose: TrainPose,
        rotY: Float,
        scale: Float,
        centerX: Float,
        minY: Float,
        centerZ: Float
    ) {
        val tm = engine.transformManager
        val rootInst = tm.getInstance(asset.root)
        if (rootInst == 0) return
        RenderTransforms.setPivotScaleYawTranslation(
            transformMatrix,
            (pose.originX - camX).toFloat() + pose.swayOffsetX,
            (pose.originY - camY).toFloat(),
            (pose.originZ - camZ).toFloat(),
            rotY + pose.yawRad,
            scale,
            -centerX,
            -minY,
            -centerZ
        )
        tm.setTransform(rootInst, transformMatrix)
    }

    fun updateAuxiliaryTransforms(camX: Double, camY: Double, camZ: Double) {
        for (item in auxiliaryWorldEntities) {
            updateWorldEntity(item, camX, camY, camZ)
        }
        for (list in activeLandmarkEntities.values) {
            for (item in list) updateWorldEntity(item, camX, camY, camZ)
        }
        for (list in activeBorderEntities.values) {
            for (item in list) updateWorldEntity(item, camX, camY, camZ)
        }
    }

    // Ring 0/1/2 landmark streaming state (never eagerly builds all 21 landmarks)
    private val activeLandmarkEntities = LinkedHashMap<String, List<WorldRenderEntity>>()
    private val activeLandmarkRings = LinkedHashMap<String, StreamingRing>()
    private val activeLandmarkColliders = LinkedHashMap<String, List<com.example.world.AabbCollider>>()
    private val activeLandmarkLights = LinkedHashMap<String, List<PureLightAnchor>>()
    private val activeBorderEntities = LinkedHashMap<com.example.world.ChunkCoord, List<WorldRenderEntity>>()
    val deceptionHook = SpatialDeceptionHook()

    fun syncBorderCollars(
        loadedCoords: Set<com.example.world.ChunkCoord>,
        materials: com.example.graphics.MaterialFactory,
        visible: Boolean,
        suppressCavernBorders: Boolean = false
    ) {
        val effectiveCoords = if (suppressCavernBorders) {
            loadedCoords.filterNotTo(HashSet()) { FaultlineCavernBuilder.isCavernExclusionChunk(it.cx, it.cz) }
        } else {
            loadedCoords
        }
        val toRemove = activeBorderEntities.keys.filter { it !in effectiveCoords }
        for (c in toRemove) {
            activeBorderEntities.remove(c)?.let { destroyRenderEntities(it) }
        }
        for (coord in effectiveCoords) {
            if (coord in activeBorderEntities) continue
            val trans = RegionalTransitionResolver.resolveChunk(coord.cx, coord.cz)
            if (!trans.isBorderChunk) continue
            val boxes = ArrayList<PureBox>()
            for (edge in trans.borderEdges) {
                boxes.addAll(RegionBorderBuilder.buildBorderCollarBoxes(edge))
            }
            val batched = LandmarkGeometryCatalog.batchByRole(boxes, emptyList(), "border_${coord.cx}_${coord.cz}")
            val items = ArrayList<WorldRenderEntity>(batched.size)
            for (m in batched) {
                val gpu = LandmarkBuilder.uploadPureMesh(engine, m)
                val mat = LandmarkBuilder.materialForRole(materials, m.role)
                val ent = createRenderable(gpu, mat, castShadows = false, receiveShadows = true, attachToScene = visible)
                items.add(WorldRenderEntity(ent, gpu, 0.0, 0.0, 0.0, false))
            }
            activeBorderEntities[coord] = items
        }
    }

    fun getLandmarkColliders(): List<com.example.world.AabbCollider> {
        if (activeLandmarkColliders.isEmpty()) return emptyList()
        val out = ArrayList<com.example.world.AabbCollider>()
        for (list in activeLandmarkColliders.values) out.addAll(list)
        return out
    }

    fun getLandmarkLightAnchors(): List<PureLightAnchor> {
        if (activeLandmarkLights.isEmpty()) return emptyList()
        val out = ArrayList<PureLightAnchor>()
        for (list in activeLandmarkLights.values) out.addAll(list)
        return out
    }

    val loadedLandmarkCount: Int get() = activeLandmarkEntities.size

    /**
     * Uploads TrackCaveDetailBuilder output (west pit service gallery, dark siding clear of -5.9201,
     * BAR_SOUTH_SHUTTER, BAR_WEST_UNDERPASS_GATE socket, and horizontal-run-merged stencil signage).
     * Returns emitted colliders so WorldChunkManager registers them in staticWorldColliders.
     */
    fun buildAndRegisterTrackCaveDetails(
        materials: com.example.graphics.MaterialFactory,
        visible: Boolean
    ): List<com.example.world.AabbCollider> {
        val spec = TrackCaveDetailBuilder.buildTrackCaveDetails()
        val batched = LandmarkGeometryCatalog.batchByRole(spec.boxes, emptyList(), "track_cave_detail")
        val items = ArrayList<WorldRenderEntity>(batched.size + spec.signAnchors.size)
        for (m in batched) {
            val gpu = LandmarkBuilder.uploadPureMesh(engine, m)
            val mat = LandmarkBuilder.materialForRole(materials, m.role)
            val ent = createRenderable(gpu, mat, castShadows = false, receiveShadows = true, attachToScene = visible)
            items.add(WorldRenderEntity(ent, gpu, 0.0, 0.0, 0.0, false))
        }
        spec.signAnchors.forEachIndexed { idx, anchor ->
            val signMesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, "cave_sign_$idx", deceptionHook)
            if (signMesh.indices.isNotEmpty()) {
                val gpu = LandmarkBuilder.uploadPureMesh(engine, signMesh)
                val mat = LandmarkBuilder.materialForRole(materials, signMesh.role)
                val ent = createRenderable(gpu, mat, castShadows = false, receiveShadows = false, attachToScene = visible)
                items.add(WorldRenderEntity(ent, gpu, 0.0, 0.0, 0.0, false))
            }
        }
        registerAuxiliaryEntities(items, visible)
        return spec.colliders
    }

    /**
     * Steps Ring 0/1/2 landmark streaming anchored to the existing WorldChunkStreamer player chunk.
     * Strictly caps heavy Ring 0 uploads at MAX_LANDMARK_UPLOADS_PER_FRAME (1) and never eagerly
     * builds all 21 landmarks. Returns true if collider set changed.
     */
    fun stepLandmarkStreaming(
        playerWorldX: Double,
        playerWorldZ: Double,
        materials: com.example.graphics.MaterialFactory,
        visible: Boolean
    ): Boolean {
        val coord = com.example.world.ChunkLayoutGenerator.chunkCoordForWorldPos(playerWorldX, playerWorldZ)
        var collidersChanged = false
        var heavyUploadsThisFrame = 0

        for (placement in LandmarkPlacementResolver.allPlacements) {
            if (placement.preservesExistingStation) continue
            val targetRing = LandmarkPlacementResolver.classifyRing(placement, coord.cx, coord.cz)
            val currentRing = activeLandmarkRings[placement.id]

            if (targetRing == StreamingRing.RING_2_METADATA_ONLY) {
                if (currentRing != null) {
                    activeLandmarkEntities.remove(placement.id)?.let { destroyRenderEntities(it) }
                    activeLandmarkRings.remove(placement.id)
                    activeLandmarkLights.remove(placement.id)
                    if (activeLandmarkColliders.remove(placement.id) != null) collidersChanged = true
                }
                continue
            }

            if (currentRing == targetRing) continue
            if (targetRing == StreamingRing.RING_0_FULL && heavyUploadsThisFrame >= MAX_LANDMARK_UPLOADS_PER_FRAME) {
                continue
            }

            // Replace old ring representation cleanly
            activeLandmarkEntities.remove(placement.id)?.let { destroyRenderEntities(it) }
            activeLandmarkColliders.remove(placement.id)
            activeLandmarkLights.remove(placement.id)

            val spec = LandmarkBuilder.buildLandmarkSpec(placement, targetRing)
            val uploaded = LandmarkBuilder.uploadLandmarkToFilament(engine, this, materials, spec, attachToScene = visible)
            val signItems = ArrayList<WorldRenderEntity>()
            if (targetRing == StreamingRing.RING_0_FULL) {
                spec.signAnchors.forEachIndexed { idx, anchor ->
                    val signId = "${placement.id}_sign_$idx"
                    val signMesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, signId, deceptionHook)
                    if (signMesh.indices.isNotEmpty()) {
                        val plateMesh = ProceduralSignageBuilder.buildSignBackingPlate(anchor, signId)
                        val plateGpu = LandmarkBuilder.uploadPureMesh(engine, plateMesh)
                        val plateMat = LandmarkBuilder.materialForRole(materials, plateMesh.role)
                        val plateEnt = createRenderable(plateGpu, plateMat, castShadows = false, receiveShadows = true, attachToScene = visible)
                        signItems.add(WorldRenderEntity(plateEnt, plateGpu, 0.0, 0.0, 0.0, false))

                        val gpu = LandmarkBuilder.uploadPureMesh(engine, signMesh)
                        val mat = LandmarkBuilder.materialForRole(materials, signMesh.role)
                        val ent = createRenderable(gpu, mat, castShadows = false, receiveShadows = false, attachToScene = visible)
                        signItems.add(WorldRenderEntity(ent, gpu, 0.0, 0.0, 0.0, false))
                    }
                }
                heavyUploadsThisFrame++
            }
            val combined = if (signItems.isEmpty()) uploaded else uploaded + signItems
            activeLandmarkEntities[placement.id] = combined
            activeLandmarkRings[placement.id] = targetRing
            if (spec.lightAnchors.isNotEmpty()) {
                activeLandmarkLights[placement.id] = spec.lightAnchors
            }
            if (spec.colliders.isNotEmpty()) {
                activeLandmarkColliders[placement.id] = spec.colliders
                collidersChanged = true
            }
        }
        return collidersChanged
    }

    fun applyAllTransforms(
        camX: Double,
        camY: Double,
        camZ: Double,
        pose: TrainPose,
        stationHiddenForCruise: Boolean,
        staticEntities: List<WorldRenderEntity>,
        transitCaveModules: List<WorldRenderEntity>,
        trainAttachedStatics: List<TrainAttachedEntity>,
        trainSlidingDoors: List<Pair<TrainAttachedEntity, Double>>,
        passingTunnelLights: List<WorldRenderEntity>,
        trainGlbAsset: FilamentAsset?,
        trainGlbRotY: Float,
        trainGlbScale: Float,
        trainGlbCenterX: Float,
        trainGlbMinY: Float,
        trainGlbCenterZ: Float,
        testModularPreview: TestModularPreviewRenderer,
        metroModularLining: MetroModularLiningRenderer? = null,
        replaceableFloorEntities: List<WorldRenderEntity> = emptyList(),
        forEachStreamedEntity: ((WorldRenderEntity) -> Unit) -> Unit
    ) {
        trainGlbAsset?.let { asset ->
            updateTrainGlbRoot(
                asset, camX, camY, camZ, pose,
                trainGlbRotY, trainGlbScale, trainGlbCenterX, trainGlbMinY, trainGlbCenterZ
            )
        }
        if (!stationHiddenForCruise) {
            for (item in staticEntities) updateWorldEntity(item, camX, camY, camZ)
            for (item in replaceableFloorEntities) updateWorldEntity(item, camX, camY, camZ)
            updateAuxiliaryTransforms(camX, camY, camZ)
        }
        testModularPreview.setTemporarilyHidden(stationHiddenForCruise)
        if (!stationHiddenForCruise) {
            testModularPreview.updateTransforms(camX, camY, camZ)
        }
        metroModularLining?.setHiddenForCruise(stationHiddenForCruise)
        if (!stationHiddenForCruise) {
            metroModularLining?.updateTransforms(camX, camY, camZ)
        }
        if (stationHiddenForCruise) {
            for (item in transitCaveModules) updateWorldEntity(item, camX, camY, camZ)
        }
        for (item in trainAttachedStatics) updateTrainAttachedEntity(item, camX, camY, camZ, pose)
        for ((doorItem, _) in trainSlidingDoors) updateTrainAttachedEntity(doorItem, camX, camY, camZ, pose)
        for (item in passingTunnelLights) updateWorldEntity(item, camX, camY, camZ)
        forEachStreamedEntity { entity -> updateWorldEntity(entity, camX, camY, camZ) }
    }

    fun clearLandmarks() {
        for (list in activeLandmarkEntities.values) destroyRenderEntities(list)
        activeLandmarkEntities.clear()
        activeLandmarkRings.clear()
        activeLandmarkColliders.clear()
        activeLandmarkLights.clear()
        for (list in activeBorderEntities.values) destroyRenderEntities(list)
        activeBorderEntities.clear()
    }

    fun destroy() {
        clearLandmarks()
        clearAuxiliaryEntities()
    }

    companion object {
        const val MAX_LANDMARK_UPLOADS_PER_FRAME = 1
    }
}
