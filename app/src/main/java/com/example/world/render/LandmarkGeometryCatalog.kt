package com.example.world.render

import com.example.world.AabbCollider
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin geometry primitive & mesh validation layer for Phase 5B world realization.
 * Zero android.*, Filament, or external asset dependencies — directly testable in plain JVM JUnit.
 */
enum class MeshMaterialRole {
    CONCRETE_WALL,
    CONCRETE_FLOOR,
    TILE_WALL,
    RUSTED_METAL,
    RAIL_METAL,
    FLUORESCENT,
    EMERGENCY_LIGHT,
    STATUS_GREEN_LED,
    SIGNAGE_AMBER,
    SIGNAGE_CYAN,
    GLASS_BLEND,
    WATER_FILM,
    DARK_SILHOUETTE,
    BASALT_ROCK,
    BRECCIA_ROCK,
    DAMP_BASALT,
    CAVERN_STEEL,
    SIGN_BACKPLATE
}

data class PureVertex(
    val x: Float,
    val y: Float,
    val z: Float,
    val nx: Float,
    val ny: Float,
    val nz: Float,
    val u: Float,
    val v: Float
)

data class PureMesh(
    val role: MeshMaterialRole,
    val vertices: List<PureVertex>,
    val indices: List<Int>,
    val label: String = ""
) {
    val vertexCount: Int get() = vertices.size
    val triangleCount: Int get() = indices.size / 3
}

data class PureBox(
    val tag: String,
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val uvScale: Float = 0.35f,
    val role: MeshMaterialRole = MeshMaterialRole.CONCRETE_WALL,
    val emitsCollider: Boolean = false,
    val colliderTag: String = tag,
    val castShadows: Boolean = true
) {
    val minX: Double get() = cx.toDouble() - sx.toDouble() * 0.5
    val maxX: Double get() = cx.toDouble() + sx.toDouble() * 0.5
    val minY: Double get() = cy.toDouble() - sy.toDouble() * 0.5
    val maxY: Double get() = cy.toDouble() + sy.toDouble() * 0.5
    val minZ: Double get() = cz.toDouble() - sz.toDouble() * 0.5
    val maxZ: Double get() = cz.toDouble() + sz.toDouble() * 0.5

    fun toCollider(): AabbCollider = AabbCollider(minX, maxX, minZ, maxZ, colliderTag)
}

enum class PureAxis { X, Y, Z }

data class PureCylinder(
    val tag: String,
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val radius: Float,
    val length: Float,
    val axis: PureAxis,
    val segments: Int = 10,
    val uvScale: Float = 0.4f,
    val role: MeshMaterialRole = MeshMaterialRole.RUSTED_METAL,
    val castShadows: Boolean = false
)

data class PureLightAnchor(
    val x: Double,
    val y: Double,
    val z: Double,
    val emergency: Boolean = false,
    val infraNodeId: String? = null
)

data class PureSignAnchor(
    val text: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val facingAxis: PureAxis,
    val facingPositive: Boolean,
    val pixelSizeM: Float = 0.045f,
    val role: MeshMaterialRole = MeshMaterialRole.SIGNAGE_AMBER,
    val deceptionAltText: String? = null
)

data class MeshValidationReport(
    val label: String,
    val vertexCount: Int,
    val triangleCount: Int,
    val allFinite: Boolean,
    val normalsUnit: Boolean,
    val indicesInBounds: Boolean,
    val degenerateTriangles: Int,
    val invertedWindingTriangles: Int
) {
    val isValid: Boolean
        get() = vertexCount > 0 &&
            triangleCount > 0 &&
            allFinite &&
            normalsUnit &&
            indicesInBounds &&
            degenerateTriangles == 0 &&
            invertedWindingTriangles == 0
}

object LandmarkGeometryCatalog {

