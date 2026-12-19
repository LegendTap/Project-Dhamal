package com.example.world

import java.util.Locale

/**
 * Lightweight frame-time tracker for the train cave-loop wrap (before / during / after wrap).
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

    private var preWindowSec: Float = 0f
    private var postWindowSec: Float = 0f
    private var inPostWindow: Boolean = false
    private var rollingPreMaxMs: Float = 0f

    fun recordFrame(
        frameMs: Float,
        dtSec: Float,
        isTransitActive: Boolean,
        wrappedThisFrame: Boolean,
        chunkOpsThisFrame: Int
    ) {
        if (!isTransitActive && !inPostWindow) return

        if (wrappedThisFrame) {
            wrapCount++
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

    fun toDebugLine(): String = if (wrapCount == 0) {
        "WRAP --"
    } else {
        "WRAP #${wrapCount} %.1f/%.1f/%.1fms ops=%d".format(
            Locale.ROOT,
            preWrapMaxMs,
            wrapFrameMs,
            postWrapMaxMs,
            chunkOpsOnWrapFrame
        )
    }

    fun reset() {
        preWrapMaxMs = 0f
        wrapFrameMs = 0f
        postWrapMaxMs = 0f
        wrapCount = 0
        chunkOpsOnWrapFrame = 0
        preWindowSec = 0f
        postWindowSec = 0f
        inPostWindow = false
        rollingPreMaxMs = 0f
    }

    companion object {
        const val WINDOW_SEC = 1.0f
    }
}
