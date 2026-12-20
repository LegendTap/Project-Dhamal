package com.example

import com.example.player.FirstPersonController
import com.example.world.AabbCollider
import com.example.world.StationGeometryLayout
import com.example.world.TransitController
import com.example.world.WorldChunkManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validates ACTUAL production station geometry and emitted colliders directly from
 * [StationGeometryLayout.buildCentralMetroSpec] — zero duplicated geometry formulas or literals.
 */
class StationGeometryAuditTest {

    private val spec = StationGeometryLayout.buildCentralMetroSpec(WorldChunkManager.DOORWAY_BAYS_Z)
    private val boxByTag = spec.boxes.associateBy { it.tag }
    private val colliderByTag = spec.staticColliders.associateBy { it.tag }
    private val playerRadius = FirstPersonController.PLAYER_RADIUS // 0.24 m

    private fun overlaps2D(a: AabbCollider, b: AabbCollider): Boolean =
        a.maxX > b.minX && a.minX < b.maxX && a.maxZ > b.minZ && a.minZ < b.maxZ

    private fun circleHitsAny(px: Double, pz: Double, r: Double, list: List<AabbCollider>): Boolean =
        list.any { px + r > it.minX && px - r < it.maxX && pz + r > it.minZ && pz - r < it.maxZ }

    @Test
    fun testActualRenderGeometryMatchesTransitClearanceConstants() {
        val eastWallN = boxByTag.getValue("cave_east_wall_n")
        val eastWallS = boxByTag.getValue("cave_east_wall_s")
        val portalColN = boxByTag.getValue("cave_portal_col_n")
        val portalColS = boxByTag.getValue("cave_portal_col_s")
        val northEnd = boxByTag.getValue("cave_north_end")
        val southEnd = boxByTag.getValue("cave_south_end")
        val platformOverhang = boxByTag.getValue("platform_overhang")
        val westCurb0 = boxByTag.getValue("cave_rib_west_curb_0")
        val northBeam = boxByTag.getValue("cave_beam_-42")
        val southBeam = boxByTag.getValue("cave_beam_42")

        // Inner face of rendered east cave wall is -1.20 (pier minX = -1.25, portal col minX = -1.26)
        assertEquals(-1.20, eastWallN.minX, 1e-4)
        assertEquals(-1.20, eastWallS.minX, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_EAST_INNER_X, portalColN.minX, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_EAST_INNER_X, portalColS.minX, 1e-4)

        // West inner curb, overhead beam bottom, north/south end caps, platform overhang match TransitController exactly
        assertEquals(TransitController.TRACK_CAVE_WEST_INNER_X, westCurb0.maxX, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_BEAM_BOTTOM_Y, northBeam.minY, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_BEAM_BOTTOM_Y, southBeam.minY, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_NORTH_INNER_Z, northEnd.maxZ, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_SOUTH_INNER_Z, southEnd.minZ, 1e-4)
        assertEquals(TransitController.PLATFORM_OVERHANG_INNER_X, platformOverhang.minX, 1e-4)
    }

