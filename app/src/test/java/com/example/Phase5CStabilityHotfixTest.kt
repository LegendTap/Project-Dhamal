package com.example

import com.example.audio.AudioPlaybackState
import com.example.audio.EnvironmentAudioController
import com.example.graphics.BackendSwitchState
import com.example.graphics.ColorGradingCacheTracker
import com.example.graphics.ColorGradingKey
import com.example.graphics.DeferredHandleRetirer
import com.example.graphics.LightAnchorCandidate
import com.example.graphics.LightPoolSlotSelector
import com.example.graphics.RuntimeMaterialCache
import com.example.world.render.TrainExteriorFixPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class Phase5CStabilityHotfixTest {

    @Test
    fun lightPoolSlotSelector_handlesAllPresetsAndCandidateCountsWithoutOverflow() {
        val presetCaps = mapOf(
            "LOW" to 6,
            "MEDIUM" to 8,
            "HIGH" to 12,
            "ULTRA" to 14
        )
        val counts = listOf(0, 1, 6, 11, 12, 14, 24, 30, 150)
        val selector = LightPoolSlotSelector(
            poolSize = 14,
            maxCandidatesTracked = 128,
            hysteresisAdvantageM = 2.5
        )

        for ((preset, cap) in presetCaps) {
            for (count in counts) {
                val candidates = ArrayList<LightAnchorCandidate>(count)
                for (i in 0 until count) {
                    val dist = 1.0 + i * 0.65
                    candidates.add(
                        LightAnchorCandidate(
                            x = i * 2.0,
                            y = 3.0,
                            z = i * 1.5,
                            isTrainInterior = i < 3,
                            regionIndex = i % 6,
                            distSq = dist * dist
                        )
                    )
                }
                val slots = selector.select(candidates, cap)
                assertEquals("Pool size mismatch for $preset", 14, slots.size)

                val expectedActive = minOf(count, cap, selector.maxCandidatesTracked)
                val actualActive = (0 until cap).count { slots[it] != null }
                assertEquals("Active count mismatch for preset=$preset count=$count", expectedActive, actualActive)

                for (inactiveSlot in cap until slots.size) {
                    assertNull("Inactive slot $inactiveSlot must be null on $preset", slots[inactiveSlot])
                }
            }
        }

        // Reserved platform SPOT fixtures live strictly outside the dynamic point-light pool (kept on LOW).
        assertTrue(
            "Expected reserved platform fixture spots to be configured outside pool",
            TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.isNotEmpty()
        )
    }

    @Test
    fun lightPoolSlotSelector_appliesHysteresisAndRecoversAfterShrinkingFrom14To11() {
        val selector = LightPoolSlotSelector(poolSize = 14, maxCandidatesTracked = 128)
        val full = (0 until 14).map { i ->
            LightAnchorCandidate(i * 3.0, 3.0, 0.0, isTrainInterior = false, regionIndex = 0, distSq = ((i + 1) * 1.0).let { it * it })
        }.toMutableList()

        val ultraSlots = selector.select(full, 14)
        assertEquals(14, ultraSlots.count { it != null })

        // Reproduces exact Crash A scenario: 11 candidates with activePoolCap = 12 (HIGH) and 14 (ULTRA).
        val eleven = (0 until 11).map { i ->
            LightAnchorCandidate(i * 3.0 + 100.0, 3.0, 0.0, isTrainInterior = false, regionIndex = 0, distSq = ((i + 1) * 1.0).let { it * it })
        }.toMutableList()

        val highSlots = selector.select(eleven, 12)
        assertEquals(11, highSlots.count { it != null })
        assertNull(highSlots[11])

        val ultraAfterShrink = selector.select(eleven, 14)
        assertEquals(11, ultraAfterShrink.count { it != null })
        assertNull(ultraAfterShrink[11])
        assertNull(ultraAfterShrink[12])
        assertNull(ultraAfterShrink[13])
    }

    @Test
    fun colorGradingDeferredDestroy_neverDestroysPrematurelyOrTwiceAcrossRapidPresetSwitches() {
        val tracker = ColorGradingCacheTracker()
        val retirer = DeferredHandleRetirer<Any>(retireAfterFrames = 3)
        val destroyedOrder = mutableListOf<Any>()

        var activeHandle: Any? = null
        val presets = listOf("LOW", "MEDIUM", "HIGH", "ULTRA", "LOW")

        for (preset in presets) {
            val key = ColorGradingKey(0.0f, 1.06f, 0.88f, preset)
            assertTrue(tracker.markIfDirty(key))
            val next = Any()
            activeHandle?.let { retirer.enqueue(it) }
            activeHandle = next
        }

        // Before 3 frames render, none of the 4 retired handles should be destroyed yet.
        assertEquals(4, retirer.pendingCount)
        assertEquals(5, tracker.liveHandleCount)
        assertEquals(0, retirer.tickFrame { destroyedOrder.add(it) }) // frame 1
        assertEquals(0, retirer.tickFrame { destroyedOrder.add(it) }) // frame 2
        assertEquals(4, retirer.tickFrame { destroyedOrder.add(it) }) // frame 3
        tracker.onDeferredDestroyed(4)
        assertEquals(0, retirer.pendingCount)
        assertEquals(1, tracker.liveHandleCount)
        assertEquals(4, destroyedOrder.size)

        // Duplicate enqueue or destroy of an already-destroyed handle must be ignored.
        retirer.enqueue(destroyedOrder.first())
        assertEquals(0, retirer.pendingCount)
        assertFalse(retirer.destroyActiveIfNeeded(destroyedOrder.first()) { destroyedOrder.add(it) })

        // Engine teardown destroys the final active handle exactly once.
        val drained = retirer.drainAll { destroyedOrder.add(it) }
        val activeDestroyed = if (activeHandle != null && retirer.destroyActiveIfNeeded(activeHandle) { destroyedOrder.add(it) }) 1 else 0
        tracker.onDestroy(drained + activeDestroyed)
        assertEquals(5, destroyedOrder.size)
        assertEquals(0, tracker.liveHandleCount)
    }

    @Test
    fun runtimeMaterialCache_enforcesResolvedBackendKeyAndFallsBackOnRejectedPayload() {
        val vkKey = RuntimeMaterialCache.keyFor("VULKAN", "TestMat", "opts", "void material(){}")
        val glKey = RuntimeMaterialCache.keyFor("OPENGL", "TestMat", "opts", "void material(){}")
        val glesAliasKey = RuntimeMaterialCache.keyFor("OPENGL ES 3.2", "TestMat", "opts", "void material(){}")

        assertEquals("VULKAN", vkKey.backend)
        assertEquals("OPENGL", glKey.backend)
        assertEquals("OPENGL", glesAliasKey.backend)
        assertNotEquals(vkKey.toDigest(), glKey.toDigest())
        assertEquals(glKey.toDigest(), glesAliasKey.toDigest())

        for (bad in listOf("", "   ", "AUTO", "AUTO_VULKAN", "UNKNOWN")) {
            val threw = runCatching {
                RuntimeMaterialCache.keyFor(bad, "TestMat", "opts", "frag")
            }.isFailure
            assertTrue("Expected keyFor to reject unresolved backend '$bad'", threw)
        }

        val tmpDir = Files.createTempDirectory("fmat_hotfix_test").toFile()
        try {
            val cache = RuntimeMaterialCache(tmpDir)
            val staleBytes = byteArrayOf(1, 2, 3, 4)
            assertTrue(cache.store(vkKey, staleBytes))

            var compileCalls = 0
            val built = cache.loadOrCompileWithFallback(
                key = vkKey,
                compile = {
                    compileCalls++
                    ByteBuffer.wrap(byteArrayOf(9, 8, 7, 6, 5))
                },
                build = { buf ->
                    val arr = ByteArray(buf.remaining())
                    buf.get(arr)
                    if (arr.contentEquals(staleBytes)) {
                        throw IllegalStateException("Simulated driver rejecting cached bytecode")
                    }
                    arr
                }
            )
            assertEquals(1, compileCalls)
            assertEquals(5, built.size)
            assertEquals(1, cache.getStats().corruptRecoveries)
            assertEquals(1, cache.getStats().hits)

            // Subsequent load should succeed cleanly with the freshly stored payload.
            val reloaded = cache.load(vkKey)
            assertNotNull(reloaded)
            assertEquals(5, reloaded!!.remaining())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun backendSwitchState_alwaysClearsSwitchingFlagAndRejectsReentry() {
        val state = BackendSwitchState()
        assertFalse(state.isSwitching)

        val failed = state.runSwitch<Unit> {
            assertTrue(state.isSwitching)
            assertNull("Re-entrant switch must be ignored", state.runSwitch { })
            throw IllegalStateException("Simulated swap failure")
        }
        assertNotNull(failed)
        assertTrue(failed!!.isFailure)
        assertFalse("isSwitching must always clear after failure", state.isSwitching)
        assertEquals("Simulated swap failure", state.lastError)

        val recovered = state.runSwitch { "OPENGL" }
        assertNotNull(recovered)
        assertEquals("OPENGL", recovered!!.getOrNull())
        assertFalse(state.isSwitching)
        assertNull(state.lastError)
    }

    @Test
    fun environmentAudioController_handlesPauseResumeAndConcurrentVoiceBoundsSafely() {
        val ctrl = EnvironmentAudioController(maxConcurrentVoices = 4)
        ctrl.start()
        assertEquals(AudioPlaybackState.RUNNING, ctrl.state)

        ctrl.pause()
        assertEquals(AudioPlaybackState.PAUSED, ctrl.state)
        assertFalse("Paused controller must not acquire voices", ctrl.tryAcquireVoice())

        ctrl.resume()
        assertEquals(AudioPlaybackState.RUNNING, ctrl.state)

        val threads = 8
        val iterations = 500
        val executor = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        val maxObserved = AtomicInteger(0)
        val failures = AtomicInteger(0)

        try {
            repeat(threads) {
                executor.execute {
                    try {
                        repeat(iterations) {
                            if (ctrl.tryAcquireVoice()) {
                                val cur = ctrl.activeVoices
                                maxObserved.accumulateAndGet(cur, ::maxOf)
                                if (cur > ctrl.maxConcurrentVoices) {
                                    failures.incrementAndGet()
                                }
                                ctrl.releaseVoice()
                            }
                        }
                    } catch (_: Throwable) {
                        failures.incrementAndGet()
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await()
        } finally {
            executor.shutdownNow()
        }

        assertEquals(0, failures.get())
        assertTrue("Observed voices exceeded cap: ${maxObserved.get()}", maxObserved.get() <= 4)
        assertEquals(0, ctrl.activeVoices)

        ctrl.release()
        assertEquals(AudioPlaybackState.RELEASED, ctrl.state)
        assertEquals(0, ctrl.activeVoices)
        assertFalse(ctrl.tryAcquireVoice())
    }
}
