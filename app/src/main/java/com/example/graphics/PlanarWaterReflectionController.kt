package com.example.graphics

import android.util.Log
import com.example.player.FirstPersonController
import com.example.world.ChunkLayoutGenerator
import com.example.world.DistrictType
import com.example.world.WorldChunkManager
import com.example.world.blueprint.RegionCatalog
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderTarget
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import java.nio.ByteBuffer
import kotlin.math.hypot

/**
 * Manages the ULTRA-only half-resolution planar reflection render pass for flooded corridors.
 * Keeps WorldChunkManager untouched, hides water meshes via layer mask bit 0x02 (zero scene
 * add/remove churn), and falls back cleanly to standard HIGH water if RenderTarget creation fails.
 */
class PlanarWaterReflectionController(
    private val engine: Engine,
    private val scene: Scene
) {
    private data class OwnedTargetBundle(
        val renderTarget: RenderTarget,
        val colorTexture: Texture,
        val depthTexture: Texture,
        val width: Int,
        val height: Int
    )

    private val reflectionView: View = engine.createView()
    private val reflectionCameraEntity: Int = EntityManager.get().create()
    private val reflectionCamera: Camera = engine.createCamera(reflectionCameraEntity)
    private val fallbackTexture: Texture
    private val retiredTargets = DeferredHandleRetirer<OwnedTargetBundle>(
        retireAfterFrames = DeferredHandleRetirer.DEFAULT_RETIRE_AFTER_FRAMES
    )

    private var activeBundle: OwnedTargetBundle? = null
    private val fwdScratch = FloatArray(3)
    private val upScratch = FloatArray(3)
    private var isDestroyed: Boolean = false
    private var lastEffectiveTier: EffectiveWaterTier = EffectiveWaterTier.STANDARD_TRANSPARENT

    @Volatile
    var userMode: UltraWaterMode = UltraWaterMode.PLANAR
        private set

    @Volatile
    var isRenderTargetAvailable: Boolean = true
        private set

    @Volatile
    var isPassActiveThisFrame: Boolean = false
        private set

    @Volatile
    var visibleWaterEntityCount: Int = 0
        private set

    @Volatile
    var fallbackReason: String? = null
        private set

    val activeColorTexture: Texture
        get() = activeBundle?.colorTexture ?: fallbackTexture

    val targetSizeLabel: String
        get() = activeBundle?.let { "${it.width}x${it.height}" } ?: "FALLBACK"

    fun statusLine(): String = PlanarWaterMath.formatWaterStatusLine(
        visibleWaterEntities = visibleWaterEntityCount,
        effectiveTier = lastEffectiveTier,
        passActive = isPassActiveThisFrame,
        rtLabel = targetSizeLabel,
        fallbackReason = fallbackReason
    )

    init {
        fallbackTexture = createFallbackSlateTexture()
        reflectionView.scene = scene
        reflectionView.camera = reflectionCamera
        reflectionView.setVisibleLayers(
            PlanarWaterMath.MAIN_VISIBLE_LAYERS,
            PlanarWaterMath.REFLECTION_VISIBLE_LAYERS
        )
        reflectionView.isPostProcessingEnabled = false
        reflectionView.isShadowingEnabled = false
        reflectionView.antiAliasing = View.AntiAliasing.NONE
        reflectionView.dithering = View.Dithering.NONE
        reflectionView.ambientOcclusionOptions = View.AmbientOcclusionOptions().apply { enabled = false }
        reflectionView.bloomOptions = View.BloomOptions().apply { enabled = false }
        reflectionView.fogOptions = View.FogOptions().apply {
            enabled = true
            distance = 7.5f
            density = 0.032f
            cutOffDistance = 90.0f
            fogColorFromIbl = false
            color = floatArrayOf(0.011f, 0.015f, 0.018f)
        }
        reflectionCamera.setExposure(16.0f, 1.0f / 125.0f, 100.0f)
    }

    fun toggleMode(): UltraWaterMode {
        userMode = if (userMode == UltraWaterMode.PLANAR) UltraWaterMode.STD else UltraWaterMode.PLANAR
        return userMode
    }

    fun setMode(mode: UltraWaterMode) {
        userMode = mode
    }

    fun ensureSizedForViewport(mainWidth: Int, mainHeight: Int): Boolean {
        if (isDestroyed) return false
        val desired = PlanarWaterMath.computeHalfResSize(mainWidth, mainHeight)
        if (!desired.isValid) return false
        val existing = activeBundle
        if (existing != null && existing.width == desired.width && existing.height == desired.height) {
            return true
        }
        val created = runCatching {
            buildTargetBundle(desired.width, desired.height)
        }.getOrElse { err ->
            Log.w(TAG, "Planar reflection RenderTarget unavailable (${err.message}); falling back to STD water")
            isRenderTargetAvailable = false
            fallbackReason = err.message ?: "RT_INIT_FAILED"
            return false
        }
        reflectionView.renderTarget = created.renderTarget
        reflectionView.viewport = Viewport(0, 0, created.width, created.height)
        val aspect = created.width.toDouble() / created.height.coerceAtLeast(1).toDouble()
        reflectionCamera.setProjection(68.0, aspect, 0.08, 200.0, Camera.Fov.VERTICAL)
        existing?.let { retiredTargets.enqueue(it) }
        activeBundle = created
        isRenderTargetAvailable = true
        fallbackReason = null
        return true
    }

    /**
     * Updates live flooded water MaterialInstances on preset/mode change and renders the mirrored
     * reflection pass into the half-res RenderTarget when active. Must be invoked inside an active
     * `renderer.beginFrame()` ... `renderer.endFrame()` block strictly BEFORE `renderer.render(mainView)`.
     */
    fun updateAndRenderIfActive(
        renderer: Renderer,
        viewportWidth: Int,
        viewportHeight: Int,
        playerController: FirstPersonController,
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        settingsManager: GraphicsSettingsManager,
        elapsedTimeSec: Float
    ) {
        if (isDestroyed) {
            isPassActiveThisFrame = false
            return
        }
        val presetName = settingsManager.activePreset.value.name
        val isUltra = presetName.equals("ULTRA", ignoreCase = true)

        if (!isUltra || userMode != UltraWaterMode.PLANAR) {
            isPassActiveThisFrame = false
            val tier = PlanarWaterMath.resolveEffectiveWaterTier(presetName, userMode, isRenderTargetAvailable)
            lastEffectiveTier = tier
            if (isUltra && userMode == UltraWaterMode.STD) fallbackReason = null
            materialFactory.setUltraPlanarWaterState(
                presetName = presetName,
                userMode = userMode,
                rtAvailable = isRenderTargetAvailable,
                reflectionTex = fallbackTexture
            )
            syncLiveWaterMaterials(worldManager, materialFactory, tier)
            return
        }

        val rtReady = ensureSizedForViewport(viewportWidth, viewportHeight)
        val (hasFlooded, nearestDist) = findNearestFloodedChunkDistance(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )

        val effectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = rtReady && activeBundle != null
        )
        lastEffectiveTier = effectiveTier
        val eyeOffsetY = (playerController.eyeHeightOffset + playerController.cameraShakeY).toDouble()
        val camEyeWorldY = playerController.worldY + eyeOffsetY
        val shouldRun = PlanarWaterMath.shouldRenderPlanarPass(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = rtReady && activeBundle != null,
            isTransitMode = worldManager.isTransitMode,
            hasLoadedFloodedChunk = hasFlooded,
            nearestFloodedDistM = nearestDist,
            camEyeWorldY = camEyeWorldY
        )

        materialFactory.setUltraPlanarWaterState(
            presetName = presetName,
            userMode = userMode,
            rtAvailable = rtReady && activeBundle != null,
            reflectionTex = activeColorTexture
        )
        syncLiveWaterMaterials(worldManager, materialFactory, effectiveTier)
        val dryNeighborBoxes = findNearestDryBorderBoxes(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )
        materialFactory.updateUltraWaterCameraAndTime(
            timeSec = elapsedTimeSec,
            camWorldX = playerController.worldX,
            camWorldY = playerController.worldY,
            camWorldZ = playerController.worldZ,
            dryNeighborBoxes = dryNeighborBoxes
        )

        if (!shouldRun) {
            isPassActiveThisFrame = false
            return
        }

        // Compute mirrored camera pose from the ACTUAL rendered eye (including eyeHeightOffset + shake).
        playerController.getForwardDirection(fwdScratch)
        val fx = fwdScratch[0].toDouble()
        val fy = fwdScratch[1].toDouble()
        val fz = fwdScratch[2].toDouble()
        // right = normalize(fwd x (0, 1, 0)) = normalize(-fz, 0, fx)
        val rLen = hypot(-fz, fx).coerceAtLeast(1e-6)
        val rx = -fz / rLen
        val rz = fx / rLen
        // up = right x fwd
        upScratch[0] = (0.0 * fz - rz * fy).toFloat()
        upScratch[1] = (rz * fx - rx * fz).toFloat()
        upScratch[2] = (rx * fy - 0.0 * fx).toFloat()

        val relPlaneY = PlanarWaterMath.WATER_PLANE_Y_M - playerController.worldY
        val mirrored = PlanarWaterMath.computeMirroredCamera(
            eyeX = playerController.cameraShakeX.toDouble(),
            eyeY = eyeOffsetY,
            eyeZ = 0.0,
            fwdX = fx,
            fwdY = fy,
            fwdZ = fz,
            upX = upScratch[0].toDouble(),
            upY = upScratch[1].toDouble(),
            upZ = upScratch[2].toDouble(),
            planeY = relPlaneY
        )
        reflectionCamera.lookAt(
            mirrored.eyeX, mirrored.eyeY, mirrored.eyeZ,
            mirrored.targetX, mirrored.targetY, mirrored.targetZ,
            mirrored.upX, mirrored.upY, mirrored.upZ
        )
        renderer.render(reflectionView)
        isPassActiveThisFrame = true
    }

    /**
     * Always reconciles every currently streamed flooded chunk's water MaterialInstance and layer
     * mask so chunk swaps (same chunk count) or mode toggles (`PLANAR <-> STD`) never leave water
     * bound to a hidden or stale material.
     */
    private fun syncLiveWaterMaterials(
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        effectiveTier: EffectiveWaterTier
    ) {
        val loadedChunks = worldManager.streamer.chunkEntities
        val rm = engine.renderableManager
        var waterCount = 0
        for ((coord, entities) in loadedChunks) {
            val layout = worldManager.streamer.chunkLayouts[coord] ?: continue
            val regionId = RegionCatalog.regionForChunk(coord.cx, coord.cz).id
            val isFlooded = regionId == "FLOODED_INFRASTRUCTURE" ||
                layout.district == DistrictType.FLOODED_MAINTENANCE
            if (!isFlooded) continue
            val variant = com.example.world.render.EnvironmentProfileCatalog.forRegion(regionId).waterVariant
                ?: WaterSurfaceVariant.SHALLOW_WATER
            val desiredMat = materialFactory.waterInstanceForEffectiveTier(effectiveTier, variant)
            for (item in entities) {
                val rInst = rm.getInstance(item.entity)
                if (rInst == 0 || rm.getPrimitiveCount(rInst) <= 0) continue
                val currentMat = rm.getMaterialInstanceAt(rInst, 0)
                if (materialFactory.isWaterMaterialInstance(currentMat)) {
                    waterCount++
                    if (currentMat !== desiredMat) {
                        rm.setMaterialInstanceAt(rInst, 0, desiredMat)
                    }
                    rm.setLayerMask(
                        rInst,
                        PlanarWaterMath.MAIN_VISIBLE_LAYERS,
                        PlanarWaterMath.WATER_LAYER_BIT
                    )
                }
            }
        }
        visibleWaterEntityCount = waterCount
    }

    /** Retires resized RenderTargets after >= 3 rendered frames. Call once after renderer.endFrame(). */
    fun tickDeferredDestroy() {
        if (isDestroyed) return
        retiredTargets.tickFrame { bundle -> destroyBundle(bundle) }
    }

    private fun findNearestFloodedChunkDistance(
        worldManager: WorldChunkManager,
        playerWorldX: Double,
        playerWorldZ: Double
    ): Pair<Boolean, Double> {
        var found = false
        var bestDist = Double.POSITIVE_INFINITY
        val halfChunk = ChunkLayoutGenerator.CHUNK_SIZE * 0.5
        for ((coord, layout) in worldManager.streamer.chunkLayouts) {
            val regionId = RegionCatalog.regionForChunk(coord.cx, coord.cz).id
            val isFlooded = regionId == "FLOODED_INFRASTRUCTURE" ||
                layout.district == DistrictType.FLOODED_MAINTENANCE
            if (!isFlooded) continue
            found = true
            val centerX = layout.chunkOriginX + halfChunk
            val centerZ = layout.chunkOriginZ + halfChunk
            val dist = hypot(centerX - playerWorldX, centerZ - playerWorldZ) - halfChunk
            if (dist < bestDist) {
                bestDist = dist.coerceAtLeast(0.0)
            }
        }
        return found to bestDist
    }

    /**
     * Collects up to [PlanarWaterMath.MAX_DRY_BORDER_BOXES] nearest dry chunk AABBs relative to
     * player world XZ so flooded-to-dry chunk borders feather organically in world space.
     */
    private fun findNearestDryBorderBoxes(
        worldManager: WorldChunkManager,
        playerWorldX: Double,
        playerWorldZ: Double
    ): List<RelativeBox2D> {
        val chunkSize = ChunkLayoutGenerator.CHUNK_SIZE
        val candidates = ArrayList<Pair<Float, RelativeBox2D>>(8)
        for ((coord, layout) in worldManager.streamer.chunkLayouts) {
            val regionId = RegionCatalog.regionForChunk(coord.cx, coord.cz).id
            val isFlooded = regionId == "FLOODED_INFRASTRUCTURE" ||
                layout.district == DistrictType.FLOODED_MAINTENANCE
            if (isFlooded) continue
            val box = RelativeBox2D(
                minX = (layout.chunkOriginX - playerWorldX).toFloat(),
                minZ = (layout.chunkOriginZ - playerWorldZ).toFloat(),
                maxX = (layout.chunkOriginX + chunkSize - playerWorldX).toFloat(),
                maxZ = (layout.chunkOriginZ + chunkSize - playerWorldZ).toFloat()
            )
            val dist = PlanarWaterMath.computeDryBorderBoxDist(0f, 0f, box)
            if (dist <= PlanarWaterMath.MAX_REFLECTION_ACTIVE_DIST_M.toFloat()) {
                candidates.add(dist to box)
            }
        }
        if (candidates.isEmpty()) return emptyList()
        candidates.sortBy { it.first }
        return candidates.take(PlanarWaterMath.MAX_DRY_BORDER_BOXES).map { it.second }
    }

    private fun buildTargetBundle(width: Int, height: Int): OwnedTargetBundle {
        val colorFormat = if (Texture.isTextureFormatSupported(engine, Texture.InternalFormat.RGBA8)) {
            Texture.InternalFormat.RGBA8
        } else {
            error("RGBA8 not supported for planar reflection color attachment")
        }
        val depthFormat = when {
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.DEPTH24) ->
                Texture.InternalFormat.DEPTH24
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.DEPTH16) ->
                Texture.InternalFormat.DEPTH16
            else -> error("No supported depth format for planar reflection target")
        }
        val colorTex = Texture.Builder()
            .name("planar_water_refl_color")
            .width(width)
            .height(height)
            .levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(colorFormat)
            .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE)
            .build(engine)
        val depthTex = try {
            Texture.Builder()
                .name("planar_water_refl_depth")
                .width(width)
                .height(height)
                .levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(depthFormat)
                .usage(Texture.Usage.DEPTH_ATTACHMENT)
                .build(engine)
        } catch (err: Throwable) {
            engine.destroyTexture(colorTex)
            throw err
        }
        val rt = try {
            RenderTarget.Builder()
                .texture(RenderTarget.AttachmentPoint.COLOR0, colorTex)
                .texture(RenderTarget.AttachmentPoint.DEPTH, depthTex)
                .build(engine)
        } catch (err: Throwable) {
            engine.destroyTexture(depthTex)
            engine.destroyTexture(colorTex)
            throw err
        }
        Log.i(TAG, "Created planar reflection RenderTarget ${width}x${height} color=$colorFormat depth=$depthFormat")
        return OwnedTargetBundle(rt, colorTex, depthTex, width, height)
    }

    private fun createFallbackSlateTexture(): Texture {
        val buf = ByteBuffer.allocateDirect(4).apply {
            // Dark slate neutral fallback (RGBA8) so sampler is never unbound.
            put(18.toByte()).put(26.toByte()).put(30.toByte()).put(255.toByte())
            flip()
        }
        val tex = Texture.Builder()
            .name("planar_water_fallback_1x1")
            .width(1)
            .height(1)
            .levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.RGBA8)
            .usage(Texture.Usage.DEFAULT)
            .build(engine)
        tex.setImage(
            engine,
            0,
            Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE, 1, null, null)
        )
        return tex
    }

    private fun destroyBundle(bundle: OwnedTargetBundle) {
        if (reflectionView.renderTarget === bundle.renderTarget) {
            reflectionView.renderTarget = null
        }
        runCatching { engine.destroyRenderTarget(bundle.renderTarget) }
        runCatching { engine.destroyTexture(bundle.depthTexture) }
        runCatching { engine.destroyTexture(bundle.colorTexture) }
    }

    /** Detaches Scene/Camera/RenderTarget from reflectionView before Material/Scene teardown. */
    fun detachViewAndTargets() {
        if (isDestroyed) return
        isPassActiveThisFrame = false
        runCatching { reflectionView.renderTarget = null }
        runCatching { reflectionView.scene = null }
        runCatching { reflectionView.camera = null }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        isPassActiveThisFrame = false
        visibleWaterEntityCount = 0
        runCatching { reflectionView.renderTarget = null }
        runCatching { reflectionView.scene = null }
        runCatching { reflectionView.camera = null }
        retiredTargets.drainAll { bundle -> destroyBundle(bundle) }
        activeBundle?.let {
            destroyBundle(it)
            activeBundle = null
        }
        retiredTargets.reset()
        runCatching { engine.destroyTexture(fallbackTexture) }
        runCatching { engine.destroyView(reflectionView) }
        runCatching { engine.destroyCameraComponent(reflectionCameraEntity) }
        runCatching { EntityManager.get().destroy(reflectionCameraEntity) }
    }

    companion object {
        private const val TAG = "PlanarWaterRefl"
    }
}
