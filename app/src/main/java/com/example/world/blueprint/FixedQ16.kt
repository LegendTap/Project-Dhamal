package com.example.world.blueprint

import java.util.Locale

/**
 * Overflow-safe chunk-unit Q16.16 fixed-point geometry and integer-only spatial math.
 *
 * Units & Overflow Budget (Java 11 compatible, zero android.* / Filament / trig / sqrt):
 * - 1 chunk = 64.0 m = 65,536 Q16 units (2^16).
 * - 1 Q16 unit = 64.0 / 65,536.0 = 1/1024 m (~0.9765625 mm).
 * - Valid chunk coordinate envelope: |chunk| <= 1,024 => |raw| <= 67,108,864 (2^26).
 * - Squared difference in Q16: |dx| <= 2 * 2^26 = 2^27 => dx*dx <= 2^54 (fits comfortably inside signed Long 2^63-1).
 * - Sum of two squared differences (dx^2 + dz^2) <= 2^55 (headroom >= 256x at max envelope, >230,000x at 4 km map).
 * - Polygon ray-casting cross products use exact integer math: |px - x1| <= 2^27, |dz| <= 2^27 => product <= 2^54.
 *
 * Rounding Rules:
 * - Q16 -> metres -> Q16 is EXACT (lossless for all representable Q16 values).
 * - metres -> Q16 -> metres rounds half-away-from-zero to the nearest 1/1024 m (max error 0.5/1024 m ≈ 0.488 mm).
 * - Pinned dyadic constants (42.5, -40.0, 64.0) are exact in both binary Double and Q16.16.
 *
 * Polygon Boundary Rule:
 * - Chunk membership is evaluated at the chunk center (cx + 0.5, cz + 0.5) => Q16 (cx*65536 + 32768, cz*65536 + 32768).
 * - Half-open vertical edge rule: (z1 > pz) != (z2 > pz) matching Python validate_atlas.py identically.
 */
@JvmInline
value class ChunkQ16(val raw: Long) : Comparable<ChunkQ16> {
    init {
        require(raw in -MAX_RAW..MAX_RAW) {
            "ChunkQ16 out of safe envelope [-$MAX_RAW, $MAX_RAW]: $raw"
        }
    }

    override fun compareTo(other: ChunkQ16): Int = raw.compareTo(other.raw)

    fun toChunksDouble(): Double = raw.toDouble() / SCALE_DOUBLE

    fun toWorldMetersX(): Double = FixedQ16.q16ToWorldMetersX(this)
    fun toWorldMetersZ(): Double = FixedQ16.q16ToWorldMetersZ(this)

    companion object {
        const val SHIFT: Int = 16
        const val SCALE: Long = 1L shl SHIFT // 65,536
        const val HALF_CHUNK: Long = SCALE shr 1 // 32,768
        const val SCALE_DOUBLE: Double = 65536.0
        const val MAX_ABS_CHUNKS: Long = 1024L
        const val MAX_RAW: Long = MAX_ABS_CHUNKS * SCALE // 67,108,864 (2^26)

        fun fromChunks(chunks: Int): ChunkQ16 = ChunkQ16(Math.multiplyExact(chunks.toLong(), SCALE))
        fun fromChunkCenter(chunkIndex: Int): ChunkQ16 =
            ChunkQ16(Math.addExact(Math.multiplyExact(chunkIndex.toLong(), SCALE), HALF_CHUNK))
    }
}

/**
 * Strongly-typed Q32.32 squared distance in chunk units (raw = dx_q16^2 + dz_q16^2).
 * Cannot be accidentally mixed with ChunkQ16 coordinates or floating-point meters.
 */
@JvmInline
value class DistSqQ32(val raw: Long) : Comparable<DistSqQ32> {
    init {
        require(raw >= 0L) { "DistSqQ32 cannot be negative: $raw" }
    }

    override fun compareTo(other: DistSqQ32): Int = raw.compareTo(other.raw)

    fun toChunksSqDouble(): Double = raw.toDouble() / (ChunkQ16.SCALE_DOUBLE * ChunkQ16.SCALE_DOUBLE)
}

/**
 * Strongly-typed world-space coordinate in meters.
 */
@JvmInline
value class Meters(val value: Double) : Comparable<Meters> {
    override fun compareTo(other: Meters): Int = value.compareTo(other.value)
}

