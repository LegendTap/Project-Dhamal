package com.example.world.render

import kotlin.math.PI

/**
 * Measured geometry metadata and recenter / rotate-90-Y / end-to-end tiling math for
 * models/test_modular.glb (debug-only POS DBG preview; NOT used in normal gameplay).
 *
 * In glTF world space, every module's repeat axis is 5.0 m along X with a corner pivot (x in [-5, 0]).
 * Rotating +90 degrees about Y moves that 5.0 m repeat axis onto Z (the train axis) and maps the
 * perpendicular span (~19.16 m floor/wall/ceiling, ~11.81/12.64 m track beds) onto X.
 *
 * Canonical reference scale (wide station/platform decks only; NOT narrow 4.4 m corridors):
 * 1.0667x -> 5.0 * 1.0667 = 5.3335 m per tile; 3 tiles = 16.0005 m (matches the 16 m cell grid).
 * Texture budget estimate (12 embedded JPEG maps):
 * 1024x1024 = 48 MiB RGBA8 / ~64 MiB w/ mips (est.); 512x512 = 12 MiB RGBA8 / ~16 MiB w/ mips (est.).
 */
enum class TestModularModule(
    val nodeIndex: Int,
    val meshName: String,
    val triangles: Int,
    val sizeX: Float,
    val sizeY: Float,
    val sizeZ: Float,
    val centerX: Float,
    val centerZ: Float,
    val refY: Float
) {
    FLOOR(
        nodeIndex = 0,
        meshName = "SueloModularModular_LP_SueloModular_0",
        triangles = 20,
        sizeX = 4.9996f, sizeY = 0.1941f, sizeZ = 19.1552f,
        centerX = -2.5002f, centerZ = -5.5776f, refY = -0.0001f // top flush at y = 0
    ),
    TRACK_BED(
        nodeIndex = 1,
        meshName = "SueloVias_LP_SueloVias_0",
        triangles = 28,
        sizeX = 4.9997f, sizeY = 1.4364f, sizeZ = 11.8076f,
        centerX = -2.5002f, centerZ = -3.3476f, refY = 0.0f // bottom sits on floor
    ),
    TRACK_TUNNEL(
        nodeIndex = 2,
        meshName = "SueloViasTunel_LP.010_SueloVias_0",
        triangles = 20,
        sizeX = 5.0004f, sizeY = 0.2769f, sizeZ = 12.6363f,
        centerX = -2.4998f, centerZ = -3.3476f, refY = 0.0f // bottom sits on floor
    ),
    WALL(
        nodeIndex = 3,
        meshName = "ParedModular_LP_ParedesModulares_0",
        triangles = 4,
        sizeX = 4.9996f, sizeY = 3.0049f, sizeZ = 19.1552f,
        centerX = -2.5002f, centerZ = -9.5776f, refY = 0.0f // bottom sits on floor
    ),
    CEILING(
        nodeIndex = 4,
        meshName = "TechoModularVias_LP_Techos Modulares_0",
        triangles = 92,
        sizeX = 4.9996f, sizeY = 1.9538f, sizeZ = 19.1552f,
        centerX = -2.5002f, centerZ = -7.1167f, refY = -0.4519f // base sits on wall top
    );

    /** Recenter shift applied before rotate+scale so the module center sits at the slot origin. */
    val pivotOffsetX: Float get() = -centerX
    val pivotOffsetY: Float get() = -refY
    val pivotOffsetZ: Float get() = -centerZ
}

data class TestModularSlotSpec(
    val module: TestModularModule,
    val tileIndex: Int,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val rotYRad: Float,
    val scale: Float
)

data class TestModularDebugSnapshot(
    val visible: Boolean = false,
    val status: String = "IDLE",
    val activeScale: Float = TestModularLayout.DEFAULT_SCALE,
    val loadTimeMs: Long = 0L,
    val shaVerifyMs: Long = 0L,
    val diskBytes: Int = TestModularAssetCache.EXPECTED_BYTES,
    val estimatedGpuMipsBytes: Long = TestModularAssetCache.ESTIMATED_GPU_MIPS_BYTES,
    val uniqueTriangles: Int = TestModularLayout.UNIQUE_TRIANGLES,
    val tiledTriangles: Int = TestModularLayout.TILED_TRIANGLES,
    val instanceCount: Int = TestModularLayout.TOTAL_INSTANCES,
    val tileStepZ: Float = TestModularLayout.TILE_REPEAT_M * TestModularLayout.DEFAULT_SCALE,
    val error: String? = null
)

