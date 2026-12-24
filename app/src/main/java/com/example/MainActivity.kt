package com.example

import android.os.Bundle
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import java.util.Locale
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.AudioEngine
import com.example.audio.EnvironmentAudioController
import com.example.game.ActiveInteractionPrompt
import com.example.game.DualScaleSectorMapOverlay
import com.example.game.EntityFeatureConfig
import com.example.game.GameSessionManager
import com.example.game.InteractionType
import com.example.game.OutcomeOverlay
import com.example.game.SaveGameRepository
import com.example.game.SavedExpeditionState
import com.example.game.SessionHudSnapshot
import com.example.game.SessionPhase
import com.example.game.StalkerEntity
import com.example.game.StalkerRenderer
import com.example.game.StalkerSoundEvent
import com.example.game.StalkerState
import com.example.game.TransitSelectorSheet
import com.example.graphics.BackendSwitchBreadcrumb
import com.example.graphics.BackendSwitchState
import com.example.graphics.EngineTeardownGuard
import com.example.graphics.GraphicsSettingsManager
import com.example.graphics.GraphicsSettingsModal
import com.example.graphics.LightingRig
import com.example.graphics.MaterialFactory
import com.example.graphics.PlanarWaterMath
import com.example.graphics.PlanarWaterReflectionController
import com.example.graphics.QualityPreset
import com.example.graphics.RendererBackendPref
import com.example.graphics.RuntimeMaterialCache
import com.example.graphics.UltraWaterMode
import com.example.world.ChunkCoord
import com.example.world.ChunkLayout
import com.example.world.ChunkLayoutGenerator
import com.example.world.FloodedBasinLayout
import com.example.world.blueprint.RegionCatalog
import com.example.world.render.EnvironmentProfileCatalog
import com.example.net.CoordinateFrame
import com.example.net.OfflineMultiplayerHook
import com.example.net.PlayerTransformPacket
import com.example.net.RemotePlayerRenderer
import com.example.player.FirstPersonController
import com.example.ui.theme.ProjectUnknownTheme
import com.example.world.MetroTrainAssetCache
import com.example.world.TransitCommitEvent
import com.example.world.WorldChunkManager
import com.example.world.WorldZone
import com.example.world.state.PlayerPoseSnapshot
import com.example.world.streaming.StreamingQuality
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.Utils
import kotlin.math.hypot
import kotlin.math.sin

class MainActivity : ComponentActivity(), Choreographer.FrameCallback {

    private lateinit var rootContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var choreographer: Choreographer
    private val backendSwitchState = BackendSwitchState()
    private val teardownGuard = EngineTeardownGuard()

    private lateinit var engine: Engine
    private lateinit var renderer: Renderer
    private lateinit var scene: Scene
    private lateinit var filamentView: View
    private lateinit var camera: Camera
    private var cameraEntity: Int = 0
    private lateinit var uiHelper: UiHelper
    private var swapChain: SwapChain? = null

    private lateinit var settingsManager: GraphicsSettingsManager
    private lateinit var materialFactory: MaterialFactory
    private lateinit var worldChunkManager: WorldChunkManager
    private lateinit var lightingRig: LightingRig
    private lateinit var planarWaterController: PlanarWaterReflectionController
    private lateinit var playerController: FirstPersonController
    private lateinit var audioEngine: AudioEngine
    private lateinit var saveRepo: SaveGameRepository
    private lateinit var sessionManager: GameSessionManager
    private var stalker: StalkerEntity? = null
    private var stalkerRenderer: StalkerRenderer? = null
    private lateinit var remotePlayerRenderer: RemotePlayerRenderer
    private val multiplayerHook = OfflineMultiplayerHook()
    private var latestRemotePackets: List<PlayerTransformPacket> = emptyList()

    private var lastFrameNanos: Long = 0L
    private var fpsAccumTime: Float = 0f
    private var fpsFrameCount: Int = 0
    private var saveTimerSec: Float = 0f
    private var lastStalkerBlipVisible: Boolean = false
    private var wantsSprintInput: Boolean = false
    private var hitFlashAlpha: Float = 0f
    private var backendLabel: String = "OPENGL ES 3.2"
    private var isEngineDestroyed: Boolean = false
    private var awaitingFirstFrameAfterSwitch: Boolean = false
    private var activeCameraFarM: Double = GraphicsSettingsManager.STANDARD_CAMERA_FAR_M
    private var lastCameraAspect: Double = 16.0 / 9.0
    private var pendingSwitchRunnable: Runnable? = null

    // Reactive Compose HUD state
    private val hudFps = mutableIntStateOf(60)
    private val hudZone = mutableStateOf(WorldZone.METRO_STATION)
    private val hudSeed = mutableLongStateOf(0L)
    private val hudFlashlightOn = mutableStateOf(true)
    private val hudSprintLocked = mutableStateOf(false)
    private val hudTransitActive = mutableStateOf(false)
    private val hudInCar1Console = mutableStateOf(false)
    private val hudAnomalyProximity = mutableFloatStateOf(0f)
    private val hudHitFlash = mutableFloatStateOf(0f)
    private val hudShowSettings = mutableStateOf(false)
    private val hudShowSectorMap = mutableStateOf(false)
    private val hudShowTransitSelector = mutableStateOf(false)
    private val hudShowDebugCoords = mutableStateOf(false)
    private val hudDebugExpanded = mutableStateOf(false)
    private val hudModularPreview = mutableStateOf(com.example.world.render.TestModularDebugSnapshot())
    private val hudMetroLining = mutableStateOf(com.example.world.render.MetroLiningDebugSnapshot())
    private val hudTrainFix = mutableStateOf(com.example.world.render.TrainExteriorFixSnapshot())
    private val hudTrainGlassMode = mutableStateOf(com.example.world.render.TrainGlassMode.CLEAR)
    private val hudFrameLabel = mutableStateOf("WORLD")
    private val hudCarSection = mutableStateOf("--")
    private val hudWorldCoords = mutableStateOf("1.20, 0.00, 3.90")
    private val hudLocalCoords = mutableStateOf("0.00, 0.00, 0.00")
    private val hudCompletedTransits = mutableIntStateOf(0)
    private val hudTopologyStatus = mutableStateOf("EDGE ...")
    private val hudBlueprintFingerprint = mutableStateOf("...")
    private val hudStreamerStatus = mutableStateOf("STR ...")
    private val hudAssetCacheStatus = mutableStateOf("GLB ...")
    private val hudTrainClearance = mutableStateOf("CLR ...")
    private val hudDistrictLabel = mutableStateOf("ABANDONED METRO")
    private val hudArchetypeLabel = mutableStateOf("STATION CONCOURSE")
    private val hudSession = mutableStateOf(SessionHudSnapshot())
    private val hudJoystickInput = mutableStateOf(Offset.Zero)
    private val hudJoystickOrigin = mutableStateOf<Offset?>(null)
    private val hudTimeSec = mutableFloatStateOf(0f)
    private val hudSwitchingBackend = mutableStateOf(false)
    private val hudLastError = mutableStateOf<String?>(null)
    private val hudBackendLabel = mutableStateOf("OPENGL ES 3.2")
    private val hudUltraWaterMode = mutableStateOf(UltraWaterMode.PLANAR)
    private val hudWaterStatus = mutableStateOf("WTR: INIT")
    private val hudBasinStatus = mutableStateOf("BASIN: y=0.00 depth=0.00m")
    private val hudPreviousAbortBreadcrumb = mutableStateOf<String?>(null)
    private var waterDiagFrameCount: Int = 0
    private val basinAnchorCache = HashMap<ChunkCoord, Pair<ChunkLayout, List<FloodedBasinLayout.StairPortalAnchor>>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureImmersiveFullscreen()

        Filament.init()
        Utils.init()
        settingsManager = GraphicsSettingsManager(this)
        val (prevStep, prevTarget) = settingsManager.loadBackendSwitchBreadcrumb()
        val recovery = BackendSwitchBreadcrumb.evaluateStartupRecovery(prevStep, prevTarget)
        if (recovery.previousLaunchAborted) {
            hudPreviousAbortBreadcrumb.value = recovery.diagnosticLabel
            hudLastError.value = if (recovery.forceFallbackToVulkan) {
                settingsManager.setBackendPref(RendererBackendPref.AUTO_VULKAN)
                "${recovery.diagnosticLabel} — reverted to VULKAN"
            } else {
                recovery.diagnosticLabel
            }
            settingsManager.clearBackendSwitchBreadcrumb()
            Log.w(TAG, "Recovered from previous aborted backend switch: ${recovery.diagnosticLabel}")
        }
        saveRepo = SaveGameRepository(this)
        val savedState = saveRepo.load()
        val bootSeed = savedState?.worldSeed ?: 0x554E4B4EL
        val bootTransits = savedState?.completedTransits ?: 0