data class PointQ16(val x: ChunkQ16, val z: ChunkQ16)

data class MapKm(val kmX: Double, val kmY: Double)

object FixedQ16 {
    const val CHUNK_SIZE_METERS: Double = 64.0
    const val TUNNEL_ORIGIN_X: Double = 42.5
    const val TUNNEL_ORIGIN_Z: Double = -40.0
    const val CX_MIN: Int = -32
    const val CX_MAX: Int = 31
    const val CZ_MIN: Int = -32
    const val CZ_MAX: Int = 31

    const val WORLD_MIN_X: Double = TUNNEL_ORIGIN_X + CX_MIN * CHUNK_SIZE_METERS       // -2005.5
    const val WORLD_MAX_X: Double = TUNNEL_ORIGIN_X + (CX_MAX + 1) * CHUNK_SIZE_METERS // +2090.5
    const val WORLD_MIN_Z: Double = TUNNEL_ORIGIN_Z + CZ_MIN * CHUNK_SIZE_METERS       // -2088.0
    const val WORLD_MAX_Z: Double = TUNNEL_ORIGIN_Z + (CZ_MAX + 1) * CHUNK_SIZE_METERS // +2008.0

    // 1 chunk = 64 m = 65536 Q16 units => 1 m = 1024 Q16 units (exact integer factor).
    const val UNITS_PER_METER: Long = 1024L
    const val MAX_WARP_OFFSET_Q16: Long = ChunkQ16.SCALE * 4L // ±4 chunks max warp amplitude

    fun add(a: ChunkQ16, b: ChunkQ16): ChunkQ16 = ChunkQ16(Math.addExact(a.raw, b.raw))
    fun sub(a: ChunkQ16, b: ChunkQ16): ChunkQ16 = ChunkQ16(Math.subtractExact(a.raw, b.raw))

    /**
     * Overflow-safe Q16.16 * Q16.16 -> Q16.16 using exact 128-bit split multiplication (Java 11 safe, no multiplyHigh).
     */
    fun mul(a: ChunkQ16, b: ChunkQ16): ChunkQ16 {
        val raw = mulShiftRight(a.raw, b.raw, ChunkQ16.SHIFT)
        return ChunkQ16(raw)
    }

    /**
     * Overflow-safe exact signed 64x64 multiplication shifted right arithmetically by [shift] (0..62).
     */
    internal fun mulShiftRight(a: Long, b: Long, shift: Int): Long {
        require(shift in 0..62) { "Unsupported shift: $shift" }
        val neg = (a < 0L) xor (b < 0L)
        val ua = if (a < 0L) Math.negateExact(a) else a
        val ub = if (b < 0L) Math.negateExact(b) else b
        val aHi = ua ushr 32
        val aLo = ua and 0xFFFFFFFFL
        val bHi = ub ushr 32
        val bLo = ub and 0xFFFFFFFFL

        val loLo = aLo * bLo
        val hiLo = aHi * bLo
        val loHi = aLo * bHi
        val hiHi = aHi * bHi

        val mid = (loLo ushr 32) + (hiLo and 0xFFFFFFFFL) + (loHi and 0xFFFFFFFFL)
        val high = hiHi + (hiLo ushr 32) + (loHi ushr 32) + (mid ushr 32)
        val low = (mid shl 32) or (loLo and 0xFFFFFFFFL)

        // Shift (high:low) right by shift bits and check signed 63-bit range
        val magHi = if (shift == 0) high else high ushr shift
        if (magHi != 0L) throw ArithmeticException("FixedQ16 multiplication overflow: $a * $b >> $shift")
        val mag = if (shift == 0) low else (low ushr shift) or (high shl (64 - shift))
        if (mag < 0L) throw ArithmeticException("FixedQ16 magnitude overflow: $a * $b >> $shift")
        return if (neg) -mag else mag
    }

    fun squareRawToQ32(deltaQ16: Long): Long {
        val absDelta = if (deltaQ16 < 0L) Math.negateExact(deltaQ16) else deltaQ16
        return Math.multiplyExact(absDelta, absDelta)
    }

    fun distSqQ32(ax: ChunkQ16, az: ChunkQ16, bx: ChunkQ16, bz: ChunkQ16): DistSqQ32 {
        val dx = Math.subtractExact(ax.raw, bx.raw)
        val dz = Math.subtractExact(az.raw, bz.raw)
        return DistSqQ32(Math.addExact(squareRawToQ32(dx), squareRawToQ32(dz)))
    }

