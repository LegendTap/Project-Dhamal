package com.example.game

/**
 * Pure-Kotlin feature gate for hostile entities (Stalker AI, rendering, threat audio,
 * anomaly pulses, damage, and radar blips).
 *
 * Archived for future development: while [HOSTILE_ENTITIES_ENABLED] is `false`, live runtime
 * runs in unobstructed exploration mode while dormant reference files (`StalkerEntity.kt`,
 * `StalkerRenderer.kt`, `GameplaySystemsTest.kt`) remain intact on disk.
 */
object EntityFeatureConfig {
    /** Deferred for future development — keep `false` during world/visual QA. */
    const val HOSTILE_ENTITIES_ENABLED: Boolean = false

    const val DEBUG_STATUS_DEFERRED: String = "ENT: OFF (DEFERRED)"
    const val DEBUG_STATUS_ACTIVE: String = "ENT: ON"
    const val INACTIVE_DISTANCE_METERS: Float = 999f

    fun debugStatusLine(enabled: Boolean = HOSTILE_ENTITIES_ENABLED): String =
        if (enabled) DEBUG_STATUS_ACTIVE else DEBUG_STATUS_DEFERRED

    /**
     * Authoritative dormant threat snapshot used whenever hostile entities are disabled.
     * Guarantees zero active entities, zero anomaly proximity, zero radar blips,
     * zero chase/alert states, and zero damage.
     */
    data class InactiveThreatState(
        val activeEntities: Int = 0,
        val anomalyProximity: Float = 0f,
        val hitFlashAlpha: Float = 0f,
        val blipVisible: Boolean = false,
        val chaseActive: Boolean = false,
        val damageEnabled: Boolean = false,
        val alertActive: Boolean = false,
        val stalkerState: StalkerState = StalkerState.PATROL,
        val distanceMeters: Float = INACTIVE_DISTANCE_METERS
    )

    val INACTIVE_THREAT_STATE: InactiveThreatState = InactiveThreatState()

    /**
     * Null-safe teardown hook preserving `STEP_DESTROY_STALKER` in the Hotfix-3
     * backend-switch teardown order. Returns `true` only if a live renderer was torn down.
     */
    fun safeDestroyStalkerRenderer(destroyAction: (() -> Unit)?): Boolean {
        if (destroyAction == null) return false
        destroyAction()
        return true
    }

    /** Clamps raw anomaly proximity to `0f` while hostile entities/threats are deferred. */
    fun effectiveAnomalyProximity(
        rawProximity: Float,
        enabled: Boolean = HOSTILE_ENTITIES_ENABLED
    ): Float = if (enabled) rawProximity.coerceIn(0f, 1f) else 0f
}
