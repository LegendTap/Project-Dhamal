package com.example

import com.example.world.StationGeometryLayout
import com.example.world.TransitController
import com.example.world.WorldChunkManager
import com.example.world.render.FilamentTextureUsageFlags
import com.example.world.render.FloorLiningLifecycleState
import com.example.world.render.FloorVisibilityPolicy
import com.example.world.render.LiningAttachmentCheckInput
import com.example.world.render.LiningInternalFormat
import com.example.world.render.LiningWrapMode
import com.example.world.render.MetroLiningAttachmentPolicy
import com.example.world.render.MetroLiningDebugSnapshot
import com.example.world.render.MetroLiningMaterialPresets
import com.example.world.render.MetroLiningTangentMath
import com.example.world.render.MetroLiningTextureSpecs
import com.example.world.render.MetroLiningVertexLayout
import com.example.world.render.MetroModularAssetCache
import com.example.world.render.MetroModularGlbTextureExtractor
import com.example.world.render.MetroModularLiningLayout
import com.example.world.render.MetroModularRoleCatalog
import com.example.world.render.ModularPieceRole
import com.example.world.render.TestModularDebugSnapshot
import com.example.world.render.TrackCaveDetailBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Targeted JVM regression suite for UNI 5v Modular Lining Hotfix:
 * - Fix 1: Atomic FloorVisibilityPolicy across reopen, Engine-generation bump, detachment, failure, cruise.
 * - Fix 2: Clean 3-stream vertex descriptor, orthogonal right-handed tangent quaternions, real GLB JPEG extraction.
 * - Fix 3: Matte/satin PBR presets overriding baked glossy MR maps (0.27 floor / 0.165 wall).
 * - Fix 4: Zero gaps/overlaps between tactile strip runs and doorway plain pockets + intact curb/overhang bounds.
 * - Fix 5: Tightened WALL_ACCENT UV bounds, exact 498t/14dc layout totals, test_modular default OFF, SOUTH SEALED sign.
 */
class MetroModularHotfixTest {

    @Test
    fun testFix1AtomicFloorVisibilityPolicyHandlesReopenEngineBumpAndFailures() {
        // Ready on current Engine generation -> show lining, hide procedural floor
        val ready = FloorLiningLifecycleState(
            engineGeneration = 2L, builtForEngineGeneration = 2L, liningEnabledPref = true,
            status = "OK", floorEntityCount = 5, allEntitiesValidAndInScene = true, stationHiddenForCruise = false
        )
        val dReady = FloorVisibilityPolicy.decide(ready)
        assertTrue(dReady.showModularLining)
        assertFalse(dReady.showProceduralFloor)
        assertFalse(dReady.requiresRebuild)

        // Engine recreated (stale generation) -> NEVER leave floor blank; restore procedural & trigger rebuild
        val staleGen = ready.copy(engineGeneration = 3L, builtForEngineGeneration = 2L)
        val dStale = FloorVisibilityPolicy.decide(staleGen)
        assertFalse(dStale.showModularLining)
        assertTrue(dStale.showProceduralFloor)
        assertTrue(dStale.requiresRebuild)

        // Entity silently detached from Scene -> NEVER leave floor blank; restore procedural & trigger rebuild
        val detached = ready.copy(allEntitiesValidAndInScene = false)
        val dDetached = FloorVisibilityPolicy.decide(detached)
        assertFalse(dDetached.showModularLining)
        assertTrue(dDetached.showProceduralFloor)
        assertTrue(dDetached.requiresRebuild)

        // Zero floor entities -> restore procedural & rebuild
        val empty = ready.copy(floorEntityCount = 0)
        val dEmpty = FloorVisibilityPolicy.decide(empty)
        assertFalse(dEmpty.showModularLining)
        assertTrue(dEmpty.showProceduralFloor)
        assertTrue(dEmpty.requiresRebuild)

        // Lining load/attach FAILED -> auto fall back to procedural floor (no void, no retry loop)
        val failed = ready.copy(status = "FAILED", allEntitiesValidAndInScene = false)
        val dFailed = FloorVisibilityPolicy.decide(failed)
        assertFalse(dFailed.showModularLining)
        assertTrue(dFailed.showProceduralFloor)
        assertFalse(dFailed.requiresRebuild)

        // User toggled OFF -> procedural floor visible
        val disabled = ready.copy(liningEnabledPref = false)
        val dDisabled = FloorVisibilityPolicy.decide(disabled)
        assertFalse(dDisabled.showModularLining)
        assertTrue(dDisabled.showProceduralFloor)
        assertFalse(dDisabled.requiresRebuild)

        // During CRUISE -> both hidden cleanly
        val cruise = ready.copy(stationHiddenForCruise = true)
        val dCruise = FloorVisibilityPolicy.decide(cruise)
        assertFalse(dCruise.showModularLining)
        assertFalse(dCruise.showProceduralFloor)
        assertFalse(dCruise.requiresRebuild)
    }

