package com.example

import com.example.world.TransitCommitEvent
import com.example.world.TransitController
import com.example.world.TransitFailureReason
import com.example.world.TransitRequest
import com.example.world.TransitState
import com.example.world.blueprint.RenderTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitControllerTest {

    @Test
    fun testFullStateMachineTraversalAndPersistentSeedInvariance() {
        var fakeTimeMs = 1_000L
        val commits = ArrayList<TransitCommitEvent>()
        val persistentSeed = 0x554E4B4EL
        val ctrl = TransitController(
            persistentWorldSeed = persistentSeed,
            initialStationId = "CENTRAL_METRO_STATION",
            initialTier = RenderTier.T1,
            clockMs = { fakeTimeMs },
            transitDurationSec = 1.0f,
            onTransitCommitted = { commits.add(it) }
        )

        assertEquals(TransitState.IDLE, ctrl.state)
        val start = ctrl.startTransit(
            TransitRequest(destinationStationId = "NORTH_JUNCTION", targetTier = RenderTier.T1)
        )
        assertEquals(TransitFailureReason.NONE, start)
        assertEquals(TransitState.DEPARTING, ctrl.state)
        assertTrue(ctrl.doorsLocked)

        // Advance into CRUISE
        fakeTimeMs += 250L
        val cruise = ctrl.update()
        assertEquals(TransitState.CRUISE, cruise.state)
        assertTrue("Train nose must remain strictly south of z = -75.70", cruise.trainOffsetZ - TransitController.TRAIN_HALF_LENGTH_Z > TransitController.TRACK_CAVE_NORTH_INNER_Z)

        // Advance into STAGING
        fakeTimeMs += 300L
        val staging = ctrl.update()
        assertEquals(TransitState.STAGING, staging.state)
        assertTrue(ctrl.shouldStageNow())
        assertTrue(ctrl.reportStagingResult(true))

        // Advance into ARRIVING
        fakeTimeMs += 150L
        val arriving = ctrl.update()
        assertEquals(TransitState.ARRIVING, arriving.state)

        // Advance to completion (note: update dt clamps to 0.25f per tick)
        fakeTimeMs += 200L
        ctrl.update()
        fakeTimeMs += 200L
        val committed = ctrl.update()
        assertEquals(TransitState.COMMITTED, committed.state)
        assertEquals(1, commits.size)
        assertEquals(persistentSeed, ctrl.persistentWorldSeed)
        assertEquals(persistentSeed, commits[0].persistentSeed)
        assertEquals("NORTH_JUNCTION", ctrl.currentStationId)
        assertEquals(1, ctrl.completedTransits)

        // Duplicate late commitAtomic call must be strictly idempotent (callback fires once)
        assertEquals(TransitState.COMMITTED, ctrl.commitAtomic())
        assertEquals(1, commits.size)
    }

    @Test
    fun testDeterministicExpeditionSeedMatchesAcrossInstances() {
        val s1 = TransitController.deriveExpeditionSeed(0x554E4B4EL, 1, "NORTH_JUNCTION")
        val s2 = TransitController.deriveExpeditionSeed(0x554E4B4EL, 1, "NORTH_JUNCTION")
        val s3 = TransitController.deriveExpeditionSeed(0x554E4B4EL, 2, "NORTH_JUNCTION")
        assertEquals(s1, s2)
        assertNotEquals(s1, s3)
    }

    @Test
    fun testStagingFailureAbortsAndKeepsDockedWithZeroCallback() {
        var fakeTimeMs = 0L
        val commits = ArrayList<TransitCommitEvent>()
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeTimeMs },
            transitDurationSec = 1.0f,
            onTransitCommitted = { commits.add(it) }
        )
        assertEquals(
            TransitFailureReason.NONE,
            ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        )
        fakeTimeMs += 200L; ctrl.update()
        fakeTimeMs += 200L; ctrl.update()
        fakeTimeMs += 200L; ctrl.update()
        assertTrue(ctrl.shouldStageNow())

        // Inject staging failure
        assertFalse(ctrl.reportStagingResult(false))
        assertEquals(TransitState.ABORTED, ctrl.state)
        assertEquals(TransitFailureReason.STAGING_FAILED, ctrl.lastFailureReason)
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-9)
        assertEquals("CENTRAL_METRO_STATION", ctrl.currentStationId)
        assertEquals(0, ctrl.completedTransits)
        assertTrue("Zero commit callbacks must fire on abort", commits.isEmpty())
    }

    @Test
    fun testCommitOnlySemanticsBeforeStagingNeverCommits() {
        val commits = ArrayList<TransitCommitEvent>()
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            transitDurationSec = 1.0f,
            onTransitCommitted = { commits.add(it) }
        )
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        assertEquals(TransitState.ABORTED, ctrl.commitAtomic())
        assertEquals(TransitFailureReason.STAGING_FAILED, ctrl.lastFailureReason)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun testPowerLossRefusesVerticalTierShiftAndInvalidOrLockedStationRejected() {
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL)

        assertEquals(
            TransitFailureReason.UNKNOWN_STATION,
            ctrl.validate(TransitRequest("FAKE_STATION", RenderTier.T1))
        )
        assertEquals(
            TransitFailureReason.STATION_LOCKED,
            ctrl.validate(
                TransitRequest(
                    destinationStationId = "NORTH_JUNCTION",
                    targetTier = RenderTier.T1,
                    unlockedStations = setOf("CENTRAL_METRO_STATION")
                )
            )
        )
        // Power loss / flood overload on real BUS_FLOOD_NORTH refuses T1->T2 vertical tier shift
        assertEquals(
            TransitFailureReason.ELEVATOR_POWER_LOSS,
            ctrl.validate(
                TransitRequest(
                    destinationStationId = "CENTRAL_METRO_STATION",
                    targetTier = RenderTier.T2,
                    floodedBuses = setOf("BUS_FLOOD_NORTH")
                )
            )
        )
    }

    @Test
    fun testTrainNoseClampStrictlyInsideTrackCaveWall() {
        var fakeTimeMs = 0L
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeTimeMs },
            transitDurationSec = 2.0f
        )
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        var minNoseZ = Double.POSITIVE_INFINITY
        repeat(20) {
            fakeTimeMs += 100L
            val out = ctrl.update()
            val noseZ = out.trainOffsetZ - TransitController.TRAIN_HALF_LENGTH_Z
            if (noseZ < minNoseZ) minNoseZ = noseZ
        }
        assertTrue(
            "Train nose reached z=$minNoseZ which violates < ${TransitController.TRACK_CAVE_NORTH_INNER_Z}",
            minNoseZ > TransitController.TRACK_CAVE_NORTH_INNER_Z
        )
    }
}
