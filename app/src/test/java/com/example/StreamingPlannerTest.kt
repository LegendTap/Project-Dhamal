package com.example

import com.example.world.streaming.StreamChunkKey
import com.example.world.streaming.StreamingPlanner
import com.example.world.streaming.StreamingQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingPlannerTest {

    @Test
    fun testRingMembershipsForScriptedWalkAndLowQualityDisablesRing1() {
        val planner = StreamingPlanner<String>(
            chunkSizeMeters = 64,
            originXMeters = 0,
            originZMeters = 0,
            hysteresisUnloadMarginChunks = 1
        )
        val med = planner.plan(
            playerWorldX = 32.0,
            playerWorldZ = 32.0,
            velocityX = 0.0,
            velocityZ = 0.0,
            quality = StreamingQuality.MEDIUM
        )
        assertEquals(0, med.centerCx)
        assertEquals(0, med.centerCz)
        assertEquals(9, med.ring0Load.size)
        assertEquals(16, med.ring1Load.size)
        assertEquals(24, med.ring2Prefetch.size)

        // LOW disables Ring 1 entirely (shifts ring-1 distance chunks to prefetch only)
        val low = planner.plan(
            playerWorldX = 32.0,
            playerWorldZ = 32.0,
            velocityX = 0.0,
            velocityZ = 0.0,
            quality = StreamingQuality.LOW
        )
        assertEquals(9, low.ring0Load.size)
        assertTrue("LOW quality must disable Ring 1 GPU shells", low.ring1Load.isEmpty())
        assertEquals(40, low.ring2Prefetch.size)
    }

    @Test
    fun testSeamOscillationDoesNotThrashCenterOrEvictPrematurely() {
        val planner = StreamingPlanner<String>(
            chunkSizeMeters = 64,
            originXMeters = 0,
            originZMeters = 0,
            hysteresisUnloadMarginChunks = 1
        )
        val initial = planner.plan(32.0, 32.0, 0.0, 0.0, StreamingQuality.HIGH)
        assertEquals(0, initial.centerCx)
        assertTrue(initial.evictFromGpu.isEmpty())

        // Oscillate +/- 8m across the seam at x = 64m (margin is 16m = 25% of 64m)
        for (i in 0 until 10) {
            val x = if (i % 2 == 0) 68.0 else 60.0
            val p = planner.plan(x, 32.0, 0.0, 0.0, StreamingQuality.HIGH)
            assertEquals("Center must not thrash during seam oscillation (step $i)", 0, p.centerCx)
            assertTrue("No GPU evictions expected during seam oscillation", p.evictFromGpu.isEmpty())
        }

        // Cross beyond hysteresis margin (64 + 16 = 80m) -> switches cleanly to chunk 1
        val moved = planner.plan(85.0, 32.0, 1.0, 0.0, StreamingQuality.HIGH)
        assertEquals(1, moved.centerCx)
        // With unloadMargin=1 around maxGpuLoadRadius=2, unloadRadius=3 so chunk -2 is still kept
        assertTrue(moved.evictFromGpu.isEmpty())

        // Move far East to chunk 5 -> old negative chunks strictly outside unloadRadius evict
        val far = planner.plan(5 * 64 + 32.0, 32.0, 1.0, 0.0, StreamingQuality.HIGH)
        assertEquals(5, far.centerCx)
        assertTrue(far.evictFromGpu.contains(StreamChunkKey(-2, 0)))
    }

    @Test
    fun testEpochGuardDiscardsStaleAsyncResults() {
        val planner = StreamingPlanner<String>()
        val oldEpoch = planner.epoch
        val newEpoch = planner.bumpEpoch()
        assertTrue(newEpoch > oldEpoch)

        assertFalse(planner.acceptForEpoch(oldEpoch))
        assertFalse(planner.putCachedLayout(StreamChunkKey(0, 0), "stale", oldEpoch))
        assertNull(planner.getCachedLayout(StreamChunkKey(0, 0), oldEpoch))

        assertTrue(planner.acceptForEpoch(newEpoch))
        assertTrue(planner.putCachedLayout(StreamChunkKey(0, 0), "fresh", newEpoch))
        assertEquals("fresh", planner.getCachedLayout(StreamChunkKey(0, 0), newEpoch))
        assertEquals(2L, planner.metrics().staleEpochDiscards)
    }

    @Test
    fun testHeadingBiasAndLandmarkBonusPrioritizeAheadChunks() {
        val planner = StreamingPlanner<String>(chunkSizeMeters = 64, originXMeters = 0, originZMeters = 0)
        val landmark = StreamChunkKey(0, 1)
        val plan = planner.plan(
            playerWorldX = 32.0,
            playerWorldZ = 32.0,
            velocityX = 2.0,
            velocityZ = 0.0,
            quality = StreamingQuality.MEDIUM,
            landmarkChunks = setOf(landmark)
        )
        val eastChunk = plan.ring0Load.first { it.key == StreamChunkKey(1, 0) }
        val westChunk = plan.ring0Load.first { it.key == StreamChunkKey(-1, 0) }
        val lmChunk = plan.ring0Load.first { it.key == landmark }

        assertTrue("East chunk ahead of velocity must outrank West chunk behind", eastChunk.priorityScore < westChunk.priorityScore)
        assertTrue("Landmark chunk must receive priority boost", lmChunk.isLandmarkHint && lmChunk.priorityScore < westChunk.priorityScore)
    }

    @Test
    fun testBoundedLruCacheEvictsWhenByteCapExceeded() {
        val planner = StreamingPlanner<String>(
            maxCacheBytes = 48_000L,
            estimatedBytesPerEntry = 16_000L
        )
        val ep = planner.epoch
        assertTrue(planner.putCachedLayout(StreamChunkKey(0, 0), "c0", ep))
        assertTrue(planner.putCachedLayout(StreamChunkKey(1, 0), "c1", ep))
        assertTrue(planner.putCachedLayout(StreamChunkKey(2, 0), "c2", ep))
        // Access c0 so c1 becomes least-recently used
        assertNotNull(planner.getCachedLayout(StreamChunkKey(0, 0), ep))
        assertTrue(planner.putCachedLayout(StreamChunkKey(3, 0), "c3", ep))

        val metrics = planner.metrics()
        assertEquals(3, metrics.cacheEntries)
        assertEquals(48_000L, metrics.cacheBytes)
        assertEquals(1L, metrics.cacheEvictions)
        assertNull("LRU entry c1 should have been evicted", planner.getCachedLayout(StreamChunkKey(1, 0), ep))
        assertEquals("c0", planner.getCachedLayout(StreamChunkKey(0, 0), ep))
    }

    @Test
    fun testAdaptiveDegradeEscalatesAndRecoversDeterministically() {
        val planner = StreamingPlanner<String>(
            degradeTriggerFrames = 2,
            recoverTriggerFrames = 3
        )
        assertEquals(0, planner.degradeLevel)
        planner.recordFrameUploadBudget(exceeded = true)
        assertEquals(0, planner.degradeLevel)
        planner.recordFrameUploadBudget(exceeded = true)
        assertEquals(1, planner.degradeLevel)
        assertEquals("DEGRADE->L1", planner.metrics().lastDegradeLog)

        // At L1, Ring 1 must be suppressed even under HIGH quality
        val degradedPlan = planner.plan(32.0, 32.0, 0.0, 0.0, StreamingQuality.HIGH)
        assertTrue(degradedPlan.ring1Load.isEmpty())

        planner.recordFrameUploadBudget(exceeded = true)
        planner.recordFrameUploadBudget(exceeded = true)
        assertEquals(2, planner.degradeLevel)

        // Recover back down step-by-step
        repeat(3) { planner.recordFrameUploadBudget(exceeded = false) }
        assertEquals(1, planner.degradeLevel)
        assertEquals("RECOVER->L1", planner.metrics().lastDegradeLog)
        repeat(3) { planner.recordFrameUploadBudget(exceeded = false) }
        assertEquals(0, planner.degradeLevel)
    }
}
