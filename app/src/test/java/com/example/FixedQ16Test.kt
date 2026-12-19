package com.example

import com.example.world.blueprint.ChunkQ16
import com.example.world.blueprint.DistSqQ32
import com.example.world.blueprint.FixedQ16
import com.example.world.blueprint.GeologyCatalog
import com.example.world.blueprint.PointQ16
import com.example.world.blueprint.RegionCatalog
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.StratumSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FixedQ16Test {

    @Test
    fun testQ16ToMetersToQ16IsLosslessAndMetersToQ16HalfUnitBound() {
        val sampleRawValues = longArrayOf(
            0L, 1L, -1L, 32768L, -32768L, 65536L, -65536L,
            ChunkQ16.MAX_RAW, -ChunkQ16.MAX_RAW, 1234567L, -7654321L
        )
        for (raw in sampleRawValues) {
            val q = ChunkQ16(raw)
            val wx = q.toWorldMetersX()
            val wz = q.toWorldMetersZ()
            assertEquals("Q16->mX->Q16 must be lossless for $raw", raw, FixedQ16.worldMetersXToQ16(wx).raw)
            assertEquals("Q16->mZ->Q16 must be lossless for $raw", raw, FixedQ16.worldMetersZToQ16(wz).raw)
        }

        // Exact dyadic constants must round-trip with 0.0 error
        for (exactM in doubleArrayOf(42.5, -40.0, -2005.5, 2090.5, -2088.0, 2008.0, 20.5, 0.0)) {
            assertEquals(exactM, FixedQ16.q16ToWorldMetersX(FixedQ16.worldMetersXToQ16(exactM)), 0.0)
            assertEquals(exactM, FixedQ16.q16ToWorldMetersZ(FixedQ16.worldMetersZToQ16(exactM)), 0.0)
        }

        // Non-dyadic values (e.g. -3.90 m, 0.275 m, -19.7025 m) are bounded by half a Q16 unit (1/2048 m ≈ 0.4883 mm)
        val halfUnitM = 0.5 / FixedQ16.UNITS_PER_METER.toDouble()
        for (m in doubleArrayOf(-3.90, 0.275, -19.7025, 1.80, 1.79, 123.4567)) {
            val rtX = FixedQ16.q16ToWorldMetersX(FixedQ16.worldMetersXToQ16(m))
            val rtZ = FixedQ16.q16ToWorldMetersZ(FixedQ16.worldMetersZToQ16(m))
            assertTrue("mX->Q16->mX error ${abs(rtX - m)} > $halfUnitM", abs(rtX - m) <= halfUnitM + 1e-12)
            assertTrue("mZ->Q16->mZ error ${abs(rtZ - m)} > $halfUnitM", abs(rtZ - m) <= halfUnitM + 1e-12)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun testQ16RejectsOutOfEnvelopePositive() {
        ChunkQ16(ChunkQ16.MAX_RAW + 1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun testQ16RejectsOutOfEnvelopeNegative() {
        ChunkQ16(-ChunkQ16.MAX_RAW - 1L)
    }

    @Test
    fun testDistSqQ32AndOverflowSafeMulAndExtremeWarp() {
        val a = ChunkQ16.fromChunks(-1024)
        val b = ChunkQ16.fromChunks(1024)
        val d: DistSqQ32 = FixedQ16.distSqQ32(a, a, b, b)
        assertTrue("Max envelope distance squared must stay positive", d.raw > 0L)

        // Exact mul test: 2.5 * -4.0 = -10.0 chunks
        val p = ChunkQ16(ChunkQ16.SCALE * 2L + ChunkQ16.HALF_CHUNK)
        val q = ChunkQ16.fromChunks(-4)
        val prod = FixedQ16.mul(p, q)
        assertEquals(ChunkQ16.fromChunks(-10).raw, prod.raw)

        // Extreme warp determinism and boundedness
        val w1 = FixedQ16.domainWarpQ16(0x554E4B4EL, ChunkQ16.fromChunks(-32), ChunkQ16.fromChunks(31))
        val w2 = FixedQ16.domainWarpQ16(0x554E4B4EL, ChunkQ16.fromChunks(-32), ChunkQ16.fromChunks(31))
        assertEquals(w1, w2)
        assertTrue(abs(w1.x.raw - ChunkQ16.fromChunks(-32).raw) <= FixedQ16.MAX_WARP_OFFSET_Q16)
        assertTrue(abs(w1.z.raw - ChunkQ16.fromChunks(31).raw) <= FixedQ16.MAX_WARP_OFFSET_Q16)
    }

    @Test
    fun testPolygonBoundaryAndSegmentIntersection() {
        val square = listOf(
            PointQ16(ChunkQ16.fromChunks(0), ChunkQ16.fromChunks(0)),
            PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(0)),
            PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(2)),
            PointQ16(ChunkQ16.fromChunks(0), ChunkQ16.fromChunks(2))
        )
        assertTrue(FixedQ16.pointInPolygonQ16(ChunkQ16.fromChunkCenter(0), ChunkQ16.fromChunkCenter(0), square))
        assertTrue(FixedQ16.pointInPolygonQ16(ChunkQ16.fromChunkCenter(1), ChunkQ16.fromChunkCenter(1), square))
        assertFalse(FixedQ16.pointInPolygonQ16(ChunkQ16.fromChunkCenter(2), ChunkQ16.fromChunkCenter(1), square))
        assertFalse(FixedQ16.pointInPolygonQ16(ChunkQ16.fromChunkCenter(-1), ChunkQ16.fromChunkCenter(0), square))

        // Half-open shared seam: exactly one side owns x=2 boundary point
        val rightSquare = listOf(
            PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(0)),
            PointQ16(ChunkQ16.fromChunks(4), ChunkQ16.fromChunks(0)),
            PointQ16(ChunkQ16.fromChunks(4), ChunkQ16.fromChunks(2)),
            PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(2))
        )
        val seamPtX = ChunkQ16.fromChunks(2)
        val seamPtZ = ChunkQ16.fromChunks(1)
        val inLeft = FixedQ16.pointInPolygonQ16(seamPtX, seamPtZ, square)
        val inRight = FixedQ16.pointInPolygonQ16(seamPtX, seamPtZ, rightSquare)
        assertTrue("Exactly one polygon should own shared vertical seam", inLeft xor inRight)

        // Segment intersection
        val s1 = PointQ16(ChunkQ16.fromChunks(0), ChunkQ16.fromChunks(0))
        val s2 = PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(2))
        val s3 = PointQ16(ChunkQ16.fromChunks(0), ChunkQ16.fromChunks(2))
        val s4 = PointQ16(ChunkQ16.fromChunks(2), ChunkQ16.fromChunks(0))
        assertTrue(FixedQ16.segmentsIntersectQ16(s1, s2, s3, s4))
    }

    @Test
    fun testWorldToMapKmRoundTripDoublePrecision() {
        val pts = listOf(
            20.5 to 0.0,
            FixedQ16.WORLD_MIN_X to FixedQ16.WORLD_MIN_Z,
            FixedQ16.WORLD_MAX_X to FixedQ16.WORLD_MAX_Z,
            -3.90 to -19.7025,
            42.5 to -40.0
        )
        for ((wx, wz) in pts) {
            val km = FixedQ16.worldToMapKm(wx, wz)
            val (rx, rz) = FixedQ16.mapKmToWorldXZ(km.kmX, km.kmY)
            assertEquals(wx, rx, 1e-9)
            assertEquals(wz, rz, 1e-9)
        }
    }

    @Test
    fun testSubGate21RegionGeologyStrataSanity() {
        assertEquals(6, RegionCatalog.regions.size)
        assertEquals(8, GeologyCatalog.volumes.size)
        assertEquals(5, RenderTier.COUNT)
        assertTrue(StratumSystem.validateAll().isEmpty())
        assertEquals(6, StratumSystem.activeConnections.size)

        // Overlap precedence: CLASS_D overrides CLASS_B in shear zone
        val shearSample = GeologyCatalog.sampleGeology(-10, 8, 300)
        assertTrue("Shear zone must resolve CLASS_D_UNSTABLE", shearSample.stability.severityRank == 4)
        assertTrue("Contact between limestone dome and shale shear should flag transition", shearSample.isContactTransition)
    }
}
