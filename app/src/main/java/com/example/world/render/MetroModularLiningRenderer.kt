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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Render-only Central Metro modular lining renderer (`models/metro_floor_wall.glb` + `textures/wall_plain.jpg`).
 *
 * Hotfix highlights:
 * - Extracts embedded JPEG `baseColor` + `normal` maps directly from the SHA-256-verified GLB by
 *   material NAME (`SueloModular`, `ParedesModulares`) via [MetroModularGlbTextureExtractor].
 *   Replaces `gltfio` `UbershaderProvider` material reuse so custom 3-stream quads (`POSITION`,
 *   `TANGENTS`, `UV0` — NO `COLOR_0`, NO `UV1`) NEVER sample unbound vertex attributes (eliminating
 *   neon RGB rainbow striping and pitch-black vertex patches).
 * - Skips baked glossy `metallicRoughnessTexture` maps (0.27 floor / 0.165 wall) and applies matte/satin
 *   worn metro stone PBR presets via [MetroLiningMaterialPresets] (~6.67 MiB est. GPU savings).
 * - Tracks [engineGeneration] and validates `renderableManager.getInstance(e) != 0 && scene.hasEntity(e)`
 *   so [WorldChunkManager] only hides `station_floor`/`platform_tactile_strip` when lining is genuinely
 *   built, material-bound, and attached to the *current* Engine & Scene.
 */
class MetroModularLiningRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val assetManager: AssetManager,
    private val engineGeneration: Long = 1L
) {
    private val texturesToDestroy = ArrayList<Texture>(6)
    private var mappedPbrMaterial: Material? = null
    private var floorMaterialInstance: MaterialInstance? = null
    private var wallAccentMaterialInstance: MaterialInstance? = null

    private var wallPlainMaterial: Material? = null
    private var wallPlainMaterialInstance: MaterialInstance? = null

    private val floorEntities = ArrayList<WorldRenderEntity>(8)
    private val wallEntities = ArrayList<WorldRenderEntity>(16)
    private val liningEntities = ArrayList<WorldRenderEntity>(24)
    private val matrixScratch = FloatArray(16)

    var snapshot: MetroLiningDebugSnapshot = MetroLiningDebugSnapshot(enabled = true)
        private set

    private var builtForEngineGeneration: Long = -1L
    private var liningEnabled: Boolean = true
    private var hiddenForCruise: Boolean = false
    private var attached: Boolean = false
    private var loadAttempted: Boolean = false
    private var mipsOkCount: Int = 0
    private var mipsTotalCount: Int = 0

    val isActiveAndLoaded: Boolean
        get() = lifecycleState(engineGeneration, hiddenForCruise).isLiningReadyForCurrentEngine

    fun lifecycleState(expectedGeneration: Long, stationHiddenForCruise: Boolean): FloorLiningLifecycleState {
        val allValid = floorEntities.isNotEmpty() &&
            floorMaterialInstance != null &&
            floorEntities.all { item ->
                engine.renderableManager.getInstance(item.entity) != 0 &&
                    (stationHiddenForCruise || scene.hasEntity(item.entity))
            }
        return FloorLiningLifecycleState(
            engineGeneration = expectedGeneration,
            builtForEngineGeneration = builtForEngineGeneration,
            liningEnabledPref = liningEnabled,
            status = snapshot.status,
            floorEntityCount = floorEntities.size,
            allEntitiesValidAndInScene = allValid,
            stationHiddenForCruise = stationHiddenForCruise
        )
    }

    fun initializeOnce(initiallyVisible: Boolean): Boolean {
        if (loadAttempted && builtForEngineGeneration == engineGeneration && snapshot.status == "OK") {
            hiddenForCruise = !initiallyVisible
            syncAttachment()
            return isActiveAndLoaded
        }
        return buildAndAttachForCurrentEngine(initiallyVisible)
    }

    /**
     * Reconciles lining state on Activity reopen, resume, Surface recreate, or Engine-generation change.
     * Re-reads from disk if `onTrimMemory` evicted the buffer; restores procedural floor on any failure.
     */
    fun ensureReadyAndAttached(expectedGeneration: Long, stationHiddenForCruise: Boolean): Boolean {
        hiddenForCruise = stationHiddenForCruise
        if (!liningEnabled) {
            syncAttachment()
            return false
        }
        val decision = FloorVisibilityPolicy.decide(lifecycleState(expectedGeneration, stationHiddenForCruise))
        if (decision.requiresRebuild) {
            Log.i(TAG, "Rebuilding modular lining for engineGen=$expectedGeneration (built=$builtForEngineGeneration, entities=${floorEntities.size})")
            destroyEntitiesAndMaterialsOnly()
            loadAttempted = false
            return buildAndAttachForCurrentEngine(initiallyVisible = !stationHiddenForCruise)
        }
        // Re-assert attachment for any entity silently dropped by Scene/Engine transitions
        if (!stationHiddenForCruise && snapshot.status == "OK" && builtForEngineGeneration == engineGeneration) {
            for (item in liningEntities) {
                if (engine.renderableManager.getInstance(item.entity) != 0 && !scene.hasEntity(item.entity)) {
                    scene.addEntity(item.entity)
                }
            }
            attached = floorEntities.isNotEmpty() && floorEntities.all { scene.hasEntity(it.entity) }
        }
        return isActiveAndLoaded
    }

    private fun buildAndAttachForCurrentEngine(initiallyVisible: Boolean): Boolean {
        loadAttempted = true
        mipsOkCount = 0
        mipsTotalCount = 0
        val startNs = System.nanoTime()

        return runCatching {
            val buffer = MetroModularAssetCache.getOrLoad(assetManager)
                ?: error(MetroModularAssetCache.lastError ?: "Missing ${MetroModularAssetCache.ASSET_PATH}")

            val floorTexBytes = MetroModularGlbTextureExtractor.extractByMaterialName(
                buffer, MetroModularRoleCatalog.KEY_PLATFORM_FLOOR
            )
            val accentQuads = MetroModularLiningLayout.buildWallAccentQuads()

            com.example.graphics.MaterialFactory.ensureMaterialBuilderInitialized()
            val pbrMat = compileMappedPbrMaterial()
            mappedPbrMaterial = pbrMat

            val floorMat = createMappedInstance(
                material = pbrMat,
                name = "MetroFloorMattePbr",
                texIdPrefix = "suelo_modular",
                texBytes = floorTexBytes,
                preset = MetroLiningMaterialPresets.FLOOR
            )
            floorMaterialInstance = floorMat

            val usedRoles = LinkedHashSet<ModularPieceRole>()
            usedRoles.add(ModularPieceRole.PLATFORM_EDGE_FLOOR)
            usedRoles.add(ModularPieceRole.PLAIN_FLOOR)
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
                val ent = addLiningEntity(uploadQuads(quads), floorMat, castShadows = false, receiveShadows = true)
                floorEntities.add(ent)
            }
            if (floorEntities.isEmpty()) {
                error("No floor lining entities generated")
            }

            // Stage 2A: WALL_ACCENT (empty when unified onto crisp WALL_PLAIN — zero wasted uploads/draw calls).
            var wallAccentTris = 0
            if (accentQuads.isNotEmpty()) {
                val wallAccentTexBytes = MetroModularGlbTextureExtractor.extractByMaterialName(
                    buffer, MetroModularRoleCatalog.KEY_WALL_TILE_MAT
                )
                val wallAccentCrop = TextureCropRect(
                    x = MetroLiningMaterialPresets.WALL_ACCENT_CROP_X,
                    y = MetroLiningMaterialPresets.WALL_ACCENT_CROP_Y,
                    width = MetroLiningMaterialPresets.WALL_ACCENT_CROP_W,
                    height = MetroLiningMaterialPresets.WALL_ACCENT_CROP_H
                )
                val wallAccentMat = createMappedInstance(
                    material = pbrMat,
                    name = "MetroWallAccentMattePbr",
                    texIdPrefix = "paredes_modulares",
                    texBytes = wallAccentTexBytes,
                    preset = MetroLiningMaterialPresets.WALL_ACCENT,
                    cropRect = wallAccentCrop
                )
                wallAccentMaterialInstance = wallAccentMat
                usedRoles.add(ModularPieceRole.WALL_ACCENT)
                for ((cellIdx, quads) in accentQuads.groupBy { it.cellZIndex }.toSortedMap()) {
                    if (quads.isEmpty()) continue
                    cellSet.add(cellIdx)
                    wallAccentTris += quads.size * 2
                    wallEntities.add(addLiningEntity(uploadQuads(quads), wallAccentMat, castShadows = false, receiveShadows = true))
                }
            }

            // Stage 2B: WALL_PLAIN long runs using allowlisted seamless textures/wall_plain.jpg.
            var wallPlainTris = 0
            var estGpuBytes = MetroLiningMaterialPresets.ESTIMATED_GLB_TEXTURES_GPU_MIPS_BYTES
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
                    wallEntities.add(addLiningEntity(uploadQuads(quads), plainWallMat, castShadows = false, receiveShadows = true))
                }
            }

            builtForEngineGeneration = engineGeneration
            hiddenForCruise = !initiallyVisible
            attached = false // force clean attach pass
            syncAttachment(isBuildPhaseAttach = true)

            // Verify atomic post-condition before promoting snapshot.status to "OK"
            val hasRmCount = floorEntities.count { engine.renderableManager.getInstance(it.entity) != 0 }
            val inSceneCount = floorEntities.count { scene.hasEntity(it.entity) }
            val check = MetroLiningAttachmentPolicy.verify(
                LiningAttachmentCheckInput(
                    expectedEngineGeneration = engineGeneration,
                    builtForEngineGeneration = builtForEngineGeneration,
                    liningEnabled = liningEnabled,
                    hiddenForCruise = hiddenForCruise,
                    initiallyVisible = initiallyVisible,
                    status = snapshot.status,
                    floorEntityCount = floorEntities.size,
                    floorHasRenderableCount = hasRmCount,
                    floorInSceneCount = inSceneCount,
                    attached = attached,
                    isBuildPhaseAttach = true
                )
            )
            if (!check.verified) {
                error(check.diagnosticMessage)
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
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
                mipsOkCount = mipsOkCount,
                mipsTotalCount = mipsTotalCount,
                usedRoles = usedRoles.toList(),
                excludedRoles = listOf(ModularPieceRole.TRACK_BED, ModularPieceRole.CEILING),
                error = null
            )
            val summary = "Loaded matte PBR modular lining OK in ${elapsedMs}ms | gen=$engineGeneration " +
                "draws=${liningEntities.size} edgeF=$edgeFloorTris plainF=$plainFloorTris " +
                "wallA=$wallAccentTris wallP=$wallPlainTris cells=${cellSet.size} " +
                "mips=$mipsOkCount/$mipsTotalCount estGpu=${estGpuBytes / (1024 * 1024)}MiB"
            if (mipsOkCount < mipsTotalCount) Log.w(TAG, summary) else Log.i(TAG, summary)
            true
        }.getOrElse { err ->
            val msg = err.message ?: err.javaClass.simpleName
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            destroyEntitiesAndMaterialsOnly()
            liningEnabled = false
            builtForEngineGeneration = -1L
            hiddenForCruise = true
            attached = false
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
                mipsOkCount = mipsOkCount,
                mipsTotalCount = mipsTotalCount,
                usedRoles = emptyList(),
                excludedRoles = listOf(ModularPieceRole.TRACK_BED, ModularPieceRole.CEILING),
                error = msg
            )
            Log.e(TAG, "Failed initializing modular lining, restoring procedural floor: $msg", err)
            false
        }
    }

    private fun compileMappedPbrMaterial(): Material {
        val targetApi = when (engine.backend) {
            Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
            else -> MaterialBuilder.TargetApi.OPENGL
        }
        val frag = """
            void material(inout MaterialInputs material) {
                vec2 uv = getUV0();
                vec3 n = texture(materialParams_normalMap, uv).xyz * 2.0 - 1.0;
                n.xy *= clamp(materialParams.normalScale, 0.0, 1.0);
                material.normal = normalize(n);
                prepareMaterial(material);
                vec3 col = texture(materialParams_albedoMap, uv).rgb;
                material.baseColor = vec4(col, 1.0);
                material.metallic = 0.0;
                material.roughness = clamp(materialParams.roughnessVal, 0.08, 0.98);
                material.reflectance = clamp(materialParams.reflectanceVal, 0.05, 0.95);
            }
        """.trimIndent()
        val cacheKey = com.example.graphics.RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = "MetroLiningTexturedPbr",
            optionsSignature = "SURFACE|LIT|MOBILE|PERF|flipUV=false|uv=true",
            fragmentSource = frag,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        return com.example.graphics.RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val pkg = MaterialBuilder()
                    .name("MetroLiningTexturedPbr")
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(targetApi)
                    .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                    .flipUV(false)
                    .require(MaterialBuilder.VertexAttribute.UV0)
                    .samplerParameter(
                        MaterialBuilder.SamplerType.SAMPLER_2D,
                        MaterialBuilder.SamplerFormat.FLOAT,
                        MaterialBuilder.ParameterPrecision.DEFAULT,
                        "albedoMap"
                    )
                    .samplerParameter(
                        MaterialBuilder.SamplerType.SAMPLER_2D,
                        MaterialBuilder.SamplerFormat.FLOAT,
                        MaterialBuilder.ParameterPrecision.DEFAULT,
                        "normalMap"
                    )
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughnessVal")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "reflectanceVal")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "normalScale")
                    .material(frag)
                    .build()
                check(pkg.isValid) { "Failed compiling MetroLiningTexturedPbr material" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder().payload(buffer, buffer.remaining()).build(engine)
            }
        )
    }

    private data class TextureCropRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    private data class UploadedTexture(
        val texture: Texture,
        val hasMipmaps: Boolean
    )

    private fun createMappedInstance(
        material: Material,
        name: String,
        texIdPrefix: String,
        texBytes: ExtractedGlbMaterialTextures,
        preset: MetroLiningMaterialPreset,
        cropRect: TextureCropRect? = null
    ): MaterialInstance {
        val albedo = uploadJpegTexture(
            texId = "${texIdPrefix}_base_color",
            bytes = texBytes.baseColorJpeg,
            srgb = true,
            wrapRepeat = preset.wrapRepeat,
            cropRect = cropRect
        )
        val normal = texBytes.normalJpeg?.let {
            uploadJpegTexture(
                texId = "${texIdPrefix}_normal",
                bytes = it,
                srgb = false,
                wrapRepeat = preset.wrapRepeat,
                cropRect = cropRect
            )
        } ?: uploadFlatNormalTexture()

        val wrap = if (preset.wrapRepeat) TextureSampler.WrapMode.REPEAT else TextureSampler.WrapMode.CLAMP_TO_EDGE
        val albedoSampler = TextureSampler(
            if (albedo.hasMipmaps) TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR else TextureSampler.MinFilter.LINEAR,
            TextureSampler.MagFilter.LINEAR,
            wrap
        )
        val normalSampler = TextureSampler(
            if (normal.hasMipmaps) TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR else TextureSampler.MinFilter.LINEAR,
            TextureSampler.MagFilter.LINEAR,
            wrap
        )
        val inst = material.createInstance(name)
        try {
            inst.setParameter("albedoMap", albedo.texture, albedoSampler)
            inst.setParameter("normalMap", normal.texture, normalSampler)
            inst.setParameter("roughnessVal", preset.roughness)
            inst.setParameter("reflectanceVal", preset.reflectance)
            inst.setParameter("normalScale", preset.normalScale)
            return inst
        } catch (err: Throwable) {
            engine.destroyMaterialInstance(inst)
            throw err
        }
    }

    private fun toFilamentFormat(fmt: LiningInternalFormat): Texture.InternalFormat = when (fmt) {
        LiningInternalFormat.SRGB8_A8 -> Texture.InternalFormat.SRGB8_A8
        LiningInternalFormat.RGBA8 -> Texture.InternalFormat.RGBA8
    }

    private fun uploadJpegTexture(
        texId: String,
        bytes: ByteArray,
        srgb: Boolean,
        wrapRepeat: Boolean,
        cropRect: TextureCropRect? = null
    ): UploadedTexture {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inPremultiplied = false
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: error("BitmapFactory failed decoding $texId JPEG (${bytes.size} B)")
        val bitmap = if (cropRect != null) {
            try {
                Bitmap.createBitmap(decoded, cropRect.x, cropRect.y, cropRect.width, cropRect.height)
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        } else {
            decoded
        }
        try {
            val mipSpec = MetroLiningTextureSpecs.forUploadedTexture(
                id = texId,
                width = bitmap.width,
                height = bitmap.height,
                srgb = srgb,
                wrapRepeat = wrapRepeat,
                generateMipmaps = true
            )
            val filamentFormat = toFilamentFormat(mipSpec.internalFormat)
            val formatMipmappable = Texture.isTextureFormatMipmappable(engine, filamentFormat)

            if (formatMipmappable) {
                var tex: Texture? = null
                try {
                    tex = Texture.Builder()
                        .name(mipSpec.id)
                        .width(mipSpec.width)
                        .height(mipSpec.height)
                        .levels(mipSpec.levels)
                        .sampler(Texture.Sampler.SAMPLER_2D)
                        .format(filamentFormat)
                        .usage(mipSpec.usageFlags)
                        .build(engine)
                    TextureHelper.setBitmap(engine, tex, 0, bitmap)
                    tex.generateMipmaps(engine)
                    texturesToDestroy.add(tex)
                    mipsTotalCount++
                    mipsOkCount++
                    Log.i(
                        TAG,
                        "Uploaded $texId ${mipSpec.width}x${mipSpec.height} fmt=${mipSpec.internalFormat} " +
                            "usage=0x${mipSpec.usageFlags.toString(16)} levels=${mipSpec.levels} wrap=${mipSpec.wrapMode}"
                    )
                    return UploadedTexture(tex, hasMipmaps = true)
                } catch (err: Throwable) {
                    tex?.let { engine.destroyTexture(it) }
                    Log.w(
                        TAG,
                        "Mipmap upload failed for $texId (${mipSpec.width}x${mipSpec.height}, wrap=${mipSpec.wrapMode}, " +
                            "fmt=${mipSpec.internalFormat}); falling back to levels(1): ${err.message}"
                    )
                }
            } else {
                Log.w(
                    TAG,
                    "Format ${mipSpec.internalFormat} not mipmappable for $texId on backend=${engine.backend}; " +
                        "falling back to levels(1)"
                )
            }

            val baseSpec = MetroLiningTextureSpecs.forUploadedTexture(
                id = texId,
                width = bitmap.width,
                height = bitmap.height,
                srgb = srgb,
                wrapRepeat = wrapRepeat,
                generateMipmaps = false
            )
            val fallbackTex = Texture.Builder()
                .name("${baseSpec.id}_nomip")
                .width(baseSpec.width)
                .height(baseSpec.height)
                .levels(baseSpec.levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(toFilamentFormat(baseSpec.internalFormat))
                .usage(baseSpec.usageFlags)
                .build(engine)
            texturesToDestroy.add(fallbackTex)
            TextureHelper.setBitmap(engine, fallbackTex, 0, bitmap)
            mipsTotalCount++
            return UploadedTexture(fallbackTex, hasMipmaps = false)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun uploadFlatNormalTexture(): UploadedTexture {
        val buf = ByteBuffer.allocateDirect(4).apply {
            put(128.toByte()).put(128.toByte()).put(255.toByte()).put(255.toByte())
            flip()
        }
        val tex = Texture.Builder()
            .name("metro_flat_normal_1x1")
            .width(1).height(1).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.RGBA8)
            .usage(FilamentTextureUsageFlags.DEFAULT)
            .build(engine)
        texturesToDestroy.add(tex)
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE, 1, null, null))
        return UploadedTexture(tex, hasMipmaps = false)
    }

    private fun loadWallPlainMaterial(): MaterialInstance? {
        var uploadedTex: Texture? = null
        var compiledMat: Material? = null
        var createdInst: MaterialInstance? = null
        return runCatching {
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

            val uploaded = uploadJpegTexture(
                texId = "wall_plain_base_color",
                bytes = bytes,
                srgb = true,
                wrapRepeat = true
            )
            uploadedTex = uploaded.texture
            val preset = MetroLiningMaterialPresets.WALL_PLAIN
            val targetApi = when (engine.backend) {
                Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
                else -> MaterialBuilder.TargetApi.OPENGL
            }
            val frag = """
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec3 col = texture(materialParams_albedoMap, getUV0()).rgb;
                    material.baseColor = vec4(col, 1.0);
                    material.metallic = 0.0;
                    material.roughness = ${preset.roughness};
                    material.reflectance = ${preset.reflectance};
                }
            """.trimIndent()
            val cacheKey = com.example.graphics.RuntimeMaterialCache.keyFor(
                backend = targetApi.name,
                materialName = "WallPlainSeamless",
                optionsSignature = "SURFACE|LIT|MOBILE|PERF|flipUV=false|uv=true|r=${preset.roughness}|rf=${preset.reflectance}",
                fragmentSource = frag,
                targetApi = targetApi.name,
                platform = MaterialBuilder.Platform.MOBILE.name
            )
            compiledMat = com.example.graphics.RuntimeMaterialCache.shared.loadOrCompileWithFallback(
                key = cacheKey,
                compile = {
                    val pkg = MaterialBuilder()
                        .name("WallPlainSeamless")
                        .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                        .shading(MaterialBuilder.Shading.LIT)
                        .platform(MaterialBuilder.Platform.MOBILE)
                        .targetApi(targetApi)
                        .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                        .flipUV(false)
                        .require(MaterialBuilder.VertexAttribute.UV0)
                        .samplerParameter(
                            MaterialBuilder.SamplerType.SAMPLER_2D,
                            MaterialBuilder.SamplerFormat.FLOAT,
                            MaterialBuilder.ParameterPrecision.DEFAULT,
                            "albedoMap"
                        )
                        .material(frag)
                        .build()
                    check(pkg.isValid) { "Failed compiling WallPlainSeamless material" }
                    pkg.buffer
                },
                build = { buffer ->
                    Material.Builder().payload(buffer, buffer.remaining()).build(engine)
                }
            )
            createdInst = compiledMat.createInstance("WallPlainSeamlessInst")
            val sampler = TextureSampler(
                if (uploaded.hasMipmaps) TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR else TextureSampler.MinFilter.LINEAR,
                TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.REPEAT
            )
            createdInst.setParameter("albedoMap", uploaded.texture, sampler)

            wallPlainMaterial = compiledMat
            wallPlainMaterialInstance = createdInst
            createdInst
        }.getOrElse { err ->
            createdInst?.let { engine.destroyMaterialInstance(it) }
            compiledMat?.let { engine.destroyMaterial(it) }
            uploadedTex?.let { tex ->
                if (texturesToDestroy.remove(tex)) engine.destroyTexture(tex)
            }
            Log.e(TAG, "Failed loading WALL_PLAIN texture, continuing without WALL_PLAIN: ${err.message}", err)
            null
        }
    }

    fun setLiningEnabled(enabled: Boolean): Boolean {
        liningEnabled = enabled
        if (enabled && (builtForEngineGeneration != engineGeneration || snapshot.status != "OK")) {
            destroyEntitiesAndMaterialsOnly()
            builtForEngineGeneration = -1L
            loadAttempted = false
            snapshot = snapshot.copy(status = "LOADING", error = null)
            buildAndAttachForCurrentEngine(initiallyVisible = !hiddenForCruise)
        } else {
            syncAttachment()
        }
        snapshot = snapshot.copy(enabled = liningEnabled && snapshot.status == "OK")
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

    private fun syncAttachment(isBuildPhaseAttach: Boolean = false) {
        val shouldAttach = MetroLiningAttachmentPolicy.shouldAttach(
            liningEnabled = liningEnabled,
            hiddenForCruise = hiddenForCruise,
            builtForEngineGeneration = builtForEngineGeneration,
            expectedEngineGeneration = engineGeneration,
            floorEntityCount = floorEntities.size,
            status = snapshot.status,
            isBuildPhaseAttach = isBuildPhaseAttach
        )
        for (item in liningEntities) {
            if (shouldAttach) {
                if (!scene.hasEntity(item.entity)) scene.addEntity(item.entity)
            } else {
                if (scene.hasEntity(item.entity)) scene.remove(item.entity)
            }
        }
        attached = shouldAttach && floorEntities.all { scene.hasEntity(it.entity) }
    }

    private fun addLiningEntity(
        mesh: GeneratedMesh,
        material: MaterialInstance,
        castShadows: Boolean,
        receiveShadows: Boolean
    ): WorldRenderEntity {
        val entity = EntityManager.get().create()
        try {
            RenderableManager.Builder(1)
                .boundingBox(mesh.boundingBox)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
                .material(0, material)
                .castShadows(castShadows)
                .receiveShadows(receiveShadows)
                .build(engine, entity)
            val item = WorldRenderEntity(entity, mesh, 0.0, 0.0, 0.0, castShadows)
            liningEntities.add(item)
            return item
        } catch (err: Throwable) {
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
            mesh.destroy(engine)
            throw err
        }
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
            val quat = MetroLiningTangentMath.frameToTangentQuat(q.tx, q.ty, q.tz, q.nx, q.ny, q.nz)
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

        // Exact 3-stream layout matching MetroLiningVertexLayout (NO COLOR_0, NO UV1).
        val vb = VertexBuffer.Builder()
            .vertexCount(vertCount)
            .bufferCount(MetroLiningVertexLayout.BUFFER_COUNT)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        var ib: IndexBuffer? = null
        try {
            vb.setBufferAt(engine, 0, posBuf)
            vb.setBufferAt(engine, 1, tanBuf)
            vb.setBufferAt(engine, 2, uvBuf)

            ib = IndexBuffer.Builder()
                .indexCount(idxCount)
                .bufferType(IndexBuffer.Builder.IndexType.UINT)
                .build(engine)
            ib.setBuffer(engine, idxBuf)
        } catch (err: Throwable) {
            ib?.let { engine.destroyIndexBuffer(it) }
            engine.destroyVertexBuffer(vb)
            throw err
        }

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = ((maxX - minX) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((maxY - minY) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)
        return GeneratedMesh(vb, ib, idxCount, Box(cx, cy, cz, hx, hy, hz))
    }

    private fun destroyEntitiesAndMaterialsOnly() {
        for (item in liningEntities) {
            if (scene.hasEntity(item.entity)) scene.remove(item.entity)
            engine.destroyEntity(item.entity)
            EntityManager.get().destroy(item.entity)
            item.mesh.destroy(engine)
        }
        liningEntities.clear()
        floorEntities.clear()
        wallEntities.clear()
        attached = false
        floorMaterialInstance?.let { engine.destroyMaterialInstance(it) }
        floorMaterialInstance = null
        wallAccentMaterialInstance?.let { engine.destroyMaterialInstance(it) }
        wallAccentMaterialInstance = null
        mappedPbrMaterial?.let { engine.destroyMaterial(it) }
        mappedPbrMaterial = null
        wallPlainMaterialInstance?.let { engine.destroyMaterialInstance(it) }
        wallPlainMaterialInstance = null
        wallPlainMaterial?.let { engine.destroyMaterial(it) }
        wallPlainMaterial = null
        for (tex in texturesToDestroy) engine.destroyTexture(tex)
        texturesToDestroy.clear()
    }

    fun destroy() {
        destroyEntitiesAndMaterialsOnly()
        builtForEngineGeneration = -1L
    }

    companion object {
        private const val TAG = "MetroModularLining"
    }
}
