package com.example

import com.example.world.CardinalSide
import com.example.world.CellArchetype
import com.example.world.ChunkCoord
import com.example.world.ChunkLayout
import com.example.world.ChunkLayoutGenerator
import com.example.world.DistrictType
import com.example.world.EdgeAxis
import com.example.world.TunnelCellLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests (Tests A-H) validating deterministic cross-chunk edge connectivity,
 * negative and large coordinates, generation order independence, seed determinism,
 * internal cell reachability, station/track-cave exclusion, and 7x7 streaming regeneration.
 */
class ChunkLayoutGeneratorTest {

    private val testSeeds = listOf(
        0x554E4B4EL,
        0x13572468L,
        -9876543210123L,
        42L,
        Long.MAX_VALUE xor 0xCAFEBABEL
    )

    // Test A: Shared Edge Agreement (E<->W and N<->S across all 4 slots over positive and negative chunk pairs)
    @Test
    fun testA_sharedEdgeAgreement_acrossAllSlotsAndNeighbors() {
        for (seed in testSeeds) {
            for (cx in -4..4) {
                for (cz in -4..4) {
                    val center = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed)
                    val east = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx + 1, cz), seed)
                    val south = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz + 1), seed)

                    for (slot in 0 until ChunkLayoutGenerator.GRID_DIM) {
                        assertEquals(
                            "East/West mismatch at ($cx,$cz)<->(${cx + 1},$cz) slot=$slot seed=$seed",
                            center.eastPortals[slot],
                            east.westPortals[slot]
                        )
                        assertEquals(
                            "South/North mismatch at ($cx,$cz)<->($cx,${cz + 1}) slot=$slot seed=$seed",
                            center.southPortals[slot],
                            south.northPortals[slot]
                        )

                        // Verify cell-level border flags match chunk border arrays
                        val cEastCell = center.getCell(ChunkLayoutGenerator.GRID_DIM - 1, slot)
                        val eWestCell = east.getCell(0, slot)
                        if (ChunkLayoutGenerator.isPinnedStationPortalEdge(EdgeAxis.EAST_WEST, cx, cz, slot)) {
                            assertTrue("Pinned station portal must be open", center.eastPortals[slot])
                            assertTrue("Station-side boundary cell must remain excluded", cEastCell.isExcluded)
                            assertFalse("Station-side boundary cell must not emit duplicate tunnel", cEastCell.isActive)
                            assertTrue("Tunnel-side portal cell must be active", eWestCell.isActive)
                            assertTrue("Tunnel-side portal cell must have openW=true", eWestCell.openW)
                        } else {
                            assertEquals(cEastCell.openE, eWestCell.openW)
                            if (center.eastPortals[slot]) {
                                assertTrue("Active east portal cell must be active", cEastCell.isActive)
                                assertTrue("Active west neighbor cell must be active", eWestCell.isActive)
                                assertTrue("Cell openE must match eastPortals", cEastCell.openE)
                                assertTrue("Cell openW must match westPortals", eWestCell.openW)
                            }
                        }

                        val cSouthCell = center.getCell(slot, ChunkLayoutGenerator.GRID_DIM - 1)
                        val sNorthCell = south.getCell(slot, 0)
                        assertEquals(cSouthCell.openS, sNorthCell.openN)
                        if (center.southPortals[slot]) {
                            assertTrue("Active south portal cell must be active", cSouthCell.isActive)
                            assertTrue("Active north neighbor cell must be active", sNorthCell.isActive)
                            assertTrue("Cell openS must match southPortals", cSouthCell.openS)
                            assertTrue("Cell openN must match northPortals", sNorthCell.openN)
                        }
                    }
                }
            }
        }
    }

    // Test B: Negative Coordinates & Station/Track-Cave Exclusions (including (0,0), (-1,0), (0,-1), (-1,-1), (-3,-2), (2,-3))
    @Test
    fun testB_negativeCoordinatesAndStationExclusions() {
        val criticalCoords = listOf(
            ChunkCoord(0, 0),
            ChunkCoord(-1, 0),
            ChunkCoord(0, -1),
            ChunkCoord(-1, -1),
            ChunkCoord(-3, -2),
            ChunkCoord(2, -3)
        )

        for (seed in testSeeds) {
            for (coord in criticalCoords) {
                val layout = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
                for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                        val cell = layout.getCell(gx, gz)
                        if (cell.isExcluded) {
                            assertFalse("Excluded cell must never be active at $coord ($gx,$gz)", cell.isActive)
                            assertFalse(cell.openN)
                            assertFalse(cell.openS)
                            assertFalse(cell.openW)
                            assertFalse(cell.openE)
                        }
                        if (cell.isActive) {
                            assertNoStationOverlap(cell)
                        }
                    }
                }
            }

            // Chunk(-1, 0) sits completely inside the Station / Track-Cave exclusion footprint
            val behindStation = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(-1, 0), seed)
            for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    assertTrue(
                        "Chunk(-1,0) cell ($gx,$gz) should be excluded",
                        behindStation.getCell(gx, gz).isExcluded
                    )
                    assertFalse(behindStation.getCell(gx, gz).isActive)
                }
            }

            // East Portal: Chunk(0,0) cell (0,2) must have openW = true across every seed
            val chunk00 = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, 0), seed)
            val eastPortalCell = chunk00.getCell(0, 2)
            assertTrue(chunk00.westPortals[2])
            assertTrue(eastPortalCell.isActive)
            assertTrue(eastPortalCell.openW)
            assertEquals(42.5, chunk00.chunkOriginX, 1e-6)
            assertEquals(0.0, eastPortalCell.worldCenterZ, 1e-6)

            // North Portal wrapped exit: Chunk(0,-1) cell (0,3) must have openW = true and connect South to (0,0)
            val chunk0M1 = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, -1), seed)
            val northPortalCell = chunk0M1.getCell(0, 3)
            assertTrue(chunk0M1.westPortals[3])
            assertTrue(northPortalCell.isActive)
            assertTrue(northPortalCell.openW)
            assertTrue(northPortalCell.openS)
            assertTrue(chunk00.northPortals[0])
            assertTrue(chunk00.getCell(0, 0).openN)
            assertEquals(-48.0, northPortalCell.worldCenterZ, 1e-6)

            // Symmetry check on canonical edge resolver for negative coords
            val ewLeft = ChunkLayoutGenerator.getSharedEdgePortal(seed, EdgeAxis.EAST_WEST, -3, -2, 1)
            val ewKeyA = ChunkLayoutGenerator.canonicalKeyForEastWest(-3, -2, -2, 1)
            val ewKeyB = ChunkLayoutGenerator.canonicalKeyForEastWest(-2, -3, -2, 1)
            assertEquals(ewKeyA, ewKeyB)
            assertEquals(
                ewLeft,
                ChunkLayoutGenerator.getSharedEdgePortal(seed, ewKeyB.axis, ewKeyB.canonicalX, ewKeyB.canonicalZ, ewKeyB.slotIndex)
            )
        }
    }

    // Test C: Generation Order Independence (forward vs reversed 7x7 sweep & swapped A/B calls)
    @Test
    fun testC_generationOrderIndependence() {
        val forwardCoords = ArrayList<ChunkCoord>(49)
        for (cx in -3..3) {
            for (cz in -3..3) {
                forwardCoords.add(ChunkCoord(cx, cz))
            }
        }

        for (seed in testSeeds) {
            val forwardMap = HashMap<ChunkCoord, ChunkLayout>(49)
            for (coord in forwardCoords) {
                forwardMap[coord] = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
            }

            val reverseMap = HashMap<ChunkCoord, ChunkLayout>(49)
            for (coord in forwardCoords.asReversed()) {
                reverseMap[coord] = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
            }

            for (coord in forwardCoords) {
                assertEquals(
                    "Order dependency detected at $coord seed=$seed",
                    forwardMap.getValue(coord),
                    reverseMap.getValue(coord)
                )
            }

            // Explicit swapped neighbor generation check across East/West and North/South borders
            val bThenA_east = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, 0), seed)
            val bThenA_west = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(-1, 0), seed)
            assertEquals(bThenA_west.eastPortals.toList(), bThenA_east.westPortals.toList())
        }
    }

    // Test D: Seed Determinism
    @Test
    fun testD_seedDeterminism() {
        val coords = listOf(
            ChunkCoord(0, 0),
            ChunkCoord(0, -1),
            ChunkCoord(1, 2),
            ChunkCoord(-2, -3),
            ChunkCoord(5, -4)
        )
        for (seed in testSeeds) {
            for (coord in coords) {
                val first = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
                val second = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
                val third = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
                assertEquals(first, second)
                assertEquals(second, third)
                assertEquals(first.lightFixtureAnchors, second.lightFixtureAnchors)
            }
        }
    }

    // Test E: Different World Seeds produce distinct layouts while staying deterministic per seed
    @Test
    fun testE_differentWorldSeedsProduceDistinctLayouts() {
        val seedA = 0x554E4B4EL
        val seedB = 0x13572468L
        val seedC = -9876543210123L

        val probeCoords = listOf(
            ChunkCoord(1, 0),
            ChunkCoord(1, 1),
            ChunkCoord(2, -1),
            ChunkCoord(-2, 2),
            ChunkCoord(3, 3)
        )

        var diffsAB = 0
        var diffsBC = 0
        for (coord in probeCoords) {
            val layoutA = ChunkLayoutGenerator.generateChunkLayout(coord, seedA)
            val layoutB = ChunkLayoutGenerator.generateChunkLayout(coord, seedB)
            val layoutC = ChunkLayoutGenerator.generateChunkLayout(coord, seedC)
            if (layoutA != layoutB) diffsAB++
            if (layoutB != layoutC) diffsBC++
            assertEquals(layoutA, ChunkLayoutGenerator.generateChunkLayout(coord, seedA))
            assertEquals(layoutB, ChunkLayoutGenerator.generateChunkLayout(coord, seedB))
        }
        assertTrue("Distinct seeds must generate varied chunk topologies", diffsAB >= 3 && diffsBC >= 3)
        assertNotEquals(
            ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(2, 2), seedA),
            ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(2, 2), seedB)
        )
    }

    // Test F: Internal Reachability (no isolated 1-cell border pockets + East/North portal reachability into network)
    @Test
    fun testF_internalReachabilityAndNoIsolatedPockets() {
        for (seed in testSeeds) {
            for (cx in -3..3) {
                for (cz in -3..3) {
                    val coord = ChunkCoord(cx, cz)
                    val layout = ChunkLayoutGenerator.generateChunkLayout(coord, seed)
                    assertTrue("Required portals must be reachable in $coord", layout.allRequiredPortalsReachable)

                    // Verify every active cell is connected inside its chunk (component size >= 2 unless physically isolated single valid cell)
                    for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                        for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                            val cell = layout.getCell(gx, gz)
                            if (!cell.isActive) continue
                            val hasPortal = (gz == 0 && layout.northPortals[gx]) ||
                                (gz == ChunkLayoutGenerator.GRID_DIM - 1 && layout.southPortals[gx]) ||
                                (gx == 0 && layout.westPortals[gz]) ||
                                (gx == ChunkLayoutGenerator.GRID_DIM - 1 && layout.eastPortals[gz])

                            if (hasPortal) {
                                val reachable = bfsCells(layout, gx, gz)
                                var nonExcludedCount = 0
                                for (ax in 0 until ChunkLayoutGenerator.GRID_DIM) {
                                    for (az in 0 until ChunkLayoutGenerator.GRID_DIM) {
                                        if (!layout.getCell(ax, az).isExcluded) nonExcludedCount++
                                    }
                                }
                                if (nonExcludedCount >= 2) {
                                    assertTrue(
                                        "Border portal cell ($gx,$gz) in $coord is an isolated 1-cell pocket!",
                                        reachable.size >= 2
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Explicit cross-chunk path from Station East Portal (0,0)[0,2] to North Portal exit (0,-1)[0,3]
            val c00 = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, 0), seed)
            val c0M1 = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, -1), seed)
            val c00ReachableFromEast = bfsCells(c00, 0, 2)
            assertTrue("East Portal must reach north spine cell (0,0) in Chunk(0,0)", (0 to 0) in c00ReachableFromEast)
            assertTrue("Chunk(0,0) north portal slot 0 must link to Chunk(0,-1)", c00.northPortals[0] && c0M1.southPortals[0])
            val c0M1ReachableFromSouth = bfsCells(c0M1, 0, 3)
            assertTrue("North Portal cell (0,3) in Chunk(0,-1) must connect to spine", (0 to 0) in c0M1ReachableFromSouth)
        }
    }

    // Test G: Large-Coordinate Stress Test (multi-kilometer coordinates +-32, +-100, +-500)
    @Test
    fun testG_largeCoordinateStressTest() {
        val farBases = listOf(
            ChunkCoord(32, 32),
            ChunkCoord(-32, -32),
            ChunkCoord(100, -100),
            ChunkCoord(-100, 100),
            ChunkCoord(500, 500),
            ChunkCoord(-500, -500)
        )

        for (seed in listOf(testSeeds[0], testSeeds[2])) {
            for (base in farBases) {
                val a = ChunkLayoutGenerator.generateChunkLayout(base, seed)
                val east = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(base.cx + 1, base.cz), seed)
                val south = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(base.cx, base.cz + 1), seed)
                val west = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(base.cx - 1, base.cz), seed)
                val north = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(base.cx, base.cz - 1), seed)

                for (slot in 0 until ChunkLayoutGenerator.GRID_DIM) {
                    assertEquals(a.eastPortals[slot], east.westPortals[slot])
                    assertEquals(a.westPortals[slot], west.eastPortals[slot])
                    assertEquals(a.southPortals[slot], south.northPortals[slot])
                    assertEquals(a.northPortals[slot], north.southPortals[slot])
                }

                // Order invariance at multi-km coordinates
                val aAgain = ChunkLayoutGenerator.generateChunkLayout(base, seed)
                assertEquals(a, aAgain)
                assertTrue(a.allRequiredPortalsReachable)
            }
        }
    }

    // Test H: Streaming Regeneration & Neighborhood Audit
    @Test
    fun testH_streamingRegenerationAndNeighborhoodAudit() {
        val audit = ChunkLayoutGenerator.verifyNeighborhood(seeds = testSeeds, radius = 3)
        assertEquals("Expected 0 edge mismatches across 7x7 neighborhood", 0, audit.edgeMismatches)
        assertEquals("Expected 0 station/track-cave intrusions", 0, audit.stationWallIntrusions)
        assertTrue("East station portal must be connected", audit.eastPortalConnected)
        assertTrue("North station portal must be connected", audit.northPortalConnected)
        assertTrue("Neighborhood generation must be order invariant", audit.orderInvariant)
        assertTrue("All required portals must be reachable", audit.allPortalsReachable)
        assertTrue(audit.isHealthy)

        // Simulate player moving far east (+3 chunks), unloading Station vicinity chunks, and walking back
        val activeWindow = HashMap<ChunkCoord, ChunkLayout>()
        val seed = testSeeds[0]
        for (cx in -1..1) for (cz in -1..1) {
            val c = ChunkCoord(cx, cz)
            activeWindow[c] = ChunkLayoutGenerator.generateChunkLayout(c, seed)
        }
        val original00 = activeWindow.getValue(ChunkCoord(0, 0))
        val original0M1 = activeWindow.getValue(ChunkCoord(0, -1))

        // Unload around station by shifting streaming window to (4, 0)
        activeWindow.clear()
        for (cx in 3..5) for (cz in -1..1) {
            val c = ChunkCoord(cx, cz)
            activeWindow[c] = ChunkLayoutGenerator.generateChunkLayout(c, seed)
        }

        // Return to (0, 0) and regenerate unloaded chunks: must match bit-for-bit
        activeWindow.clear()
        for (cx in 1 downTo -1) for (cz in 1 downTo -1) {
            val c = ChunkCoord(cx, cz)
            activeWindow[c] = ChunkLayoutGenerator.generateChunkLayout(c, seed)
        }
        assertEquals(original00, activeWindow.getValue(ChunkCoord(0, 0)))
        assertEquals(original0M1, activeWindow.getValue(ChunkCoord(0, -1)))
    }

    // Test I: Stage 2 CHAMBER_2X2 carve-outs stay clear of exclusions/entry cells and preserve reachability
    @Test
    fun testI_chamber2x2ExclusionsAndReachability() {
        var chamberCount = 0
        var totalEligible = 0

        for (seed in testSeeds) {
            for (cx in -5..5) {
                for (cz in -5..5) {
                    val layout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed)
                    val chamber = layout.chamber2x2
                    if (cx != -1 || cz != 0) totalEligible++
                    if (chamber != null) {
                        chamberCount++
                        assertTrue(chamber.baseGx in 0..2)
                        assertTrue(chamber.baseGz in 0..2)
                        // Never overwrite station East (0,0)[0,2] or North (0,-1)[0,3] entry cells
                        if (cx == 0 && cz == 0) {
                            assertFalse(chamber.baseGx == 0 && chamber.baseGz >= 1)
                        }
                        if (cx == 0 && cz == -1) {
                            assertFalse(chamber.baseGx == 0 && chamber.baseGz == 2)
                        }
                        for (gx in chamber.baseGx..chamber.baseGx + 1) {
                            for (gz in chamber.baseGz..chamber.baseGz + 1) {
                                val cell = layout.getCell(gx, gz)
                                assertFalse("2x2 chamber must never touch excluded cell", cell.isExcluded)
                                assertTrue("2x2 chamber cells must be active", cell.isActive)
                                assertEquals(CellArchetype.CHAMBER_2X2, cell.archetype)
                                assertNoStationOverlap(cell)
                            }
                        }
                        // All 4 chamber cells must be mutually connected inside the hall
                        val reach = bfsCells(layout, chamber.baseGx, chamber.baseGz)
                        assertTrue((chamber.baseGx + 1 to chamber.baseGz) in reach)
                        assertTrue((chamber.baseGx to chamber.baseGz + 1) in reach)
                        assertTrue((chamber.baseGx + 1 to chamber.baseGz + 1) in reach)
                    }
                    assertTrue(layout.allRequiredPortalsReachable)
                }
            }
        }
        assertTrue("Expected realistic chamber frequency (~10-35%), got $chamberCount / $totalEligible", chamberCount in (totalEligible / 10)..(totalEligible * 2 / 5))
    }

    // Test J: Stage 2 LOCKED_BLAST_DOOR placement never disconnects required border portals or spine
    @Test
    fun testJ_lockedDoorsPreserveUnlockedConnectivity() {
        var totalLockedDoors = 0
        val seenIds = HashSet<String>()

        for (seed in testSeeds) {
            for (cx in -4..4) {
                for (cz in -4..4) {
                    val layout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed)
                    assertTrue(
                        "Locked blast doors broke unlocked portal connectivity at ${layout.coord} seed=$seed",
                        ChunkLayoutGenerator.verifyUnlockedPortalConnectivity(layout)
                    )
                    for (door in layout.lockedDoors) {
                        totalLockedDoors++
                        assertTrue(door.isLocked)
                        val cA = layout.getCell(door.gx, door.gz)
                        val cB = if (door.axis == EdgeAxis.EAST_WEST) {
                            layout.getCell(door.gx + 1, door.gz)
                        } else {
                            layout.getCell(door.gx, door.gz + 1)
                        }
                        assertFalse("Locked door must never sit on spine", cA.isSpine || cB.isSpine)
                        assertNotEquals(CellArchetype.CHAMBER_2X2, cA.archetype)
                        assertNotEquals(CellArchetype.CHAMBER_2X2, cB.archetype)
                        if (seed == testSeeds[0]) {
                            assertTrue("Locked doorId must be globally unique: ${door.doorId}", seenIds.add(door.doorId))
                        }
                    }
                }
            }
        }
        assertTrue("Expected deterministic locked doors across explored chunks", totalLockedDoors > 10)
    }

    // Test K: Cohesive macro-districts and deterministic props/stairwells across forward/reversed sweeps
    @Test
    fun testK_districtsAndDeterministicProps() {
        val seenDistricts = HashSet<DistrictType>()
        for (seed in testSeeds) {
            // Station entry chunks are always pinned to ABANDONED_METRO
            assertEquals(DistrictType.ABANDONED_METRO, ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, 0), seed).district)
            assertEquals(DistrictType.ABANDONED_METRO, ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(0, -1), seed).district)

            val coords = ArrayList<ChunkCoord>()
            for (cx in -6..6) for (cz in -6..6) coords.add(ChunkCoord(cx, cz))
            val forward = coords.associateWith { ChunkLayoutGenerator.generateChunkLayout(it, seed) }
            val reversed = coords.asReversed().associateWith { ChunkLayoutGenerator.generateChunkLayout(it, seed) }

            for (c in coords) {
                val f = forward.getValue(c)
                val r = reversed.getValue(c)
                assertEquals("District mismatch across order", f.district, r.district)
                assertEquals("Props mismatch across order", f.props, r.props)
                assertEquals("Stairwells mismatch across order", f.stairwellStubs, r.stairwellStubs)
                assertEquals("Locked doors mismatch across order", f.lockedDoors, r.lockedDoors)
                seenDistricts.add(f.district)
            }
        }
        assertEquals(3, seenDistricts.size)
        assertTrue(DistrictType.ABANDONED_METRO in seenDistricts)
        assertTrue(DistrictType.FLOODED_MAINTENANCE in seenDistricts)
        assertTrue(DistrictType.DEEP_BUNKER in seenDistricts)
    }

    // Test L: Stairwell stubs and maintenance alcoves always sit on closed sides within cell bounds
    @Test
    fun testL_stairwellsAndAlcovesRespectClosedSides() {
        var stairCount = 0
        var alcoveCount = 0
        for (seed in testSeeds) {
            for (cx in -4..4) {
                for (cz in -4..4) {
                    val layout = ChunkLayoutGenerator.generateChunkLayout(ChunkCoord(cx, cz), seed)
                    for (stair in layout.stairwellStubs) {
                        stairCount++
                        val cell = layout.getCell(stair.gx, stair.gz)
                        assertEquals(CellArchetype.STAIRWELL_STUB, cell.archetype)
                        val isSideClosed = when (stair.side) {
                            CardinalSide.NORTH -> !cell.openN
                            CardinalSide.SOUTH -> !cell.openS
                            CardinalSide.WEST -> !cell.openW
                            CardinalSide.EAST -> !cell.openE
                        }
                        assertTrue("Stairwell stub must sit on a closed wall", isSideClosed)
                    }
                    for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
                        for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                            val cell = layout.getCell(gx, gz)
                            if (cell.archetype == CellArchetype.MAINTENANCE_ALCOVE) {
                                alcoveCount++
                                val side = cell.alcoveSide
                                assertTrue(side != null)
                                val isSideClosed = when (side!!) {
                                    CardinalSide.NORTH -> !cell.openN
                                    CardinalSide.SOUTH -> !cell.openS
                                    CardinalSide.WEST -> !cell.openW
                                    CardinalSide.EAST -> !cell.openE
                                }
                                assertTrue("Maintenance alcove must sit on a closed wall", isSideClosed)
                            }
                        }
                    }
                }
            }
        }
        assertTrue("Expected deterministic stairwell stubs", stairCount > 5)
        assertTrue("Expected deterministic maintenance alcoves", alcoveCount > 10)
    }

    private fun bfsCells(layout: ChunkLayout, startX: Int, startZ: Int): Set<Pair<Int, Int>> {
        val start = layout.getCell(startX, startZ)
        if (!start.isActive) return emptySet()
        val visited = HashSet<Pair<Int, Int>>()
        val queue = ArrayDeque<Pair<Int, Int>>()
        visited.add(startX to startZ)
        queue.addLast(startX to startZ)

        while (queue.isNotEmpty()) {
            val (gx, gz) = queue.removeFirst()
            val cell = layout.getCell(gx, gz)
            if (gz > 0 && cell.openN) {
                val n = layout.getCell(gx, gz - 1)
                if (n.isActive && n.openS && visited.add(gx to gz - 1)) queue.addLast(gx to gz - 1)
            }
            if (gz < ChunkLayoutGenerator.GRID_DIM - 1 && cell.openS) {
                val s = layout.getCell(gx, gz + 1)
                if (s.isActive && s.openN && visited.add(gx to gz + 1)) queue.addLast(gx to gz + 1)
            }
            if (gx > 0 && cell.openW) {
                val w = layout.getCell(gx - 1, gz)
                if (w.isActive && w.openE && visited.add(gx - 1 to gz)) queue.addLast(gx - 1 to gz)
            }
            if (gx < ChunkLayoutGenerator.GRID_DIM - 1 && cell.openE) {
                val e = layout.getCell(gx + 1, gz)
                if (e.isActive && e.openW && visited.add(gx + 1 to gz)) queue.addLast(gx + 1 to gz)
            }
        }
        return visited
    }

    private fun assertNoStationOverlap(cell: TunnelCellLayout) {
        val half = ChunkLayoutGenerator.CELL_SIZE * 0.5
        val x0 = cell.worldCenterX - half
        val x1 = cell.worldCenterX + half
        val z0 = cell.worldCenterZ - half
        val z1 = cell.worldCenterZ + half

        fun overlaps(bx0: Double, bx1: Double, bz0: Double, bz1: Double): Boolean =
            x1 > bx0 && x0 < bx1 && z1 > bz0 && z0 < bz1

        assertFalse(
            "Cell (${cell.gx},${cell.gz}) overlaps Station footprint",
            overlaps(
                ChunkLayoutGenerator.STATION_MIN_X, ChunkLayoutGenerator.STATION_MAX_X,
                ChunkLayoutGenerator.STATION_MIN_Z, ChunkLayoutGenerator.STATION_MAX_Z
            )
        )
        assertFalse(
            "Cell (${cell.gx},${cell.gz}) overlaps Track Cave footprint",
            overlaps(
                ChunkLayoutGenerator.TRACK_CAVE_MIN_X, ChunkLayoutGenerator.TRACK_CAVE_MAX_X,
                ChunkLayoutGenerator.TRACK_CAVE_MIN_Z, ChunkLayoutGenerator.TRACK_CAVE_MAX_Z
            )
        )
        assertFalse(
            "Cell (${cell.gx},${cell.gz}) overlaps North Annex footprint",
            overlaps(
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_X, ChunkLayoutGenerator.NORTH_ANNEX_MAX_X,
                ChunkLayoutGenerator.NORTH_ANNEX_MIN_Z, ChunkLayoutGenerator.NORTH_ANNEX_MAX_Z
            )
        )
    }
}
