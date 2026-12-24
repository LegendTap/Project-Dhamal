package com.example.world

import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprint
import com.example.world.streaming.StreamChunkKey
import com.example.world.streaming.StreamingPlanner
import com.example.world.streaming.StreamingQuality
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Quality-adaptive GPU chunk streamer backed by the pure-Kotlin StreamingPlanner (UNI 4v 4C).
 * - Ring 0 (3x3): full geometry, colliders, lighting; topology computed on Dispatchers.Default;
 *   at most 1 heavy chunk upload per frame.
 * - Ring 1 (5x5): lightweight occlusion shells & route beacons (no props, no colliders), disabled on LOW.
 * - Ring 2 (7x7): pure-Kotlin topology prefetch only (no GPU allocation).
 * - Generation epoch guards discard stale async topology results after any transit or tier shift.
 * - Exposes allocated/disposed/leaked GPU buffer & entity counters for POS DBG.
 */
data class StreamerTelemetry(
    val epoch: Long,
    val degradeLevel: Int,
    val ring0Loaded: Int,
    val ring1Shells: Int,
    val ring2Prefetched: Int,
    val pendingJobs: Int,
    val allocatedVertexBuffers: Long,
    val allocatedIndexBuffers: Long,
    val activeEntities: Int,
    val disposedResources: Long,
    val netLeakedResources: Long,
    val staleEpochDiscards: Long,
    val lastUploadMs: Double,
    val lastDegradeLog: String?
) {
    fun toDebugLine(): String =
        "STR E=$epoch D$degradeLevel R0=$ring0Loaded R1=$ring1Shells R2=$ring2Prefetched | VB=$allocatedVertexBuffers ENT=$activeEntities LK=$netLeakedResources"
}

private data class PrefetchedLayoutResult(
    val key: StreamChunkKey,
    val epoch: Long,
    val layout: ChunkLayout
)

