package com.example.world.render

import android.content.ComponentCallbacks2
import android.content.res.AssetManager
import android.util.Log
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/**
 * Process-lifetime cache for raw `models/metro_floor_wall.glb` bytes in a direct ByteBuffer.
 * Uses the floor+wall-only pack (391,952 B on disk; ~20.00 MiB estimated decoded RGBA8+mips)
 * rather than a full 4-piece modular pack (~40.00 MiB est.), saving ~20 MiB GPU RAM and structurally
 * omitting TRACK_BED and CEILING.
 *
 * Verifies exact byte size and SHA-256 on every disk read. Loaded once; disposed with Engine.
 */
object MetroModularAssetCache {
    private const val TAG = "MetroModularAssetCache"
    const val ASSET_PATH = "models/metro_floor_wall.glb"
    const val EXPECTED_BYTES = 391_952
    const val EXPECTED_SHA256 =
        "f5d696f28cc7a8c8db2e108d067a23b129308bb00c4026b07fa13be3ab016df6"

    /**
     * ESTIMATE ONLY: 3x 1024x1024 + 3x 512x512 RGBA8 textures * 4/3 mip chain ≈ 20,970,993 B (~20.00 MiB).
     * Actual GPU allocation depends on driver padding and texture compression.
     */
    const val ESTIMATED_GPU_MIPS_BYTES = 20_970_993L

    @Volatile
    private var cachedBuffer: ByteBuffer? = null

    @Volatile
    var loadCount: Int = 0
        private set

    @Volatile
    var trimEvictionCount: Int = 0
        private set

    @Volatile
    var lastShaVerifyMs: Long = -1L
        private set

    @Volatile
    var lastDiskLoadMs: Long = -1L
        private set

    @Volatile
    var lastError: String? = null
        private set

    val isResident: Boolean
        get() = cachedBuffer != null

    val cachedBytes: Int
        get() = cachedBuffer?.capacity() ?: 0

    @Synchronized
    fun getOrLoad(assetManager: AssetManager): ByteBuffer? {
        cachedBuffer?.let { existing ->
            return existing.asReadOnlyBuffer().apply { clear() }
        }
        val totalStartNs = System.nanoTime()
        return runCatching {
            val bytes = assetManager.open(ASSET_PATH).use { it.readBytes() }
            if (bytes.size != EXPECTED_BYTES) {
                lastError = "Size mismatch: got=${bytes.size} expected=$EXPECTED_BYTES"
                Log.e(TAG, lastError!!)
                return null
            }
            val shaStartNs = System.nanoTime()
            val shaHex = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(Locale.ROOT, it) }
            lastShaVerifyMs = (System.nanoTime() - shaStartNs) / 1_000_000L
            if (shaHex != EXPECTED_SHA256) {
                lastError = "SHA-256 mismatch: got=$shaHex"
                Log.e(TAG, lastError!!)
                return null
            }
            val direct = ByteBuffer.allocateDirect(bytes.size).apply {
                put(bytes)
                flip()
            }
            cachedBuffer = direct
            loadCount++
            lastDiskLoadMs = (System.nanoTime() - totalStartNs) / 1_000_000L
            lastError = null
            Log.i(TAG, "Cached $ASSET_PATH (${direct.capacity()} B, sha=${lastShaVerifyMs}ms, total=${lastDiskLoadMs}ms)")
            direct.asReadOnlyBuffer().apply { clear() }
        }.getOrElse { err ->
            lastError = err.message ?: err.javaClass.simpleName
            Log.e(TAG, "Failed to read $ASSET_PATH: $lastError", err)
            null
        }
    }

    @Synchronized
    fun onTrimMemory(level: Int, isBackgrounded: Boolean): Boolean {
        if (!isBackgrounded || cachedBuffer == null) return false
        if (level < ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) return false
        cachedBuffer = null
        trimEvictionCount++
        Log.w(TAG, "Evicted $ASSET_PATH direct buffer on trimMemory(level=$level, bg=true)")
        return true
    }

    @Synchronized
    internal fun resetForTest() {
        cachedBuffer = null
        loadCount = 0
        trimEvictionCount = 0
        lastShaVerifyMs = -1L
        lastDiskLoadMs = -1L
        lastError = null
    }
}