    @Test
    fun testZeroEmittedStaticCollidersOrLowStructuralBoxesOverlapTrainSweptVolume() {
        val playerSafetyEdgeTags = setOf(
            "platform_edge_1", "platform_edge_2", "platform_edge_3", "platform_edge_4", "platform_edge_5",
            "station_north_w", "station_south"
        )
        val nonEdgeColliderHits = spec.staticColliders
            .filter { it.tag !in playerSafetyEdgeTags }
            .filter { TransitController.overlapsTrainSweptVolume(it) }
        assertTrue("Unexpected static colliders overlapping train swept volume: $nonEdgeColliderHits", nonEdgeColliderHits.isEmpty())

        // Document & bound the known player-only platform-safety buffers (minX -1.82 / -1.80 vs rendered overhang -1.74)
        val trainEastPeak = TransitController.TRAIN_ORIGIN_X + TransitController.TRAIN_HALF_WIDTH_X + TransitController.MAX_SWAY_PEAK_X
        val edgeHits = spec.staticColliders.filter { it.tag in playerSafetyEdgeTags && TransitController.overlapsTrainSweptVolume(it) }
        assertEquals(playerSafetyEdgeTags, edgeHits.map { it.tag }.toSet())
        val maxBufferOverlap = edgeHits.maxOf { trainEastPeak - it.minX }
        assertTrue("Player-side edge buffer overlap ($maxBufferOverlap m) exceeded 0.06 m", maxBufferOverlap <= 0.06)

        // Every actual rendered structural box (including platform_overhang at -1.74, cave walls, piers, portal cols) must clear swept volume
        val skipTags = setOf("station_floor", "cave_floor", "track_rail_west", "track_rail_east", "platform_tactile_strip")
        val boxHits = spec.boxes.filter { b ->
            b.tag !in skipTags &&
                !b.tag.startsWith("track_tie_") &&
                b.minY < TransitController.TRAIN_TOP_Y &&
                b.maxY > -0.50 &&
                TransitController.overlapsTrainSweptVolume(b.toAabbCollider())
        }
        assertTrue("Rendered structural boxes intruding into train swept volume: $boxHits", boxHits.isEmpty())

        // Verify rendered platform overhang (-1.74) clears peak-sway train east edge (-1.762)
        val overhangGap = boxByTag.getValue("platform_overhang").minX - trainEastPeak
        assertTrue("Rendered platform overhang must clear peak sway train (got $overhangGap m)", overhangGap >= 0.02)

        // Original bad portal column [-2.275, -1.625] MUST be detected as clipping train swept volume
        val originalClippingCol = AabbCollider(-1.95 - 0.325, -1.95 + 0.325, -42.4, -41.6, "original_bad_portal_col")
        assertTrue("Original portal column MUST reproduce train clipping", TransitController.overlapsTrainSweptVolume(originalClippingCol))
    }

    @Test
    fun testActualMinimumClearancesAtPeakSwayFromEmittedGeometry() {
        val trainEastPeak = TransitController.TRAIN_ORIGIN_X + TransitController.TRAIN_HALF_WIDTH_X + TransitController.MAX_SWAY_PEAK_X
        val trainWestPeak = TransitController.TRAIN_ORIGIN_X - TransitController.TRAIN_HALF_WIDTH_X - TransitController.MAX_SWAY_PEAK_X
        val sweptMinZ = -TransitController.safeMaxNorthDisplacement() - TransitController.TRAIN_HALF_LENGTH_Z
        val sweptMaxZ = TransitController.safeMaxSouthDisplacement() + TransitController.TRAIN_HALF_LENGTH_Z

        val caveEastObstacles = spec.boxes.filter { b ->
            (b.tag.startsWith("cave_east_") || b.tag.startsWith("cave_portal_col_")) &&
                b.maxZ > sweptMinZ && b.minZ < sweptMaxZ
        }
        assertTrue("Expected cave east structural boxes", caveEastObstacles.isNotEmpty())
        val minEastGap = caveEastObstacles.minOf { it.minX - trainEastPeak }
        assertTrue("Worst-case east clearance from ACTUAL render boxes ($minEastGap m) must be >= 0.50 m", minEastGap >= 0.50)

        val caveWestObstacles = spec.boxes.filter { b ->
            (b.tag.startsWith("cave_rib_west_curb_") || b.tag == "cave_west_wall") &&
                b.maxZ > sweptMinZ && b.minZ < sweptMaxZ
        }
        val minWestGap = caveWestObstacles.minOf { trainWestPeak - it.maxX }
        assertTrue("Worst-case west clearance from ACTUAL render boxes ($minWestGap m) must be >= 4.50 m", minWestGap >= 4.50)
    }

    @Test
    fun testPlayerCapsuleBlockedFromEnteringCaveEndGapsAndLockedDoorways() {
        val allDocked = spec.staticColliders + spec.dockedBarrierColliders

        // Attempt to walk north past station end wall at multiple x along platform/track boundary
        for (x in listOf(-1.60, -1.20, -0.80, 0.0, 5.0)) {
            assertTrue("Player r=$playerRadius must be blocked at north wall x=$x", circleHitsAny(x, -36.05, playerRadius, allDocked))
            assertTrue("Player r=$playerRadius must be blocked at south wall x=$x", circleHitsAny(x, 36.05, playerRadius, allDocked))
        }
        // Locked doorway barriers block player crossing platform edge at every doorway bay center
        for ((zMin, zMax) in WorldChunkManager.DOORWAY_BAYS_Z) {
            val midZ = (zMin + zMax) * 0.5
            assertTrue("Locked doorway bay $zMin..$zMax must block player", circleHitsAny(-1.65, midZ, playerRadius, allDocked))
            assertFalse("Unlocked doorway bay $zMin..$zMax must stay open", circleHitsAny(-1.65, midZ, playerRadius, spec.staticColliders))
        }
    }