class WorldChunkStreamer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: MaterialFactory,
    private val lockedDoorStates: MutableMap<String, Boolean>,
    private val onGeometryChanged: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val planner = StreamingPlanner<ChunkLayout>(
        chunkSizeMeters = ChunkLayoutGenerator.CHUNK_SIZE.toInt(),
        originXMeters = ChunkLayoutGenerator.TUNNEL_ORIGIN_X.toInt(),
        originZMeters = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z.toInt(),
        hysteresisUnloadMarginChunks = 1,
        maxCacheBytes = 2_097_152L,
        estimatedBytesPerEntry = 16_384L
    )

    val chunkEntities = LinkedHashMap<ChunkCoord, List<WorldRenderEntity>>()
    val chunkColliders = LinkedHashMap<ChunkCoord, List<AabbCollider>>()
    val chunkLayouts = LinkedHashMap<ChunkCoord, ChunkLayout>()
    val tunnelLightAnchors = LinkedHashMap<ChunkCoord, List<Triple<Double, Double, Double>>>()

    private val ring1ShellEntities = LinkedHashMap<ChunkCoord, List<WorldRenderEntity>>()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<Pair<Long, StreamChunkKey>>()
    private val completedLayouts = java.util.concurrent.ConcurrentLinkedQueue<PrefetchedLayoutResult>()

    private var allocatedVertexBuffers: Long = 0L
    private var allocatedIndexBuffers: Long = 0L
    private var disposedResources: Long = 0L
    private var activeEntityCount: Int = 0
    private var lastUploadMs: Double = 0.0
    private var lastPlayerX: Double = 0.0
    private var lastPlayerZ: Double = 0.0

    fun bumpEpochAndClearGpu(clearLayoutsOnly: Boolean = false) {
        planner.bumpEpoch()
        inFlightKeys.clear()
        completedLayouts.clear()
        if (!clearLayoutsOnly) {
            while (pendingEvictEntities.isNotEmpty()) {
                destroyEntityList(pendingEvictEntities.removeFirst())
            }
            chunkEntities.values.forEach { destroyEntityList(it) }
            chunkEntities.clear()
            chunkColliders.clear()
            chunkLayouts.clear()
            tunnelLightAnchors.clear()
            ring1ShellEntities.values.forEach { destroyEntityList(it) }
            ring1ShellEntities.clear()
            onGeometryChanged()
        }
    }

    private val pendingEvictEntities = ArrayDeque<List<WorldRenderEntity>>()
    private var stagedSwapEpoch: Long = 0L

    /**
     * Begins a staggered destination swap: bumps epoch and queues existing chunk/shell GPU
     * entities for 1-per-frame destruction during CRUISE so the wrap frame has zero chunk ops.
     */
    fun beginStagedSwap(): Long {
        stagedSwapEpoch = planner.bumpEpoch()
        inFlightKeys.clear()
        completedLayouts.clear()
        chunkEntities.values.forEach { pendingEvictEntities.addLast(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        chunkLayouts.clear()
        tunnelLightAnchors.clear()
        ring1ShellEntities.values.forEach { pendingEvictEntities.addLast(it) }
        ring1ShellEntities.clear()
        return stagedSwapEpoch
    }

    /** Destroys at most one queued old chunk/shell batch. Returns true if an eviction occurred. */
    fun drainOnePendingEviction(): Boolean {
        val next = pendingEvictEntities.removeFirstOrNull() ?: return false
        destroyEntityList(next)
        return true
    }

    val hasPendingEvictions: Boolean get() = pendingEvictEntities.isNotEmpty()

    /** Attaches exactly one pre-built destination chunk into the scene & streamer maps. */
    fun installOneStagedChunk(
        coord: ChunkCoord,
        layout: ChunkLayout,
        built: ChunkBuildOutput
    ) {
        built.entities.forEach { scene.addEntity(it.entity) }
        trackAllocated(built.entities)
        chunkEntities[coord] = built.entities
        chunkColliders[coord] = built.colliders
        chunkLayouts[coord] = layout
        tunnelLightAnchors[coord] = built.lightAnchors
        planner.putCachedLayout(StreamChunkKey(coord.cx, coord.cz), layout, stagedSwapEpoch)
    }

    fun finalizeStagedSwap() {
        onGeometryChanged()
    }

    /**
     * Installs an already-built atomic staging batch (from TransitController off-frame staging).
     */
    fun installStagedChunks(
        staged: Map<ChunkCoord, Triple<ChunkLayout, ChunkBuildOutput, Long>>
    ) {
        val nextEpoch = planner.bumpEpoch()
        inFlightKeys.clear()
        completedLayouts.clear()
        while (pendingEvictEntities.isNotEmpty()) {
            destroyEntityList(pendingEvictEntities.removeFirst())
        }
        chunkEntities.values.forEach { destroyEntityList(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        chunkLayouts.clear()
        tunnelLightAnchors.clear()
        ring1ShellEntities.values.forEach { destroyEntityList(it) }
        ring1ShellEntities.clear()

        for ((coord, triple) in staged) {
            val (layout, built, _) = triple
            built.entities.forEach { scene.addEntity(it.entity) }
            trackAllocated(built.entities)
            chunkEntities[coord] = built.entities
            chunkColliders[coord] = built.colliders
            chunkLayouts[coord] = layout
            tunnelLightAnchors[coord] = built.lightAnchors
            planner.putCachedLayout(StreamChunkKey(coord.cx, coord.cz), layout, nextEpoch)
        }
        onGeometryChanged()
    }

    fun rebuildSingleChunk(coord: ChunkCoord) {
        val layout = chunkLayouts[coord] ?: return
        chunkEntities.remove(coord)?.let { destroyEntityList(it) }
        val rebuilt = ChunkGeometryBuilder.buildTunnelChunkGeometry(
            engine = engine,
            scene = scene,
            materials = materials,
            layout = layout,
            lockedDoorStates = lockedDoorStates,
            attachToScene = true
        )
        trackAllocated(rebuilt.entities)
        chunkEntities[coord] = rebuilt.entities
        chunkColliders[coord] = rebuilt.colliders
        tunnelLightAnchors[coord] = rebuilt.lightAnchors
        onGeometryChanged()
    }

    /**
     * Runs one streaming tick on the render thread:
     * - Drains completed background topology jobs (rejecting stale epochs).
     * - Evicts chunks strictly outside hysteresis unload radius.
     * - Schedules async topology prefetch for Ring 2 / missing Ring 0+1.
     * - Uploads at most 1 heavy Ring 0 chunk per frame (0 if adaptive degrade reached L2).
     */
    fun tick(
        playerX: Double,
        playerZ: Double,
        worldSeed: Long,
        blueprint: WorldBlueprint?,
        tier: RenderTier,
        quality: StreamingQuality,
        forceImmediateRing0: Boolean = false
    ) {
        val vx = playerX - lastPlayerX
        val vz = playerZ - lastPlayerZ
        lastPlayerX = playerX
        lastPlayerZ = playerZ

        drainCompletedLayouts()

        val plan = planner.plan(
            playerWorldX = playerX,
            playerWorldZ = playerZ,
            velocityX = vx,
            velocityZ = vz,
            quality = quality,
            forceRecenter = forceImmediateRing0
        )

        // Evict GPU chunks strictly outside hysteresis margin
        var anyEvicted = false
        for (ev in plan.evictFromGpu) {
            val coord = ChunkCoord(ev.cx, ev.cz)
            chunkEntities.remove(coord)?.let {
                destroyEntityList(it)
                chunkColliders.remove(coord)
                chunkLayouts.remove(coord)
                tunnelLightAnchors.remove(coord)
                anyEvicted = true
            }
            ring1ShellEntities.remove(coord)?.let { destroyEntityList(it) }
        }
        if (plan.degradeLevel >= 1 || quality == StreamingQuality.LOW) {
            if (ring1ShellEntities.isNotEmpty()) {
                ring1ShellEntities.values.forEach { destroyEntityList(it) }
                ring1ShellEntities.clear()
            }
        }
        if (anyEvicted) onGeometryChanged()

        // Ring 2 prefetch (pure Kotlin on Dispatchers.Default, zero GPU allocation)
        for (item in plan.ring2Prefetch) {
            if (planner.getCachedLayout(item.key, plan.epoch) == null) {
                scheduleTopologyPrefetch(item.key, plan.epoch, worldSeed, blueprint, tier)
            }
        }

        // Ring 0 full geometry upload (budget: max 1 heavy upload per frame unless forceImmediateRing0)
        var heavyUploadsThisFrame = 0
        var colliderChanged = false
        val maxUploads = if (forceImmediateRing0) 9 else if (plan.degradeLevel >= 2) 0 else MAX_HEAVY_UPLOADS_PER_FRAME
        for (item in plan.ring0Load) {
            val coord = ChunkCoord(item.key.cx, item.key.cz)
            if (coord in chunkEntities) continue
            // Promote off Ring 1 shell if present
            ring1ShellEntities.remove(coord)?.let { destroyEntityList(it) }

            val cached = planner.getCachedLayout(item.key, plan.epoch)
            if (cached == null && !forceImmediateRing0) {
                scheduleTopologyPrefetch(item.key, plan.epoch, worldSeed, blueprint, tier)
                continue
            }
            if (heavyUploadsThisFrame >= maxUploads) continue

            val t0 = System.nanoTime()
            val layout = cached ?: ChunkLayoutGenerator.generateChunkLayout(coord, worldSeed, blueprint, tier).also {
                planner.putCachedLayout(item.key, it, plan.epoch)
            }
            layout.lockedDoors.forEach { door ->
                lockedDoorStates.putIfAbsent(door.doorId, door.isLocked)
            }
            val isCavernReplacement = (tier == RenderTier.T2 || tier == RenderTier.T3) &&
                com.example.world.render.FaultlineCavernBuilder.isCavernExclusionChunk(coord.cx, coord.cz)
            val built = ChunkGeometryBuilder.buildTunnelChunkGeometry(
                engine = engine,
                scene = scene,
                materials = materials,
                layout = layout,
                lockedDoorStates = lockedDoorStates,
                attachToScene = !isCavernReplacement
            )
            trackAllocated(built.entities)
            chunkEntities[coord] = built.entities
            chunkColliders[coord] = if (isCavernReplacement) emptyList() else built.colliders
            chunkLayouts[coord] = layout
            tunnelLightAnchors[coord] = if (isCavernReplacement) emptyList() else built.lightAnchors
            heavyUploadsThisFrame++
            colliderChanged = true
            lastUploadMs = (System.nanoTime() - t0) / 1_000_000.0
            if (!forceImmediateRing0) {
                val prevLevel = planner.degradeLevel
                val nextLevel = planner.recordFrameUploadBudget(lastUploadMs > UPLOAD_BUDGET_MS)
                if (nextLevel != prevLevel) {
                    Log.w(TAG, "Adaptive streaming degrade changed L$prevLevel -> L$nextLevel (upload=${lastUploadMs}ms)")
                }
            }
        }
        if (colliderChanged) onGeometryChanged()
        if (!forceImmediateRing0 && heavyUploadsThisFrame == 0 && planner.degradeLevel > 0) {
            val prevLevel = planner.degradeLevel
            val nextLevel = planner.recordFrameUploadBudget(exceeded = false)
            if (nextLevel != prevLevel) {
                Log.i(TAG, "Adaptive streaming degrade recovered L$prevLevel -> L$nextLevel (calm frame)")
            }
        }

        // Ring 1 lightweight occlusion shells (no props, no colliders), disabled on LOW or degraded
        if (quality != StreamingQuality.LOW && plan.degradeLevel < 1) {
            for (item in plan.ring1Load) {
                val coord = ChunkCoord(item.key.cx, item.key.cz)
                if (coord in chunkEntities || coord in ring1ShellEntities) continue
                val cached = planner.getCachedLayout(item.key, plan.epoch)
                if (cached == null) {
                    scheduleTopologyPrefetch(item.key, plan.epoch, worldSeed, blueprint, tier)
                    continue
                }
                val shell = buildRing1Shell(cached)
                if (shell.isNotEmpty()) {
                    trackAllocated(shell)
                    ring1ShellEntities[coord] = shell
                }
            }
        }
    }

    private fun scheduleTopologyPrefetch(
        key: StreamChunkKey,
        epoch: Long,
        worldSeed: Long,
        blueprint: WorldBlueprint?,
        tier: RenderTier
    ) {
        val token = epoch to key
        if (!inFlightKeys.add(token)) return
        scope.launch {
            try {
                val layout = ChunkLayoutGenerator.generateChunkLayout(
                    ChunkCoord(key.cx, key.cz), worldSeed, blueprint, tier
                )
                completedLayouts.add(PrefetchedLayoutResult(key, epoch, layout))
            } finally {
                inFlightKeys.remove(token)
            }
        }
    }

    private fun drainCompletedLayouts() {
        while (true) {
            val res = completedLayouts.poll() ?: break
            if (planner.acceptForEpoch(res.epoch)) {
                planner.putCachedLayout(res.key, res.layout, res.epoch)
            }
        }
    }

    private fun buildRing1Shell(layout: ChunkLayout): List<WorldRenderEntity> {
        val shellBatch = MeshBatchBuilder()
        var anyCell = false
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                val cell = layout.getCell(gx, gz)
                if (!cell.isActive) continue
                anyCell = true
                shellBatch.addBox(
                    cell.localCenterX.toFloat(),
                    ChunkLayoutGenerator.CORRIDOR_HEIGHT.toFloat() * 0.5f,
                    cell.localCenterZ.toFloat(),
                    ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat() * 2.2f,
                    ChunkLayoutGenerator.CORRIDOR_HEIGHT.toFloat(),
                    ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat() * 2.2f,
                    0.5f
                )
            }
        }
        if (!anyCell || shellBatch.isEmpty) return emptyList()
        val mesh = shellBatch.build(engine)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
            .material(0, materials.concreteInstance)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        scene.addEntity(entity)
        return listOf(WorldRenderEntity(entity, mesh, layout.chunkOriginX, 0.0, layout.chunkOriginZ, castShadows = false))
    }

    private fun trackAllocated(list: List<WorldRenderEntity>) {
        allocatedVertexBuffers += list.size
        allocatedIndexBuffers += list.size
        activeEntityCount += list.size
    }

    private fun destroyEntityList(list: List<WorldRenderEntity>) {
        list.forEach { item ->
            scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
            disposedResources += 2 // 1 vertex buffer + 1 index buffer
            activeEntityCount = (activeEntityCount - 1).coerceAtLeast(0)
        }
    }

    fun forEachRenderEntity(action: (WorldRenderEntity) -> Unit) {
        chunkEntities.values.forEach { list -> list.forEach(action) }
        ring1ShellEntities.values.forEach { list -> list.forEach(action) }
    }

    fun telemetry(): StreamerTelemetry {
        val m = planner.metrics()
        val netAllocated = allocatedVertexBuffers + allocatedIndexBuffers
        val leaked = (netAllocated - disposedResources - activeEntityCount * 2L).coerceAtLeast(0L)
        return StreamerTelemetry(
            epoch = m.epoch,
            degradeLevel = m.degradeLevel,
            ring0Loaded = chunkEntities.size,
            ring1Shells = ring1ShellEntities.size,
            ring2Prefetched = m.cacheEntries,
            pendingJobs = inFlightKeys.size,
            allocatedVertexBuffers = allocatedVertexBuffers,
            allocatedIndexBuffers = allocatedIndexBuffers,
            activeEntities = activeEntityCount,
            disposedResources = disposedResources,
            netLeakedResources = leaked,
            staleEpochDiscards = m.staleEpochDiscards,
            lastUploadMs = lastUploadMs,
            lastDegradeLog = m.lastDegradeLog
        )
    }

    fun destroy() {
        scope.cancel()
        inFlightKeys.clear()
        completedLayouts.clear()
        while (pendingEvictEntities.isNotEmpty()) {
            destroyEntityList(pendingEvictEntities.removeFirst())
        }
        chunkEntities.values.forEach { destroyEntityList(it) }
        chunkEntities.clear()
        chunkColliders.clear()
        chunkLayouts.clear()
        tunnelLightAnchors.clear()
        ring1ShellEntities.values.forEach { destroyEntityList(it) }
        ring1ShellEntities.clear()
    }

    companion object {
        private const val TAG = "WorldChunkStreamer"
        const val MAX_HEAVY_UPLOADS_PER_FRAME = 1
        const val UPLOAD_BUDGET_MS = 12.0
    }
}
