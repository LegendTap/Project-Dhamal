package com.example.world.render

/**
 * Pure-code 5x7 bitmap stencil signage builder using horizontal run-length quad merging
 * (zero texture atlases, zero font files, zero Android dependencies).
 * Includes SpatialDeceptionHook supporting exact, lossless rollback to canonical text.
 */
class SpatialDeceptionHook {
    private val overrides = LinkedHashMap<String, String>()

    fun applyOverride(signId: String, deceptiveText: String) {
        overrides[signId] = deceptiveText
    }

    fun resolveText(signId: String, canonicalText: String): String =
        overrides[signId] ?: canonicalText

    fun rollback(signId: String) {
        overrides.remove(signId)
    }

    fun rollbackAll() {
        overrides.clear()
    }

    val activeOverrideCount: Int get() = overrides.size
}

object ProceduralSignageBuilder {

    // 5x7 bitmap rows (bit 4 = leftmost pixel, bit 0 = rightmost pixel)
    private val GLYPHS: Map<Char, IntArray> = mapOf(
        ' ' to intArrayOf(0, 0, 0, 0, 0, 0, 0),
        '-' to intArrayOf(0, 0, 0, 31, 0, 0, 0),
        '.' to intArrayOf(0, 0, 0, 0, 0, 6, 6),
        '0' to intArrayOf(14, 17, 19, 21, 25, 17, 14),
        '1' to intArrayOf(4, 12, 4, 4, 4, 4, 14),
        '2' to intArrayOf(14, 17, 1, 2, 4, 8, 31),
        '3' to intArrayOf(30, 1, 1, 14, 1, 1, 30),
        '4' to intArrayOf(2, 6, 10, 18, 31, 2, 2),
        '5' to intArrayOf(31, 16, 30, 1, 1, 17, 14),
        '6' to intArrayOf(14, 16, 16, 30, 17, 17, 14),
        '7' to intArrayOf(31, 1, 2, 4, 8, 8, 8),
        '8' to intArrayOf(14, 17, 17, 14, 17, 17, 14),
        '9' to intArrayOf(14, 17, 17, 15, 1, 1, 14),
        'A' to intArrayOf(14, 17, 17, 31, 17, 17, 17),
        'B' to intArrayOf(30, 17, 17, 30, 17, 17, 30),
        'C' to intArrayOf(14, 17, 16, 16, 16, 17, 14),
        'D' to intArrayOf(30, 17, 17, 17, 17, 17, 30),
        'E' to intArrayOf(31, 16, 16, 30, 16, 16, 31),
        'F' to intArrayOf(31, 16, 16, 30, 16, 16, 16),
        'G' to intArrayOf(14, 17, 16, 23, 17, 17, 14),
        'H' to intArrayOf(17, 17, 17, 31, 17, 17, 17),
        'I' to intArrayOf(14, 4, 4, 4, 4, 4, 14),
        'J' to intArrayOf(7, 2, 2, 2, 18, 18, 12),
        'K' to intArrayOf(17, 18, 20, 24, 20, 18, 17),
        'L' to intArrayOf(16, 16, 16, 16, 16, 16, 31),
        'M' to intArrayOf(17, 27, 21, 21, 17, 17, 17),
        'N' to intArrayOf(17, 25, 21, 19, 17, 17, 17),
        'O' to intArrayOf(14, 17, 17, 17, 17, 17, 14),
        'P' to intArrayOf(30, 17, 17, 30, 16, 16, 16),
        'Q' to intArrayOf(14, 17, 17, 17, 21, 18, 13),
        'R' to intArrayOf(30, 17, 17, 30, 20, 18, 17),
        'S' to intArrayOf(15, 16, 16, 14, 1, 1, 30),
        'T' to intArrayOf(31, 4, 4, 4, 4, 4, 4),
        'U' to intArrayOf(17, 17, 17, 17, 17, 17, 14),
        'V' to intArrayOf(17, 17, 17, 17, 17, 10, 4),
        'W' to intArrayOf(17, 17, 17, 21, 21, 27, 17),
        'X' to intArrayOf(17, 17, 10, 4, 10, 17, 17),
        'Y' to intArrayOf(17, 17, 10, 4, 4, 4, 4),
        'Z' to intArrayOf(31, 1, 2, 4, 8, 16, 31)
    )

