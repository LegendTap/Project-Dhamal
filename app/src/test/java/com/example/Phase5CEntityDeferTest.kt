package com.example

import com.example.game.EntityFeatureConfig
import com.example.game.StalkerState
import com.example.graphics.BackendSwitchBreadcrumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-Kotlin JVM verification for UNI 5C-ENTITY-DEFER:
 * confirms hostile entities are gated off at runtime while archived code
 * and Hotfix-3 teardown breadcrumbs remain intact.
 */
class Phase5CEntityDeferTest {

    @Test
    fun hostileEntitiesAreDisabledByDefault() {
        assertFalse(EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED)
        assertEquals("ENT: OFF (DEFERRED)", EntityFeatureConfig.debugStatusLine())
        assertEquals("ENT: ON", EntityFeatureConfig.debugStatusLine(enabled = true))
    }

    @Test
    fun inactiveThreatStateGuaranteesZeroEntitiesAndZeroThreatSignals() {
        val state = EntityFeatureConfig.INACTIVE_THREAT_STATE
        assertEquals(0, state.activeEntities)
        assertEquals(0f, state.anomalyProximity, 0f)
        assertEquals(0f, state.hitFlashAlpha, 0f)
        assertFalse(state.blipVisible)
        assertFalse(state.chaseActive)
        assertFalse(state.damageEnabled)
        assertFalse(state.alertActive)
        assertEquals(StalkerState.PATROL, state.stalkerState)
        assertEquals(999f, state.distanceMeters, 0f)
        assertEquals(0f, EntityFeatureConfig.effectiveAnomalyProximity(0.95f), 0f)
        assertEquals(0.75f, EntityFeatureConfig.effectiveAnomalyProximity(0.75f, enabled = true), 1e-5f)
    }

    @Test
    fun safeTeardownNoOpsWhenRendererIsNullAndPreservesBreadcrumbOrder() {
        assertFalse(EntityFeatureConfig.safeDestroyStalkerRenderer(null))

        var destroyed = false
        assertTrue(EntityFeatureConfig.safeDestroyStalkerRenderer { destroyed = true })
        assertTrue(destroyed)

        assertTrue(
            BackendSwitchBreadcrumb.SAFE_TEARDOWN_ORDER.contains(
                BackendSwitchBreadcrumb.STEP_DESTROY_STALKER
            )
        )
    }

    @Test
    fun mainActivityGatesAllStalkerHooksAndUsesNullableFields() {
        val mainActivity = resolveRepoFile("app/src/main/java/com/example/MainActivity.kt")
            .readText()
        assertFalse(
            "MainActivity must not declare lateinit stalker fields",
            mainActivity.contains("private lateinit var stalker")
        )
        assertTrue(mainActivity.contains("private var stalker: StalkerEntity? = null"))
        assertTrue(mainActivity.contains("private var stalkerRenderer: StalkerRenderer? = null"))
        assertTrue(mainActivity.contains("EntityFeatureConfig.HOSTILE_ENTITIES_ENABLED"))
        assertTrue(mainActivity.contains("EntityFeatureConfig.safeDestroyStalkerRenderer"))
        assertTrue(mainActivity.contains("EntityFeatureConfig.debugStatusLine()"))
        assertTrue(mainActivity.contains("record(BackendSwitchBreadcrumb.STEP_DESTROY_STALKER)"))
    }

    @Test
    fun lightingRigClampsAmbientTunnelAnomalyThroughFeatureGate() {
        val lightingRig = resolveRepoFile("app/src/main/java/com/example/graphics/LightingRig.kt")
            .readText()
        val count = Regex("""effectiveAnomalyProximity\(""").findAll(lightingRig).count()
        assertEquals("Expected all 3 anomalyProximity reads in LightingRig to be gated", 3, count)
    }

    private fun resolveRepoFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromAppModule = File("..", relativePath)
        if (fromAppModule.exists()) return fromAppModule
        throw IllegalStateException("Could not resolve repo file: $relativePath (cwd=${File(".").absolutePath})")
    }
}
