package com.example.graphics

import android.util.Log
import com.example.player.FirstPersonController
import com.example.world.ChunkLayoutGenerator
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
 *  - Pass A (`reflectionView`): 0.50x (max 1080w) mirrored eye-height planar reflection (layer 0x01 only).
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
    private val wallBoxCandidateScratch = ArrayList<WallBoxUniformData>(96)
    private var reflectionHasValidFrame: Boolean = false
    private var refractionHasValidFrame: Boolean = false
    private var passARenderedOk: Boolean = false
    private var passBRenderedOk: Boolean = false
    private var forceRebindSamplers: Boolean = true
    private var lastBoundMaterialName: String = "NONE"
    private var lastBoundSlabs: Int = 0
    private var lastTotalSlabs: Int = 0
    private var lastReadyFlagX: Int = 0
    private var lastReadyFlagY: Int = 0
    private var loggedFirstActivePass: Boolean = false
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
    var activeWallBoxCount: Int = 0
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

    fun attachMaterialFactory(materialFactory: MaterialFactory) {
        if (isDestroyed) return
        materialFactory.ensureUltraSamplersInitialized(fallbackTexture)
        forceRebindSamplers = true
    }

    fun statusLine(): String = PlanarWaterMath.formatWaterStatusLine(
        visibleWaterEntities = visibleWaterEntityCount,
        effectiveTier = lastEffectiveTier,
        passActive = isPassActiveThisFrame,
        rtLabel = targetSizeLabel,
        fallbackReason = fallbackReason,
        refractionRtLabel = refractionSizeLabel,
        hdrFormatLabel = selectedHdrFormat.shortLabel,
        activeStepRipples = footstepRipples.activeCount(),
        depthModeLabel = PlanarWaterMath.DEPTH_MODE_ANALYTICAL,
        activeWallBoxes = activeWallBoxCount
    )

    fun diagLine(backendLabel: String, presetName: String): String =
        PlanarWaterMath.formatWaterDiagLine(
            backendLabel = backendLabel,
            presetName = presetName,
            userMode = userMode,
            actualMaterialName = lastBoundMaterialName,
            boundSlabs = lastBoundSlabs,
            totalSlabs = lastTotalSlabs,
            fallbackReason = fallbackReason,
            passAOk = passARenderedOk,
            passBOk = passBRenderedOk,
            readyFlagX = lastReadyFlagX,
            readyFlagY = lastReadyFlagY,
            activeWallBoxes = activeWallBoxCount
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
            fallbackReason = "RT_VIEW_INIT: ${PlanarWaterMath.sanitizeFallbackReason("${err.javaClass.simpleName}: ${err.message}")}"
            Log.e(TAG, "Non-fatal fallback: offscreen water view init failed", err)
        }
    }

    private fun configureOffscreenView(view: View, camera: Camera, visibleLayers: Int) {
        view.scene = scene
        view.camera = camera
        view.setVisibleLayers(0xFF, visibleLayers)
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

    /** Resets retry state on cold-boot surface attach, onResume, or floating-window resize. */
    fun onSurfaceChanged() {
        if (isDestroyed) return
        passRetryCooldownFrames = 0
        reflectionHasValidFrame = false
        refractionHasValidFrame = false
        passARenderedOk = false
        passBRenderedOk = false
        forceRebindSamplers = true
        isRenderTargetAvailable = true
        loggedFirstActivePass = false
        fallbackReason = null
    }

    /** Immediately reconciles mainView layers and water materials on preset or mode changes. */
    fun onPresetOrModeChanged(
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        mainView: View,
        presetName: String,
        backendLabel: String = "UNKNOWN"
    ) {
        if (isDestroyed) return
        Log.i(DIAG_TAG, "SWITCH_BEFORE ${diagLine(backendLabel, presetName)}")
        mainView.setVisibleLayers(0xFF, PlanarWaterMath.MAIN_VISIBLE_LAYERS)
        val isUltra = presetName.equals("ULTRA", ignoreCase = true)
        if (isUltra && userMode == UltraWaterMode.PLANAR) {
            passRetryCooldownFrames = 0
            forceRebindSamplers = true
            isRenderTargetAvailable = true
            fallbackReason = null
            // Keep slabs on STD until the next frame renders both Pass A & Pass B cleanly.
            Log.i(DIAG_TAG, "SWITCH_AFTER ${diagLine(backendLabel, presetName)}")
            return
        }
        val tier = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = false,
            ultraMaterialCompiled = materialFactory.isUltraWaterCompiled
        )
        // Rebind every loaded water slab to STD/LOW strictly BEFORE stopping Pass A/B.
        rebindAllWaterRenderables(worldManager, materialFactory, tier)
        isPassActiveThisFrame = false
        passARenderedOk = false
        passBRenderedOk = false
        activeWallBoxCount = 0
        reflectionHasValidFrame = false
        refractionHasValidFrame = false
        lastEffectiveTier = tier
        if (isUltra && userMode == UltraWaterMode.STD) fallbackReason = null
        materialFactory.setUltraPlanarWaterState(
            presetName = presetName,
            userMode = userMode,
            rtAvailable = false,
            reflectionTex = fallbackTexture,
            refractionTex = fallbackTexture,
            refractionReady = false,
            reflectionReady = false,
            forceRebindSamplers = true
        )
        lastReadyFlagX = materialFactory.readyFlagX
        lastReadyFlagY = materialFactory.readyFlagY
        Log.i(DIAG_TAG, "SWITCH_AFTER ${diagLine(backendLabel, presetName)}")
    }

    fun toggleMode(): UltraWaterMode {
        userMode = if (userMode == UltraWaterMode.PLANAR) UltraWaterMode.STD else UltraWaterMode.PLANAR
        if (userMode == UltraWaterMode.PLANAR) {
            passRetryCooldownFrames = 0
            forceRebindSamplers = true
            isRenderTargetAvailable = true
            loggedFirstActivePass = false
            fallbackReason = null
        } else {
            isPassActiveThisFrame = false
            passARenderedOk = false
            passBRenderedOk = false
            activeWallBoxCount = 0
            reflectionHasValidFrame = false
            refractionHasValidFrame = false
        }
        return userMode
    }

    fun setMode(mode: UltraWaterMode) {
        userMode = mode
        if (mode == UltraWaterMode.PLANAR) {
            passRetryCooldownFrames = 0
            forceRebindSamplers = true
            isRenderTargetAvailable = true
            loggedFirstActivePass = false
            fallbackReason = null
        } else {
            isPassActiveThisFrame = false
            passARenderedOk = false
            passBRenderedOk = false
            activeWallBoxCount = 0
            reflectionHasValidFrame = false
            refractionHasValidFrame = false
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

        // Try each HDR format in priority order and build BOTH RTs atomically before swapping.
        val reflAspect = desiredRefl.width.toDouble() / desiredRefl.height.coerceAtLeast(1).toDouble()
        val refrAspect = desiredRefr.width.toDouble() / desiredRefr.height.coerceAtLeast(1).toDouble()
        var lastError: Throwable? = null
        for (candidate in PlanarWaterMath.HDR_FORMAT_PRIORITY) {
            if (candidate != HdrTargetFormat.RGBA8 && !Texture.isTextureFormatSupported(engine, toFilamentFormat(candidate))) {
                continue
            }
            var newRefl: OwnedTargetBundle? = null
            var newRefr: OwnedTargetBundle? = null
            try {
                newRefl = buildTargetBundle(desiredRefl.width, desiredRefl.height, candidate, "planar_water_refl")
                newRefr = buildTargetBundle(desiredRefr.width, desiredRefr.height, candidate, "planar_water_refr")
                reflectionView.renderTarget = newRefl.renderTarget
                reflectionView.viewport = Viewport(0, 0, newRefl.width, newRefl.height)
                reflectionCamera.setProjection(68.0, reflAspect, 0.08, 200.0, Camera.Fov.VERTICAL)
                refractionView.renderTarget = newRefr.renderTarget
                refractionView.viewport = Viewport(0, 0, newRefr.width, newRefr.height)
                refractionCamera.setProjection(68.0, refrAspect, 0.08, 200.0, Camera.Fov.VERTICAL)
                activeBundle?.let { retiredTargets.enqueue(it) }
                activeRefractionBundle?.let { retiredTargets.enqueue(it) }
                activeBundle = newRefl
                activeRefractionBundle = newRefr
                selectedHdrFormat = candidate
                reflectionHasValidFrame = false
                refractionHasValidFrame = false
                passARenderedOk = false
                passBRenderedOk = false
                forceRebindSamplers = true
                passRetryCooldownFrames = 0
                isRenderTargetAvailable = true
                fallbackReason = null
                Log.i(TAG, "Dual HDR water RTs ready: fmt=$candidate refl=${newRefl.width}x${newRefl.height} refr=${newRefr.width}x${newRefr.height}")
                return true
            } catch (err: Throwable) {
                lastError = err
                newRefr?.let { destroyBundle(it) }
                newRefl?.let { destroyBundle(it) }
                Log.w(TAG, "HDR water RT format $candidate failed (${err.javaClass.simpleName}: ${err.message}); trying next fallback")
            }
        }

        val errLabel = lastError?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "NO_SUPPORTED_RT_FORMAT"
        isRenderTargetAvailable = false
        passRetryCooldownFrames = PASS_RETRY_COOLDOWN_FRAMES
        fallbackReason = "RT_INIT_FAILED: ${PlanarWaterMath.sanitizeFallbackReason(errLabel)}"
        Log.e(TAG, "All dual water RT formats failed ($errLabel); falling back to STD water")
        return false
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
            val targetTier = PlanarWaterMath.resolveEffectiveWaterTier(
                presetName = presetName,
                userMode = userMode,
                renderTargetAvailable = false,
                ultraMaterialCompiled = false
            )
            rebindAllWaterRenderables(worldManager, materialFactory, targetTier)
            isPassActiveThisFrame = false
            passARenderedOk = false
            passBRenderedOk = false
            activeWallBoxCount = 0
            reflectionHasValidFrame = false
            refractionHasValidFrame = false
            lastEffectiveTier = targetTier
            fallbackReason = materialFactory.ultraCompileFailureReason
                ?: "ULTRA_COMPILE_FAIL: UNKNOWN"
            materialFactory.setUltraPlanarWaterState(
                presetName = presetName,
                userMode = userMode,
                rtAvailable = false,
                reflectionTex = fallbackTexture,
                refractionTex = fallbackTexture,
                refractionReady = false,
                reflectionReady = false
            )
            lastReadyFlagX = materialFactory.readyFlagX
            lastReadyFlagY = materialFactory.readyFlagY
            return
        }

        if (!isUltra || userMode != UltraWaterMode.PLANAR) {
            val tier = PlanarWaterMath.resolveEffectiveWaterTier(presetName, userMode, isRenderTargetAvailable, ultraCompiled)
            rebindAllWaterRenderables(worldManager, materialFactory, tier)
            isPassActiveThisFrame = false
            passARenderedOk = false
            passBRenderedOk = false
            activeWallBoxCount = 0
            reflectionHasValidFrame = false
            refractionHasValidFrame = false
            lastEffectiveTier = tier
            if (isUltra && userMode == UltraWaterMode.STD) fallbackReason = null
            materialFactory.setUltraPlanarWaterState(
                presetName = presetName,
                userMode = userMode,
                rtAvailable = false,
                reflectionTex = fallbackTexture,
                refractionTex = fallbackTexture,
                refractionReady = false,
                reflectionReady = false
            )
            lastReadyFlagX = materialFactory.readyFlagX
            lastReadyFlagY = materialFactory.readyFlagY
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

        playerController.getForwardDirection(fwdScratch)
        val fx = fwdScratch[0].toDouble()
        val fy = fwdScratch[1].toDouble()
        val fz = fwdScratch[2].toDouble()

        // Execute Pass A & Pass B BEFORE updating shader readyFlags so frame 1 never samples an unrendered RT.
        val renderedOk = if (shouldRun) {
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
            var pA = false
            var pB = false
            runCatching {
                renderer.render(reflectionView)
                pA = true

                // Pass B: Normal-eye underwater refraction pass (layers 0x01 | 0x04, excludes water 0x02).
                val eyeX = playerController.cameraShakeX.toDouble()
                refractionCamera.lookAt(
                    eyeX, eyeOffsetY, 0.0,
                    eyeX + fx, eyeOffsetY + fy, fz,
                    upScratch[0].toDouble(), upScratch[1].toDouble(), upScratch[2].toDouble()
                )
                renderer.render(refractionView)
                pB = true
            }.onSuccess {
                passARenderedOk = true
                passBRenderedOk = true
                passRetryCooldownFrames = 0
                isRenderTargetAvailable = true
                reflectionHasValidFrame = true
                refractionHasValidFrame = true
                fallbackReason = null
            }.onFailure { err ->
                passARenderedOk = pA
                passBRenderedOk = pB
                isRenderTargetAvailable = false
                reflectionHasValidFrame = false
                refractionHasValidFrame = false
                passRetryCooldownFrames = PASS_RETRY_COOLDOWN_FRAMES
                val reason = "${err.javaClass.simpleName}: ${err.message}"
                fallbackReason = "RT_PASS_FAILED: ${PlanarWaterMath.sanitizeFallbackReason(reason)}"
                Log.e(DIAG_TAG, "FALLBACK RT_PASS_FAILED $reason", err)
            }.isSuccess
        } else {
            passARenderedOk = false
            passBRenderedOk = false
            false
        }
        isPassActiveThisFrame = renderedOk

        val reflReady = renderedOk && reflectionHasValidFrame && activeBundle != null
        val refrReady = renderedOk && refractionHasValidFrame && activeRefractionBundle != null
        val effectiveTier = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = hasDualTargets && (reflReady || !shouldRun),
            ultraMaterialCompiled = ultraCompiled
        )
        lastEffectiveTier = effectiveTier

        materialFactory.setUltraPlanarWaterState(
            presetName = presetName,
            userMode = userMode,
            rtAvailable = hasDualTargets && (reflReady || !shouldRun),
            reflectionTex = if (reflReady) activeColorTexture else fallbackTexture,
            refractionTex = if (refrReady) activeRefractionTexture else fallbackTexture,
            refractionReady = refrReady,
            reflectionReady = reflReady,
            forceRebindSamplers = forceRebindSamplers
        )
        forceRebindSamplers = false
        lastReadyFlagX = materialFactory.readyFlagX
        lastReadyFlagY = materialFactory.readyFlagY
        rebindAllWaterRenderables(worldManager, materialFactory, effectiveTier)

        val dryNeighborBoxes: List<RelativeBox2D> = emptyList()
        val nearestPortals = collectNearestPortalUniforms(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )
        val nearestWalls = collectNearestWallBoxes(
            worldManager = worldManager,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ
        )
        activeWallBoxCount = nearestWalls.size
        val aspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        materialFactory.updateUltraWaterCameraAndTime(
            timeSec = elapsedTimeSec,
            camWorldX = playerController.worldX,
            camWorldY = playerController.worldY,
            camWorldZ = playerController.worldZ,
            dryNeighborBoxes = dryNeighborBoxes,
            refractionReady = refrReady,
            reflectionReady = reflReady,
            flashlightOn = flashlightOn,
            inFloodedZone = inFloodedZone,
            playerVelX = wakeVx,
            playerVelZ = wakeVz,
            flashDirX = fwdScratch[0],
            flashDirY = fwdScratch[1],
            flashDirZ = fwdScratch[2],
            viewportAspect = aspect,
            stepRipples = footstepRipples.snapshot(),
            portals = nearestPortals,
            wallBoxes = nearestWalls
        )
        if (renderedOk && !loggedFirstActivePass) {
            loggedFirstActivePass = true
            Log.i(TAG, "ULTRA HDR water active: ${statusLine()}")
        }
    }

    /**
     * Single source of truth reconciling every loaded flooded chunk's water renderables across ALL
     * primitives. Uses Filament `nativeObject` pointer equality because `getMaterialInstanceAt()`
     * returns a fresh Java wrapper object on every call in Filament 1.82.0.
     */
    fun rebindAllWaterRenderables(
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        effectiveTier: EffectiveWaterTier
    ) {
        val loadedChunks = worldManager.streamer.chunkEntities
        val rm = engine.renderableManager
        var totalSlabs = 0
        var boundSlabs = 0
        var sampleMatName: String? = null
        for ((coord, entities) in loadedChunks) {
            val layout = worldManager.streamer.chunkLayouts[coord] ?: continue
            val isFlooded = com.example.world.FloodedBasinLayout.isChunkFlooded(coord.cx, coord.cz, layout.district)
            if (!isFlooded) continue
            val regionId = RegionCatalog.regionForChunk(coord.cx, coord.cz).id
            val variant = com.example.world.render.EnvironmentProfileCatalog.forRegion(regionId).waterVariant
                ?: WaterSurfaceVariant.SHALLOW_WATER
            val desiredMat = materialFactory.waterInstanceForEffectiveTier(effectiveTier, variant)
            for (item in entities) {
                val rInst = rm.getInstance(item.entity)
                if (rInst == 0) continue
                val primCount = rm.getPrimitiveCount(rInst)
                for (p in 0 until primCount) {
                    val currentMat = rm.getMaterialInstanceAt(rInst, p)
                    if (materialFactory.isWaterMaterialInstance(currentMat)) {
                        totalSlabs++
                        val effectiveMat = if (!materialFactory.isSameMaterialInstance(currentMat, desiredMat)) {
                            rm.setMaterialInstanceAt(rInst, p, desiredMat)
                            desiredMat
                        } else {
                            currentMat
                        }
                        rm.setLayerMask(rInst, 0xFF, PlanarWaterMath.WATER_LAYER_BIT)
                        rm.setReceiveShadows(rInst, false)
                        if (materialFactory.isSameMaterialInstance(effectiveMat, desiredMat)) {
                            boundSlabs++
                        }
                        if (sampleMatName == null) {
                            sampleMatName = effectiveMat.material.name
                        }
                    }
                }
            }
        }
        visibleWaterEntityCount = totalSlabs
        lastTotalSlabs = totalSlabs
        lastBoundSlabs = boundSlabs
        lastBoundMaterialName = sampleMatName ?: "NONE"
    }

    /** Non-destructive cold-boot/resume self-check (frames 2 & 10) recovering any stuck STD slabs. */
    fun performStartupSelfCheck(
        frameIndex: Int,
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        presetName: String,
        backendLabel: String
    ) {
        if (isDestroyed) return
        val isUltra = presetName.equals("ULTRA", ignoreCase = true)
        if (isUltra && userMode == UltraWaterMode.PLANAR && materialFactory.isUltraWaterCompiled) {
            if (lastTotalSlabs > 0 && lastBoundMaterialName != UltraWaterShader.MATERIAL_NAME && fallbackReason == null) {
                passRetryCooldownFrames = 0
                forceRebindSamplers = true
                isRenderTargetAvailable = true
                Log.i(DIAG_TAG, "SELF_CHECK_F$frameIndex retry+rebind ${diagLine(backendLabel, presetName)}")
            }
        }
        if (frameIndex == 1 || frameIndex == 2 || frameIndex == 5 || frameIndex == 10) {
            Log.i(DIAG_TAG, "F$frameIndex ${diagLine(backendLabel, presetName)}")
        }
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
            val isFlooded = com.example.world.FloodedBasinLayout.isChunkFlooded(coord.cx, coord.cz, layout.district)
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

    /**
     * Collects up to [PlanarWaterMath.MAX_WALL_BOX_UNIFORMS] nearest solid vertical wall, pillar,
     * alcove, stairwell-grate, and stair-cheek AABBs in flooded chunks for wall-edge physics.
     */
    private fun collectNearestWallBoxes(
        worldManager: WorldChunkManager,
        playerWorldX: Double,
        playerWorldZ: Double
    ): List<WallBoxUniformData> {
        wallBoxCandidateScratch.clear()
        val loadedLayouts = worldManager.streamer.chunkLayouts
        val chunkColliders = worldManager.streamer.chunkColliders
        val doorStates = worldManager.lockedDoorStates
        for ((coord, layout) in loadedLayouts) {
            if (!com.example.world.FloodedBasinLayout.isChunkFlooded(coord.cx, coord.cz, layout.district)) {
                continue
            }
            val cols = chunkColliders[coord]
            if (cols != null) {
                for (i in cols.indices) {
                    val c = cols[i]
                    if (c.tag.startsWith("door_") && doorStates[c.tag] == false) continue
                    val halfW = ((c.maxX - c.minX) * 0.5).toFloat()
                    val halfD = ((c.maxZ - c.minZ) * 0.5).toFloat()
                    if (halfW <= 0.01f || halfD <= 0.01f) continue
                    val relCx = ((c.minX + c.maxX) * 0.5 - playerWorldX).toFloat()
                    val relCz = ((c.minZ + c.maxZ) * 0.5 - playerWorldZ).toFloat()
                    wallBoxCandidateScratch.add(WallBoxUniformData(relCx, relCz, halfW, halfD))
                }
            }
            // Synthesize stair-cheek pilasters matching ChunkGeometryBuilder.kt:865-877.
            val anchors = cachedPortalAnchors[coord]?.second
            if (anchors != null) {
                val cheekThick = 0.10f
                for (i in anchors.indices) {
                    val a = anchors[i]
                    val alongZ = a.side == com.example.world.CardinalSide.NORTH || a.side == com.example.world.CardinalSide.SOUTH
                    val dx = when (a.side) {
                        com.example.world.CardinalSide.WEST -> 1f
                        com.example.world.CardinalSide.EAST -> -1f
                        else -> 0f
                    }
                    val dz = when (a.side) {
                        com.example.world.CardinalSide.NORTH -> 1f
                        com.example.world.CardinalSide.SOUTH -> -1f
                        else -> 0f
                    }
                    val midDist = a.runM * 0.5f
                    val halfW = a.widthM * 0.5f
                    val baseCx = (a.worldX - playerWorldX).toFloat() + dx * midDist
                    val baseCz = (a.worldZ - playerWorldZ).toFloat() + dz * midDist
                    val offset = halfW - cheekThick * 0.4f
                    if (alongZ) {
                        wallBoxCandidateScratch.add(WallBoxUniformData(baseCx - offset, baseCz, cheekThick * 0.5f, a.runM * 0.5f))
                        wallBoxCandidateScratch.add(WallBoxUniformData(baseCx + offset, baseCz, cheekThick * 0.5f, a.runM * 0.5f))
                    } else {
                        wallBoxCandidateScratch.add(WallBoxUniformData(baseCx, baseCz - offset, a.runM * 0.5f, cheekThick * 0.5f))
                        wallBoxCandidateScratch.add(WallBoxUniformData(baseCx, baseCz + offset, a.runM * 0.5f, cheekThick * 0.5f))
                    }
                }
            }
        }
        return PlanarWaterMath.selectNearestWallBoxes(wallBoxCandidateScratch)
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
        activeWallBoxCount = 0
        reflectionHasValidFrame = false
        refractionHasValidFrame = false
        loggedFirstActivePass = false
        cachedPortalAnchors.clear()
        portalUniformScratch.clear()
        portalDistScratch.clear()
        wallBoxCandidateScratch.clear()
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
        const val DIAG_TAG = "WATER_DIAG"
        private const val PASS_RETRY_COOLDOWN_FRAMES = 60
    }
}
