package com.example.world.render

import com.example.world.blueprint.LandmarkTier

/**
 * Pure-Kotlin detail tier budgets for all 21 landmarks across StreamingPlanner Rings 0, 1, and 2.
 */
enum class StreamingRing {
    RING_0_FULL,
    RING_1_SILHOUETTE,
    RING_2_METADATA_ONLY
}

data class LandmarkDetailBudget(
    val tier: LandmarkTier,
    val ring: StreamingRing,
    val includeInteriorProps: Boolean,
    val includeUtilityPipes: Boolean,
    val includeSignage: Boolean,
    val includeLightAnchors: Boolean,
    val includeColliders: Boolean,
    val maxTriangleBudget: Int
)

object LandmarkDetailProfile {

    fun budgetFor(tier: LandmarkTier, ring: StreamingRing): LandmarkDetailBudget = when (tier) {
        LandmarkTier.TIER_1_HERO -> when (ring) {
            StreamingRing.RING_0_FULL -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = true,
                includeUtilityPipes = true,
                includeSignage = true,
                includeLightAnchors = true,
                includeColliders = true,
                maxTriangleBudget = 6_000
            )
            StreamingRing.RING_1_SILHOUETTE -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = false,
                includeUtilityPipes = false,
                includeSignage = false,
                includeLightAnchors = false,
                includeColliders = false,
                maxTriangleBudget = 600
            )
            StreamingRing.RING_2_METADATA_ONLY -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = false,
                includeUtilityPipes = false,
                includeSignage = false,
                includeLightAnchors = false,
                includeColliders = false,
                maxTriangleBudget = 0
            )
        }
        LandmarkTier.TIER_2_MAJOR -> when (ring) {
            StreamingRing.RING_0_FULL -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = true,
                includeUtilityPipes = true,
                includeSignage = true,
                includeLightAnchors = true,
                includeColliders = true,
                maxTriangleBudget = 3_600
            )
            StreamingRing.RING_1_SILHOUETTE -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = false,
                includeUtilityPipes = false,
                includeSignage = false,
                includeLightAnchors = false,
                includeColliders = false,
                maxTriangleBudget = 400
            )
            StreamingRing.RING_2_METADATA_ONLY -> LandmarkDetailBudget(
                tier = tier, ring = ring,
                includeInteriorProps = false,
                includeUtilityPipes = false,
                includeSignage = false,
                includeLightAnchors = false,
                includeColliders = false,
                maxTriangleBudget = 0
            )
        }
    }
}
