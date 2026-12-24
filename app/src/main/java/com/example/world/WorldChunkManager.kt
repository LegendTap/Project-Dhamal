package com.example.world

import android.content.res.AssetManager
import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.net.CoordinateFrame
import com.example.net.WorldProgressionState
import com.example.player.FirstPersonController
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.WorldBlueprint
import com.example.world.blueprint.WorldBlueprintGenerator
import com.example.world.render.WorldRenderAssembler
import com.example.world.streaming.StreamingQuality
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider

data class AabbCollider(
    val minX: Double,
    val maxX: Double,
    val minZ: Double,
    val maxZ: Double,
    val tag: String = "wall"
)

enum class WorldZone {
    TRAIN_HQ,
    TRAIN_TRANSIT,
    METRO_STATION,
    PROCEDURAL_TUNNEL
}

data class TrainPose(
    val originX: Double,
    val originY: Double,
    val originZ: Double,
    val yawRad: Float,
    val floorOffsetY: Double,
    val swayOffsetX: Float,
    val swayRollRad: Float
)

data class WorldRenderEntity(
    val entity: Int,
    val mesh: GeneratedMesh,
    var worldX: Double,
    var worldY: Double,
    var worldZ: Double,
    val castShadows: Boolean = true
)

data class TrainAttachedEntity(
    val entity: Int,
    val mesh: GeneratedMesh,
    var localX: Double,
    var localY: Double,
    var localZ: Double
)

/**
 * Slim orchestration facade (UNI 4v 4E) delegating:
 * - Static station & fallback train HQ geometry to [StationGeometryBuilder]
 * - Raw metro_train.glb byte caching to [MetroTrainAssetCache] (direct ByteBuffer; never FilamentAsset)
 * - Ring 0/1/2 async streaming & GPU lifecycle to [WorldChunkStreamer]
 * - Authoritative transit state machine & deterministic expedition seed to [TransitController]
 * - Immutable cached collider snapshots to [ColliderSnapshotCache]
 */
