package com.example.graphics

import kotlin.math.abs

/**
 * Pure-Kotlin immutable key and dirty-check tracker for Filament [ColorGrading] handles.
 * Prevents redundant ColorGrading allocations/destructions per frame while supporting
 * preset- and region-driven mood adjustments cleanly.
 */
data class ColorGradingKey(
    val exposure: Float,
    val contrast: Float,
    val saturation: Float,
    val presetName: String
) {
    fun roughlyEquals(other: ColorGradingKey, epsilon: Float = EPSILON): Boolean =
        presetName == other.presetName &&
            abs(exposure - other.exposure) <= epsilon &&
            abs(contrast - other.contrast) <= epsilon &&
            abs(saturation - other.saturation) <= epsilon

    companion object {
        const val EPSILON = 0.005f

        val BASELINE = ColorGradingKey(
            exposure = 0.0f,
            contrast = 1.06f,
            saturation = 0.88f,
            presetName = "MEDIUM"
        )
    }
}

class ColorGradingCacheTracker {
    var activeKey: ColorGradingKey? = null
        private set

    var rebuildCount: Int = 0
        private set

    var destroyCount: Int = 0
        private set

    val liveHandleCount: Int
        get() = rebuildCount - destroyCount

    fun needsRebuild(candidate: ColorGradingKey): Boolean {
        val current = activeKey ?: return true
        return !current.roughlyEquals(candidate)
    }

    /**
     * Records a rebuild if [candidate] differs from the active key beyond tolerance.
     * Returns true iff a new ColorGrading object should be constructed and the prior destroyed.
     */
    fun markIfDirty(candidate: ColorGradingKey): Boolean {
        if (!needsRebuild(candidate)) return false
        if (activeKey != null) {
            destroyCount++
        }
        rebuildCount++
        activeKey = candidate
        return true
    }

    fun onDestroy() {
        if (activeKey != null) {
            destroyCount++
            activeKey = null
        }
    }
}