        playerController = FirstPersonController()
        audioEngine = AudioEngine(this)
        sessionManager = GameSessionManager(bootSeed).apply {
            if (savedState != null) {
                startNewSector(bootSeed, bootTransits, savedState.bestSector)
                restorePersistedProgress(
                    bestSector = savedState.bestSector,
                    totalRestored = savedState.totalBreakersRestored,
                    totalExtractions = savedState.totalExtractions,
                    totalDeaths = savedState.totalDeaths,
                    discovered = savedState.discoveredChunks,
                    restoredBreakerIds = savedState.restoredBreakerIds
                )
            } else {
                startNewSector(bootSeed, 0, 1)
            }
        }
        if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
            stalker = StalkerEntity(bootSeed).apply {
                resetForSeed(bootSeed, difficulty = bootTransits)
            }
        }

        initFilamentEngine(bootSeed, bootTransits, savedState?.lockedDoorStates ?: emptyMap())
        setupComposeAndSurfaceHierarchy()

        choreographer = Choreographer.getInstance()
    }

    private fun configureImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun isVulkanSupportedDevice(): Boolean {
        val isEmulator = android.os.Build.FINGERPRINT.startsWith("generic") ||
            android.os.Build.FINGERPRINT.startsWith("unknown") ||
            android.os.Build.MODEL.contains("Emulator") ||
            android.os.Build.MODEL.contains("Android SDK built for") ||
            android.os.Build.HARDWARE.contains("ranchu") ||
            android.os.Build.HARDWARE.contains("goldfish")
        if (isEmulator) return false
        return packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
        )
    }

    private fun initFilamentEngine(
        bootSeed: Long,
        bootTransits: Int,
        bootDoorStates: Map<String, Boolean>,
        bootStationId: String = "CENTRAL_METRO_STATION",
        requestedPref: RendererBackendPref = settingsManager.backendPref.value
    ): RendererBackendPref {
        val wantVulkan = requestedPref == RendererBackendPref.AUTO_VULKAN &&
            isVulkanSupportedDevice()
        val actualPref: RendererBackendPref
        engine = if (wantVulkan) {
            val createdVk = runCatching {
                Engine.create(Engine.Backend.VULKAN)
            }
            if (createdVk.isSuccess) {
                backendLabel = "VULKAN"
                actualPref = RendererBackendPref.AUTO_VULKAN
                Log.i(TAG, "Initialized Filament Engine with VULKAN backend")
                createdVk.getOrThrow()
            } else {
                val vulkanErr = createdVk.exceptionOrNull()
                Log.w(TAG, "Vulkan unavailable (${vulkanErr?.message}); falling back to OpenGL ES 3.2")
                hudLastError.value = "Vulkan unavailable: ${vulkanErr?.message ?: vulkanErr?.javaClass?.simpleName}"
                backendLabel = "OPENGL ES 3.2"
                actualPref = RendererBackendPref.OPENGL_ES
                Engine.create(Engine.Backend.OPENGL)
            }
        } else {
            backendLabel = "OPENGL ES 3.2"
            actualPref = RendererBackendPref.OPENGL_ES
            Log.i(TAG, "Initialized Filament Engine with OPENGL ES 3.2 backend")
            Engine.create(Engine.Backend.OPENGL)
        }
        hudBackendLabel.value = backendLabel

        renderer = engine.createRenderer()
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(0.01, 0.012, 0.015, 1.0)
        }

        scene = engine.createScene()
        filamentView = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)

        filamentView.scene = scene
        filamentView.camera = camera
        // Filament View defaults to layer 0 (0x01) only; enable world (0x01) | water (0x02) | flooded floor (0x04).
        filamentView.setVisibleLayers(0xFF, PlanarWaterMath.MAIN_VISIBLE_LAYERS)
        camera.setExposure(16.0f, 1.0f / 125.0f, 100.0f)

        RuntimeMaterialCache.configureShared(cacheDir)
        if (backendSwitchState.isSwitching) {
            settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_CREATE_MATERIALS, actualPref)
        }
        materialFactory = MaterialFactory(engine)
        materialFactory.updateWaterQuality(settingsManager.activePreset.value.name)
        val engineGen = nextEngineGeneration.getAndIncrement()
        worldChunkManager = WorldChunkManager(
            engine = engine,
            scene = scene,
            materials = materialFactory,
            assetManager = assets,
            initialSeed = bootSeed,
            initialCompletedTransits = bootTransits,
            initialDoorStates = bootDoorStates,
            initialStationId = bootStationId,
            initialQuality = presetToStreamingQuality(settingsManager.activePreset.value),
            engineGeneration = engineGen,
            onTransitCommitted = ::handleTransitCommitted
        )
        lightingRig = LightingRig(engine, scene, filamentView)
        planarWaterController = PlanarWaterReflectionController(engine, scene).apply {
            setMode(hudUltraWaterMode.value)
            attachMaterialFactory(materialFactory)
        }
        waterDiagFrameCount = 0
        hudWaterStatus.value = planarWaterController.diagLine(backendLabel, settingsManager.activePreset.value.name)
        if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
            stalkerRenderer = StalkerRenderer(engine, scene, materialFactory)
        }
        remotePlayerRenderer = RemotePlayerRenderer(engine, scene, materialFactory)

        hudSeed.longValue = worldChunkManager.worldSeed
        hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
        hudBlueprintFingerprint.value = worldChunkManager.blueprintShortFingerprint
        hudStreamerStatus.value = worldChunkManager.streamerTelemetry().toDebugLine()
        hudAssetCacheStatus.value = worldChunkManager.assetCacheSummary()
        hudTrainClearance.value = worldChunkManager.trainClearanceDebugLine()
        hudMetroLining.value = worldChunkManager.metroModularLining.snapshot
        hudTrainFix.value = worldChunkManager.trainExteriorFixSnapshot
        hudTrainGlassMode.value = worldChunkManager.trainGlassMode
        settingsManager.applyToFilamentView(
            view = filamentView,
            engine = engine,
            flashlightEntity = lightingRig.flashlightEntity
        )

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    if (isEngineDestroyed || teardownGuard.isTearingDown || !surface.isValid) return
                    swapChain?.let {
                        runCatching { engine.flushAndWait() }
                        runCatching { engine.destroySwapChain(it) }
                        swapChain = null
                    }
                    if (awaitingFirstFrameAfterSwitch) {
                        settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_CREATE_SWAPCHAIN)
                    }
                    swapChain = engine.createSwapChain(surface)
                    if (::surfaceView.isInitialized && ::worldChunkManager.isInitialized) {
                        surfaceView.post {
                            if (!isEngineDestroyed && !teardownGuard.isTearingDown) {
                                hudMetroLining.value = worldChunkManager.ensureMetroLiningReadyForResume()
                                if (::planarWaterController.isInitialized) {
                                    planarWaterController.onSurfaceChanged()
                                }
                            }
                        }
                    }
                }

                override fun onDetachedFromSurface() {
                    if (isEngineDestroyed || teardownGuard.isTearingDown) return
                    swapChain?.let {
                        if (teardownGuard.markSwapChainDestroyedOnce()) {
                            runCatching { engine.flushAndWait() }
                            runCatching { engine.destroySwapChain(it) }
                        }
                        swapChain = null
                    }
                    runCatching { engine.flushAndWait() }
                }

                override fun onResized(width: Int, height: Int) {
                    if (isEngineDestroyed || width <= 0 || height <= 0) return
                    filamentView.viewport = Viewport(0, 0, width, height)
                    val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
                    lastCameraAspect = aspect
                    camera.setProjection(68.0, aspect, GraphicsSettingsManager.CAMERA_NEAR_M, activeCameraFarM, Camera.Fov.VERTICAL)
                    if (::planarWaterController.isInitialized) {
                        planarWaterController.ensureSizedForViewport(width, height)
                    }
                }
            }
        }
        return actualPref
    }

    private fun setupComposeAndSurfaceHierarchy() {
        surfaceView = SurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        uiHelper.attachTo(surfaceView)

        val composeOverlay = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent {
                ProjectUnknownTheme {
                    val activePreset by settingsManager.activePreset.collectAsStateWithLifecycle()
                    val backendPref by settingsManager.backendPref.collectAsStateWithLifecycle()
                    val showMap = hudShowSectorMap.value
                    val showTransitSheet = hudShowTransitSelector.value
                    BackHandler(enabled = showMap || showTransitSheet || hudShowSettings.value) {
                        when {
                            showTransitSheet -> hudShowTransitSelector.value = false
                            showMap -> hudShowSectorMap.value = false
                            hudShowSettings.value -> hudShowSettings.value = false
                        }
                    }
                    GameHudOverlay(
                        fps = hudFps.intValue,
                        zone = hudZone.value,
                        worldSeed = hudSeed.longValue,
                        flashlightOn = hudFlashlightOn.value,
                        sprintLocked = hudSprintLocked.value,
                        transitActive = hudTransitActive.value,
                        inCar1Console = hudInCar1Console.value,
                        anomalyProximity = hudAnomalyProximity.floatValue,
                        hitFlashAlpha = hudHitFlash.floatValue,
                        elapsedTime = hudTimeSec.floatValue,
                        joystickInput = hudJoystickInput.value,
                        joystickOrigin = hudJoystickOrigin.value,
                        showSettings = hudShowSettings.value,
                        showSectorMap = showMap,
                        showDebugCoords = hudShowDebugCoords.value,
                        debugExpanded = hudDebugExpanded.value,
                        modularPreview = hudModularPreview.value,
                        metroLining = hudMetroLining.value,
                        trainFix = hudTrainFix.value,
                        trainGlassMode = hudTrainGlassMode.value,
                        frameLabel = hudFrameLabel.value,
                        carSection = hudCarSection.value,
                        worldCoords = hudWorldCoords.value,
                        localCoords = hudLocalCoords.value,
                        completedTransits = hudCompletedTransits.intValue,
                        topologyStatus = hudTopologyStatus.value,
                        blueprintFingerprint = hudBlueprintFingerprint.value,
                        streamerStatus = hudStreamerStatus.value,
                        assetCacheStatus = hudAssetCacheStatus.value,
                        trainClearanceStatus = hudTrainClearance.value,
                        districtLabel = hudDistrictLabel.value,
                        archetypeLabel = hudArchetypeLabel.value,
                        session = hudSession.value,
                        stalkerBlipVisible = lastStalkerBlipVisible,
                        activePreset = activePreset,
                        backendPref = backendPref,
                        backendLabel = hudBackendLabel.value,
                        ultraWaterMode = hudUltraWaterMode.value,
                        waterStatus = hudWaterStatus.value,
                        basinStatus = hudBasinStatus.value,
                        previousAbortBreadcrumb = hudPreviousAbortBreadcrumb.value,
                        switchingBackend = hudSwitchingBackend.value,
                        lastError = hudLastError.value,
                        onDismissError = { hudLastError.value = null },
                        onJoystickMove = { input, origin ->
                            hudJoystickInput.value = input
                            hudJoystickOrigin.value = origin
                            playerController.moveInputX = input.x
                            playerController.moveInputY = -input.y
                            wantsSprintInput = hudSprintLocked.value || hypot(input.x, input.y) > 0.86f
                        },
                        onLookDelta = { dx, dy ->
                            playerController.look(dx * 0.0042f, -dy * 0.0036f)
                        },
                        onToggleFlashlight = {
                            hudFlashlightOn.value = lightingRig.toggleFlashlight()
                        },
                        onToggleSprint = {
                            hudSprintLocked.value = !hudSprintLocked.value
                            wantsSprintInput = hudSprintLocked.value
                        },
                        onTriggerTransit = {
                            if (worldChunkManager.isInCar1ConsoleRange(playerController) && !worldChunkManager.isTransitMode) {
                                hudShowSectorMap.value = false
                                hudShowTransitSelector.value = true
                            }
                        },
                        onInteract = {
                            performContextInteraction()
                        },
                        onTriggerAnomaly = {
                            if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                                playerController.triggerAnomalyPulse()
                            }
                        },
                        onToggleDebugCoords = {
                            val next = !hudShowDebugCoords.value
                            hudShowDebugCoords.value = next
                            if (!next) {
                                hudDebugExpanded.value = false
                                worldChunkManager.testModularPreview.setPreviewEnabled(false)
                                hudModularPreview.value = worldChunkManager.testModularPreview.snapshot
                            }
                        },
                        onToggleDebugExpanded = {
                            hudDebugExpanded.value = !hudDebugExpanded.value
                        },
                        onToggleModularPreview = {
                            val preview = worldChunkManager.testModularPreview
                            if (!preview.snapshot.visible) {
                                preview.setPreviewEnabled(true)
                                preview.retryLoadIfFailed()
                            } else {
                                preview.setPreviewEnabled(false)
                            }
                            hudModularPreview.value = preview.snapshot
                        },
                        onSelectModularScale = { scale ->
                            val preview = worldChunkManager.testModularPreview
                            preview.setScale(scale)
                            hudModularPreview.value = preview.snapshot
                        },
                        onToggleMetroLining = {
                            val next = !hudMetroLining.value.enabled
                            hudMetroLining.value = worldChunkManager.setMetroLiningEnabled(next)
                        },
                        onToggleTrainFix = {
                            val next = !hudTrainFix.value.enabled
                            hudTrainFix.value = worldChunkManager.setTrainExteriorFixEnabled(next)
                        },
                        onCycleTrainGlassMode = {
                            hudTrainGlassMode.value = worldChunkManager.cycleTrainGlassMode()
                        },
                        onToggleUltraWater = {
                            if (::planarWaterController.isInitialized) {
                                hudUltraWaterMode.value = planarWaterController.toggleMode()
                                planarWaterController.onPresetOrModeChanged(
                                    worldManager = worldChunkManager,
                                    materialFactory = materialFactory,
                                    mainView = filamentView,
                                    presetName = settingsManager.activePreset.value.name,
                                    backendLabel = backendLabel
                                )
                                hudWaterStatus.value = planarWaterController.diagLine(
                                    backendLabel = backendLabel,
                                    presetName = settingsManager.activePreset.value.name
                                )
                            }
                        },
                        onDebugJumpFaultline = {
                            if (BuildConfig.DEBUG) {
                                worldChunkManager.debugJumpToFaultlineT2(playerController)
                                activeCameraFarM = GraphicsSettingsManager.CAVERN_CAMERA_FAR_M
                                camera.setProjection(68.0, lastCameraAspect, GraphicsSettingsManager.CAMERA_NEAR_M, activeCameraFarM, Camera.Fov.VERTICAL)
                                lightingRig.update(0.016f, playerController, worldChunkManager, materialFactory, settingsManager, trainFixEnabled = hudTrainFix.value.enabled)
                            }
                        },
                        onDebugReturnCentral = {
                            if (BuildConfig.DEBUG) {
                                worldChunkManager.debugReturnToCentralMetro(playerController)
                                activeCameraFarM = GraphicsSettingsManager.STANDARD_CAMERA_FAR_M
                                camera.setProjection(68.0, lastCameraAspect, GraphicsSettingsManager.CAMERA_NEAR_M, activeCameraFarM, Camera.Fov.VERTICAL)
                                lightingRig.update(0.016f, playerController, worldChunkManager, materialFactory, settingsManager, trainFixEnabled = hudTrainFix.value.enabled)
                            }
                        },
                        onToggleSectorMap = {
                            hudShowSectorMap.value = !hudShowSectorMap.value
                        },
                        onOpenSettings = {
                            hudShowSectorMap.value = false
                            hudShowSettings.value = true
                        },
                        onCloseSettings = { hudShowSettings.value = false },
                        onSelectPreset = { preset ->
                            settingsManager.setPreset(preset)
                            materialFactory.updateWaterQuality(preset.name, preserveTime = true)
                            worldChunkManager.setStreamingQuality(presetToStreamingQuality(preset))
                            if (::planarWaterController.isInitialized) {
                                planarWaterController.onPresetOrModeChanged(
                                    worldManager = worldChunkManager,
                                    materialFactory = materialFactory,
                                    mainView = filamentView,
                                    presetName = preset.name,
                                    backendLabel = backendLabel
                                )
                                hudWaterStatus.value = planarWaterController.diagLine(
                                    backendLabel = backendLabel,
                                    presetName = preset.name
                                )
                            }
                            settingsManager.applyToFilamentView(
                                view = filamentView,
                                engine = engine,
                                flashlightEntity = lightingRig.flashlightEntity,
                                anomalyBloomBoost = EntityFeatureConfig.effectiveAnomalyProximity(playerController.anomalyProximity) * 0.22f,
                                anomalyFogBoost = EntityFeatureConfig.effectiveAnomalyProximity(playerController.anomalyProximity) * 0.04f
                            )
                        },
                        onSelectBackend = { pref ->
                            if (pref != settingsManager.backendPref.value && !backendSwitchState.isSwitching) {
                                hudShowSettings.value = false
                                rootContainer.post { switchBackend(pref) }
                            }
                        },
                        onOutcomePrimary = {
                            if (hudSession.value.phase == SessionPhase.SECTOR_CLEARED) {
                                // Commit happens exclusively inside handleTransitCommitted after staging validates.
                                if (worldChunkManager.toggleTransitMode(playerController)) {
                                    hudTransitActive.value = true
                                }
                            } else {
                                // Redeploy back to Central Metro Train HQ sanctuary
                                playerController.respawnAtStation()
                                sessionManager.onRedeployAfterDeath(worldChunkManager.worldSeed)
                                if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                                    stalker?.resetForSeed(
                                        worldChunkManager.worldSeed,
                                        worldChunkManager.progressionState.completedTransits
                                    )
                                }
                                persistCurrentState()
                            }
                        }
                    )

                    if (showMap) {
                        DualScaleSectorMapOverlay(
                            playerWorldX = playerController.worldX,
                            playerWorldZ = playerController.worldZ,
                            playerYawRad = playerController.yawRad,
                            discoveredChunks = com.example.game.DualScaleMapModel.parseChunkCoords(sessionManager.discoveredChunks.toSet()),
                            loadedDoors = worldChunkManager.getLoadedDoors(),
                            lockedDoorStates = worldChunkManager.lockedDoorStates.toMap(),
                            onResetExpedition = {
                                val freshSeed = (System.nanoTime() xor 0x554E4B4EL)
                                saveRepo.clear()
                                playerController.respawnAtStation()
                                worldChunkManager.resetExpedition(freshSeed)
                                sessionManager.startNewSector(freshSeed, completedTransits = 0, preservedBestSector = 1)
                                if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                                    stalker?.resetForSeed(freshSeed, difficulty = 0)
                                }
                                hudSeed.longValue = freshSeed
                                hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
                                hudShowSectorMap.value = false
                                persistCurrentState()
                            },
                            onDismiss = { hudShowSectorMap.value = false }
                        )
                    }

                    if (showTransitSheet) {
                        TransitSelectorSheet(
                            currentStationId = worldChunkManager.currentStationId,
                            isTransitActive = worldChunkManager.isTransitMode,
                            onSelectDestination = { destId ->
                                val started = worldChunkManager.toggleTransitMode(playerController, destId)
                                if (started) {
                                    hudTransitActive.value = true
                                    persistCurrentState()
                                }
                                started
                            },
                            onDismiss = { hudShowTransitSelector.value = false }
                        )
                    }
                }
            }
        }

        rootContainer = FrameLayout(this).apply {
            addView(surfaceView)
            addView(composeOverlay)
        }
        setContentView(rootContainer)
    }

    private fun destroyFilamentStack(
        shutdownMaterialBuilder: Boolean,
        breadcrumbTarget: RendererBackendPref? = null
    ) {
        if (!teardownGuard.beginTeardown()) return
        val record: (String) -> Unit = { step ->
            teardownGuard.recordStep(step)
            if (breadcrumbTarget != null) {
                settingsManager.recordBackendSwitchStep(step, breadcrumbTarget)
            }
        }
        record(BackendSwitchBreadcrumb.STEP_DESTROY_STOP_LOOP)
        isEngineDestroyed = true
        if (::choreographer.isInitialized) {
            choreographer.removeFrameCallback(this)
        }

        // 1. Drain all in-flight GPU work BEFORE detaching or destroying any Filament object.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_FLUSH)
        if (::engine.isInitialized) {
            runCatching { engine.flushAndWait() }
        }

        // 2. Detach UiHelper and destroy SwapChain exactly once.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_SWAPCHAIN)
        if (::uiHelper.isInitialized) {
            runCatching { uiHelper.detach() }
        }
        swapChain?.let { sc ->
            if (teardownGuard.markSwapChainDestroyedOnce() && ::engine.isInitialized) {
                runCatching { engine.destroySwapChain(sc) }
            }
            swapChain = null
        }
        if (::engine.isInitialized) {
            runCatching { engine.flushAndWait() }
        }

        // 3. Detach reflectionView references before destroying scene/materials.
        if (::planarWaterController.isInitialized) {
            runCatching { planarWaterController.detachViewAndTargets() }
        }

        // 4. Destroy lights & ColorGrading (unbinding from filamentView first).
        record(BackendSwitchBreadcrumb.STEP_DESTROY_LIGHTING)
        if (::lightingRig.isInitialized) runCatching { lightingRig.destroy() }

        // 5. Destroy train/lining/world entities (WorldChunkManager emits DESTROY_TRAIN/LINING/WORLD).
        if (::worldChunkManager.isInitialized) {
            runCatching { worldChunkManager.destroy(onStep = record) }
        }

        // 6. Destroy character/remote renderables.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_STALKER)
        val rendererToDestroy = stalkerRenderer
        stalkerRenderer = null
        EntityFeatureConfig.safeDestroyStalkerRenderer(
            rendererToDestroy?.let { r -> { runCatching { r.destroy() } } }
        )
        if (::remotePlayerRenderer.isInitialized) runCatching { remotePlayerRenderer.destroy() }

        // 7. Destroy MaterialInstances & Materials BEFORE destroying reflection Textures.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_MATERIALS)
        if (::materialFactory.isInitialized) {
            runCatching { materialFactory.unbindReflectionTexture() }
            runCatching { materialFactory.unbindRefractionTexture() }
            runCatching { materialFactory.destroy(shutdownMaterialBuilder) }
        }

        // 8. Destroy planar reflection RenderTarget, Textures, reflectionView, reflectionCamera.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_PLANAR)
        if (::planarWaterController.isInitialized) runCatching { planarWaterController.destroy() }

        // 9. Detach & destroy renderer, main view, scene, camera component & entity.
        record(BackendSwitchBreadcrumb.STEP_DESTROY_VIEW_SCENE)
        if (::engine.isInitialized) {
            if (::filamentView.isInitialized) {
                runCatching { filamentView.colorGrading = null }
                runCatching { filamentView.scene = null }
                runCatching { filamentView.camera = null }
            }
            if (::renderer.isInitialized) runCatching { engine.destroyRenderer(renderer) }
            if (::filamentView.isInitialized) runCatching { engine.destroyView(filamentView) }
            if (::scene.isInitialized) runCatching { engine.destroyScene(scene) }
            if (cameraEntity != 0) {
                runCatching { engine.destroyCameraComponent(cameraEntity) }
                runCatching { EntityManager.get().destroy(cameraEntity) }
                cameraEntity = 0
            }

            // 10. Final drain and Engine destruction.
            record(BackendSwitchBreadcrumb.STEP_DESTROY_ENGINE)
            runCatching { engine.flushAndWait() }
            runCatching { engine.destroy() }
        }
    }

    /**
     * Switches VULKAN <-> OPENGL ES 3.2 in-place without Activity.recreate().
     * Tears down the old SurfaceView and waits one frame window before creating the new
     * Engine + SurfaceView so WindowManager/BLASTBufferQueue finishes releasing the native
     * Vulkan surface before OpenGL ES 3.2 initializes.
     */
    private fun switchBackend(targetPref: RendererBackendPref) {
        if (isFinishing || isDestroyed) return
        if (targetPref == settingsManager.backendPref.value) return
        if (!backendSwitchState.beginDeferredSwitch()) return

        if (::choreographer.isInitialized) {
            choreographer.removeFrameCallback(this)
        }
        hudSwitchingBackend.value = true
        hudLastError.value = null
        awaitingFirstFrameAfterSwitch = false

        val savedSeed = if (::worldChunkManager.isInitialized) worldChunkManager.persistentWorldSeed else 0x554E4B4EL
        val savedTransits = if (::worldChunkManager.isInitialized) worldChunkManager.progressionState.completedTransits else 0
        val savedDoors = if (::worldChunkManager.isInitialized) worldChunkManager.lockedDoorStates.toMap() else emptyMap()
        val savedStation = if (::worldChunkManager.isInitialized) worldChunkManager.currentStationId else "CENTRAL_METRO_STATION"
        val prevPref = settingsManager.backendPref.value

        try {
            settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_DETACH_OLD, targetPref)
            persistCurrentState()
            destroyFilamentStack(shutdownMaterialBuilder = false, breadcrumbTarget = targetPref)

            settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_WAIT_SURFACE_GONE, targetPref)
            if (::rootContainer.isInitialized && rootContainer.childCount > 0 && rootContainer.getChildAt(0) === surfaceView) {
                rootContainer.removeViewAt(0)
            }

            pendingSwitchRunnable?.let { rootContainer.removeCallbacks(it) }
            val resumeSwitch = Runnable {
                pendingSwitchRunnable = null
                completeBackendSwitch(targetPref, prevPref, savedSeed, savedTransits, savedDoors, savedStation)
            }
            pendingSwitchRunnable = resumeSwitch
            rootContainer.postDelayed(resumeSwitch, BACKEND_SURFACE_RELEASE_DELAY_MS)
        } catch (err: Throwable) {
            Log.e(TAG, "Backend switch teardown failed", err)
            hudLastError.value = "Backend switch teardown error: ${err.message ?: err.javaClass.simpleName}"
            hudSwitchingBackend.value = false
            backendSwitchState.finishDeferredSwitch(err)
            settingsManager.clearBackendSwitchBreadcrumb()
        }
    }

    private fun completeBackendSwitch(
        targetPref: RendererBackendPref,
        prevPref: RendererBackendPref,
        savedSeed: Long,
        savedTransits: Int,
        savedDoors: Map<String, Boolean>,
        savedStation: String
    ) {
        if (isFinishing || isDestroyed) {
            hudSwitchingBackend.value = false
            backendSwitchState.finishDeferredSwitch()
            return
        }
        var switchError: Throwable? = null
        try {
            val newSurfaceView = SurfaceView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            if (::rootContainer.isInitialized) {
                rootContainer.addView(newSurfaceView, 0)
            }
            surfaceView = newSurfaceView

            teardownGuard.endTeardownAfterRecreate()
            settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_CREATE_NEW_ENGINE, targetPref)
            val actualPref = try {
                val created = initFilamentEngine(
                    bootSeed = savedSeed,
                    bootTransits = savedTransits,
                    bootDoorStates = savedDoors,
                    bootStationId = savedStation,
                    requestedPref = targetPref
                )
                settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_INIT_WORLD, targetPref)
                created
            } catch (err: Throwable) {
                switchError = err
                Log.e(TAG, "Backend switch to $targetPref failed; attempting fallback to $prevPref", err)
                hudLastError.value = "Switch to ${targetPref.displayName} failed: ${err.message ?: err.javaClass.simpleName}"
                runCatching { destroyFilamentStack(shutdownMaterialBuilder = false, breadcrumbTarget = prevPref) }
                teardownGuard.endTeardownAfterRecreate()
                val fallbackPref = if (targetPref == RendererBackendPref.OPENGL_ES) {
                    RendererBackendPref.AUTO_VULKAN
                } else {
                    prevPref
                }
                initFilamentEngine(
                    bootSeed = savedSeed,
                    bootTransits = savedTransits,
                    bootDoorStates = savedDoors,
                    bootStationId = savedStation,
                    requestedPref = fallbackPref
                )
            }

            settingsManager.setBackendPref(actualPref)
            isEngineDestroyed = false
            awaitingFirstFrameAfterSwitch = true
            waterDiagFrameCount = 0
            Log.i(
                PlanarWaterReflectionController.DIAG_TAG,
                "BACKEND_SWITCH $actualPref ${planarWaterController.diagLine(backendLabel, settingsManager.activePreset.value.name)}"
            )
            settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_CREATE_SWAPCHAIN, actualPref)
            uiHelper.attachTo(surfaceView)
        } catch (err: Throwable) {
            switchError = err
            Log.e(TAG, "Fatal backend switch error", err)
            hudLastError.value = "Backend switch error: ${err.message ?: err.javaClass.simpleName}"
            settingsManager.clearBackendSwitchBreadcrumb()
        } finally {
            hudSwitchingBackend.value = false
            hudShowSettings.value = false
            lastFrameNanos = 0L
            backendSwitchState.finishDeferredSwitch(switchError)
            if (!isEngineDestroyed && ::choreographer.isInitialized && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                choreographer.postFrameCallback(this)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        configureImmersiveFullscreen()
        if (!isEngineDestroyed && ::worldChunkManager.isInitialized) {
            hudMetroLining.value = worldChunkManager.ensureMetroLiningReadyForResume()
            if (::planarWaterController.isInitialized) {
                planarWaterController.onSurfaceChanged()
                waterDiagFrameCount = 0
            }
        }
        lastFrameNanos = 0L
        if (::audioEngine.isInitialized) {
            if (!audioEngine.isRunning()) audioEngine.start() else audioEngine.resume()
        }
        if (::choreographer.isInitialized && !isEngineDestroyed && !backendSwitchState.isSwitching) {
            choreographer.postFrameCallback(this)
        }
    }

    override fun onPause() {
        super.onPause()
        persistCurrentState()
        if (::choreographer.isInitialized) {
            choreographer.removeFrameCallback(this)
        }
        if (::audioEngine.isInitialized) {
            audioEngine.pause()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val isBackgrounded = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        MetroTrainAssetCache.onTrimMemory(level, isBackgrounded)
        com.example.world.render.TestModularAssetCache.onTrimMemory(level, isBackgrounded)
        com.example.world.render.MetroModularAssetCache.onTrimMemory(level, isBackgrounded)
    }

    override fun onDestroy() {
        persistCurrentState()
        if (::rootContainer.isInitialized) {
            pendingSwitchRunnable?.let {
                rootContainer.removeCallbacks(it)
                pendingSwitchRunnable = null
            }
        }
        if (::choreographer.isInitialized) {
            choreographer.removeFrameCallback(this)
        }
        if (::audioEngine.isInitialized) {
            audioEngine.stop()
        }
        multiplayerHook.disconnect()
        destroyFilamentStack(shutdownMaterialBuilder = true)
        super.onDestroy()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (isEngineDestroyed || backendSwitchState.isSwitching) return
        choreographer.postFrameCallback(this)

        if (lastFrameNanos == 0L) {
            lastFrameNanos = frameTimeNanos
            return
        }

        val rawDt = (frameTimeNanos - lastFrameNanos) / 1_000_000_000.0f
        val targetFramePeriod = 1.0f / settingsManager.currentConfig.targetFps.toFloat()
        if (rawDt < targetFramePeriod * 0.85f) {
            return
        }

        lastFrameNanos = frameTimeNanos
        val dt = rawDt.coerceIn(0.001f, 0.05f)
        hudTimeSec.floatValue += dt

        fpsAccumTime += rawDt
        fpsFrameCount++
        if (fpsAccumTime >= 0.5f) {
            hudFps.intValue = (fpsFrameCount / fpsAccumTime).toInt()
            hudStreamerStatus.value = worldChunkManager.streamerTelemetry().toDebugLine()
            hudAssetCacheStatus.value = worldChunkManager.assetCacheSummary()
            hudTrainClearance.value = worldChunkManager.trainClearanceDebugLine()
            if (::planarWaterController.isInitialized) {
                hudWaterStatus.value = planarWaterController.diagLine(
                    backendLabel = backendLabel,
                    presetName = settingsManager.activePreset.value.name
                )
            }
            hudBasinStatus.value = FloodedBasinLayout.formatDebugStatus(playerController.worldY.toFloat())
            fpsAccumTime = 0f
            fpsFrameCount = 0
        }

        // 1. Update Session & Movement State (pause locomotion while modal or end overlay is open)
        val inputBlocked = hudShowSettings.value || hudShowSectorMap.value ||
            hudShowTransitSelector.value || sessionManager.phase != SessionPhase.ACTIVE
        val rawMoveLen = hypot(playerController.moveInputX, playerController.moveInputY)
        val allowSprint = sessionManager.update(
            dt = dt,
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ,
            isMoving = !inputBlocked && rawMoveLen > 0.14f,
            wantsSprint = !inputBlocked && wantsSprintInput,
            isTransitMode = worldChunkManager.isTransitMode
        )
        playerController.isSprinting = allowSprint
        val savedMoveX = playerController.moveInputX
        val savedMoveY = playerController.moveInputY
        if (inputBlocked) {
            playerController.moveInputX = 0f
            playerController.moveInputY = 0f
        } else if (playerController.currentFrame != CoordinateFrame.TRAIN) {
            val wadingScale = FloodedBasinLayout.wadingSpeedMultiplier(
                FloodedBasinLayout.waterDepthAt(playerController.worldY.toFloat())
            )
            playerController.moveInputX = savedMoveX * wadingScale
            playerController.moveInputY = savedMoveY * wadingScale
        }

        // Update First-Person Controller & Physics Collision (WORLD or TRAIN frame)
        val prevWorldX = playerController.worldX
        val prevWorldZ = playerController.worldZ
        val stepTriggered = playerController.update(
            dt = dt,
            worldColliders = worldChunkManager.getWorldColliders(),
            trainLocalColliders = worldChunkManager.getTrainLocalColliders(),
            trainPose = worldChunkManager.currentTrainPose,
            canBoardOrExitTrain = worldChunkManager.canBoardOrExitTrain(),
            sampleFloorHeight = ::sampleBasinAwareFloorHeight,
            isAtDoorwayZ = worldChunkManager::isAtDoorwayZ,
            isTransitMode = worldChunkManager.isTransitMode
        )
        if (playerController.currentFrame == CoordinateFrame.WORLD &&
            (worldChunkManager.currentTier == com.example.world.blueprint.RenderTier.T2 ||
                worldChunkManager.currentTier == com.example.world.blueprint.RenderTier.T3) &&
            com.example.world.render.FaultlineCavernBuilder.isInsideCavernBounds(prevWorldX, prevWorldZ, marginM = 20.0)
        ) {
            val (clampedX, clampedZ) = com.example.world.render.FaultlineCavernBuilder.enforceWalkableBounds(
                prevWorldX, prevWorldZ, playerController.worldX, playerController.worldZ, playerController.worldY
            )
            playerController.worldX = clampedX
            playerController.worldZ = clampedZ
        }
        if (!inputBlocked) {
            playerController.moveInputX = savedMoveX
            playerController.moveInputY = savedMoveY
        }
        val playerCoord = ChunkLayoutGenerator.chunkCoordForWorldPos(playerController.worldX, playerController.worldZ)
        val activeRegionId = if (worldChunkManager.isTransitMode || (playerController.worldX <= ChunkLayoutGenerator.STATION_MAX_X && playerController.worldZ in -51.0..76.0)) {
            "CENTRAL_METRO_CORE"
        } else {
            RegionCatalog.regionForChunk(playerCoord.cx, playerCoord.cz).id
        }
        audioEngine.setEnvironmentRegion(activeRegionId, EnvironmentProfileCatalog.defaultBusForRegion(activeRegionId))
        if (stepTriggered) {
            val surface = EnvironmentAudioController.classifyBasinSurface(
                inTrainFrame = playerController.currentFrame == CoordinateFrame.TRAIN,
                inStationConcourse = playerController.worldX in -1.5..42.6 && playerController.worldZ in -36.2..36.2,
                inTrackBed = playerController.worldX in -12.6..-1.5 && playerController.worldZ in -76.0..76.0,
                playerGroundY = playerController.worldY.toFloat()
            )
            audioEngine.playFootstep(playerController.isSprinting, surface)
            if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED && playerController.isSprinting) {
                stalker?.notifySound(
                    StalkerSoundEvent(playerController.worldX, playerController.worldZ, loudnessMeters = 36.0)
                )
            }
        }

        // 2. Update World Chunks, Authoritative Transit Pose & Camera-Relative Transforms
        worldChunkManager.update(dt = dt, controller = playerController)

        // 3. Hostile Entity AI & Threat Feedback (deferred when HOSTILE_ENTITIES_ENABLED == false)
        val activeStalker = if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) stalker else null
        val stalkerTick = if (activeStalker != null) {
            if (!inputBlocked) {
                activeStalker.update(
                    dt = dt,
                    playerWorldX = playerController.worldX,
                    playerWorldZ = playerController.worldZ,
                    playerInTrainFrame = playerController.currentFrame == CoordinateFrame.TRAIN,
                    playerFlashlightOn = hudFlashlightOn.value,
                    playerSprinting = playerController.isSprinting,
                    isTransitMode = worldChunkManager.isTransitMode,
                    lockedDoorStates = worldChunkManager.lockedDoorStates
                )
            } else {
                activeStalker.update(
                    dt = 0f,
                    playerWorldX = playerController.worldX,
                    playerWorldZ = playerController.worldZ,
                    playerInTrainFrame = true,
                    playerFlashlightOn = false,
                    playerSprinting = false,
                    isTransitMode = worldChunkManager.isTransitMode,
                    lockedDoorStates = worldChunkManager.lockedDoorStates
                )
            }
        } else {
            null
        }
        val inactiveThreat = EntityFeatureConfig.INACTIVE_THREAT_STATE
        val effectiveStalkerState = stalkerTick?.currentState ?: inactiveThreat.stalkerState
        val effectiveStalkerProximity = stalkerTick?.proximityIntensity ?: inactiveThreat.anomalyProximity
        val effectiveStalkerDistance = stalkerTick?.distanceToPlayer ?: inactiveThreat.distanceMeters
        lastStalkerBlipVisible = stalkerTick?.radarBlipVisible ?: inactiveThreat.blipVisible
        if (stalkerTick?.emittedScreech == true) {
            audioEngine.playScreechAlert()
            sessionManager.showBanner("HOSTILE CONTACT DETECTED  •  RUN", 2.8f)
        }
        if (stalkerTick?.hitPlayer == true && activeStalker != null) {
            if (sessionManager.applyStalkerHit(38f)) {
                hitFlashAlpha = 0.85f
                audioEngine.playHitStatic()
                playerController.applyHitKnockback(
                    activeStalker.worldX,
                    activeStalker.worldZ,
                    worldChunkManager.getWorldColliders()
                )
                persistCurrentState()
            }
        }
        hitFlashAlpha = if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
            (hitFlashAlpha - dt * 2.1f).coerceAtLeast(0f)
        } else {
            inactiveThreat.hitFlashAlpha
        }
        hudHitFlash.floatValue = hitFlashAlpha

        val combinedThreat = if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
            maxOf(playerController.anomalyProximity, effectiveStalkerProximity)
        } else {
            inactiveThreat.anomalyProximity
        }

        // Periodic autosave every 6 seconds
        saveTimerSec += dt
        if (saveTimerSec >= 6.0f) {
            saveTimerSec = 0f
            persistCurrentState()
        }

        // 4. Apply Camera, Lighting, Optional Stalker Renderer, Audio & Remote Player Pool
        val cavernWeight = com.example.world.render.FaultlineCavernBuilder.cavernAtmosphereWeight(
            worldX = playerController.worldX,
            worldZ = playerController.worldZ,
            worldY = playerController.worldY,
            activeTier = worldChunkManager.currentTier
        )
        val desiredFarM = GraphicsSettingsManager.STANDARD_CAMERA_FAR_M +
            (GraphicsSettingsManager.CAVERN_CAMERA_FAR_M - GraphicsSettingsManager.STANDARD_CAMERA_FAR_M) * cavernWeight.toDouble()
        if (kotlin.math.abs(desiredFarM - activeCameraFarM) > 1.0) {
            activeCameraFarM = desiredFarM
            camera.setProjection(68.0, lastCameraAspect, GraphicsSettingsManager.CAMERA_NEAR_M, activeCameraFarM, Camera.Fov.VERTICAL)
        }
        playerController.applyToFilamentCamera(camera, worldChunkManager.lastAuthoritativeTrainPose)
        lightingRig.update(
            dt, playerController, worldChunkManager, materialFactory, settingsManager,
            trainFixEnabled = hudTrainFix.value.enabled
        )
        if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED && activeStalker != null) {
            stalkerRenderer?.update(
                stalker = activeStalker,
                breakers = sessionManager.breakers,
                localCamX = playerController.worldX,
                localCamY = playerController.worldY,
                localCamZ = playerController.worldZ,
                isTransitMode = worldChunkManager.isTransitMode,
                elapsedTimeSec = hudTimeSec.floatValue
            )
        }
        remotePlayerRenderer.updateRemotePlayers(
            packets = latestRemotePackets,
            localCamX = playerController.worldX,
            localCamY = playerController.worldY,
            localCamZ = playerController.worldZ,
            anomalyProximity = combinedThreat
        )

        audioEngine.anomalyIntensity = combinedThreat
        audioEngine.transitIntensity = worldChunkManager.transitController.audioTransitIntensity
        audioEngine.stalkerIntensity = effectiveStalkerProximity
        audioEngine.isStalkerChasing = EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED && effectiveStalkerState == StalkerState.CHASE

        hudZone.value = worldChunkManager.detectZone(playerController)
        hudTransitActive.value = worldChunkManager.isTransitMode
        val inCar1 = worldChunkManager.isInCar1ConsoleRange(playerController)
        hudInCar1Console.value = inCar1
        hudFrameLabel.value = playerController.currentFrame.name
        hudCarSection.value = playerController.currentTrainSectionLabel()
        hudWorldCoords.value = String.format(
            Locale.US,
            "%.2f, %.2f, %.2f",
            playerController.worldX,
            playerController.worldY,
            playerController.worldZ
        )
        hudLocalCoords.value = String.format(
            Locale.US,
            "%.2f, %.2f, %.2f",
            playerController.trainLocalX,
            playerController.trainLocalY,
            playerController.trainLocalZ
        )
        hudCompletedTransits.intValue = worldChunkManager.progressionState.completedTransits
        val (locDistrict, locArch) = worldChunkManager.getPlayerLocationInfo(playerController)
        hudDistrictLabel.value = locDistrict.hudLabel
        hudArchetypeLabel.value = locArch
        hudAnomalyProximity.floatValue = combinedThreat

        val prompt = sessionManager.findNearestPrompt(
            playerWorldX = playerController.worldX,
            playerWorldZ = playerController.worldZ,
            inCar1Console = inCar1,
            isTransitMode = worldChunkManager.isTransitMode,
            nearbyDoors = worldChunkManager.getLoadedDoors(),
            lockedDoorStates = worldChunkManager.lockedDoorStates
        )
        hudSession.value = sessionManager.snapshot(
            stalkerState = effectiveStalkerState,
            stalkerProximity = effectiveStalkerProximity,
            stalkerDistanceMeters = effectiveStalkerDistance,
            prompt = prompt
        )

        // 5. Render Filament Frame (ULTRA planar reflection pass before main view) & retire aged handles safely
        if (!::uiHelper.isInitialized || !uiHelper.isReadyToRender) return
        val activeSwapChain = swapChain ?: return
        val vp = filamentView.viewport
        if (vp.width <= 0 || vp.height <= 0) return
        if (renderer.beginFrame(activeSwapChain, frameTimeNanos)) {
            planarWaterController.updateAndRenderIfActive(
                renderer = renderer,
                viewportWidth = vp.width,
                viewportHeight = vp.height,
                playerController = playerController,
                worldManager = worldChunkManager,
                materialFactory = materialFactory,
                settingsManager = settingsManager,
                elapsedTimeSec = hudTimeSec.floatValue,
                flashlightOn = hudFlashlightOn.value
            )
            renderer.render(filamentView)
            renderer.endFrame()
            lightingRig.tickDeferredDestroy()
            planarWaterController.tickDeferredDestroy()
            waterDiagFrameCount++
            if (waterDiagFrameCount == 1 || waterDiagFrameCount == 2 || waterDiagFrameCount == 5 || waterDiagFrameCount == 10) {
                val activePresetName = settingsManager.activePreset.value.name
                planarWaterController.performStartupSelfCheck(
                    frameIndex = waterDiagFrameCount,
                    worldManager = worldChunkManager,
                    materialFactory = materialFactory,
                    presetName = activePresetName,
                    backendLabel = backendLabel
                )
                hudWaterStatus.value = planarWaterController.diagLine(backendLabel, activePresetName)
            }
            if (awaitingFirstFrameAfterSwitch) {
                awaitingFirstFrameAfterSwitch = false
                settingsManager.recordBackendSwitchStep(BackendSwitchBreadcrumb.STEP_FIRST_FRAME_OK)
                settingsManager.clearBackendSwitchBreadcrumb()
                Log.i(TAG, "Backend switch verified: first frame rendered on $backendLabel")
            }
        }
    }

    private fun performContextInteraction() {
        val prompt = hudSession.value.prompt ?: return
        when (prompt.type) {
            InteractionType.BREAKER -> {
                val restored = sessionManager.restoreBreaker(prompt.targetId)
                if (restored != null) {
                    audioEngine.playBreakerOnline()
                    if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                        stalker?.notifySound(
                            StalkerSoundEvent(
                                restored.worldX,
                                restored.worldZ,
                                loudnessMeters = 65.0,
                                urgent = true
                            )
                        )
                    }
                    persistCurrentState()
                }
            }
            InteractionType.DOOR -> {
                val nextLocked = worldChunkManager.toggleDoorLocked(prompt.targetId)
                if (nextLocked != null) {
                    audioEngine.playDoorSlide()
                    sessionManager.showBanner(
                        if (nextLocked) "BLAST DOOR SEALED" else "BLAST DOOR OVERRIDDEN",
                        2.0f
                    )
                    if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                        stalker?.notifySound(
                            StalkerSoundEvent(
                                playerController.worldX,
                                playerController.worldZ,
                                loudnessMeters = 44.0
                            )
                        )
                    }
                    persistCurrentState()
                }
            }
            InteractionType.EXTRACT_CONSOLE -> triggerExtractionOrTransit()
            InteractionType.NONE -> Unit
        }
    }

    private fun triggerExtractionOrTransit() {
        if (!worldChunkManager.isInCar1ConsoleRange(playerController)) return
        if (sessionManager.powerReady) {
            sessionManager.onPlayerExtracted()
            persistCurrentState()
        } else {
            sessionManager.onPlayerExtracted() // displays emergency transit banner
            if (worldChunkManager.toggleTransitMode(playerController)) {
                hudTransitActive.value = true
                persistCurrentState()
            }
        }
    }

    private fun handleTransitCommitted(event: TransitCommitEvent) {
        hudSeed.longValue = event.expeditionSeed
        hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
        sessionManager.startNewSector(
            seed = event.expeditionSeed,
            completedTransits = event.completedTransits
        )
        if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
            stalker?.resetForSeed(
                event.expeditionSeed,
                difficulty = event.completedTransits
            )
        }
        saveRepo.saveTransitCommit(
            stationId = event.stationId,
            tierIndex = event.tier.index,
            persistentSeed = event.persistentSeed,
            expeditionSeed = event.expeditionSeed,
            completedTransits = event.completedTransits,
            pose = PlayerPoseSnapshot(
                worldX = playerController.worldX,
                worldY = playerController.worldY,
                worldZ = playerController.worldZ,
                yawRad = playerController.yawRad,
                pitchRad = playerController.pitchRad,
                inTrainFrame = playerController.currentFrame == CoordinateFrame.TRAIN
            )
        )
    }

    private fun sampleBasinAwareFloorHeight(worldX: Double, worldZ: Double): Double {
        if (worldChunkManager.currentTier == com.example.world.blueprint.RenderTier.T2 ||
            worldChunkManager.currentTier == com.example.world.blueprint.RenderTier.T3
        ) {
            com.example.world.render.FaultlineCavernBuilder.sampleWalkableHeight(
                worldX, worldZ, playerController.worldY
            )?.let { return it }
        }
        val baseHeight = worldChunkManager.sampleFloorHeight(worldX, worldZ)
        if (baseHeight != 0.0) return baseHeight
        if (worldChunkManager.isTransitMode ||
            (worldX <= ChunkLayoutGenerator.STATION_MAX_X && worldZ in -51.0..76.0)
        ) {
            return 0.0
        }
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        val layout = worldChunkManager.streamer.chunkLayouts[coord] ?: return 0.0
        if (!FloodedBasinLayout.isChunkFlooded(coord.cx, coord.cz, layout.district)) return 0.0
        val cached = basinAnchorCache[coord]
        val anchors = if (cached != null && cached.first === layout) {
            cached.second
        } else {
            if (basinAnchorCache.size > 64) basinAnchorCache.clear()
            FloodedBasinLayout.collectBoundaryStairAnchors(layout).also {
                basinAnchorCache[coord] = layout to it
            }
        }
        return FloodedBasinLayout.sampleGroundHeightForAnchors(
            worldX = worldX,
            worldZ = worldZ,
            chunkFlooded = true,
            anchors = anchors
        ).toDouble()
    }

    private fun presetToStreamingQuality(preset: QualityPreset): StreamingQuality = when (preset) {
        QualityPreset.LOW -> StreamingQuality.LOW
        QualityPreset.MEDIUM -> StreamingQuality.MEDIUM
        QualityPreset.HIGH, QualityPreset.ULTRA -> StreamingQuality.HIGH
    }

    private fun persistCurrentState() {
        if (!::saveRepo.isInitialized || !::worldChunkManager.isInitialized || !::sessionManager.isInitialized) {
            return
        }
        saveRepo.save(
            SavedExpeditionState(
                worldSeed = worldChunkManager.persistentWorldSeed,
                completedTransits = worldChunkManager.progressionState.completedTransits,
                bestSector = sessionManager.bestSector,
                totalBreakersRestored = sessionManager.totalRestoredCareer,
                totalExtractions = sessionManager.totalExtractions,
                totalDeaths = sessionManager.totalDeaths,
                discoveredChunks = sessionManager.discoveredChunks.toSet(),
                restoredBreakerIds = sessionManager.getRestoredBreakerIds(),
                lockedDoorStates = worldChunkManager.lockedDoorStates.toMap()
            )
        )
    }

    companion object {
        private const val TAG = "ProjectUnknown"
        private const val BACKEND_SURFACE_RELEASE_DELAY_MS = 64L
        private val nextEngineGeneration = java.util.concurrent.atomic.AtomicLong(1L)
    }
}