class WorldChunkManager(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: MaterialFactory,
    private val assetManager: AssetManager,
    initialSeed: Long = 0x554E4B4EL,
    initialCompletedTransits: Int = 0,
    initialDoorStates: Map<String, Boolean> = emptyMap(),
    initialStationId: String = "CENTRAL_METRO_STATION",
    initialTier: RenderTier = RenderTier.T1,
    initialQuality: StreamingQuality = StreamingQuality.MEDIUM,
    private val engineGeneration: Long = 1L,
    private val onTransitCommitted: ((TransitCommitEvent) -> Unit)? = null
) {
    val persistentWorldSeed: Long = initialSeed

    val worldBlueprint: WorldBlueprint = WorldBlueprintGenerator.generate(
        persistentWorldSeed = persistentWorldSeed,
        eagerRasterAllTiers = false
    )

    val blueprintShortFingerprint: String
        get() = worldBlueprint.fingerprintSha256.take(16)

    var worldSeed: Long = TransitController.initialExpeditionSeed(persistentWorldSeed, initialCompletedTransits)
        private set

    var progressionState: WorldProgressionState = WorldProgressionState(
        completedTransits = initialCompletedTransits
    )
        private set

    val lockedDoorStates = LinkedHashMap<String, Boolean>()
    val stationLightAnchors = ArrayList<Triple<Double, Double, Double>>()

    private val staticWorldColliders = ArrayList<AabbCollider>()
    private val dockedPlatformBarrierColliders = ArrayList<AabbCollider>()
    private val trainStaticColliders = ArrayList<AabbCollider>()
    private val trainDoorColliders = ArrayList<AabbCollider>()

    private val worldColliderCache = ColliderSnapshotCache()
    private val trainColliderCache = ColliderSnapshotCache()

    private val staticEntities = ArrayList<WorldRenderEntity>()
    private val replaceableFloorEntities = ArrayList<WorldRenderEntity>()
    private val transitCaveModules = ArrayList<WorldRenderEntity>()
    private val trainAttachedStatics = ArrayList<TrainAttachedEntity>()
    private val trainSlidingDoors = ArrayList<Pair<TrainAttachedEntity, Double>>()
    private val passingTunnelLights = ArrayList<WorldRenderEntity>()
    val testModularPreview = com.example.world.render.TestModularPreviewRenderer(engine, scene, assetManager)
    val metroModularLining = com.example.world.render.MetroModularLiningRenderer(engine, scene, assetManager, engineGeneration)
    private val metroTrainDoors = com.example.world.render.MetroTrainDoorController(engine, scene)
    val wrapTelemetry = TransitWrapTelemetry()
    var lastAuthoritativeTrainPose: TrainPose = TrainPose(TRAIN_ORIGIN_X, TRAIN_ORIGIN_Y, 0.0, 0f, CAR_FLOOR_OFFSET_Y, 0f, 0f)
        private set
    private var stationHiddenForCruise: Boolean = false
    private var stagingSwapStarted: Boolean = false
    private val stagedAttachQueue = ArrayDeque<ChunkCoord>()
    val renderAssembler = WorldRenderAssembler(engine, scene)

    val streamer = WorldChunkStreamer(
        engine = engine,
        scene = scene,
        materials = materials,
        lockedDoorStates = lockedDoorStates,
        onGeometryChanged = { worldColliderCache.invalidate() }
    )

    val tunnelLightAnchors: LinkedHashMap<ChunkCoord, List<Triple<Double, Double, Double>>>
        get() = streamer.tunnelLightAnchors

    private var activeQuality: StreamingQuality = initialQuality
    private var lastDoorsLocked: Boolean = false
    private var transitElapsedLights: Float = 0f

    // Staggered off-frame staging queue during Transit
    private val stagedBuildQueue = ArrayDeque<ChunkCoord>()
    private val stagedChunks = LinkedHashMap<ChunkCoord, Triple<ChunkLayout, ChunkBuildOutput, Long>>()
    private var stagingFailed: Boolean = false
    private var stagingGeneration: Long = 0L
    private var stagedOpsTotal: Int = 0

    val transitController: TransitController = TransitController(
        persistentWorldSeed = persistentWorldSeed,
        initialStationId = initialStationId,
        initialTier = initialTier,
        initialCompletedTransits = initialCompletedTransits,
        onTransitCommitted = { event -> handleTransitCommitted(event) }
    )

    val isTransitMode: Boolean
        get() = transitController.isTransitActive

    val doorsLocked: Boolean
        get() = transitController.doorsLocked

    val currentStationId: String
        get() = transitController.currentStationId

    val currentTier: RenderTier
        get() = transitController.currentTier

    val currentExpeditionSeed: Long
        get() = transitController.currentExpeditionSeed

    val trainSwayOffsetX: Float
        get() = transitController.swayOffsetX

    val trainSwayRollRad: Float
        get() = transitController.swayRollRad

    private var materialProvider: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var trainGlbAsset: FilamentAsset? = null
    private var trainGlbCenterX: Float = 0f
    private var trainGlbMinY: Float = 0f
    private var trainGlbCenterZ: Float = 0f
    private var trainGlbRotY: Float = 0f
    private var trainGlbScale: Float = 1f

    val currentTrainPose: TrainPose
        get() = TrainPose(
            originX = TRAIN_ORIGIN_X,
            originY = if (trainGlbAsset != null) TRAIN_ORIGIN_Y else 0.0,
            originZ = transitController.trainOffsetZ,
            yawRad = 0f,
            floorOffsetY = if (trainGlbAsset != null) CAR_FLOOR_OFFSET_Y else 0.0,
            swayOffsetX = transitController.swayOffsetX,
            swayRollRad = transitController.swayRollRad
        )

    var topologyAuditReport: TopologyAuditReport = ChunkLayoutGenerator.verifyNeighborhood(
        seeds = listOf(worldSeed, worldSeed xor 0x9E3779B97F4A7C15UL.toLong(), 0x13572468L)
    )
        private set

    init {
        lockedDoorStates.putAll(initialDoorStates)
        logTopologyAudit(topologyAuditReport)
        if (!loadTrainGlbModel()) {
            StationGeometryBuilder.buildFallbackTrainHq(engine, scene, materials, staticEntities)
            buildFallbackTrainPropsAndColliders()
        }
        StationGeometryBuilder.buildCentralMetroStation(
            engine, scene, materials, DOORWAY_BAYS_Z,
            staticEntities, staticWorldColliders, dockedPlatformBarrierColliders, stationLightAnchors,
            outReplaceableFloorEntities = replaceableFloorEntities
        )
        metroModularLining.initializeOnce(initiallyVisible = true)
        syncReplaceableFloorAttachment()
        staticWorldColliders.addAll(renderAssembler.buildAndRegisterTrackCaveDetails(materials, visible = true))
        buildTransitPassingLights()
        StationGeometryBuilder.buildTransitCaveSleeve(engine, scene, materials, transitCaveModules)
        worldColliderCache.invalidate()
        trainColliderCache.invalidate()
        streamer.tick(0.0, 0.0, worldSeed, worldBlueprint, currentTier, activeQuality, forceImmediateRing0 = true)
    }

    private fun logTopologyAudit(report: TopologyAuditReport) {
        Log.i(
            TAG,
            "TopologyAudit(7x7, ${report.seedsTested} seeds, bp=$blueprintShortFingerprint): " +
                "edgeMismatches=${report.edgeMismatches}, stationWallIntrusions=${report.stationWallIntrusions}, " +
                "eastPortal=${report.eastPortalConnected}, northPortal=${report.northPortalConnected}, " +
                "orderInvariant=${report.orderInvariant}, allPortals=${report.allPortalsReachable}"
        )
    }

    fun setStreamingQuality(quality: StreamingQuality) {
        if (activeQuality != quality) {
            activeQuality = quality
            worldColliderCache.invalidate()
        }
    }

    fun streamerTelemetry(): StreamerTelemetry = streamer.telemetry()

    fun assetCacheSummary(): String = MetroTrainAssetCache.debugSummary()

    fun trainClearanceDebugLine(): String {
        val base = "${transitController.computeWallClearance().toDebugLine()} | ${wrapTelemetry.toDebugLine()}"
        val st = transitController.state
        val tz = String.format(java.util.Locale.US, "%.1f", transitController.trainOffsetZ)
        val hid = if (stationHiddenForCruise) "H" else "V"
        return "$base | T=${st.name} z=$tz $hid ops=$stagedOpsTotal"
    }

    fun debugJumpToFaultlineT2(controller: FirstPersonController) {
        val fx = com.example.world.render.FaultlineCavernBuilder.DEBUG_JUMP_X
        val fy = com.example.world.render.FaultlineCavernBuilder.DEBUG_JUMP_Y
        val fz = com.example.world.render.FaultlineCavernBuilder.DEBUG_JUMP_Z
        transitController.debugSetTierForInspection(RenderTier.T2)
        controller.debugTeleportTo(fx, fy, fz, com.example.world.render.FaultlineCavernBuilder.DEBUG_JUMP_YAW_RAD, com.example.world.render.FaultlineCavernBuilder.DEBUG_JUMP_PITCH_RAD)
        streamer.tick(fx, fz, worldSeed, worldBlueprint, RenderTier.T2, activeQuality, forceImmediateRing0 = true)
        renderAssembler.stepLandmarkStreaming(fx, fz, materials, visible = true)
        renderAssembler.syncBorderCollars(streamer.chunkLayouts.keys, materials, visible = true, suppressCavernBorders = true)
        worldColliderCache.invalidate()
        applyCameraRelativeTransforms(fx, fy, fz, currentTrainPose)
    }

    fun debugReturnToCentralMetro(controller: FirstPersonController) {
        transitController.debugSetTierForInspection(RenderTier.T1)
        controller.respawnAtStation()
        streamer.tick(controller.worldX, controller.worldZ, worldSeed, worldBlueprint, RenderTier.T1, activeQuality, forceImmediateRing0 = true)
        renderAssembler.stepLandmarkStreaming(controller.worldX, controller.worldZ, materials, visible = true)
        renderAssembler.syncBorderCollars(streamer.chunkLayouts.keys, materials, visible = true, suppressCavernBorders = false)
        worldColliderCache.invalidate()
        applyCameraRelativeTransforms(controller.worldX, controller.worldY, controller.worldZ, currentTrainPose)
    }

    fun getWorldColliders(): List<AabbCollider> = worldColliderCache.getOrBuild {
        val all = ArrayList<AabbCollider>(staticWorldColliders.size + 64)
        all.addAll(staticWorldColliders)
        if (doorsLocked) {
            all.addAll(dockedPlatformBarrierColliders)
        }
        streamer.chunkColliders.values.forEach { list ->
            for (c in list) {
                if (c.tag.startsWith("door_") && lockedDoorStates[c.tag] == false) continue
                all.add(c)
            }
        }
        all.addAll(renderAssembler.getLandmarkColliders())
        all
    }

    fun getTrainLocalColliders(): List<AabbCollider> = trainColliderCache.getOrBuild {
        val all = ArrayList<AabbCollider>(trainStaticColliders.size + trainDoorColliders.size)
        all.addAll(trainStaticColliders)
        if (doorsLocked) {
            all.addAll(trainDoorColliders)
        }
        all
    }

    fun setDoorLocked(doorId: String, locked: Boolean) {
        if (lockedDoorStates[doorId] != locked) {
            lockedDoorStates[doorId] = locked
            worldColliderCache.invalidate()
        }
    }

    fun getLoadedDoors(): List<LockedDoorPlacement> {
        val out = ArrayList<LockedDoorPlacement>(8)
        streamer.chunkLayouts.values.forEach { layout -> out.addAll(layout.lockedDoors) }
        return out
    }

    fun toggleDoorLocked(doorId: String): Boolean? {
        val targetEntry = streamer.chunkLayouts.entries.firstOrNull { (_, layout) ->
            layout.lockedDoors.any { it.doorId == doorId }
        } ?: return null
        val coord = targetEntry.key
        val door = targetEntry.value.lockedDoors.first { it.doorId == doorId }
        val next = !(lockedDoorStates[doorId] ?: door.isLocked)
        lockedDoorStates[doorId] = next
        streamer.rebuildSingleChunk(coord)
        worldColliderCache.invalidate()
        return next
    }

    fun resetExpedition(newSeed: Long) {
        worldSeed = newSeed
        progressionState = WorldProgressionState()
        lockedDoorStates.clear()
        clearStagedChunks()
        topologyAuditReport = ChunkLayoutGenerator.verifyNeighborhood(
            seeds = listOf(worldSeed, worldSeed xor 0x9E3779B97F4A7C15UL.toLong(), 0x13572468L)
        )
        logTopologyAudit(topologyAuditReport)
        streamer.bumpEpochAndClearGpu(clearLayoutsOnly = false)
        worldColliderCache.invalidate()
        streamer.tick(
            playerX = 0.0,
            playerZ = 0.0,
            worldSeed = worldSeed,
            blueprint = worldBlueprint,
            tier = currentTier,
            quality = activeQuality,
            forceImmediateRing0 = true
        )
    }

    fun getDistrictAtChunk(cx: Int, cz: Int): DistrictType =
        streamer.chunkLayouts[ChunkCoord(cx, cz)]?.district
            ?: ChunkLayoutGenerator.getDistrictForChunk(worldSeed, cx, cz)

    fun getDistrictAtWorldPos(worldX: Double, worldZ: Double): DistrictType {
        if (isTransitMode) return DistrictType.ABANDONED_METRO
        if (worldX <= ChunkLayoutGenerator.STATION_MAX_X && worldZ in -51.0..76.0) {
            return DistrictType.ABANDONED_METRO
        }
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        return streamer.chunkLayouts[coord]?.district
            ?: ChunkLayoutGenerator.getDistrictForChunk(worldSeed, coord.cx, coord.cz)
    }

    fun getPlayerLocationInfo(controller: FirstPersonController): Pair<DistrictType, String> {
        if (isTransitMode) return DistrictType.ABANDONED_METRO to "TRANSIT CORRIDOR"
        if (controller.currentFrame == CoordinateFrame.TRAIN) {
            return DistrictType.ABANDONED_METRO to "TRAIN HQ"
        }
        val wx = controller.worldX
        val wz = controller.worldZ
        if (wx in -12.6..42.6 && wz in -36.2..36.2) {
            return DistrictType.ABANDONED_METRO to "STATION CONCOURSE"
        }
        if (wx in ChunkLayoutGenerator.NORTH_ANNEX_MIN_X..ChunkLayoutGenerator.NORTH_ANNEX_MAX_X &&
            wz in ChunkLayoutGenerator.NORTH_ANNEX_MIN_Z..ChunkLayoutGenerator.NORTH_ANNEX_MAX_Z
        ) {
            return DistrictType.ABANDONED_METRO to "NORTH CONNECTOR"
        }
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(wx, wz)
        val layout = streamer.chunkLayouts[coord]
            ?: ChunkLayoutGenerator.generateChunkLayout(coord, worldSeed, worldBlueprint, currentTier)
        val gx = ((wx - layout.chunkOriginX) / ChunkLayoutGenerator.CELL_SIZE).toInt()
            .coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
        val gz = ((wz - layout.chunkOriginZ) / ChunkLayoutGenerator.CELL_SIZE).toInt()
            .coerceIn(0, ChunkLayoutGenerator.GRID_DIM - 1)
        val cell = layout.getCell(gx, gz)
        val archLabel = if (cell.isActive) cell.archetype.name else "CORRIDOR"
        return layout.district to archLabel
    }

    fun canBoardOrExitTrain(): Boolean = !doorsLocked && !isTransitMode

    fun isAtDoorwayZ(localZ: Double): Boolean =
        DOORWAY_BAYS_Z.any { (zMin, zMax) -> localZ in (zMin - 0.10)..(zMax + 0.10) }

    fun sampleFloorHeight(worldX: Double, worldZ: Double): Double {
        if (trainGlbAsset == null) return 0.0
        val relZ = worldZ - transitController.trainOffsetZ
        if (worldX in (TRAIN_ORIGIN_X - 1.95)..(TRAIN_ORIGIN_X + 2.08) &&
            relZ in -MetroTrainGeometrySpec.HALF_LENGTH_Z..MetroTrainGeometrySpec.HALF_LENGTH_Z
        ) {
            return TRAIN_ORIGIN_Y + CAR_FLOOR_OFFSET_Y
        }
        return 0.0
    }

    fun detectZone(controller: FirstPersonController): WorldZone {
        if (isTransitMode) return WorldZone.TRAIN_TRANSIT
        if (controller.currentFrame == CoordinateFrame.TRAIN) return WorldZone.TRAIN_HQ
        if (controller.worldX in -12.6..42.6 && controller.worldZ in -36.2..36.2) {
            return WorldZone.METRO_STATION
        }
        return WorldZone.PROCEDURAL_TUNNEL
    }

    fun isInCar1ConsoleRange(controller: FirstPersonController): Boolean {
        if (controller.currentFrame == CoordinateFrame.TRAIN) {
            return controller.trainLocalZ <= MetroTrainGeometrySpec.CMD_REACH_MAX_LOCAL_Z
        }
        val lx = controller.worldX - TRAIN_ORIGIN_X
        val lz = controller.worldZ - transitController.trainOffsetZ
        return lx in 1.60..2.55 &&
            lz in MetroTrainGeometrySpec.CMD_PLATFORM_BAY_MIN_Z..MetroTrainGeometrySpec.CMD_PLATFORM_BAY_MAX_Z
    }

    fun toggleTransitMode(
        controller: FirstPersonController,
        destinationStationId: String = nextMetroMainStation(currentStationId),
        targetTier: RenderTier = currentTier
    ): Boolean {
        if (isTransitMode || !isInCar1ConsoleRange(controller)) return false
        controller.ensureSafeAboardForTransit(currentTrainPose)

        val reason = transitController.startTransit(
            TransitRequest(
                destinationStationId = destinationStationId,
                targetTier = targetTier
            )
        )
        if (reason != TransitFailureReason.NONE) {
            Log.w(TAG, "Transit start rejected: $reason (dest=$destinationStationId, tier=$targetTier)")
            return false
        }

        transitElapsedLights = 0f
        stagingFailed = false
        stagingSwapStarted = false
        stagingGeneration++
        stagedOpsTotal = 0
        clearStagedChunks()
        for (dx in -1..1) {
            for (dz in -1..1) {
                stagedBuildQueue.addLast(ChunkCoord(dx, dz))
            }
        }
        syncDoorLockInvalidation()
        return true
    }

    fun update(dt: Float, controller: FirstPersonController): Boolean {
        val committed = updateInternal(dt, controller, controller.worldX, controller.worldY, controller.worldZ)
        return committed
    }

    fun update(dt: Float, playerWorldX: Double, playerWorldY: Double, playerWorldZ: Double): Boolean =
        updateInternal(dt, null, playerWorldX, playerWorldY, playerWorldZ)
    private fun updateInternal(
        dt: Float,
        controller: FirstPersonController?,
        fallbackX: Double,
        fallbackY: Double,
        fallbackZ: Double
    ): Boolean {
        val prevCommitted = transitController.completedTransits
        val frame = transitController.update(dt)
        syncDoorLockInvalidation()
        var chunkOpsThisFrame = 0
        val hideStation = frame.hideStationForCruise
        if (hideStation != stationHiddenForCruise) {
            stationHiddenForCruise = hideStation
            metroModularLining.setHiddenForCruise(hideStation)
            StationGeometryBuilder.setEntitiesAttached(scene, staticEntities, !hideStation)
            syncReplaceableFloorAttachment()
            renderAssembler.setAuxiliaryVisibility(!hideStation)
            StationGeometryBuilder.setEntitiesAttached(scene, transitCaveModules, hideStation)
        }
        if (frame.isActive) {
            transitElapsedLights += dt
            StationGeometryBuilder.syncTransitCaveSleeve(transitCaveModules, frame.trainOffsetZ, frame.caveScrollOffsetM)
            passingTunnelLights.forEachIndexed { idx, lightMesh ->
                lightMesh.worldZ = if (hideStation) 220.0 else frame.trainOffsetZ + ((idx - 3) * TransitController.CAVE_STRUCTURE_PERIOD_M) + frame.caveScrollOffsetM
            }
            if (transitController.shouldPrepareStaging() && !stagingFailed) {
                chunkOpsThisFrame = stepStaggeredStaging(
                    stagingGeneration,
                    frame.pendingExpeditionSeed,
                    transitController.pendingTargetTier
                )
                stagedOpsTotal += chunkOpsThisFrame
            }
        } else {
            passingTunnelLights.forEach { it.worldZ = 220.0 }
            streamer.tick(fallbackX, fallbackZ, worldSeed, worldBlueprint, currentTier, activeQuality, false)
            if (renderAssembler.stepLandmarkStreaming(fallbackX, fallbackZ, materials, visible = !hideStation)) {
                worldColliderCache.invalidate()
            }
            val inCavernTiers = currentTier == RenderTier.T2 || currentTier == RenderTier.T3
            renderAssembler.syncBorderCollars(
                streamer.chunkLayouts.keys,
                materials,
                visible = !hideStation,
                suppressCavernBorders = inCavernTiers
            )
        }
        // Single authoritative TrainPose snapshot shared across player, camera, and world render transforms
        val authPose = currentTrainPose
        lastAuthoritativeTrainPose = authPose
        controller?.syncFromAuthoritativeTrainPose(authPose)
        val camX = controller?.worldX ?: fallbackX
        val camY = controller?.worldY ?: fallbackY
        val camZ = controller?.worldZ ?: fallbackZ
        val relErr = controller?.computeRelativeTrainError(authPose) ?: 0.0
        wrapTelemetry.recordFrame(
            frameMs = dt * 1000f, dtSec = dt, isTransitActive = frame.isActive,
            wrappedThisFrame = frame.wrappedToArrivalThisFrame, chunkOpsThisFrame = chunkOpsThisFrame,
            frameIndex = frame.frameIndex, phase = frame.state,
            destinationReady = transitController.isStagingComplete && !stagingFailed,
            stagingComplete = transitController.isStagingComplete,
            playerTrainRelErrorM = relErr, finalDockErrorM = frame.finalDockErrorM,
            commitDurationMs = transitController.lastCommitDurationMs
        )
        metroTrainDoors.updateDoors(frame.doorClosedFraction)
        applyCameraRelativeTransforms(camX, camY, camZ, authPose)
        return transitController.completedTransits > prevCommitted
    }

    /**
     * Spreads destination chunk build, validation, old teardown, and new attachment strictly 1 op
     * per frame during DEPARTING/CRUISE so the wrap frame itself performs 0 chunk ops.
     */
    private fun stepStaggeredStaging(expectedGen: Long, seed: Long, tier: RenderTier): Int {
        if (expectedGen != stagingGeneration) {
            wrapTelemetry.recordStaleJobRejected()
            return 0
        }
        if (stagedBuildQueue.isNotEmpty()) {
            val nextCoord = stagedBuildQueue.removeFirst()
            val built = buildProceduralTunnelChunkForStaging(nextCoord, seed, tier)
            if (built == null) abortStagingWithFailure() else stagedChunks[nextCoord] = built
            return 1
        }
        if (!stagingSwapStarted) {
            if (!validateStagedChunks()) {
                abortStagingWithFailure()
                return 1
            }
            stagingSwapStarted = true
            stagedAttachQueue.clear()
            stagedChunks.keys.forEach { stagedAttachQueue.addLast(it) }
            streamer.beginStagedSwap()
            return 1
        }
        if (streamer.drainOnePendingEviction()) return 1
        if (stagedAttachQueue.isNotEmpty()) {
            val coord = stagedAttachQueue.removeFirst()
            stagedChunks.remove(coord)?.let { streamer.installOneStagedChunk(coord, it.first, it.second) }
            return 1
        }
        streamer.finalizeStagedSwap()
        worldColliderCache.invalidate()
        transitController.reportStagingResult(true)
        return 1
    }

    private fun abortStagingWithFailure() {
        stagingFailed = true
        stagingSwapStarted = false
        clearStagedChunks()
        transitController.reportStagingResult(false)
        if (stationHiddenForCruise) {
            stationHiddenForCruise = false
            metroModularLining.setHiddenForCruise(false)
            StationGeometryBuilder.setEntitiesAttached(scene, staticEntities, true)
            syncReplaceableFloorAttachment()
            renderAssembler.setAuxiliaryVisibility(true)
            StationGeometryBuilder.setEntitiesAttached(scene, transitCaveModules, false)
        }
        passingTunnelLights.forEach { it.worldZ = 220.0 }
    }

    private fun handleTransitCommitted(event: TransitCommitEvent) {
        worldSeed = event.expeditionSeed
        progressionState = progressionState.copy(
            completedTransits = event.completedTransits,
            visitedChunkCount = progressionState.visitedChunkCount + streamer.chunkEntities.size
        )
        topologyAuditReport = ChunkLayoutGenerator.verifyNeighborhood(
            seeds = listOf(worldSeed, worldSeed xor 0x9E3779B97F4A7C15UL.toLong(), 0x13572468L)
        )
        logTopologyAudit(topologyAuditReport)
        passingTunnelLights.forEach { it.worldZ = 220.0 }
        worldColliderCache.invalidate()
        trainColliderCache.invalidate()
        onTransitCommitted?.invoke(event)
    }

    private fun syncDoorLockInvalidation() {
        val nowLocked = doorsLocked
        if (nowLocked != lastDoorsLocked) {
            lastDoorsLocked = nowLocked
            worldColliderCache.invalidate()
            trainColliderCache.invalidate()
        }
    }

    private fun nextMetroMainStation(currentId: String): String {
        val mainStations = RouteGraph.majorStations.map { it.id }
        val idx = mainStations.indexOf(currentId)
        return if (idx < 0 || mainStations.isEmpty()) {
            "CENTRAL_METRO_STATION"
        } else {
            mainStations[(idx + 1) % mainStations.size]
        }
    }

    private fun buildProceduralTunnelChunkForStaging(
        coord: ChunkCoord, seed: Long, tier: RenderTier
    ): Triple<ChunkLayout, ChunkBuildOutput, Long>? = runCatching {
        val layout = ChunkLayoutGenerator.generateChunkLayout(coord, seed, worldBlueprint, tier)
        layout.lockedDoors.forEach { lockedDoorStates.putIfAbsent(it.doorId, it.isLocked) }
        val built = ChunkGeometryBuilder.buildTunnelChunkGeometry(engine, scene, materials, layout, lockedDoorStates, attachToScene = false)
        Triple(layout, built, seed)
    }.getOrElse { err ->
        Log.e(TAG, "Staging failed for chunk $coord: ${err.message}", err)
        null
    }

    private fun validateStagedChunks(): Boolean {
        if (stagedChunks.size < 9) return false
        val c00 = stagedChunks[ChunkCoord(0, 0)]?.second ?: return false
        val c0M1 = stagedChunks[ChunkCoord(0, -1)]?.second ?: return false
        if (c00.entities.isEmpty() || c00.colliders.isEmpty()) return false
        if (c0M1.entities.isEmpty() || c0M1.colliders.isEmpty()) return false
        return stagedChunks.entries.all { (coord, triple) ->
            val allExcluded = (0 until ChunkLayoutGenerator.GRID_DIM).all { gx ->
                (0 until ChunkLayoutGenerator.GRID_DIM).all { gz ->
                    ChunkLayoutGenerator.isCellExcluded(coord.cx, coord.cz, gx, gz)
                }
            }
            val noTrainOverlap = triple.second.colliders.none { TransitController.overlapsTrainSweptVolume(it) }
            if (!noTrainOverlap) {
                Log.e(TAG, "Staging rejected: chunk $coord overlaps train swept volume")
            }
            noTrainOverlap && (allExcluded || (triple.second.entities.isNotEmpty() && triple.second.colliders.isNotEmpty()))
        }
    }

    private fun clearStagedChunks() {
        stagingGeneration++
        stagedBuildQueue.clear()
        stagedAttachQueue.clear()
        stagingSwapStarted = false
        stagedChunks.values.forEach { (_, built, _) ->
            built.entities.forEach { item ->
                engine.destroyEntity(item.entity)
                EntityManager.get().destroy(item.entity)
                item.mesh.destroy(engine)
            }
        }
        stagedChunks.clear()
    }

    private fun loadTrainGlbModel(): Boolean {
        return runCatching {
            val buffer = MetroTrainAssetCache.getOrLoad(assetManager) ?: return false
            val rawBytes = ByteArray(buffer.remaining())
            buffer.get(rawBytes)
            buffer.clear()

            val provider = UbershaderProvider(engine)
            val loader = AssetLoader(engine, provider, EntityManager.get())
            val resLoader = ResourceLoader(engine)
            val parseStartNs = System.nanoTime()
            val asset = loader.createAsset(buffer) ?: run {
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                return false
            }

            resLoader.loadResources(asset)
            val gltfioParseMs = (System.nanoTime() - parseStartNs) / 1_000_000L
            asset.releaseSourceData()
            scene.addEntities(asset.entities)

            // metro_train.glb is authored at 1.0x uniform scale, centered at X=0/Z=0 with SueloInterior=0.1345 m.
            // Keep pivot offsets at 0 so ORIGIN_Y = -0.1345 seats the interior floor flush at y = 0.0 and
            // matches all extracted door/gangway submeshes in the exact same train-local frame.
            trainGlbRotY = 0f
            trainGlbScale = MetroTrainGeometrySpec.MODEL_SCALE
            trainGlbCenterX = 0f
            trainGlbMinY = 0f
            trainGlbCenterZ = 0f

            materialProvider = provider
            assetLoader = loader
            resourceLoader = resLoader
            trainGlbAsset = asset

            metroTrainDoors.attachAndBuild(asset, rawBytes, materials, renderAssembler, trainAttachedStatics)
            trainStaticColliders.addAll(MetroTrainGeometrySpec.buildTrainLocalStaticColliders())
            trainDoorColliders.addAll(MetroTrainGeometrySpec.buildTrainDoorColliders())
            trainColliderCache.invalidate()

            Log.i(TAG, "gltfio parsed metro_train.glb in ${gltfioParseMs}ms; ${MetroTrainAssetCache.debugSummary()}")
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to create FilamentAsset for metro_train.glb, using fallback", err)
            false
        }
    }

    private fun buildFallbackTrainPropsAndColliders() {
        trainStaticColliders.addAll(MetroTrainGeometrySpec.buildTrainLocalStaticColliders())
        trainDoorColliders.addAll(MetroTrainGeometrySpec.buildTrainDoorColliders())
        val consoleBodyMesh = MeshGenerator.buildSingleBox(engine, 1.90f, 1.08f, 0.72f, 0.6f)
        val consoleBodyEnt = createRenderable(consoleBodyMesh, materials.railMetalInstance, castShadows = true)
        trainAttachedStatics.add(
            TrainAttachedEntity(
                consoleBodyEnt, consoleBodyMesh,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_X,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_Y,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_Z
            )
        )
        val consoleScreenMesh = MeshGenerator.buildSingleBox(engine, 0.78f, 0.28f, 0.07f, 1.0f)
        val consoleScreenEnt = createRenderable(consoleScreenMesh, materials.fluorescentInstance, castShadows = false)
        trainAttachedStatics.add(
            TrainAttachedEntity(
                consoleScreenEnt, consoleScreenMesh,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_X,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_Y + 0.46,
                MetroTrainGeometrySpec.CMD_CONSOLE_POS_Z + 0.38
            )
        )
        trainColliderCache.invalidate()
    }

    private fun buildTransitPassingLights() {
        for (i in 0 until 8) {
            val mesh = MeshGenerator.buildSingleBox(engine, 0.16f, 0.30f, 1.8f, 1.0f)
            val entity = createRenderable(mesh, materials.emergencyLightInstance, castShadows = false)
            val sideX = if (i % 2 == 0) -7.4 else -1.34
            passingTunnelLights.add(WorldRenderEntity(entity, mesh, sideX, 2.25, 260.0, false))
        }
    }

    private fun applyCameraRelativeTransforms(camX: Double, camY: Double, camZ: Double, pose: TrainPose = currentTrainPose) {
        renderAssembler.applyAllTransforms(
            camX = camX, camY = camY, camZ = camZ, pose = pose,
            stationHiddenForCruise = stationHiddenForCruise,
            staticEntities = staticEntities,
            transitCaveModules = transitCaveModules,
            trainAttachedStatics = trainAttachedStatics,
            trainSlidingDoors = trainSlidingDoors,
            passingTunnelLights = passingTunnelLights,
            trainGlbAsset = trainGlbAsset,
            trainGlbRotY = trainGlbRotY,
            trainGlbScale = trainGlbScale,
            trainGlbCenterX = trainGlbCenterX,
            trainGlbMinY = trainGlbMinY,
            trainGlbCenterZ = trainGlbCenterZ,
            testModularPreview = testModularPreview,
            metroModularLining = metroModularLining,
            replaceableFloorEntities = replaceableFloorEntities,
            forEachStreamedEntity = streamer::forEachRenderEntity
        )
    }

    val trainExteriorFixSnapshot: com.example.world.render.TrainExteriorFixSnapshot
        get() = metroTrainDoors.snapshot()

    fun setTrainExteriorFixEnabled(enabled: Boolean): com.example.world.render.TrainExteriorFixSnapshot =
        metroTrainDoors.setEnabled(enabled)

    val trainGlassMode: com.example.world.render.TrainGlassMode
        get() = metroTrainDoors.glassMode

    fun cycleTrainGlassMode(): com.example.world.render.TrainGlassMode =
        metroTrainDoors.cycleGlassMode()

    fun setMetroLiningEnabled(enabled: Boolean): com.example.world.render.MetroLiningDebugSnapshot {
        metroModularLining.setLiningEnabled(enabled)
        syncReplaceableFloorAttachment()
        return metroModularLining.snapshot
    }

    fun ensureMetroLiningReadyForResume(): com.example.world.render.MetroLiningDebugSnapshot {
        metroModularLining.ensureReadyAndAttached(engineGeneration, stationHiddenForCruise)
        syncReplaceableFloorAttachment()
        return metroModularLining.snapshot
    }

    private fun syncReplaceableFloorAttachment() {
        val state = metroModularLining.lifecycleState(engineGeneration, stationHiddenForCruise)
        val decision = com.example.world.render.FloorVisibilityPolicy.decide(state)
        StationGeometryBuilder.setEntitiesAttached(scene, replaceableFloorEntities, decision.showProceduralFloor)
    }

    private fun createRenderable(mesh: GeneratedMesh, material: MaterialInstance, castShadows: Boolean): Int =
        renderAssembler.createRenderable(mesh, material, castShadows)

    fun destroy(onStep: ((String) -> Unit)? = null) {
        clearStagedChunks()
        onStep?.invoke(com.example.graphics.BackendSwitchBreadcrumb.STEP_DESTROY_TRAIN)
        trainSlidingDoors.forEach { (item, _) -> renderAssembler.destroyEntity(item.entity, item.mesh) }; trainSlidingDoors.clear()
        trainAttachedStatics.forEach { renderAssembler.destroyEntity(it.entity, it.mesh) }; trainAttachedStatics.clear()
        trainGlbAsset?.let { scene.removeEntities(it.entities); assetLoader?.destroyAsset(it) }
        trainGlbAsset = null
        metroTrainDoors.destroy()
        resourceLoader?.destroy(); resourceLoader = null
        assetLoader?.destroy(); assetLoader = null
        materialProvider?.destroy(); materialProvider = null
        onStep?.invoke(com.example.graphics.BackendSwitchBreadcrumb.STEP_DESTROY_LINING)
        metroModularLining.destroy()
        testModularPreview.destroy()
        onStep?.invoke(com.example.graphics.BackendSwitchBreadcrumb.STEP_DESTROY_WORLD)
        streamer.destroy()
        renderAssembler.destroyRenderEntities(staticEntities); staticEntities.clear()
        renderAssembler.destroyRenderEntities(replaceableFloorEntities); replaceableFloorEntities.clear()
        renderAssembler.destroyRenderEntities(transitCaveModules); transitCaveModules.clear()
        renderAssembler.destroyRenderEntities(passingTunnelLights); passingTunnelLights.clear()
        renderAssembler.destroy()
    }

    companion object {
        private const val TAG = "WorldChunkManager"
        const val CHUNK_SIZE = ChunkLayoutGenerator.CHUNK_SIZE
        const val TUNNEL_ORIGIN_X = ChunkLayoutGenerator.TUNNEL_ORIGIN_X
        const val TUNNEL_ORIGIN_Z = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z

        const val TRAIN_TARGET_WIDTH = (MetroTrainGeometrySpec.HALF_WIDTH_X * 2.0).toFloat()
        const val TRAIN_ORIGIN_X = MetroTrainGeometrySpec.ORIGIN_X
        const val TRAIN_ORIGIN_Y = MetroTrainGeometrySpec.ORIGIN_Y
        const val CAR_FLOOR_OFFSET_Y = MetroTrainGeometrySpec.FLOOR_OFFSET_Y
        const val TRAIN_HALF_LENGTH_Z = MetroTrainGeometrySpec.HALF_LENGTH_Z
        const val TRACK_CAVE_NORTH_INNER_Z = MetroTrainGeometrySpec.TRACK_CAVE_NORTH_INNER_Z
        const val TRANSIT_NOSE_SAFETY_MARGIN = MetroTrainGeometrySpec.TRANSIT_NOSE_SAFETY_MARGIN
        const val MAX_TRANSIT_NORTH_DISPLACEMENT = TransitController.MAX_TRANSIT_NORTH_DISPLACEMENT

        /** 8 measured R46 doorway bays per side (1.561 m wide). */
        val DOORWAY_BAYS_Z = MetroTrainGeometrySpec.DOORWAY_BAYS_Z
    }
}
