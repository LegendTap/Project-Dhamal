package com.example

import android.content.ComponentCallbacks2
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.world.render.TestModularAssetCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TestModularAssetCacheTest {

    @After
    fun tearDown() {
        TestModularAssetCache.resetForTest()
    }

    @Test
    fun testLoadVerifyTrimAndReload() {
        TestModularAssetCache.resetForTest()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val first = TestModularAssetCache.getOrLoad(ctx.assets)
        assertNotNull("test_modular.glb must load and match SHA-256", first)
        assertTrue(first!!.isDirect)
        assertEquals(TestModularAssetCache.EXPECTED_BYTES, first.capacity())
        assertEquals(1, TestModularAssetCache.loadCount)
        assertTrue(TestModularAssetCache.isResident)

        // Foreground trim must not evict
        assertFalse(TestModularAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = false))
        assertTrue(TestModularAssetCache.isResident)

        // Severe background trim evicts; next getOrLoad reloads cleanly
        assertTrue(TestModularAssetCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, isBackgrounded = true))
        assertFalse(TestModularAssetCache.isResident)
        val reloaded = TestModularAssetCache.getOrLoad(ctx.assets)
        assertNotNull(reloaded)
        assertEquals(2, TestModularAssetCache.loadCount)
        assertEquals(1, TestModularAssetCache.trimEvictionCount)
    }
}
