package com.example

import android.content.ComponentCallbacks2
import androidx.test.core.app.ApplicationProvider
import com.example.world.MetroTrainAssetCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MetroTrainAssetCacheTest {

    @Before
    fun setUp() {
        MetroTrainAssetCache.resetForTest()
    }

    @Test
    fun testDirectBufferLoadsValidatesTrimEvictsAndReloadsOnce() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val assets = context.assets

        val first = MetroTrainAssetCache.getOrLoad(assets)
        assertNotNull("Expected metro_train.glb direct ByteBuffer", first)
        assertEquals(MetroTrainAssetCache.EXPECTED_BYTES, first!!.capacity())
        assertTrue("Cache must hold an off-heap direct ByteBuffer", first.isDirect)
        assertTrue("Returned view must be read-only", first.isReadOnly)
        assertTrue(MetroTrainAssetCache.isResident)
        assertTrue(MetroTrainAssetCache.lastChecksumOk)
        assertEquals(1, MetroTrainAssetCache.loadCount)
        assertEquals(0, MetroTrainAssetCache.reloadCount)
        assertTrue("Expected measured SHA-256 verify time >= 0ms", MetroTrainAssetCache.lastShaVerifyMs >= 0L)

        // Foreground trim must NEVER evict the cache
        assertFalse(MetroTrainAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = false))
        assertTrue(MetroTrainAssetCache.isResident)

        // Non-severe background trim must NOT evict
        assertFalse(MetroTrainAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, isBackgrounded = true))
        assertTrue(MetroTrainAssetCache.isResident)

        // Severe background trim releases the direct buffer
        assertTrue(MetroTrainAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = true))
        assertFalse(MetroTrainAssetCache.isResident)
        assertEquals(0, MetroTrainAssetCache.cachedBytes)
        assertEquals(1, MetroTrainAssetCache.trimEvictionCount)

        // Reloads cleanly once on resume
        val reloaded = MetroTrainAssetCache.getOrLoad(assets)
        assertNotNull(reloaded)
        assertEquals(MetroTrainAssetCache.EXPECTED_BYTES, reloaded!!.capacity())
        assertTrue(reloaded.isDirect)
        assertTrue(MetroTrainAssetCache.isResident)
        assertTrue(MetroTrainAssetCache.lastChecksumOk)
        assertEquals(2, MetroTrainAssetCache.loadCount)
        assertEquals(1, MetroTrainAssetCache.reloadCount)

        // Repeated call returns a fresh read-only view without incrementing loadCount
        val cachedHit = MetroTrainAssetCache.getOrLoad(assets)
        assertNotSame(reloaded, cachedHit)
        assertEquals(2, MetroTrainAssetCache.loadCount)
        assertEquals(1, MetroTrainAssetCache.reloadCount)
        println("ASSET_CACHE_TEST=${MetroTrainAssetCache.debugSummary()}")
    }
}
