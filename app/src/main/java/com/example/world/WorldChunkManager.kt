package com.example.world

import android.content.res.AssetManager
import android.util.Log
import com.example.graphics.MaterialFactory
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

data class WorldRenderEntity(
    val entity: Int,
    val mesh: GeneratedMesh,
    var worldX: Double,
    var worldY: Double,
    var worldZ: Double,
    val castShadows: Boolean = true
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

    var isTransitMode: Boolean = false
        private set

    private var transitTimer: Float = 0f
    private val transitDurationSeconds = 5.5f
    private var pendingSeed: Long = initialSeed

    private val staticColliders = ArrayList<AabbCollider>()
    private val doorColliders = ArrayList<AabbCollider>()
    private val chunkColliders = LinkedHashMap<ChunkCoord, List<AabbCollider>>()

    private val staticEntities = ArrayList<WorldRenderEntity>()
    private val chunkEntities = LinkedHashMap<ChunkCoord, List<WorldRenderEntity>>()

    private var trainDoorEntity: WorldRenderEntity? = null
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

    private var lastStreamChunkX: Int = Int.MIN_VALUE
    private var lastStreamChunkZ: Int = Int.MIN_VALUE

    init {
        if (!loadTrainGlbModel()) {
            buildTrainHq()
        }
        buildCentralMetroStation()
        buildTransitPassingLights()
        updateChunkStreaming(0.0, 0.0, forceRebuild = true)
    }

    fun getAllActiveColliders(): List<AabbCollider> {
        val all = ArrayList<AabbCollider>(staticColliders.size + doorColliders.size + 64)
        all.addAll(staticColliders)
        if (isTransitMode) {
            all.addAll(doorColliders)
        }
        chunkColliders.values.forEach { all.addAll(it) }
        return all
    }

    fun detectZone(worldX: Double, worldZ: Double): WorldZone {
        if (isTransitMode) return WorldZone.TRAIN_TRANSIT
        if (trainGlbAsset == null && worldX in -5.6..-2.15 && worldZ in -9.2..9.2) return WorldZone.TRAIN_HQ
        if (worldX in -6.8..14.1 && worldZ in -18.2..18.2) return WorldZone.METRO_STATION
        return WorldZone.PROCEDURAL_TUNNEL
    }

    fun toggleTransitMode(playerWorldX: Double, playerWorldZ: Double): Boolean {
        if (isTransitMode) return false
        val canEngage = if (trainGlbAsset != null) {
            playerWorldX in -2.5..4.5 && playerWorldZ in -17.5..17.5
        } else {
            playerWorldX in -5.4..-2.35 && playerWorldZ in -8.8..8.8
        }
        if (!canEngage) return false
        isTransitMode = true
        transitTimer = 0f
        pendingSeed = (worldSeed * 6364136223846793005L + 1442695040888963407L) xor System.nanoTime()
        return true
    }

    fun update(dt: Float, playerWorldX: Double, playerWorldY: Double, playerWorldZ: Double): Boolean {
        var seedSwapped = false

        if (isTransitMode) {
            transitTimer += dt
            val progress = (transitTimer / transitDurationSeconds).coerceIn(0f, 1f)

            if (trainGlbAsset != null) {
                // Smoothly depart North down the subway tunnel and return with the newly seeded sector
                trainSwayOffsetX = sin(transitTimer * 12.0f) * 0.008f
                trainSwayRollRad = 0f
                val departureCurve = sin(progress * PI).toFloat()
                trainTransitOffsetZ = -(departureCurve * departureCurve) * 44.0
            } else {
                // Subtle train car vibration & sway while moving through the dark tunnel
                trainSwayOffsetX = sin(transitTimer * 9.5f) * 0.012f
                trainSwayRollRad = sin(transitTimer * 4.2f) * 0.011f

                // Close sliding bulkhead door across x = -2.2, z in [-1.4, 1.4]
                val doorClosedFraction = (transitTimer / 0.65f).coerceIn(0f, 1f)
                trainDoorEntity?.let { door ->
                    door.worldZ = 2.65 - 2.65 * doorClosedFraction
                }

                // Animate passing tunnel lights streaking backward outside train windows
                val speedMps = 34.0
                passingTunnelLights.forEachIndexed { idx, lightMesh ->
                    val baseZ = -24.0 + idx * 12.0
                    val loopSpan = 60.0
                    val shiftedZ = ((baseZ + transitTimer * speedMps) % loopSpan) - 30.0
                    lightMesh.worldZ = shiftedZ
                }
            }

            // Halfway through transit, regenerate the entire procedural tunnel network with the new seed
            if (progress >= 0.52f && worldSeed != pendingSeed) {
                worldSeed = pendingSeed
                updateChunkStreaming(playerWorldX, playerWorldZ, forceRebuild = true)
                seedSwapped = true
            }

            if (transitTimer >= transitDurationSeconds) {
                isTransitMode = false
                trainSwayOffsetX = 0f
                trainSwayRollRad = 0f
                trainTransitOffsetZ = 0.0
                trainDoorEntity?.worldZ = 2.65
                passingTunnelLights.forEach { it.worldZ = 220.0 } // park out of view
            }
        } else {
            updateChunkStreaming(playerWorldX, playerWorldZ, forceRebuild = false)
        }

        applyCameraRelativeTransforms(playerWorldX, playerWorldY, playerWorldZ)
        return seedSwapped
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
            Log.i(
                TAG,
                "Loaded 3-car subway_car.glb (raw=${rawSizeX}x${rawSizeY}x${rawSizeZ}, scale=$trainGlbScale, rotY=$trainGlbRotY)"
            )
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to load models/subway_car.glb, falling back to procedural car", err)
            false
        }
    }

    private fun applyCameraRelativeTransforms(camX: Double, camY: Double, camZ: Double) {
        val tm = engine.transformManager
        val matrix = FloatArray(16)

        fun updateEntity(item: WorldRenderEntity, extraSwayX: Float = 0f) {
            val inst = tm.getInstance(item.entity)
            if (inst == 0) return
            val relX = (item.worldX - camX).toFloat() + extraSwayX
            val relY = (item.worldY - camY).toFloat()
            val relZ = (item.worldZ - camZ).toFloat()
            setTranslationMatrix(matrix, relX, relY, relZ)
            tm.setTransform(inst, matrix)
        }

        trainGlbAsset?.let { asset ->
            val rootInst = tm.getInstance(asset.root)
            if (rootInst != 0) {
                val tx = (-4.15 - camX).toFloat() + trainSwayOffsetX
                val ty = (-0.99 - camY).toFloat()
                val tz = (trainTransitOffsetZ - camZ).toFloat()
                setTrainTransformMatrix(
                    out = matrix,
                    tx = tx,
                    ty = ty,
                    tz = tz,
                    rotY = trainGlbRotY,
                    scale = trainGlbScale,
                    pivotX = -trainGlbCenterX,
                    pivotY = -trainGlbMinY,
                    pivotZ = -trainGlbCenterZ
                )
                tm.setTransform(rootInst, matrix)
            }
        }

        staticEntities.forEach { updateEntity(it) }
        trainDoorEntity?.let { updateEntity(it, trainSwayOffsetX) }
        passingTunnelLights.forEach { updateEntity(it) }
        chunkEntities.values.forEach { list ->
            list.forEach { updateEntity(it) }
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
                buildProceduralTunnelChunk(coord)
            }
        }
    }

    private fun buildTrainHq() {
        val metalBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()

        // Train centered at x = -3.85, width = 3.3m (x in -5.5..-2.2), length = 18m (z in -9.0..9.0)
        // Floor deck & roof
        floorBatch.addBox(-3.85f, -0.10f, 0f, 3.3f, 0.20f, 18.0f, 0.45f)
        metalBatch.addBox(-3.85f, 2.85f, 0f, 3.4f, 0.20f, 18.2f, 0.45f)

        // End bulkheads (with driver window on front)
        metalBatch.addBox(-3.85f, 1.38f, 9.0f, 3.4f, 2.75f, 0.22f, 0.5f)
        metalBatch.addBox(-3.85f, 0.55f, -9.0f, 3.4f, 1.10f, 0.22f, 0.5f)
        metalBatch.addBox(-3.85f, 2.35f, -9.0f, 3.4f, 0.85f, 0.22f, 0.5f)
        metalBatch.addBox(-5.15f, 1.50f, -9.0f, 0.8f, 1.10f, 0.22f, 0.5f)
        metalBatch.addBox(-2.55f, 1.50f, -9.0f, 0.8f, 1.10f, 0.22f, 0.5f)

        // West wall with observation windows (x = -5.5)
        metalBatch.addBox(-5.5f, 0.55f, 0f, 0.20f, 1.10f, 18.0f, 0.5f)
        metalBatch.addBox(-5.5f, 2.35f, 0f, 0.20f, 0.85f, 18.0f, 0.5f)
        for (zPos in listOf(-7.5f, -4.5f, -1.5f, 1.5f, 4.5f, 7.5f)) {
            metalBatch.addBox(-5.5f, 1.50f, zPos, 0.22f, 0.90f, 0.85f, 0.5f)
        }

        // East wall facing station platform (x = -2.2) with wide boarding doorway z in [-1.4, 1.4]
        metalBatch.addBox(-2.2f, 1.38f, -5.2f, 0.20f, 2.75f, 7.6f, 0.5f)
        metalBatch.addBox(-2.2f, 1.38f, 5.2f, 0.20f, 2.75f, 7.6f, 0.5f)
        metalBatch.addBox(-2.2f, 2.45f, 0f, 0.20f, 0.65f, 2.8f, 0.5f)

        // Interior benches & Transit Control Console
        metalBatch.addBox(-5.05f, 0.28f, -4.8f, 0.65f, 0.45f, 4.2f, 0.7f)
        metalBatch.addBox(-5.05f, 0.28f, 4.8f, 0.65f, 0.45f, 4.2f, 0.7f)
        metalBatch.addBox(-3.85f, 0.55f, -8.15f, 2.2f, 1.05f, 0.75f, 0.7f)
        metalBatch.addCylinder(-3.85f, 2.52f, 0f, 0.04f, 16.5f, Axis.Z, 8, 0.8f)

        // Train ceiling lights
        lightBatch.addBox(-3.85f, 2.72f, -5.0f, 0.24f, 0.06f, 2.2f, 1.0f)
        lightBatch.addBox(-3.85f, 2.72f, 0.0f, 0.24f, 0.06f, 2.2f, 1.0f)
        lightBatch.addBox(-3.85f, 2.72f, 5.0f, 0.24f, 0.06f, 2.2f, 1.0f)

        addStaticBatch(metalBatch, materials.rustedMetalInstance, castShadows = true)
        addStaticBatch(floorBatch, materials.concreteFloorInstance, castShadows = false)
        addStaticBatch(lightBatch, materials.emergencyLightInstance, castShadows = false)

        // Sliding transit bulkhead door (initially parked open at z = 2.65)
        val doorMesh = MeshGenerator.buildSingleBox(engine, 0.14f, 2.20f, 2.85f, 0.5f)
        val doorEnt = createRenderable(doorMesh, materials.rustedMetalInstance, castShadows = true)
        trainDoorEntity = WorldRenderEntity(doorEnt, doorMesh, -2.18, 1.10, 2.65, true)

        // Train AABB colliders
        staticColliders.add(AabbCollider(-5.7, -5.3, -9.2, 9.2, "train_west_wall"))
        staticColliders.add(AabbCollider(-5.7, -2.0, -9.2, -8.0, "train_console_front"))
        staticColliders.add(AabbCollider(-5.7, -2.0, 8.8, 9.2, "train_rear_wall"))
        staticColliders.add(AabbCollider(-2.35, -2.05, -9.2, -1.45, "train_east_north"))
        staticColliders.add(AabbCollider(-2.35, -2.05, 1.45, 9.2, "train_east_south"))
        doorColliders.add(AabbCollider(-2.35, -2.00, -1.55, 1.55, "train_transit_door"))
    }

    private fun buildCentralMetroStation() {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val railBatch = MeshBatchBuilder()
        val fluorescentBatch = MeshBatchBuilder()

        // Station Platform: x in [-2.0, 14.0] (width 16m), z in [-18.0, 18.0] (length 36m)
        floorBatch.addBox(6.0f, -0.15f, 0f, 16.0f, 0.30f, 36.0f, 0.35f)
        // Extended Recessed Track Pit for 3-car train: x in [-6.8, -2.0], pit floor at y = -1.15, z in [-55, 55]
        concreteBatch.addBox(-4.4f, -1.30f, 0f, 4.8f, 0.30f, 110.0f, 0.35f)
        concreteBatch.addBox(-2.05f, -0.58f, 0f, 0.25f, 1.15f, 36.0f, 0.5f)
        // Opposite pit retaining wall (x = -6.8) and track tunnel extensions at North/South ends
        concreteBatch.addBox(-6.8f, 1.85f, 0f, 0.40f, 6.20f, 110.0f, 0.3f)
        concreteBatch.addBox(-2.0f, 1.85f, -36.5f, 0.40f, 6.20f, 37.0f, 0.3f)
        concreteBatch.addBox(-2.0f, 1.85f, 36.5f, 0.40f, 6.20f, 37.0f, 0.3f)
        concreteBatch.addBox(-4.4f, 4.75f, -36.5f, 5.2f, 0.35f, 37.0f, 0.3f)
        concreteBatch.addBox(-4.4f, 4.75f, 36.5f, 5.2f, 0.35f, 37.0f, 0.3f)

        // Steel railway tracks & sleepers along 110m pit
        railBatch.addBox(-4.85f, -1.06f, 0f, 0.10f, 0.14f, 110.0f, 1.0f)
        railBatch.addBox(-3.45f, -1.06f, 0f, 0.10f, 0.14f, 110.0f, 1.0f)
        for (zTie in -52..52 step 2) {
            concreteBatch.addBox(-4.15f, -1.12f, zTie.toFloat(), 2.4f, 0.10f, 0.26f, 0.8f)
        }

        // Station Roof Slab (y = 4.6)
        concreteBatch.addBox(4.0f, 4.75f, 0f, 21.6f, 0.35f, 36.0f, 0.3f)

        // East Station Tiled Wall (x = 14.0) with East Tunnel Portal (z in [-2.2, 2.2], y in [0.0, 3.6])
        tileBatch.addBox(14.15f, 2.30f, -10.1f, 0.30f, 4.60f, 15.8f, 0.4f)
        tileBatch.addBox(14.15f, 2.30f, 10.1f, 0.30f, 4.60f, 15.8f, 0.4f)
        tileBatch.addBox(14.15f, 4.10f, 0f, 0.30f, 1.00f, 4.4f, 0.4f)

        // North Station Wall (z = -18.0) with North Tunnel Portal (x in [4.0, 8.4], y in [0.0, 3.6])
        tileBatch.addBox(1.0f, 2.30f, -18.15f, 6.0f, 4.60f, 0.30f, 0.4f)
        tileBatch.addBox(11.2f, 2.30f, -18.15f, 5.6f, 4.60f, 0.30f, 0.4f)
        tileBatch.addBox(6.2f, 4.10f, -18.15f, 4.4f, 1.00f, 0.30f, 0.4f)

        // South Station Wall (z = 18.0) solid tiled wall with service alcove
        tileBatch.addBox(6.0f, 2.30f, 18.15f, 16.0f, 4.60f, 0.30f, 0.4f)

        // Brutalist Pillars along x = 3.2 and x = 9.2
        val pillarZPositions = listOf(-13.5f, -6.5f, 0.5f, 7.5f, 13.5f)
        for (pz in pillarZPositions) {
            for (px in listOf(3.2f, 9.2f)) {
                concreteBatch.addBox(px, 2.30f, pz, 0.85f, 4.60f, 0.85f, 0.5f)
                concreteBatch.addBox(px, 0.25f, pz, 1.05f, 0.50f, 1.05f, 0.5f)
                concreteBatch.addBox(px, 4.35f, pz, 1.10f, 0.50f, 1.10f, 0.5f)
                staticColliders.add(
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

        // Overhead Fluorescent Tube Fixtures + Light Anchors (including track-side tubes illuminating the 3-car train)
        val lightPositions = listOf(
            Triple(6.2, 4.38, -12.0),
            Triple(6.2, 4.38, -4.0),
            Triple(6.2, 4.38, 4.0),
            Triple(6.2, 4.38, 12.0),
            Triple(-1.5, 4.38, -11.0),
            Triple(-1.5, 4.38, 0.0),
            Triple(-1.5, 4.38, 11.0)
        )
        lightPositions.forEach { (lx, ly, lz) ->
            fluorescentBatch.addBox(lx.toFloat(), ly.toFloat(), lz.toFloat(), 0.22f, 0.08f, 2.4f, 1.0f)
            pipeBatch.addBox(lx.toFloat(), (ly + 0.08).toFloat(), lz.toFloat(), 0.34f, 0.08f, 2.55f, 0.8f)
            stationLightAnchors.add(Triple(lx, ly - 0.35, lz))
        }

        addStaticBatch(concreteBatch, materials.concreteInstance, castShadows = true)
        addStaticBatch(floorBatch, materials.concreteFloorInstance, castShadows = false)
        addStaticBatch(tileBatch, materials.tileWallInstance, castShadows = true)
        addStaticBatch(pipeBatch, materials.rustedMetalInstance, castShadows = true)
        addStaticBatch(railBatch, materials.railMetalInstance, castShadows = false)
        addStaticBatch(fluorescentBatch, materials.fluorescentInstance, castShadows = false)

        // Station Boundary Colliders
        if (trainGlbAsset != null) {
            staticColliders.add(AabbCollider(-2.25, -1.95, -18.2, 18.2, "platform_track_edge"))
        } else {
            staticColliders.add(AabbCollider(-2.25, -1.95, -18.2, -1.45, "platform_track_edge_n"))
            staticColliders.add(AabbCollider(-2.25, -1.95, 1.45, 18.2, "platform_track_edge_s"))
        }
        // East wall around East Tunnel Portal (z in -2.2..2.2)
        staticColliders.add(AabbCollider(13.9, 14.4, -18.2, -2.2, "station_east_n"))
        staticColliders.add(AabbCollider(13.9, 14.4, 2.2, 18.2, "station_east_s"))
        // North wall around North Tunnel Portal (x in 4.0..8.4)
        staticColliders.add(AabbCollider(-2.2, 4.0, -18.4, -17.9, "station_north_w"))
        staticColliders.add(AabbCollider(8.4, 14.4, -18.4, -17.9, "station_north_e"))
        // South wall
        staticColliders.add(AabbCollider(-2.2, 14.4, 17.9, 18.4, "station_south"))
    }

    private fun buildTransitPassingLights() {
        for (i in 0 until 5) {
            val mesh = MeshGenerator.buildSingleBox(engine, 0.14f, 0.25f, 1.6f, 1.0f)
            val entity = createRenderable(mesh, materials.emergencyLightInstance, castShadows = false)
            passingTunnelLights.add(WorldRenderEntity(entity, mesh, -6.2, 1.85, 220.0, false))
        }
    }

    private fun buildProceduralTunnelChunk(coord: ChunkCoord) {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()

        val colliders = ArrayList<AabbCollider>()
        val lights = ArrayList<Triple<Double, Double, Double>>()

        val chunkOriginX = TUNNEL_ORIGIN_X + coord.cx * CHUNK_SIZE
        val chunkOriginZ = TUNNEL_ORIGIN_Z + coord.cz * CHUNK_SIZE

        // 4x4 grid of 16m cells inside each 64m x 64m chunk
        val gridDim = 4
        val cellSize = CHUNK_SIZE / gridDim // 16m per cell
        val corridorHalfWidth = 2.2 // 4.4m wide corridor

        val seedHash = (coord.cx.toLong() * 73856093L) xor (coord.cz.toLong() * 19349663L) xor worldSeed
        val rng = Random(seedHash)

        // Carve deterministic interconnected corridors & intersections
        val openCells = Array(gridDim) { BooleanArray(gridDim) }
        val spineCol = 0 // Guarantees direct alignment with station North portal (x ~ 6.2)
        val spineRow = 2 // Guarantees direct alignment with station East portal (z ~ 0.0)

        for (i in 0 until gridDim) {
            openCells[spineCol][i] = true
            openCells[i][spineRow] = true
        }
        // Seed-driven extra branches & loops
        for (gx in 0 until gridDim) {
            for (gz in 0 until gridDim) {
                if (!openCells[gx][gz] && rng.nextFloat() < 0.45f) {
                    openCells[gx][gz] = true
                }
            }
        }

        // In chunk (0, 0), connect Station North Portal (x=6.2, z=-18.0) and East Portal (x=14.0, z=0.0)
        // seamlessly into the 4x4 grid (with TUNNEL_ORIGIN_X=14.0, TUNNEL_ORIGIN_Z=-40.0)
        if (coord.cx == 0 && coord.cz == 0) {
            // North portal leg: x=6.2 from z=-18.0 to z=-29.8 (length=11.8, center z=-23.9)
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
            // Corner hub at (6.2, -32.0): open South (from station) and East (toward cell 0,0)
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
            // East connector arm from corner hub (x=8.4) to cell (0,0) west edge (x=14.0)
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
                // For chunk (0,0), block west exits at gz=1,3 so they don't collide with station exterior,
                // while keeping gz=0 (North portal turn) and gz=2 (East portal) open!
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
            val entity = createRenderable(mesh, mat, castShadows)
            spawned.add(WorldRenderEntity(entity, mesh, chunkOriginX, 0.0, chunkOriginZ, castShadows))
        }

        emitBatch(floorBatch, materials.concreteFloorInstance, false)
        emitBatch(concreteBatch, materials.concreteInstance, true)
        emitBatch(tileBatch, materials.tileWallInstance, true)
        emitBatch(pipeBatch, materials.rustedMetalInstance, true)
        emitBatch(lightBatch, materials.fluorescentInstance, false)

        chunkEntities[coord] = spawned
        chunkColliders[coord] = colliders
        tunnelLightAnchors[coord] = lights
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

        // Central hub box (floor + ceiling)
        floorBatch.addBox(localX, -0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        concreteBatch.addBox(localX, h + 0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        lightBatch.addBox(localX, h - 0.05f, localZ, 0.8f, 0.06f, 0.8f, 1.0f)
        lights.add(Triple(chunkOriginX + localX, h - 0.45, chunkOriginZ + localZ))

        // Close hub walls where no arm branches out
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
        castShadows: Boolean
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(true)
            .build(engine, entity)
        scene.addEntity(entity)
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
        trainDoorEntity?.let { destroyRenderEntities(listOf(it)) }
        trainDoorEntity = null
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
    }
}
