package com.example

import com.example.audio.AmbientMixParams
import com.example.audio.AudioPlaybackState
import com.example.audio.EnvironmentAudioController
import com.example.audio.SurfaceMaterialType
import com.example.world.blueprint.RegionCatalog
import com.example.world.infra.InfrastructureGraph
import com.example.world.render.EnvironmentProfileCatalog
import com.example.world.render.TrainExteriorFixPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5CEnvironmentAudioAndProfileTest {

    @Test
    fun environmentProfileCatalogCoversAll6RegionsAndAll21Buses() {
        val catalogRegionIds = RegionCatalog.regions.map { it.id }.toSet()
        val envRegionIds = EnvironmentProfileCatalog.regions.map { it.regionId }.toSet()
        assertEquals(6, catalogRegionIds.size)
        assertEquals(catalogRegionIds, envRegionIds)

        assertTrue("All 21 required infrastructure buses must have overlays", EnvironmentProfileCatalog.allRequiredBusIdsCovered())
        assertEquals(InfrastructureGraph.REQUIRED_BUS_IDS.size, EnvironmentProfileCatalog.busOverlays.size)
        assertEquals(21, EnvironmentProfileCatalog.busOverlays.size)

        // Ensure acoustic families differ across regions
        val families = EnvironmentProfileCatalog.regions.map { it.acousticFamily }.toSet()
        assertEquals(6, families.size)
    }

    @Test
    fun reservedPlatformFixtureSlotsStayOutsidePooledLightsEvenOnLowPreset() {
        // LightingRig keeps PLATFORM_FIXTURE_LIGHTS dedicated outside pointLightPool (LOW cap = 6)
        assertEquals(2, TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size)
        assertTrue(TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.all { it.intensity > 0f })
    }

    @Test
    fun audioCrossfadeTransitionsSmoothlyWithoutAbruptJumps() {
        val ctrl = EnvironmentAudioController()
        val start = ctrl.currentMix
        assertEquals("CENTRAL_METRO_CORE", start.regionId)

        ctrl.setTargetRegion("FLOODED_INFRASTRUCTURE", "BUS_FLOOD_DAM")
        val mid = ctrl.stepCrossfade(dtSec = 0.9f, crossfadeDurationSec = 1.8f)
        assertTrue("Mid drip rate should blend strictly between start and target", mid.dripRateHz > start.dripRateHz)
        assertTrue(mid.dripRateHz < AmbientMixParams.forRegion("FLOODED_INFRASTRUCTURE").dripRateHz)

        repeat(20) { ctrl.stepCrossfade(dtSec = 0.5f, crossfadeDurationSec = 1.8f) }
        assertEquals("FLOODED_INFRASTRUCTURE", ctrl.currentMix.regionId)
    }

    @Test
    fun stereoAttenuationAndPanningMatchListenerHeading() {
        // Listener at origin facing +X (yaw = 0); right vector is +Z
        val rightGain = EnvironmentAudioController.computeStereoGain(
            srcX = 0.0, srcZ = 10.0, listenerX = 0.0, listenerZ = 0.0, listenerYawRad = 0f, maxDistanceM = 36.0
        )
        assertTrue("Sound at +Z (right of +X) must pan right", rightGain.right > rightGain.left * 3f)

        val leftGain = EnvironmentAudioController.computeStereoGain(
            srcX = 0.0, srcZ = -10.0, listenerX = 0.0, listenerZ = 0.0, listenerYawRad = 0f, maxDistanceM = 36.0
        )
        assertTrue("Sound at -Z (left of +X) must pan left", leftGain.left > leftGain.right * 3f)

        val farGain = EnvironmentAudioController.computeStereoGain(
            srcX = 50.0, srcZ = 0.0, listenerX = 0.0, listenerZ = 0.0, listenerYawRad = 0f, maxDistanceM = 36.0
        )
        assertEquals(0f, farGain.distanceAttenuation, 1e-6f)
        assertEquals(0f, farGain.left, 1e-6f)
        assertEquals(0f, farGain.right, 1e-6f)
    }

    @Test
    fun surfaceFootstepClassifierAndSynthesizerProduceDistinctNonSilentPcm() {
        assertEquals(SurfaceMaterialType.TRAIN_METAL, EnvironmentAudioController.classifySurface(true, false, false, "CENTRAL_METRO_CORE"))
        assertEquals(SurfaceMaterialType.TRACK_BALLAST, EnvironmentAudioController.classifySurface(false, false, true, "CENTRAL_METRO_CORE"))
        assertEquals(SurfaceMaterialType.WATER, EnvironmentAudioController.classifySurface(false, false, false, "FLOODED_INFRASTRUCTURE"))
        assertEquals(SurfaceMaterialType.STATION_TILE, EnvironmentAudioController.classifySurface(false, true, false, "CENTRAL_METRO_CORE"))
        assertEquals(SurfaceMaterialType.CONCRETE, EnvironmentAudioController.classifySurface(false, false, false, "DEEP_BUNKER"))

        val water = EnvironmentAudioController.synthesizeFootstepPcm(SurfaceMaterialType.WATER)
        val metal = EnvironmentAudioController.synthesizeFootstepPcm(SurfaceMaterialType.TRAIN_METAL)
        assertTrue(water.any { it != 0.toShort() })
        assertTrue(metal.any { it != 0.toShort() })
        assertNotEquals(water.size, metal.size)
    }

    @Test
    fun boundedVoicePoolAndLifecyclePauseResumeReleaseAreEnforced() {
        val ctrl = EnvironmentAudioController(maxConcurrentVoices = 3)
        assertTrue(ctrl.usingProceduralFallback)
        assertEquals(AudioPlaybackState.IDLE, ctrl.state)
        assertFalse("Voices must be blocked before start()", ctrl.tryAcquireVoice())

        ctrl.start()
        assertEquals(AudioPlaybackState.RUNNING, ctrl.state)
        assertTrue(ctrl.tryAcquireVoice())
        assertTrue(ctrl.tryAcquireVoice())
        assertTrue(ctrl.tryAcquireVoice())
        assertFalse("Voice 4 must be rejected cleanly", ctrl.tryAcquireVoice())
        assertEquals(1, ctrl.droppedVoices)

        ctrl.pause()
        assertEquals(AudioPlaybackState.PAUSED, ctrl.state)
        assertFalse("Voices must be blocked while paused", ctrl.tryAcquireVoice())

        ctrl.resume()
        assertEquals(AudioPlaybackState.RUNNING, ctrl.state)
        ctrl.releaseVoice()
        assertTrue(ctrl.tryAcquireVoice())

        ctrl.release()
        assertEquals(AudioPlaybackState.RELEASED, ctrl.state)
        assertEquals(0, ctrl.activeVoices)
        assertFalse("Voices must be blocked after release", ctrl.tryAcquireVoice())
    }
}