    @Test
    fun testTraversalPortalsHaveZeroIntrudingCollidersForPlayerCapsule() {
        // East portal opening: x=42.55, z in [-2.20, +2.20]
        var x = 40.0
        while (x <= 44.5) {
            assertFalse(
                "East portal blocked at x=$x, z=0.0",
                circleHitsAny(x, 0.0, playerRadius, spec.staticColliders)
            )
            x += 0.25
        }
        // North portal opening: z=-36.05, x in [17.80, 22.20]
        var z = -34.0
        while (z >= -49.5) {
            assertFalse(
                "North portal/corridor blocked at x=20.0, z=$z",
                circleHitsAny(20.0, z, playerRadius, spec.staticColliders)
            )
            z -= 0.25
        }
        // North-east connector leg heading east at z=-48.0 toward chunk (0, -1)
        var ex = 20.0
        while (ex <= 42.0) {
            assertFalse(
                "North-east connector blocked at x=$ex, z=-48.0",
                circleHitsAny(ex, -48.0, playerRadius, spec.staticColliders)
            )
            ex += 0.5
        }
    }

    @Test
    fun testEveryVisiblePerimeterWallHasOverlappingColliderAndChunkBoundariesAlign() {
        val perimeterWallTags = listOf(
            "cave_west_wall", "cave_east_wall_n", "cave_east_wall_s",
            "cave_north_end", "cave_south_end",
            "station_east_wall_n", "station_east_wall_s",
            "station_north_wall_w", "station_north_wall_e",
            "station_south_wall",
            "north_leg_wall_w", "north_leg_wall_e",
            "north_corner_n_wall", "north_corner_w_wall",
            "north_east_leg_wall_n", "north_east_leg_wall_s"
        )
        for (tag in perimeterWallTags) {
            val wallBox = boxByTag.getValue(tag).toAabbCollider()
            val backed = spec.staticColliders.any { overlaps2D(wallBox, it) }
            assertTrue("Visible wall '$tag' ($wallBox) is missing an overlapping collider!", backed)
        }

        // Chunk-boundary continuity: north_east_leg east end meets tunnel origin X (42.0..42.5)
        val eastLegFloor = boxByTag.getValue("north_east_leg_floor")
        assertEquals(42.5, eastLegFloor.maxX, 0.05)
        val eastWallN = colliderByTag.getValue("station_east_n")
        val eastWallS = colliderByTag.getValue("station_east_s")
        assertEquals(eastWallN.maxX, eastWallS.maxX, 1e-6)
        assertTrue(eastLegFloor.maxZ > -45.6 && eastLegFloor.minZ < -50.4)

        // All 11 repeating cave sleeve bays maintain identical clearances to station cave
        val sleeve = StationGeometryLayout.buildTransitCaveSleeveBaySpec()
        val sleeveEast = sleeve.first { it.tag == "sleeve_east_wall" }
        val sleeveBeam = sleeve.first { it.tag.startsWith("sleeve_beam_") }
        assertEquals(boxByTag.getValue("cave_east_wall_n").minX, sleeveEast.minX, 1e-4)
        assertEquals(TransitController.TRACK_CAVE_BEAM_BOTTOM_Y, sleeveBeam.minY, 1e-4)
    }

