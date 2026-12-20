package com.example.world.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.world.GeneratedMesh
import com.example.world.WorldChunkManager
import com.example.world.WorldRenderEntity
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.android.TextureHelper
import com.google.android.filament.filamat.MaterialBuilder
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Render-only Central Metro modular lining renderer (`models/metro_floor_wall.glb` + `textures/wall_plain.jpg`).
 *
 * - Loads `metro_floor_wall.glb` ONCE via [MetroModularAssetCache] + Filament `AssetLoader`.
 * - Resolves GLB [MaterialInstance]s strictly by node/mesh/material NAME via [MetroModularRoleCatalog].
 * - Loads allowlisted `textures/wall_plain.jpg` (35,340 B, SHA-256 verified, 0.00% green) once with
 *   `WrapMode.REPEAT` + mipmaps for long [ModularPieceRole.WALL_PLAIN] runs.
 * - Keeps `WALL_ACCENT` strictly at station mouths (east portal, north portal, BAR_SOUTH_SHUTTER).
 * - Excludes `TRACK_BED`, `CEILING`, and `UNKNOWN`. Hides during `CRUISE`, disposes with [Engine].
 */
class MetroModularLiningRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val assetManager: AssetManager
) {
    private var materialProvider: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var materialSourceAsset: FilamentAsset? = null

    private var wallPlainMaterial: Material? = null
    private var wallPlainMaterialInstance: MaterialInstance? = null
    private var wallPlainTexture: Texture? = null

    private val liningEntities = ArrayList<WorldRenderEntity>(24)
    private val matrixScratch = FloatArray(16)

    var snapshot: MetroLiningDebugSnapshot = MetroLiningDebugSnapshot(enabled = true)
        private set

    private var liningEnabled: Boolean = true
    private var hiddenForCruise: Boolean = false
    private var attached: Boolean = false
    private var loadAttempted: Boolean = false

    val isActiveAndLoaded: Boolean
        get() = liningEnabled && snapshot.status == "OK" && liningEntities.isNotEmpty()

    fun initializeOnce(initiallyVisible: Boolean): Boolean {
        if (loadAttempted) return snapshot.status == "OK"
        loadAttempted = true
        val startNs = System.nanoTime()

        return runCatching {
            val buffer = MetroModularAssetCache.getOrLoad(assetManager)
                ?: error(MetroModularAssetCache.lastError ?: "Missing ${MetroModularAssetCache.ASSET_PATH}")

            val provider = UbershaderProvider(engine)
            val loader = AssetLoader(engine, provider, EntityManager.get())
            val resLoader = ResourceLoader(engine)
            val asset = loader.createAsset(buffer) ?: run {
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                error("gltfio createAsset returned null for ${MetroModularAssetCache.ASSET_PATH}")
            }
            resLoader.loadResources(asset)
            asset.releaseSourceData()

            // Resolve materials STRICTLY by node/mesh/material name (never by index).
            val rm = engine.renderableManager
            var floorMat: MaterialInstance? = null
            var wallAccentMat: MaterialInstance? = null
            val usedRoles = LinkedHashSet<ModularPieceRole>()

            for (entity in asset.entities) {
                val ri = rm.getInstance(entity)
                if (ri == 0) continue
                val entityName = asset.getName(entity)
                val primCount = rm.getPrimitiveCount(ri)
                for (p in 0 until primCount) {
                    val matInst = rm.getMaterialInstanceAt(ri, p) ?: continue
                    val role = MetroModularRoleCatalog.resolveRole(
                        nodeName = entityName,
                        meshName = entityName,
                        materialName = matInst.name
                    )
                    if (!MetroModularRoleCatalog.isAllowedInGameplay(role)) {
                        Log.i(TAG, "Skipping non-gameplay modular role=$role entity='$entityName' mat='${matInst.name}'")
                        continue
                    }
                    when (role) {
                        ModularPieceRole.PLATFORM_EDGE_FLOOR -> if (floorMat == null) {
                            floorMat = matInst
                            usedRoles.add(ModularPieceRole.PLATFORM_EDGE_FLOOR)
                            usedRoles.add(ModularPieceRole.PLAIN_FLOOR)
                        }
                        ModularPieceRole.WALL_ACCENT -> if (wallAccentMat == null) {
                            wallAccentMat = matInst
                            usedRoles.add(ModularPieceRole.WALL_ACCENT)
                        }
                        else -> Unit
                    }
                }
            }

            if (floorMat == null) {
                loader.destroyAsset(asset)
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                error("Floor material (SueloModular) not found by name in ${MetroModularAssetCache.ASSET_PATH}")
            }

            materialProvider = provider
            assetLoader = loader
            resourceLoader = resLoader
            materialSourceAsset = asset

            val cellSet = LinkedHashSet<Int>()

            // Stage 1: PLATFORM_EDGE_FLOOR + PLAIN_FLOOR batched per 16 m cell.
            val edgeRuns = MetroModularLiningLayout.buildCentralMetroEdgeRuns(WorldChunkManager.DOORWAY_BAYS_Z)
            val edgeQuads = MetroModularLiningLayout.buildPlatformEdgeFloorQuads(edgeRuns)
            val plainQuads = MetroModularLiningLayout.buildPlainFloorQuads(WorldChunkManager.DOORWAY_BAYS_Z)
            val edgeFloorTris = edgeQuads.size * 2
            val plainFloorTris = plainQuads.size * 2

            val combinedFloorByCell = (edgeQuads + plainQuads).groupBy { it.cellZIndex }
            for ((cellIdx, quads) in combinedFloorByCell.toSortedMap()) {
                if (quads.isEmpty()) continue
                cellSet.add(cellIdx)
                addLiningEntity(uploadQuads(quads), floorMat, castShadows = false, receiveShadows = true)
            }

            // Stage 2A: WALL_ACCENT strictly on station mouths.
            var wallAccentTris = 0
            if (wallAccentMat != null) {
                val accentByCell = MetroModularLiningLayout.buildWallAccentQuads().groupBy { it.cellZIndex }
                for ((cellIdx, quads) in accentByCell.toSortedMap()) {
                    if (quads.isEmpty()) continue
                    cellSet.add(cellIdx)
                    wallAccentTris += quads.size * 2
                    addLiningEntity(uploadQuads(quads), wallAccentMat, castShadows = false, receiveShadows = true)
                }
            } else {
                Log.w(TAG, "WALL_ACCENT material (ParedesModulares) missing by name; skipping mouth accents.")
            }

            // Stage 2B: WALL_PLAIN long runs using allowlisted seamless textures/wall_plain.jpg.
            var wallPlainTris = 0
            var estGpuBytes = MetroModularAssetCache.ESTIMATED_GPU_MIPS_BYTES
            var totalDiskBytes = MetroModularAssetCache.cachedBytes
            val plainWallMat = loadWallPlainMaterial()
            if (plainWallMat != null) {
                usedRoles.add(ModularPieceRole.WALL_PLAIN)
                estGpuBytes += MetroModularLiningLayout.WALL_PLAIN_ESTIMATED_GPU_MIPS_BYTES
                totalDiskBytes += MetroModularLiningLayout.WALL_PLAIN_EXPECTED_BYTES
                val plainWallByCell = MetroModularLiningLayout.buildWallPlainQuads().groupBy { it.cellZIndex }
                for ((cellIdx, quads) in plainWallByCell.toSortedMap()) {
                    if (quads.isEmpty()) continue
                    cellSet.add(cellIdx)
                    wallPlainTris += quads.size * 2
                    addLiningEntity(uploadQuads(quads), plainWallMat, castShadows = false, receiveShadows = true)
                }
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            hiddenForCruise = !initiallyVisible
            syncAttachment()

            snapshot = MetroLiningDebugSnapshot(
                enabled = liningEnabled,
                status = "OK",
                scale = MetroModularLiningLayout.CANONICAL_SCALE,
                loadTimeMs = elapsedMs,
                shaVerifyMs = MetroModularAssetCache.lastShaVerifyMs.coerceAtLeast(0L),
                diskBytes = totalDiskBytes,
                estimatedGpuMipsBytes = estGpuBytes,
                drawCalls = liningEntities.size,
                edgeFloorTriangles = edgeFloorTris,
                plainFloorTriangles = plainFloorTris,
                wallAccentTriangles = wallAccentTris,
                wallPlainTriangles = wallPlainTris,
                cellCount = cellSet.size,
                usedRoles = usedRoles.toList(),
                excludedRoles = listOf(ModularPieceRole.TRACK_BED, ModularPieceRole.CEILING),
                error = null
            )
            Log.i(
                TAG,
                "Loaded modular lining OK in ${elapsedMs}ms | draws=${liningEntities.size} " +
                    "edgeF=$edgeFloorTris plainF=$plainFloorTris wallA=$wallAccentTris wallP=$wallPlainTris " +
                    "cells=${cellSet.size} roles=$usedRoles"
            )
            true
        }.getOrElse { err ->
            val msg = err.message ?: err.javaClass.simpleName
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            liningEnabled = false
            hiddenForCruise = true
            syncAttachment()
            snapshot = MetroLiningDebugSnapshot(
                enabled = false,
                status = "FAILED",
                scale = MetroModularLiningLayout.CANONICAL_SCALE,
                loadTimeMs = elapsedMs,
                shaVerifyMs = MetroModularAssetCache.lastShaVerifyMs.coerceAtLeast(0L),
                diskBytes = 0,
                estimatedGpuMipsBytes = 0L,
                drawCalls = 0,
                edgeFloorTriangles = 0,
                plainFloorTriangles = 0,
                wallAccentTriangles = 0,
                wallPlainTriangles = 0,
                cellCount = 0,
                usedRoles = emptyList(),
                excludedRoles = listOf(ModularPieceRole.TRACK_BED, ModularPieceRole.CEILING),
                error = msg
            )
            Log.e(TAG, "Failed initializing modular lining, defaulting OFF: $msg", err)
            false
        }
    }

    private fun loadWallPlainMaterial(): MaterialInstance? = runCatching {
        val bytes = assetManager.open(MetroModularLiningLayout.WALL_PLAIN_TEXTURE_PATH).use { it.readBytes() }
        if (bytes.size != MetroModularLiningLayout.WALL_PLAIN_EXPECTED_BYTES) {
            error("wall_plain.jpg size mismatch: got=${bytes.size} expected=${MetroModularLiningLayout.WALL_PLAIN_EXPECTED_BYTES}")
        }
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
        if (sha != MetroModularLiningLayout.WALL_PLAIN_EXPECTED_SHA256) {
            error("wall_plain.jpg SHA-256 mismatch: got=$sha")
        }

        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: error("BitmapFactory failed decoding ${MetroModularLiningLayout.WALL_PLAIN_TEXTURE_PATH}")
        val maxDim = max(bitmap.width, bitmap.height)
        val mipLevels = (floor(ln(maxDim.toDouble()) / ln(2.0)).toInt() + 1).coerceAtLeast(1)

        val tex = Texture.Builder()
            .width(bitmap.width)
            .height(bitmap.height)
            .levels(mipLevels)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.SRGB8_A8)
            .build(engine)
        TextureHelper.setBitmap(engine, tex, 0, bitmap)
        tex.generateMipmaps(engine)
        bitmap.recycle()

        val targetApi = when (engine.backend) {
            Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
            else -> MaterialBuilder.TargetApi.OPENGL
        }
        val pkg = MaterialBuilder()
            .name("WallPlainSeamless")
            .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
            .shading(MaterialBuilder.Shading.LIT)
            .platform(MaterialBuilder.Platform.MOBILE)
            .targetApi(targetApi)
            .optimization(MaterialBuilder.Optimization.NONE)
            .require(MaterialBuilder.VertexAttribute.UV0)
            .samplerParameter(
                MaterialBuilder.SamplerType.SAMPLER_2D,
                MaterialBuilder.SamplerFormat.FLOAT,
                MaterialBuilder.ParameterPrecision.DEFAULT,
                "albedoMap"
            )
            .material(
                """
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec3 col = texture(materialParams_albedoMap, getUV0()).rgb;
                    material.baseColor = vec4(col, 1.0);
                    material.metallic = 0.0;
                    material.roughness = 0.72;
                    material.reflectance = 0.35;
                }
                """.trimIndent()
            )
            .build()
        check(pkg.isValid) { "Failed compiling WallPlainSeamless material" }

        val mat = Material.Builder().payload(pkg.buffer, pkg.buffer.remaining()).build(engine)
        val inst = mat.createInstance()
        val sampler = TextureSampler(
            TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
            TextureSampler.MagFilter.LINEAR,
            TextureSampler.WrapMode.REPEAT
        )
        inst.setParameter("albedoMap", tex, sampler)

        wallPlainTexture = tex
        wallPlainMaterial = mat
        wallPlainMaterialInstance = inst
        inst
    }.getOrElse { err ->
        Log.e(TAG, "Failed loading WALL_PLAIN texture, continuing without WALL_PLAIN: ${err.message}", err)
        null
    }

    fun setLiningEnabled(enabled: Boolean): Boolean {
        if (enabled && snapshot.status != "OK") {
            liningEnabled = false
            snapshot = snapshot.copy(enabled = false)
            syncAttachment()
            return false
        }
        liningEnabled = enabled
        snapshot = snapshot.copy(enabled = enabled)
        syncAttachment()
        return isActiveAndLoaded
    }

    fun setHiddenForCruise(hidden: Boolean) {
        if (hiddenForCruise == hidden) return
        hiddenForCruise = hidden
        syncAttachment()
    }

    fun updateTransforms(camX: Double, camY: Double, camZ: Double) {
        if (!attached || liningEntities.isEmpty()) return
        val tm = engine.transformManager
        val m = matrixScratch
        for (item in liningEntities) {
            val ti = tm.getInstance(item.entity)
            if (ti == 0) continue
            m[0] = 1f; m[1] = 0f; m[2] = 0f; m[3] = 0f
            m[4] = 0f; m[5] = 1f; m[6] = 0f; m[7] = 0f
            m[8] = 0f; m[9] = 0f; m[10] = 1f; m[11] = 0f
            m[12] = (item.worldX - camX).toFloat()
            m[13] = (item.worldY - camY).toFloat()
            m[14] = (item.worldZ - camZ).toFloat()
            m[15] = 1f
            tm.setTransform(ti, m)
        }
    }

    private fun syncAttachment() {
        val shouldAttach = liningEnabled && !hiddenForCruise && snapshot.status == "OK" && liningEntities.isNotEmpty()
        if (attached == shouldAttach) return
        attached = shouldAttach
        for (item in liningEntities) {
            if (shouldAttach) scene.addEntity(item.entity) else scene.remove(item.entity)
        }
    }

    private fun addLiningEntity(
        mesh: GeneratedMesh,
        material: MaterialInstance,
        castShadows: Boolean,
        receiveShadows: Boolean
    ) {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .build(engine, entity)
        liningEntities.add(WorldRenderEntity(entity, mesh, 0.0, 0.0, 0.0, castShadows))
    }

    private fun uploadQuads(quads: List<LiningQuadSpec>): GeneratedMesh {
        val vertCount = quads.size * 4
        val idxCount = quads.size * 6

        val posBuf = ByteBuffer.allocateDirect(vertCount * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val tanBuf = ByteBuffer.allocateDirect(vertCount * 4 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val uvBuf = ByteBuffer.allocateDirect(vertCount * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val idxBuf = ByteBuffer.allocateDirect(idxCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer()

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        quads.forEachIndexed { qi, q ->
            val quat = frameToTangentQuat(q.tx, q.ty, q.tz, q.nx, q.ny, q.nz)
            fun pushVert(x: Float, y: Float, z: Float, u: Float, v: Float) {
                posBuf.put(x).put(y).put(z)
                tanBuf.put(quat[0]).put(quat[1]).put(quat[2]).put(quat[3])
                uvBuf.put(u).put(v)
                minX = min(minX, x); maxX = max(maxX, x)
                minY = min(minY, y); maxY = max(maxY, y)
                minZ = min(minZ, z); maxZ = max(maxZ, z)
            }
            pushVert(q.x0, q.y0, q.z0, q.u0, q.v0)
            pushVert(q.x1, q.y1, q.z1, q.u1, q.v1)
            pushVert(q.x2, q.y2, q.z2, q.u2, q.v2)
            pushVert(q.x3, q.y3, q.z3, q.u3, q.v3)

            val base = qi * 4
            idxBuf.put(base).put(base + 1).put(base + 2)
            idxBuf.put(base).put(base + 2).put(base + 3)
        }
        posBuf.flip(); tanBuf.flip(); uvBuf.flip(); idxBuf.flip()

        val vb = VertexBuffer.Builder()
            .vertexCount(vertCount)
            .bufferCount(3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vb.setBufferAt(engine, 0, posBuf)
        vb.setBufferAt(engine, 1, tanBuf)
        vb.setBufferAt(engine, 2, uvBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(idxCount)
            .bufferType(IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        ib.setBuffer(engine, idxBuf)

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = ((maxX - minX) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((maxY - minY) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)
        return GeneratedMesh(vb, ib, idxCount, Box(cx, cy, cz, hx, hy, hz))
    }

    private fun frameToTangentQuat(
        txIn: Float, tyIn: Float, tzIn: Float,
        nxIn: Float, nyIn: Float, nzIn: Float
    ): FloatArray {
        val nLen = sqrt(nxIn * nxIn + nyIn * nyIn + nzIn * nzIn).coerceAtLeast(1e-6f)
        val nx = nxIn / nLen; val ny = nyIn / nLen; val nz = nzIn / nLen
        val tLen = sqrt(txIn * txIn + tyIn * tyIn + tzIn * tzIn).coerceAtLeast(1e-6f)
        val tx = txIn / tLen; val ty = tyIn / tLen; val tz = tzIn / tLen
        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx

        val trace = tx + by + nz
        val qw: Float; val qx: Float; val qy: Float; val qz: Float
        when {
            trace > 0f -> {
                val s = sqrt(trace + 1f) * 2f
                qw = 0.25f * s; qx = (bz - ny) / s; qy = (nx - tz) / s; qz = (ty - bx) / s
            }
            tx > by && tx > nz -> {
                val s = sqrt(1f + tx - by - nz) * 2f
                qw = (bz - ny) / s; qx = 0.25f * s; qy = (bx + ty) / s; qz = (nx + tz) / s
            }
            by > nz -> {
                val s = sqrt(1f + by - tx - nz) * 2f
                qw = (nx - tz) / s; qx = (bx + ty) / s; qy = 0.25f * s; qz = (ny + bz) / s
            }
            else -> {
                val s = sqrt(1f + nz - tx - by) * 2f
                qw = (ty - bx) / s; qx = (nx + tz) / s; qy = (ny + bz) / s; qz = 0.25f * s
            }
        }
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
        return floatArrayOf(qx / norm, qy / norm, qz / norm, qw / norm)
    }

    fun destroy() {
        for (item in liningEntities) {
            scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
        }
        liningEntities.clear()
        attached = false
        wallPlainMaterialInstance?.let { engine.destroyMaterialInstance(it) }
        wallPlainMaterialInstance = null
        wallPlainMaterial?.let { engine.destroyMaterial(it) }
        wallPlainMaterial = null
        wallPlainTexture?.let { engine.destroyTexture(it) }
        wallPlainTexture = null
        materialSourceAsset?.let { assetLoader?.destroyAsset(it) }
        materialSourceAsset = null
        resourceLoader?.destroy(); resourceLoader = null
        assetLoader?.destroy(); assetLoader = null
        materialProvider?.destroy(); materialProvider = null
    }

    companion object {
        private const val TAG = "MetroModularLining"
    }
}