    @Test
    fun testFix2VertexLayoutDescriptorAndTangentFramesAreValidAndOrthogonal() {
        assertEquals(3, MetroLiningVertexLayout.BUFFER_COUNT)
        assertEquals(36, MetroLiningVertexLayout.TOTAL_BYTES_PER_VERTEX)
        assertFalse(MetroLiningVertexLayout.HAS_COLOR_0)
        assertFalse(MetroLiningVertexLayout.HAS_UV_1)
        assertFalse(MetroLiningVertexLayout.USES_GLTFIO_UBERSHADER)

        assertEquals(listOf("POSITION", "TANGENTS", "UV0"), MetroLiningVertexLayout.ATTRIBUTES.map { it.name })
        assertEquals(listOf(12, 16, 8), MetroLiningVertexLayout.ATTRIBUTES.map { it.strideBytes })

        val quads = MetroModularLiningLayout.buildAllGameplayQuads(WorldChunkManager.DOORWAY_BAYS_Z)
        assertTrue(quads.isNotEmpty())
        for (q in quads) {
            val nLen = sqrt(q.nx * q.nx + q.ny * q.ny + q.nz * q.nz)
            assertTrue("Non-finite or non-unit normal on ${q.subTag}", nLen.isFinite() && abs(nLen - 1f) < 1e-4f)
            val quat = MetroLiningTangentMath.frameToTangentQuat(q.tx, q.ty, q.tz, q.nx, q.ny, q.nz)
            val qLen = sqrt(quat[0] * quat[0] + quat[1] * quat[1] + quat[2] * quat[2] + quat[3] * quat[3])
            assertTrue("Non-unit tangent quaternion on ${q.subTag}: $qLen", qLen.isFinite() && abs(qLen - 1f) < 1e-4f)

            // Reconstruct matrix columns [T, B, N] from quaternion and verify right-handedness & normal match
            val x = quat[0]; val y = quat[1]; val z = quat[2]; val w = quat[3]
            val cTx = 1f - 2f * (y * y + z * z); val cTy = 2f * (x * y + z * w); val cTz = 2f * (x * z - y * w)
            val cBx = 2f * (x * y - z * w); val cBy = 1f - 2f * (x * x + z * z); val cBz = 2f * (y * z + x * w)
            val cNx = 2f * (x * z + y * w); val cNy = 2f * (y * z - x * w); val cNz = 1f - 2f * (x * x + y * y)

            assertTrue("Reconstructed normal drifted on ${q.subTag}", abs(cNx - q.nx) < 1e-3f && abs(cNy - q.ny) < 1e-3f && abs(cNz - q.nz) < 1e-3f)
            assertTrue("T·N not orthogonal on ${q.subTag}", abs(cTx * cNx + cTy * cNy + cTz * cNz) < 1e-3f)
            assertTrue("T·B not orthogonal on ${q.subTag}", abs(cTx * cBx + cTy * cBy + cTz * cBz) < 1e-3f)
            assertTrue("B·N not orthogonal on ${q.subTag}", abs(cBx * cNx + cBy * cNy + cBz * cNz) < 1e-3f)

            val det = cTx * (cBy * cNz - cBz * cNy) - cBx * (cTy * cNz - cTz * cNy) + cNx * (cTy * cBz - cTz * cBy)
            assertEquals("Left-handed tangent frame on ${q.subTag}", 1f, det, 1e-3f)

            for (uv in listOf(q.u0, q.v0, q.u1, q.v1, q.u2, q.v2, q.u3, q.v3)) {
                assertTrue("Non-finite UV on ${q.subTag}: $uv", uv.isFinite())
            }
        }
    }

