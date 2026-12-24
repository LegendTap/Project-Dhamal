package com.example.world.render

import com.example.graphics.MaterialFactory
import com.example.world.GeneratedMesh
import com.example.world.WorldRenderEntity
import com.example.world.blueprint.LandmarkTier
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Dispatcher & thin Filament GPU uploader for all 21 atlas landmarks.
 * Spec generation is pure-Kotlin (JVM-testable); Filament types are confined solely to upload methods.
 */
object LandmarkBuilder {

    fun buildLandmarkSpec(landmarkId: String, ring: StreamingRing): RealizedLandmarkSpec? {
        val placement = LandmarkPlacementResolver.getById(landmarkId) ?: return null
        return buildLandmarkSpec(placement, ring)
    }

    fun buildLandmarkSpec(placement: ResolvedLandmarkPlacement, ring: StreamingRing): RealizedLandmarkSpec =
        when (placement.tier) {
            LandmarkTier.TIER_1_HERO -> HeroLandmarkLayouts.build(placement, ring)
            LandmarkTier.TIER_2_MAJOR -> MajorLandmarkLayouts.build(placement, ring)
        }

    fun buildAllSpecsForRing(ring: StreamingRing): List<RealizedLandmarkSpec> =
        LandmarkPlacementResolver.allPlacements.map { buildLandmarkSpec(it, ring) }

    fun materialForRole(materials: MaterialFactory, role: MeshMaterialRole): MaterialInstance =
        when (role) {
            MeshMaterialRole.CONCRETE_WALL -> materials.concreteInstance
            MeshMaterialRole.CONCRETE_FLOOR -> materials.concreteFloorInstance
            MeshMaterialRole.TILE_WALL -> materials.tileWallInstance
            MeshMaterialRole.RUSTED_METAL -> materials.rustedMetalInstance
            MeshMaterialRole.RAIL_METAL -> materials.railMetalInstance
            MeshMaterialRole.FLUORESCENT -> materials.fluorescentInstance
            MeshMaterialRole.EMERGENCY_LIGHT -> materials.emergencyLightInstance
            MeshMaterialRole.STATUS_GREEN_LED -> materials.statusGreenLedInstance
            MeshMaterialRole.SIGNAGE_AMBER -> materials.signageAmberInstance
            MeshMaterialRole.SIGNAGE_CYAN -> materials.signageCyanInstance
            MeshMaterialRole.GLASS_BLEND -> materials.glassTintInstance
            MeshMaterialRole.WATER_FILM -> materials.waterFilmInstance
            MeshMaterialRole.DARK_SILHOUETTE -> materials.silhouetteInstance
            MeshMaterialRole.BASALT_ROCK -> materials.basaltRockInstance
            MeshMaterialRole.BRECCIA_ROCK -> materials.brecciaRockInstance
            MeshMaterialRole.DAMP_BASALT -> materials.dampBasaltInstance
            MeshMaterialRole.CAVERN_STEEL -> materials.cavernSteelInstance
            MeshMaterialRole.SIGN_BACKPLATE -> materials.signBackplateInstance
        }

