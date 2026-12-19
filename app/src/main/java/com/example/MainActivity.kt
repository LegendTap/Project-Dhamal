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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.AudioEngine
import com.example.game.ActiveInteractionPrompt
import com.example.game.GameSessionManager
import com.example.game.InteractionType
import com.example.game.OutcomeOverlay
import com.example.game.SaveGameRepository
import com.example.game.SavedExpeditionState
import com.example.game.SectorMapModal
import com.example.game.SessionHudSnapshot
import com.example.game.SessionPhase
import com.example.game.StalkerEntity
import com.example.game.StalkerRenderer
import com.example.game.StalkerSoundEvent
import com.example.game.StalkerState
import com.example.graphics.GraphicsSettingsManager
import com.example.graphics.GraphicsSettingsModal
import com.example.graphics.LightingRig
import com.example.graphics.MaterialFactory
import com.example.graphics.RendererBackendPref
import com.example.net.CoordinateFrame
import com.example.net.OfflineMultiplayerHook
import com.example.net.PlayerTransformPacket
import com.example.net.RemotePlayerRenderer
import com.example.player.FirstPersonController
import com.example.ui.theme.ProjectUnknownTheme
import com.example.world.WorldChunkManager
import com.example.world.WorldZone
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

    private lateinit var surfaceView: SurfaceView
    private lateinit var choreographer: Choreographer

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
    private lateinit var playerController: FirstPersonController
    private lateinit var audioEngine: AudioEngine
    private lateinit var saveRepo: SaveGameRepository
    private lateinit var sessionManager: GameSessionManager
    private lateinit var stalker: StalkerEntity
    private lateinit var stalkerRenderer: StalkerRenderer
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
    private val hudShowDebugCoords = mutableStateOf(true)
    private val hudFrameLabel = mutableStateOf("WORLD")
    private val hudCarSection = mutableStateOf("--")
    private val hudWorldCoords = mutableStateOf("1.20, 0.00, 3.90")
    private val hudLocalCoords = mutableStateOf("0.00, 0.00, 0.00")
    private val hudCompletedTransits = mutableIntStateOf(0)
    private val hudTopologyStatus = mutableStateOf("EDGE ...")
    private val hudDistrictLabel = mutableStateOf("ABANDONED METRO")
    private val hudArchetypeLabel = mutableStateOf("STATION CONCOURSE")
    private val hudSession = mutableStateOf(SessionHudSnapshot())
    private val hudJoystickInput = mutableStateOf(Offset.Zero)
    private val hudJoystickOrigin = mutableStateOf<Offset?>(null)
    private val hudTimeSec = mutableFloatStateOf(0f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureImmersiveFullscreen()

        Filament.init()
        Utils.init()
        settingsManager = GraphicsSettingsManager(this)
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
        stalker = StalkerEntity(bootSeed).apply {
            resetForSeed(bootSeed, difficulty = bootTransits)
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
        bootDoorStates: Map<String, Boolean>
    ) {
        val wantVulkan = settingsManager.backendPref.value == RendererBackendPref.AUTO_VULKAN &&
            isVulkanSupportedDevice()
        engine = if (wantVulkan) {
            runCatching {
                Engine.create(Engine.Backend.VULKAN).also {
                    backendLabel = "VULKAN"
                    Log.i(TAG, "Initialized Filament Engine with VULKAN backend")
                }
            }.getOrElse { vulkanErr ->
                Log.w(TAG, "Vulkan unavailable (${vulkanErr.message}); falling back to OpenGL ES 3.2")
                backendLabel = "OPENGL ES 3.2"
                Engine.create(Engine.Backend.OPENGL)
            }
        } else {
            backendLabel = "OPENGL ES 3.2"
            Log.i(TAG, "Initialized Filament Engine with OPENGL ES 3.2 backend")
            Engine.create(Engine.Backend.OPENGL)
        }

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
        camera.setExposure(16.0f, 1.0f / 125.0f, 100.0f)

        materialFactory = MaterialFactory(engine)
        worldChunkManager = WorldChunkManager(
            engine = engine,
            scene = scene,
            materials = materialFactory,
            assetManager = assets,
            initialSeed = bootSeed,
            initialCompletedTransits = bootTransits,
            initialDoorStates = bootDoorStates
        )
        lightingRig = LightingRig(engine, scene, filamentView)
        stalkerRenderer = StalkerRenderer(engine, scene, materialFactory)
        remotePlayerRenderer = RemotePlayerRenderer(engine, scene, materialFactory)

        hudSeed.longValue = worldChunkManager.worldSeed
        hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
        settingsManager.applyToFilamentView(
            view = filamentView,
            engine = engine,
            flashlightEntity = lightingRig.flashlightEntity
        )

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    if (isEngineDestroyed) return
                    swapChain?.let { engine.destroySwapChain(it) }
                    swapChain = engine.createSwapChain(surface)
                }

                override fun onDetachedFromSurface() {
                    if (isEngineDestroyed) return
                    swapChain?.let {
                        engine.destroySwapChain(it)
                        swapChain = null
                    }
                    engine.flushAndWait()
                }

                override fun onResized(width: Int, height: Int) {
                    if (isEngineDestroyed) return
                    filamentView.viewport = Viewport(0, 0, width, height)
                    val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
                    camera.setProjection(68.0, aspect, 0.08, 200.0, Camera.Fov.VERTICAL)
                }
            }
        }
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
                    BackHandler(enabled = showMap || hudShowSettings.value) {
                        if (showMap) hudShowSectorMap.value = false
                        else if (hudShowSettings.value) hudShowSettings.value = false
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
                        frameLabel = hudFrameLabel.value,
                        carSection = hudCarSection.value,
                        worldCoords = hudWorldCoords.value,
                        localCoords = hudLocalCoords.value,
                        completedTransits = hudCompletedTransits.intValue,
                        topologyStatus = hudTopologyStatus.value,
                        districtLabel = hudDistrictLabel.value,
                        archetypeLabel = hudArchetypeLabel.value,
                        session = hudSession.value,
                        stalkerBlipVisible = lastStalkerBlipVisible,
                        activePreset = activePreset,
                        backendPref = backendPref,
                        backendLabel = backendLabel,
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
                            triggerExtractionOrTransit()
                        },
                        onInteract = {
                            performContextInteraction()
                        },
                        onTriggerAnomaly = {
                            playerController.triggerAnomalyPulse()
                        },
                        onToggleDebugCoords = {
                            hudShowDebugCoords.value = !hudShowDebugCoords.value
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
                            settingsManager.applyToFilamentView(
                                view = filamentView,
                                engine = engine,
                                flashlightEntity = lightingRig.flashlightEntity,
                                anomalyBloomBoost = playerController.anomalyProximity * 0.22f,
                                anomalyFogBoost = playerController.anomalyProximity * 0.04f
                            )
                        },
                        onSelectBackend = { pref ->
                            if (settingsManager.setBackendPref(pref)) {
                                hudShowSettings.value = false
                                recreate()
                            }
                        },
                        onOutcomePrimary = {
                            if (hudSession.value.phase == SessionPhase.SECTOR_CLEARED) {
                                // Trigger actual transit loop into the next sector
                                worldChunkManager.toggleTransitMode(playerController)
                                hudTransitActive.value = true
                                sessionManager.startNewSector(
                                    seed = worldChunkManager.worldSeed,
                                    completedTransits = worldChunkManager.progressionState.completedTransits + 1
                                )
                                persistCurrentState()
                            } else {
                                // Redeploy back to Central Metro Train HQ sanctuary
                                playerController.respawnAtStation()
                                sessionManager.onRedeployAfterDeath(worldChunkManager.worldSeed)
                                stalker.resetForSeed(
                                    worldChunkManager.worldSeed,
                                    worldChunkManager.progressionState.completedTransits
                                )
                                persistCurrentState()
                            }
                        }
                    )

                    if (showMap) {
                        SectorMapModal(
                            worldSeed = worldChunkManager.worldSeed,
                            sectorNumber = sessionManager.sectorNumber,
                            bestSector = sessionManager.bestSector,
                            totalRestoredCareer = sessionManager.totalRestoredCareer,
                            totalExtractions = sessionManager.totalExtractions,
                            totalDeaths = sessionManager.totalDeaths,
                            playerWorldX = playerController.worldX,
                            playerWorldZ = playerController.worldZ,
                            playerYawRad = playerController.yawRad,
                            breakers = sessionManager.breakers.toList(),
                            discoveredChunks = sessionManager.discoveredChunks.toSet(),
                            loadedDoors = worldChunkManager.getLoadedDoors(),
                            lockedDoorStates = worldChunkManager.lockedDoorStates.toMap(),
                            stalkerWorldX = stalker.worldX,
                            stalkerWorldZ = stalker.worldZ,
                            stalkerBlipVisible = lastStalkerBlipVisible,
                            stalkerState = stalker.state,
                            elapsedTime = hudTimeSec.floatValue,
                            getDistrictAtChunk = worldChunkManager::getDistrictAtChunk,
                            onResetExpedition = {
                                val freshSeed = (System.nanoTime() xor 0x554E4B4EL)
                                saveRepo.clear()
                                playerController.respawnAtStation()
                                worldChunkManager.resetExpedition(freshSeed)
                                sessionManager.startNewSector(freshSeed, completedTransits = 0, preservedBestSector = 1)
                                stalker.resetForSeed(freshSeed, difficulty = 0)
                                hudSeed.longValue = freshSeed
                                hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
                                hudShowSectorMap.value = false
                                persistCurrentState()
                            },
                            onDismiss = { hudShowSectorMap.value = false }
                        )
                    }
                }
            }
        }

        val root = FrameLayout(this).apply {
            addView(surfaceView)
            addView(composeOverlay)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        configureImmersiveFullscreen()
        lastFrameNanos = 0L
        audioEngine.start()
        choreographer.postFrameCallback(this)
    }

    override fun onPause() {
        super.onPause()
        persistCurrentState()
        choreographer.removeFrameCallback(this)
        audioEngine.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        persistCurrentState()
        choreographer.removeFrameCallback(this)
        audioEngine.stop()
        multiplayerHook.disconnect()

        uiHelper.detach()
        isEngineDestroyed = true
        stalkerRenderer.destroy()
        remotePlayerRenderer.destroy()
        worldChunkManager.destroy()
        lightingRig.destroy()
        materialFactory.destroy()

        swapChain?.let {
            engine.destroySwapChain(it)
            swapChain = null
        }
        engine.destroyRenderer(renderer)
        engine.destroyView(filamentView)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (isEngineDestroyed) return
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
            fpsAccumTime = 0f
            fpsFrameCount = 0
        }

        // 1. Update Session Stamina & Movement State (pause locomotion while modal or end overlay is open)
        val inputBlocked = hudShowSettings.value || hudShowSectorMap.value ||
            sessionManager.phase != SessionPhase.ACTIVE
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
        if (inputBlocked) {
            playerController.moveInputX = 0f
            playerController.moveInputY = 0f
        }

        // Update First-Person Controller & Physics Collision (WORLD or TRAIN frame)
        val stepTriggered = playerController.update(
            dt = dt,
            worldColliders = worldChunkManager.getWorldColliders(),
            trainLocalColliders = worldChunkManager.getTrainLocalColliders(),
            trainPose = worldChunkManager.currentTrainPose,
            canBoardOrExitTrain = worldChunkManager.canBoardOrExitTrain(),
            sampleFloorHeight = worldChunkManager::sampleFloorHeight,
            isAtDoorwayZ = worldChunkManager::isAtDoorwayZ,
            isTransitMode = worldChunkManager.isTransitMode
        )
        if (stepTriggered) {
            audioEngine.playFootstep(playerController.isSprinting)
            if (playerController.isSprinting) {
                stalker.notifySound(
                    StalkerSoundEvent(playerController.worldX, playerController.worldZ, loudnessMeters = 36.0)
                )
            }
        }

        // 2. Update World Chunks & Camera-Relative Double->Float Transforms
        val seedSwapped = worldChunkManager.update(
            dt = dt,
            playerWorldX = playerController.worldX,
            playerWorldY = playerController.worldY,
            playerWorldZ = playerController.worldZ
        )
        if (seedSwapped) {
            hudSeed.longValue = worldChunkManager.worldSeed
            hudTopologyStatus.value = worldChunkManager.topologyAuditReport.toHudLine()
            sessionManager.startNewSector(
                seed = worldChunkManager.worldSeed,
                completedTransits = worldChunkManager.progressionState.completedTransits
            )
            stalker.resetForSeed(
                worldChunkManager.worldSeed,
                difficulty = worldChunkManager.progressionState.completedTransits
            )
            persistCurrentState()
        }

        // 3. Update Stalker AI & Survival-Horror Threat Feedback
        val stalkerTick = if (!inputBlocked) {
            stalker.update(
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
            stalker.update(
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
        lastStalkerBlipVisible = stalkerTick.radarBlipVisible
        if (stalkerTick.emittedScreech) {
            audioEngine.playScreechAlert()
            sessionManager.showBanner("HOSTILE CONTACT DETECTED  •  RUN", 2.8f)
        }
        if (stalkerTick.hitPlayer) {
            if (sessionManager.applyStalkerHit(38f)) {
                hitFlashAlpha = 0.85f
                audioEngine.playHitStatic()
                playerController.applyHitKnockback(
                    stalker.worldX,
                    stalker.worldZ,
                    worldChunkManager.getWorldColliders()
                )
                persistCurrentState()
            }
        }
        hitFlashAlpha = (hitFlashAlpha - dt * 2.1f).coerceAtLeast(0f)
        hudHitFlash.floatValue = hitFlashAlpha

        val combinedThreat = maxOf(playerController.anomalyProximity, stalkerTick.proximityIntensity)

        // Periodic autosave every 6 seconds
        saveTimerSec += dt
        if (saveTimerSec >= 6.0f) {
            saveTimerSec = 0f
            persistCurrentState()
        }

        // 4. Apply Camera, Lighting, Stalker/Beacon Renderers, Audio & Remote Player Pool
        playerController.applyToFilamentCamera(camera, worldChunkManager.currentTrainPose)
        lightingRig.update(dt, playerController, worldChunkManager, materialFactory, settingsManager)
        stalkerRenderer.update(
            stalker = stalker,
            breakers = sessionManager.breakers,
            localCamX = playerController.worldX,
            localCamY = playerController.worldY,
            localCamZ = playerController.worldZ,
            isTransitMode = worldChunkManager.isTransitMode,
            elapsedTimeSec = hudTimeSec.floatValue
        )
        remotePlayerRenderer.updateRemotePlayers(
            packets = latestRemotePackets,
            localCamX = playerController.worldX,
            localCamY = playerController.worldY,
            localCamZ = playerController.worldZ,
            anomalyProximity = combinedThreat
        )

        audioEngine.anomalyIntensity = combinedThreat
        audioEngine.transitIntensity = if (worldChunkManager.isTransitMode) 1.0f else 0.0f
        audioEngine.stalkerIntensity = stalkerTick.proximityIntensity
        audioEngine.isStalkerChasing = stalkerTick.currentState == StalkerState.CHASE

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
            stalkerState = stalkerTick.currentState,
            stalkerProximity = stalkerTick.proximityIntensity,
            stalkerDistanceMeters = stalkerTick.distanceToPlayer,
            prompt = prompt
        )

        // 5. Render Filament Frame
        val activeSwapChain = swapChain ?: return
        if (renderer.beginFrame(activeSwapChain, frameTimeNanos)) {
            renderer.render(filamentView)
            renderer.endFrame()
        }
    }

    private fun performContextInteraction() {
        val prompt = hudSession.value.prompt ?: return
        when (prompt.type) {
            InteractionType.BREAKER -> {
                val restored = sessionManager.restoreBreaker(prompt.targetId)
                if (restored != null) {
                    audioEngine.playBreakerOnline()
                    stalker.notifySound(
                        StalkerSoundEvent(
                            restored.worldX,
                            restored.worldZ,
                            loudnessMeters = 65.0,
                            urgent = true
                        )
                    )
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
                    stalker.notifySound(
                        StalkerSoundEvent(
                            playerController.worldX,
                            playerController.worldZ,
                            loudnessMeters = 44.0
                        )
                    )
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

    private fun persistCurrentState() {
        if (!::saveRepo.isInitialized || !::worldChunkManager.isInitialized || !::sessionManager.isInitialized) {
            return
        }
        saveRepo.save(
            SavedExpeditionState(
                worldSeed = worldChunkManager.worldSeed,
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
    frameLabel: String,
    carSection: String,
    worldCoords: String,
    localCoords: String,
    completedTransits: Int,
    topologyStatus: String,
    districtLabel: String,
    archetypeLabel: String,
    session: SessionHudSnapshot,
    stalkerBlipVisible: Boolean,
    activePreset: com.example.graphics.QualityPreset,
    backendPref: RendererBackendPref,
    backendLabel: String,
    onJoystickMove: (Offset, Offset?) -> Unit,
    onLookDelta: (Float, Float) -> Unit,
    onToggleFlashlight: () -> Unit,
    onToggleSprint: () -> Unit,
    onTriggerTransit: () -> Unit,
    onInteract: () -> Unit,
    onTriggerAnomaly: () -> Unit,
    onToggleDebugCoords: () -> Unit,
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

        // Diegetic Found-Footage Vignette, Scanlines & Anomaly Glitch Overlay
        Canvas(modifier = Modifier.fillMaxSize()) {
            val vignetteAlpha = (0.34f + anomalyProximity * 0.40f).coerceIn(0f, 0.88f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = vignetteAlpha * 0.38f),
                        Color.Black.copy(alpha = vignetteAlpha)
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = maxOf(size.width, size.height) * 0.68f
                )
            )

            // Subtle bodycam horizontal scanlines
            val lineAlpha = 0.022f + anomalyProximity * 0.12f
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = Color.Black.copy(alpha = lineAlpha),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.2f
                )
                y += 8f
            }

            // Anomaly / Chase interference tear bands & impact flash
            if (anomalyProximity > 0.2f) {
                val glitchBandY = ((sin(elapsedTime * 19.0f) * 0.5f + 0.5f) * size.height)
                drawRect(
                    color = Color(0xFFD9383A).copy(alpha = anomalyProximity * 0.14f),
                    topLeft = Offset(0f, glitchBandY),
                    size = androidx.compose.ui.geometry.Size(size.width, 18f * anomalyProximity)
                )
            }
            if (hitFlashAlpha > 0.02f) {
                drawRect(
                    color = Color(0xFFD9383A).copy(alpha = (hitFlashAlpha * 0.45f).coerceIn(0f, 0.55f))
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

        // Safe-area padded HUD telemetry & action controls
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Top-Left Bodycam Telemetry with dark translucent scrim so bright surfaces never wash out text
            Column(
                modifier = Modifier.align(Alignment.TopStart),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .background(Color(0x8807090C), RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0x4427313A), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val recAlpha = if (((elapsedTime * 2f).toInt() % 2) == 0) 1f else 0.25f
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .background(Color(0xFFD9383A).copy(alpha = recAlpha), CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.hud_rec_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "$fps FPS [$backendLabel]",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    val zoneTitle = when (zone) {
                        WorldZone.TRAIN_HQ -> stringResource(R.string.hud_zone_train)
                        WorldZone.TRAIN_TRANSIT -> stringResource(R.string.hud_zone_transit)
                        WorldZone.METRO_STATION -> stringResource(R.string.hud_zone_station)
                        WorldZone.PROCEDURAL_TUNNEL -> stringResource(R.string.hud_zone_tunnel)
                    }
                    Text(
                        text = "$zoneTitle  |  ${stringResource(R.string.hud_seed_prefix)} 0x${
                            java.lang.Long.toHexString(worldSeed).uppercase().take(8)
                        }",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFD6DEE2)
                    )
                }

                if (showDebugCoords) {
                    Column(
                        modifier = Modifier
                            .background(Color(0x990A0D10), RoundedCornerShape(4.dp))
                            .border(1.dp, Color(0xFF27313A), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("debug_coords_readout"),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val sectionTag = if (frameLabel == "TRAIN") carSection else "EXT"
                        Text(
                            text = "FRAME: $frameLabel [$sectionTag]  |  STOPS #$completedTransits",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = "WORLD ($worldCoords)",
                            fontSize = 10.sp,
                            color = Color(0xFFD6DEE2),
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (frameLabel == "TRAIN") {
                            Text(
                                text = "LOCAL ($localCoords)",
                                fontSize = 10.sp,
                                color = Color(0xFFE59838),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        Text(
                            text = "DIST: $districtLabel  |  $archetypeLabel",
                            fontSize = 10.sp,
                            color = Color(0xFF9AC5DB),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = topologyStatus,
                            fontSize = 10.sp,
                            color = if (topologyStatus.startsWith("EDGE OK")) Color(0xFF7BE0AD) else Color(0xFFFF6B6B),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            // Objective pill right underneath top-left scrim (always clean & compact)
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val objColor = if (session.powerReady) Color(0xFF4BE38E) else Color(0xFFFFB240)
                Row(
                    modifier = Modifier
                        .background(Color(0xA607090C), RoundedCornerShape(6.dp))
                        .border(1.dp, objColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("objective_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = "Power objective", tint = objColor, modifier = Modifier.size(14.dp))
                    Text(
                        text = if (session.powerReady) {
                            "SEC #${session.sectorNumber}  •  EXTRACT AT CAR 1"
                        } else {
                            "SEC #${session.sectorNumber}  •  POWER ${session.breakersRestored}/${session.breakersTotal}"
                        },
                        color = objColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                session.statusBanner?.let { banner ->
                    Text(
                        text = banner,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(Color(0xBA0C1014), RoundedCornerShape(4.dp))
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            // Top-Right Action Chips
            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (zone == WorldZone.TRAIN_HQ || zone == WorldZone.METRO_STATION || transitActive) {
                    HudActionChip(
                        icon = Icons.Default.Train,
                        label = stringResource(
                            when {
                                transitActive -> R.string.hud_transit_locked
                                inCar1Console && session.powerReady -> R.string.hud_transit
                                inCar1Console -> R.string.hud_transit
                                else -> R.string.hud_transit_need_car1
                            }
                        ),
                        active = transitActive || inCar1Console,
                        enabled = inCar1Console && !transitActive,
                        accentColor = if (session.powerReady) Color(0xFF4BE38E) else MaterialTheme.colorScheme.primary,
                        testTag = "transit_button",
                        onClick = onTriggerTransit
                    )
                }

                HudActionChip(
                    icon = Icons.Default.Map,
                    label = stringResource(R.string.hud_map),
                    active = showSectorMap,
                    accentColor = Color(0xFF83B9D1),
                    testTag = "sector_map_button",
                    onClick = onToggleSectorMap
                )

                HudActionChip(
                    icon = Icons.Default.WarningAmber,
                    label = stringResource(R.string.hud_anomaly),
                    active = anomalyProximity > 0.35f,
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    testTag = "anomaly_pulse_button",
                    onClick = onTriggerAnomaly
                )

                HudActionChip(
                    icon = Icons.Default.Tune,
                    label = stringResource(R.string.hud_settings),
                    active = showSettings,
                    accentColor = MaterialTheme.colorScheme.primary,
                    testTag = "open_settings_button",
                    onClick = onOpenSettings
                )
            }

            // Bottom-Right Quick Tactical Controls (Context Interact + Sprint + Flashlight)
            Column(
                modifier = Modifier.align(Alignment.BottomEnd),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                session.prompt?.let { prompt ->
                    val promptAccent = when (prompt.type) {
                        InteractionType.BREAKER -> Color(0xFFFFB240)
                        InteractionType.DOOR -> Color(0xFF83B9D1)
                        InteractionType.EXTRACT_CONSOLE -> if (session.powerReady) Color(0xFF4BE38E) else MaterialTheme.colorScheme.primary
                        InteractionType.NONE -> MaterialTheme.colorScheme.primary
                    }
                    HudActionChip(
                        icon = Icons.Default.TouchApp,
                        label = prompt.label,
                        active = true,
                        accentColor = promptAccent,
                        testTag = "context_interact_button",
                        onClick = onInteract
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HudActionChip(
                        icon = Icons.AutoMirrored.Filled.DirectionsRun,
                        label = stringResource(R.string.hud_sprint),
                        active = sprintLocked,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        testTag = "sprint_toggle_button",
                        onClick = onToggleSprint
                    )

                    HudActionChip(
                        icon = if (flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                        label = stringResource(R.string.hud_flashlight),
                        active = flashlightOn,
                        accentColor = MaterialTheme.colorScheme.primary,
                        testTag = "flashlight_toggle_button",
                        onClick = onToggleFlashlight
                    )
                }
            }

            // Bottom-Left Vitality Bars, Threat Echo & Debug Toggle
            Column(
                modifier = Modifier.align(Alignment.BottomStart),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Slim tactical Integrity & Stamina readout
                Row(
                    modifier = Modifier
                        .background(Color(0x9907090C), RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0x4427313A), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactMeterBar(
                        label = "HP",
                        fraction = (session.integrity / 100f).coerceIn(0f, 1f),
                        color = when {
                            session.integrity <= 38f -> Color(0xFFD9383A)
                            session.integrity <= 70f -> Color(0xFFFFB240)
                            else -> Color(0xFF4BE38E)
                        }
                    )
                    CompactMeterBar(
                        label = "STM",
                        fraction = (session.stamina / 100f).coerceIn(0f, 1f),
                        color = if (session.stamina < 25f) Color(0xFFFFB240) else Color(0xFF83B9D1)
                    )
                    val threatColor = when (session.stalkerState) {
                        StalkerState.CHASE -> Color(0xFFFF3848)
                        StalkerState.INVESTIGATE, StalkerState.SEARCH -> Color(0xFFFFB240)
                        else -> if (stalkerBlipVisible) Color(0xFFE59838) else Color(0xFF7BE0AD)
                    }
                    val threatLabel = when (session.stalkerState) {
                        StalkerState.CHASE -> "HOSTILE"
                        StalkerState.INVESTIGATE, StalkerState.SEARCH -> "ALERT"
                        else -> if (stalkerBlipVisible) "ECHO ${session.stalkerDistanceMeters.toInt()}m" else "CLEAR"
                    }
                    Text(
                        text = threatLabel,
                        color = threatColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HudActionChip(
                        icon = Icons.Default.MyLocation,
                        label = stringResource(R.string.hud_debug_coords),
                        active = showDebugCoords,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        testTag = "debug_coords_toggle_button",
                        onClick = onToggleDebugCoords
                    )

                    Text(
                        text = "L-THUMB: MOVE   |   R-THUMB: LOOK",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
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
private fun CompactMeterBar(
    label: String,
    fraction: Float,
    color: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 8.sp,
            color = Color(0xFFA7B8C2),
            fontWeight = FontWeight.Bold
        )
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(6.dp)
                .background(Color(0xFF1A2229), RoundedCornerShape(3.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(color, RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun HudActionChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accentColor: Color,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = if (active) accentColor.copy(alpha = 0.22f) else Color(0xAA0C1014)
    val border = if (active) accentColor else Color(0xFF2B353E)
    val fg = when {
        !enabled -> Color(0xFF7B8791)
        active -> accentColor
        else -> Color(0xFFD6DEE2)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .height(48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
