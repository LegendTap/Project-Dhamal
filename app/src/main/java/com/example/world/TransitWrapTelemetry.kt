package com.example.world

import java.util.Locale

/**
 * Immutable diagnostic snapshot of transit wrap continuity & staging integrity.
 */
data class TransitWrapDiagnostics(
    val wrapFrameIndex: Long = -1L,
    val transitPhase: TransitState = TransitState.IDLE,
    val destinationReady: Boolean = false,
    val stagingComplete: Boolean = false,
    val uploadsDuringWrap: Int = 0,
    val staleJobsRejected: Long = 0L,
    val commitDurationMs: Float = 0f,
    val playerTrainRelErrorM: Double = 0.0,
    val finalDockErrorM: Double = 0.0
)

/**
 * Lightweight frame-time & continuity tracker for the train cave-loop wrap (before / during / after wrap).
 * Strictly zero allocations on the hot update path; formatted only for POS DBG overlay.
 */
class TransitWrapTelemetry {
    var preWrapMaxMs: Float = 0f
        private set
    var wrapFrameMs: Float = 0f
        private set
    var postWrapMaxMs: Float = 0f
        private set
    var wrapCount: Int = 0
        private set
    var chunkOpsOnWrapFrame: Int = 0
        private set
    var wrapFrameIndex: Long = -1L
        private set
    var currentPhase: TransitState = TransitState.IDLE
        private set
    var destinationReady: Boolean = false
        private set
    var stagingComplete: Boolean = false
        private set
    var staleJobsRejected: Long = 0L
        private set
    var lastCommitDurationMs: Float = 0f
        private set
    var maxPlayerTrainRelErrorM: Double = 0.0
        private set
    var lastPlayerTrainRelErrorM: Double = 0.0
        private set
    var finalDockErrorM: Double = 0.0
        private set

    private var preWindowSec: Float = 0f
    private var postWindowSec: Float = 0f
    private var inPostWindow: Boolean = false
    private var rollingPreMaxMs: Float = 0f

    fun recordFrame(
        frameMs: Float,
        dtSec: Float,
        isTransitActive: Boolean,
        wrappedThisFrame: Boolean,
        chunkOpsThisFrame: Int,
        frameIndex: Long = -1L,
        phase: TransitState = if (isTransitActive) TransitState.CRUISE else TransitState.IDLE,
        destinationReady: Boolean = false,
        stagingComplete: Boolean = false,
        playerTrainRelErrorM: Double = 0.0,
        finalDockErrorM: Double = this.finalDockErrorM,
        commitDurationMs: Float = this.lastCommitDurationMs
    ) {
        currentPhase = phase
        this.destinationReady = destinationReady
        this.stagingComplete = stagingComplete
        lastPlayerTrainRelErrorM = playerTrainRelErrorM
        if (playerTrainRelErrorM > maxPlayerTrainRelErrorM) {
            maxPlayerTrainRelErrorM = playerTrainRelErrorM
        }
        this.finalDockErrorM = finalDockErrorM
        this.lastCommitDurationMs = commitDurationMs

        if (!isTransitActive && !inPostWindow) return

        if (wrappedThisFrame) {
            wrapCount++
            wrapFrameIndex = frameIndex
            preWrapMaxMs = rollingPreMaxMs
            wrapFrameMs = frameMs
            postWrapMaxMs = 0f
            chunkOpsOnWrapFrame = chunkOpsThisFrame
            inPostWindow = true
            postWindowSec = 0f
            return
        }

        if (inPostWindow) {
            if (frameMs > postWrapMaxMs) postWrapMaxMs = frameMs
            postWindowSec += dtSec
            if (postWindowSec >= WINDOW_SEC) {
                inPostWindow = false
                rollingPreMaxMs = 0f
                preWindowSec = 0f
            }
        } else if (isTransitActive) {
            preWindowSec += dtSec
            if (preWindowSec > WINDOW_SEC) {
                rollingPreMaxMs = frameMs
                preWindowSec = dtSec
            } else if (frameMs > rollingPreMaxMs) {
                rollingPreMaxMs = frameMs
            }
        }
    }

    fun recordStaleJobRejected(count: Long = 1L) {
        if (count > 0L) staleJobsRejected += count
    }

    fun diagnosticsSnapshot(): TransitWrapDiagnostics = TransitWrapDiagnostics(
        wrapFrameIndex = wrapFrameIndex,
        transitPhase = currentPhase,
        destinationReady = destinationReady,
        stagingComplete = stagingComplete,
        uploadsDuringWrap = chunkOpsOnWrapFrame,
        staleJobsRejected = staleJobsRejected,
        commitDurationMs = lastCommitDurationMs,
        playerTrainRelErrorM = maxPlayerTrainRelErrorM,
        finalDockErrorM = finalDockErrorM
    )

    fun toDebugLine(): String = if (wrapCount == 0) {
        "WRAP --"
    } else {
        "WRAP #${wrapCount}@f${wrapFrameIndex} %.1f/%.1f/%.1fms ops=%d st=%d err=%.3f".format(
            Locale.ROOT,
            preWrapMaxMs,
            wrapFrameMs,
            postWrapMaxMs,
            chunkOpsOnWrapFrame,
            staleJobsRejected,
            maxPlayerTrainRelErrorM
        )
    }

    fun reset() {
        preWrapMaxMs = 0f
        wrapFrameMs = 0f
        postWrapMaxMs = 0f
        wrapCount = 0
        chunkOpsOnWrapFrame = 0
        wrapFrameIndex = -1L
        currentPhase = TransitState.IDLE
        destinationReady = false
        stagingComplete = false
        staleJobsRejected = 0L
        lastCommitDurationMs = 0f
        maxPlayerTrainRelErrorM = 0.0
        lastPlayerTrainRelErrorM = 0.0
        finalDockErrorM = 0.0
        preWindowSec = 0f
        postWindowSec = 0f
        inPostWindow = false
        rollingPreMaxMs = 0f
    }

    companion object {
        const val WINDOW_SEC = 1.0f
    }
}