object TestModularLayout {
    const val TILE_REPEAT_M = 5.0f
    const val TILE_COUNT = 3
    /** Canonical reference scale locked for wide station/platform decks (3 tiles = 16.0005 m). */
    const val CANONICAL_SCALE = 1.0667f
    const val DEFAULT_SCALE = CANONICAL_SCALE
    /** Canonical 1.0667x plus 1.0x and 0.8x retained for side-by-side POS DBG comparison. */
    val SUPPORTED_SCALES: FloatArray = floatArrayOf(1.0f, CANONICAL_SCALE, 0.8f)
    const val ROT_Y_90_RAD: Float = (PI * 0.5).toFloat()

    /** Placed cleanly east of the docked train (x in [-6.025, -1.775]) & doorway aisle. */
    const val BAY_WEST_EDGE_X = 2.4
    const val FLOOR_LIFT_Y = 0.02
    const val MAIN_BAY_CENTER_Z = -2.5
    const val TRACK_BAY_CENTER_Z = 13.5

    val UNIQUE_TRIANGLES: Int = TestModularModule.entries.sumOf { it.triangles }
    val TILED_TRIANGLES: Int = UNIQUE_TRIANGLES * TILE_COUNT
    val TOTAL_INSTANCES: Int = TestModularModule.entries.size * TILE_COUNT

    /**
     * Generates the 15 tiled module slots (5 modules x 3 tiles end-to-end along Z) at [scale].
     * All pieces are recentered from their corner pivots, rotated +90 deg about Y, and placed
     * alongside the docked train on the east station platform.
     */
    fun buildTiledSlots(scale: Float): List<TestModularSlotSpec> {
        val stepZ = (TILE_REPEAT_M * scale).toDouble()
        val floorCenterX = BAY_WEST_EDGE_X + TestModularModule.FLOOR.sizeZ * 0.5 * scale
        val trackCenterX = BAY_WEST_EDGE_X + TestModularModule.TRACK_BED.sizeZ * 0.5 * scale
        val tunnelCenterX =
            BAY_WEST_EDGE_X + (TestModularModule.TRACK_BED.sizeZ + 1.2) * scale +
                TestModularModule.TRACK_TUNNEL.sizeZ * 0.5 * scale

        val mainZBase = MAIN_BAY_CENTER_Z * scale
        val trackZBase = TRACK_BAY_CENTER_Z * scale
        val wallTopY = FLOOR_LIFT_Y + TestModularModule.WALL.sizeY * scale

        val slots = ArrayList<TestModularSlotSpec>(TOTAL_INSTANCES)
        val halfSpan = (TILE_COUNT - 1) * 0.5

        for (tileIdx in 0 until TILE_COUNT) {
            val zOff = (tileIdx - halfSpan) * stepZ
            slots.add(TestModularSlotSpec(TestModularModule.FLOOR, tileIdx, floorCenterX, FLOOR_LIFT_Y, mainZBase + zOff, ROT_Y_90_RAD, scale))
            slots.add(TestModularSlotSpec(TestModularModule.WALL, tileIdx, floorCenterX, FLOOR_LIFT_Y, mainZBase + zOff, ROT_Y_90_RAD, scale))
            slots.add(TestModularSlotSpec(TestModularModule.CEILING, tileIdx, floorCenterX, wallTopY, mainZBase + zOff, ROT_Y_90_RAD, scale))
            slots.add(TestModularSlotSpec(TestModularModule.TRACK_BED, tileIdx, trackCenterX, FLOOR_LIFT_Y, trackZBase + zOff, ROT_Y_90_RAD, scale))
            slots.add(TestModularSlotSpec(TestModularModule.TRACK_TUNNEL, tileIdx, tunnelCenterX, FLOOR_LIFT_Y, trackZBase + zOff, ROT_Y_90_RAD, scale))
        }
        return slots
    }

    /** Formats a scale label matching the requested values (`1.0`, `1.0667`, `0.8`). */
    fun formatScaleLabel(scale: Float): String = when {
        kotlin.math.abs(scale - 1.0f) < 0.001f -> "1.0"
        kotlin.math.abs(scale - 1.0667f) < 0.001f -> "1.0667"
        kotlin.math.abs(scale - 0.8f) < 0.001f -> "0.8"
        else -> "%.4f".format(java.util.Locale.US, scale)
    }
}