    fun roundHalfAwayFromZero(value: Double): Long {
        require(value.isFinite()) { "Non-finite value cannot convert to Q16: $value" }
        val scaled = value * UNITS_PER_METER.toDouble()
        val rounded = if (scaled >= 0.0) Math.floor(scaled + 0.5) else Math.ceil(scaled - 0.5)
        if (rounded > Long.MAX_VALUE.toDouble() || rounded < Long.MIN_VALUE.toDouble()) {
            throw ArithmeticException("Meters value overflows Long Q16 conversion: $value")
        }
        return rounded.toLong()
    }

    fun worldMetersXToQ16(worldX: Double): ChunkQ16 = ChunkQ16(roundHalfAwayFromZero(worldX - TUNNEL_ORIGIN_X))
    fun worldMetersZToQ16(worldZ: Double): ChunkQ16 = ChunkQ16(roundHalfAwayFromZero(worldZ - TUNNEL_ORIGIN_Z))

    fun q16ToWorldMetersX(x: ChunkQ16): Double = TUNNEL_ORIGIN_X + x.raw.toDouble() / UNITS_PER_METER.toDouble()
    fun q16ToWorldMetersZ(z: ChunkQ16): Double = TUNNEL_ORIGIN_Z + z.raw.toDouble() / UNITS_PER_METER.toDouble()

    fun worldToMapKm(worldX: Double, worldZ: Double): MapKm =
        MapKm((worldX - WORLD_MIN_X) / 1000.0, (WORLD_MAX_Z - worldZ) / 1000.0)

    fun mapKmToWorldXZ(kmX: Double, kmY: Double): Pair<Double, Double> =
        (WORLD_MIN_X + kmX * 1000.0) to (WORLD_MAX_Z - kmY * 1000.0)

    /**
     * Integer-only SplitMix64 hash with domain tag for reproducible generation across JVM & ARM64.
     */
    fun splitMix64(zInput: Long): Long {
        var z = zInput + 0x9E3779B97F4A7C15UL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
        return z xor (z ushr 31)
    }

    fun domainHash(seed: Long, domainTag: Long, a: Long, b: Long = 0L, c: Long = 0L): Long {
        var h = splitMix64(seed xor domainTag)
        h = splitMix64(h xor (a * 0xD6E8FEB86659FD93UL.toLong()))
        h = splitMix64(h xor (b * 0xA5A3564E27F8862DUL.toLong()))
        return splitMix64(h xor c)
    }

    /**
     * Deterministic integer-only domain warp producing bounded offsets in [-maxAmpQ16, +maxAmpQ16].
     */
    fun domainWarpQ16(seed: Long, x: ChunkQ16, z: ChunkQ16, maxAmpQ16: Long = MAX_WARP_OFFSET_Q16): PointQ16 {
        require(maxAmpQ16 in 0L..MAX_WARP_OFFSET_Q16) { "Warp amplitude out of range: $maxAmpQ16" }
        if (maxAmpQ16 == 0L) return PointQ16(x, z)
        val cellX = x.raw shr ChunkQ16.SHIFT
        val cellZ = z.raw shr ChunkQ16.SHIFT
        val h1 = domainHash(seed, DOMAIN_WARP_X, cellX, cellZ)
        val h2 = domainHash(seed, DOMAIN_WARP_Z, cellX, cellZ)
        val span = maxAmpQ16 * 2L + 1L
        val offX = Math.floorMod(h1, span) - maxAmpQ16
        val offZ = Math.floorMod(h2, span) - maxAmpQ16
        return PointQ16(
            ChunkQ16(Math.addExact(x.raw, offX)),
            ChunkQ16(Math.addExact(z.raw, offZ))
        )
    }

