package com.example

import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprintGenerator
import com.example.world.query.DeceptionType
import com.example.world.query.GridCellCoord
import com.example.world.query.PathResult
import com.example.world.query.SpatialDeceptionHook
import com.example.world.query.WorldQueryService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue

class WorldQueryServiceTest {

    private fun makeBlueprint() =
        WorldBlueprintGenerator.generate(WorldBlueprintGenerator.DEFAULT_PERSISTENT_WORLD_SEED)

    @Test
    fun testQueriesWalkabilityLosNoiseAndBoardingVolumes() {
        val bp = makeBlueprint()
        val q = WorldQueryService(bp)

        assertEquals("CENTRAL_METRO_CORE", q.regionAt(0, 0).id)
        assertEquals("CENTRAL_METRO_STATION", q.landmarkAt(RenderTier.T1, 0, 0)?.id)
        assertEquals("CENTRAL_METRO_STATION", q.nearestSafeZone(25.0, 4.0))
        assertTrue(q.activeEntityAnchors(RenderTier.T1).size >= 6)

        val a = GridCellCoord(RenderTier.T1, 0, 0, 0, 0)
        val b = GridCellCoord(RenderTier.T1, 0, 0, 3, 0)
        assertTrue(q.lineOfSightClear(a, b))
        assertFalse(q.lineOfSightClear(a, b, closedDoorKeys = setOf("0_0_2_0")))

        // Cross-tier LOS must be false
        assertFalse(q.lineOfSightClear(a, GridCellCoord(RenderTier.T2, 0, 0, 3, 0)))

        // Opening a door strictly reduces noise attenuation
        val loudOpen = q.sampleNoiseAttenuation(a, b, closedDoorKeys = emptySet())
        val quietClosed = q.sampleNoiseAttenuation(a, b, closedDoorKeys = setOf("0_0_2_0"))
        assertTrue("Closed door ($quietClosed) must attenuate more than open ($loudOpen)", quietClosed > loudOpen)

        // Boarding volume check uses verified R46 doorway bay 3 (-4.986..-3.425) and docked gap (-1.74 - (-1.8929) = 0.1529 m)
        val inside = q.boardingVolumeCheck(-1.75, -4.0, trainOriginZ = 0.0)
        assertTrue(inside.insideBoardingZone)
        assertEquals(0.1529, inside.platformGapMeters, 1e-4)
        assertFalse(q.boardingVolumeCheck(10.0, 0.0, trainOriginZ = 0.0).insideBoardingZone)
    }

    @Test
    fun testAStarDeterminismAndOptimalityVsDijkstra() {
        val bp = makeBlueprint()
        val q = WorldQueryService(bp)
        val start = GridCellCoord(RenderTier.T1, 0, 0, 0, 1)
        val goal = GridCellCoord(RenderTier.T1, 1, 0, 2, 3)
        val closed = setOf("0_0_2_1", "0_0_2_2", "1_0_0_2")

        val p1 = q.findPathAStar(start, goal, closedDoorKeys = closed)
        val p2 = q.findPathAStar(start, goal, closedDoorKeys = closed)
        assertTrue(p1 is PathResult.Found)
        assertEquals(p1, p2)

        val aStarCost = (p1 as PathResult.Found).totalCost
        val dijkstraCost = bruteForceDijkstraCost(q, start, goal, closed)
        assertEquals("A* cost must equal optimal Dijkstra cost", dijkstraCost, aStarCost)

        // Tight budget triggers typed BudgetExceeded instead of hanging
        val capped = q.findPathAStar(start, GridCellCoord(RenderTier.T1, 4, 4, 0, 0), maxExpansions = 10)
        assertTrue(capped is PathResult.BudgetExceeded)

        // Macro route resolves across RouteGraph
        val macro = q.planMacroRoute("CENTRAL_METRO_STATION", "BUNKER_GATE", allowRestricted = false)
        assertTrue(macro != null && macro.first() == "CENTRAL_METRO_STATION" && macro.last() == "BUNKER_GATE")
    }

    @Test
    fun testDeceptionApplyAndByteIdenticalRollback() {
        val bp = makeBlueprint()
        val hook = SpatialDeceptionHook(expeditionSeed = 0x13572468L, blueprint = bp)
        val q = WorldQueryService(bp, deceptionHook = hook)
        val beforeDigest = q.stateDigestForTest()
        val beforeFp = bp.fingerprintSha256

        // Apply deterministic candidates plus explicit local deception on neighborhood
        val candidates = hook.generateCandidates(6)
        assertEquals(6, candidates.size)
        val localBlocker = com.example.world.query.DeceptionEvent(
            id = "dec_test_local",
            type = DeceptionType.PHANTOM_BULKHEAD_SHUTTER,
            tier = RenderTier.T1,
            cx = 2, cz = 2, gx = 3, gz = 3
        )
        assertTrue(hook.apply(localBlocker))
        for (c in candidates) hook.apply(c)
        assertNotEquals("Active deception should change query digest", beforeDigest, q.stateDigestForTest())

        // Rollback everything -> byte-identical to original world and untouched persistent blueprint fingerprint
        hook.rollbackAll()
        assertEquals(beforeDigest, q.stateDigestForTest())
        assertEquals(beforeFp, bp.fingerprintSha256)
    }

    private fun bruteForceDijkstraCost(
        q: WorldQueryService,
        start: GridCellCoord,
        goal: GridCellCoord,
        closed: Set<String>
    ): Int {
        data class Node(val gx: Int, val gz: Int, val cost: Int)
        val pq = PriorityQueue<Node>(compareBy<Node> { it.cost })
        val dist = LinkedHashMap<Int, Int>()
        pq.add(Node(start.globalX(), start.globalZ(), 0))
        dist[start.flatCellIndex()] = 0
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            val cIdx = cur.gz * 256 + cur.gx
            if (cIdx == goal.flatCellIndex()) return cur.cost
            if (cur.cost > (dist[cIdx] ?: Int.MAX_VALUE)) continue
            for (d in dirs) {
                val nx = cur.gx + d[0]
                val nz = cur.gz + d[1]
                if (nx !in (start.globalX() - 24)..(goal.globalX() + 24)) continue
                if (nz !in (start.globalZ() - 24)..(goal.globalZ() + 24)) continue
                val cx = -32 + nx / 4
                val cz = -32 + nz / 4
                if (!q.isWalkable(start.tier, cx, cz, nx % 4, nz % 4, closed)) continue
                val nIdx = nz * 256 + nx
                if (cur.cost + 1 < (dist[nIdx] ?: Int.MAX_VALUE)) {
                    dist[nIdx] = cur.cost + 1
                    pq.add(Node(nx, nz, cur.cost + 1))
                }
            }
        }
        return -1
    }
}
