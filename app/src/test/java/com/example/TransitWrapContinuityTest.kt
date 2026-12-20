package com.example

import com.example.player.FirstPersonController
import com.example.world.TrainPose
import com.example.world.TransitController
import com.example.world.TransitFailureReason
import com.example.world.TransitRequest
import com.example.world.TransitState
import com.example.world.TransitWrapTelemetry
import com.example.world.WorldChunkManager
import com.example.world.blueprint.RenderTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Deterministic JVM verification of authoritative transit wrap continuity, player/train/camera lock,
 * abort semantics, stale staging rejection, incomplete staging gating, and repeated cycles.
 *
 * NOTE: Visual invisibility on device and physical phone frame pacing remain device-pending.
 */
class TransitWrapContinuityTest {

    private fun poseFrom(ctrl: TransitController): TrainPose = TrainPose(
        originX = WorldChunkManager.TRAIN_ORIGIN_X,
        originY = WorldChunkManager.TRAIN_ORIGIN_Y,
        originZ = ctrl.trainOffsetZ,
        yawRad = 0f,
        floorOffsetY = WorldChunkManager.CAR_FLOOR_OFFSET_Y,
        swayOffsetX = ctrl.swayOffsetX,
        swayRollRad = ctrl.swayRollRad
    )

    private fun makeBoardedPlayer(ctrl: TransitController): FirstPersonController {
        val player = FirstPersonController()
        player.worldX = WorldChunkManager.TRAIN_ORIGIN_X + 0.5
        player.worldZ = -16.0
        player.ensureSafeAboardForTransit(poseFrom(ctrl))
        return player
    }

