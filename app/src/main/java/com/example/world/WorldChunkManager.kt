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
import kotlin.math.sin
import kotlin.random.Random

data class AabbCollider(
    val minX: Double,
    val maxX: Double,
    val minZ: Double,
    val maxZ: Double,
    val tag: String = "wall"
)

data class ChunkCoord(val cx: Int, val cz: Int)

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

    init {
        if (!loadTrainGlbModel()) {
            buildFallbackTrainHq()
        }
        buildCentralMetroStation()
        buildTransitPassingLights()
        updateChunkStreaming(0.0, 0.0, forceRebuild = true)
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
        if (worldX in (TRAIN_ORIGIN_X - 1.50)..(TRAIN_ORIGIN_X + 1.62) && relZ in -14.2..14.2) {
            return TRAIN_ORIGIN_Y + CAR_FLOOR_OFFSET_Y
        }
        return 0.0
    }

    fun detectZone(controller: FirstPersonController): WorldZone {
        if (isTransitMode) return WorldZone.TRAIN_TRANSIT
        if (controller.currentFrame == CoordinateFrame.TRAIN) return WorldZone.TRAIN_HQ
        if (controller.worldX in -6.8..14.1 && controller.worldZ in -18.2..18.2) {
            return WorldZone.METRO_STATION
        }
        return WorldZone.PROCEDURAL_TUNNEL
    }

    fun isInCar1ConsoleRange(controller: FirstPersonController): Boolean {
        if (controller.currentFrame == CoordinateFrame.TRAIN) {
            return controller.trainLocalZ <= -4.5
        }
        // Allow triggering right inside Car 1 doorway threshold so ensureSafeAboardForTransit can pull them in
        val lx = controller.worldX - TRAIN_ORIGIN_X
        val lz = controller.worldZ - trainTransitOffsetZ
        return lx in 1.2..1.95 && lz in -12.6..-10.9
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

            // 2. Smooth acceleration/deceleration North down the enclosed track tunnel & train sway
            val speedFactor = sin(progress * PI).toFloat().coerceIn(0f, 1f)
            trainSwayOffsetX = sin(transitTimer * 10.5f) * (0.011f * speedFactor + 0.002f)
            trainSwayRollRad = sin(transitTimer * 4.4f) * (0.009f * speedFactor)
            trainTransitOffsetZ = -(speedFactor * speedFactor) * 32.0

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
            // Slide smoothly out into adjacent wall pocket (+1.34m) when open
            doorItem.localZ = closedCenterZ + (1.0f - doorClosedFraction) * 1.34
        }

        applyCameraRelativeTransforms(playerWorldX, playerWorldY, playerWorldZ)
        return seedSwapped
    }

    private fun validateStagedChunks(): Boolean {
        if (stagedChunks.size < 9) return false
        return stagedChunks.values.all { it.entities.isNotEmpty() && it.colliders.isNotEmpty() }
    }

    private fun commitStagedWorld() {
        chunkEntities.values.forEach { destroyRenderEntities(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        tunnelLightAnchors.clear()

        worldSeed = pendingSeed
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

            // Object_7 is the merged SubwayCar_Door_Main mesh across both sides and all 4 door bays.
            // Detach it cleanly so open doorways are genuinely open and animated procedural slabs slide shut during Transit.
            val mergedDoorEntities = asset.getEntitiesByName("Object_7")
            if (mergedDoorEntities.isNotEmpty()) {
                scene.removeEntities(mergedDoorEntities)
                Log.i(TAG, "Detached merged closed-door mesh Object_7 (${mergedDoorEntities.size} entities) for animated procedural doors")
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

            val widthScale = 3.15f / rawWidth
            trainGlbScale = if (rawSizeY * widthScale > 4.05f) {
                3.75f / rawSizeY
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
                    "scaled=(3.15x${scaledHeight}x$scaledLength), carFloorY=$carFloorY, " +
                    "trainMaxY=$trainMaxY, ceilingClearance=${4.575 - trainMaxY}"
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
        DOORWAY_BAYS_Z.forEach { (zMin, zMax) ->
            val centerZ = (zMin + zMax) * 0.5
            val bayWidth = (zMax - zMin).toFloat() + 0.08f
            val platformDoorMesh = MeshGenerator.buildSingleBox(engine, 0.08f, 2.08f, bayWidth, 0.5f)
            val platformDoorEnt = createRenderable(platformDoorMesh, materials.rustedMetalInstance, castShadows = true)
            val attached = TrainAttachedEntity(platformDoorEnt, platformDoorMesh, 1.38, 1.46, centerZ + 1.34)
            trainSlidingDoors.add(attached to centerZ)

            val offSideDoorMesh = MeshGenerator.buildSingleBox(engine, 0.08f, 2.08f, bayWidth, 0.5f)
            val offSideDoorEnt = createRenderable(offSideDoorMesh, materials.rustedMetalInstance, castShadows = false)
            trainAttachedStatics.add(TrainAttachedEntity(offSideDoorEnt, offSideDoorMesh, -1.38, 1.46, centerZ))

            trainDoorColliders.add(AabbCollider(1.24, 1.62, zMin - 0.05, zMax + 0.05, "train_door_bay"))
        }

        // 2. Car 1 Transit Control Console at North bulkhead (localZ = -13.15)
        val consoleBodyMesh = MeshGenerator.buildSingleBox(engine, 1.50f, 1.05f, 0.62f, 0.7f)
        val consoleBodyEnt = createRenderable(consoleBodyMesh, materials.rustedMetalInstance, castShadows = true)
        trainAttachedStatics.add(TrainAttachedEntity(consoleBodyEnt, consoleBodyMesh, 0.0, 0.92, -13.15))

        val consoleScreenMesh = MeshGenerator.buildSingleBox(engine, 0.62f, 0.24f, 0.06f, 1.0f)
        val consoleScreenEnt = createRenderable(consoleScreenMesh, materials.fluorescentInstance, castShadows = false)
        trainAttachedStatics.add(TrainAttachedEntity(consoleScreenEnt, consoleScreenMesh, 0.0, 1.34, -12.82))

        // 3. Train-local collision boundaries aligned to subway_car.glb interior (width ~2.76m, length ~28.0m)
        // Left (-X) continuous carriage wall & Right (+X) wall segments around the 4 open doorways
        trainStaticColliders.add(AabbCollider(-1.55, -1.26, -14.20, 14.20, "train_west_wall"))
        trainStaticColliders.add(AabbCollider(1.26, 1.55, -14.20, -12.50, "train_east_seg1"))
        trainStaticColliders.add(AabbCollider(1.26, 1.55, -11.10, -3.64, "train_east_seg2"))
        trainStaticColliders.add(AabbCollider(1.26, 1.55, -2.23, 2.23, "train_east_seg3"))
        trainStaticColliders.add(AabbCollider(1.26, 1.55, 3.64, 11.10, "train_east_seg4"))
        trainStaticColliders.add(AabbCollider(1.26, 1.55, 12.50, 14.20, "train_east_seg5"))

        // North Car 1 bulkhead + Transit Console & South Car 3 bulkhead
        trainStaticColliders.add(AabbCollider(-1.40, 1.40, -14.20, -12.85, "train_car1_console"))
        trainStaticColliders.add(AabbCollider(-1.40, 1.40, 13.65, 14.20, "train_car3_bulkhead"))

        // Longitudinal passenger seats (leaving wide 1.72m center aisle)
        trainStaticColliders.add(AabbCollider(-1.32, -0.86, -10.85, -3.85, "train_seat_w_n"))
        trainStaticColliders.add(AabbCollider(0.86, 1.32, -10.85, -3.85, "train_seat_e_n"))
        trainStaticColliders.add(AabbCollider(-1.32, -0.86, 3.85, 10.85, "train_seat_w_s"))
        trainStaticColliders.add(AabbCollider(0.86, 1.32, 3.85, 10.85, "train_seat_e_s"))

        // Center accordion gangway narrowing (z in [-1.05, 1.05], 1.44m clear walkway)
        trainStaticColliders.add(AabbCollider(-1.35, -0.72, -1.05, 1.05, "train_gangway_w"))
        trainStaticColliders.add(AabbCollider(0.72, 1.35, -1.05, 1.05, "train_gangway_e"))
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

        floorBatch.addBox(-3.68f, -0.10f, 0f, 3.15f, 0.20f, 28.0f, 0.45f)
        metalBatch.addBox(-3.68f, 2.85f, 0f, 3.15f, 0.20f, 28.0f, 0.45f)
        metalBatch.addBox(-3.68f, 1.38f, 14.0f, 3.15f, 2.75f, 0.22f, 0.5f)
        metalBatch.addBox(-3.68f, 1.38f, -14.0f, 3.15f, 2.75f, 0.22f, 0.5f)
        metalBatch.addBox(-5.25f, 1.38f, 0f, 0.20f, 2.75f, 28.0f, 0.5f)
        lightBatch.addBox(-3.68f, 2.72f, -8.0f, 0.24f, 0.06f, 2.2f, 1.0f)
        lightBatch.addBox(-3.68f, 2.72f, 0.0f, 0.24f, 0.06f, 2.2f, 1.0f)
        lightBatch.addBox(-3.68f, 2.72f, 8.0f, 0.24f, 0.06f, 2.2f, 1.0f)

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

        // Station Platform: x in [-2.0, 14.0] (width 16m), z in [-18.0, 18.0] (length 36m), top at y = 0.0
        floorBatch.addBox(6.0f, -0.15f, 0f, 16.0f, 0.30f, 36.0f, 0.35f)

        // Track pit raised by +0.57m so train floor sits nearly flush (~1.4cm sill) with platform y = 0.0
        // Pit floor top at y = -0.58, rails top at y = -0.42 (flush under train wheels)
        concreteBatch.addBox(-4.4f, -0.73f, 0f, 4.8f, 0.30f, 110.0f, 0.35f)
        concreteBatch.addBox(-2.05f, -0.29f, 0f, 0.25f, 0.58f, 36.0f, 0.5f)
        concreteBatch.addBox(-6.8f, 1.85f, 0f, 0.40f, 6.20f, 110.0f, 0.3f)
        concreteBatch.addBox(-2.0f, 1.85f, -36.5f, 0.40f, 6.20f, 37.0f, 0.3f)
        concreteBatch.addBox(-2.0f, 1.85f, 36.5f, 0.40f, 6.20f, 37.0f, 0.3f)
        concreteBatch.addBox(-4.4f, 4.75f, -36.5f, 5.2f, 0.35f, 37.0f, 0.3f)
        concreteBatch.addBox(-4.4f, 4.75f, 36.5f, 5.2f, 0.35f, 37.0f, 0.3f)
        concreteBatch.addBox(-4.4f, 1.85f, -55.0f, 5.2f, 6.20f, 0.40f, 0.3f)
        concreteBatch.addBox(-4.4f, 1.85f, 55.0f, 5.2f, 6.20f, 0.40f, 0.3f)

        // Steel railway tracks centered beneath TRAIN_ORIGIN_X = -3.68
        railBatch.addBox(-4.38f, -0.49f, 0f, 0.10f, 0.14f, 110.0f, 1.0f)
        railBatch.addBox(-2.98f, -0.49f, 0f, 0.10f, 0.14f, 110.0f, 1.0f)
        for (zTie in -52..52 step 2) {
            concreteBatch.addBox(-3.68f, -0.53f, zTie.toFloat(), 2.4f, 0.10f, 0.26f, 0.8f)
        }

        // Station Roof Slab (bottom at y = 4.575, 1.74m clear above trainMaxY = 2.832)
        concreteBatch.addBox(4.0f, 4.75f, 0f, 21.6f, 0.35f, 36.0f, 0.3f)

        // East Station Tiled Wall (x = 14.0) with East Tunnel Portal (z in [-2.2, 2.2])
        tileBatch.addBox(14.15f, 2.30f, -10.1f, 0.30f, 4.60f, 15.8f, 0.4f)
        tileBatch.addBox(14.15f, 2.30f, 10.1f, 0.30f, 4.60f, 15.8f, 0.4f)
        tileBatch.addBox(14.15f, 4.10f, 0f, 0.30f, 1.00f, 4.4f, 0.4f)

        // North Station Wall (z = -18.0) with North Tunnel Portal (x in [4.0, 8.4])
        tileBatch.addBox(1.0f, 2.30f, -18.15f, 6.0f, 4.60f, 0.30f, 0.4f)
        tileBatch.addBox(11.2f, 2.30f, -18.15f, 5.6f, 4.60f, 0.30f, 0.4f)
        tileBatch.addBox(6.2f, 4.10f, -18.15f, 4.4f, 1.00f, 0.30f, 0.4f)

        // South Station Wall (z = 18.0)
        tileBatch.addBox(6.0f, 2.30f, 18.15f, 16.0f, 4.60f, 0.30f, 0.4f)

        // Brutalist Pillars
        val pillarZPositions = listOf(-13.5f, -6.5f, 0.5f, 7.5f, 13.5f)
        for (pz in pillarZPositions) {
            for (px in listOf(3.2f, 9.2f)) {
                concreteBatch.addBox(px, 2.30f, pz, 0.85f, 4.60f, 0.85f, 0.5f)
                concreteBatch.addBox(px, 0.25f, pz, 1.05f, 0.50f, 1.05f, 0.5f)
                concreteBatch.addBox(px, 4.35f, pz, 1.10f, 0.50f, 1.10f, 0.5f)
                staticWorldColliders.add(
                    AabbCollider(px - 0.55, px + 0.55, pz - 0.55, pz + 0.55, "pillar")
                )
            }
        }

        // Overhead Industrial Pipes & Conduits
        pipeBatch.addCylinder(1.2f, 4.10f, 0f, 0.14f, 35.5f, Axis.Z, 10, 0.5f)
        pipeBatch.addCylinder(1.65f, 4.22f, 0f, 0.09f, 35.5f, Axis.Z, 8, 0.5f)
        pipeBatch.addCylinder(12.6f, 4.05f, 0f, 0.16f, 35.5f, Axis.Z, 10, 0.5f)
        pipeBatch.addCylinder(6.0f, 4.28f, -10.0f, 0.12f, 15.5f, Axis.X, 8, 0.5f)
        pipeBatch.addCylinder(6.0f, 4.28f, 10.0f, 0.12f, 15.5f, Axis.X, 8, 0.5f)

        // Overhead Fluorescent Tube Fixtures + Light Anchors
        val lightPositions = listOf(
            Triple(6.2, 4.38, -12.0),
            Triple(6.2, 4.38, -4.0),
            Triple(6.2, 4.38, 4.0),
            Triple(6.2, 4.38, 12.0),
            Triple(-1.3, 4.38, -11.0),
            Triple(-1.3, 4.38, 0.0),
            Triple(-1.3, 4.38, 11.0)
        )
        lightPositions.forEach { (lx, ly, lz) ->
            fluorescentBatch.addBox(lx.toFloat(), ly.toFloat(), lz.toFloat(), 0.22f, 0.08f, 2.4f, 1.0f)
            pipeBatch.addBox(lx.toFloat(), (ly + 0.08).toFloat(), lz.toFloat(), 0.34f, 0.08f, 2.55f, 0.8f)
            val anchorY = if (lx < 0.0) ly - 1.15 else ly - 0.45
            stationLightAnchors.add(Triple(lx, anchorY, lz))
        }

        addStaticBatch(concreteBatch, materials.concreteInstance, castShadows = true)
        addStaticBatch(floorBatch, materials.concreteFloorInstance, castShadows = false)
        addStaticBatch(tileBatch, materials.tileWallInstance, castShadows = true)
        addStaticBatch(pipeBatch, materials.rustedMetalInstance, castShadows = true)
        addStaticBatch(railBatch, materials.railMetalInstance, castShadows = false)
        addStaticBatch(fluorescentBatch, materials.fluorescentInstance, castShadows = false)

        // Segmented Platform-Edge Colliders leaving 4 open doorway gaps aligned to subway_car.glb
        staticWorldColliders.add(AabbCollider(-2.22, -1.96, -18.20, -12.50, "platform_edge_1"))
        staticWorldColliders.add(AabbCollider(-2.22, -1.96, -11.10, -3.64, "platform_edge_2"))
        staticWorldColliders.add(AabbCollider(-2.22, -1.96, -2.23, 2.23, "platform_edge_3"))
        staticWorldColliders.add(AabbCollider(-2.22, -1.96, 3.64, 11.10, "platform_edge_4"))
        staticWorldColliders.add(AabbCollider(-2.22, -1.96, 12.50, 18.20, "platform_edge_5"))

        // Platform doorway barriers active only when Transit doors are locked
        DOORWAY_BAYS_Z.forEach { (zMin, zMax) ->
            dockedPlatformBarrierColliders.add(AabbCollider(-2.22, -1.96, zMin - 0.05, zMax + 0.05, "platform_door_lock"))
        }

        // East wall around East Tunnel Portal (z in -2.2..2.2)
        staticWorldColliders.add(AabbCollider(13.9, 14.4, -18.2, -2.2, "station_east_n"))
        staticWorldColliders.add(AabbCollider(13.9, 14.4, 2.2, 18.2, "station_east_s"))
        // North wall around North Tunnel Portal (x in 4.0..8.4)
        staticWorldColliders.add(AabbCollider(-2.2, 4.0, -18.4, -17.9, "station_north_w"))
        staticWorldColliders.add(AabbCollider(8.4, 14.4, -18.4, -17.9, "station_north_e"))
        // South wall
        staticWorldColliders.add(AabbCollider(-2.2, 14.4, 17.9, 18.4, "station_south"))
    }

    private fun buildTransitPassingLights() {
        for (i in 0 until 5) {
            val mesh = MeshGenerator.buildSingleBox(engine, 0.14f, 0.25f, 1.6f, 1.0f)
            val entity = createRenderable(mesh, materials.emergencyLightInstance, castShadows = false)
            passingTunnelLights.add(WorldRenderEntity(entity, mesh, -6.1, 1.85, 220.0, false))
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

        val chunkOriginX = TUNNEL_ORIGIN_X + coord.cx * CHUNK_SIZE
        val chunkOriginZ = TUNNEL_ORIGIN_Z + coord.cz * CHUNK_SIZE

        val gridDim = 4
        val cellSize = CHUNK_SIZE / gridDim
        val corridorHalfWidth = 2.2

        val seedHash = (coord.cx.toLong() * 73856093L) xor (coord.cz.toLong() * 19349663L) xor seed
        val rng = Random(seedHash)

        val openCells = Array(gridDim) { BooleanArray(gridDim) }
        val spineCol = 0
        val spineRow = 2

        for (i in 0 until gridDim) {
            openCells[spineCol][i] = true
            openCells[i][spineRow] = true
        }
        for (gx in 0 until gridDim) {
            for (gz in 0 until gridDim) {
                if (!openCells[gx][gz] && rng.nextFloat() < 0.45f) {
                    openCells[gx][gz] = true
                }
            }
        }

        if (coord.cx == 0 && coord.cz == 0) {
            addTunnelSegment(
                cx = (6.2 - chunkOriginX).toFloat(),
                cz = (-23.9 - chunkOriginZ).toFloat(),
                length = 11.8f,
                alongZ = true,
                halfW = corridorHalfWidth.toFloat(),
                floorBatch = floorBatch, concreteBatch = concreteBatch,
                tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = lightBatch,
                colliders = colliders, lights = lights,
                originWorldX = chunkOriginX, originWorldZ = chunkOriginZ,
                openNorth = true, openSouth = true, openEast = false, openWest = false
            )
            addTunnelCellNode(
                localX = (6.2 - chunkOriginX).toFloat(),
                localZ = (-32.0 - chunkOriginZ).toFloat(),
                cellSize = 4.4f,
                halfW = corridorHalfWidth.toFloat(),
                openN = false, openS = true, openW = false, openE = true,
                floorBatch = floorBatch, concreteBatch = concreteBatch,
                tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = lightBatch,
                colliders = colliders, lights = lights,
                chunkOriginX = chunkOriginX, chunkOriginZ = chunkOriginZ
            )
            addTunnelSegment(
                cx = (11.2 - chunkOriginX).toFloat(),
                cz = (-32.0 - chunkOriginZ).toFloat(),
                length = 5.6f,
                alongZ = false,
                halfW = corridorHalfWidth.toFloat(),
                floorBatch = floorBatch, concreteBatch = concreteBatch,
                tileBatch = tileBatch, pipeBatch = pipeBatch, lightBatch = lightBatch,
                colliders = colliders, lights = lights,
                originWorldX = chunkOriginX, originWorldZ = chunkOriginZ,
                openNorth = false, openSouth = false, openEast = true, openWest = true
            )
        }

        for (gx in 0 until gridDim) {
            for (gz in 0 until gridDim) {
                if (!openCells[gx][gz]) continue
                val localX = (gx + 0.5) * cellSize
                val localZ = (gz + 0.5) * cellSize

                val hasN = gz == 0 || openCells[gx][gz - 1]
                val hasS = gz == gridDim - 1 || openCells[gx][gz + 1]
                val hasW = if (coord.cx == 0 && coord.cz == 0 && gx == 0) {
                    gz == 0 || gz == 2
                } else {
                    gx == 0 || openCells[gx - 1][gz]
                }
                val hasE = gx == gridDim - 1 || openCells[gx + 1][gz]

                addTunnelCellNode(
                    localX = localX.toFloat(),
                    localZ = localZ.toFloat(),
                    cellSize = cellSize.toFloat(),
                    halfW = corridorHalfWidth.toFloat(),
                    openN = hasN, openS = hasS, openW = hasW, openE = hasE,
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
        const val CHUNK_SIZE = 64.0
        const val TUNNEL_ORIGIN_X = 14.0
        const val TUNNEL_ORIGIN_Z = -40.0

        const val TRAIN_ORIGIN_X = -3.68
        const val TRAIN_ORIGIN_Y = -0.42
        const val CAR_FLOOR_OFFSET_Y = 0.4064

        val DOORWAY_BAYS_Z = listOf(
            -12.47 to -11.14,
            -3.60 to -2.27,
            2.27 to 3.60,
            11.14 to 12.47
        )
    }
}
