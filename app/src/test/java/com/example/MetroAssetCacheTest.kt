package com.example

import android.content.ComponentCallbacks2
import com.example.world.render.MetroAssetCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetroAssetCacheTest {

    @Before
    fun setUp() {
        MetroAssetCache.resetForTest()
    }

    @Test
    fun testLoadTrimEvictAndReloadRestoresExactVerifiedMetroGlb() {
        val assets = RuntimeEnvironment.getApplication().assets

        val first = MetroAssetCache.getOrLoad(assets)
        assertNotNull("Expected Metro.glb direct ByteBuffer", first)
        assertEquals(MetroAssetCache.EXPECTED_BYTES, first!!.capacity())
        assertTrue(first.isDirect)
        assertTrue(first.isReadOnly)
        assertTrue(MetroAssetCache.isResident)
        assertTrue(MetroAssetCache.lastChecksumOk)
        assertEquals(1, MetroAssetCache.loadCount)
        assertEquals(0, MetroAssetCache.reloadCount)

        // Foreground trim MUST NOT evict
        assertFalse(MetroAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = false))
        assertTrue(MetroAssetCache.isResident)

        // Severe background trim MUST evict
        assertTrue(MetroAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = true))
        assertFalse(MetroAssetCache.isResident)
        assertEquals(1, MetroAssetCache.trimEvictionCount)

        // Reload restores exact 4,196,504 B verified buffer
        val reloaded = MetroAssetCache.getOrLoad(assets)
        assertNotNull("Expected Metro.glb reload to succeed", reloaded)
        assertEquals(MetroAssetCache.EXPECTED_BYTES, reloaded!!.capacity())
        assertTrue(MetroAssetCache.lastChecksumOk)
        assertEquals(2, MetroAssetCache.loadCount)
        assertEquals(1, MetroAssetCache.reloadCount)

        // Cached hit does NOT re-read from disk
        val hit = MetroAssetCache.getOrLoad(assets)
        assertNotNull(hit)
        assertEquals(2, MetroAssetCache.loadCount)
        assertEquals(1, MetroAssetCache.reloadCount)
        println("METRO_CACHE_TEST=${MetroAssetCache.debugSummary()} SHA=${MetroAssetCache.lastShaVerifyMs}ms")
    }
}
