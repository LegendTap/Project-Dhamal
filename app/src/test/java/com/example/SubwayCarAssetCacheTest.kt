package com.example

import android.content.ComponentCallbacks2
import com.example.world.SubwayCarAssetCache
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
class SubwayCarAssetCacheTest {

    @Before
    fun setUp() {
        SubwayCarAssetCache.resetForTest()
    }

    @Test
    fun testLoadTrimEvictAndReloadRestoresExactVerifiedDirectBuffer() {
        val assets = RuntimeEnvironment.getApplication().assets

        val first = SubwayCarAssetCache.getOrLoad(assets)
        assertNotNull("Expected subway_car.glb direct ByteBuffer", first)
        assertEquals(SubwayCarAssetCache.EXPECTED_BYTES, first!!.capacity())
        assertTrue(first.isDirect)
        assertTrue(first.isReadOnly)
        assertTrue(SubwayCarAssetCache.isResident)
        assertTrue(SubwayCarAssetCache.lastChecksumOk)
        assertEquals(1, SubwayCarAssetCache.loadCount)
        assertEquals(0, SubwayCarAssetCache.reloadCount)
        assertTrue("Expected measured SHA-256 verify time >= 0ms", SubwayCarAssetCache.lastShaVerifyMs >= 0L)

        // Foreground trim MUST NOT evict resident buffer
        assertFalse(SubwayCarAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = false))
        assertTrue(SubwayCarAssetCache.isResident)

        // Non-severe background trim (UI_HIDDEN) MUST NOT evict
        assertFalse(SubwayCarAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, isBackgrounded = true))
        assertTrue(SubwayCarAssetCache.isResident)

        // Capture header bytes before eviction
        val headerBefore = ByteArray(12).also { first.get(it) }

        // Severe background trim MUST evict
        assertTrue(SubwayCarAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = true))
        assertFalse(SubwayCarAssetCache.isResident)
        assertEquals(0, SubwayCarAssetCache.cachedBytes)
        assertEquals(1, SubwayCarAssetCache.trimEvictionCount)

        // Reload restores exact 19,878,656 B verified buffer and increments reloadCount
        val reloaded = SubwayCarAssetCache.getOrLoad(assets)
        assertNotNull("Expected reload to succeed after trim eviction", reloaded)
        assertEquals(SubwayCarAssetCache.EXPECTED_BYTES, reloaded!!.capacity())
        assertTrue(reloaded.isDirect)
        assertTrue(SubwayCarAssetCache.isResident)
        assertTrue(SubwayCarAssetCache.lastChecksumOk)
        assertEquals(2, SubwayCarAssetCache.loadCount)
        assertEquals(1, SubwayCarAssetCache.reloadCount)
        val headerAfter = ByteArray(12).also { reloaded.get(it) }
        assertTrue("Reloaded GLB header bytes must match", headerBefore.contentEquals(headerAfter))

        // Cached hit does NOT trigger extra disk read or reload
        val cachedHit = SubwayCarAssetCache.getOrLoad(assets)
        assertNotNull(cachedHit)
        assertEquals(2, SubwayCarAssetCache.loadCount)
        assertEquals(1, SubwayCarAssetCache.reloadCount)
        println("ASSET_CACHE_TEST=${SubwayCarAssetCache.debugSummary()}")
    }
}
