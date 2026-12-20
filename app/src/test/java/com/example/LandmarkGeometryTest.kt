package com.example

import com.example.world.blueprint.LandmarkCatalog
import com.example.world.blueprint.LandmarkTier
import com.example.world.render.LandmarkBuilder
import com.example.world.render.LandmarkDetailProfile
import com.example.world.render.LandmarkGeometryCatalog
import com.example.world.render.LandmarkPlacementResolver
import com.example.world.render.StreamingRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandmarkGeometryTest {

    @Test
    fun testAll21LandmarksPlacementIntegrityAndNoOverlaps() {
        val placements = LandmarkPlacementResolver.allPlacements
        assertEquals(21, placements.size)
        assertEquals(9, placements.count { it.tier == LandmarkTier.TIER_1_HERO })
        assertEquals(12, placements.count { it.tier == LandmarkTier.TIER_2_MAJOR })

        // Zero unintended horizontal overlaps across all 21 footprints
        val overlaps = LandmarkPlacementResolver.findUnintendedHorizontalOverlaps()
        assertTrue("Unexpected horizontal landmark overlaps: $overlaps", overlaps.isEmpty())

        // Every landmark has a verified bus in the 21-bus InfrastructureGraph, valid region membership, and unique silhouette tag
        val silhouettes = placements.map { it.footprint.silhouetteTag }.toSet()
        assertEquals("Every landmark must have a distinct functional silhouetteTag", 21, silhouettes.size)

        for (p in placements) {
            assertTrue("Landmark ${p.id} bus ${p.footprint.powerBus} missing from InfrastructureGraph", p.hasVerifiedBus)
            assertTrue("Landmark ${p.id} region membership invalid", LandmarkPlacementResolver.verifyRegionMembership(p))
            assertTrue("Landmark ${p.id} must link >= 1 infra node", p.linkedInfraNodeIds.isNotEmpty())
        }

        // CENTRAL_METRO_STATION stays strictly preserved
        val hub = LandmarkPlacementResolver.getById("CENTRAL_METRO_STATION")!!
        assertTrue(hub.preservesExistingStation)
    }

    @Test
    fun testAll21LandmarksRing0Ring1Ring2MeshValidityAndBudgets() {
        println("LANDMARK_REALIZATION_TABLE:")
        for (p in LandmarkPlacementResolver.allPlacements) {
            val s0 = LandmarkBuilder.buildLandmarkSpec(p, StreamingRing.RING_0_FULL)
            val s1 = LandmarkBuilder.buildLandmarkSpec(p, StreamingRing.RING_1_SILHOUETTE)
            val s2 = LandmarkBuilder.buildLandmarkSpec(p, StreamingRing.RING_2_METADATA_ONLY)

            // Determinism check
            val s0Repeat = LandmarkBuilder.buildLandmarkSpec(p, StreamingRing.RING_0_FULL)
            assertEquals("Non-deterministic boxes for ${p.id}", s0.boxes, s0Repeat.boxes)
            assertEquals("Non-deterministic colliders for ${p.id}", s0.colliders, s0Repeat.colliders)

            // Ring 2 MUST allocate zero geometry, zero colliders, zero triangles
            assertTrue("Ring 2 must emit 0 meshes for ${p.id}", s2.buildBatchedMeshes().isEmpty())
            assertTrue("Ring 2 must emit 0 colliders for ${p.id}", s2.colliders.isEmpty())

            if (p.preservesExistingStation) {
                assertTrue("Preserved CENTRAL_METRO_STATION must emit 0 replacement meshes", s0.buildBatchedMeshes().isEmpty())
                println("  LM ${p.id} | ${p.tier} | PRESERVED_STATION | R0=0 tris | R1=0 tris | R2=0 tris")
                continue
            }

            // Ring 0 full geometry validation
            val m0 = s0.buildBatchedMeshes()
            val b0 = LandmarkDetailProfile.budgetFor(p.tier, StreamingRing.RING_0_FULL)
            assertTrue("Ring 0 for ${p.id} must emit >= 1 batched mesh", m0.isNotEmpty())
            assertTrue("Ring 0 for ${p.id} must emit colliders", s0.colliders.isNotEmpty())
            assertTrue("Ring 0 for ${p.id} must emit light anchors", s0.lightAnchors.isNotEmpty())
            assertTrue("Ring 0 for ${p.id} must emit portal openings", s0.portalOpeningsXZ.isNotEmpty())
            assertTrue("Ring 0 for ${p.id} must emit stencil signage", s0.signAnchors.isNotEmpty())

            var tris0 = 0
            for (mesh in m0) {
                val r = LandmarkGeometryCatalog.validateMesh(mesh)
                assertTrue("Invalid Ring 0 mesh ${mesh.label}: $r", r.isValid)
                tris0 += r.triangleCount
            }
            assertTrue("Ring 0 ${p.id} tris=$tris0 exceeded budget ${b0.maxTriangleBudget}", tris0 <= b0.maxTriangleBudget)

            // Ring 1 lightweight silhouette validation (zero colliders, zero interior props)
            val m1 = s1.buildBatchedMeshes()
            val b1 = LandmarkDetailProfile.budgetFor(p.tier, StreamingRing.RING_1_SILHOUETTE)
            assertEquals("Ring 1 ${p.id} must emit 1 silhouette mesh", 1, m1.size)
            assertTrue("Ring 1 ${p.id} must emit 0 colliders", s1.colliders.isEmpty())
            val r1 = LandmarkGeometryCatalog.validateMesh(m1.single())
            assertTrue("Invalid Ring 1 mesh ${m1.single().label}: $r1", r1.isValid)
            assertTrue("Ring 1 ${p.id} tris=${r1.triangleCount} exceeded budget ${b1.maxTriangleBudget}", r1.triangleCount <= b1.maxTriangleBudget)
            assertTrue("Ring 1 ${p.id} must be strictly simpler than Ring 0", r1.triangleCount < tris0)

            println("  LM ${p.id} | ${p.tier} | ${p.footprint.regionId} | BUS=${p.footprint.powerBus} | GEO=${p.geology.primaryGeoId} | R0=${tris0}t/${s0.colliders.size}c/${s0.signAnchors.size}s | R1=${r1.triangleCount}t | R2=0t")
        }
    }

    @Test
    fun testStreamingRingClassificationNeverEagerlyLoadsAll21AtOrigin() {
        val ring0AtOrigin = LandmarkPlacementResolver.landmarksInRing(0, 0, StreamingRing.RING_0_FULL)
        val ring2AtOrigin = LandmarkPlacementResolver.landmarksInRing(0, 0, StreamingRing.RING_2_METADATA_ONLY)

        assertTrue("Origin must NOT eagerly place all 21 landmarks in Ring 0 (got ${ring0AtOrigin.size})", ring0AtOrigin.size <= 3)
        assertTrue("Majority of distant landmarks must stay Ring 2 metadata-only at origin (got ${ring2AtOrigin.size})", ring2AtOrigin.size >= 15)
        assertEquals(21, LandmarkCatalog.landmarks.size)

        // Verify standing near TRANSIT_SPIRE (15, 0) promotes it to Ring 0 without affecting origin hub
        val spire = LandmarkPlacementResolver.getById("TRANSIT_SPIRE")!!
        assertEquals(StreamingRing.RING_0_FULL, LandmarkPlacementResolver.classifyRing(spire, 15, 0))
        assertEquals(StreamingRing.RING_2_METADATA_ONLY, LandmarkPlacementResolver.classifyRing(spire, 0, 0))
        assertFalse(LandmarkPlacementResolver.getById("BUNKER_CORE")!!.preservesExistingStation)
    }
}
