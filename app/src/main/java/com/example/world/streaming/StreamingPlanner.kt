package com.example.world.streaming

/**
 * Pure-Kotlin chunk streaming planner (UNI 4v 4C).
 * Zero android.*, Filament, float trig/sqrt/hypot, Random, or nanoTime dependencies.
 *
 * Implements:
 * - Ring 0 (3x3): full geometry, colliders, lighting.
 * - Ring 1 (5x5): lightweight occlusion shells & beacons (disabled on LOW or degraded).
 * - Ring 2 (7x7): pure-Kotlin topology prefetch only (no GPU allocation).
 * - Hysteresis: separate load radius and larger unload margin so seam oscillations never thrash.
 * - Generation epoch: stale results from previous epochs are rejected deterministically.
 * - Heading bias: chunks ahead of velocity & landmark portals are prioritized first.
 * - Bounded LRU layout cache with byte cap.
 * - Adaptive degrade: consecutive over-budget frames shrink Ring 1 first, then defer Ring 0 uploads.
 */
enum class StreamingQuality {
    LOW,
    MEDIUM,
    HIGH
}

enum class StreamRing(val priorityBase: Int) {
    RING_0_FULL(0),
    RING_1_SHELL(100),
    RING_2_PREFETCH(200)
}

data class StreamChunkKey(val cx: Int, val cz: Int)

data class PlannedChunk(
    val key: StreamChunkKey,
    val ring: StreamRing,
    val priorityScore: Int,
    val isLandmarkHint: Boolean
)

data class StreamingPlan(
    val epoch: Long,
    val centerCx: Int,
    val centerCz: Int,
    val degradeLevel: Int,
    val ring0Load: List<PlannedChunk>,
    val ring1Load: List<PlannedChunk>,
    val ring2Prefetch: List<PlannedChunk>,
    val evictFromGpu: List<StreamChunkKey>
)

data class StreamingPlannerMetrics(
    val epoch: Long,
    val degradeLevel: Int,
    val cacheEntries: Int,
    val cacheBytes: Long,
    val cacheHits: Long,
    val cacheMisses: Long,
    val cacheEvictions: Long,
    val staleEpochDiscards: Long,
    val lastDegradeLog: String?
)

