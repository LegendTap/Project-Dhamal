package com.example.world

import java.util.Collections

/**
 * Thread-safe, dirty-flagged, read-only collider snapshot cache (UNI 4v 4E).
 * Returns the exact same immutable List instance when nothing has been invalidated,
 * and constructs a fresh unmodifiable copy only after invalidation.
 * Any snapshot held by a caller or background thread is never mutated later.
 */
class ColliderSnapshotCache {
    @Volatile
    private var cachedSnapshot: List<AabbCollider>? = null

    @Volatile
    private var dirty: Boolean = true

    @Volatile
    var rebuildCount: Long = 0L
        private set

    @Volatile
    var version: Long = 0L
        private set

    fun invalidate() {
        dirty = true
    }

    fun getOrBuild(builder: () -> List<AabbCollider>): List<AabbCollider> {
        val current = cachedSnapshot
        if (!dirty && current != null) {
            return current
        }
        synchronized(this) {
            val recheck = cachedSnapshot
            if (!dirty && recheck != null) {
                return recheck
            }
            val fresh = Collections.unmodifiableList(ArrayList(builder()))
            cachedSnapshot = fresh
            dirty = false
            rebuildCount++
            version++
            return fresh
        }
    }
}
