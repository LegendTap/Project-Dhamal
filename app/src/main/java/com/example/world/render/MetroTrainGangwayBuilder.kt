package com.example.world.render

import com.example.graphics.MaterialFactory
import com.example.world.MetroTrainGeometrySpec
import com.example.world.TrainAttachedEntity
import com.google.android.filament.Engine

/**
 * Pure-Kotlin geometry spec + runtime builder for the inter-car gangway gap spanning
 * `Z in [-0.8619, +0.8619]` (1.7238 m gap in `train_SueloInterior`).
 *
 * Leaves the inter-car gap naturally open (no solid grey wall, bellows, ribs, or roof hood) so
 * it matches the real R46 coupled-end profile; invisible walk-floor collision is handled by
 * `WorldChunkManager.sampleFloorHeight` (world y = 0.0000 m) and side guardrails live in
 * `MetroTrainGeometrySpec.buildTrainLocalStaticColliders()` (`|X| > 0.45 m`).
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
        val floorTop = MetroTrainGeometrySpec.FLOOR_OFFSET_Y.toFloat() // 0.1345 m -> world 0.0000 m
        return GangwayBridgeSpec(
            floorTopLocalY = floorTop,
            floorZMin = MetroTrainGeometrySpec.GANGWAY_GAP_MIN_Z.toFloat(),
            floorZMax = MetroTrainGeometrySpec.GANGWAY_GAP_MAX_Z.toFloat(),
            clearWidthX = 0.90f, // matches invisible walk corridor |X| <= 0.45 m
            boxes = emptyList()
        )
    }
}

object MetroTrainGangwayBuilder {
    fun buildAndAttach(
        @Suppress("UNUSED_PARAMETER") engine: Engine,
        @Suppress("UNUSED_PARAMETER") materials: MaterialFactory,
        @Suppress("UNUSED_PARAMETER") renderAssembler: WorldRenderAssembler,
        @Suppress("UNUSED_PARAMETER") outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Int {
        // Intentionally emits 0 boxes / 0 triangles for a clean open inter-car gap.
        return 0
    }
}
