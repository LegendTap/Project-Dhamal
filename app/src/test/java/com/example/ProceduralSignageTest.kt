package com.example

import com.example.world.render.LandmarkGeometryCatalog
import com.example.world.render.MeshMaterialRole
import com.example.world.render.ProceduralSignageBuilder
import com.example.world.render.PureAxis
import com.example.world.render.PureSignAnchor
import com.example.world.render.SpatialDeceptionHook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProceduralSignageTest {

    @Test
    fun testHorizontalRunLengthMergingReducesQuadsAndProducesValidMeshes() {
        val phrases = listOf("IND HALL", "RESERVOIR T1", "FREIGHT YARD", "SOUTH SEALED", "WEST -6M", "SPIRE T1-T4")
        for (axis in listOf(PureAxis.Z, PureAxis.X)) {
            for (positive in listOf(true, false)) {
                for (phrase in phrases) {
                    val anchor = PureSignAnchor(phrase, 10.0, 4.0, -5.0, axis, positive, 0.045f, MeshMaterialRole.SIGNAGE_AMBER)
                    val mesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, "test_sign")
                    val report = LandmarkGeometryCatalog.validateMesh(mesh)
                    assertTrue("Invalid stencil mesh for '$phrase' ($axis/$positive): $report", report.isValid)

                    val naivePixels = ProceduralSignageBuilder.countNaivePixels(phrase)
                    val mergedQuads = mesh.indices.size / 6
                    assertTrue(
                        "Horizontal run merge must reduce quads for '$phrase': merged=$mergedQuads vs naive=$naivePixels",
                        mergedQuads < naivePixels
                    )
                }
            }
        }
    }

    @Test
    fun testSpatialDeceptionHookOverrideAndExactRollback() {
        val hook = SpatialDeceptionHook()
        val anchor = PureSignAnchor("SOUTH SEALED", 20.0, 4.1, 35.7, PureAxis.Z, false, 0.042f, MeshMaterialRole.SIGNAGE_AMBER, "SOUTH OPEN")

        val canonicalMesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, "south_sign", hook)
        assertEquals(0, hook.activeOverrideCount)

        hook.applyOverride("south_sign", "SOUTH OPEN")
        assertEquals(1, hook.activeOverrideCount)
        assertEquals("SOUTH OPEN", hook.resolveText("south_sign", anchor.text))
        val deceptiveMesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, "south_sign", hook)
        assertTrue(LandmarkGeometryCatalog.validateMesh(deceptiveMesh).isValid)

        hook.rollback("south_sign")
        assertEquals(0, hook.activeOverrideCount)
        val rolledBackMesh = ProceduralSignageBuilder.buildMergedSignMesh(anchor, "south_sign", hook)
        assertEquals("Rollback must produce identical vertices to canonical mesh", canonicalMesh.vertices, rolledBackMesh.vertices)
        assertEquals("Rollback must produce identical indices to canonical mesh", canonicalMesh.indices, rolledBackMesh.indices)
    }
}
