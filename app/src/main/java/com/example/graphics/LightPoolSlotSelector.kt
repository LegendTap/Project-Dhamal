package com.example.graphics

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure-Kotlin candidate anchor and bounded slot selector for [LightingRig]'s dynamic point-light pool.
 * Zero Android/Filament dependencies so capacity, bounds, hysteresis, and preset behavior are
 * directly JVM-unit-testable across LOW (6), MEDIUM (8), HIGH (12), and ULTRA (14).
 */
data class LightAnchorCandidate(
    val x: Double,
    val y: Double,
    val z: Double,
    val isTrainInterior: Boolean,
    val regionIndex: Int,
    val distSq: Double = 0.0
) {
    fun samePosition(other: LightAnchorCandidate): Boolean =
        abs(x - other.x) < 0.15 &&
            abs(z - other.z) < 0.15 &&
            isTrainInterior == other.isTrainInterior
}

class LightPoolSlotSelector(
    val poolSize: Int = DEFAULT_POOL_SIZE,
    val maxCandidatesTracked: Int = DEFAULT_MAX_CANDIDATES_TRACKED,
    val hysteresisAdvantageM: Double = DEFAULT_HYSTERESIS_ADVANTAGE_M
) {
    val assignedSlots: Array<LightAnchorCandidate?> = arrayOfNulls(poolSize)
    private val takenBuffer = BooleanArray(maxCandidatesTracked)

    /**
     * Updates [assignedSlots] in-place from a list of light anchor candidates and returns it.
     * Pre-allocated buffers are strictly bounded by `minOf(candidates.size, maxCandidatesTracked)`
     * so scanning can never index past `candidates.size`.
     */
    fun select(
        candidates: MutableList<LightAnchorCandidate>,
        requestedPoolCap: Int
    ): Array<LightAnchorCandidate?> {
        val activePoolCap = requestedPoolCap.coerceIn(1, poolSize)
        if (candidates.size > 1) {
            candidates.sortBy { it.distSq }
        }
        val candidateCount = minOf(candidates.size, maxCandidatesTracked)

        for (i in activePoolCap until poolSize) {
            assignedSlots[i] = null
        }

        // Reset only the active candidate prefix (and never scan past candidateCount).
        for (i in 0 until candidateCount) {
            takenBuffer[i] = false
        }

        // 1. Keep already-assigned anchors that remain in range.
        for (slot in 0 until activePoolCap) {
            val prev = assignedSlots[slot] ?: continue
            var matchedIdx = -1
            for (cIdx in 0 until candidateCount) {
                if (!takenBuffer[cIdx] && prev.samePosition(candidates[cIdx])) {
                    matchedIdx = cIdx
                    break
                }
            }
            if (matchedIdx >= 0) {
                assignedSlots[slot] = candidates[matchedIdx]
                takenBuffer[matchedIdx] = true
            } else {
                assignedSlots[slot] = null
            }
        }

        // 2. Fill empty slots strictly within [0, candidateCount).
        var searchCursor = 0
        for (slot in 0 until activePoolCap) {
            if (assignedSlots[slot] != null) continue
            while (searchCursor < candidateCount && takenBuffer[searchCursor]) {
                searchCursor++
            }
            if (searchCursor < candidateCount) {
                assignedSlots[slot] = candidates[searchCursor]
                takenBuffer[searchCursor] = true
                searchCursor++
            } else {
                break
            }
        }

        // 3. Hysteresis replacement for closer un-assigned candidates.
        for (cIdx in 0 until candidateCount) {
            if (takenBuffer[cIdx]) continue
            val cand = candidates[cIdx]
            val candDist = sqrt(cand.distSq.coerceAtLeast(0.0))
            var worstSlot = -1
            var worstDist = candDist
            for (slot in 0 until activePoolCap) {
                val cur = assignedSlots[slot] ?: continue
                val curDist = sqrt(cur.distSq.coerceAtLeast(0.0))
                if (curDist > worstDist) {
                    worstDist = curDist
                    worstSlot = slot
                }
            }
            if (worstSlot >= 0 && candDist + hysteresisAdvantageM < worstDist) {
                assignedSlots[worstSlot] = cand
                takenBuffer[cIdx] = true
            } else {
                break
            }
        }

        return assignedSlots
    }

    fun clear() {
        for (i in assignedSlots.indices) assignedSlots[i] = null
        for (i in takenBuffer.indices) takenBuffer[i] = false
    }

    companion object {
        const val DEFAULT_POOL_SIZE = 14
        const val DEFAULT_MAX_CANDIDATES_TRACKED = 128
        const val DEFAULT_HYSTERESIS_ADVANTAGE_M = 2.5
    }
}