    /**
     * Exact integer-only half-open ray-casting point-in-polygon test.
     * Matches Python validate_atlas.py point_in_polygon(cx + 0.5, cz + 0.5, poly) exactly
     * with zero floating point division or rounding.
     */
    fun pointInPolygonQ16(px: ChunkQ16, pz: ChunkQ16, polygon: List<PointQ16>): Boolean {
        val n = polygon.size
        if (n < 3) return false
        var inside = false
        val pxr = px.raw
        val pzr = pz.raw
        var j = n - 1
        for (i in 0 until n) {
            val x1 = polygon[i].x.raw
            val z1 = polygon[i].z.raw
            val x2 = polygon[j].x.raw
            val z2 = polygon[j].z.raw
            j = i
            if ((z1 > pzr) != (z2 > pzr)) {
                val dz = Math.subtractExact(z2, z1)
                val lhs = Math.multiplyExact(Math.subtractExact(pxr, x1), dz)
                val rhs = Math.multiplyExact(Math.subtractExact(pzr, z1), Math.subtractExact(x2, x1))
                val isLeft = if (dz > 0L) lhs < rhs else lhs > rhs
                if (isLeft) inside = !inside
            }
        }
        return inside
    }

    /**
     * Twice the signed integer area of a Q16 polygon (in Q16^2? No, accepts chunk-vertex pairs directly
     * to avoid overflow: callers pass integer chunk coordinates).
     */
    fun twiceSignedAreaChunks(vertices: List<Pair<Int, Int>>): Long {
        var area2 = 0L
        val n = vertices.size
        for (i in 0 until n) {
            val (x1, z1) = vertices[i]
            val (x2, z2) = vertices[(i + 1) % n]
            area2 = Math.addExact(
                area2,
                Math.subtractExact(
                    Math.multiplyExact(x1.toLong(), z2.toLong()),
                    Math.multiplyExact(x2.toLong(), z1.toLong())
                )
            )
        }
        return area2
    }

    fun orient2dQ16(a: PointQ16, b: PointQ16, c: PointQ16): Int {
        val abx = Math.subtractExact(b.x.raw, a.x.raw)
        val abz = Math.subtractExact(b.z.raw, a.z.raw)
        val acx = Math.subtractExact(c.x.raw, a.x.raw)
        val acz = Math.subtractExact(c.z.raw, a.z.raw)
        val det = Math.subtractExact(Math.multiplyExact(abx, acz), Math.multiplyExact(abz, acx))
        return det.compareTo(0L)
    }

    private fun onSegmentQ16(a: PointQ16, b: PointQ16, p: PointQ16): Boolean =
        p.x.raw in minOf(a.x.raw, b.x.raw)..maxOf(a.x.raw, b.x.raw) &&
            p.z.raw in minOf(a.z.raw, b.z.raw)..maxOf(a.z.raw, b.z.raw)

    fun segmentsIntersectQ16(a: PointQ16, b: PointQ16, c: PointQ16, d: PointQ16): Boolean {
        val o1 = orient2dQ16(a, b, c)
        val o2 = orient2dQ16(a, b, d)
        val o3 = orient2dQ16(c, d, a)
        val o4 = orient2dQ16(c, d, b)
        if (((o1 > 0 && o2 < 0) || (o1 < 0 && o2 > 0)) && ((o3 > 0 && o4 < 0) || (o3 < 0 && o4 > 0))) {
            return true
        }
        if (o1 == 0 && onSegmentQ16(a, b, c)) return true
        if (o2 == 0 && onSegmentQ16(a, b, d)) return true
        if (o3 == 0 && onSegmentQ16(c, d, a)) return true
        if (o4 == 0 && onSegmentQ16(c, d, b)) return true
        return false
    }

    fun isSimpleChunkPolygon(vertices: List<Pair<Int, Int>>): Boolean {
        val n = vertices.size
        if (n < 3) return false
        if (twiceSignedAreaChunks(vertices) == 0L) return false
        val pts = vertices.map { (x, z) -> PointQ16(ChunkQ16.fromChunks(x), ChunkQ16.fromChunks(z)) }
        for (i in 0 until n) {
            val a = pts[i]
            val b = pts[(i + 1) % n]
            if (a == b) return false
            for (j in i + 1 until n) {
                if (j == i || j == (i + 1) % n || (i == 0 && j == n - 1)) continue
                val c = pts[j]
                val d = pts[(j + 1) % n]
                if (segmentsIntersectQ16(a, b, c, d)) return false
            }
        }
        return true
    }

    fun formatMeters(value: Double): String = String.format(Locale.ROOT, "%.4f", value)

    private const val DOMAIN_WARP_X = 0x5741525058303031L
    private const val DOMAIN_WARP_Z = 0x574152505A303032L
}