    /**
     * Builds a CCW outward-facing box mesh with world-scaled planar UVs.
     */
    fun buildBoxMesh(box: PureBox): PureMesh {
        val hx = box.sx * 0.5f
        val hy = box.sy * 0.5f
        val hz = box.sz * 0.5f
        val uvs = box.uvScale
        val verts = ArrayList<PureVertex>(24)
        val idx = ArrayList<Int>(36)

        fun face(
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            nx: Float, ny: Float, nz: Float, uSpan: Float, vSpan: Float
        ) {
            val base = verts.size
            verts.add(PureVertex(p0[0], p0[1], p0[2], nx, ny, nz, 0f, 0f))
            verts.add(PureVertex(p1[0], p1[1], p1[2], nx, ny, nz, uSpan * uvs, 0f))
            verts.add(PureVertex(p2[0], p2[1], p2[2], nx, ny, nz, uSpan * uvs, vSpan * uvs))
            verts.add(PureVertex(p3[0], p3[1], p3[2], nx, ny, nz, 0f, vSpan * uvs))
            idx.add(base); idx.add(base + 1); idx.add(base + 2)
            idx.add(base); idx.add(base + 2); idx.add(base + 3)
        }

        val x0 = box.cx - hx; val x1 = box.cx + hx
        val y0 = box.cy - hy; val y1 = box.cy + hy
        val z0 = box.cz - hz; val z1 = box.cz + hz

        // +Z (front)
        face(floatArrayOf(x0, y0, z1), floatArrayOf(x1, y0, z1), floatArrayOf(x1, y1, z1), floatArrayOf(x0, y1, z1), 0f, 0f, 1f, box.sx, box.sy)
        // -Z (back)
        face(floatArrayOf(x1, y0, z0), floatArrayOf(x0, y0, z0), floatArrayOf(x0, y1, z0), floatArrayOf(x1, y1, z0), 0f, 0f, -1f, box.sx, box.sy)
        // +X (right)
        face(floatArrayOf(x1, y0, z1), floatArrayOf(x1, y0, z0), floatArrayOf(x1, y1, z0), floatArrayOf(x1, y1, z1), 1f, 0f, 0f, box.sz, box.sy)
        // -X (left)
        face(floatArrayOf(x0, y0, z0), floatArrayOf(x0, y0, z1), floatArrayOf(x0, y1, z1), floatArrayOf(x0, y1, z0), -1f, 0f, 0f, box.sz, box.sy)
        // +Y (top)
        face(floatArrayOf(x0, y1, z1), floatArrayOf(x1, y1, z1), floatArrayOf(x1, y1, z0), floatArrayOf(x0, y1, z0), 0f, 1f, 0f, box.sx, box.sz)
        // -Y (bottom)
        face(floatArrayOf(x0, y0, z0), floatArrayOf(x1, y0, z0), floatArrayOf(x1, y0, z1), floatArrayOf(x0, y0, z1), 0f, -1f, 0f, box.sx, box.sz)

        return PureMesh(box.role, verts, idx, box.tag)
    }

    /**
     * Builds a CCW outward-facing hollow tube/cylinder along the specified axis.
     */
    fun buildCylinderMesh(cyl: PureCylinder): PureMesh {
        val segs = cyl.segments.coerceAtLeast(6)
        val half = cyl.length * 0.5f
        val verts = ArrayList<PureVertex>((segs + 1) * 2)
        val idx = ArrayList<Int>(segs * 6)
        val twoPi = (2.0 * PI).toFloat()

        for (i in 0..segs) {
            val angle = twoPi * i / segs
            val ca = cos(angle.toDouble()).toFloat()
            val sa = sin(angle.toDouble()).toFloat()
            val u = (i.toFloat() / segs) * cyl.uvScale * (twoPi * cyl.radius)
            val vLen = cyl.length * cyl.uvScale

            when (cyl.axis) {
                PureAxis.Y -> {
                    val x = cyl.cx + ca * cyl.radius
                    val z = cyl.cz + sa * cyl.radius
                    verts.add(PureVertex(x, cyl.cy - half, z, ca, 0f, sa, u, 0f))
                    verts.add(PureVertex(x, cyl.cy + half, z, ca, 0f, sa, u, vLen))
                }
                PureAxis.Z -> {
                    val x = cyl.cx + ca * cyl.radius
                    val y = cyl.cy + sa * cyl.radius
                    verts.add(PureVertex(x, y, cyl.cz - half, ca, sa, 0f, u, 0f))
                    verts.add(PureVertex(x, y, cyl.cz + half, ca, sa, 0f, u, vLen))
                }
                PureAxis.X -> {
                    val y = cyl.cy + ca * cyl.radius
                    val z = cyl.cz + sa * cyl.radius
                    verts.add(PureVertex(cyl.cx - half, y, z, 0f, ca, sa, u, 0f))
                    verts.add(PureVertex(cyl.cx + half, y, z, 0f, ca, sa, u, vLen))
                }
            }
        }
        for (i in 0 until segs) {
            val a = i * 2
            val b = a + 1
            val c = a + 2
            val d = a + 3
            when (cyl.axis) {
                PureAxis.Y -> {
                    idx.add(a); idx.add(b); idx.add(d)
                    idx.add(a); idx.add(d); idx.add(c)
                }
                PureAxis.Z -> {
                    idx.add(a); idx.add(d); idx.add(b)
                    idx.add(a); idx.add(c); idx.add(d)
                }
                PureAxis.X -> {
                    idx.add(a); idx.add(d); idx.add(b)
                    idx.add(a); idx.add(c); idx.add(d)
                }
            }
        }
        return PureMesh(cyl.role, verts, idx, cyl.tag)
    }

