package com.example

import com.example.world.WorldChunkManager
import com.example.world.render.WindowGlassPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowGlassPolicyTest {

    @Test
    fun testThresholdEliminatesGrimeTeethWhileKeepingWallsAndMullionSolid() {
        val thr = WindowGlassPolicy.SOLID_MASK_THRESHOLD
        assertEquals(0.915f, thr, 1e-5f)
        assertEquals(thr, WorldChunkManager.GLB_WINDOW_MASK_THRESHOLD, 1e-5f)
        assertTrue("Threshold must clear [0.75, 0.915) grime tooth band", WindowGlassPolicy.isThresholdClearOfGrimeTeeth(thr))
        assertFalse("Legacy 0.42f frosted threshold must fail teeth check", WindowGlassPolicy.isThresholdClearOfGrimeTeeth(WindowGlassPolicy.LEGACY_FROSTED_THRESHOLD))
        assertFalse("Original 0.78f threshold slices grime teeth band", WindowGlassPolicy.isThresholdClearOfGrimeTeeth(WindowGlassPolicy.ORIGINAL_GLB_THRESHOLD))

        val solidCoverage = WindowGlassPolicy.estimatedSolidCoverage(thr)
        assertTrue("Solid coverage at 0.915f should remain ~0.89..0.92 (walls + gasket + mullion), got $solidCoverage", solidCoverage in 0.89f..0.92f)
        assertEquals(1.0f, WindowGlassPolicy.estimatedSolidCoverage(0.42f), 1e-4f)
    }

    @Test
    fun testSharedMeshDepthWriteAndPolygonOffsetSafety() {
        assertTrue("Shared Object_10/Object_11 material MUST keep depthWrite=true", WindowGlassPolicy.SHARED_MESH_REQUIRES_DEPTH_WRITE)
        assertTrue("Center mullion shares material with glass", WindowGlassPolicy.MULLION_SHARES_GLASS_MATERIAL)
        assertEquals(0f, WindowGlassPolicy.POLYGON_OFFSET_SLOPE, 1e-6f)
        assertEquals(0f, WindowGlassPolicy.POLYGON_OFFSET_CONSTANT, 1e-6f)
        assertEquals(listOf("Object_10", "Object_11"), WindowGlassPolicy.TARGET_GLB_NODES)
    }

    @Test
    fun testSeparateBlendGlassConfigDisablesDepthWrite() {
        assertFalse("Standalone BLEND architectural glazing must disable depthWrite", WindowGlassPolicy.BLEND_GLASS_DEPTH_WRITE)
        assertTrue("Architectural glass alpha must stay subtly see-through", WindowGlassPolicy.BLEND_GLASS_ALPHA in 0.08f..0.25f)
    }
}
