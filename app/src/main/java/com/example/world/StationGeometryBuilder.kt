package com.example.world

import com.example.graphics.MaterialFactory
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene

/**
 * Static Central Metro Station, ribbed track cave, North connector, and fallback train HQ geometry builder.
 * Extracted verbatim from WorldChunkManager.kt (UNI 4v 4E) with corrected doorway bay documentation:
 * outer bays (-16.83..-15.03, 15.03..16.83) = 1.80 m;
 * inner bays (-4.86..-3.07, 3.07..4.86) = 1.79 m.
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
        outLightAnchors: MutableList<Triple<Double, Double, Double>>
    ) {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val railBatch = MeshBatchBuilder()
        val fluorescentBatch = MeshBatchBuilder()
        val emergencyBatch = MeshBatchBuilder()

        floorBatch.addBox(20.5f, -0.15f, 0f, 44.0f, 0.30f, 72.0f, 0.32f)
        concreteBatch.addBox(-1.62f, -0.39f, 0f, 0.24f, 0.78f, 72.0f, 0.5f)
        railBatch.addBox(-1.46f, 0.005f, 0f, 0.10f, 0.02f, 72.0f, 0.8f)

        concreteBatch.addBox(-6.65f, -0.93f, 0f, 11.9f, 0.30f, 152.0f, 0.32f)
        concreteBatch.addBox(-12.5f, 4.20f, 0f, 0.60f, 10.60f, 152.0f, 0.28f)
        concreteBatch.addBox(-0.975f, 3.40f, -56.18f, 0.45f, 8.60f, 39.64f, 0.3f)
        concreteBatch.addBox(-0.975f, 3.40f, 56.18f, 0.45f, 8.60f, 39.64f, 0.3f)
        concreteBatch.addBox(-1.02f, 4.15f, -36.18f, 0.48f, 10.10f, 0.36f, 0.35f)
        concreteBatch.addBox(-1.02f, 4.15f, 36.18f, 0.48f, 10.10f, 0.36f, 0.35f)
        concreteBatch.addBox(-6.70f, 7.10f, -56.0f, 12.0f, 0.50f, 40.0f, 0.3f)
        concreteBatch.addBox(-6.70f, 7.10f, 56.0f, 12.0f, 0.50f, 40.0f, 0.3f)
        concreteBatch.addBox(-6.70f, 3.40f, -76.0f, 12.0f, 8.60f, 0.60f, 0.3f)
        concreteBatch.addBox(-6.70f, 3.40f, 76.0f, 12.0f, 8.60f, 0.60f, 0.3f)

        for (rz in -72..72 step 6) {
            val fz = rz.toFloat()
            concreteBatch.addBox(-11.7f, 4.20f, fz, 1.10f, 9.80f, 0.85f, 0.4f)
            concreteBatch.addBox(-10.4f, 7.90f, fz, 2.20f, 1.60f, 0.85f, 0.4f)
            concreteBatch.addBox(-11.4f, 0.45f, fz, 1.60f, 2.40f, 1.05f, 0.4f)
            val beamY = if (rz < -36 || rz > 36) 6.55f else 8.65f
            concreteBatch.addBox(-6.625f, beamY, fz, 11.75f, 0.75f, 0.75f, 0.4f)
            if (rz < -36 || rz > 36) {
                concreteBatch.addBox(-0.925f, 3.40f, fz, 0.65f, 7.20f, 0.80f, 0.4f)
                if (rz % 12 == 0) emergencyBatch.addBox(-11.05f, 2.60f, fz, 0.14f, 0.42f, 0.24f, 1.0f)
            }
        }

        pipeBatch.addCylinder(-11.05f, 5.20f, 0f, 0.22f, 148.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(-11.05f, 4.55f, 0f, 0.14f, 148.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(-7.0f, 6.05f, -56.0f, 0.16f, 40.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(-7.0f, 6.05f, 56.0f, 0.16f, 40.0f, Axis.Z, 8, 0.4f)

        railBatch.addBox(-4.84f, -0.67f, 0f, 0.12f, 0.22f, 148.0f, 1.0f)
        railBatch.addBox(-2.96f, -0.67f, 0f, 0.12f, 0.22f, 148.0f, 1.0f)
        for (zTie in -72..72 step 2) concreteBatch.addBox(-3.90f, -0.73f, zTie.toFloat(), 3.0f, 0.10f, 0.30f, 0.8f)

        concreteBatch.addBox(15.0f, 9.45f, 0f, 56.0f, 0.50f, 72.0f, 0.25f)
        for (gz in -36..36 step 12) concreteBatch.addBox(20.5f, 8.75f, gz.toFloat(), 44.0f, 0.90f, 0.85f, 0.35f)

        tileBatch.addBox(42.68f, 4.60f, -19.5f, 0.36f, 9.20f, 33.0f, 0.35f)
        tileBatch.addBox(42.68f, 4.60f, 19.5f, 0.36f, 9.20f, 33.0f, 0.35f)
        tileBatch.addBox(42.68f, 7.00f, 0f, 0.36f, 4.40f, 6.0f, 0.35f)
        concreteBatch.addBox(42.55f, 4.20f, 0f, 0.70f, 1.20f, 6.0f, 0.4f)
        concreteBatch.addBox(42.55f, 1.80f, -2.60f, 0.70f, 3.60f, 0.80f, 0.4f)
        concreteBatch.addBox(42.55f, 1.80f, 2.60f, 0.70f, 3.60f, 0.80f, 0.4f)
        pipeBatch.addBox(42.55f, 1.80f, -2.25f, 0.76f, 3.60f, 0.12f, 0.5f)
        pipeBatch.addBox(42.55f, 1.80f, 2.25f, 0.76f, 3.60f, 0.12f, 0.5f)
        pipeBatch.addBox(42.55f, 3.65f, 0f, 0.76f, 0.14f, 4.62f, 0.5f)

        tileBatch.addBox(7.87f, 4.60f, -36.18f, 18.26f, 9.20f, 0.36f, 0.35f)
        tileBatch.addBox(32.75f, 4.60f, -36.18f, 19.5f, 9.20f, 0.36f, 0.35f)
        tileBatch.addBox(20.0f, 7.00f, -36.18f, 6.0f, 4.40f, 0.36f, 0.35f)
        concreteBatch.addBox(20.0f, 4.20f, -36.05f, 6.0f, 1.20f, 0.70f, 0.4f)
        concreteBatch.addBox(17.40f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f)
        concreteBatch.addBox(22.60f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f)
        pipeBatch.addBox(17.75f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f)
        pipeBatch.addBox(22.25f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f)
        pipeBatch.addBox(20.0f, 3.65f, -36.05f, 4.62f, 0.14f, 0.76f, 0.5f)

        ChunkGeometryBuilder.addTunnelSegment(
            20.0f, -40.9f, 9.8f, true, 2.2f,
            floorBatch, concreteBatch, tileBatch, pipeBatch, fluorescentBatch, null,
            outStaticColliders, outLightAnchors, 0.0, 0.0,
            true, true, false, false
        )
        floorBatch.addBox(20.0f, -0.15f, -48.0f, 5.1f, 0.30f, 5.1f, 0.4f)
        concreteBatch.addBox(20.0f, 3.75f, -48.0f, 5.1f, 0.30f, 5.1f, 0.4f)
        tileBatch.addBox(20.0f, 1.80f, -50.375f, 4.4f, 3.60f, 0.35f, 0.4f)
        tileBatch.addBox(17.625f, 1.80f, -48.0f, 0.35f, 3.60f, 4.4f, 0.4f)
        fluorescentBatch.addBox(20.0f, 3.55f, -48.0f, 0.8f, 0.06f, 0.8f, 1.0f)
        outLightAnchors.add(Triple(20.0, 3.15, -48.0))
        outStaticColliders.add(AabbCollider(17.8, 22.2, -50.55, -50.2, "north_corner_n"))
        outStaticColliders.add(AabbCollider(17.45, 17.8, -50.2, -45.8, "north_corner_w"))
        ChunkGeometryBuilder.addTunnelSegment(
            32.35f, -48.0f, 20.3f, false, 2.2f,
            floorBatch, concreteBatch, tileBatch, pipeBatch, fluorescentBatch, null,
            outStaticColliders, outLightAnchors, 0.0, 0.0,
            false, false, true, true
        )

        tileBatch.addBox(20.62f, 4.60f, 36.18f, 43.76f, 9.20f, 0.36f, 0.35f)
        for (pz in listOf(-24.0f, -12.0f, 0.0f, 12.0f, 24.0f)) {
            for (px in listOf(11.5f, 27.5f)) {
                concreteBatch.addBox(px, 4.60f, pz, 1.15f, 9.20f, 1.15f, 0.45f)
                concreteBatch.addBox(px, 0.35f, pz, 1.45f, 0.70f, 1.45f, 0.45f)
                concreteBatch.addBox(px, 8.70f, pz, 1.55f, 0.70f, 1.55f, 0.45f)
                outStaticColliders.add(AabbCollider(px - 0.72, px + 0.72, pz - 0.72, pz + 0.72, "pillar"))
            }
        }
        for (bz in listOf(-18.0f, 18.0f)) {
            concreteBatch.addBox(19.5f, 0.50f, bz, 1.4f, 1.0f, 6.0f, 0.5f)
            outStaticColliders.add(AabbCollider(18.8, 20.2, bz - 3.0, bz + 3.0, "concourse_island"))
            ChunkGeometryBuilder.addBenchProp(18.3f, 0f, bz, false, concreteBatch, pipeBatch)
            ChunkGeometryBuilder.addBenchProp(20.7f, 0f, bz, false, concreteBatch, pipeBatch)
            outStaticColliders.add(AabbCollider(17.95, 18.65, bz - 1.15, bz + 1.15, "station_bench"))
            outStaticColliders.add(AabbCollider(20.35, 21.05, bz - 1.15, bz + 1.15, "station_bench"))
        }
        ChunkGeometryBuilder.addCeilingSignProp(40.2f, 4.30f, 0f, true, 9.20f, pipeBatch, fluorescentBatch)
        ChunkGeometryBuilder.addCeilingSignProp(20.0f, 4.30f, -33.7f, false, 9.20f, pipeBatch, fluorescentBatch)

        pipeBatch.addCylinder(3.2f, 8.20f, 0f, 0.20f, 71.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(3.9f, 8.38f, 0f, 0.13f, 71.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(39.8f, 8.10f, 0f, 0.22f, 71.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(20.5f, 8.45f, -24.0f, 0.16f, 43.0f, Axis.X, 8, 0.4f)
        pipeBatch.addCylinder(20.5f, 8.45f, 24.0f, 0.16f, 43.0f, Axis.X, 8, 0.4f)

        val lightPositions = listOf(
            Triple(5.0, 8.55, -24.0), Triple(5.0, 8.55, -8.0), Triple(5.0, 8.55, 8.0), Triple(5.0, 8.55, 24.0),
            Triple(19.5, 8.55, -24.0), Triple(19.5, 8.55, -8.0), Triple(19.5, 8.55, 8.0), Triple(19.5, 8.55, 24.0),
            Triple(35.0, 8.55, -16.0), Triple(35.0, 8.55, 0.0), Triple(35.0, 8.55, 16.0),
            Triple(-1.5, 6.20, -16.0), Triple(-1.5, 6.20, 0.0), Triple(-1.5, 6.20, 16.0)
        )
        lightPositions.forEach { (lx, ly, lz) ->
            fluorescentBatch.addBox(lx.toFloat(), ly.toFloat(), lz.toFloat(), 0.28f, 0.10f, 3.2f, 1.0f)
            pipeBatch.addBox(lx.toFloat(), (ly + 0.10).toFloat(), lz.toFloat(), 0.42f, 0.10f, 3.4f, 0.8f)
            outLightAnchors.add(Triple(lx, if (lx < 0.0) ly - 1.2 else ly - 1.8, lz))
        }

        addStaticBatch(engine, scene, concreteBatch, materials.concreteInstance, true, outStatics)
        addStaticBatch(engine, scene, floorBatch, materials.concreteFloorInstance, false, outStatics)
        addStaticBatch(engine, scene, tileBatch, materials.tileWallInstance, true, outStatics)
        addStaticBatch(engine, scene, pipeBatch, materials.rustedMetalInstance, true, outStatics)
        addStaticBatch(engine, scene, railBatch, materials.railMetalInstance, false, outStatics)
        addStaticBatch(engine, scene, fluorescentBatch, materials.fluorescentInstance, false, outStatics)
        addStaticBatch(engine, scene, emergencyBatch, materials.emergencyLightInstance, false, outStatics)

        // Platform-edge colliders at x = -1.50 around the 4 doorway bays:
        // outer bays 1.80 m (-16.83..-15.03, 15.03..16.83), inner bays 1.79 m (-4.86..-3.07, 3.07..4.86).
        outStaticColliders.add(AabbCollider(-1.82, -1.48, -36.20, -16.87, "platform_edge_1"))
        outStaticColliders.add(AabbCollider(-1.82, -1.48, -14.99, -4.90, "platform_edge_2"))
        outStaticColliders.add(AabbCollider(-1.82, -1.48, -3.03, 3.03, "platform_edge_3"))
        outStaticColliders.add(AabbCollider(-1.82, -1.48, 4.90, 14.99, "platform_edge_4"))
        outStaticColliders.add(AabbCollider(-1.82, -1.48, 16.87, 36.20, "platform_edge_5"))

        doorwayBaysZ.forEach { (zMin, zMax) ->
            outDockedBarrierColliders.add(AabbCollider(-1.82, -1.48, zMin - 0.06, zMax + 0.06, "platform_door_lock"))
        }

        outStaticColliders.add(AabbCollider(42.20, 42.90, -36.20, -2.20, "station_east_n"))
        outStaticColliders.add(AabbCollider(42.20, 42.90, 2.20, 36.20, "station_east_s"))
        outStaticColliders.add(AabbCollider(-1.80, 17.80, -36.40, -35.70, "station_north_w"))
        outStaticColliders.add(AabbCollider(22.20, 42.90, -36.40, -35.70, "station_north_e"))
        outStaticColliders.add(AabbCollider(-1.80, 42.90, 35.80, 36.40, "station_south"))
    }

    private fun addStaticBatch(
        engine: Engine,
        scene: Scene,
        batch: MeshBatchBuilder,
        material: MaterialInstance,
        castShadows: Boolean,
        outStatics: MutableList<WorldRenderEntity>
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
        scene.addEntity(entity)
        outStatics.add(WorldRenderEntity(entity, mesh, 0.0, 0.0, 0.0, castShadows))
    }
}
