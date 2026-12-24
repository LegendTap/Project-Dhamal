package com.example

import com.example.graphics.ColorGradingCacheTracker
import com.example.graphics.ColorGradingKey
import com.example.graphics.MaterialCacheKey
import com.example.graphics.RuntimeMaterialCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

class Phase5CRenderingCacheTest {

    @Test
    fun materialCacheKeyChangesWhenVersionBackendOptionsOrSourceChange() {
        val base = RuntimeMaterialCache.keyFor("VULKAN", "Water", "optA", "void material(){}")
        val diffBackend = RuntimeMaterialCache.keyFor("OPENGL", "Water", "optA", "void material(){}")
        val diffOpts = RuntimeMaterialCache.keyFor("VULKAN", "Water", "optB", "void material(){}")
        val diffSource = RuntimeMaterialCache.keyFor("VULKAN", "Water", "optA", "void material(){ /*v2*/ }")
        val diffFilament = base.copy(filamentVersion = "1.83.0")

        assertNotEquals(base.toDigest(), diffBackend.toDigest())
        assertNotEquals(base.toDigest(), diffOpts.toDigest())
        assertNotEquals(base.toDigest(), diffSource.toDigest())
        assertNotEquals(base.toDigest(), diffFilament.toDigest())
    }

    @Test
    fun materialCacheMissStoresThenHitsAndCountsStats() {
        val tmpDir = Files.createTempDirectory("fmat_test_hit").toFile()
        try {
            val cache = RuntimeMaterialCache(tmpDir)
            val key = RuntimeMaterialCache.keyFor("VULKAN", "Concrete", "PERF", "src1")
            var compileCalls = 0
            val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)

            val first = cache.loadOrCompile(key) {
                compileCalls++
                ByteBuffer.wrap(payload.copyOf())
            }
            val firstBytes = ByteArray(first.remaining()).also { first.get(it) }
            assertEquals(1, compileCalls)
            assertTrue(payload.contentEquals(firstBytes))

            val second = cache.loadOrCompile(key) {
                compileCalls++
                ByteBuffer.wrap(byteArrayOf(99))
            }
            val secondBytes = ByteArray(second.remaining()).also { second.get(it) }
            assertEquals(1, compileCalls)
            assertTrue(payload.contentEquals(secondBytes))

            val stats = cache.getStats()
            assertEquals(1, stats.misses)
            assertEquals(1, stats.hits)
            assertEquals(1, stats.writes)
            assertEquals(0, stats.corruptRecoveries)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun materialCacheDetectsCorruptionDeletesEntryAndFallsBackToRecompile() {
        val tmpDir = Files.createTempDirectory("fmat_test_corrupt").toFile()
        try {
            val cache = RuntimeMaterialCache(tmpDir)
            val key = RuntimeMaterialCache.keyFor("OPENGL", "Tiles", "PERF", "srcTiles")
            val validPayload = byteArrayOf(10, 20, 30, 40, 50)
            assertTrue(cache.store(key, validPayload))

            val file = File(tmpDir, "${key.toDigest()}.fmat")
            assertTrue(file.isFile)
            val tampered = file.readBytes()
            tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
            file.writeBytes(tampered)

            assertNull(cache.load(key))
            assertFalse("Corrupt file should be purged", file.exists())
            assertEquals(1, cache.getStats().corruptRecoveries)

            val rebuilt = cache.loadOrCompile(key) { ByteBuffer.wrap(validPayload.copyOf()) }
            assertNotNull(rebuilt)
            assertEquals(validPayload.size, rebuilt.remaining())
            assertTrue(file.isFile)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun materialCacheEvictsOldestEntriesBeyondMaxEntries() {
        val tmpDir = Files.createTempDirectory("fmat_test_evict").toFile()
        try {
            val cache = RuntimeMaterialCache(tmpDir, maxEntries = 2, maxTotalBytes = 1024L * 1024L)
            val k1 = RuntimeMaterialCache.keyFor("VULKAN", "M1", "PERF", "s1")
            val k2 = RuntimeMaterialCache.keyFor("VULKAN", "M2", "PERF", "s2")
            val k3 = RuntimeMaterialCache.keyFor("VULKAN", "M3", "PERF", "s3")

            cache.store(k1, byteArrayOf(1, 2, 3))
            Thread.sleep(15)
            cache.store(k2, byteArrayOf(4, 5, 6))
            Thread.sleep(15)
            cache.store(k3, byteArrayOf(7, 8, 9))

            val remaining = tmpDir.listFiles()?.count { it.name.endsWith(".fmat") } ?: 0
            assertEquals(2, remaining)
            assertEquals(1, cache.getStats().evictions)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun colorGradingTrackerRebuildsOnlyWhenDirtyAndBalancesDestroys() {
        val tracker = ColorGradingCacheTracker()
        val kMed = ColorGradingKey(0.0f, 1.06f, 0.88f, "MEDIUM")
        val kMedJitter = ColorGradingKey(0.001f, 1.061f, 0.881f, "MEDIUM")
        val kLow = ColorGradingKey(0.0f, 1.06f, 0.88f, "LOW")
        val kBunker = ColorGradingKey(-0.04f, 1.11f, 0.82f, "LOW")

        assertTrue(tracker.markIfDirty(kMed))
        assertFalse(tracker.markIfDirty(kMedJitter))
        assertTrue(tracker.markIfDirty(kLow))
        assertTrue(tracker.markIfDirty(kBunker))
        assertEquals(3, tracker.rebuildCount)
        assertEquals(2, tracker.retireQueuedCount)
        assertEquals(0, tracker.destroyCount)
        assertEquals(3, tracker.liveHandleCount)

        tracker.onDeferredDestroyed(2)
        assertEquals(2, tracker.destroyCount)
        assertEquals(1, tracker.liveHandleCount)

        tracker.onDestroy()
        assertEquals(3, tracker.destroyCount)
        assertEquals(0, tracker.liveHandleCount)
    }

    @Test
    fun materialCacheKeyMatchesExactSchemaVersion() {
        val key = MaterialCacheKey(
            filamentVersion = "1.82.0",
            backend = "VULKAN",
            targetApi = "VULKAN",
            platform = MaterialCacheKey.DEFAULT_PLATFORM,
            materialName = "Test",
            optionsSignature = "opt",
            sourceHash = "hash"
        )
        assertEquals(11, MaterialCacheKey.CACHE_SCHEMA_VERSION)
        assertEquals(64, key.toDigest().length)
    }
}
