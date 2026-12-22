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
 * Manages the ULTRA-only dual linear HDR water render passes:
 *  - Pass A (`reflectionView`): 0.58x mirrored eye-height planar reflection (layer 0x01 only).
 *  - Pass B (`refractionView`): 0.50x underwater refraction (layers 0x01 | 0x04, excludes water 0x02).
 * Both render un-tonemapped linear HDR (`postProcessingEnabled=false`, fog disabled to avoid
 * double-fogging against mainView) into `R11F_G11F_B10F` (falling back to `RGBA16F`, then `RGBA8`)
 * so the main View fogs and tonemaps exactly ONCE.
 * Also tracks player world XZ velocity, depth-scaled footstep impacts, and nearest stair portals.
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
        val height: Int,
        val hdrFormat: HdrTargetFormat
    )

    private val reflectionView: View = engine.createView()
    private val reflectionCameraEntity: Int = EntityManager.get().create()
    private val reflectionCamera: Camera = engine.createCamera(reflectionCameraEntity)

    private val refractionView: View = engine.createView()
    private val refractionCameraEntity: Int = EntityManager.get().create()
    private val refractionCamera: Camera = engine.createCamera(refractionCameraEntity)

    private val fallbackTexture: Texture
    private val retiredTargets = DeferredHandleRetirer<OwnedTargetBundle>(
        retireAfterFrames = DeferredHandleRetirer.DEFAULT_RETIRE_AFTER_FRAMES
    )
    private val footstepRipples = FootstepRippleRingBuffer()

    private var activeBundle: OwnedTargetBundle? = null
    private var activeRefractionBundle: OwnedTargetBundle? = null
    private var selectedHdrFormat: HdrTargetFormat = HdrTargetFormat.RGBA8
    private var lastElapsedTimeSec: Float = Float.NaN
    private var lastPlayerX: Double = Double.NaN
    private var lastPlayerZ: Double = Double.NaN

    private val fwdScratch = FloatArray(3)
    private val upScratch = FloatArray(3)
    private val cachedPortalAnchors = HashMap<
        com.example.world.ChunkCoord,
        Pair<com.example.world.ChunkLayout, List<com.example.world.FloodedBasinLayout.StairPortalAnchor>>
    >()
    private val portalUniformScratch = ArrayList<PortalUniformData>(PlanarWaterMath.MAX_PORTAL_UNIFORMS)
    private val portalDistScratch = ArrayList<Pair<Float, com.example.world.FloodedBasinLayout.StairPortalAnchor>>(16)
    private var passRetryCooldownFrames: Int = 0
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

    val activeRefractionTexture: Texture
        get() = activeRefractionBundle?.colorTexture ?: fallbackTexture

    val targetSizeLabel: String
        get() = activeBundle?.let { "${it.width}x${it.height}" } ?: "FALLBACK"

    val refractionSizeLabel: String
        get() = activeRefractionBundle?.let { "${it.width}x${it.height}" } ?: "OFF"

    fun statusLine(): String = PlanarWaterMath.formatWaterStatusLine(
        visibleWaterEntities = visibleWaterEntityCount,
        effectiveTier = lastEffectiveTier,
        passActive = isPassActiveThisFrame,
        rtLabel = targetSizeLabel,
        fallbackReason = fallbackReason,
        refractionRtLabel = refractionSizeLabel,
        hdrFormatLabel = selectedHdrFormat.shortLabel,
        activeStepRipples = footstepRipples.activeCount(),
        depthModeLabel = PlanarWaterMath.DEPTH_MODE_ANALYTICAL
    )

    init {
        fallbackTexture = createFallbackSlateTexture()
        runCatching {
            configureOffscreenView(
                view = reflectionView,
                camera = reflectionCamera,
                visibleLayers = PlanarWaterMath.REFLECTION_VISIBLE_LAYERS
            )
            configureOffscreenView(
                view = refractionView,
                camera = refractionCamera,
                visibleLayers = PlanarWaterMath.REFRACTION_VISIBLE_LAYERS
            )
        }.onFailure { err ->
            isRenderTargetAvailable = false
            fallbackReason = "RT_VIEW_INIT: ${PlanarWaterMath.sanitizeFallbackReason(err.message ?: err.javaClass.simpleName)}"
            Log.e(TAG, "Non-fatal fallback: offscreen water view init failed", err)
        }
    }

    private fun configureOffscreenView(view: View, camera: Camera, visibleLayers: Int) {
        view.scene = scene
        view.camera = camera
        view.setVisibleLayers(PlanarWaterMath.MAIN_VISIBLE_LAYERS, visibleLayers)
        // Outputs un-tonemapped exposed linear HDR into R11F/RGBA16F -> zero double-tonemapping.
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
        view.ambientOcclusionOptions = View.AmbientOcclusionOptions().apply { enabled = false }
        view.bloomOptions = View.BloomOptions().apply { enabled = false }
        // Disable fog on offscreen passes: mainView applies FogOptions once over opaque water output.
        view.fogOptions = View.FogOptions().apply { enabled = false }
        camera.setExposure(16.0f, 1.0f / 125.0f, 100.0f)
    }

    fun toggleMode(): UltraWaterMode {
        userMode = if (userMode == UltraWaterMode.PLANAR) UltraWaterMode.STD else UltraWaterMode.PLANAR
        if (userMode == UltraWaterMode.PLANAR) {
            passRetryCooldownFrames = 0
            isRenderTargetAvailable = true
            fallbackReason = null
        }
        return userMode
    }

    fun setMode(mode: UltraWaterMode) {
        userMode = mode
        if (mode == UltraWaterMode.PLANAR) {
            passRetryCooldownFrames = 0
            isRenderTargetAvailable = true
            fallbackReason = null
        }
    }

    fun ensureSizedForViewport(mainWidth: Int, mainHeight: Int): Boolean {
        if (isDestroyed) return false
        val desiredRefl = PlanarWaterMath.computeReflectionSize(mainWidth, mainHeight)
        val desiredRefr = PlanarWaterMath.computeHalfResSize(mainWidth, mainHeight)
        if (!desiredRefl.isValid || !desiredRefr.isValid) return false
        val reflOk = activeBundle?.let { it.width == desiredRefl.width && it.height == desiredRefl.height } == true
        val refrOk = activeRefractionBundle?.let { it.width == desiredRefr.width && it.height == desiredRefr.height } == true
        if (reflOk && refrOk) {
            if (!isRenderTargetAvailable && passRetryCooldownFrames > 0) {
                passRetryCooldownFrames--
                return false
            }
            if (!isRenderTargetAvailable) {
                isRenderTargetAvailable = true
            }
            return true
        }

        val hdrFormat = resolveSupportedHdrFormat()
        selectedHdrFormat = hdrFormat

        if (!reflOk) {
            val reflAspect = desiredRefl.width.toDouble() / desiredRefl.height.coerceAtLeast(1).toDouble()
            val created = runCatching {
                buildTargetBundle(desiredRefl.width, desiredRefl.height, hdrFormat, "planar_water_refl")
            }.getOrElse { err ->
                Log.w(TAG, "Planar reflection RT unavailable (${err.message}); falling back to STD water")
                isRenderTargetAvailable = false
                passRetryCooldownFrames = PASS_RETRY_COOLDOWN_FRAMES
                fallbackReason = "REFL_RT_FAILED: ${PlanarWaterMath.sanitizeFallbackReason(err.message ?: err.javaClass.simpleName)}"
                return false
            }
            reflectionView.renderTarget = created.renderTarget
            reflectionView.viewport = Viewport(0, 0, created.width, created.height)
            reflectionCamera.setProjection(68.0, reflAspect, 0.08, 200.0, Camera.Fov.VERTICAL)
            activeBundle?.let { retiredTargets.enqueue(it) }
            activeBundle = created
        }

        if (!refrOk) {
            val refrAspect = desiredRefr.width.toDouble() / desiredRefr.height.coerceAtLeast(1).toDouble()
            val createdRefr = runCatching {
                buildTargetBundle(desiredRefr.width, desiredRefr.height, hdrFormat, "planar_water_refr")
            }.getOrElse { err ->
                Log.w(TAG, "Underwater refraction RT unavailable (${err.message}); falling back to STD water")
                isRenderTargetAvailable = false
                passRetryCooldownFrames = PASS_RETRY_COOLDOWN_FRAMES
                fallbackReason = "REFR_RT_FAILED: ${PlanarWaterMath.sanitizeFallbackReason(err.message ?: err.javaClass.simpleName)}"
                return false
            }
            refractionView.renderTarget = createdRefr.renderTarget
            refractionView.viewport = Viewport(0, 0, createdRefr.width, createdRefr.height)
            refractionCamera.setProjection(68.0, refrAspect, 0.08, 200.0, Camera.Fov.VERTICAL)
            activeRefractionBundle?.let { retiredTargets.enqueue(it) }
            activeRefractionBundle = createdRefr
        }

        passRetryCooldownFrames = 0
        isRenderTargetAvailable = true
        fallbackReason = null
        return true
    }

    /**
     * Updates live flooded water MaterialInstances, tracks interactive footstep/wake ripples,
     * and renders both linear HDR offscreen passes strictly BEFORE `renderer.render(mainView)`.
     */
    fun updateAndRenderIfActive(
        renderer: Renderer,
        viewportWidth: Int,
        viewportHeight: Int,
        playerController: FirstPersonController,
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        settingsManager: GraphicsSettingsManager,
        elapsedTimeSec: Float,
        flashlightOn: Boolean = true
    ) {
        if (isDestroyed) {
            isPassActiveThisFrame = false
            return
        }
        val presetName = settingsManager.activePreset.value.name
        val isUltra = presetName.equals("ULTRA", ignoreCase = true)
        val ultraCompiled = materialFactory.isUltraWaterCompiled

        if (!ultraCompiled) {
            isPassActiveThisFrame = false
            lastEffectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = presetName,
                userMode = userMode,
                renderTargetAvailable = false,
                ultraMaterialCompiled = false
            )
            fallbackReason = materialFactory.ultraCompileFailureReason
                ?: "ULTRA_COMPILE_FAIL: UNKNOWN"
            materialFactory.setUltraPlanarWaterState(
                presetName = presetName,
                userMode = userMode,
                rtAvailable = false,
                reflectionTex = fallbackTexture,
                refractionTex = fallbackTexture,
                refractionReady = false
            )
            syncLiveWaterMaterials(worldManager, materialFactory, lastEffectiveTier)
            return
        }

        if (!isUltra || userMode != UltraWaterMode.PLANAR) {
            isPassActiveThisFrame = false
            val tier = PlanarWaterMath.resolveEffectiveWaterTier(presetName, userMode, isRenderTargetAvailable, ultraCompiled)
            lastEffectiveTier = tier
            if (isUltra && userMode == UltraWaterMode.STD) fallbackReason = null
            materialFactory.setUltraPlanarWaterState(
                presetName = presetName,
                userMode = userMode,
                rtAvailable = isRenderTargetAvailable,
                reflectionTex = fallbackTexture,
                refractionTex = fallbackTexture,
                refractionReady = false
            )
            syncLiveWaterMaterials(worldManager, materialFactory, tier)
            return
        }

        val rtReady = ensureSizedForViewport(viewportWidth, viewportHeight)
        val hasDualTargets = rtReady && activeBundle != null && activeRefractionBundle != null
        val (hasFlooded, nearestDist) = findNearestFloodedChunkDistance(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )
        val inFloodedZone = hasFlooded &&
            !worldManager.isTransitMode &&
            com.example.world.FloodedBasinLayout.isSubmerged(playerController.worldY.toFloat())

        val dt = if (lastElapsedTimeSec.isNaN()) {
            0.016f
        } else {
            (elapsedTimeSec - lastElapsedTimeSec).coerceIn(0f, 0.25f)
        }
        lastElapsedTimeSec = elapsedTimeSec
        val rawVx = if (lastPlayerX.isNaN() || dt <= 1e-4f) 0f else ((playerController.worldX - lastPlayerX) / dt).toFloat()
        val rawVz = if (lastPlayerZ.isNaN() || dt <= 1e-4f) 0f else ((playerController.worldZ - lastPlayerZ) / dt).toFloat()
        lastPlayerX = playerController.worldX
        lastPlayerZ = playerController.worldZ
        val (wakeVx, wakeVz) = PlanarWaterMath.clampWakeVelocity(rawVx, rawVz)
        val waterDepthM = com.example.world.FloodedBasinLayout.waterDepthAt(playerController.worldY.toFloat())
        footstepRipples.tickAndMaybeSpawn(
            dt = dt,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ,
            inFloodedZone = inFloodedZone,
            waterDepthM = waterDepthM
        )

        val effectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = hasDualTargets,
            ultraMaterialCompiled = ultraCompiled
        )
        lastEffectiveTier = effectiveTier
        val eyeOffsetY = (playerController.eyeHeightOffset + playerController.cameraShakeY).toDouble()
        val camEyeWorldY = playerController.worldY + eyeOffsetY
        val shouldRun = PlanarWaterMath.shouldRenderPlanarPass(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = hasDualTargets,
            isTransitMode = worldManager.isTransitMode,
            hasLoadedFloodedChunk = hasFlooded,
            nearestFloodedDistM = nearestDist,
            camEyeWorldY = camEyeWorldY,
            ultraMaterialCompiled = ultraCompiled
        )

        materialFactory.setUltraPlanarWaterState(
            presetName = presetName,
            userMode = userMode,
            rtAvailable = hasDualTargets,
            reflectionTex = activeColorTexture,
            refractionTex = activeRefractionTexture,
            refractionReady = activeRefractionBundle != null && shouldRun
        )
        syncLiveWaterMaterials(worldManager, materialFactory, effectiveTier)

        playerController.getForwardDirection(fwdScratch)
        val fx = fwdScratch[0].toDouble()
        val fy = fwdScratch[1].toDouble()
        val fz = fwdScratch[2].toDouble()

        // Physical basin walls and recessed stair risers now contain water at y = -0.58 m;
        // disable dry-chunk receding fade boxes so water meets submerged steps cleanly.
        val dryNeighborBoxes: List<RelativeBox2D> = emptyList()
        val nearestPortals = collectNearestPortalUniforms(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )
        val aspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        materialFactory.updateUltraWaterCameraAndTime(
            timeSec = elapsedTimeSec,
            camWorldX = playerController.worldX,
            camWorldY = playerController.worldY,
            camWorldZ = playerController.worldZ,
            dryNeighborBoxes = dryNeighborBoxes,
            refractionReady = activeRefractionBundle != null && shouldRun,
            flashlightOn = flashlightOn,
            inFloodedZone = inFloodedZone,
            playerVelX = wakeVx,
            playerVelZ = wakeVz,
            flashDirX = fwdScratch[0],
            flashDirY = fwdScratch[1],
            flashDirZ = fwdScratch[2],
            viewportAspect = aspect,
            stepRipples = footstepRipples.snapshot(),
            portals = nearestPortals
        )

        if (!shouldRun) {
            isPassActiveThisFrame = false
            return
        }

        // right = normalize(fwd x (0, 1, 0)) = normalize(-fz, 0, fx)
        val rLen = hypot(-fz, fx).coerceAtLeast(1e-6)
        val rx = -fz / rLen
        val rz = fx / rLen
        // up = right x fwd
        upScratch[0] = (0.0 * fz - rz * fy).toFloat()
        upScratch[1] = (rz * fx - rx * fz).toFloat()
        upScratch[2] = (rx * fy - 0.0 * fx).toFloat()

        // Pass A: Mirrored eye-height planar reflection pass (layer 0x01 only).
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
        val renderedOk = runCatching {
            renderer.render(reflectionView)

            // Pass B: Normal-eye underwater refraction pass (layers 0x01 | 0x04, excludes water 0x02).
            val eyeX = playerController.cameraShakeX.toDouble()
            refractionCamera.lookAt(
                eyeX, eyeOffsetY, 0.0,
                eyeX + fx, eyeOffsetY + fy, fz,
                upScratch[0].toDouble(), upScratch[1].toDouble(), upScratch[2].toDouble()
            )
            renderer.render(refractionView)
        }.onSuccess {
            passRetryCooldownFrames = 0
            isRenderTargetAvailable = true
            fallbackReason = null
        }.onFailure { err ->
            isRenderTargetAvailable = false
            passRetryCooldownFrames = PASS_RETRY_COOLDOWN_FRAMES
            fallbackReason = "RT_PASS_FAILED: ${PlanarWaterMath.sanitizeFallbackReason(err.message ?: err.javaClass.simpleName)}"
            Log.e(TAG, "Non-fatal fallback: offscreen water render pass failed", err)
        }.isSuccess
        isPassActiveThisFrame = renderedOk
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
     * Collects up to [PlanarWaterMath.MAX_PORTAL_UNIFORMS] nearest dry-to-flooded stair portal
     * anchors (cached per ChunkLayout) for exact analytical step-depth water optics (`DEPTH=ANA`).
     */
    private fun collectNearestPortalUniforms(
        worldManager: WorldChunkManager,
        playerWorldX: Double,
        playerWorldZ: Double
    ): List<PortalUniformData> {
        val loadedLayouts = worldManager.streamer.chunkLayouts
        if (cachedPortalAnchors.size > loadedLayouts.size + 4) {
            cachedPortalAnchors.keys.retainAll(loadedLayouts.keys)
        }
        portalDistScratch.clear()
        for ((coord, layout) in loadedLayouts) {
            val isFlooded = com.example.world.FloodedBasinLayout.isChunkFlooded(
                coord.cx, coord.cz, layout.district
            )
            if (!isFlooded) continue
            val cached = cachedPortalAnchors[coord]
            val anchors = if (cached != null && cached.first === layout) {
                cached.second
            } else {
                com.example.world.FloodedBasinLayout.collectBoundaryStairAnchors(layout).also {
                    cachedPortalAnchors[coord] = layout to it
                }
            }
            for (i in anchors.indices) {
                val a = anchors[i]
                val dist = hypot(a.worldX - playerWorldX, a.worldZ - playerWorldZ).toFloat()
                if (dist <= PlanarWaterMath.MAX_REFLECTION_ACTIVE_DIST_M.toFloat()) {
                    portalDistScratch.add(dist to a)
                }
            }
        }
        portalUniformScratch.clear()
        if (portalDistScratch.isEmpty()) return portalUniformScratch
        portalDistScratch.sortBy { it.first }
        val limit = minOf(PlanarWaterMath.MAX_PORTAL_UNIFORMS, portalDistScratch.size)
        for (i in 0 until limit) {
            val a = portalDistScratch[i].second
            val dirX: Float
            val dirZ: Float
            when (a.side) {
                com.example.world.CardinalSide.NORTH -> { dirX = 0f; dirZ = 1f }
                com.example.world.CardinalSide.SOUTH -> { dirX = 0f; dirZ = -1f }
                com.example.world.CardinalSide.WEST -> { dirX = 1f; dirZ = 0f }
                com.example.world.CardinalSide.EAST -> { dirX = -1f; dirZ = 0f }
            }
            portalUniformScratch.add(
                PortalUniformData(
                    relX = (a.worldX - playerWorldX).toFloat(),
                    relZ = (a.worldZ - playerWorldZ).toFloat(),
                    dirX = dirX,
                    dirZ = dirZ
                )
            )
        }
        return portalUniformScratch
    }

    private fun resolveSupportedHdrFormat(): HdrTargetFormat {
        for (candidate in PlanarWaterMath.HDR_FORMAT_PRIORITY) {
            if (Texture.isTextureFormatSupported(engine, toFilamentFormat(candidate))) {
                return candidate
            }
        }
        return HdrTargetFormat.RGBA8
    }

    private fun toFilamentFormat(fmt: HdrTargetFormat): Texture.InternalFormat = when (fmt) {
        HdrTargetFormat.R11F_G11F_B10F -> Texture.InternalFormat.R11F_G11F_B10F
        HdrTargetFormat.RGBA16F -> Texture.InternalFormat.RGBA16F
        HdrTargetFormat.RGBA8 -> Texture.InternalFormat.RGBA8
    }

    private fun buildTargetBundle(
        width: Int,
        height: Int,
        hdrFormat: HdrTargetFormat,
        namePrefix: String
    ): OwnedTargetBundle {
        val colorFormat = toFilamentFormat(hdrFormat)
        val depthFormat = when {
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.DEPTH24) ->
                Texture.InternalFormat.DEPTH24
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.DEPTH16) ->
                Texture.InternalFormat.DEPTH16
            else -> error("No supported depth format for $namePrefix target")
        }
        val colorTex = Texture.Builder()
            .name("${namePrefix}_color")
            .width(width)
            .height(height)
            .levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(colorFormat)
            .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE)
            .build(engine)
        val depthTex = try {
            Texture.Builder()
                .name("${namePrefix}_depth")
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
        Log.i(TAG, "Created $namePrefix RT ${width}x${height} color=$colorFormat depth=$depthFormat")
        return OwnedTargetBundle(rt, colorTex, depthTex, width, height, hdrFormat)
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
        if (refractionView.renderTarget === bundle.renderTarget) {
            refractionView.renderTarget = null
        }
        runCatching { engine.destroyRenderTarget(bundle.renderTarget) }
        runCatching { engine.destroyTexture(bundle.depthTexture) }
        runCatching { engine.destroyTexture(bundle.colorTexture) }
    }

    /** Detaches Scene/Camera/RenderTarget from both offscreen views before Material/Scene teardown. */
    fun detachViewAndTargets() {
        if (isDestroyed) return
        isPassActiveThisFrame = false
        runCatching { reflectionView.renderTarget = null }
        runCatching { reflectionView.scene = null }
        runCatching { reflectionView.camera = null }
        runCatching { refractionView.renderTarget = null }
        runCatching { refractionView.scene = null }
        runCatching { refractionView.camera = null }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        isPassActiveThisFrame = false
        visibleWaterEntityCount = 0
        cachedPortalAnchors.clear()
        portalUniformScratch.clear()
        portalDistScratch.clear()
        footstepRipples.clear()
        runCatching { reflectionView.renderTarget = null }
        runCatching { reflectionView.scene = null }
        runCatching { reflectionView.camera = null }
        runCatching { refractionView.renderTarget = null }
        runCatching { refractionView.scene = null }
        runCatching { refractionView.camera = null }
        retiredTargets.drainAll { bundle -> destroyBundle(bundle) }
        activeBundle?.let {
            destroyBundle(it)
            activeBundle = null
        }
        activeRefractionBundle?.let {
            destroyBundle(it)
            activeRefractionBundle = null
        }
        retiredTargets.reset()
        runCatching { engine.destroyTexture(fallbackTexture) }
        runCatching { engine.destroyView(reflectionView) }
        runCatching { engine.destroyCameraComponent(reflectionCameraEntity) }
        runCatching { EntityManager.get().destroy(reflectionCameraEntity) }
        runCatching { engine.destroyView(refractionView) }
        runCatching { engine.destroyCameraComponent(refractionCameraEntity) }
        runCatching { EntityManager.get().destroy(refractionCameraEntity) }
    }

    companion object {
        private const val TAG = "PlanarWaterRefl"
        private const val PASS_RETRY_COOLDOWN_FRAMES = 60
    }
}
