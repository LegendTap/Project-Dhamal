package com.example.graphics

import java.util.IdentityHashMap
import kotlin.math.abs

/**
 * Pure-Kotlin immutable key, dirty-check tracker, and deferred-destruction queue for Filament
 * [ColorGrading] handles. Prevents redundant allocations per frame and guarantees old handles
 * survive multiple rendered frames before being destroyed exactly once.
 */
data class ColorGradingKey(
    val exposure: Float,
    val contrast: Float,
    val saturation: Float,
    val presetName: String
) {
    fun roughlyEquals(other: ColorGradingKey, epsilon: Float = EPSILON): Boolean =
        presetName == other.presetName &&
            abs(exposure - other.exposure) <= epsilon &&
            abs(contrast - other.contrast) <= epsilon &&
            abs(saturation - other.saturation) <= epsilon

    companion object {
        const val EPSILON = 0.005f

        val BASELINE = ColorGradingKey(
            exposure = 0.0f,
            contrast = 1.06f,
            saturation = 0.88f,
            presetName = "MEDIUM"
        )
    }
}

/**
 * Defers destruction of replaced GPU handles by [retireAfterFrames] rendered frames and
 * de-duplicates by object identity so double-destroy is impossible.
 */
class DeferredHandleRetirer<T : Any>(
    val retireAfterFrames: Int = DEFAULT_RETIRE_AFTER_FRAMES
) {
    private data class Entry<T>(val handle: T, var framesRemaining: Int)

    private val queue = ArrayDeque<Entry<T>>()
    private val queuedSet = IdentityHashMap<T, Boolean>()
    private val destroyedSet = IdentityHashMap<T, Boolean>()

    val pendingCount: Int
        get() = queue.size

    fun enqueue(handle: T) {
        if (destroyedSet.containsKey(handle) || queuedSet.containsKey(handle)) return
        queue.addLast(Entry(handle, retireAfterFrames.coerceAtLeast(1)))
        queuedSet[handle] = java.lang.Boolean.TRUE
    }

    fun tickFrame(destroy: (T) -> Unit): Int {
        if (queue.isEmpty()) return 0
        var destroyedNow = 0
        val count = queue.size
        repeat(count) {
            val entry = queue.removeFirst()
            entry.framesRemaining--
            if (entry.framesRemaining <= 0) {
                queuedSet.remove(entry.handle)
                if (!destroyedSet.containsKey(entry.handle)) {
                    destroyedSet[entry.handle] = java.lang.Boolean.TRUE
                    destroy(entry.handle)
                    destroyedNow++
                }
            } else {
                queue.addLast(entry)
            }
        }
        return destroyedNow
    }

    fun drainAll(destroy: (T) -> Unit): Int {
        var destroyedNow = 0
        while (queue.isNotEmpty()) {
            val entry = queue.removeFirst()
            queuedSet.remove(entry.handle)
            if (!destroyedSet.containsKey(entry.handle)) {
                destroyedSet[entry.handle] = java.lang.Boolean.TRUE
                destroy(entry.handle)
                destroyedNow++
            }
        }
        return destroyedNow
    }

    fun destroyActiveIfNeeded(handle: T, destroy: (T) -> Unit): Boolean {
        queuedSet.remove(handle)
        if (destroyedSet.containsKey(handle)) return false
        destroyedSet[handle] = java.lang.Boolean.TRUE
        destroy(handle)
        return true
    }

    fun reset() {
        queue.clear()
        queuedSet.clear()
        destroyedSet.clear()
    }

    companion object {
        const val DEFAULT_RETIRE_AFTER_FRAMES = 3
    }
}

class ColorGradingCacheTracker {
    var activeKey: ColorGradingKey? = null
        private set

    var rebuildCount: Int = 0
        private set

    var retireQueuedCount: Int = 0
        private set

    var destroyCount: Int = 0
        private set

    val pendingRetireCount: Int
        get() = retireQueuedCount - (destroyCount - if (activeKey == null && rebuildCount > 0) 1 else 0)

    val liveHandleCount: Int
        get() = rebuildCount - destroyCount

    fun needsRebuild(candidate: ColorGradingKey): Boolean {
        val current = activeKey ?: return true
        return !current.roughlyEquals(candidate)
    }

    /**
     * Records a rebuild if [candidate] differs from the active key beyond tolerance.
     * The prior handle is counted as queued for deferred retirement until [onDeferredDestroyed]
     * or [onDestroy] fires.
     */
    fun markIfDirty(candidate: ColorGradingKey): Boolean {
        if (!needsRebuild(candidate)) return false
        if (activeKey != null) {
            retireQueuedCount++
        }
        rebuildCount++
        activeKey = candidate
        return true
    }

    fun onDeferredDestroyed(count: Int = 1) {
        if (count > 0) {
            destroyCount = (destroyCount + count).coerceAtMost(rebuildCount)
        }
    }

    fun onDestroy(remainingDestroyed: Int = liveHandleCount) {
        if (remainingDestroyed > 0) {
            destroyCount = (destroyCount + remainingDestroyed).coerceAtMost(rebuildCount)
        }
        activeKey = null
    }
}
