package com.example.graphics

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Versioned, integrity-checked persistent bytecode cache for runtime-compiled Filament materials.
 * Pure Kotlin (zero android.* / Filament dependencies) so keying, atomic write, corruption
 * recovery, eviction, and hit/miss accounting are JVM-unit-testable.
 *
 * Strictly stores raw ByteArray payloads encoded as "FMTC" v10 — NEVER Engine/Material handles.
 *
 * File format (little-endian):
 *   [4B magic "FMTC"] [4B schemaVersion=10] [4B payloadLen] [32B payloadSha256] [payloadLen B bytecode]
 */
data class MaterialCacheKey(
    val filamentVersion: String,
    val backend: String,
    val targetApi: String,
    val platform: String,
    val materialName: String,
    val optionsSignature: String,
    val sourceHash: String
) {
    fun toDigest(): String {
        val canonical = buildString {
            append("v=").append(CACHE_SCHEMA_VERSION)
            append("|fil=").append(filamentVersion)
            append("|api=").append(backend)
            append("|tapi=").append(targetApi)
            append("|plat=").append(platform)
            append("|mat=").append(materialName)
            append("|opt=").append(optionsSignature)
            append("|src=").append(sourceHash)
        }
        return RuntimeMaterialCache.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val CACHE_SCHEMA_VERSION = 10
        const val DEFAULT_PLATFORM = "MOBILE"
    }
}

data class MaterialCacheStats(
    val hits: Int,
    val misses: Int,
    val corruptRecoveries: Int,
    val writes: Int,
    val bytesWritten: Long,
    val evictions: Int
)

data class BreadcrumbRecoveryDecision(
    val previousLaunchAborted: Boolean,
    val forceFallbackToVulkan: Boolean,
    val diagnosticLabel: String?
)

/**
 * Pure-Kotlin constants and startup recovery rules for persistent backend-switch breadcrumbs.
 * Written synchronously before critical Vulkan <-> OpenGL ES 3.2 transitions and cleared once
 * the target backend completes its first rendered frame.
 */
object BackendSwitchBreadcrumb {
    const val KEY_LAST_STEP = "last_backend_switch_step"
    const val KEY_PENDING_TARGET = "pending_backend_target"

    const val STEP_DETACH_OLD = "DETACH_OLD"
    const val STEP_DESTROY_OLD = "DESTROY_OLD"
    const val STEP_DESTROY_STOP_LOOP = "DESTROY_STOP_LOOP"
    const val STEP_DESTROY_FLUSH = "DESTROY_FLUSH"
    const val STEP_DESTROY_PLANAR = "DESTROY_PLANAR"
    const val STEP_DESTROY_LIGHTING = "DESTROY_LIGHTING"
    const val STEP_DESTROY_TRAIN = "DESTROY_TRAIN"
    const val STEP_DESTROY_LINING = "DESTROY_LINING"
    const val STEP_DESTROY_WORLD = "DESTROY_WORLD"
    const val STEP_DESTROY_STALKER = "DESTROY_STALKER"
    const val STEP_DESTROY_MATERIALS = "DESTROY_MATERIALS"
    const val STEP_DESTROY_SWAPCHAIN = "DESTROY_SWAPCHAIN"
    const val STEP_DESTROY_VIEW_SCENE = "DESTROY_VIEW_SCENE"
    const val STEP_DESTROY_ENGINE = "DESTROY_ENGINE"
    const val STEP_WAIT_SURFACE_GONE = "WAIT_SURFACE_GONE"
    const val STEP_CREATE_NEW_ENGINE = "CREATE_NEW_ENGINE"
    const val STEP_CREATE_ENGINE = "CREATE_ENGINE"
    const val STEP_CREATE_MATERIALS = "CREATE_MATERIALS"
    const val STEP_CREATE_SWAPCHAIN = "CREATE_SWAPCHAIN"
    const val STEP_INIT_WORLD = "INIT_WORLD"
    const val STEP_ATTACH_SURFACE = "ATTACH_SURFACE"
    const val STEP_FIRST_FRAME_OK = "FIRST_FRAME_OK"

