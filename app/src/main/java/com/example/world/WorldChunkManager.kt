package com.example.world

import android.content.res.AssetManager
import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.net.CoordinateFrame
import com.example.net.WorldProgressionState
import com.example.player.FirstPersonController
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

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

private data class StagedChunkData(
    val entities: List<WorldRenderEntity>,
    val colliders: List<AabbCollider>,
    val lightAnchors: List<Triple<Double, Double, Double>>
)

class WorldChunkManager(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: MaterialFactory,
    private val assetManager: AssetManager,
    initialSeed: Long = 0x554E4B4EL
) {
    var worldSeed: Long = initialSeed
        private set

    var progressionState: WorldProgressionState = WorldProgressionState()
        private set

    var isTransitMode: Boolean = false
        private set

    var doorsLocked: Boolean = false
        private set

    private var doorClosedFraction: Float = 0f
    private var transitTimer: Float = 0f
    private val transitDurationSeconds = 5.6f
    private var pendingSeed: Long = initialSeed

    // World-space colliders (station + streamed tunnels + optional closed platform door barrier)
    private val staticWorldColliders = ArrayList<AabbCollider>()
    private val dockedPlatformBarrierColliders = ArrayList<AabbCollider>()
    private val chunkColliders = LinkedHashMap<ChunkCoord, List<AabbCollider>>()

    // Train-local colliders (car walls, end bulkheads, seats, gangway, Car 1 console, animated doors)
    private val trainStaticColliders = ArrayList<AabbCollider>()
    private val trainDoorColliders = ArrayList<AabbCollider>()

    private val staticEntities = ArrayList<WorldRenderEntity>()
    private val chunkEntities = LinkedHashMap<ChunkCoord, List<WorldRenderEntity>>()

    // Staggered off-scene chunk staging during Transit
    private val stagedBuildQueue = ArrayDeque<ChunkCoord>()
    private val stagedChunks = LinkedHashMap<ChunkCoord, StagedChunkData>()
    private var stagedCommitted: Boolean = false

    private val trainAttachedStatics = ArrayList<TrainAttachedEntity>()
    private val trainSlidingDoors = ArrayList<Pair<TrainAttachedEntity, Double>>()
    private val passingTunnelLights = ArrayList<WorldRenderEntity>()

    private var materialProvider: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var trainGlbAsset: FilamentAsset? = null
    private var trainGlbCenterX: Float = 0f
    private var trainGlbMinY: Float = 0f
    private var trainGlbCenterZ: Float = 0f
    private var trainGlbRotY: Float = 0f
    private var trainGlbScale: Float = 1f
    private var trainTransitOffsetZ: Double = 0.0

    val stationLightAnchors = ArrayList<Triple<Double, Double, Double>>()
    val tunnelLightAnchors = LinkedHashMap<ChunkCoord, List<Triple<Double, Double, Double>>>()

    var trainSwayOffsetX: Float = 0f
        private set
    var trainSwayRollRad: Float = 0f
        private set

    val currentTrainPose: TrainPose
        get() = TrainPose(
            originX = TRAIN_ORIGIN_X,
            originY = if (trainGlbAsset != null) TRAIN_ORIGIN_Y else 0.0,
            originZ = trainTransitOffsetZ,
            yawRad = 0f,
            floorOffsetY = if (trainGlbAsset != null) CAR_FLOOR_OFFSET_Y else 0.0,
            swayOffsetX = trainSwayOffsetX,
            swayRollRad = trainSwayRollRad
        )

    private var lastStreamChunkX: Int = Int.MIN_VALUE
    private var lastStreamChunkZ: Int = Int.MIN_VALUE

    var topologyAuditReport: TopologyAuditReport = ChunkLayoutGenerator.verifyNeighborhood()
        private set

    init {
        logTopologyAudit(topologyAuditReport)
        if (!loadTrainGlbModel()) {
            buildFallbackTrainHq()
        }
        buildCentralMetroStation()
        buildTransitPassingLights()
        updateChunkStreaming(0.0, 0.0, forceRebuild = true)
    }

    private fun logTopologyAudit(report: TopologyAuditReport) {
        Log.i(
            TAG,
            "TopologyAudit(7x7, ${report.seedsTested} seeds): " +
                "edgeMismatches=${report.edgeMismatches}, " +
                "stationWallIntrusions=${report.stationWallIntrusions}, " +
                "eastPortalConnected=${report.eastPortalConnected}, " +
                "northPortalConnected=${report.northPortalConnected}, " +
                "orderInvariant=${report.orderInvariant}, " +
                "allPortalsReachable=${report.allPortalsReachable}"
        )
    }

    fun getWorldColliders(): List<AabbCollider> {
        val all = ArrayList<AabbCollider>(staticWorldColliders.size + 64)
        all.addAll(staticWorldColliders)
        if (doorsLocked) {
            all.addAll(dockedPlatformBarrierColliders)
        }
        chunkColliders.values.forEach { all.addAll(it) }
        return all
    }

    fun getTrainLocalColliders(): List<AabbCollider> {
        val all = ArrayList<AabbCollider>(trainStaticColliders.size + trainDoorColliders.size)
        all.addAll(trainStaticColliders)
        if (doorsLocked) {
            all.addAll(trainDoorColliders)
        }
        return all
    }

    fun canBoardOrExitTrain(): Boolean = !doorsLocked && !isTransitMode

    fun isAtDoorwayZ(localZ: Double): Boolean =
        DOORWAY_BAYS_Z.any { (zMin, zMax) -> localZ in (zMin - 0.10)..(zMax + 0.10) }

    fun sampleFloorHeight(worldX: Double, worldZ: Double): Double {
        if (trainGlbAsset == null) return 0.0
        val relZ = worldZ - trainTransitOffsetZ
        if (worldX in (TRAIN_ORIGIN_X - 1.95)..(TRAIN_ORIGIN_X + 2.08) && relZ in -19.2..19.2) {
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
            return controller.trainLocalZ <= -5.2
        }
        // Allow triggering right inside Car 1 doorway threshold so ensureSafeAboardForTransit can pull them in
        val lx = controller.worldX - TRAIN_ORIGIN_X
        val lz = controller.worldZ - trainTransitOffsetZ
        return lx in 1.60..2.55 && lz in -17.0..-14.8
    }

    fun toggleTransitMode(controller: FirstPersonController): Boolean {
        if (isTransitMode) return false
        if (!isInCar1ConsoleRange(controller)) return false

        controller.ensureSafeAboardForTransit(currentTrainPose)
        isTransitMode = true
        doorsLocked = true
        transitTimer = 0f
        pendingSeed = (worldSeed * 6364136223846793005L + 1442695040888963407L) xor System.nanoTime()

        // Queue all 9 chunks around Central Metro for staggered off-frame staging
        clearStagedChunks()
        stagedCommitted = false
        for (dx in -1..1) {
            for (dz in -1..1) {
                stagedBuildQueue.addLast(ChunkCoord(dx, dz))
            }
        }
        return true
    }

    fun update(dt: Float, playerWorldX: Double, playerWorldY: Double, playerWorldZ: Double): Boolean {
        var seedSwapped = false

        if (isTransitMode) {
            transitTimer += dt
            val progress = (transitTimer / transitDurationSeconds).coerceIn(0f, 1f)

            // 1. Animate sliding doors shut cleanly during first 0.65s
            doorClosedFraction = (transitTimer / 0.65f).coerceIn(0f, 1f)

            // 2. Smooth acceleration/deceleration North down the enclosed track tunnel & train sway,
            // strictly clamped inside the z = -76.0 track cave end wall (~56.0m clear headroom from docked nose -19.70m)
            val speedFactor = sin(progress * PI).toFloat().coerceIn(0f, 1f)
            trainSwayOffsetX = sin(transitTimer * 10.5f) * (0.011f * speedFactor + 0.002f)
            trainSwayRollRad = sin(transitTimer * 4.4f) * (0.009f * speedFactor)
            val safeMaxNorthDisp = min(
                MAX_TRANSIT_NORTH_DISPLACEMENT,
                (-TRACK_CAVE_NORTH_INNER_Z) - TRAIN_HALF_LENGTH_Z - TRANSIT_NOSE_SAFETY_MARGIN
            ).coerceAtLeast(0.0)
            trainTransitOffsetZ = -((speedFactor * speedFactor).toDouble() * safeMaxNorthDisp)

            // Animate passing emergency tunnel lights streaking past the train windows
            val loopSpan = 60.0
            passingTunnelLights.forEachIndexed { idx, lightMesh ->
                val baseZ = -24.0 + idx * 12.0
                val shiftedZ = ((baseZ + transitTimer * 30.0) % loopSpan) - 30.0
                lightMesh.worldZ = trainTransitOffsetZ + shiftedZ
            }

            // 3. Staggered chunk staging: build 1 destination chunk per frame while enclosed in transit
            if (stagedBuildQueue.isNotEmpty() && transitTimer > 0.55f) {
                val nextCoord = stagedBuildQueue.removeFirst()
                stagedChunks[nextCoord] = buildProceduralTunnelChunkData(nextCoord, pendingSeed, attachToScene = false)
            }

            // 4. Validate and atomically commit destination world once all 9 chunks are ready
            if (stagedBuildQueue.isEmpty() && !stagedCommitted && progress >= 0.68f) {
                if (validateStagedChunks()) {
                    commitStagedWorld()
                    stagedCommitted = true
                    seedSwapped = true
                }
            }

            // 5. Complete transit ONLY after destination chunks are validated and committed
            if (transitTimer >= transitDurationSeconds && stagedCommitted) {
                isTransitMode = false
                doorsLocked = false
                trainSwayOffsetX = 0f
                trainSwayRollRad = 0f
                trainTransitOffsetZ = 0.0
                passingTunnelLights.forEach { it.worldZ = 220.0 }
                progressionState = progressionState.copy(
                    completedTransits = progressionState.completedTransits + 1,
                    visitedChunkCount = progressionState.visitedChunkCount + chunkEntities.size
                )
            }
        } else {
            // Smoothly slide doors back open once docked and unlocked
            if (doorClosedFraction > 0f) {
                doorClosedFraction = (doorClosedFraction - dt / 0.65f).coerceIn(0f, 1f)
            }
            updateChunkStreaming(playerWorldX, playerWorldZ, forceRebuild = false)
        }

        // Update animated procedural sliding door positions
        trainSlidingDoors.forEach { (doorItem, closedCenterZ) ->
            // Slide smoothly out into adjacent wall pocket (+1.92m) when open
            doorItem.localZ = closedCenterZ + (1.0f - doorClosedFraction) * 1.92
        }

        applyCameraRelativeTransforms(playerWorldX, playerWorldY, playerWorldZ)
        return seedSwapped
    }

    private fun validateStagedChunks(): Boolean {
        if (stagedChunks.size < 9) return false
        val chunk00 = stagedChunks[ChunkCoord(0, 0)] ?: return false
        val chunk0M1 = stagedChunks[ChunkCoord(0, -1)] ?: return false
        if (chunk00.entities.isEmpty() || chunk00.colliders.isEmpty()) return false
        if (chunk0M1.entities.isEmpty() || chunk0M1.colliders.isEmpty()) return false
        return stagedChunks.entries.all { (coord, data) ->
            val allExcluded = (0 until ChunkLayoutGenerator.GRID_DIM).all { gx ->
                (0 until ChunkLayoutGenerator.GRID_DIM).all { gz ->
                    ChunkLayoutGenerator.isCellExcluded(coord.cx, coord.cz, gx, gz)
                }
            }
            allExcluded || (data.entities.isNotEmpty() && data.colliders.isNotEmpty())
        }
    }

    private fun commitStagedWorld() {
        chunkEntities.values.forEach { destroyRenderEntities(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        tunnelLightAnchors.clear()

        worldSeed = pendingSeed
        topologyAuditReport = ChunkLayoutGenerator.verifyNeighborhood(
            seeds = listOf(worldSeed, worldSeed xor 0x9E3779B97F4A7C15UL.toLong(), 0x13572468L)
        )
        logTopologyAudit(topologyAuditReport)

        stagedChunks.forEach { (coord, data) ->
            data.entities.forEach { scene.addEntity(it.entity) }
            chunkEntities[coord] = data.entities
            chunkColliders[coord] = data.colliders
            tunnelLightAnchors[coord] = data.lightAnchors
        }
        stagedChunks.clear()
        lastStreamChunkX = 0
        lastStreamChunkZ = 0
    }

    private fun clearStagedChunks() {
        stagedBuildQueue.clear()
        stagedChunks.values.forEach { data ->
            data.entities.forEach { item ->
                engine.destroyEntity(item.entity)
                EntityManager.get().destroy(item.entity)
                item.mesh.destroy(engine)
            }
        }
        stagedChunks.clear()
    }

    private fun loadTrainGlbModel(): Boolean {
        return runCatching {
            val bytes = assetManager.open("models/subway_car.glb").use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).apply {
                put(bytes)
                flip()
            }
            val provider = UbershaderProvider(engine)
            val loader = AssetLoader(engine, provider, EntityManager.get())
            val resLoader = ResourceLoader(engine)
            val asset = loader.createAsset(buffer) ?: run {
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                return false
            }

            resLoader.loadResources(asset)
            asset.releaseSourceData()
            scene.addEntities(asset.entities)

            // Object_7 is the merged SubwayCar_Door_Main doors; Object_6 is coplanar normal-less doorway sill quads.
            // Detach both cleanly so doorways are open and animated procedural steel doors handle transit lock.
            val mergedDoorEntities = asset.getEntitiesByName("Object_7")
            if (mergedDoorEntities.isNotEmpty()) {
                scene.removeEntities(mergedDoorEntities)
                Log.i(TAG, "Detached merged closed-door mesh Object_7 (${mergedDoorEntities.size} entities)")
            }
            val doorSillEntities = asset.getEntitiesByName("Object_6")
            if (doorSillEntities.isNotEmpty()) {
                scene.removeEntities(doorSillEntities)
            }

            // Disable self-shadow casting on thin double-sided glTF shells to eliminate diagonal spot-shadow acne;
            // world pillars and animated doors still cast shadows onto the train.
            val rm = engine.renderableManager
            for (entity in asset.entities) {
                val rInst = rm.getInstance(entity)
                if (rInst != 0) {
                    rm.setCastShadows(rInst, false)
                    rm.setReceiveShadows(rInst, true)
                }
            }

            val bbox = asset.boundingBox
            val center = bbox.center
            val half = bbox.halfExtent
            val rawSizeX = (half[0] * 2f).coerceAtLeast(0.05f)
            val rawSizeY = (half[1] * 2f).coerceAtLeast(0.05f)
            val rawSizeZ = (half[2] * 2f).coerceAtLeast(0.05f)

            val rawWidth: Float
            if (rawSizeX > rawSizeZ) {
                trainGlbRotY = (PI / 2.0).toFloat()
                rawWidth = rawSizeZ
            } else {
                trainGlbRotY = 0f
                rawWidth = rawSizeX
            }

            val widthScale = TRAIN_TARGET_WIDTH / rawWidth
            trainGlbScale = if (rawSizeY * widthScale > 7.5f) {
                7.2f / rawSizeY
            } else {
                widthScale
            }
            trainGlbCenterX = center[0]
            trainGlbMinY = center[1] - half[1]
            trainGlbCenterZ = center[2]

            materialProvider = provider
            assetLoader = loader
            resourceLoader = resLoader
            trainGlbAsset = asset

            val scaledHeight = rawSizeY * trainGlbScale
            val scaledLength = (if (rawSizeX > rawSizeZ) rawSizeX else rawSizeZ) * trainGlbScale
            val trainMaxY = TRAIN_ORIGIN_Y + scaledHeight
            val carFloorY = TRAIN_ORIGIN_Y + CAR_FLOOR_OFFSET_Y
            Log.i(
                TAG,
                "subway_car.glb audit: raw=(${rawSizeX}x${rawSizeY}x${rawSizeZ}), " +
                    "scaled=($TRAIN_TARGET_WIDTH x $scaledHeight x $scaledLength), carFloorY=$carFloorY, " +
                    "trainMaxY=$trainMaxY, ceilingClearance=${9.20 - trainMaxY}"
            )

            buildTrainInteriorPropsAndColliders()
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to load models/subway_car.glb, falling back to procedural car", err)
            false
        }
    }

    private fun buildTrainInteriorPropsAndColliders() {
        // 1. Procedural animated sliding doors (+X platform side) + fixed closed steel doors (-X wall side)
        // Positioned inside the wall cavity (lx = ±1.98, 6cm thick) so pocketed doors never Z-fight inner walls (1.87..1.92)
        DOORWAY_BAYS_Z.forEach { (zMin, zMax) ->
            val centerZ = (zMin + zMax) * 0.5
            val bayWidth = (zMax - zMin).toFloat() + 0.14f
            val platformDoorMesh = MeshGenerator.buildSingleBox(engine, 0.06f, 2.48f, bayWidth, 0.45f)
            val platformDoorEnt = createRenderable(platformDoorMesh, materials.railMetalInstance, castShadows = false)
            val attached = TrainAttachedEntity(platformDoorEnt, platformDoorMesh, 1.98, 1.78, centerZ + 1.92)
            trainSlidingDoors.add(attached to centerZ)

            val offSideDoorMesh = MeshGenerator.buildSingleBox(engine, 0.06f, 2.48f, bayWidth, 0.45f)
            val offSideDoorEnt = createRenderable(offSideDoorMesh, materials.railMetalInstance, castShadows = false)
            trainAttachedStatics.add(TrainAttachedEntity(offSideDoorEnt, offSideDoorMesh, -1.98, 1.78, centerZ))

            trainDoorColliders.add(AabbCollider(1.66, 2.08, zMin - 0.06, zMax + 0.06, "train_door_bay"))
        }

        // 2. Car 1 Transit Control Console at North bulkhead (localZ = -18.0)
        val consoleBodyMesh = MeshGenerator.buildSingleBox(engine, 1.90f, 1.08f, 0.72f, 0.6f)
        val consoleBodyEnt = createRenderable(consoleBodyMesh, materials.railMetalInstance, castShadows = true)
        trainAttachedStatics.add(TrainAttachedEntity(consoleBodyEnt, consoleBodyMesh, 0.0, 1.08, -18.0))

        val consoleScreenMesh = MeshGenerator.buildSingleBox(engine, 0.78f, 0.28f, 0.07f, 1.0f)
        val consoleScreenEnt = createRenderable(consoleScreenMesh, materials.fluorescentInstance, castShadows = false)
        trainAttachedStatics.add(TrainAttachedEntity(consoleScreenEnt, consoleScreenMesh, 0.0, 1.54, -17.62))

        // 3. Train-local collision boundaries aligned to 4.25m x 39.4m subway_car.glb (interior width ~3.74m)
        // Left (-X) continuous carriage wall & Right (+X) wall segments around the 4 open 1.80m doorways
        trainStaticColliders.add(AabbCollider(-2.10, -1.75, -19.20, 19.20, "train_west_wall"))
        trainStaticColliders.add(AabbCollider(1.75, 2.10, -19.20, -16.87, "train_east_seg1"))
        trainStaticColliders.add(AabbCollider(1.75, 2.10, -14.99, -4.90, "train_east_seg2"))
        trainStaticColliders.add(AabbCollider(1.75, 2.10, -3.03, 3.03, "train_east_seg3"))
        trainStaticColliders.add(AabbCollider(1.75, 2.10, 4.90, 14.99, "train_east_seg4"))
        trainStaticColliders.add(AabbCollider(1.75, 2.10, 16.87, 19.20, "train_east_seg5"))

        // North Car 1 bulkhead + Transit Console & South Car 2 bulkhead
        trainStaticColliders.add(AabbCollider(-1.85, 1.85, -19.20, -17.55, "train_car1_console"))
        trainStaticColliders.add(AabbCollider(-1.85, 1.85, 18.45, 19.20, "train_car2_bulkhead"))

        // Longitudinal passenger seats (leaving spacious 2.16m-wide center aisle for 8 players)
        trainStaticColliders.add(AabbCollider(-1.76, -1.08, -14.70, -5.20, "train_seat_w_n"))
        trainStaticColliders.add(AabbCollider(1.08, 1.76, -14.70, -5.20, "train_seat_e_n"))
        trainStaticColliders.add(AabbCollider(-1.76, -1.08, 5.20, 14.70, "train_seat_w_s"))
        trainStaticColliders.add(AabbCollider(1.08, 1.76, 5.20, 14.70, "train_seat_e_s"))

        // Center accordion gangway narrowing (z in [-1.10, 1.10], 1.92m clear walkway)
        trainStaticColliders.add(AabbCollider(-1.80, -0.96, -1.10, 1.10, "train_gangway_w"))
        trainStaticColliders.add(AabbCollider(0.96, 1.80, -1.10, 1.10, "train_gangway_e"))
    }

    private fun applyCameraRelativeTransforms(camX: Double, camY: Double, camZ: Double) {
        val tm = engine.transformManager
        val matrix = FloatArray(16)
        val pose = currentTrainPose

        fun updateWorldEntity(item: WorldRenderEntity) {
            val inst = tm.getInstance(item.entity)
            if (inst == 0) return
            val relX = (item.worldX - camX).toFloat()
            val relY = (item.worldY - camY).toFloat()
            val relZ = (item.worldZ - camZ).toFloat()
            setTranslationMatrix(matrix, relX, relY, relZ)
            tm.setTransform(inst, matrix)
        }

        fun updateTrainAttached(item: TrainAttachedEntity) {
            val inst = tm.getInstance(item.entity)
            if (inst == 0) return
            val c = cos(pose.yawRad.toDouble())
            val s = sin(pose.yawRad.toDouble())
            val wx = pose.originX + c * item.localX + s * item.localZ
            val wz = pose.originZ - s * item.localX + c * item.localZ
            val relX = (wx - camX).toFloat() + pose.swayOffsetX
            val relY = (pose.originY + item.localY - camY).toFloat()
            val relZ = (wz - camZ).toFloat()
            setYawTranslationMatrix(matrix, relX, relY, relZ, pose.yawRad)
            tm.setTransform(inst, matrix)
        }

        trainGlbAsset?.let { asset ->
            val rootInst = tm.getInstance(asset.root)
            if (rootInst != 0) {
                val tx = (pose.originX - camX).toFloat() + pose.swayOffsetX
                val ty = (pose.originY - camY).toFloat()
                val tz = (pose.originZ - camZ).toFloat()
                setTrainTransformMatrix(
                    out = matrix,
                    tx = tx,
                    ty = ty,
                    tz = tz,
                    rotY = trainGlbRotY + pose.yawRad,
                    scale = trainGlbScale,
                    pivotX = -trainGlbCenterX,
                    pivotY = -trainGlbMinY,
                    pivotZ = -trainGlbCenterZ
                )
                tm.setTransform(rootInst, matrix)
            }
        }

        staticEntities.forEach { updateWorldEntity(it) }
        trainAttachedStatics.forEach { updateTrainAttached(it) }
        trainSlidingDoors.forEach { (doorItem, _) -> updateTrainAttached(doorItem) }
        passingTunnelLights.forEach { updateWorldEntity(it) }
        chunkEntities.values.forEach { list ->
            list.forEach { updateWorldEntity(it) }
        }
    }

    private fun updateChunkStreaming(playerX: Double, playerZ: Double, forceRebuild: Boolean) {
        val currentCx = floor((playerX - TUNNEL_ORIGIN_X) / CHUNK_SIZE).toInt()
        val currentCz = floor((playerZ - TUNNEL_ORIGIN_Z) / CHUNK_SIZE).toInt()

        if (!forceRebuild && currentCx == lastStreamChunkX && currentCz == lastStreamChunkZ) {
            return
        }
        lastStreamChunkX = currentCx
        lastStreamChunkZ = currentCz

        val desiredChunks = HashSet<ChunkCoord>()
        for (dx in -1..1) {
            for (dz in -1..1) {
                desiredChunks.add(ChunkCoord(currentCx + dx, currentCz + dz))
            }
        }

        val iterator = chunkEntities.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (forceRebuild || entry.key !in desiredChunks) {
                destroyRenderEntities(entry.value)
                chunkColliders.remove(entry.key)
                tunnelLightAnchors.remove(entry.key)
                iterator.remove()
            }
        }

        for (coord in desiredChunks) {
            if (coord !in chunkEntities) {
                val data = buildProceduralTunnelChunkData(coord, worldSeed, attachToScene = true)
                chunkEntities[coord] = data.entities
                chunkColliders[coord] = data.colliders
                tunnelLightAnchors[coord] = data.lightAnchors
            }
        }
    }

    private fun buildFallbackTrainHq() {
        val metalBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()

        floorBatch.addBox(-3.90f, -0.10f, 0f, 4.25f, 0.20f, 38.0f, 0.45f)
        metalBatch.addBox(-3.90f, 3.65f, 0f, 4.25f, 0.20f, 38.0f, 0.45f)
        metalBatch.addBox(-3.90f, 1.78f, 19.0f, 4.25f, 3.55f, 0.22f, 0.5f)
        metalBatch.addBox(-3.90f, 1.78f, -19.0f, 4.25f, 3.55f, 0.22f, 0.5f)
        metalBatch.addBox(-6.02f, 1.78f, 0f, 0.20f, 3.55f, 38.0f, 0.5f)
        lightBatch.addBox(-3.90f, 3.52f, -12.0f, 0.28f, 0.06f, 2.6f, 1.0f)
        lightBatch.addBox(-3.90f, 3.52f, 0.0f, 0.28f, 0.06f, 2.6f, 1.0f)
        lightBatch.addBox(-3.90f, 3.52f, 12.0f, 0.28f, 0.06f, 2.6f, 1.0f)

        addStaticBatch(metalBatch, materials.rustedMetalInstance, castShadows = true)
        addStaticBatch(floorBatch, materials.concreteFloorInstance, castShadows = false)
        addStaticBatch(lightBatch, materials.emergencyLightInstance, castShadows = false)
        buildTrainInteriorPropsAndColliders()
    }

    private fun buildCentralMetroStation() {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val railBatch = MeshBatchBuilder()
        val fluorescentBatch = MeshBatchBuilder()
        val emergencyBatch = MeshBatchBuilder()

        // 1. VAST Multi-Player Station Concourse Floor: x in [-1.5, 42.5] (44m wide), z in [-36.0, 36.0] (72m long), top y = 0.0
        floorBatch.addBox(20.5f, -0.15f, 0f, 44.0f, 0.30f, 72.0f, 0.32f)

        // Recessed platform concrete overhang wall at x = -1.50, leaving a true 27.5cm gap to train side (x = -1.775)
        concreteBatch.addBox(-1.62f, -0.39f, 0f, 0.24f, 0.78f, 72.0f, 0.5f)
        railBatch.addBox(-1.46f, 0.005f, 0f, 0.10f, 0.02f, 72.0f, 0.8f)

        // 2. Cavernous Subterranean Track Pit & Ribbed Cave Tunnel Structure (x in [-12.5, -1.5], z in [-76.0, 76.0])
        // Track bed floor (y_top = -0.78) & heavy outer cave retaining wall (x = -12.5)
        concreteBatch.addBox(-7.0f, -0.93f, 0f, 11.2f, 0.30f, 152.0f, 0.32f)
        concreteBatch.addBox(-12.5f, 4.20f, 0f, 0.60f, 10.60f, 152.0f, 0.28f)

        // North & South Track Tunnel Cave Enclosures (beyond station ends z < -36 and z > +36)
        concreteBatch.addBox(-1.5f, 3.40f, -56.0f, 0.45f, 8.60f, 40.0f, 0.3f)
        concreteBatch.addBox(-1.5f, 3.40f, 56.0f, 0.45f, 8.60f, 40.0f, 0.3f)
        concreteBatch.addBox(-7.0f, 7.10f, -56.0f, 11.4f, 0.50f, 40.0f, 0.3f)
        concreteBatch.addBox(-7.0f, 7.10f, 56.0f, 11.4f, 0.50f, 40.0f, 0.3f)
        concreteBatch.addBox(-7.0f, 3.40f, -76.0f, 11.4f, 8.60f, 0.60f, 0.3f)
        concreteBatch.addBox(-7.0f, 3.40f, 76.0f, 11.4f, 8.60f, 0.60f, 0.3f)

        // Ribbed Tunnel Cave Arches, Buttresses & Signal Lights along the entire 144m track cavern (both North/Right & South/Left)
        for (rz in -72..72 step 6) {
            val fz = rz.toFloat()
            // Heavy vertical cave rib column & sloped upper haunch on -X cave wall
            concreteBatch.addBox(-11.7f, 4.20f, fz, 1.10f, 9.80f, 0.85f, 0.4f)
            concreteBatch.addBox(-10.4f, 7.90f, fz, 2.20f, 1.60f, 0.85f, 0.4f)
            concreteBatch.addBox(-11.4f, 0.45f, fz, 1.60f, 2.40f, 1.05f, 0.4f)

            // Overhead ribbed cave arch beam spanning across the track shaft
            val beamY = if (rz < -36 || rz > 36) 6.55f else 8.65f
            concreteBatch.addBox(-7.0f, beamY, fz, 11.0f, 0.75f, 0.75f, 0.4f)

            // Deep tunnel bore portal columns & emergency red/amber signals beyond platform ends
            if (rz < -36 || rz > 36) {
                concreteBatch.addBox(-1.95f, 3.40f, fz, 0.65f, 7.20f, 0.80f, 0.4f)
                if (rz % 12 == 0) {
                    emergencyBatch.addBox(-11.05f, 2.60f, fz, 0.14f, 0.42f, 0.24f, 1.0f)
                }
            }
        }

        // Trackside heavy conduits running full 148m along -X cave wall & ceiling
        pipeBatch.addCylinder(-11.05f, 5.20f, 0f, 0.22f, 148.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(-11.05f, 4.55f, 0f, 0.14f, 148.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(-7.0f, 6.05f, -56.0f, 0.16f, 40.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(-7.0f, 6.05f, 56.0f, 0.16f, 40.0f, Axis.Z, 8, 0.4f)

        // Steel railway tracks centered beneath TRAIN_ORIGIN_X = -3.90 (top at y = -0.56)
        railBatch.addBox(-4.84f, -0.67f, 0f, 0.12f, 0.22f, 148.0f, 1.0f)
        railBatch.addBox(-2.96f, -0.67f, 0f, 0.12f, 0.22f, 148.0f, 1.0f)
        for (zTie in -72..72 step 2) {
            concreteBatch.addBox(-3.90f, -0.73f, zTie.toFloat(), 3.0f, 0.10f, 0.30f, 0.8f)
        }

        // 3. Vaulted Concourse Roof Slab (9.20m ceiling!) & Transverse Structural Roof Girders
        concreteBatch.addBox(15.0f, 9.45f, 0f, 56.0f, 0.50f, 72.0f, 0.25f)
        for (gz in -36..36 step 12) {
            concreteBatch.addBox(20.5f, 8.75f, gz.toFloat(), 44.0f, 0.90f, 0.85f, 0.35f)
        }

        // 4. Vast Outer Tiled Concourse Walls (9.20m tall) with Bulkhead Collars (6.0 x 4.8m -> 4.4 x 3.6m)
        // East Station Tiled Wall (x = 42.5) with East Tunnel Portal (z in [-2.2, 2.2], height 3.6m)
        tileBatch.addBox(42.68f, 4.60f, -19.5f, 0.36f, 9.20f, 33.0f, 0.35f)
        tileBatch.addBox(42.68f, 4.60f, 19.5f, 0.36f, 9.20f, 33.0f, 0.35f)
        tileBatch.addBox(42.68f, 7.00f, 0f, 0.36f, 4.40f, 6.0f, 0.35f)
        // East Portal concrete cheek walls (0.8m each side) + 1.2m lintel header + rusted-metal trim collar
        concreteBatch.addBox(42.55f, 4.20f, 0f, 0.70f, 1.20f, 6.0f, 0.4f)
        concreteBatch.addBox(42.55f, 1.80f, -2.60f, 0.70f, 3.60f, 0.80f, 0.4f)
        concreteBatch.addBox(42.55f, 1.80f, 2.60f, 0.70f, 3.60f, 0.80f, 0.4f)
        pipeBatch.addBox(42.55f, 1.80f, -2.25f, 0.76f, 3.60f, 0.12f, 0.5f)
        pipeBatch.addBox(42.55f, 1.80f, 2.25f, 0.76f, 3.60f, 0.12f, 0.5f)
        pipeBatch.addBox(42.55f, 3.65f, 0f, 0.76f, 0.14f, 4.62f, 0.5f)

        // North Station Wall (z = -36.0) with North Tunnel Portal (x in [17.8, 22.2], height 3.6m)
        tileBatch.addBox(7.75f, 4.60f, -36.18f, 18.5f, 9.20f, 0.36f, 0.35f)
        tileBatch.addBox(32.75f, 4.60f, -36.18f, 19.5f, 9.20f, 0.36f, 0.35f)
        tileBatch.addBox(20.0f, 7.00f, -36.18f, 6.0f, 4.40f, 0.36f, 0.35f)
        // North Portal concrete cheek walls (0.8m each side) + 1.2m lintel header + rusted-metal trim collar
        concreteBatch.addBox(20.0f, 4.20f, -36.05f, 6.0f, 1.20f, 0.70f, 0.4f)
        concreteBatch.addBox(17.40f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f)
        concreteBatch.addBox(22.60f, 1.80f, -36.05f, 0.80f, 3.60f, 0.70f, 0.4f)
        pipeBatch.addBox(17.75f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f)
        pipeBatch.addBox(22.25f, 1.80f, -36.05f, 0.12f, 3.60f, 0.76f, 0.5f)
        pipeBatch.addBox(20.0f, 3.65f, -36.05f, 4.62f, 0.14f, 0.76f, 0.5f)

        // Wrapped Station North Portal Connector Corridor (x = 20.0, z = -36.0 -> (20.0, -48.0) -> (42.5, -48.0))
        // Meets Chunk(0, -1) cell (0, 3) West portal at (x = 42.5, z = -48.0) flush and clear of the track cave.
        addTunnelSegment(
            cx = 20.0f, cz = -40.9f, length = 9.8f, alongZ = true, halfW = 2.2f,
            floorBatch = floorBatch, concreteBatch = concreteBatch,
            tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = fluorescentBatch,
            colliders = staticWorldColliders, lights = stationLightAnchors,
            originWorldX = 0.0, originWorldZ = 0.0,
            openNorth = true, openSouth = true, openEast = false, openWest = false
        )
        addTunnelCellNode(
            localX = 20.0f, localZ = -48.0f, cellSize = 4.4f, halfW = 2.2f,
            openN = false, openS = true, openW = false, openE = true,
            floorBatch = floorBatch, concreteBatch = concreteBatch,
            tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = fluorescentBatch,
            colliders = staticWorldColliders, lights = stationLightAnchors,
            chunkOriginX = 0.0, chunkOriginZ = 0.0
        )
        addTunnelSegment(
            cx = 32.35f, cz = -48.0f, length = 20.3f, alongZ = false, halfW = 2.2f,
            floorBatch = floorBatch, concreteBatch = concreteBatch,
            tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = fluorescentBatch,
            colliders = staticWorldColliders, lights = stationLightAnchors,
            originWorldX = 0.0, originWorldZ = 0.0,
            openNorth = false, openSouth = false, openEast = true, openWest = true
        )

        // South Station Wall (z = 36.0)
        tileBatch.addBox(20.5f, 4.60f, 36.18f, 44.0f, 9.20f, 0.36f, 0.35f)

        // 5. Monumental Concourse Pillars (widely spaced 15m across X, 12m along Z)
        val pillarZPositions = listOf(-24.0f, -12.0f, 0.0f, 12.0f, 24.0f)
        for (pz in pillarZPositions) {
            for (px in listOf(11.5f, 27.5f)) {
                concreteBatch.addBox(px, 4.60f, pz, 1.15f, 9.20f, 1.15f, 0.45f)
                concreteBatch.addBox(px, 0.35f, pz, 1.45f, 0.70f, 1.45f, 0.45f)
                concreteBatch.addBox(px, 8.70f, pz, 1.55f, 0.70f, 1.55f, 0.45f)
                staticWorldColliders.add(
                    AabbCollider(px - 0.72, px + 0.72, pz - 0.72, pz + 0.72, "pillar")
                )
            }
        }

        // Concourse Bench/Planter Islands (landmarks in the vast 44m x 72m hall)
        for (bz in listOf(-18.0f, 18.0f)) {
            concreteBatch.addBox(19.5f, 0.50f, bz, 1.4f, 1.0f, 6.0f, 0.5f)
            staticWorldColliders.add(AabbCollider(18.8, 20.2, bz - 3.0, bz + 3.0, "concourse_island"))
        }

        // 6. Overhead Industrial Pipes & Conduits across the 9.2m ceiling
        pipeBatch.addCylinder(3.2f, 8.20f, 0f, 0.20f, 71.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(3.9f, 8.38f, 0f, 0.13f, 71.0f, Axis.Z, 8, 0.4f)
        pipeBatch.addCylinder(39.8f, 8.10f, 0f, 0.22f, 71.0f, Axis.Z, 10, 0.4f)
        pipeBatch.addCylinder(20.5f, 8.45f, -24.0f, 0.16f, 43.0f, Axis.X, 8, 0.4f)
        pipeBatch.addCylinder(20.5f, 8.45f, 24.0f, 0.16f, 43.0f, Axis.X, 8, 0.4f)

        // 7. Overhead Fluorescent Tube Fixtures + Light Anchors distributed across the vast hall & track apron
        val lightPositions = listOf(
            Triple(5.0, 8.55, -24.0),
            Triple(5.0, 8.55, -8.0),
            Triple(5.0, 8.55, 8.0),
            Triple(5.0, 8.55, 24.0),
            Triple(19.5, 8.55, -24.0),
            Triple(19.5, 8.55, -8.0),
            Triple(19.5, 8.55, 8.0),
            Triple(19.5, 8.55, 24.0),
            Triple(35.0, 8.55, -16.0),
            Triple(35.0, 8.55, 0.0),
            Triple(35.0, 8.55, 16.0),
            Triple(-1.5, 6.20, -16.0),
            Triple(-1.5, 6.20, 0.0),
            Triple(-1.5, 6.20, 16.0)
        )
        lightPositions.forEach { (lx, ly, lz) ->
            fluorescentBatch.addBox(lx.toFloat(), ly.toFloat(), lz.toFloat(), 0.28f, 0.10f, 3.2f, 1.0f)
            pipeBatch.addBox(lx.toFloat(), (ly + 0.10).toFloat(), lz.toFloat(), 0.42f, 0.10f, 3.4f, 0.8f)
            val anchorY = if (lx < 0.0) ly - 1.2 else ly - 1.8
            stationLightAnchors.add(Triple(lx, anchorY, lz))
        }

        addStaticBatch(concreteBatch, materials.concreteInstance, castShadows = true)
        addStaticBatch(floorBatch, materials.concreteFloorInstance, castShadows = false)
        addStaticBatch(tileBatch, materials.tileWallInstance, castShadows = true)
        addStaticBatch(pipeBatch, materials.rustedMetalInstance, castShadows = true)
        addStaticBatch(railBatch, materials.railMetalInstance, castShadows = false)
        addStaticBatch(fluorescentBatch, materials.fluorescentInstance, castShadows = false)
        addStaticBatch(emergencyBatch, materials.emergencyLightInstance, castShadows = false)

        // Segmented Platform-Edge Colliders at x = -1.50 leaving 4 wide 1.80m doorway gaps
        staticWorldColliders.add(AabbCollider(-1.82, -1.48, -36.20, -16.87, "platform_edge_1"))
        staticWorldColliders.add(AabbCollider(-1.82, -1.48, -14.99, -4.90, "platform_edge_2"))
        staticWorldColliders.add(AabbCollider(-1.82, -1.48, -3.03, 3.03, "platform_edge_3"))
        staticWorldColliders.add(AabbCollider(-1.82, -1.48, 4.90, 14.99, "platform_edge_4"))
        staticWorldColliders.add(AabbCollider(-1.82, -1.48, 16.87, 36.20, "platform_edge_5"))

        // Platform doorway barriers active only when Transit doors are locked
        DOORWAY_BAYS_Z.forEach { (zMin, zMax) ->
            dockedPlatformBarrierColliders.add(AabbCollider(-1.82, -1.48, zMin - 0.06, zMax + 0.06, "platform_door_lock"))
        }

        // East wall around East Tunnel Portal (z in -2.2..2.2) + cheek wall colliders
        staticWorldColliders.add(AabbCollider(42.20, 42.90, -36.20, -2.20, "station_east_n"))
        staticWorldColliders.add(AabbCollider(42.20, 42.90, 2.20, 36.20, "station_east_s"))
        // North wall around North Tunnel Portal (x in 17.8..22.2) + cheek wall colliders
        staticWorldColliders.add(AabbCollider(-1.80, 17.80, -36.40, -35.70, "station_north_w"))
        staticWorldColliders.add(AabbCollider(22.20, 42.90, -36.40, -35.70, "station_north_e"))
        // South wall
        staticWorldColliders.add(AabbCollider(-1.80, 42.90, 35.80, 36.40, "station_south"))
    }

    private fun buildTransitPassingLights() {
        for (i in 0 until 8) {
            val mesh = MeshGenerator.buildSingleBox(engine, 0.16f, 0.30f, 1.8f, 1.0f)
            val entity = createRenderable(mesh, materials.emergencyLightInstance, castShadows = false)
            val sideX = if (i % 2 == 0) -7.4 else -0.4
            passingTunnelLights.add(WorldRenderEntity(entity, mesh, sideX, 2.25, 260.0, false))
        }
    }

    private fun buildProceduralTunnelChunkData(
        coord: ChunkCoord,
        seed: Long,
        attachToScene: Boolean
    ): StagedChunkData {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()

        val colliders = ArrayList<AabbCollider>()
        val lights = ArrayList<Triple<Double, Double, Double>>()

        // Layer A: Pure-Kotlin deterministic chunk layout
        val layout = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
        val chunkOriginX = layout.chunkOriginX
        val chunkOriginZ = layout.chunkOriginZ

        // Layer B: Filament mesh & AABB collider emission strictly matching generated topology
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                val cell = layout.getCell(gx, gz)
                if (!cell.isActive) continue
                addTunnelCellNode(
                    localX = cell.localCenterX.toFloat(),
                    localZ = cell.localCenterZ.toFloat(),
                    cellSize = ChunkLayoutGenerator.CELL_SIZE.toFloat(),
                    halfW = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat(),
                    openN = cell.openN,
                    openS = cell.openS,
                    openW = cell.openW,
                    openE = cell.openE,
                    floorBatch = floorBatch,
                    concreteBatch = concreteBatch,
                    tileBatch = tileBatch,
                    pipeBatch = pipeBatch,
                    lightBatch = lightBatch,
                    colliders = colliders,
                    lights = lights,
                    chunkOriginX = chunkOriginX,
                    chunkOriginZ = chunkOriginZ
                )
            }
        }

        val spawned = ArrayList<WorldRenderEntity>()
        fun emitBatch(batch: MeshBatchBuilder, mat: MaterialInstance, castShadows: Boolean) {
            if (batch.isEmpty) return
            val mesh = batch.build(engine)
            val entity = createRenderable(mesh, mat, castShadows, addToScene = attachToScene)
            spawned.add(WorldRenderEntity(entity, mesh, chunkOriginX, 0.0, chunkOriginZ, castShadows))
        }

        emitBatch(floorBatch, materials.concreteFloorInstance, false)
        emitBatch(concreteBatch, materials.concreteInstance, true)
        emitBatch(tileBatch, materials.tileWallInstance, true)
        emitBatch(pipeBatch, materials.rustedMetalInstance, true)
        emitBatch(lightBatch, materials.fluorescentInstance, false)

        return StagedChunkData(spawned, colliders, lights)
    }

    private fun addTunnelSegment(
        cx: Float,
        cz: Float,
        length: Float,
        alongZ: Boolean,
        halfW: Float,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>,
        originWorldX: Double,
        originWorldZ: Double,
        openNorth: Boolean,
        openSouth: Boolean,
        openEast: Boolean,
        openWest: Boolean
    ) {
        val h = 3.6f
        val wallThick = 0.35f
        val width = halfW * 2f

        if (alongZ) {
            floorBatch.addBox(cx, -0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f)
            concreteBatch.addBox(cx, h + 0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f)
            if (!openWest) {
                tileBatch.addBox(cx - halfW - wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - halfW - wallThick,
                        originWorldX + cx - halfW,
                        originWorldZ + cz - length * 0.5,
                        originWorldZ + cz + length * 0.5,
                        "tunnel_w"
                    )
                )
            }
            if (!openEast) {
                tileBatch.addBox(cx + halfW + wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx + halfW,
                        originWorldX + cx + halfW + wallThick,
                        originWorldZ + cz - length * 0.5,
                        originWorldZ + cz + length * 0.5,
                        "tunnel_e"
                    )
                )
            }
            pipeBatch.addCylinder(cx - halfW + 0.25f, h - 0.35f, cz, 0.11f, length, Axis.Z, 8, 0.5f)
            lightBatch.addBox(cx, h - 0.05f, cz, 0.20f, 0.06f, 1.8f, 1.0f)
            lights.add(Triple(originWorldX + cx, h - 0.45, originWorldZ + cz))
        } else {
            floorBatch.addBox(cx, -0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f)
            concreteBatch.addBox(cx, h + 0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f)
            if (!openNorth) {
                tileBatch.addBox(cx, h * 0.5f, cz - halfW - wallThick * 0.5f, length, h, wallThick, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - length * 0.5,
                        originWorldX + cx + length * 0.5,
                        originWorldZ + cz - halfW - wallThick,
                        originWorldZ + cz - halfW,
                        "tunnel_n"
                    )
                )
            }
            if (!openSouth) {
                tileBatch.addBox(cx, h * 0.5f, cz + halfW + wallThick * 0.5f, length, h, wallThick, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - length * 0.5,
                        originWorldX + cx + length * 0.5,
                        originWorldZ + cz + halfW,
                        originWorldZ + cz + halfW + wallThick,
                        "tunnel_s"
                    )
                )
            }
            pipeBatch.addCylinder(cx, h - 0.35f, cz - halfW + 0.25f, 0.11f, length, Axis.X, 8, 0.5f)
            lightBatch.addBox(cx, h - 0.05f, cz, 1.8f, 0.06f, 0.20f, 1.0f)
            lights.add(Triple(originWorldX + cx, h - 0.45, originWorldZ + cz))
        }
    }

    private fun addTunnelCellNode(
        localX: Float,
        localZ: Float,
        cellSize: Float,
        halfW: Float,
        openN: Boolean,
        openS: Boolean,
        openW: Boolean,
        openE: Boolean,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>,
        chunkOriginX: Double,
        chunkOriginZ: Double
    ) {
        val h = 3.6f
        val wallThick = 0.35f
        val armLen = (cellSize * 0.5f) - halfW

        floorBatch.addBox(localX, -0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        concreteBatch.addBox(localX, h + 0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        lightBatch.addBox(localX, h - 0.05f, localZ, 0.8f, 0.06f, 0.8f, 1.0f)
        lights.add(Triple(chunkOriginX + localX, h - 0.45, chunkOriginZ + localZ))

        if (!openN) {
            tileBatch.addBox(localX, h * 0.5f, localZ - halfW - wallThick * 0.5f, halfW * 2f, h, wallThick, 0.4f)
            colliders.add(
                AabbCollider(
                    chunkOriginX + localX - halfW,
                    chunkOriginX + localX + halfW,
                    chunkOriginZ + localZ - halfW - wallThick,
                    chunkOriginZ + localZ - halfW
                )
            )
        } else {
            addTunnelSegment(
                localX, localZ - halfW - armLen * 0.5f, armLen, alongZ = true, halfW = halfW,
                floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch,
                colliders, lights, chunkOriginX, chunkOriginZ,
                openNorth = true, openSouth = true, openEast = false, openWest = false
            )
        }

        if (!openS) {
            tileBatch.addBox(localX, h * 0.5f, localZ + halfW + wallThick * 0.5f, halfW * 2f, h, wallThick, 0.4f)
            colliders.add(
                AabbCollider(
                    chunkOriginX + localX - halfW,
                    chunkOriginX + localX + halfW,
                    chunkOriginZ + localZ + halfW,
                    chunkOriginZ + localZ + halfW + wallThick
                )
            )
        } else {
            addTunnelSegment(
                localX, localZ + halfW + armLen * 0.5f, armLen, alongZ = true, halfW = halfW,
                floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch,
                colliders, lights, chunkOriginX, chunkOriginZ,
                openNorth = true, openSouth = true, openEast = false, openWest = false
            )
        }

        if (!openW) {
            tileBatch.addBox(localX - halfW - wallThick * 0.5f, h * 0.5f, localZ, wallThick, h, halfW * 2f, 0.4f)
            colliders.add(
                AabbCollider(
                    chunkOriginX + localX - halfW - wallThick,
                    chunkOriginX + localX - halfW,
                    chunkOriginZ + localZ - halfW,
                    chunkOriginZ + localZ + halfW
                )
            )
        } else {
            addTunnelSegment(
                localX - halfW - armLen * 0.5f, localZ, armLen, alongZ = false, halfW = halfW,
                floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch,
                colliders, lights, chunkOriginX, chunkOriginZ,
                openNorth = false, openSouth = false, openEast = true, openWest = true
            )
        }

        if (!openE) {
            tileBatch.addBox(localX + halfW + wallThick * 0.5f, h * 0.5f, localZ, wallThick, h, halfW * 2f, 0.4f)
            colliders.add(
                AabbCollider(
                    chunkOriginX + localX + halfW,
                    chunkOriginX + localX + halfW + wallThick,
                    chunkOriginZ + localZ - halfW,
                    chunkOriginZ + localZ + halfW
                )
            )
        } else {
            addTunnelSegment(
                localX + halfW + armLen * 0.5f, localZ, armLen, alongZ = false, halfW = halfW,
                floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch,
                colliders, lights, chunkOriginX, chunkOriginZ,
                openNorth = false, openSouth = false, openEast = true, openWest = true
            )
        }
    }

    private fun addStaticBatch(
        batch: MeshBatchBuilder,
        material: MaterialInstance,
        castShadows: Boolean
    ) {
        if (batch.isEmpty) return
        val mesh = batch.build(engine)
        val entity = createRenderable(mesh, material, castShadows)
        staticEntities.add(WorldRenderEntity(entity, mesh, 0.0, 0.0, 0.0, castShadows))
    }

    private fun createRenderable(
        mesh: GeneratedMesh,
        material: MaterialInstance,
        castShadows: Boolean,
        addToScene: Boolean = true
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(true)
            .build(engine, entity)
        if (addToScene) {
            scene.addEntity(entity)
        }
        return entity
    }

    private fun destroyRenderEntities(list: List<WorldRenderEntity>) {
        list.forEach { item ->
            scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
        }
    }

    private fun setTranslationMatrix(out: FloatArray, x: Float, y: Float, z: Float) {
        out[0] = 1f; out[1] = 0f; out[2] = 0f; out[3] = 0f
        out[4] = 0f; out[5] = 1f; out[6] = 0f; out[7] = 0f
        out[8] = 0f; out[9] = 0f; out[10] = 1f; out[11] = 0f
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1f
    }

    private fun setYawTranslationMatrix(out: FloatArray, x: Float, y: Float, z: Float, yawRad: Float) {
        val c = cos(yawRad)
        val s = sin(yawRad)
        out[0] = c; out[1] = 0f; out[2] = -s; out[3] = 0f
        out[4] = 0f; out[5] = 1f; out[6] = 0f; out[7] = 0f
        out[8] = s; out[9] = 0f; out[10] = c; out[11] = 0f
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1f
    }

    private fun setTrainTransformMatrix(
        out: FloatArray,
        tx: Float,
        ty: Float,
        tz: Float,
        rotY: Float,
        scale: Float,
        pivotX: Float,
        pivotY: Float,
        pivotZ: Float
    ) {
        val cs = cos(rotY) * scale
        val sn = sin(rotY) * scale
        out[0] = cs; out[1] = 0f; out[2] = -sn; out[3] = 0f
        out[4] = 0f; out[5] = scale; out[6] = 0f; out[7] = 0f
        out[8] = sn; out[9] = 0f; out[10] = cs; out[11] = 0f
        out[12] = tx + cs * pivotX + sn * pivotZ
        out[13] = ty + scale * pivotY
        out[14] = tz - sn * pivotX + cs * pivotZ
        out[15] = 1f
    }

    fun destroy() {
        clearStagedChunks()
        trainGlbAsset?.let { asset ->
            scene.removeEntities(asset.entities)
            assetLoader?.destroyAsset(asset)
        }
        trainGlbAsset = null
        resourceLoader?.destroy()
        resourceLoader = null
        assetLoader?.destroy()
        assetLoader = null
        materialProvider?.destroy()
        materialProvider = null

        destroyRenderEntities(staticEntities)
        staticEntities.clear()
        trainAttachedStatics.forEach { item ->
            scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
        }
        trainAttachedStatics.clear()
        trainSlidingDoors.forEach { (item, _) ->
            scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
        }
        trainSlidingDoors.clear()

        destroyRenderEntities(passingTunnelLights)
        passingTunnelLights.clear()
        chunkEntities.values.forEach { destroyRenderEntities(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        tunnelLightAnchors.clear()
    }

    companion object {
        private const val TAG = "WorldChunkManager"
        const val CHUNK_SIZE = ChunkLayoutGenerator.CHUNK_SIZE
        const val TUNNEL_ORIGIN_X = ChunkLayoutGenerator.TUNNEL_ORIGIN_X
        const val TUNNEL_ORIGIN_Z = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z

        const val TRAIN_TARGET_WIDTH = 4.25f
        const val TRAIN_ORIGIN_X = -3.90
        const val TRAIN_ORIGIN_Y = -0.56
        const val CAR_FLOOR_OFFSET_Y = 0.5483
        const val TRAIN_HALF_LENGTH_Z = 19.7025
        const val TRACK_CAVE_NORTH_INNER_Z = -75.70
        const val TRANSIT_NOSE_SAFETY_MARGIN = 2.0
        const val MAX_TRANSIT_NORTH_DISPLACEMENT = 32.0

        val DOORWAY_BAYS_Z = listOf(
            -16.83 to -15.03,
            -4.86 to -3.07,
            3.07 to 4.86,
            15.03 to 16.83
        )
    }
}