    /**
     * Generates a single merged [PureMesh] for stencil text using horizontal run-length merging.
     * Significantly reduces quad count relative to per-pixel emission.
     */
    fun buildMergedSignMesh(
        anchor: PureSignAnchor,
        signId: String = "sign",
        deceptionHook: SpatialDeceptionHook? = null
    ): PureMesh {
        val text = (deceptionHook?.resolveText(signId, anchor.text) ?: anchor.text).uppercase()
        val px = anchor.pixelSizeM
        val charAdvanceCols = 6
        val totalCols = (text.length * charAdvanceCols - 1).coerceAtLeast(1)
        val totalWidth = totalCols * px
        val totalHeight = 7 * px
        val halfW = totalWidth * 0.5f
        val halfH = totalHeight * 0.5f

        val verts = ArrayList<PureVertex>()
        val indices = ArrayList<Int>()
        var runCount = 0

        for (row in 0 until 7) {
            val y1 = anchor.y.toFloat() + halfH - row * px
            val y0 = y1 - px
            var col = 0
            while (col < totalCols) {
                if (!isPixelOn(text, col, row)) {
                    col++
                    continue
                }
                val startCol = col
                while (col < totalCols && isPixelOn(text, col, row)) col++
                val runLen = col - startCol
                val u0 = -halfW + startCol * px
                val u1 = u0 + runLen * px
                appendSignQuad(verts, indices, anchor, u0, u1, y0, y1)
                runCount++
            }
        }
        return PureMesh(anchor.role, verts, indices, "${signId}_runs_$runCount")
    }

    /**
     * Generates a solid double-sided dark metal backing plate slightly behind the stencil text
     * so signs never float as naked glowing pixels in open cavern spaces.
     */
    fun buildSignBackingPlate(anchor: PureSignAnchor, signId: String = "sign"): PureMesh {
        val text = anchor.text.uppercase()
        val px = anchor.pixelSizeM
        val totalCols = (text.length * 6 - 1).coerceAtLeast(1)
        val w = totalCols * px + 0.36f
        val h = 7 * px + 0.24f
        val thick = 0.08f
        val backOffset = thick * 0.5f + 0.03f
        val (bx, bz, sx, sz) = when (anchor.facingAxis) {
            PureAxis.Z -> {
                val off = if (anchor.facingPositive) -backOffset else backOffset
                arrayOf(anchor.x.toFloat(), anchor.z.toFloat() + off, w, thick)
            }
            PureAxis.X -> {
                val off = if (anchor.facingPositive) -backOffset else backOffset
                arrayOf(anchor.x.toFloat() + off, anchor.z.toFloat(), thick, w)
            }
            PureAxis.Y -> arrayOf(anchor.x.toFloat(), anchor.z.toFloat() - backOffset, w, thick)
        }
        return LandmarkGeometryCatalog.buildBoxMesh(
            PureBox(
                tag = "${signId}_plate",
                cx = bx,
                cy = anchor.y.toFloat(),
                cz = bz,
                sx = sx,
                sy = h,
                sz = sz,
                uvScale = 0.5f,
                role = MeshMaterialRole.SIGN_BACKPLATE,
                emitsCollider = false,
                castShadows = false
            )
        )
    }

    fun countNaivePixels(text: String): Int {
        val upper = text.uppercase()
        var total = 0
        for (ch in upper) {
            val rows = GLYPHS[ch] ?: continue
            for (r in rows) total += Integer.bitCount(r)
        }
        return total
    }

    private fun isPixelOn(text: String, col: Int, row: Int): Boolean {
        val charIdx = col / 6
        val localCol = col % 6
        if (localCol >= 5 || charIdx >= text.length) return false
        val rows = GLYPHS[text[charIdx]] ?: return false
        val mask = 1 shl (4 - localCol)
        return (rows[row] and mask) != 0
    }

    private fun appendSignQuad(
        verts: MutableList<PureVertex>,
        indices: MutableList<Int>,
        anchor: PureSignAnchor,
        u0: Float, u1: Float, y0: Float, y1: Float
    ) {
        val base = verts.size
        val ax = anchor.x.toFloat()
        val az = anchor.z.toFloat()
        val nx: Float; val nz: Float
        val p0x: Float; val p0z: Float; val p1x: Float; val p1z: Float

        when (anchor.facingAxis) {
            PureAxis.Z -> {
                if (anchor.facingPositive) {
                    nx = 0f; nz = 1f
                    p0x = ax + u0; p0z = az; p1x = ax + u1; p1z = az
                } else {
                    nx = 0f; nz = -1f
                    p0x = ax - u0; p0z = az; p1x = ax - u1; p1z = az
                }
            }
            PureAxis.X -> {
                if (anchor.facingPositive) {
                    nx = 1f; nz = 0f
                    p0x = ax; p0z = az - u0; p1x = ax; p1z = az - u1
                } else {
                    nx = -1f; nz = 0f
                    p0x = ax; p0z = az + u0; p1x = ax; p1z = az + u1
                }
            }
            PureAxis.Y -> {
                nx = 0f; nz = 1f
                p0x = ax + u0; p0z = az; p1x = ax + u1; p1z = az
            }
        }
        verts.add(PureVertex(p0x, y0, p0z, nx, 0f, nz, 0f, 0f))
        verts.add(PureVertex(p1x, y0, p1z, nx, 0f, nz, 1f, 0f))
        verts.add(PureVertex(p1x, y1, p1z, nx, 0f, nz, 1f, 1f))
        verts.add(PureVertex(p0x, y1, p0z, nx, 0f, nz, 0f, 1f))
        indices.add(base); indices.add(base + 1); indices.add(base + 2)
        indices.add(base); indices.add(base + 2); indices.add(base + 3)
    }
}