    fun uploadPureMesh(engine: Engine, mesh: PureMesh): GeneratedMesh {
        val vCount = mesh.vertices.size
        val iCount = mesh.indices.size
        // 3 pos + 4 quat/tangent placeholder (stored as packed normal for MeshGenerator compatibility) + 2 uv
        // Wait: match Filament standard Position + Tangent/Normal via float3 pos + float3 normal (encoded via VertexBuffer.VertexAttribute)
        // We pack position (12 B) + uv0 (8 B) + float4 tangent quat (16 B) = 36 B stride compatible with MaterialFactory LIT shaders!
        // Match MeshGenerator 3-stream layout (POSITION slot 0, TANGENTS FLOAT4 slot 1, UV0 FLOAT2 slot 2)
        val posBuf = ByteBuffer.allocateDirect(vCount * 12).order(ByteOrder.nativeOrder())
        val tanBuf = ByteBuffer.allocateDirect(vCount * 16).order(ByteOrder.nativeOrder())
        val uvBuf = ByteBuffer.allocateDirect(vCount * 8).order(ByteOrder.nativeOrder())
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY

        for (v in mesh.vertices) {
            posBuf.putFloat(v.x).putFloat(v.y).putFloat(v.z)
            val quat = normalToTangentQuat(v.nx, v.ny, v.nz)
            tanBuf.putFloat(quat[0]).putFloat(quat[1]).putFloat(quat[2]).putFloat(quat[3])
            uvBuf.putFloat(v.u).putFloat(v.v)
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        posBuf.flip(); tanBuf.flip(); uvBuf.flip()

        val iBufData = ByteBuffer.allocateDirect(iCount * 4).order(ByteOrder.nativeOrder())
        for (idx in mesh.indices) iBufData.putInt(idx)
        iBufData.flip()

        val vb = VertexBuffer.Builder()
            .vertexCount(vCount)
            .bufferCount(3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vb.setBufferAt(engine, 0, posBuf)
        vb.setBufferAt(engine, 1, tanBuf)
        vb.setBufferAt(engine, 2, uvBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(iCount)
            .bufferType(IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        ib.setBuffer(engine, iBufData)

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = ((maxX - minX) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((maxY - minY) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)

        return GeneratedMesh(
            vertexBuffer = vb,
            indexBuffer = ib,
            indexCount = iCount,
            boundingBox = Box(cx, cy, cz, hx, hy, hz)
        )
    }

    fun uploadLandmarkToFilament(
        engine: Engine,
        assembler: WorldRenderAssembler,
        materials: MaterialFactory,
        spec: RealizedLandmarkSpec,
        attachToScene: Boolean = false
    ): List<WorldRenderEntity> {
        val meshes = spec.buildBatchedMeshes()
        if (meshes.isEmpty()) return emptyList()
        val entities = ArrayList<WorldRenderEntity>(meshes.size)
        for (m in meshes) {
            val gpuMesh = uploadPureMesh(engine, m)
            val mat = materialForRole(materials, m.role)
            val castShadows = m.role != MeshMaterialRole.GLASS_BLEND &&
                m.role != MeshMaterialRole.WATER_FILM &&
                m.role != MeshMaterialRole.FLUORESCENT &&
                m.role != MeshMaterialRole.EMERGENCY_LIGHT &&
                m.role != MeshMaterialRole.SIGNAGE_AMBER &&
                m.role != MeshMaterialRole.SIGNAGE_CYAN &&
                m.role != MeshMaterialRole.DARK_SILHOUETTE
            val ent = assembler.createRenderable(
                mesh = gpuMesh,
                material = mat,
                castShadows = castShadows,
                receiveShadows = m.role != MeshMaterialRole.DARK_SILHOUETTE,
                attachToScene = attachToScene
            )
            entities.add(WorldRenderEntity(ent, gpuMesh, 0.0, 0.0, 0.0, castShadows))
        }
        return entities
    }

    /**
     * Packs an orthonormal frame quaternion aligning local +Z to the given surface normal (nx, ny, nz).
     */
    private fun normalToTangentQuat(nx: Float, ny: Float, nz: Float): FloatArray {
        // Pick reference tangent orthogonal to normal
        val upX: Float; val upY: Float; val upZ: Float
        if (kotlin.math.abs(ny) < 0.9f) {
            upX = 0f; upY = 1f; upZ = 0f
        } else {
            upX = 1f; upY = 0f; upZ = 0f
        }
        // T = normalize(up x N)
        var tx = upY * nz - upZ * ny
        var ty = upZ * nx - upX * nz
        var tz = upX * ny - upY * nx
        val tLen = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
        tx /= tLen; ty /= tLen; tz /= tLen
        // B = N x T
        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx

        // 3x3 rotation matrix [T B N] -> unit quaternion (x, y, z, w)
        val trace = tx + by + nz
        val qw: Float; val qx: Float; val qy: Float; val qz: Float
        when {
            trace > 0f -> {
                val s = kotlin.math.sqrt(trace + 1f) * 2f
                qw = 0.25f * s; qx = (bz - ny) / s; qy = (nx - tz) / s; qz = (ty - bx) / s
            }
            tx > by && tx > nz -> {
                val s = kotlin.math.sqrt(1f + tx - by - nz) * 2f
                qw = (bz - ny) / s; qx = 0.25f * s; qy = (bx + ty) / s; qz = (nx + tz) / s
            }
            by > nz -> {
                val s = kotlin.math.sqrt(1f + by - tx - nz) * 2f
                qw = (nx - tz) / s; qx = (bx + ty) / s; qy = 0.25f * s; qz = (ny + bz) / s
            }
            else -> {
                val s = kotlin.math.sqrt(1f + nz - tx - by) * 2f
                qw = (ty - bx) / s; qx = (nx + tz) / s; qy = (ny + bz) / s; qz = 0.25f * s
            }
        }
        val norm = kotlin.math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
        return floatArrayOf(qx / norm, qy / norm, qz / norm, qw / norm)
    }
}