    @Test
    fun test01DepartureAndArrivalPhasesAndExactFinalDocking() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val player = makeBoardedPlayer(ctrl)
        assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1)))

        val phases = LinkedHashSet<TransitState>()
        var stagingDone = false
        repeat(500) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            phases.add(f.state)
            if (ctrl.shouldPrepareStaging() && !stagingDone && f.state == TransitState.CRUISE) {
                assertTrue(ctrl.reportStagingResult(true))
                stagingDone = true
            }
            val pose = poseFrom(ctrl)
            player.syncFromAuthoritativeTrainPose(pose)
            if (f.state == TransitState.COMMITTED) return@repeat
        }
        assertTrue(TransitState.DEPARTING in phases)
        assertTrue(TransitState.CRUISE in phases)
        assertTrue(TransitState.ARRIVING in phases)
        assertTrue(TransitState.COMMITTED in phases)
        assertEquals(0.0, ctrl.finalDockErrorM, 1e-12)
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-12)
        assertEquals(0f, ctrl.swayOffsetX, 1e-12f)
        assertEquals(0f, ctrl.swayRollRad, 1e-12f)
        assertEquals(0.0, player.computeRelativeTrainError(poseFrom(ctrl)), 1e-12)
    }

    @Test
    fun test02WrapFrameStateConsistencyAndAudioFlag() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val telemetry = TransitWrapTelemetry()
        val player = makeBoardedPlayer(ctrl)
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        ctrl.reportStagingResult(true)

        var sawWrap = false
        repeat(500) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            val pose = poseFrom(ctrl)
            player.syncFromAuthoritativeTrainPose(pose)
            val relErr = player.computeRelativeTrainError(pose)
            telemetry.recordFrame(
                frameMs = 16f, dtSec = 0.016f, isTransitActive = f.isActive,
                wrappedThisFrame = f.wrappedToArrivalThisFrame, chunkOpsThisFrame = 0,
                frameIndex = f.frameIndex, phase = f.state,
                destinationReady = ctrl.isStagingComplete, stagingComplete = ctrl.isStagingComplete,
                playerTrainRelErrorM = relErr, finalDockErrorM = f.finalDockErrorM,
                commitDurationMs = ctrl.lastCommitDurationMs
            )
            if (f.wrappedToArrivalThisFrame) {
                sawWrap = true
                assertTrue(f.hideStationForCruise)
                assertEquals(1.0f, f.audioTransitIntensity, 1e-6f)
                assertEquals(f.frameIndex, ctrl.lastWrapFrameIndex)
                assertTrue(f.trainOffsetZ > 0.0)
                assertEquals(0.0, relErr, 1e-12)
            }
            if (f.state == TransitState.COMMITTED) {
                assertEquals(0.0f, f.audioTransitIntensity, 1e-6f)
                assertFalse(f.hideStationForCruise)
                return@repeat
            }
        }
        assertTrue(sawWrap)
        val diag = telemetry.diagnosticsSnapshot()
        assertTrue(diag.wrapFrameIndex > 0L)
        assertEquals(0, diag.uploadsDuringWrap)
        assertEquals(0.0, diag.playerTrainRelErrorM, 1e-12)
        assertEquals(0.0, diag.finalDockErrorM, 1e-12)
    }

    @Test
    fun test03PlayerRelativePositionPreservedAcrossWrap() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val player = makeBoardedPlayer(ctrl)
        val initialLocalX = player.trainLocalX
        val initialLocalZ = player.trainLocalZ
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        ctrl.reportStagingResult(true)

        var maxRelErr = 0.0
        repeat(500) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            val pose = poseFrom(ctrl)
            // Before authoritative sync, a moving/wrapping train introduces non-zero drift if caller forgot to sync
            if (f.wrappedToArrivalThisFrame) {
                val unsyncedErr = player.computeRelativeTrainError(pose)
                assertTrue("Expected wrap jump drift > 50 m before sync, got $unsyncedErr", unsyncedErr > 50.0)
            }
            player.syncFromAuthoritativeTrainPose(pose)
            val err = player.computeRelativeTrainError(pose)
            if (err > maxRelErr) maxRelErr = err
            assertEquals(initialLocalX, player.trainLocalX, 1e-12)
            assertEquals(initialLocalZ, player.trainLocalZ, 1e-12)
            if (f.state == TransitState.COMMITTED) return@repeat
        }
        assertEquals(0.0, maxRelErr, 1e-12)
    }

    @Test
    fun test04CameraSwayAndOrientationConsistencyAcrossWrap() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val player = makeBoardedPlayer(ctrl)
        val initialLocalYaw = player.trainLocalYawRad
        val fwdBefore = FloatArray(3)
        val fwdAfter = FloatArray(3)
        player.getForwardDirection(fwdBefore)

        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        ctrl.reportStagingResult(true)
        repeat(500) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            val pose = poseFrom(ctrl)
            player.syncFromAuthoritativeTrainPose(pose)
            assertEquals(pose.swayOffsetX, player.cameraShakeX, 1e-12f)
            assertEquals(0f, player.cameraShakeY, 1e-12f)
            assertEquals(initialLocalYaw, player.trainLocalYawRad, 1e-12f)
            if (f.wrappedToArrivalThisFrame) {
                player.getForwardDirection(fwdAfter)
                assertEquals(fwdBefore[0], fwdAfter[0], 1e-6f)
                assertEquals(fwdBefore[1], fwdAfter[1], 1e-6f)
                assertEquals(fwdBefore[2], fwdAfter[2], 1e-6f)
            }
            if (f.state == TransitState.COMMITTED) return@repeat
        }
    }

    @Test
    fun test05AbortBeforeStagingReturnsExactDockedState() {
        val ctrl = TransitController(0x554E4B4EL)
        val player = makeBoardedPlayer(ctrl)
        val dockedZ = player.worldZ
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        ctrl.update(0.2f)
        ctrl.abort(TransitFailureReason.STAGING_FAILED)
        player.syncFromAuthoritativeTrainPose(poseFrom(ctrl))

        assertEquals(TransitState.ABORTED, ctrl.state)
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-12)
        assertEquals(0.0, ctrl.finalDockErrorM, 1e-12)
        assertEquals(dockedZ, player.worldZ, 1e-12)
        assertEquals(0.0f, ctrl.audioTransitIntensity, 1e-6f)
    }

    @Test
    fun test06AbortDuringCruiseReturnsExactDockedState() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val player = makeBoardedPlayer(ctrl)
        val dockedZ = player.worldZ
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        repeat(100) { fakeMs += 16L; ctrl.update(0.016f) }
        assertTrue(ctrl.state == TransitState.CRUISE)
        assertTrue(ctrl.trainOffsetZ < -10.0)

        ctrl.abort(TransitFailureReason.STAGING_FAILED)
        player.syncFromAuthoritativeTrainPose(poseFrom(ctrl))
        assertEquals(TransitState.ABORTED, ctrl.state)
        assertEquals(0.0, ctrl.trainOffsetZ, 1e-12)
        assertEquals(dockedZ, player.worldZ, 1e-12)
        assertEquals(0f, player.cameraShakeX, 1e-12f)
    }

    @Test
    fun test07StaleStagingJobRejectionCountedDeterministically() {
        val telemetry = TransitWrapTelemetry()
        val planner = com.example.world.streaming.StreamingPlanner<Int>()
        val epoch1 = planner.epoch
        val epoch2 = planner.bumpEpoch()
        assertFalse(planner.acceptForEpoch(epoch1))
        telemetry.recordStaleJobRejected()
        assertTrue(planner.acceptForEpoch(epoch2))
        assertEquals(1L, planner.metrics().staleEpochDiscards)
        assertEquals(1L, telemetry.diagnosticsSnapshot().staleJobsRejected)
    }

    @Test
    fun test08IncompleteStagingBlocksCommitAndHoldsInStaging() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs }, transitDurationSec = 1.0f)
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        repeat(40) { fakeMs += 50L; ctrl.update(0.05f) }
        assertEquals(TransitState.STAGING, ctrl.state)
        assertFalse(ctrl.isStagingComplete)
        assertEquals(TransitState.ABORTED, ctrl.commitAtomic())
        assertEquals(TransitFailureReason.STAGING_FAILED, ctrl.lastFailureReason)
        assertEquals(0, ctrl.completedTransits)
    }

    @Test
    fun test09FinalDockingZeroErrorAfterWrapAndRepeatedCycles() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs }, transitDurationSec = 2.0f)
        val player = makeBoardedPlayer(ctrl)
        val dockedLocalX = player.trainLocalX
        val dockedLocalZ = player.trainLocalZ

        val stations = listOf("NORTH_JUNCTION", "RESERVOIR_TERMINAL", "CENTRAL_METRO_STATION")
        for ((cycle, dest) in stations.withIndex()) {
            assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest(dest, RenderTier.T1)))
            var stagingDone = false
            repeat(200) {
                fakeMs += 16L
                val f = ctrl.update(0.016f)
                if (f.state == TransitState.CRUISE && !stagingDone) {
                    ctrl.reportStagingResult(true)
                    stagingDone = true
                }
                player.syncFromAuthoritativeTrainPose(poseFrom(ctrl))
                assertEquals(0.0, player.computeRelativeTrainError(poseFrom(ctrl)), 1e-12)
                if (f.state == TransitState.COMMITTED) return@repeat
            }
            assertEquals(cycle + 1, ctrl.completedTransits)
            assertEquals(dest, ctrl.currentStationId)
            assertEquals(0.0, abs(ctrl.trainOffsetZ), 1e-12)
            assertEquals(0.0, ctrl.finalDockErrorM, 1e-12)
            assertEquals(dockedLocalX, player.trainLocalX, 1e-12)
            assertEquals(dockedLocalZ, player.trainLocalZ, 1e-12)
        }
    }

    @Test
    fun test10ZeroUploadsOnWrapFrameWithEarlyStaggeredStaging() {
        var fakeMs = 0L
        val ctrl = TransitController(0x554E4B4EL, clockMs = { fakeMs })
        val telemetry = TransitWrapTelemetry()
        ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1))
        var opsLeft = 20
        repeat(500) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            var ops = 0
            if (ctrl.shouldPrepareStaging() && opsLeft > 0) {
                opsLeft--
                ops = 1
                if (opsLeft == 0) ctrl.reportStagingResult(true)
            }
            telemetry.recordFrame(
                frameMs = 16f, dtSec = 0.016f, isTransitActive = f.isActive,
                wrappedThisFrame = f.wrappedToArrivalThisFrame, chunkOpsThisFrame = ops,
                frameIndex = f.frameIndex, phase = f.state,
                destinationReady = ctrl.isStagingComplete, stagingComplete = ctrl.isStagingComplete,
                finalDockErrorM = f.finalDockErrorM
            )
            if (f.state == TransitState.COMMITTED) return@repeat
        }
        val diag = telemetry.diagnosticsSnapshot()
        assertEquals(0, diag.uploadsDuringWrap)
        assertTrue(diag.wrapFrameIndex > 0L)
        assertEquals(0.0, diag.finalDockErrorM, 1e-12)
        println("WRAP_CONTINUITY_DIAG=$diag")
    }
}
