package com.example.world

import com.example.graphics.MaterialFactory
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene

/**
 * Static Central Metro Station, ribbed track cave, North connector, and fallback train HQ geometry builder.
 * Consumes [StationGeometryLayout] verbatim so production render geometry, emitted colliders,
 * and JVM audit tests always inspect the exact same single source of truth.
 */
internal object StationGeometryBuilder {

    fun buildFallbackTrainHq(
        engine: Engine,
        scene: Scene,
        materials: MaterialFactory,
        outStatics: MutableList<WorldRenderEntity>
    ) {
        val metalBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()

        floorBatch.addBox(-3.90f, -0.10f, 0f, 4.25f, 0.20f, 38.0f, 0.45f)
        metalBatch.addBox(-3.90f, 3.65f, 0f, 4.25f, 0.20f, 38.0f, 0.45f)
        metalBatch.addBox(-3.90f, 1.78f, 19.0f, 4.25f, 3.55f, 0.22f, 0.5f)
        metalBatch.addBox(-3.90f, 1.78f, -19.0f, 4.25f, 3.55f, 0.22f, 0.5f)
        metalBatch.addBox(-6.02f, 1.78f, 0f, 0.20f, 3.55f, 38.0f, 0.5f)
        lightBatch.addBox(-3.90f, 3.52f, -12.0f, 0.28f, 0.06f, 2.6f, 1.0f)
        lightBatch.addBox(-3.90f, 3.52f, 0.0f, 0.28f, 0.06f, 2.6f, 1.0f)
        lightBatch.addBox(-3.90f, 3.52f, 12.0f, 0.28f, 0.06f, 2.6f, 1.0f)

        addStaticBatch(engine, scene, metalBatch, materials.rustedMetalInstance, castShadows = true, outStatics)
        addStaticBatch(engine, scene, floorBatch, materials.concreteFloorInstance, castShadows = false, outStatics)
        addStaticBatch(engine, scene, lightBatch, materials.emergencyLightInstance, castShadows = false, outStatics)
    }

    fun buildCentralMetroStation(
        engine: Engine,
        scene: Scene,
        materials: MaterialFactory,
        doorwayBaysZ: List<Pair<Double, Double>>,
        outStatics: MutableList<WorldRenderEntity>,
        outStaticColliders: MutableList<AabbCollider>,
        outDockedBarrierColliders: MutableList<AabbCollider>,
        outLightAnchors: MutableList<Triple<Double, Double, Double>>,
        outReplaceableFloorEntities: MutableList<WorldRenderEntity>? = null
    ) {
        val spec = StationGeometryLayout.buildCentralMetroSpec(doorwayBaysZ)

        val concreteBatch = MeshBatchBuilder()
        val platformCurbBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val replaceableFloorBatch = MeshBatchBuilder()
        val replaceableTactileBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val railBatch = MeshBatchBuilder()
        val fluorescentBatch = MeshBatchBuilder()
        val emergencyBatch = MeshBatchBuilder()

        fun batchFor(group: StationMaterialGroup): MeshBatchBuilder = when (group) {
            StationMaterialGroup.CONCRETE -> concreteBatch
            StationMaterialGroup.FLOOR -> floorBatch
            StationMaterialGroup.TILE -> tileBatch
            StationMaterialGroup.PIPE -> pipeBatch
            StationMaterialGroup.RAIL -> railBatch
            StationMaterialGroup.FLUORESCENT -> fluorescentBatch
            StationMaterialGroup.EMERGENCY -> emergencyBatch
        }

        val coveredTags = com.example.world.render.MetroModularLiningLayout.COVERED_FLOOR_TAGS
        for (b in spec.boxes) {
            if (outReplaceableFloorEntities != null && b.tag in coveredTags) {
                if (b.material == StationMaterialGroup.FLOOR) {
                    replaceableFloorBatch.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
                } else {
                    replaceableTactileBatch.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
                }
            } else if (b.tag == "platform_overhang") {
                platformCurbBatch.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
            } else {
                batchFor(b.material).addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
            }
        }
        for (c in spec.cylinders) {
            val axis = when (c.axis) {
                StationAxis.X -> Axis.X
                StationAxis.Y -> Axis.Y
                StationAxis.Z -> Axis.Z
            }
            batchFor(c.material).addCylinder(c.cx, c.cy, c.cz, c.radius, c.length, axis, c.segments, c.uvScale)
        }

        addStaticBatch(engine, scene, concreteBatch, materials.concreteInstance, true, outStatics)
        addStaticBatch(engine, scene, platformCurbBatch, materials.platformCurbInstance, false, outStatics)
        addStaticBatch(engine, scene, floorBatch, materials.concreteFloorInstance, false, outStatics)
        addStaticBatch(engine, scene, tileBatch, materials.tileWallInstance, true, outStatics)
        addStaticBatch(engine, scene, pipeBatch, materials.rustedMetalInstance, true, outStatics)
        addStaticBatch(engine, scene, railBatch, materials.railMetalInstance, false, outStatics)
        addStaticBatch(engine, scene, fluorescentBatch, materials.fluorescentInstance, false, outStatics)
        addStaticBatch(engine, scene, emergencyBatch, materials.emergencyLightInstance, false, outStatics)

        if (outReplaceableFloorEntities != null) {
            addStaticBatch(engine, scene, replaceableFloorBatch, materials.concreteFloorInstance, false, outReplaceableFloorEntities)
            addStaticBatch(engine, scene, replaceableTactileBatch, materials.railMetalInstance, false, outReplaceableFloorEntities)
        }

        outStaticColliders.addAll(spec.staticColliders)
        outDockedBarrierColliders.addAll(spec.dockedBarrierColliders)
        outLightAnchors.addAll(spec.lightAnchors)
    }

