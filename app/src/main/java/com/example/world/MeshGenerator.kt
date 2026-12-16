package com.example.world

import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class GeneratedMesh(
    val vertexBuffer: VertexBuffer,
    val indexBuffer: IndexBuffer,
    val indexCount: Int,
    val boundingBox: Box
) {
    fun destroy(engine: Engine) {
        engine.destroyVertexBuffer(vertexBuffer)
        engine.destroyIndexBuffer(indexBuffer)
    }
}

enum class Axis { X, Y, Z }

class MeshBatchBuilder {
    private val positions = ArrayList<Float>(1024)
    private val tangents = ArrayList<Float>(1024)
    private val uvs = ArrayList<Float>(1024)
    private val indices = ArrayList<Int>(2048)

    private var minX = Float.POSITIVE_INFINITY
    private var minY = Float.POSITIVE_INFINITY
    private var minZ = Float.POSITIVE_INFINITY
    private var maxX = Float.NEGATIVE_INFINITY
    private var maxY = Float.NEGATIVE_INFINITY
    private var maxZ = Float.NEGATIVE_INFINITY

    val isEmpty: Boolean get() = indices.isEmpty()

    fun addBox(
        cx: Float,
        cy: Float,
        cz: Float,
        sx: Float,
        sy: Float,
        sz: Float,
        uvScale: Float = 0.5f
    ) {
        val hx = sx * 0.5f
        val hy = sy * 0.5f
        val hz = sz * 0.5f

        val x0 = cx - hx
        val x1 = cx + hx
        val y0 = cy - hy
        val y1 = cy + hy
        val z0 = cz - hz
        val z1 = cz + hz

        // +Z Front
        addQuad(
            x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1,
            0f, 0f, 1f, 1f, 0f, 0f,
            sx * uvScale, sy * uvScale
        )
        // -Z Back
        addQuad(
            x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0,
            0f, 0f, -1f, -1f, 0f, 0f,
            sx * uvScale, sy * uvScale
        )
        // +X Right
        addQuad(
            x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1,
            1f, 0f, 0f, 0f, 0f, -1f,
            sz * uvScale, sy * uvScale
        )
        // -X Left
        addQuad(
            x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0,
            -1f, 0f, 0f, 0f, 0f, 1f,
            sz * uvScale, sy * uvScale
        )
        // +Y Top
        addQuad(
            x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0,
            0f, 1f, 0f, 1f, 0f, 0f,
            sx * uvScale, sz * uvScale
        )
        // -Y Bottom
        addQuad(
            x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1,
            0f, -1f, 0f, 1f, 0f, 0f,
            sx * uvScale, sz * uvScale
        )
    }

    fun addCylinder(
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
        length: Float,
        axis: Axis,
        segments: Int = 12,
        uvScale: Float = 0.5f
    ) {
        val halfLen = length * 0.5f
        val baseIndex = positions.size / 3
        val step = (2.0 * PI) / segments

        for (ring in 0..1) {
            val axial = if (ring == 0) -halfLen else halfLen
            val v = ring * length * uvScale
            for (i in 0..segments) {
                val theta = i * step
                val c = cos(theta).toFloat()
                val s = sin(theta).toFloat()
                val u = (i.toFloat() / segments) * (2f * PI.toFloat() * radius * uvScale)

                val px: Float
                val py: Float
                val pz: Float
                val nx: Float
                val ny: Float
                val nz: Float
                val tx: Float
                val ty: Float
                val tz: Float

                when (axis) {
                    Axis.Y -> {
                        px = cx + radius * c
                        py = cy + axial
                        pz = cz + radius * s
                        nx = c; ny = 0f; nz = s
                        tx = -s; ty = 0f; tz = c
                    }
                    Axis.X -> {
                        px = cx + axial
                        py = cy + radius * c
                        pz = cz + radius * s
                        nx = 0f; ny = c; nz = s
                        tx = 0f; ty = -s; tz = c
                    }
                    Axis.Z -> {
                        px = cx + radius * c
                        py = cy + radius * s
                        pz = cz + axial
                        nx = c; ny = s; nz = 0f
                        tx = -s; ty = c; tz = 0f
                    }
                }
                addVertex(px, py, pz, nx, ny, nz, tx, ty, tz, u, v)
            }
        }

        val stride = segments + 1
        for (i in 0 until segments) {
            val a = baseIndex + i
            val b = baseIndex + i + 1
            val c = baseIndex + stride + i + 1
            val d = baseIndex + stride + i
            indices.add(a); indices.add(b); indices.add(c)
            indices.add(a); indices.add(c); indices.add(d)
        }
    }

    private fun addQuad(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float,
        uMax: Float, vMax: Float
    ) {
        val base = positions.size / 3
        addVertex(x0, y0, z0, nx, ny, nz, tx, ty, tz, 0f, 0f)
        addVertex(x1, y1, z1, nx, ny, nz, tx, ty, tz, uMax, 0f)
        addVertex(x2, y2, z2, nx, ny, nz, tx, ty, tz, uMax, vMax)
        addVertex(x3, y3, z3, nx, ny, nz, tx, ty, tz, 0f, vMax)

        indices.add(base)
        indices.add(base + 1)
        indices.add(base + 2)
        indices.add(base)
        indices.add(base + 2)
        indices.add(base + 3)
    }

