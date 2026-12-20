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
        // Power loss / flood overload on real BUS_FLOOD_NORTH refuses T1->T2 vertical shift at RESERVOIR_TERMINAL
        assertEquals(
            TransitFailureReason.ELEVATOR_POWER_LOSS,
            ctrl.validate(
                TransitRequest(
                    destinationStationId = "RESERVOIR_TERMINAL",
                    targetTier = RenderTier.T2,
                    floodedBuses = setOf("BUS_FLOOD_NORTH")
                )
            )
        )
        // CENTRAL_METRO_STATION->T2 without specifying destinationNodeId/verticalConnectionId resolves ONLY to
        // VL_STAGE2_COLLAPSED_STUB (INT_WEST) which is COLLAPSED — must NOT silently pick VL_RESERVOIR_STAIRS
        assertEquals(
            TransitFailureReason.CONNECTION_COLLAPSED,
            ctrl.validate(
                TransitRequest(
                    destinationStationId = "CENTRAL_METRO_STATION",
                    targetTier = RenderTier.T2
                )
            )
        )
        assertEquals("VL_STAGE2_COLLAPSED_STUB", ctrl.lastResolvedVerticalConnectionId)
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

    @Test
    fun testMonotonicForwardOnlyCaveLoopWithSingleWrapAndExactDockedCommit() {
        var fakeTimeMs = 0L
        val commits = ArrayList<TransitCommitEvent>()
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeTimeMs },
            transitDurationSec = 4.0f,
            onTransitCommitted = { commits.add(it) }
        )
        assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1)))

        var prevZ = 0.0
        var wrapCount = 0
        var stagingDone = false
        val seenStates = LinkedHashSet<TransitState>()

        for (step in 1..60) {
            fakeTimeMs += 100L
            val out = ctrl.update()
            seenStates.add(out.state)

            if (out.state == TransitState.STAGING && !stagingDone) {
                assertTrue("Must hold steady during STAGING", out.trainOffsetZ <= prevZ + 1e-9)
                assertTrue(ctrl.reportStagingResult(true))
                stagingDone = true
            }

            if (out.wrappedToArrivalThisFrame) {
                wrapCount++
                assertTrue("Arrival wrap must place train in South approach (+Z)", out.trainOffsetZ > 0.0)
            } else if (out.state != TransitState.COMMITTED && out.state != TransitState.IDLE) {
                assertTrue(
                    "Step $step (${out.state}): train reversed backward from $prevZ to ${out.trainOffsetZ}",
                    out.trainOffsetZ <= prevZ + 1e-9
                )
            }

            val clearance = ctrl.computeWallClearance(out.swayOffsetX, out.trainOffsetZ)
            assertTrue("East/West clearance < 0.50 m: $clearance", clearance.minTransitX >= 0.50)
            assertTrue("Overhead clearance < 0.50 m: $clearance", clearance.clearanceYTop >= 0.50)
            assertTrue("North/South clearance < 0.50 m: $clearance", clearance.minTransitZ >= 0.50)

            prevZ = out.trainOffsetZ
            if (out.state == TransitState.COMMITTED) break
        }

        assertEquals("Expected exactly one cave-loop wrap inside dark tunnel", 1, wrapCount)
        assertTrue(seenStates.contains(TransitState.DEPARTING))
        assertTrue(seenStates.contains(TransitState.CRUISE))
        assertTrue(seenStates.contains(TransitState.STAGING))
        assertTrue(seenStates.contains(TransitState.ARRIVING))
        assertTrue(seenStates.contains(TransitState.COMMITTED))
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-9)
        assertEquals(0f, ctrl.swayOffsetX, 1e-9f)
        assertEquals(0f, ctrl.swayRollRad, 1e-9f)
        assertEquals(1, commits.size)
    }

    @Test
    fun testWallClearanceAtPeakSwayAndOverlapsTrainSweptVolume() {
        val peakEast = TransitController.computeWallClearanceForPose(
            TransitController.MAX_SWAY_PEAK_X,
            -TransitController.safeMaxNorthDisplacement()
        )
        val peakWest = TransitController.computeWallClearanceForPose(
            -TransitController.MAX_SWAY_PEAK_X,
            TransitController.safeMaxSouthDisplacement()
        )
        assertTrue("Peak east sway clearance must stay >= 0.50 m (got ${peakEast.clearanceXEast})", peakEast.clearanceXEast >= 0.50)
        assertTrue("Peak west sway clearance must stay >= 0.50 m (got ${peakWest.clearanceXWest})", peakWest.clearanceXWest >= 0.50)
        assertTrue("North nose margin must stay >= 20 m (got ${peakEast.clearanceZNorth})", peakEast.clearanceZNorth >= 20.0)
        assertTrue("South tail margin must stay >= 20 m (got ${peakWest.clearanceZSouth})", peakWest.clearanceZSouth >= 20.0)

        // Intruding collider inside train swept volume must be rejected
        assertTrue(
            TransitController.overlapsTrainSweptVolume(
                com.example.world.AabbCollider(-2.275, -1.625, -42.4, -41.6, "bad_portal_col")
            )
        )
        // Corrected portal column at x=[-1.250, -0.600] must NOT overlap swept volume
        assertFalse(
            TransitController.overlapsTrainSweptVolume(
                com.example.world.AabbCollider(-1.250, -0.600, -42.4, -41.6, "fixed_portal_col")
            )
        )
        // Chunk east wall beyond station (x >= 42) must NOT overlap swept volume
        assertFalse(
            TransitController.overlapsTrainSweptVolume(
                com.example.world.AabbCollider(48.0, 52.0, -10.0, 10.0, "chunk_wall")
            )
        )
    }

    @Test
    fun testAbortResetsPoseToExactDockedOrigin() {
        var fakeTimeMs = 0L
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeTimeMs },
            transitDurationSec = 2.0f
        )
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        fakeTimeMs += 200L; ctrl.update()
        fakeTimeMs += 200L; ctrl.update()
        assertTrue("Train should have moved forward before abort", ctrl.trainOffsetZ < -1.0)
        ctrl.abort(TransitFailureReason.STAGING_FAILED)
        assertEquals(TransitState.ABORTED, ctrl.state)
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-9)
        assertEquals(0f, ctrl.swayOffsetX, 1e-9f)
        assertEquals(0f, ctrl.swayRollRad, 1e-9f)
    }

    @Test
    fun testWrapDistanceMatchesExactCavePeriodAndHidesStationDuringCruise() {
        val period = TransitController.CAVE_STRUCTURE_PERIOD_M
        val wrapDist = TransitController.WRAP_DISTANCE_M
        assertEquals(12.0, period, 1e-9)
        assertEquals(60.0, wrapDist, 1e-9)
        assertEquals("Wrap distance must be an exact integer multiple of cave period", 0.0, wrapDist % period, 1e-9)
        assertEquals(TransitController.DEFAULT_TRANSIT_DURATION_SEC, 5.6f, 1e-6f)

        var fakeTimeMs = 0L
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeTimeMs },
            transitDurationSec = TransitController.DEFAULT_TRANSIT_DURATION_SEC
        )
        assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1)))

        var prevZ = 0.0
        var measuredWrapDelta = 0.0
        var scrollMax = 0.0
        var wrapWhileStationHidden = false
        var sawStationRevealNearArrival = false
        var stagingDone = false

        for (step in 1..80) {
            fakeTimeMs += 100L
            val out = ctrl.update()
            if (out.caveScrollOffsetM > scrollMax) scrollMax = out.caveScrollOffsetM
            assertTrue("caveScrollOffsetM must stay in [0, $period)", out.caveScrollOffsetM in 0.0..period)

            if (out.state == TransitState.CRUISE || out.state == TransitState.STAGING) {
                assertTrue("Station must be hidden during ${out.state}", out.hideStationForCruise)
            }
            if (out.state == TransitState.STAGING && !stagingDone) {
                assertTrue(ctrl.reportStagingResult(true))
                stagingDone = true
            }
            if (out.wrappedToArrivalThisFrame) {
                measuredWrapDelta = out.trainOffsetZ - prevZ
                wrapWhileStationHidden = out.hideStationForCruise
            }
            if (out.state == TransitState.ARRIVING && !out.hideStationForCruise) {
                sawStationRevealNearArrival = true
                assertTrue("Station reveal must only occur close to docked arrival", out.trainOffsetZ <= 5.0)
            }
            prevZ = out.trainOffsetZ
            if (out.state == TransitState.COMMITTED) {
                assertFalse("Station must be visible on COMMITTED", out.hideStationForCruise)
                break
            }
        }

        assertEquals("Actual wrap jump must equal exact 60.0 m (5 x 12.0 m)", wrapDist, measuredWrapDelta, 1e-6)
        assertEquals("Wrap jump modulo cave period must be 0", 0.0, measuredWrapDelta % period, 1e-6)
        assertTrue("Station must remain hidden on the wrap frame", wrapWhileStationHidden)
        assertTrue("Station must reappear cleanly near docked arrival", sawStationRevealNearArrival)
        assertTrue("Scrolling cave rings must advance visibly during CRUISE", scrollMax > 1.0)
    }
}
