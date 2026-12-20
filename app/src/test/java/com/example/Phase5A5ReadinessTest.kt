package com.example

import com.example.world.AabbCollider
import com.example.world.ChunkCoord
import com.example.world.ChunkLayoutGenerator
import com.example.world.TransitController
import com.example.world.TransitFailureReason
import com.example.world.TransitRequest
import com.example.world.TransitState
import com.example.world.TransitWrapTelemetry
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprintGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5A5ReadinessTest {

    @Test
    fun testEarlyStagingStartsDuringDepartingAndWrapFrameHasZeroChunkOps() {
        var fakeMs = 0L
        val ctrl = TransitController(
            persistentWorldSeed = 0x554E4B4EL,
            clockMs = { fakeMs },
            transitDurationSec = TransitController.DEFAULT_TRANSIT_DURATION_SEC
        )
        assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1)))

        val telemetry = TransitWrapTelemetry()
        var remainingOps = 20 // 9 build + 1 validate + 9 attach + 1 finalize
        var wrapOps = -1
        var sawDepartStaging = false

        for (step in 1..400) {
            fakeMs += 16L
            val frame = ctrl.update(0.016f)
            var ops = 0
            if (ctrl.shouldPrepareStaging() && remainingOps > 0) {
                if (frame.state == TransitState.DEPARTING) sawDepartStaging = true
                remainingOps--
                ops = 1
                if (remainingOps == 0) ctrl.reportStagingResult(true)
            }
            if (frame.wrappedToArrivalThisFrame) {
                wrapOps = ops
            }
            telemetry.recordFrame(
                frameMs = 16.0f,
                dtSec = 0.016f,
                isTransitActive = frame.isActive,
                wrappedThisFrame = frame.wrappedToArrivalThisFrame,
                chunkOpsThisFrame = ops
            )
            if (frame.state == TransitState.COMMITTED) break
        }

        assertTrue("Staging must begin during DEPARTING/CRUISE before STAGING", sawDepartStaging)
        assertEquals("All staggered chunk ops must finish before the wrap frame", 0, wrapOps)
        assertEquals(1, telemetry.wrapCount)
        assertEquals(0, telemetry.chunkOpsOnWrapFrame)
        assertTrue(telemetry.toDebugLine().contains("ops=0"))
        println("WRAP_TELEMETRY_TEST=${telemetry.toDebugLine()}")
    }

    @Test
    fun testMovedCaveEastWallCollidersAndSwayClearances() {
        val playerRadius = com.example.player.FirstPersonController.PLAYER_RADIUS
        val spec = com.example.world.StationGeometryLayout.buildCentralMetroSpec(
            com.example.world.WorldChunkManager.DOORWAY_BAYS_Z
        )
        val byTag = spec.staticColliders.associateBy { it.tag }
        val eastWallN = byTag.getValue("cave_east_wall_n")
        val eastWallS = byTag.getValue("cave_east_wall_s")
        val stationNorthW = byTag.getValue("station_north_w")
        val stationSouth = byTag.getValue("station_south")
        val platformEdge1 = byTag.getValue("platform_edge_1")
        val platformEdge9 = byTag.getValue("platform_edge_9")

        // Shifted walls must NOT overlap the train swept volume (including peak sway)
        assertFalse(TransitController.overlapsTrainSweptVolume(eastWallN))
        assertFalse(TransitController.overlapsTrainSweptVolume(eastWallS))

        // Measured X gap: docked R46 train east (-1.8929) to cave inner wall (-1.26) = 0.6329 m (> 0.48 m player diameter),
        // worst-case peak sway east clearance = 0.6199 m, west clearance = 4.6799 m.
        val dockedClearance = TransitController.computeWallClearanceForPose(0f, 0.0)
        assertEquals(0.633, dockedClearance.clearanceXEast, 1e-3)
        assertTrue(dockedClearance.clearanceXEast > playerRadius * 2.0)
        val peakSwayEast = TransitController.computeWallClearanceForPose(TransitController.MAX_SWAY_PEAK_X, -30.0)
        val peakSwayWest = TransitController.computeWallClearanceForPose(-TransitController.MAX_SWAY_PEAK_X, -30.0)
        assertTrue("Peak sway east clearance (${peakSwayEast.clearanceXEast}) must stay positive", peakSwayEast.clearanceXEast > 0.60)
        assertTrue("Peak sway west clearance (${peakSwayWest.clearanceXWest}) must stay positive", peakSwayWest.clearanceXWest > 4.65)

        // Station north/south walls overlap platform edges continuously across x=-1.80..-1.48 sealing off z<-36 and z>36
        assertTrue(stationNorthW.minX <= platformEdge1.minX + 0.03 && stationNorthW.maxX > eastWallN.maxX)
        assertTrue(stationSouth.minX <= platformEdge9.minX + 0.03 && stationSouth.maxX > eastWallS.maxX)
        assertTrue(eastWallN.maxZ >= stationNorthW.minZ)
        assertTrue(eastWallS.minZ <= stationSouth.maxZ)

        // Confirm Track Cave inner constant matches the collider inner face (-1.26)
        assertEquals(TransitController.TRACK_CAVE_EAST_INNER_X, eastWallN.minX, 1e-6)
        assertEquals(TransitController.TRACK_CAVE_EAST_INNER_X, eastWallS.minX, 1e-6)
    }

    @Test
    fun testTransitWrapFrameAndCruiseHideStationShroud() {
        var fakeMs = 0L
        val ctrl = TransitController(persistentWorldSeed = 0x554E4B4EL, clockMs = { fakeMs })
        assertEquals(TransitFailureReason.NONE, ctrl.startTransit(TransitRequest("NORTH_JUNCTION", RenderTier.T1)))
        ctrl.reportStagingResult(true)
        var sawWrap = false
        for (i in 1..400) {
            fakeMs += 16L
            val f = ctrl.update(0.016f)
            if (f.state == TransitState.CRUISE || f.state == TransitState.STAGING || f.wrappedToArrivalThisFrame) {
                assertTrue("Station MUST stay hidden during ${f.state} / wrap", f.hideStationForCruise)
            }
            if (f.wrappedToArrivalThisFrame) sawWrap = true
            if (f.state == TransitState.ARRIVING && f.progress < TransitController.ARRIVE_REVEAL_PROGRESS) {
                assertTrue("Station must stay hidden before ARRIVE_REVEAL_PROGRESS", f.hideStationForCruise)
            }
            if (f.state == TransitState.COMMITTED) break
        }
        assertTrue("Expected wrap frame to fire", sawWrap)
    }

    @Test
    fun testStreamingPlannerRecoversFromDegradeLevelTwo() {
        val planner = com.example.world.streaming.StreamingPlanner<Int>(
            degradeTriggerFrames = 3,
            recoverTriggerFrames = 12
        )
        repeat(6) { planner.recordFrameUploadBudget(exceeded = true) }
        assertEquals(2, planner.degradeLevel)
        repeat(12) { planner.recordFrameUploadBudget(exceeded = false) }
        assertEquals(1, planner.degradeLevel)
        repeat(12) { planner.recordFrameUploadBudget(exceeded = false) }
        assertEquals(0, planner.degradeLevel)
    }

    @Test
    fun testPrintPhase5A5JvmTimings() {
        val seed = 0x554E4B4EL
        val tBp0 = System.nanoTime()
        val bp = WorldBlueprintGenerator.generate(seed, eagerRasterAllTiers = false)
        val bpMs = (System.nanoTime() - tBp0) / 1_000_000.0

        val tLayout0 = System.nanoTime()
        for (cx in -5..4) {
            for (cz in -5..4) {
                ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed, bp, RenderTier.T1)
            }
        }
        val layout100Ms = (System.nanoTime() - tLayout0) / 1_000_000.0

        val tSweep0 = System.nanoTime()
        var activeCount = 0
        for (tier in RenderTier.entries) {
            for (cx in -32..31) {
                for (cz in -32..31) {
                    if (bp.regionForChunk(cx, cz).id.isNotEmpty()) activeCount++
                }
            }
        }
        val sweepMs = (System.nanoTime() - tSweep0) / 1_000_000.0
        assertEquals(20_480, activeCount)
        println("JVM_TIMINGS: blueprintInitMs=%.2f layout100ChunksMs=%.2f sweep20480ChunksMs=%.2f tiers=%d".format(bpMs, layout100Ms, sweepMs, RenderTier.entries.size))
    }
}
