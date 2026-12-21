package com.example

import com.example.graphics.WaterMaterialPolicy
import com.example.graphics.WaterSurfaceVariant
import com.example.world.render.CorridorProfileBuilder
import com.example.world.render.CorridorProfileType
import com.example.world.render.MeshMaterialRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5CWaterMaterialTest {

    @Test
    fun waterPolicyEnforcesZFightingPolygonOffsetAndFloorClearance() {
        assertTrue("Polygon offset factor must be negative", WaterMaterialPolicy.POLYGON_OFFSET_FACTOR < 0f)
        assertTrue("Polygon offset units must be negative", WaterMaterialPolicy.POLYGON_OFFSET_UNITS < 0f)
        assertTrue("Minimum clearance above y=0 floor must be >= 10mm", WaterMaterialPolicy.MIN_FLOOR_CLEARANCE_M >= 0.010f)
    }

    @Test
    fun waterVariantsRemainRestrainedAndSwitchToOpaqueFallbackOnLow() {
        for (variant in WaterSurfaceVariant.entries) {
            val low = WaterMaterialPolicy.resolveParams(variant, "LOW")
            val med = WaterMaterialPolicy.resolveParams(variant, "MEDIUM")
            val ultra = WaterMaterialPolicy.resolveParams(variant, "ULTRA")

            assertTrue("LOW must use opaque fallback", low.useOpaqueFallback)
            assertEquals(1.0f, low.opacity, 1e-5f)
            assertEquals(0.0f, low.rippleStrength, 1e-5f)

            assertFalse("MEDIUM must use transparent ripple Fresnel water", med.useOpaqueFallback)
            assertTrue(med.opacity in 0.20f..WaterMaterialPolicy.MAX_TRANSPARENT_OPACITY)
            assertTrue(med.rippleStrength > 0f)
            assertTrue(med.fresnelBoost > 0f)
            assertTrue("ULTRA ripples >= MEDIUM", ultra.rippleStrength >= med.rippleStrength)
            // No neon/bright cyan water
            assertTrue("Water tint must stay dark mineral", med.tintR < 0.1f && med.tintG < 0.1f && med.tintB < 0.1f)
        }
    }

    @Test
    fun corridorProfilesProvideDistinctIdentitiesAndFloodedDrainageWater() {
        assertEquals(CorridorProfileType.INDUSTRIAL_SERVICE, CorridorProfileBuilder.profileForRegion("INDUSTRIAL_NETWORK"))
        assertEquals(CorridorProfileType.FLOODED_MAINTENANCE, CorridorProfileBuilder.profileForRegion("FLOODED_INFRASTRUCTURE"))
        assertEquals(CorridorProfileType.REINFORCED_BUNKER, CorridorProfileBuilder.profileForRegion("DEEP_BUNKER"))
        assertEquals(CorridorProfileType.BURIED_URBAN, CorridorProfileBuilder.profileForRegion("BURIED_CITY"))
        assertEquals(CorridorProfileType.METRO_PASSENGER, CorridorProfileBuilder.profileForRegion("CENTRAL_METRO_CORE"))

        val floodedBay = CorridorProfileBuilder.buildCorridorBay(
            profile = CorridorProfileType.FLOODED_MAINTENANCE,
            cx = 0f, baseY = 0f, cz = 0f, lengthM = 16f, alongZ = true
        )
        val drain = floodedBay.firstOrNull { it.role == MeshMaterialRole.WATER_FILM }
        assertTrue("Flooded maintenance bay must emit real WATER_FILM trough", drain != null)
        assertTrue(
            "Drain water bottom must sit cleanly above floor",
            (drain!!.cy - drain.sy * 0.5f) >= WaterMaterialPolicy.MIN_FLOOR_CLEARANCE_M
        )

        val bunkerBay = CorridorProfileBuilder.buildCorridorBay(
            profile = CorridorProfileType.REINFORCED_BUNKER,
            cx = 0f, baseY = 0f, cz = 0f, lengthM = 16f, alongZ = true
        )
        assertTrue("Bunker corridor should remain dry", bunkerBay.none { it.role == MeshMaterialRole.WATER_FILM })
    }
}