    /**
     * Authoritative reverse-order Filament teardown sequence guaranteeing:
     * - no frames/callbacks run during teardown,
     * - swapchain is detached & destroyed once after GPU flush,
     * - Renderables/Materials/MaterialInstances referencing reflection/door textures are
     *   destroyed strictly BEFORE those textures,
     * - View/Scene/Camera are detached & destroyed before Engine.destroy().
     */
    val SAFE_TEARDOWN_ORDER: List<String> = listOf(
        STEP_DESTROY_STOP_LOOP,
        STEP_DESTROY_FLUSH,
        STEP_DESTROY_SWAPCHAIN,
        STEP_DESTROY_LIGHTING,
        STEP_DESTROY_TRAIN,
        STEP_DESTROY_LINING,
        STEP_DESTROY_WORLD,
        STEP_DESTROY_STALKER,
        STEP_DESTROY_MATERIALS,
        STEP_DESTROY_PLANAR,
        STEP_DESTROY_VIEW_SCENE,
        STEP_DESTROY_ENGINE
    )

    fun evaluateStartupRecovery(
        lastStep: String?,
        pendingTarget: String?
    ): BreadcrumbRecoveryDecision {
        val normalizedStep = lastStep?.trim().orEmpty()
        if (normalizedStep.isEmpty() || normalizedStep == STEP_FIRST_FRAME_OK) {
            return BreadcrumbRecoveryDecision(
                previousLaunchAborted = false,
                forceFallbackToVulkan = false,
                diagnosticLabel = null
            )
        }
        val target = pendingTarget?.trim()?.takeIf { it.isNotEmpty() } ?: "UNKNOWN"
        val forceVulkan = target.contains("OPENGL", ignoreCase = true)
        return BreadcrumbRecoveryDecision(
            previousLaunchAborted = true,
            forceFallbackToVulkan = forceVulkan,
            diagnosticLabel = "PREV ABORT @ $normalizedStep ($target)"
        )
    }
}

/**
 * Pure-Kotlin teardown guard preventing double-destroy of SwapChain/View/Engine handles
 * across concurrent `onDetachedFromSurface()`, `switchBackend()`, and `onDestroy()` calls.
 */
class EngineTeardownGuard {
    private var tearingDown: Boolean = false
    private var swapChainDestroyed: Boolean = false
    private val completedSteps = mutableListOf<String>()

    val isTearingDown: Boolean get() = synchronized(this) { tearingDown }
    val steps: List<String> get() = synchronized(this) { completedSteps.toList() }

    fun beginTeardown(): Boolean = synchronized(this) {
        if (tearingDown) return false
        tearingDown = true
        swapChainDestroyed = false
        completedSteps.clear()
        true
    }

    fun markSwapChainDestroyedOnce(): Boolean = synchronized(this) {
        if (swapChainDestroyed) return false
        swapChainDestroyed = true
        true
    }

    fun recordStep(step: String) = synchronized(this) {
        completedSteps.add(step)
    }

    fun endTeardownAfterRecreate() = synchronized(this) {
        tearingDown = false
        swapChainDestroyed = false
        completedSteps.clear()
    }
}

/**
 * Pure-Kotlin state machine guaranteeing backend-switch flags and HUD visibility always recover,
 * even when teardown or engine creation throws.
 */
class BackendSwitchState {
    @Volatile
    var isSwitching: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun <T> runSwitch(block: () -> T): Result<T>? {
        synchronized(this) {
            if (isSwitching) return null
            isSwitching = true
        }
        return try {
            val value = block()
            lastError = null
            Result.success(value)
        } catch (err: Throwable) {
            lastError = err.message ?: err.javaClass.simpleName
            Result.failure(err)
        } finally {
            synchronized(this) {
                isSwitching = false
            }
        }
    }

    fun beginDeferredSwitch(): Boolean = synchronized(this) {
        if (isSwitching) return false
        isSwitching = true
        true
    }

    fun finishDeferredSwitch(error: Throwable? = null) {
        lastError = error?.let { it.message ?: it.javaClass.simpleName }
        synchronized(this) {
            isSwitching = false
        }
    }

    fun clearError() {
        lastError = null
    }
}

