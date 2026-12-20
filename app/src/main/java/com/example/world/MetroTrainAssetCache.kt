package com.example.world

import android.content.ComponentCallbacks2
import android.content.res.AssetManager
import android.util.Log
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/**
 * Process-lifetime cache for raw `metro_train.glb` bytes held in a direct ByteBuffer (off Java heap).
 * Never caches FilamentAsset instances across Engine destruction or backend switches.
 * Validates exact byte size (24,529,560 B) and SHA-256 on every disk read.
 * On severe onTrimMemory while backgrounded, releases the direct buffer and re-reads once on resume.
 */
object MetroTrainAssetCache {
    private const val TAG = "MetroTrainAssetCache"
    const val ASSET_PATH = MetroTrainGeometrySpec.ASSET_PATH
    const val EXPECTED_BYTES = MetroTrainGeometrySpec.EXPECTED_BYTES
    const val EXPECTED_SHA256 = MetroTrainGeometrySpec.EXPECTED_SHA256

    @Volatile
    private var cachedBuffer: ByteBuffer? = null

    @Volatile
    var loadCount: Int = 0
        private set

    @Volatile
    var reloadCount: Int = 0
        private set

    @Volatile
    var trimEvictionCount: Int = 0
        private set

    @Volatile
    var fallbackCount: Int = 0
        private set

    @Volatile
    var lastChecksumOk: Boolean = false
        private set

    @Volatile
    var lastShaVerifyMs: Long = -1L
        private set

    @Volatile
    var lastError: String? = null
        private set

    val isResident: Boolean
        get() = cachedBuffer != null

    val cachedBytes: Int
        get() = cachedBuffer?.capacity() ?: 0

    /**
     * Returns a read-only direct ByteBuffer view positioned at 0 (never mutates shared cursor).
     * Re-reads from assets only on initial load or after a severe memory trim eviction.
     */
    @Synchronized
    fun getOrLoad(assetManager: AssetManager): ByteBuffer? {
        cachedBuffer?.let { existing ->
            return existing.asReadOnlyBuffer().apply { clear() }
        }
        val isReload = loadCount > 0
        return runCatching {
            val streamBytes = assetManager.open(ASSET_PATH).use { it.readBytes() }
            if (streamBytes.size != EXPECTED_BYTES) {
                val msg = "metro_train.glb size mismatch: got=${streamBytes.size} expected=$EXPECTED_BYTES"
                lastError = msg
                lastChecksumOk = false
                fallbackCount++
                Log.e(TAG, msg)
                return null
            }
            val verifyStartNs = System.nanoTime()
            val digest = MessageDigest.getInstance("SHA-256")
            val shaHex = digest.digest(streamBytes).joinToString("") { "%02x".format(Locale.ROOT, it) }
            val verifyMs = (System.nanoTime() - verifyStartNs) / 1_000_000L
            lastShaVerifyMs = verifyMs
            if (shaHex != EXPECTED_SHA256) {
                val msg = "metro_train.glb SHA-256 mismatch: got=$shaHex expected=$EXPECTED_SHA256"
                lastError = msg
                lastChecksumOk = false
                fallbackCount++
                Log.e(TAG, msg)
                return null
            }
            val direct = ByteBuffer.allocateDirect(streamBytes.size).apply {
                put(streamBytes)
                flip()
            }
            cachedBuffer = direct
            loadCount++
            if (isReload) reloadCount++
            lastChecksumOk = true
            lastError = null
            Log.i(
                TAG,
                "Cached $ASSET_PATH in direct ByteBuffer (${direct.capacity()} B, sha256=OK in ${verifyMs}ms, loads=$loadCount, reloads=$reloadCount)"
            )
            direct.asReadOnlyBuffer().apply { clear() }
        }.getOrElse { err ->
            lastError = err.message ?: err.javaClass.simpleName
            lastChecksumOk = false
            fallbackCount++
            Log.e(TAG, "Failed to read $ASSET_PATH: $lastError", err)
            null
        }
    }

    /**
     * Releases the direct ByteBuffer only when backgrounded at a severe trim level.
     * Re-reads automatically once on next Engine build / resume.
     */
    @Synchronized
    fun onTrimMemory(level: Int, isBackgrounded: Boolean): Boolean {
        if (!isBackgrounded || cachedBuffer == null) return false
        val severe = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (!severe) return false
        cachedBuffer = null
        trimEvictionCount++
        Log.w(
            TAG,
            "Released direct ByteBuffer cache on trimMemory(level=$level, bg=true); evictions=$trimEvictionCount"
        )
        return true
    }

    fun debugSummary(): String =
        "GLB=${if (isResident) "${cachedBytes / 1_048_576}MB" else "EVICT"} L=$loadCount R=$reloadCount T=$trimEvictionCount F=$fallbackCount SHA=${if (lastShaVerifyMs >= 0) "${lastShaVerifyMs}ms" else "--"}"

    @Synchronized
    internal fun resetForTest() {
        cachedBuffer = null
        loadCount = 0
        reloadCount = 0
        trimEvictionCount = 0
        fallbackCount = 0
        lastChecksumOk = false
        lastShaVerifyMs = -1L
        lastError = null
    }
}