    /**
     * Generates an octagonal ring of structural wall segments centered at (cx, cz).
     */
    fun addOctagonRing(
        out: MutableList<PureBox>,
        tagPrefix: String,
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
        thickness: Float,
        height: Float,
        role: MeshMaterialRole = MeshMaterialRole.CONCRETE_WALL,
        emitColliders: Boolean = false
    ) {
        val sideLen = (2.0 * radius * kotlin.math.tan(PI / 8.0)).toFloat()
        for (i in 0 until 8) {
            // Orthogonal faces for axis-aligned collider fidelity on cardinal directions
            val angle = i * (PI / 4.0)
            val mx = cx + (radius * cos(angle)).toFloat()
            val mz = cz + (radius * sin(angle)).toFloat()
            val sx: Float
            val sz: Float
            when (i % 4) {
                0 -> { sx = thickness; sz = sideLen * 0.92f }
                2 -> { sx = sideLen * 0.92f; sz = thickness }
                else -> { sx = sideLen * 0.65f; sz = thickness * 1.15f }
            }
            out.add(
                PureBox(
                    tag = "${tagPrefix}_$i",
                    cx = mx, cy = cy, cz = mz,
                    sx = sx, sy = height, sz = sz,
                    uvScale = 0.32f,
                    role = role,
                    emitsCollider = emitColliders
                )
            )
        }
    }

    /**
     * Generates a stepped concrete ramp / staircase rising from yStart to yEnd along Z or X.
     */
    fun addSteppedRamp(
        out: MutableList<PureBox>,
        tagPrefix: String,
        cx: Float,
        cz: Float,
        yStart: Float,
        yEnd: Float,
        width: Float,
        runLength: Float,
        steps: Int,
        alongZ: Boolean,
        role: MeshMaterialRole = MeshMaterialRole.CONCRETE_FLOOR
    ) {
        val n = steps.coerceAtLeast(2)
        val stepDepth = runLength / n
        val stepRise = (yEnd - yStart) / n
        for (i in 0 until n) {
            val h = stepRise * (i + 1)
            val off = -runLength * 0.5f + stepDepth * (i + 0.5f)
            val bx = if (alongZ) cx else cx + off
            val bz = if (alongZ) cz + off else cz
            val sx = if (alongZ) width else stepDepth + 0.02f
            val sz = if (alongZ) stepDepth + 0.02f else width
            out.add(
                PureBox(
                    tag = "${tagPrefix}_step_$i",
                    cx = bx, cy = yStart + h * 0.5f, cz = bz,
                    sx = sx, sy = kotlin.math.abs(h).coerceAtLeast(0.18f), sz = sz,
                    uvScale = 0.45f,
                    role = role,
                    emitsCollider = false,
                    castShadows = false
                )
            )
        }
    }

    /**
     * Generates a transverse structural rib collar (two piers + overhead beam/haunch).
     */
    fun addRibCollar(
        out: MutableList<PureBox>,
        tagPrefix: String,
        cx: Float,
        baseY: Float,
        cz: Float,
        clearWidth: Float,
        clearHeight: Float,
        ribDepth: Float = 0.55f,
        ribThickness: Float = 0.55f,
        alongZ: Boolean = true,
        role: MeshMaterialRole = MeshMaterialRole.CONCRETE_WALL,
        emitColliders: Boolean = true
    ) {
        val halfSpan = clearWidth * 0.5f + ribThickness * 0.5f
        val beamY = baseY + clearHeight + ribThickness * 0.5f
        if (alongZ) {
            out.add(PureBox("${tagPrefix}_w", cx - halfSpan, baseY + clearHeight * 0.5f, cz, ribThickness, clearHeight, ribDepth, 0.4f, role, emitColliders))
            out.add(PureBox("${tagPrefix}_e", cx + halfSpan, baseY + clearHeight * 0.5f, cz, ribThickness, clearHeight, ribDepth, 0.4f, role, emitColliders))
            out.add(PureBox("${tagPrefix}_top", cx, beamY, cz, clearWidth + ribThickness * 2f, ribThickness, ribDepth, 0.4f, role, false))
        } else {
            out.add(PureBox("${tagPrefix}_n", cx, baseY + clearHeight * 0.5f, cz - halfSpan, ribDepth, clearHeight, ribThickness, 0.4f, role, emitColliders))
            out.add(PureBox("${tagPrefix}_s", cx, baseY + clearHeight * 0.5f, cz + halfSpan, ribDepth, clearHeight, ribThickness, 0.4f, role, emitColliders))
            out.add(PureBox("${tagPrefix}_top", cx, beamY, cz, ribDepth, ribThickness, clearWidth + ribThickness * 2f, 0.4f, role, false))
        }
    }