class RuntimeMaterialCache(
    private val cacheDir: File?,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES
) {
    private val hits = AtomicInteger(0)
    private val misses = AtomicInteger(0)
    private val corruptRecoveries = AtomicInteger(0)
    private val writes = AtomicInteger(0)
    private val bytesWritten = AtomicLong(0L)
    private val evictions = AtomicInteger(0)
    private val lock = Any()

    fun getStats(): MaterialCacheStats = MaterialCacheStats(
        hits = hits.get(),
        misses = misses.get(),
        corruptRecoveries = corruptRecoveries.get(),
        writes = writes.get(),
        bytesWritten = bytesWritten.get(),
        evictions = evictions.get()
    )

    fun load(key: MaterialCacheKey): ByteBuffer? {
        val dir = cacheDir ?: run {
            misses.incrementAndGet()
            return null
        }
        val file = File(dir, "${key.toDigest()}.fmat")
        synchronized(lock) {
            if (!file.isFile) {
                misses.incrementAndGet()
                return null
            }
            return try {
                val raw = file.readBytes()
                val payload = decodeAndValidate(raw)
                if (payload == null) {
                    file.delete()
                    corruptRecoveries.incrementAndGet()
                    misses.incrementAndGet()
                    null
                } else {
                    file.setLastModified(System.currentTimeMillis())
                    hits.incrementAndGet()
                    ByteBuffer.allocateDirect(payload.size).apply {
                        put(payload)
                        flip()
                    }
                }
            } catch (_: Throwable) {
                runCatching { file.delete() }
                corruptRecoveries.incrementAndGet()
                misses.incrementAndGet()
                null
            }
        }
    }

    fun invalidate(key: MaterialCacheKey): Boolean {
        val dir = cacheDir ?: return false
        val file = File(dir, "${key.toDigest()}.fmat")
        val tmp = File(dir, "${key.toDigest()}.fmat.tmp")
        synchronized(lock) {
            runCatching { if (tmp.exists()) tmp.delete() }
            val deleted = runCatching { file.isFile && file.delete() }.getOrDefault(false)
            if (deleted) {
                corruptRecoveries.incrementAndGet()
            }
            return deleted
        }
    }

    fun store(key: MaterialCacheKey, payload: ByteArray): Boolean {
        val dir = cacheDir ?: return false
        if (payload.isEmpty()) return false
        val file = File(dir, "${key.toDigest()}.fmat")
        val tmp = File(dir, "${key.toDigest()}.fmat.tmp")
        synchronized(lock) {
            return try {
                if (!dir.exists()) dir.mkdirs()
                val encoded = encode(payload)
                tmp.writeBytes(encoded)
                // Attempt POSIX atomic replace first before falling back to delete + write.
                val renamed = tmp.renameTo(file)
                if (!renamed) {
                    if (file.exists()) file.delete()
                    if (!tmp.renameTo(file)) {
                        file.writeBytes(encoded)
                        tmp.delete()
                    }
                }
                writes.incrementAndGet()
                bytesWritten.addAndGet(encoded.size.toLong())
                evictIfNeededLocked(dir)
                true
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                false
            }
        }
    }

    fun loadOrCompile(
        key: MaterialCacheKey,
        compile: () -> ByteBuffer
    ): ByteBuffer {
        load(key)?.let { return it }
        return compileAndStore(key, compile)
    }

    /**
     * Loads cached bytecode and constructs the runtime object via [build].
     * If loading a cached entry fails inside [build] (corrupt or driver-rejected payload),
     * the cached file is purged immediately and [compile] + [build] is retried from scratch.
     */
    fun <T> loadOrCompileWithFallback(
        key: MaterialCacheKey,
        compile: () -> ByteBuffer,
        build: (ByteBuffer) -> T
    ): T {
        val cached = load(key)
        if (cached != null) {
            try {
                return build(cached)
            } catch (_: Throwable) {
                invalidate(key)
            }
        }
        val fresh = compileAndStore(key, compile)
        return build(fresh)
    }

    private fun compileAndStore(
        key: MaterialCacheKey,
        compile: () -> ByteBuffer
    ): ByteBuffer {
        val compiled = compile()
        val copy = compiled.duplicate()
        val bytes = ByteArray(copy.remaining())
        copy.get(bytes)
        store(key, bytes)
        return ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            flip()
        }
    }

    fun clear() {
        val dir = cacheDir ?: return
        synchronized(lock) {
            dir.listFiles()?.filter { it.name.endsWith(".fmat") || it.name.endsWith(".fmat.tmp") }
                ?.forEach { it.delete() }
        }
    }

    private fun evictIfNeededLocked(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".fmat") }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList() ?: return
        var totalBytes = files.sumOf { it.length() }
        while (files.size > maxEntries || totalBytes > maxTotalBytes) {
            val oldest = files.removeAt(0)
            val sz = oldest.length()
            if (oldest.delete()) {
                totalBytes -= sz
                evictions.incrementAndGet()
            }
        }
    }

    companion object {
        const val FILAMENT_VERSION = "1.82.0"
        const val MAGIC = 0x43544D46 // "FMTC" LE
        const val HEADER_BYTES = 4 + 4 + 4 + 32
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_MAX_TOTAL_BYTES = 16L * 1024L * 1024L

        @Volatile
        var shared: RuntimeMaterialCache = RuntimeMaterialCache(null)
            private set

        fun configureShared(cacheRootDir: File?) {
            val subDir = cacheRootDir?.let { File(it, "filament_mat_cache_v${MaterialCacheKey.CACHE_SCHEMA_VERSION}") }
            shared = RuntimeMaterialCache(subDir)
        }

        /**
         * Validates that cache keys strictly use a resolved graphics API backend
         * (`VULKAN` or `OPENGL`) and never `"AUTO"` or blank/stale strings.
         */
        fun resolveBackendKey(backendName: String): String {
            val normalized = backendName.trim().uppercase(Locale.ROOT)
            require(normalized.isNotEmpty() && !normalized.contains("AUTO")) {
                "Cache key backend must be a resolved API (VULKAN/OPENGL), got: '$backendName'"
            }
            return when (normalized) {
                "VULKAN" -> "VULKAN"
                "OPENGL", "OPENGL ES", "OPENGL ES 3.2", "GLES" -> "OPENGL"
                else -> throw IllegalArgumentException(
                    "Unsupported resolved cache backend: '$backendName' (expected VULKAN or OPENGL)"
                )
            }
        }

        fun sha256Bytes(bytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(bytes)

        fun sha256Hex(bytes: ByteArray): String =
            sha256Bytes(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

        fun keyFor(
            backend: String,
            materialName: String,
            optionsSignature: String,
            fragmentSource: String,
            targetApi: String = backend,
            platform: String = MaterialCacheKey.DEFAULT_PLATFORM
        ): MaterialCacheKey {
            val resolvedBackend = resolveBackendKey(backend)
            val resolvedTargetApi = resolveBackendKey(targetApi)
            val resolvedPlatform = platform.trim().uppercase(Locale.ROOT)
            require(resolvedPlatform.isNotEmpty()) {
                "Cache key platform must be non-empty, got: '$platform'"
            }
            return MaterialCacheKey(
                filamentVersion = FILAMENT_VERSION,
                backend = resolvedBackend,
                targetApi = resolvedTargetApi,
                platform = resolvedPlatform,
                materialName = materialName,
                optionsSignature = optionsSignature,
                sourceHash = sha256Hex(fragmentSource.toByteArray(Charsets.UTF_8))
            )
        }

        internal fun encode(payload: ByteArray): ByteArray {
            val digest = sha256Bytes(payload)
            val buf = ByteBuffer.allocate(HEADER_BYTES + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(MAGIC)
            buf.putInt(MaterialCacheKey.CACHE_SCHEMA_VERSION)
            buf.putInt(payload.size)
            buf.put(digest)
            buf.put(payload)
            return buf.array()
        }

        internal fun decodeAndValidate(raw: ByteArray): ByteArray? {
            if (raw.size < HEADER_BYTES) return null
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.int != MAGIC) return null
            if (buf.int != MaterialCacheKey.CACHE_SCHEMA_VERSION) return null
            val payloadLen = buf.int
            if (payloadLen <= 0 || payloadLen != raw.size - HEADER_BYTES) return null
            val expectedHash = ByteArray(32)
            buf.get(expectedHash)
            val payload = ByteArray(payloadLen)
            buf.get(payload)
            val actualHash = sha256Bytes(payload)
            return if (expectedHash.contentEquals(actualHash)) payload else null
        }
    }
}
