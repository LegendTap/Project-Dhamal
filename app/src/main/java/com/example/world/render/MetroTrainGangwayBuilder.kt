package com.example.world.render

import com.example.graphics.MaterialFactory
import com.example.world.MetroTrainGeometrySpec
import com.example.world.TrainAttachedEntity
import com.google.android.filament.Engine

/**
 * Pure-Kotlin geometry spec + runtime builder for the inter-car gangway bridge spanning
 * `Z in [-0.8619, +0.8619]` (1.7238 m gap in `train_SueloInterior`).
 *
 * Places the dark ribbed vestibule floor flush at world y = 0.0000 m (train-local y = 0.1345 m),
 * accordion bellows side walls at X = ±1.18 m (2.24 m clear width), and a sealed roof hood.
 */
data class GangwayBridgeSpec(
    val floorTopLocalY: Float,
    val floorZMin: Float,
    val floorZMax: Float,
    val clearWidthX: Float,
    val boxes: List<PureBox>
)

object MetroTrainGangwayLayout {
    fun buildGangwaySpec(): GangwayBridgeSpec {
        val zMin = MetroTrainGeometrySpec.GANGWAY_GAP_MIN_Z.toFloat() - 0.10f // slight overlap onto car decks
        val zMax = MetroTrainGeometrySpec.GANGWAY_GAP_MAX_Z.toFloat() + 0.10f
        val spanZ = zMax - zMin
        val floorTop = MetroTrainGeometrySpec.FLOOR_OFFSET_Y.toFloat() // 0.1345 m -> world 0.0000 m
        val floorThick = 0.14f
        val sideX = MetroTrainGeometrySpec.GANGWAY_BELLOWS_HALF_WIDTH_X.toFloat()
        val sideThick = 0.10f
        val roofY = MetroTrainGeometrySpec.MODEL_CEILING_MIN_Y.toFloat() + 0.08f
        val wallH = roofY - floorTop

        val boxes = ArrayList<PureBox>(12)
        // Solid bridge deck seated flush at floorTop (local 0.1345 -> world 0.0000)
        boxes.add(
            PureBox(
                "gangway_floor_bridge",
                0f, floorTop - floorThick * 0.5f, 0f,
                sideX * 2f + 0.12f, floorThick, spanZ, 0.8f,
                MeshMaterialRole.RUSTED_METAL, emitsCollider = false, castShadows = false
            )
        )
        // Transverse steel grip ribs across the bridge floor
        for (rz in listOf(-0.66f, -0.33f, 0.0f, 0.33f, 0.66f)) {
            boxes.add(
                PureBox(
                    "gangway_rib_$rz",
                    0f, floorTop + 0.002f, rz,
                    sideX * 1.92f, 0.006f, 0.06f, 1.0f,
                    MeshMaterialRole.RAIL_METAL, emitsCollider = false, castShadows = false
                )
            )
        }
        // Accordion bellows side panels (outside clear walkway)
        boxes.add(
            PureBox(
                "gangway_bellows_w",
                -sideX, floorTop + wallH * 0.5f, 0f,
                sideThick, wallH, spanZ + 0.16f, 0.7f,
                MeshMaterialRole.CONCRETE_WALL, emitsCollider = false, castShadows = false
            )
        )
        boxes.add(
            PureBox(
                "gangway_bellows_e",
                sideX, floorTop + wallH * 0.5f, 0f,
                sideThick, wallH, spanZ + 0.16f, 0.7f,
                MeshMaterialRole.CONCRETE_WALL, emitsCollider = false, castShadows = false
            )
        )
        // Sealed roof hood
        boxes.add(
            PureBox(
                "gangway_roof_hood",
                0f, roofY + 0.06f, 0f,
                sideX * 2f + sideThick, 0.12f, spanZ + 0.24f, 0.7f,
                MeshMaterialRole.RUSTED_METAL, emitsCollider = false, castShadows = false
            )
        )
        return GangwayBridgeSpec(
            floorTopLocalY = floorTop,
            floorZMin = MetroTrainGeometrySpec.GANGWAY_GAP_MIN_Z.toFloat(),
            floorZMax = MetroTrainGeometrySpec.GANGWAY_GAP_MAX_Z.toFloat(),
            clearWidthX = (sideX - sideThick * 0.5f) * 2f,
            boxes = boxes
        )
    }
}

object MetroTrainGangwayBuilder {
    fun buildAndAttach(
        engine: Engine,
        materials: MaterialFactory,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Int {
        val spec = MetroTrainGangwayLayout.buildGangwaySpec()
        val batched = LandmarkGeometryCatalog.batchByRole(spec.boxes, emptyList(), "metro_gangway")
        var totalTris = 0
        for (pureMesh in batched) {
            val gpu = LandmarkBuilder.uploadPureMesh(engine, pureMesh)
            val mat = LandmarkBuilder.materialForRole(materials, pureMesh.role)
            val ent = renderAssembler.createRenderable(gpu, mat, castShadows = false, receiveShadows = true)
            outAttachedStatics.add(TrainAttachedEntity(ent, gpu, 0.0, 0.0, 0.0))
            totalTris += pureMesh.indices.size / 3
        }
        return totalTris
    }
}