    private fun addStaticBatch(
        engine: Engine,
        scene: Scene,
        batch: MeshBatchBuilder,
        material: MaterialInstance,
        castShadows: Boolean,
        outStatics: MutableList<WorldRenderEntity>
    ) {
        addStaticBatch(engine, scene, batch, material, castShadows, outStatics, attachToScene = true)
    }

    /**
     * Builds repeating 12.0 m cave-ring modules from [StationGeometryLayout.buildTransitCaveSleeveBaySpec].
     * Detached from scene until CRUISE/STAGING so the station/platform never pops or shifts during wrap.
     */
    fun buildTransitCaveSleeve(
        engine: Engine,
        scene: Scene,
        materials: MaterialFactory,
        outModules: MutableList<WorldRenderEntity>
    ) {
        val period = TransitController.CAVE_STRUCTURE_PERIOD_M.toFloat() // 12.0 m
        val halfSpan = 5
        val baySpec = StationGeometryLayout.buildTransitCaveSleeveBaySpec()
        for (idx in -halfSpan..halfSpan) {
            val baseZ = idx * period
            val concrete = MeshBatchBuilder()
            val lights = MeshBatchBuilder()
            val rails = MeshBatchBuilder()

            for (b in baySpec) {
                when (b.material) {
                    StationMaterialGroup.RAIL -> rails.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
                    StationMaterialGroup.EMERGENCY -> lights.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
                    else -> concrete.addBox(b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.uvScale)
                }
            }

            addStaticBatch(engine, scene, concrete, materials.concreteInstance, false, outModules, attachToScene = false)
            addStaticBatch(engine, scene, rails, materials.railMetalInstance, false, outModules, attachToScene = false)
            addStaticBatch(engine, scene, lights, materials.emergencyLightInstance, false, outModules, attachToScene = false)
            val tailStart = outModules.size - 3
            for (k in tailStart until outModules.size) {
                outModules[k].worldZ = baseZ.toDouble()
            }
        }
    }

    private fun addStaticBatch(
        engine: Engine,
        scene: Scene,
        batch: MeshBatchBuilder,
        material: MaterialInstance,
        castShadows: Boolean,
        outStatics: MutableList<WorldRenderEntity>,
        attachToScene: Boolean
    ) {
        if (batch.isEmpty) return
        val mesh = batch.build(engine)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(true)
            .build(engine, entity)
        if (attachToScene) {
            scene.addEntity(entity)
        }
        outStatics.add(WorldRenderEntity(entity, mesh, 0.0, 0.0, 0.0, castShadows))
    }

    fun setEntitiesAttached(scene: Scene, list: List<WorldRenderEntity>, attach: Boolean) {
        for (item in list) {
            if (attach) scene.addEntity(item.entity) else scene.remove(item.entity)
        }
    }

    fun syncTransitCaveSleeve(
        modules: List<WorldRenderEntity>,
        trainOffsetZ: Double,
        scrollOffsetM: Double
    ) {
        val period = TransitController.CAVE_STRUCTURE_PERIOD_M
        val halfSpan = 5
        for (i in modules.indices) {
            val bayIdx = (i / 3) - halfSpan
            modules[i].worldZ = trainOffsetZ + bayIdx * period + scrollOffsetM
        }
    }
}