    private fun addVertex(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float,
        u: Float, v: Float
    ) {
        positions.add(x)
        positions.add(y)
        positions.add(z)

        minX = min(minX, x); maxX = max(maxX, x)
        minY = min(minY, y); maxY = max(maxY, y)
        minZ = min(minZ, z); maxZ = max(maxZ, z)

        val quat = packTbnQuaternion(nx, ny, nz, tx, ty, tz)
        tangents.add(quat[0])
        tangents.add(quat[1])
        tangents.add(quat[2])
        tangents.add(quat[3])

        uvs.add(u)
        uvs.add(v)
    }

    fun build(engine: Engine): GeneratedMesh {
        val vertexCount = positions.size / 3
        require(vertexCount > 0 && indices.isNotEmpty()) {
            "Cannot build empty procedural mesh"
        }

        val posBuffer = ByteBuffer.allocateDirect(positions.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply {
                positions.forEach { put(it) }
                flip()
            }

        val tanBuffer = ByteBuffer.allocateDirect(tangents.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply {
                tangents.forEach { put(it) }
                flip()
            }

        val uvBuffer = ByteBuffer.allocateDirect(uvs.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply {
                uvs.forEach { put(it) }
                flip()
            }

        val idxBuffer = ByteBuffer.allocateDirect(indices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer().apply {
                indices.forEach { put(it) }
                flip()
            }

        val vertexBuffer = VertexBuffer.Builder()
            .vertexCount(vertexCount)
            .bufferCount(3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)

        vertexBuffer.setBufferAt(engine, 0, posBuffer)
        vertexBuffer.setBufferAt(engine, 1, tanBuffer)
        vertexBuffer.setBufferAt(engine, 2, uvBuffer)

        val indexBuffer = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        indexBuffer.setBuffer(engine, idxBuffer)

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = max(0.05f, (maxX - minX) * 0.5f)
        val hy = max(0.05f, (maxY - minY) * 0.5f)
        val hz = max(0.05f, (maxZ - minZ) * 0.5f)

        return GeneratedMesh(
            vertexBuffer = vertexBuffer,
            indexBuffer = indexBuffer,
            indexCount = indices.size,
            boundingBox = Box(cx, cy, cz, hx, hy, hz)
        )
    }

    private fun packTbnQuaternion(
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float
    ): FloatArray {
        // Right-handed bitangent B = N x T
        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx

        // Rotation matrix columns [T, B, N]
        val m00 = tx; val m01 = bx; val m02 = nx
        val m10 = ty; val m11 = by; val m12 = ny
        val m20 = tz; val m21 = bz; val m22 = nz

        val trace = m00 + m11 + m22
        var qx: Float
        var qy: Float
        var qz: Float
        var qw: Float

        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            qw = 0.25f * s
            qx = (m21 - m12) / s
            qy = (m02 - m20) / s
            qz = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = sqrt(1f + m00 - m11 - m22) * 2f
            qw = (m21 - m12) / s
            qx = 0.25f * s
            qy = (m01 + m10) / s
            qz = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = sqrt(1f + m11 - m00 - m22) * 2f
            qw = (m02 - m20) / s
            qx = (m01 + m10) / s
            qy = 0.25f * s
            qz = (m12 + m21) / s
        } else {
            val s = sqrt(1f + m22 - m00 - m11) * 2f
            qw = (m10 - m01) / s
            qx = (m02 + m20) / s
            qy = (m12 + m21) / s
            qz = 0.25f * s
        }

        val len = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
        return floatArrayOf(qx / len, qy / len, qz / len, qw / len)
    }
}

object MeshGenerator {
    fun buildSingleBox(
        engine: Engine,
        sx: Float,
        sy: Float,
        sz: Float,
        uvScale: Float = 0.5f
    ): GeneratedMesh = MeshBatchBuilder().apply {
        addBox(0f, 0f, 0f, sx, sy, sz, uvScale)
    }.build(engine)

    fun buildPlayerSilhouetteMesh(engine: Engine): GeneratedMesh {
        val batch = MeshBatchBuilder()
        // Boots & legs
        batch.addBox(-0.12f, 0.44f, 0f, 0.16f, 0.88f, 0.18f, 1.0f)
        batch.addBox(0.12f, 0.44f, 0f, 0.16f, 0.88f, 0.18f, 1.0f)
        // Torso & shoulders
        batch.addBox(0f, 1.18f, 0f, 0.46f, 0.62f, 0.26f, 1.0f)
        // Backpack / rig
        batch.addBox(0f, 1.22f, -0.18f, 0.30f, 0.42f, 0.14f, 1.0f)
        // Arms
        batch.addBox(-0.30f, 1.14f, 0.02f, 0.13f, 0.56f, 0.14f, 1.0f)
        batch.addBox(0.30f, 1.14f, 0.02f, 0.13f, 0.56f, 0.14f, 1.0f)
        // Head & visor silhouette
        batch.addCylinder(0f, 1.63f, 0f, 0.13f, 0.24f, Axis.Y, 10, 1.0f)
        return batch.build(engine)
    }
}