    @Test
    fun testFix2GlbTextureExtractorLoadsValidJpegsByMaterialName() {
        val bytes = File("src/main/assets/${MetroModularAssetCache.ASSET_PATH}").readBytes()
        val buf = ByteBuffer.wrap(bytes)

        val floor = MetroModularGlbTextureExtractor.extractByMaterialName(buf, MetroModularRoleCatalog.KEY_PLATFORM_FLOOR)
        assertEquals(101_165, floor.baseColorJpeg.size)
        assertNotNull(floor.normalJpeg)
        val floorNormal = floor.normalJpeg!!
        assertEquals(99_953, floorNormal.size)
        assertJpegSoi(floor.baseColorJpeg)
        assertJpegSoi(floorNormal)

        val wall = MetroModularGlbTextureExtractor.extractByMaterialName(buf, MetroModularRoleCatalog.KEY_WALL_TILE_MAT)
        assertEquals(50_679, wall.baseColorJpeg.size)
        assertNotNull(wall.normalJpeg)
        val wallNormal = wall.normalJpeg!!
        assertEquals(36_878, wallNormal.size)
        assertJpegSoi(wall.baseColorJpeg)
        assertJpegSoi(wallNormal)

        try {
            MetroModularGlbTextureExtractor.extractByMaterialName(buf, "NonExistentMaterial")
            fail("Expected exception for missing material name")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    @Test
    fun testFix3MatteSatinPresetsOverrideGlossyBakedRoughness() {
        assertEquals(0.0f, MetroLiningMaterialPresets.FLOOR.metallic, 1e-5f)
        assertTrue("Floor roughness must be matte/satin >= 0.75", MetroLiningMaterialPresets.FLOOR.roughness >= 0.75f)
        assertTrue("Floor reflectance must be tamed <= 0.30", MetroLiningMaterialPresets.FLOOR.reflectance <= 0.30f)
        assertTrue("Floor normalScale must be softened <= 0.35", MetroLiningMaterialPresets.FLOOR.normalScale <= 0.35f)

        assertEquals(0.0f, MetroLiningMaterialPresets.WALL_ACCENT.metallic, 1e-5f)
        assertTrue("WALL_ACCENT roughness must be matte/satin >= 0.80", MetroLiningMaterialPresets.WALL_ACCENT.roughness >= 0.80f)
        assertTrue("WALL_ACCENT reflectance must be tamed <= 0.25", MetroLiningMaterialPresets.WALL_ACCENT.reflectance <= 0.25f)
        assertTrue("WALL_ACCENT normalScale must be softened <= 0.30", MetroLiningMaterialPresets.WALL_ACCENT.normalScale <= 0.30f)

        assertTrue(MetroLiningMaterialPresets.WALL_PLAIN.wrapRepeat)
        assertTrue(MetroLiningMaterialPresets.WALL_PLAIN.roughness >= 0.80f)
        assertEquals(13_981_012L, MetroLiningMaterialPresets.ESTIMATED_GLB_TEXTURES_GPU_MIPS_BYTES)
    }

    @Test
    fun testFix4EdgeStripAndDoorwayPocketsHaveZeroGapsOrOverlapsAndOverhangPreserved() {
        val doorways = WorldChunkManager.DOORWAY_BAYS_Z
        val edgeQuads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(
            MetroModularLiningLayout.buildCentralMetroEdgeRuns(doorways)
        )
        val plainEdgeQuads = MetroModularLiningLayout.buildPlainFloorQuads(doorways)
            .filter { it.subTag == "doorway_plain_tile" }

        // Along the entire platform edge band x in [-1.50, innerX], tactile+curb runs and doorway plain pockets
        // must partition [-36, +36] with ZERO gaps and ZERO overlaps (prevents black cutouts & Z-fighting).
        val tactileRuns = edgeQuads.filter { it.subTag.endsWith("_tactile") }.map { it.minZ to it.maxZ }
        val pocketRuns = plainEdgeQuads.map { it.minZ to it.maxZ }
        val combined = (tactileRuns + pocketRuns).sortedBy { it.first }
        assertEquals(-36.0f, combined.first().first, 1e-3f)
        assertEquals(36.0f, combined.last().second, 1e-3f)
        for (i in 0 until combined.size - 1) {
            assertEquals("Gap or overlap along edge strip at index $i", combined[i].second, combined[i + 1].first, 1e-3f)
        }

        val spec = StationGeometryLayout.buildCentralMetroSpec(doorways)
        val overhang = spec.boxes.first { it.tag == "platform_overhang" }
        val trainEastPeak = TransitController.TRAIN_ORIGIN_X + TransitController.TRAIN_HALF_WIDTH_X + TransitController.MAX_SWAY_PEAK_X
        assertEquals(-1.74, overhang.minX, 1e-4)
        assertEquals(-1.50, overhang.maxX, 1e-4)
        assertEquals(0.0, overhang.maxY, 1e-4)
        assertTrue(overhang.minX - trainEastPeak >= 0.02)
        assertTrue(edgeQuads.minOf { it.minX }.toDouble() - trainEastPeak >= 0.26)
    }

    @Test
    fun testFix5WallAccentInsetExactMetricsModularDefaultOffAndSouthSign() {
        // WALL_ACCENT UV inset clears dark vertical seams (u<=0.016, u>=0.516) and dark-green base strip (v<=0.703)
        assertTrue(MetroModularLiningLayout.WALL_U_MIN >= 0.020f)
        assertTrue(MetroModularLiningLayout.WALL_U_MAX <= 0.512f)
        assertTrue(MetroModularLiningLayout.WALL_V_BOTTOM >= 0.704f)
        assertTrue(MetroModularLiningLayout.WALL_V_TOP <= 0.980f)

        // Exact layout totals: 498 tris / 14 draw calls
        val allQuads = MetroModularLiningLayout.buildAllGameplayQuads(WorldChunkManager.DOORWAY_BAYS_Z)
        val floorCells = allQuads.filter { it.role == ModularPieceRole.PLATFORM_EDGE_FLOOR || it.role == ModularPieceRole.PLAIN_FLOOR }.map { it.cellZIndex }.toSet()
        val accentCells = allQuads.filter { it.role == ModularPieceRole.WALL_ACCENT }.map { it.cellZIndex }.toSet()
        val plainCells = allQuads.filter { it.role == ModularPieceRole.WALL_PLAIN }.map { it.cellZIndex }.toSet()
        assertEquals(498, allQuads.size * 2)
        assertEquals(14, floorCells.size + accentCells.size + plainCells.size)

        // test_modular.glb preview defaults OFF on cold launch
        assertFalse(TestModularDebugSnapshot().visible)

        // SOUTH SEALED sign sits cleanly above BAR_SOUTH_SHUTTER collar (3.80 m) and modestly resized
        val southSign = TrackCaveDetailBuilder.buildTrackCaveDetails().signAnchors.first { it.text == "SOUTH SEALED" }
        assertEquals(3.92, southSign.y, 1e-4)
        assertEquals(0.032f, southSign.pixelSizeM, 1e-5f)
        val signBottom = southSign.y - (7 * southSign.pixelSizeM) * 0.5
        assertTrue("SOUTH SEALED bottom ($signBottom) must clear 3.80 m shutter collar", signBottom >= 3.80)
    }

    @Test
    fun testTextureUploadSpecsEnforceGenMipmappableFormatsAndFallback() {
        val specs = MetroLiningTextureSpecs.ALL_FIVE_TEXTURES
        assertEquals(5, specs.size)

        for (spec in specs) {
            if (spec.generateMipmaps) {
                assertTrue(
                    "${spec.id} must set GEN_MIPMAPPABLE (0x200)",
                    (spec.usageFlags and FilamentTextureUsageFlags.GEN_MIPMAPPABLE) != 0
                )
                assertTrue(
                    "${spec.id} must include UPLOADABLE and SAMPLEABLE",
                    (spec.usageFlags and FilamentTextureUsageFlags.DEFAULT) == FilamentTextureUsageFlags.DEFAULT
                )
                assertTrue("${spec.id} must allocate levels > 1", spec.levels > 1)
                assertEquals(FilamentTextureUsageFlags.DEFAULT_MIPMAPPABLE, spec.usageFlags)
            }
            if (spec.id.contains("base_color")) {
                assertEquals("${spec.id} albedo must be SRGB8_A8", LiningInternalFormat.SRGB8_A8, spec.internalFormat)
            } else if (spec.id.contains("normal")) {
                assertEquals("${spec.id} normal must be linear RGBA8", LiningInternalFormat.RGBA8, spec.internalFormat)
            }
        }

        val byId = specs.associateBy { it.id }
        assertEquals(11, byId.getValue("suelo_modular_base_color").levels)
        assertEquals(11, byId.getValue("suelo_modular_normal").levels)
        assertEquals(10, byId.getValue("paredes_modulares_base_color").levels)
        assertEquals(10, byId.getValue("paredes_modulares_normal").levels)

        val wallPlain = byId.getValue("wall_plain_base_color")
        assertEquals(316, wallPlain.width)
        assertEquals(1064, wallPlain.height)
        assertEquals(11, wallPlain.levels)
        assertEquals(LiningInternalFormat.SRGB8_A8, wallPlain.internalFormat)
        assertEquals(LiningWrapMode.REPEAT, wallPlain.wrapMode)

        // Safe fallback spec disables mip generation cleanly without requesting GEN_MIPMAPPABLE
        val fallback = MetroLiningTextureSpecs.forUploadedTexture(
            id = "wall_plain_base_color",
            width = 316,
            height = 1064,
            srgb = true,
            wrapRepeat = true,
            generateMipmaps = false
        )
        assertEquals(1, fallback.levels)
        assertEquals(FilamentTextureUsageFlags.DEFAULT, fallback.usageFlags)
        assertEquals(0, fallback.usageFlags and FilamentTextureUsageFlags.GEN_MIPMAPPABLE)
        assertFalse(fallback.generateMipmaps)
    }

    @Test
    fun testSceneAttachmentPolicyAndDiagnostics() {
        // Exact bug regression: cold launch (IDLE) and manual retry (LOADING) must attach during build phase
        // even before snapshot.status is promoted to "OK", while steady-state sync stays gated on "OK".
        for (preOkStatus in listOf("IDLE", "LOADING")) {
            assertTrue(
                "Build-phase attach must proceed when status=$preOkStatus",
                MetroLiningAttachmentPolicy.shouldAttach(
                    liningEnabled = true,
                    hiddenForCruise = false,
                    builtForEngineGeneration = 1L,
                    expectedEngineGeneration = 1L,
                    floorEntityCount = 5,
                    status = preOkStatus,
                    isBuildPhaseAttach = true
                )
            )
            assertFalse(
                "Steady-state sync must NOT attach when status=$preOkStatus",
                MetroLiningAttachmentPolicy.shouldAttach(
                    liningEnabled = true,
                    hiddenForCruise = false,
                    builtForEngineGeneration = 1L,
                    expectedEngineGeneration = 1L,
                    floorEntityCount = 5,
                    status = preOkStatus,
                    isBuildPhaseAttach = false
                )
            )
        }

        // Exact failure observed on phone when syncAttachment refused to attach (inScene=0/5)
        val coldBug = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 1L,
                builtForEngineGeneration = 1L,
                liningEnabled = true,
                hiddenForCruise = false,
                initiallyVisible = true,
                status = "IDLE",
                floorEntityCount = 5,
                floorHasRenderableCount = 5,
                floorInSceneCount = 0,
                attached = false,
                isBuildPhaseAttach = true
            )
        )
        assertFalse(coldBug.verified)
        assertEquals(
            "Floor attach verify failed: gen=1/1 inScene=0/5 hasRm=5/5 attached=false cruiseHidden=false",
            coldBug.diagnosticMessage
        )

        // Clean cold-launch attach succeeds
        val okCold = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 1L,
                builtForEngineGeneration = 1L,
                liningEnabled = true,
                hiddenForCruise = false,
                initiallyVisible = true,
                status = "IDLE",
                floorEntityCount = 5,
                floorHasRenderableCount = 5,
                floorInSceneCount = 5,
                attached = true,
                isBuildPhaseAttach = true
            )
        )
        assertTrue(okCold.shouldAttach)
        assertTrue(okCold.verified)
        assertEquals("OK", okCold.diagnosticMessage)

        // Non-renderable parent/root node leaked into floorEntities (hasRm=4/5) fails explicitly
        val nonRenderable = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 1L,
                builtForEngineGeneration = 1L,
                liningEnabled = true,
                hiddenForCruise = false,
                initiallyVisible = true,
                status = "LOADING",
                floorEntityCount = 5,
                floorHasRenderableCount = 4,
                floorInSceneCount = 5,
                attached = true,
                isBuildPhaseAttach = true
            )
        )
        assertFalse(nonRenderable.verified)
        assertEquals(
            "Floor attach verify failed: gen=1/1 inScene=5/5 hasRm=4/5 attached=true cruiseHidden=false",
            nonRenderable.diagnosticMessage
        )

        // Engine-generation mismatch fails explicitly and blocks attachment
        val genMismatch = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 2L,
                builtForEngineGeneration = 1L,
                liningEnabled = true,
                hiddenForCruise = false,
                initiallyVisible = true,
                status = "LOADING",
                floorEntityCount = 5,
                floorHasRenderableCount = 5,
                floorInSceneCount = 5,
                attached = true,
                isBuildPhaseAttach = true
            )
        )
        assertFalse(genMismatch.shouldAttach)
        assertFalse(genMismatch.verified)
        assertEquals(
            "Floor attach verify failed: gen=1/2 inScene=5/5 hasRm=5/5 attached=true cruiseHidden=false",
            genMismatch.diagnosticMessage
        )

        // Empty floorEntities fails explicitly
        val emptyFloor = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 1L,
                builtForEngineGeneration = 1L,
                liningEnabled = true,
                hiddenForCruise = false,
                initiallyVisible = true,
                status = "IDLE",
                floorEntityCount = 0,
                floorHasRenderableCount = 0,
                floorInSceneCount = 0,
                attached = false,
                isBuildPhaseAttach = true
            )
        )
        assertFalse(emptyFloor.shouldAttach)
        assertFalse(emptyFloor.verified)
        assertEquals(
            "Floor attach verify failed: gen=1/1 inScene=0/0 hasRm=0/0 attached=false cruiseHidden=false",
            emptyFloor.diagnosticMessage
        )

        // CRUISE hide (initiallyVisible = false, hiddenForCruise = true) stays detached cleanly
        val cruise = MetroLiningAttachmentPolicy.verify(
            LiningAttachmentCheckInput(
                expectedEngineGeneration = 2L,
                builtForEngineGeneration = 2L,
                liningEnabled = true,
                hiddenForCruise = true,
                initiallyVisible = false,
                status = "IDLE",
                floorEntityCount = 5,
                floorHasRenderableCount = 5,
                floorInSceneCount = 0,
                attached = false,
                isBuildPhaseAttach = true
            )
        )
        assertFalse(cruise.shouldAttach)
        assertTrue(cruise.verified)

        // Default snapshot mips counters start at 0/0
        val defaultSnap = MetroLiningDebugSnapshot()
        assertEquals(0, defaultSnap.mipsOkCount)
        assertEquals(0, defaultSnap.mipsTotalCount)
    }

    private fun assertJpegSoi(bytes: ByteArray) {
        assertTrue("JPEG too short", bytes.size >= 4)
        assertEquals(0xFF, bytes[0].toInt() and 0xFF)
        assertEquals(0xD8, bytes[1].toInt() and 0xFF)
    }
}
