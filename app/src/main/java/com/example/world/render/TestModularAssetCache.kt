package com.example.world.render

import android.content.ComponentCallbacks2
import android.content.res.AssetManager
import android.util.Log
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/**
 * Process-lifetime cache for raw test_modular.glb bytes in a direct ByteBuffer (off Java heap).
 * Strictly debug-only (POS DBG preview): never loaded during normal gameplay unless explicitly
 * toggled on. Verifies exact size (1,086,368 B) and SHA-256 on every disk read.
 */
object TestModularAssetCache {
    private const val TAG = "TestModularAssetCache"
    const val ASSET_PATH = "models/test_modular.glb"
    const val EXPECTED_BYTES = 1_086_368
    const val EXPECTED_SHA256 =
        "0fb5ef51ca033864b8a7d44c3b136bff2f908a2eb1511c7705f0e58403fb1876"

    /** 12 embedded 1024x1024 JPEG maps decode to ~48 MiB RGBA8 / ~64 MiB with mipmaps on GPU. */
    const val ESTIMATED_GPU_MIPS_BYTES = 67_108_864L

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