    /**
     * Merges a list of [PureBox] and [PureCylinder] primitives grouped by [MeshMaterialRole]
     * into batched [PureMesh] draw lists (1 draw call per material role).
     */
    fun batchByRole(
        boxes: List<PureBox>,
        cylinders: List<PureCylinder> = emptyList(),
        labelPrefix: String = "batch"
    ): List<PureMesh> {
        val vertsByRole = LinkedHashMap<MeshMaterialRole, MutableList<PureVertex>>()
        val idxByRole = LinkedHashMap<MeshMaterialRole, MutableList<Int>>()

        fun append(mesh: PureMesh) {
            val vOut = vertsByRole.getOrPut(mesh.role) { ArrayList() }
            val iOut = idxByRole.getOrPut(mesh.role) { ArrayList() }
            val base = vOut.size
            vOut.addAll(mesh.vertices)
            for (k in mesh.indices) iOut.add(base + k)
        }

        for (b in boxes) append(buildBoxMesh(b))
        for (c in cylinders) append(buildCylinderMesh(c))

        return vertsByRole.keys.map { role ->
            PureMesh(role, vertsByRole.getValue(role), idxByRole.getValue(role), "${labelPrefix}_${role.name}")
        }
    }

    /**
     * Strictly validates finiteness, unit normals, index bounds, non-degeneracy, and CCW outward winding.
     */
    fun validateMesh(mesh: PureMesh): MeshValidationReport {
        var allFinite = true
        var normalsUnit = true
        var indicesInBounds = true
        var degenerate = 0
        var invertedWinding = 0

        for (v in mesh.vertices) {
            if (!v.x.isFinite() || !v.y.isFinite() || !v.z.isFinite() ||
                !v.nx.isFinite() || !v.ny.isFinite() || !v.nz.isFinite() ||
                !v.u.isFinite() || !v.v.isFinite()
            ) {
                allFinite = false
            }
            val nLen = sqrt(v.nx * v.nx + v.ny * v.ny + v.nz * v.nz)
            if (!nLen.isFinite() || kotlin.math.abs(nLen - 1f) > 0.02f) {
                normalsUnit = false
            }
        }

        var t = 0
        while (t + 2 < mesh.indices.size) {
            val i0 = mesh.indices[t]
            val i1 = mesh.indices[t + 1]
            val i2 = mesh.indices[t + 2]
            if (i0 < 0 || i1 < 0 || i2 < 0 || i0 >= mesh.vertices.size || i1 >= mesh.vertices.size || i2 >= mesh.vertices.size) {
                indicesInBounds = false
                t += 3
                continue
            }
            val v0 = mesh.vertices[i0]
            val v1 = mesh.vertices[i1]
            val v2 = mesh.vertices[i2]
            val e1x = v1.x - v0.x; val e1y = v1.y - v0.y; val e1z = v1.z - v0.z
            val e2x = v2.x - v0.x; val e2y = v2.y - v0.y; val e2z = v2.z - v0.z
            val cx = e1y * e2z - e1z * e2y
            val cy = e1z * e2x - e1x * e2z
            val cz = e1x * e2y - e1y * e2x
            val area2 = sqrt(cx * cx + cy * cy + cz * cz)
            if (area2 < 1e-6f) {
                degenerate++
            } else {
                val avgNx = (v0.nx + v1.nx + v2.nx)
                val avgNy = (v0.ny + v1.ny + v2.ny)
                val avgNz = (v0.nz + v1.nz + v2.nz)
                val dot = cx * avgNx + cy * avgNy + cz * avgNz
                if (dot < -1e-4f) {
                    invertedWinding++
                }
            }
            t += 3
        }

        return MeshValidationReport(
            label = mesh.label,
            vertexCount = mesh.vertexCount,
            triangleCount = mesh.triangleCount,
            allFinite = allFinite,
            normalsUnit = normalsUnit,
            indicesInBounds = indicesInBounds,
            degenerateTriangles = degenerate,
            invertedWindingTriangles = invertedWinding
        )
    }
}