@Composable
private fun GameHudOverlay(
    fps: Int,
    zone: WorldZone,
    worldSeed: Long,
    flashlightOn: Boolean,
    sprintLocked: Boolean,
    transitActive: Boolean,
    inCar1Console: Boolean,
    anomalyProximity: Float,
    hitFlashAlpha: Float,
    elapsedTime: Float,
    joystickInput: Offset,
    joystickOrigin: Offset?,
    showSettings: Boolean,
    showSectorMap: Boolean,
    showDebugCoords: Boolean,
    debugExpanded: Boolean,
    modularPreview: com.example.world.render.TestModularDebugSnapshot,
    metroLining: com.example.world.render.MetroLiningDebugSnapshot,
    trainFix: com.example.world.render.TrainExteriorFixSnapshot,
    trainGlassMode: com.example.world.render.TrainGlassMode,
    frameLabel: String,
    carSection: String,
    worldCoords: String,
    localCoords: String,
    completedTransits: Int,
    topologyStatus: String,
    blueprintFingerprint: String,
    streamerStatus: String,
    assetCacheStatus: String,
    trainClearanceStatus: String,
    districtLabel: String,
    archetypeLabel: String,
    session: SessionHudSnapshot,
    stalkerBlipVisible: Boolean,
    activePreset: com.example.graphics.QualityPreset,
    backendPref: RendererBackendPref,
    backendLabel: String,
    ultraWaterMode: UltraWaterMode,
    waterStatus: String,
    basinStatus: String,
    previousAbortBreadcrumb: String?,
    switchingBackend: Boolean,
    lastError: String?,
    onDismissError: () -> Unit,
    onJoystickMove: (Offset, Offset?) -> Unit,
    onLookDelta: (Float, Float) -> Unit,
    onToggleFlashlight: () -> Unit,
    onToggleSprint: () -> Unit,
    onTriggerTransit: () -> Unit,
    onInteract: () -> Unit,
    onTriggerAnomaly: () -> Unit,
    onToggleDebugCoords: () -> Unit,
    onToggleDebugExpanded: () -> Unit,
    onToggleModularPreview: () -> Unit,
    onSelectModularScale: (Float) -> Unit,
    onToggleMetroLining: () -> Unit,
    onToggleTrainFix: () -> Unit,
    onCycleTrainGlassMode: () -> Unit,
    onToggleUltraWater: () -> Unit,
    onDebugJumpFaultline: () -> Unit = {},
    onDebugReturnCentral: () -> Unit = {},
    onToggleSectorMap: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    onSelectPreset: (com.example.graphics.QualityPreset) -> Unit,
    onSelectBackend: (RendererBackendPref) -> Unit,
    onOutcomePrimary: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Dual-touch split control surface (left = virtual thumbstick, right = smooth look)
        if (!showSettings && !showSectorMap && session.phase == SessionPhase.ACTIVE) {
            Row(modifier = Modifier.fillMaxSize()) {
                // Left Thumb Virtual Joystick Zone
                Box(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                var activeId: Long? = null
                                var origin = Offset.Zero
                                val maxRadiusPx = 130f

                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val changes = event.changes
                                    if (activeId == null) {
                                        val down = changes.firstOrNull { it.pressed && !it.isConsumed }
                                        if (down != null) {
                                            activeId = down.id.value
                                            origin = down.position
                                            onJoystickMove(Offset.Zero, origin)
                                        }
                                    } else {
                                        val tracked = changes.firstOrNull { it.id.value == activeId }
                                        if (tracked == null || tracked.changedToUpIgnoreConsumed()) {
                                            onJoystickMove(Offset.Zero, null)
                                            break
                                        }
                                        val delta = tracked.position - origin
                                        val dist = hypot(delta.x, delta.y)
                                        val clamped = if (dist > maxRadiusPx) {
                                            delta * (maxRadiusPx / dist)
                                        } else {
                                            delta
                                        }
                                        onJoystickMove(
                                            Offset(clamped.x / maxRadiusPx, clamped.y / maxRadiusPx),
                                            origin
                                        )
                                        tracked.consume()
                                    }
                                }
                            }
                        }
                )

                // Right Thumb Smooth Look Zone
                Box(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                var activeId: Long? = null
                                var lastPos = Offset.Zero
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val changes = event.changes
                                    if (activeId == null) {
                                        val down = changes.firstOrNull { it.pressed && !it.isConsumed }
                                        if (down != null) {
                                            activeId = down.id.value
                                            lastPos = down.position
                                        }
                                    } else {
                                        val tracked = changes.firstOrNull { it.id.value == activeId }
                                        if (tracked == null || tracked.changedToUpIgnoreConsumed()) {
                                            break
                                        }
                                        val delta = tracked.position - lastPos
                                        lastPos = tracked.position
                                        onLookDelta(delta.x, delta.y)
                                        tracked.consume()
                                    }
                                }
                            }
                        }
                )
            }
        }

        // Clean normal FPP overlay: damage hit flash, minimal center dot & thumbstick feedback only
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (hitFlashAlpha > 0.02f) {
                drawRect(
                    color = Color(0xFFD9383A).copy(alpha = (hitFlashAlpha * 0.38f).coerceIn(0f, 0.45f))
                )
            }

            // Center minimal reticle
            drawCircle(
                color = Color.White.copy(alpha = 0.45f),
                radius = 3f,
                center = Offset(size.width * 0.5f, size.height * 0.5f)
            )

            // Floating virtual thumbstick indicator when active
            joystickOrigin?.let { origin ->
                val ringRadius = 64f
                drawCircle(
                    color = Color.White.copy(alpha = 0.18f),
                    radius = ringRadius,
                    center = origin
                )
                drawCircle(
                    color = Color(0xFFE59838).copy(alpha = 0.72f),
                    radius = 24f,
                    center = Offset(
                        origin.x + joystickInput.x * ringRadius,
                        origin.y + joystickInput.y * ringRadius
                    )
                )
            }
        }

        // Minimalist safe-area HUD: slim HP bar top-left, small icon-only controls elsewhere
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Top-Left: Minimal HP Bar (+ subtle bolt progress dot & optional debug readout when toggled ON)
            Column(
                modifier = Modifier.align(Alignment.TopStart),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val hpFraction = (session.integrity / 100f).coerceIn(0f, 1f)
                val hpColor = when {
                    session.integrity <= 38f -> Color(0xFFD9383A)
                    session.integrity <= 70f -> Color(0xFFFFB240)
                    else -> Color(0xFF4BE38E)
                }
                Row(
                    modifier = Modifier
                        .background(Color(0x6607090C), RoundedCornerShape(999.dp))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                        .testTag("hp_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(110.dp)
                            .height(6.dp)
                            .background(Color(0x551A2229), RoundedCornerShape(999.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(hpFraction)
                                .fillMaxHeight()
                                .background(hpColor, RoundedCornerShape(999.dp))
                        )
                    }

                    val objColor = if (session.powerReady) Color(0xFF4BE38E) else Color(0xFFFFB240)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.testTag("objective_banner")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = "Power",
                            tint = objColor,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "${session.breakersRestored}/${session.breakersTotal}",
                            color = objColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED &&
                        (session.stalkerState == StalkerState.CHASE || session.stalkerState == StalkerState.INVESTIGATE || session.stalkerState == StalkerState.SEARCH)
                    ) {
                        val dotColor = if (session.stalkerState == StalkerState.CHASE) Color(0xFFFF3848) else Color(0xFFFFB240)
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(dotColor, CircleShape)
                        )
                    }
                }

                if (showDebugCoords) {
                    Column(
                        modifier = Modifier
                            .background(Color(0x990A0D10), RoundedCornerShape(6.dp))
                            .border(1.dp, Color(0xFF27313A), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("debug_coords_readout"),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val sectionTag = if (frameLabel == "TRAIN") carSection else "EXT"
                        Text(
                            text = "$fps FPS [$backendLabel]  |  $frameLabel [$sectionTag] #$completedTransits",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (debugExpanded) {
                            Text(
                                text = "W ($worldCoords)" + if (frameLabel == "TRAIN") "  L ($localCoords)" else "",
                                fontSize = 10.sp,
                                color = Color(0xFFD6DEE2)
                            )
                            Text(
                                text = "$districtLabel | $archetypeLabel",
                                fontSize = 10.sp,
                                color = Color(0xFF9AC5DB)
                            )
                            Text(
                                text = topologyStatus,
                                fontSize = 10.sp,
                                color = if (topologyStatus.startsWith("EDGE OK")) Color(0xFF7BE0AD) else Color(0xFFFF6B6B)
                            )
                            Text(
                                text = "BP $blueprintFingerprint | $assetCacheStatus",
                                fontSize = 10.sp,
                                color = Color(0xFFCBD5E1)
                            )
                            Text(
                                text = "$streamerStatus | $trainClearanceStatus",
                                fontSize = 10.sp,
                                color = Color(0xFFCBD5E1)
                            )
                            lastError?.let { err ->
                                Text(
                                    text = "ERR: $err",
                                    fontSize = 9.sp,
                                    color = Color(0xFFFF6B6B)
                                )
                            }
                            Text(
                                text = waterStatus,
                                fontSize = 9.sp,
                                color = when {
                                    waterStatus.contains("fail:") || waterStatus.contains("FALLBACK") -> Color(0xFFFFB240)
                                    waterStatus.contains("SLABS=0/0") || waterStatus.contains("OFF(n=0)") -> Color(0xFF94A3B8)
                                    else -> Color(0xFF7BE0AD)
                                },
                                modifier = Modifier.testTag("water_debug_status")
                            )
                            Text(
                                text = EntityFeatureConfig.debugStatusLine(),
                                fontSize = 9.sp,
                                color = if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) Color(0xFFFFB240) else Color(0xFF94A3B8),
                                modifier = Modifier.testTag("entity_debug_status")
                            )
                            Text(
                                text = basinStatus,
                                fontSize = 9.sp,
                                color = if (basinStatus.contains("depth=0.00m")) Color(0xFFCBD5E1) else Color(0xFF7BE0AD),
                                modifier = Modifier.testTag("basin_debug_status")
                            )
                            previousAbortBreadcrumb?.let { bc ->
                                Text(
                                    text = bc,
                                    fontSize = 9.sp,
                                    color = Color(0xFFFFB240)
                                )
                            }
                        }
                        val modColor = when (modularPreview.status) {
                            "OK" -> Color(0xFF7BE0AD)
                            "FAILED" -> Color(0xFFFF6B6B)
                            else -> Color(0xFFCBD5E1)
                        }
                        val diskMb = String.format(Locale.US, "%.2f", modularPreview.diskBytes / 1_048_576.0)
                        val gpuMb = String.format(Locale.US, "%.0f", modularPreview.estimatedGpuMipsBytes / 1_048_576.0)
                        val stepStr = String.format(Locale.US, "%.2f", modularPreview.tileStepZ)
                        val modLine = if (modularPreview.status == "FAILED") {
                            "MOD FAILED: ${modularPreview.error ?: "error"}"
                        } else {
                            "MOD ${modularPreview.status} | ${modularPreview.loadTimeMs}ms | ${diskMb}MB/${gpuMb}MB GPU est. | ${modularPreview.tiledTriangles}t (${modularPreview.uniqueTriangles}x3) | Z=${stepStr}m"
                        }
                        Text(
                            text = modLine,
                            fontSize = 9.sp,
                            color = modColor,
                            modifier = Modifier.testTag("modular_preview_stats")
                        )
                        val liningColor = when {
                            metroLining.status == "FAILED" -> Color(0xFFFF6B6B)
                            metroLining.enabled && metroLining.status == "OK" -> Color(0xFF7BE0AD)
                            else -> Color(0xFFCBD5E1)
                        }
                        val liningGpuMb = String.format(Locale.US, "%.1f", metroLining.estimatedGpuMipsBytes / 1_048_576.0)
                        val liningText = if (metroLining.status == "FAILED") {
                            "LINING FAILED (OFF): ${metroLining.error ?: "error"}"
                        } else {
                            "LINING ${if (metroLining.enabled) "ON" else "OFF"} | ${metroLining.status} ${metroLining.drawCalls}dc | ${metroLining.totalTriangles}t (F=${metroLining.floorTriangles}/W=${metroLining.wallTriangles}) | mips=${metroLining.mipsOkCount}/${metroLining.mipsTotalCount} | ${liningGpuMb}MB est."
                        }
                        Text(
                            text = liningText,
                            fontSize = 9.sp,
                            color = liningColor,
                            modifier = Modifier.testTag("metro_lining_stats")
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.OutlinedButton(
                                onClick = onToggleDebugExpanded,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("debug_expand_toggle_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (debugExpanded) MaterialTheme.colorScheme.primary else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = if (debugExpanded) "FULL" else "MIN",
                                    fontSize = 9.sp,
                                    color = if (debugExpanded) MaterialTheme.colorScheme.primary else Color(0xFFD6DEE2)
                                )
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onToggleModularPreview,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("modular_preview_toggle_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (modularPreview.visible) Color(0xFF7BE0AD) else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = if (modularPreview.visible) "MOD ON" else "MOD OFF",
                                    fontSize = 9.sp,
                                    color = if (modularPreview.visible) Color(0xFF7BE0AD) else Color(0xFFD6DEE2)
                                )
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onToggleMetroLining,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("metro_lining_toggle_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (metroLining.enabled && metroLining.status == "OK") Color(0xFF7BE0AD) else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = if (metroLining.enabled && metroLining.status == "OK") "MOD LINING ON" else "MOD LINING OFF",
                                    fontSize = 9.sp,
                                    color = if (metroLining.enabled && metroLining.status == "OK") Color(0xFF7BE0AD) else Color(0xFFD6DEE2)
                                )
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onToggleTrainFix,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("train_fix_toggle_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (trainFix.enabled) Color(0xFF7BE0AD) else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = if (trainFix.enabled) "TRAIN FIX ON" else "TRAIN FIX OFF",
                                    fontSize = 9.sp,
                                    color = if (trainFix.enabled) Color(0xFF7BE0AD) else Color(0xFFD6DEE2)
                                )
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onCycleTrainGlassMode,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("train_glass_mode_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (trainGlassMode == com.example.world.render.TrainGlassMode.CLEAR) Color(0xFF7BE0AD) else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = "GLASS: ${trainGlassMode.name}",
                                    fontSize = 9.sp,
                                    color = if (trainGlassMode == com.example.world.render.TrainGlassMode.CLEAR) Color(0xFF7BE0AD) else Color(0xFFD6DEE2)
                                )
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onToggleUltraWater,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(48.dp).testTag("ultra_water_mode_button"),
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (activePreset == QualityPreset.ULTRA && ultraWaterMode == UltraWaterMode.PLANAR) Color(0xFF7BE0AD) else Color(0xFF475569)
                                )
                            ) {
                                Text(
                                    text = "WATER: ${ultraWaterMode.label}",
                                    fontSize = 9.sp,
                                    color = if (activePreset == QualityPreset.ULTRA && ultraWaterMode == UltraWaterMode.PLANAR) Color(0xFF7BE0AD) else Color(0xFFD6DEE2)
                                )
                            }
                            if (BuildConfig.DEBUG) {
                                androidx.compose.material3.OutlinedButton(
                                    onClick = onDebugJumpFaultline,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(48.dp).testTag("debug_jump_fault_t2_button"),
                                    shape = RoundedCornerShape(4.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFBBF24))
                                ) {
                                    Text(
                                        text = "JUMP: FAULT T2",
                                        fontSize = 9.sp,
                                        color = Color(0xFFFBBF24)
                                    )
                                }
                                androidx.compose.material3.OutlinedButton(
                                    onClick = onDebugReturnCentral,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(48.dp).testTag("debug_return_central_button"),
                                    shape = RoundedCornerShape(4.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF94A3B8))
                                ) {
                                    Text(
                                        text = "RETURN: CENTRAL",
                                        fontSize = 9.sp,
                                        color = Color(0xFFD6DEE2)
                                    )
                                }
                            }
                            if (modularPreview.visible) {
                                for (sc in com.example.world.render.TestModularLayout.SUPPORTED_SCALES) {
                                    val lbl = com.example.world.render.TestModularLayout.formatScaleLabel(sc)
                                    val active = kotlin.math.abs(modularPreview.activeScale - sc) < 0.001f
                                    androidx.compose.material3.OutlinedButton(
                                        onClick = { onSelectModularScale(sc) },
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(48.dp).testTag("modular_scale_${lbl}_button"),
                                        shape = RoundedCornerShape(4.dp),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (active) MaterialTheme.colorScheme.primary else Color(0xFF475569)
                                        )
                                    ) {
                                        Text(
                                            text = "${lbl}x",
                                            fontSize = 9.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            color = if (active) MaterialTheme.colorScheme.primary else Color(0xFFD6DEE2)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Transient short status toast (only when active, positioned below top bar)
            if (switchingBackend) {
                Text(
                    text = "SWITCHING BACKEND…",
                    color = Color(0xFFFFD166),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 18.dp)
                        .background(Color(0xCC0A0D10), RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            lastError?.let { err ->
                Text(
                    text = "⚠ $err (tap to dismiss)",
                    color = Color(0xFFFF8A8A),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 74.dp)
                        .background(Color(0xCC1E0A0C), RoundedCornerShape(999.dp))
                        .border(1.dp, Color(0xAAFF6B6B), RoundedCornerShape(999.dp))
                        .clickable { onDismissError() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            session.statusBanner?.let { banner ->
                Text(
                    text = banner,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 48.dp)
                        .background(Color(0x990A0D10), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            // Top-Right: Compact Icon-Only Row (48.dp touch targets, small 18.dp icons)
            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (zone == WorldZone.TRAIN_HQ || zone == WorldZone.METRO_STATION || transitActive) {
                    HudIconButton(
                        icon = Icons.Default.Train,
                        contentDescription = stringResource(R.string.hud_transit),
                        active = transitActive || inCar1Console,
                        enabled = inCar1Console && !transitActive,
                        accentColor = if (session.powerReady) Color(0xFF4BE38E) else MaterialTheme.colorScheme.primary,
                        testTag = "transit_button",
                        onClick = onTriggerTransit
                    )
                }

                HudIconButton(
                    icon = Icons.Default.Map,
                    contentDescription = stringResource(R.string.hud_map),
                    active = showSectorMap,
                    accentColor = Color(0xFF83B9D1),
                    testTag = "sector_map_button",
                    onClick = onToggleSectorMap
                )

                if (EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED) {
                    HudIconButton(
                        icon = Icons.Default.WarningAmber,
                        contentDescription = stringResource(R.string.hud_anomaly),
                        active = anomalyProximity > 0.35f,
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        testTag = "anomaly_pulse_button",
                        onClick = onTriggerAnomaly
                    )
                }

                HudIconButton(
                    icon = Icons.Default.Tune,
                    contentDescription = stringResource(R.string.hud_settings),
                    active = showSettings,
                    accentColor = MaterialTheme.colorScheme.primary,
                    testTag = "open_settings_button",
                    onClick = onOpenSettings
                )
            }

            // Bottom-Left: Minimal Debug Coords Icon Only
            HudIconButton(
                icon = Icons.Default.MyLocation,
                contentDescription = stringResource(R.string.hud_debug_coords),
                active = showDebugCoords,
                accentColor = MaterialTheme.colorScheme.secondary,
                testTag = "debug_coords_toggle_button",
                modifier = Modifier.align(Alignment.BottomStart),
                onClick = onToggleDebugCoords
            )

            // Bottom-Right: Minimal Icon-Only Controls (Interact when near + Sprint + Flashlight)
            Row(
                modifier = Modifier.align(Alignment.BottomEnd),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                session.prompt?.let { prompt ->
                    val promptAccent = when (prompt.type) {
                        InteractionType.BREAKER -> Color(0xFFFFB240)
                        InteractionType.DOOR -> Color(0xFF83B9D1)
                        InteractionType.EXTRACT_CONSOLE -> if (session.powerReady) Color(0xFF4BE38E) else MaterialTheme.colorScheme.primary
                        InteractionType.NONE -> MaterialTheme.colorScheme.primary
                    }
                    HudIconButton(
                        icon = Icons.Default.TouchApp,
                        contentDescription = prompt.label,
                        active = true,
                        accentColor = promptAccent,
                        testTag = "context_interact_button",
                        onClick = onInteract
                    )
                }

                HudIconButton(
                    icon = Icons.AutoMirrored.Filled.DirectionsRun,
                    contentDescription = stringResource(R.string.hud_sprint),
                    active = sprintLocked,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    testTag = "sprint_toggle_button",
                    onClick = onToggleSprint
                )

                HudIconButton(
                    icon = if (flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                    contentDescription = stringResource(R.string.hud_flashlight),
                    active = flashlightOn,
                    accentColor = MaterialTheme.colorScheme.primary,
                    testTag = "flashlight_toggle_button",
                    onClick = onToggleFlashlight
                )
            }
        }

        if (showSettings) {
            GraphicsSettingsModal(
                activePreset = activePreset,
                backendPref = backendPref,
                fps = fps,
                backendLabel = backendLabel,
                onSelectPreset = onSelectPreset,
                onSelectBackend = onSelectBackend,
                onDismiss = onCloseSettings
            )
        }

        if (session.phase != SessionPhase.ACTIVE) {
            OutcomeOverlay(
                phase = session.phase,
                sectorNumber = session.sectorNumber,
                bestSector = session.bestSector,
                breakersRestored = session.breakersRestored,
                breakersTotal = session.breakersTotal,
                elapsedSeconds = session.elapsedSeconds,
                totalDeaths = session.totalDeaths,
                totalExtractions = session.totalExtractions,
                onPrimaryAction = onOutcomePrimary
            )
        }
    }
}

@Composable
private fun HudIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    accentColor: Color,
    testTag: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> Color(0x4007090C)
        active -> accentColor.copy(alpha = 0.24f)
        else -> Color(0x6607090C)
    }
    val border = when {
        !enabled -> Color(0x22FFFFFF)
        active -> accentColor.copy(alpha = 0.85f)
        else -> Color(0x38FFFFFF)
    }
    val fg = when {
        !enabled -> Color(0x66D6DEE2)
        active -> accentColor
        else -> Color(0xE6D6DEE2)
    }

    // Keep full 48.dp x 48.dp interactive touch target while rendering a compact 34.dp circular icon chip inside
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .testTag(testTag)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .background(bg, CircleShape)
                .border(1.dp, border, CircleShape)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