class StreamingPlanner<T>(
    private val chunkSizeMeters: Int = 64,
    private val originXMeters: Int = 42,
    private val originZMeters: Int = -40,
    private val hysteresisUnloadMarginChunks: Int = 1,
    private val maxCacheBytes: Long = 2_097_152L,
    private val estimatedBytesPerEntry: Long = 16_384L,
    private val degradeTriggerFrames: Int = 3,
    private val recoverTriggerFrames: Int = 12
) {
    var epoch: Long = 1L
        private set

    var centerCx: Int = 0
        private set

    var centerCz: Int = 0
        private set

    var hasCenter: Boolean = false
        private set

    /**
     * 0 = normal, 1 = Ring 1 disabled, 2 = Ring 1 disabled + Ring 0 uploads deferred.
     */
    var degradeLevel: Int = 0
        private set

    private var consecutiveOverBudget: Int = 0
    private var consecutiveUnderBudget: Int = 0
    private var lastDegradeLog: String? = null

    private var cacheHits: Long = 0L
    private var cacheMisses: Long = 0L
    private var cacheEvictions: Long = 0L
    private var staleEpochDiscards: Long = 0L

    private val layoutCache = object : LinkedHashMap<Pair<Long, StreamChunkKey>, T>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, StreamChunkKey>, T>?): Boolean = false
    }
    private var currentCacheBytes: Long = 0L

    // Active GPU sets maintained across calls to honor hysteresis
    private val residentGpuKeys = LinkedHashSet<StreamChunkKey>()

    // Seam hysteresis threshold: switch planner center only after moving >= 25% into the next chunk
    private val seamMarginMeters: Double = chunkSizeMeters * 0.25

    fun bumpEpoch(): Long {
        epoch++
        hasCenter = false
        residentGpuKeys.clear()
        return epoch
    }

    fun acceptForEpoch(resultEpoch: Long): Boolean {
        if (resultEpoch != epoch) {
            staleEpochDiscards++
            return false
        }
        return true
    }

    fun getCachedLayout(key: StreamChunkKey, targetEpoch: Long = epoch): T? {
        val value = layoutCache[targetEpoch to key]
        if (value != null) cacheHits++ else cacheMisses++
        return value
    }

    fun putCachedLayout(key: StreamChunkKey, value: T, targetEpoch: Long = epoch): Boolean {
        if (targetEpoch != epoch) {
            staleEpochDiscards++
            return false
        }
        val mapKey = targetEpoch to key
        if (!layoutCache.containsKey(mapKey)) {
            currentCacheBytes += estimatedBytesPerEntry
        }
        layoutCache[mapKey] = value
        enforceCacheCap()
        return true
    }

    private fun enforceCacheCap() {
        val iter = layoutCache.entries.iterator()
        while (currentCacheBytes > maxCacheBytes && iter.hasNext()) {
            iter.next()
            iter.remove()
            currentCacheBytes = (currentCacheBytes - estimatedBytesPerEntry).coerceAtLeast(0L)
            cacheEvictions++
        }
    }

    fun recordFrameUploadBudget(exceeded: Boolean): Int {
        if (exceeded) {
            consecutiveOverBudget++
            consecutiveUnderBudget = 0
            if (consecutiveOverBudget >= degradeTriggerFrames && degradeLevel < 2) {
                degradeLevel++
                consecutiveOverBudget = 0
                lastDegradeLog = "DEGRADE->L$degradeLevel"
            }
        } else {
            consecutiveUnderBudget++
            consecutiveOverBudget = 0
            if (consecutiveUnderBudget >= recoverTriggerFrames && degradeLevel > 0) {
                degradeLevel--
                consecutiveUnderBudget = 0
                lastDegradeLog = "RECOVER->L$degradeLevel"
            }
        }
        return degradeLevel
    }

    /**
     * Computes ring memberships, heading-biased priorities, and hysteresis-guarded GPU evictions.
     * Uses pure integer distance math — zero trig or square roots.
     */
    fun plan(
        playerWorldX: Double,
        playerWorldZ: Double,
        velocityX: Double,
        velocityZ: Double,
        quality: StreamingQuality,
        landmarkChunks: Set<StreamChunkKey> = emptySet(),
        forceRecenter: Boolean = false
    ): StreamingPlan {
        val relX = playerWorldX - originXMeters.toDouble()
        val relZ = playerWorldZ - originZMeters.toDouble()
        val rawCx = kotlin.math.floor(relX / chunkSizeMeters.toDouble()).toInt()
        val rawCz = kotlin.math.floor(relZ / chunkSizeMeters.toDouble()).toInt()

        if (!hasCenter || forceRecenter) {
            centerCx = rawCx
            centerCz = rawCz
            hasCenter = true
        } else if (rawCx != centerCx || rawCz != centerCz) {
            val centerWorldMinX = originXMeters + centerCx * chunkSizeMeters.toDouble()
            val centerWorldMaxX = centerWorldMinX + chunkSizeMeters.toDouble()
            val centerWorldMinZ = originZMeters + centerCz * chunkSizeMeters.toDouble()
            val centerWorldMaxZ = centerWorldMinZ + chunkSizeMeters.toDouble()
            val crossedX = playerWorldX < centerWorldMinX - seamMarginMeters ||
                playerWorldX > centerWorldMaxX + seamMarginMeters
            val crossedZ = playerWorldZ < centerWorldMinZ - seamMarginMeters ||
                playerWorldZ > centerWorldMaxZ + seamMarginMeters
            if (crossedX || crossedZ) {
                centerCx = rawCx
                centerCz = rawCz
            }
        }

        val allowRing1 = quality != StreamingQuality.LOW && degradeLevel < 1
        val maxGpuLoadRadius = if (allowRing1) 2 else 1
        val unloadRadius = maxGpuLoadRadius + hysteresisUnloadMarginChunks

        // Heading vector sign/quantized integers for deterministic integer dot product bias
        val hx = quantizeDir(velocityX)
        val hz = quantizeDir(velocityZ)

        val ring0 = ArrayList<PlannedChunk>(9)
        val ring1 = ArrayList<PlannedChunk>(16)
        val ring2 = ArrayList<PlannedChunk>(24)

        for (dx in -3..3) {
            for (dz in -3..3) {
                val cheb = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz))
                val key = StreamChunkKey(centerCx + dx, centerCz + dz)
                val isLandmark = key in landmarkChunks
                // Forward dot product: negative score = higher priority
                val dot = dx * hx + dz * hz
                val manhattan = kotlin.math.abs(dx) + kotlin.math.abs(dz)
                val landmarkBonus = if (isLandmark) -20 else 0
                val headingBias = -dot * 8
                val distCost = manhattan * 4

                when {
                    cheb <= 1 -> {
                        val score = StreamRing.RING_0_FULL.priorityBase + distCost + headingBias + landmarkBonus
                        ring0.add(PlannedChunk(key, StreamRing.RING_0_FULL, score, isLandmark))
                    }
                    cheb == 2 && allowRing1 -> {
                        val score = StreamRing.RING_1_SHELL.priorityBase + distCost + headingBias + landmarkBonus
                        ring1.add(PlannedChunk(key, StreamRing.RING_1_SHELL, score, isLandmark))
                    }
                    cheb <= 3 -> {
                        val score = StreamRing.RING_2_PREFETCH.priorityBase + distCost + headingBias + landmarkBonus
                        ring2.add(PlannedChunk(key, StreamRing.RING_2_PREFETCH, score, isLandmark))
                    }
                }
            }
        }

        val cmp = compareBy<PlannedChunk>({ it.priorityScore }, { it.key.cz }, { it.key.cx })
        ring0.sortWith(cmp)
        ring1.sortWith(cmp)
        ring2.sortWith(cmp)

        // Mark desired GPU chunks resident
        for (p in ring0) residentGpuKeys.add(p.key)
        for (p in ring1) residentGpuKeys.add(p.key)

        // Evict only chunks strictly outside unloadRadius (hysteresis prevents seam thrash)
        val evictions = ArrayList<StreamChunkKey>()
        val iter = residentGpuKeys.iterator()
        while (iter.hasNext()) {
            val k = iter.next()
            val cheb = maxOf(kotlin.math.abs(k.cx - centerCx), kotlin.math.abs(k.cz - centerCz))
            if (cheb > unloadRadius) {
                evictions.add(k)
                iter.remove()
            }
        }
        evictions.sortWith(compareBy({ it.cz }, { it.cx }))

        return StreamingPlan(
            epoch = epoch,
            centerCx = centerCx,
            centerCz = centerCz,
            degradeLevel = degradeLevel,
            ring0Load = ring0,
            ring1Load = ring1,
            ring2Prefetch = ring2,
            evictFromGpu = evictions
        )
    }

    fun metrics(): StreamingPlannerMetrics = StreamingPlannerMetrics(
        epoch = epoch,
        degradeLevel = degradeLevel,
        cacheEntries = layoutCache.size,
        cacheBytes = currentCacheBytes,
        cacheHits = cacheHits,
        cacheMisses = cacheMisses,
        cacheEvictions = cacheEvictions,
        staleEpochDiscards = staleEpochDiscards,
        lastDegradeLog = lastDegradeLog
    )

    private fun quantizeDir(v: Double): Int = when {
        v > 0.25 -> 1
        v < -0.25 -> -1
        else -> 0
    }
}