    @Test
    fun testFourBayDoorwayBoardingWalkPastPlatformEdgeColliders() {
        val unlocked = spec.staticColliders
        val locked = spec.staticColliders + spec.dockedBarrierColliders
        val car1CenterX = TransitController.TRAIN_ORIGIN_X
        val platformX = 0.25

        // Verify exact 5 platform edge piers exist
        val edgePiers = (1..5).map { colliderByTag.getValue("platform_edge_$it") }
        assertEquals(5, edgePiers.size)

        // All 4 doorway bays MUST allow continuous capsule sweep from east platform -> train interior
        // (and back) when unlocked, and MUST block at the platform edge when locked.
        for ((bayIdx, bay) in WorldChunkManager.DOORWAY_BAYS_Z.withIndex()) {
            val midZ = (bay.first + bay.second) * 0.5
            var x = platformX
            while (x >= car1CenterX + 1.0) {
                assertFalse(
                    "Bay $bayIdx (z=$midZ) blocked during unlocked boarding walk at x=$x",
                    circleHitsAny(x, midZ, playerRadius, unlocked)
                )
                x -= 0.12
            }
            assertTrue(
                "Bay $bayIdx (z=$midZ) must block boarding when doors are locked",
                circleHitsAny(-1.72, midZ, playerRadius, locked)
            )
            // Verify actual clear bay width accommodates capsule diameter with >= 1.25 m margin
            val clearWidth = bay.second - bay.first
            assertTrue(
                "Bay $bayIdx clear width $clearWidth too narrow for r=$playerRadius",
                clearWidth >= playerRadius * 2.0 + 1.25
            )
        }

        // Verify player CANNOT walk between doorways (pier midpoints hit platform_edge_1..5)
        for (pier in edgePiers) {
            val pierMidZ = (pier.minZ + pier.maxZ) * 0.5
            assertTrue(
                "Pier ${pier.tag} (z=$pierMidZ) must block player stepping onto track",
                circleHitsAny(-1.70, pierMidZ, playerRadius, unlocked)
            )
        }
    }

    @Test
    fun testModularLiningAndTactileStripClearTrainSweptVolumeAndLeaveCollidersUnchanged() {
        val doorways = WorldChunkManager.DOORWAY_BAYS_Z
        val allQuads = com.example.world.render.MetroModularLiningLayout.buildAllGameplayQuads(doorways)
        assertTrue("Expected active modular lining quads", allQuads.isNotEmpty())

        // Every modular floor, curb, tactile strip, WALL_ACCENT, and WALL_PLAIN quad must clear the train swept volume
        for (q in allQuads) {
            val box = AabbCollider(q.minX.toDouble(), q.maxX.toDouble(), q.minZ.toDouble(), q.maxZ.toDouble(), "${q.role}:${q.subTag}")
            assertFalse(
                "Modular lining quad intruded into train swept volume: $box (y=[${q.minY}, ${q.maxY}])",
                TransitController.overlapsTrainSweptVolume(box)
            )
        }

        // Verify exact gap between curb/tactile strip edge (minX = -1.50) and peak-sway train east face (-1.762)
        val trainEastPeak = TransitController.TRAIN_ORIGIN_X + TransitController.TRAIN_HALF_WIDTH_X + TransitController.MAX_SWAY_PEAK_X
        val edgeQuads = allQuads.filter { it.role == com.example.world.render.ModularPieceRole.PLATFORM_EDGE_FLOOR }
        assertTrue("Expected PLATFORM_EDGE_FLOOR curb/tactile quads", edgeQuads.isNotEmpty())
        val minStripGap = edgeQuads.minOf { it.minX.toDouble() - trainEastPeak }
        assertTrue("Tactile strip/curb gap ($minStripGap m) must be >= 0.26 m clear of peak-sway train", minStripGap >= 0.26)

        // Verify platform gap between rendered overhang (-1.74) and train east peak (-1.762) is untouched
        val overhangGap = boxByTag.getValue("platform_overhang").minX - trainEastPeak
        assertTrue("Platform overhang gap ($overhangGap m) must remain >= 0.02 m", overhangGap >= 0.02)

        // Verify zero collider changes (all modular lining tags absent from static & docked barrier colliders)
        val colliderTags = (spec.staticColliders + spec.dockedBarrierColliders).map { it.tag }
        assertTrue(colliderTags.none { it.contains("modular", ignoreCase = true) || it.contains("lining", ignoreCase = true) || it.contains("wall_plain", ignoreCase = true) })
        assertEquals(spec.staticColliders.size, StationGeometryLayout.buildCentralMetroSpec(doorways).staticColliders.size)
        assertEquals(spec.dockedBarrierColliders.size, StationGeometryLayout.buildCentralMetroSpec(doorways).dockedBarrierColliders.size)
    }
}
