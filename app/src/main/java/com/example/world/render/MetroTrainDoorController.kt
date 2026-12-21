package com.example.world.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.graphics.MaterialFactory
import com.example.world.EmissiveClampSpec
import com.example.world.GeneratedMesh
import com.example.world.MetroTrainGeometrySpec
import com.example.world.TrainAttachedEntity
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.android.TextureHelper
import com.google.android.filament.filamat.MaterialBuilder
import com.google.android.filament.gltfio.FilamentAsset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Runtime controller for `metro_train.glb` doors, paired doorway glass, shadow-casting split,
 * and non-blooming emissiveFactor clamps (`DriverCabin`, `CabezaTren`).
 *
 * Uses dedicated `MaterialBuilder` shaders (`MetroTrainDoorPbr` MASKED + `MetroTrainDoorGlass`
 * FADE) instead of reusing `gltfio` `UbershaderProvider` `MaterialInstance`s on custom
 * 3-stream meshes, eliminating the invisible-door attribute-binding bug seen on Vulkan hardware
 * and scaling both diffuse tint and specular reflection by alpha to prevent flashlight glare.
 */
class MetroTrainDoorController(
    private val engine: Engine,
    private val scene: Scene
) {
    private data class BoundEmissive(
        val entity: Int,
        val primIndex: Int,
        val spec: EmissiveClampSpec,
        val origMi: MaterialInstance,
        val clampedMi: MaterialInstance
    )

    private data class AnimatedLeaf(
        val item: TrainAttachedEntity,
        val closedCenterZ: Double,
        val slideDeltaZ: Double
    )

    private data class UploadedTexture(
        val texture: Texture,
        val hasMipmaps: Boolean
    )

    private val boundEmissives = ArrayList<BoundEmissive>()
    private val createdEmissiveInstances = HashMap<String, MaterialInstance>()
    private val createdMaterials = ArrayList<Material>()
    private val createdInstances = ArrayList<MaterialInstance>()
    private val createdTextures = ArrayList<Texture>()
    private val animatedEastLeaves = ArrayList<AnimatedLeaf>()
    private var glassMaterialInstance: MaterialInstance? = null

    var enabled: Boolean = true
        private set

    var glassMode: TrainGlassMode = TrainGlassMode.CLEAR
        private set

    var doorVisualMode: String = "R46_SPLIT"
        private set

    var shadowDisabledMeshes: Int = 0
        private set

    var shadowEnabledMeshes: Int = 0
        private set

    var gangwayTriangles: Int = 0
        private set

    var splitDoorLeafCount: Int = 0
        private set

    var splitDoorGlassCount: Int = 0
        private set

    var fixedGlassTriangles: Int = 0
        private set

    fun snapshot(): TrainExteriorFixSnapshot = TrainExteriorFixSnapshot(
        enabled = enabled,
        tunedMaterialCount = boundEmissives.map { it.spec.materialName }.toSet().size,
        platformLightsReserved = TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size,
        doorVisualMode = doorVisualMode
    )

    /** Configures shadows, clamps emissives, splits doors + paired glass, and attaches end storm doors. */
    fun attachAndBuild(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        materials: MaterialFactory,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ) {
        clearBindings()
        applyShadowSplit(asset)
        attachEmissiveClamps(asset)
        com.example.graphics.MaterialFactory.ensureMaterialBuilderInitialized()

        val doorMat = compileDoorMaskedPbrMaterial()
        val glassMat = compileDoorGlassMaterial()
        createdMaterials.add(doorMat)
        createdMaterials.add(glassMat)

        val sideOk = buildSplitSideDoors(asset, glbBytes, doorMat, renderAssembler, outAttachedStatics)
        val glassOk = buildSplitGlass(asset, glbBytes, glassMat, renderAssembler, outAttachedStatics)
        val endOk = buildFilteredEndDoors(asset, glbBytes, doorMat, renderAssembler, outAttachedStatics)
        doorVisualMode = when {
            sideOk && endOk && glassOk -> "R46_SPLIT"
            sideOk && endOk -> "R46_SPLIT_NOGLASS"
            sideOk -> "R46_SIDE"
            else -> "GLB_MERGED"
        }
        gangwayTriangles = MetroTrainGangwayBuilder.buildAndAttach(
            engine, materials, renderAssembler, outAttachedStatics
        )
        Log.i(
            TAG,
            "Configured metro_train.glb: mode=$doorVisualMode leaves=$splitDoorLeafCount " +
                "doorGlass=$splitDoorGlassCount fixedGlassTris=$fixedGlassTriangles " +
                "shadowOff=$shadowDisabledMeshes shadowOn=$shadowEnabledMeshes " +
                "emissiveClamped=${boundEmissives.size} gangwayTris=$gangwayTriangles"
        )
    }

    /** Updates East (+X) steel leaves and their paired doorway glass panes in lockstep with smooth ease. */
    fun updateDoors(doorClosedFraction: Float) {
        val rawOpen = (1.0f - doorClosedFraction).coerceIn(0f, 1f)
        val easedOpen = (rawOpen * rawOpen * (3f - 2f * rawOpen)).toDouble()
        for (leaf in animatedEastLeaves) {
            leaf.item.localZ = leaf.closedCenterZ + leaf.slideDeltaZ * easedOpen
        }
    }

    fun setEnabled(newEnabled: Boolean): TrainExteriorFixSnapshot {
        if (enabled != newEnabled) {
            enabled = newEnabled
            applyEmissiveState()
            Log.i(TAG, "TRAIN FIX toggled -> enabled=$enabled mode=$doorVisualMode")
        }
        return snapshot()
    }

    fun setGlassMode(mode: TrainGlassMode): TrainGlassMode {
        glassMode = mode
        applyGlassModeParams()
        Log.i(
            TAG,
            "Train glass mode -> $glassMode (blend=${mode.spec.blendingModeName} " +
                "alpha=${mode.spec.alpha} doubleSided=${mode.spec.doubleSided} " +
                "singleEff=${"%.3f".format(mode.spec.singlePaneEffectiveAlpha)})"
        )
        return glassMode
    }

    fun cycleGlassMode(): TrainGlassMode = setGlassMode(glassMode.next())

    private fun applyGlassModeParams() {
        val inst = glassMaterialInstance ?: return
        val spec = glassMode.spec
        inst.setParameter("glassBaseColor", spec.baseColorR, spec.baseColorG, spec.baseColorB, spec.alpha)
        inst.setParameter("glassRoughness", spec.roughness)
        inst.setParameter("glassReflectance", spec.reflectance)
        inst.setDoubleSided(spec.doubleSided)
        inst.setCullingMode(if (spec.doubleSided) Material.CullingMode.NONE else Material.CullingMode.BACK)
        inst.setDepthWrite(spec.depthWrite)
    }

    private fun applyShadowSplit(asset: FilamentAsset) {
        val rm = engine.renderableManager
        shadowDisabledMeshes = 0
        shadowEnabledMeshes = 0
        for (name in MetroTrainGeometrySpec.SHADOW_DISABLED_MESHES) {
            for (entity in asset.getEntitiesByName(name)) {
                val rInst = rm.getInstance(entity)
                if (rInst != 0) {
                    rm.setCastShadows(rInst, false)
                    rm.setReceiveShadows(rInst, true)
                    shadowDisabledMeshes++
                }
            }
        }
        for (name in MetroTrainGeometrySpec.SHADOW_ENABLED_MESHES) {
            for (entity in asset.getEntitiesByName(name)) {
                val rInst = rm.getInstance(entity)
                if (rInst != 0) {
                    rm.setCastShadows(rInst, true)
                    rm.setReceiveShadows(rInst, true)
                    shadowEnabledMeshes++
                }
            }
        }
    }

    private fun attachEmissiveClamps(asset: FilamentAsset) {
        val rm = engine.renderableManager
        val clampByName = MetroTrainGeometrySpec.EMISSIVE_CLAMPS.associateBy { it.materialName }
        for (entity in asset.entities) {
            val rInst = rm.getInstance(entity)
            if (rInst == 0) continue
            for (p in 0 until rm.getPrimitiveCount(rInst)) {
                val origMi = rm.getMaterialInstanceAt(rInst, p)
                val spec = clampByName[origMi.name] ?: continue
                val mat = origMi.material
                if (!mat.hasParameter("emissiveFactor")) {
                    Log.w(TAG, "Material ${origMi.name} has no emissiveFactor parameter; skipping clamp")
                    continue
                }
                val clampedMi = createdEmissiveInstances.getOrPut(spec.materialName) {
                    MaterialInstance.duplicate(origMi, "${spec.materialName}_Clamped").apply {
                        setParameter("emissiveFactor", spec.clampedFactor, spec.clampedFactor, spec.clampedFactor)
                    }
                }
                boundEmissives.add(BoundEmissive(entity, p, spec, origMi, clampedMi))
                Log.i(
                    TAG,
                    "Clamped ${spec.materialName} emissiveFactor: ${spec.originalStrength} -> ${spec.clampedFactor}"
                )
            }
        }
        applyEmissiveState()
    }

    private fun applyEmissiveState() {
        val rm = engine.renderableManager
        for (be in boundEmissives) {
            val rInst = rm.getInstance(be.entity)
            if (rInst != 0 && be.primIndex < rm.getPrimitiveCount(rInst)) {
                rm.setMaterialInstanceAt(rInst, be.primIndex, if (enabled) be.clampedMi else be.origMi)
            }
        }
    }

    private fun compileDoorMaskedPbrMaterial(): Material {
        val targetApi = when (engine.backend) {
            Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
            else -> MaterialBuilder.TargetApi.OPENGL
        }
        val frag = """
            void material(inout MaterialInputs material) {
                vec2 uv = getUV0();
                vec3 n = texture(materialParams_normalMap, uv).xyz * 2.0 - 1.0;
                material.normal = normalize(n);
                prepareMaterial(material);
                vec4 base = texture(materialParams_albedoMap, uv);
                material.baseColor = base;
                vec3 mr = texture(materialParams_mrMap, uv).rgb;
                material.metallic = clamp(mr.b, 0.0, 0.85);
                material.roughness = clamp(mr.g, 0.18, 0.95);
                material.ambientOcclusion = clamp(mr.r, 0.25, 1.0);
                material.reflectance = 0.55;
            }
        """.trimIndent()
        val cacheKey = com.example.graphics.RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = "MetroTrainDoorPbr",
            optionsSignature = "SURFACE|LIT|MASKED=${MetroTrainGeometrySpec.DOOR_MASK_CUTOFF}|ds=true|PERF|flipUV=false",
            fragmentSource = frag,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        return com.example.graphics.RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val pkg = MaterialBuilder()
                    .name("MetroTrainDoorPbr")
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .blending(MaterialBuilder.BlendingMode.MASKED)
                    .maskThreshold(MetroTrainGeometrySpec.DOOR_MASK_CUTOFF)
                    .doubleSided(true)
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
                    .samplerParameter(
                        MaterialBuilder.SamplerType.SAMPLER_2D,
                        MaterialBuilder.SamplerFormat.FLOAT,
                        MaterialBuilder.ParameterPrecision.DEFAULT,
                        "mrMap"
                    )
                    .material(frag)
                    .build()
                check(pkg.isValid) { "Failed compiling MetroTrainDoorPbr material" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder().payload(buffer, buffer.remaining()).build(engine)
            }
        )
    }

    private fun compileDoorGlassMaterial(): Material {
        val targetApi = when (engine.backend) {
            Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
            else -> MaterialBuilder.TargetApi.OPENGL
        }
        val frag = """
            void material(inout MaterialInputs material) {
                prepareMaterial(material);
                material.baseColor = materialParams.glassBaseColor;
                material.metallic = 0.0;
                material.roughness = materialParams.glassRoughness;
                material.reflectance = materialParams.glassReflectance;
            }
        """.trimIndent()
        val cacheKey = com.example.graphics.RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = "MetroTrainDoorGlass",
            optionsSignature = "SURFACE|LIT|FADE|dw=false|ds=false|PERF|flipUV=false",
            fragmentSource = frag,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        return com.example.graphics.RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val pkg = MaterialBuilder()
                    .name("MetroTrainDoorGlass")
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .blending(MaterialBuilder.BlendingMode.FADE)
                    .depthWrite(false)
                    .doubleSided(false)
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(targetApi)
                    .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                    .flipUV(false)
                    .require(MaterialBuilder.VertexAttribute.UV0)
                    .parameter(MaterialBuilder.UniformType.FLOAT4, "glassBaseColor")
                    .parameter(MaterialBuilder.UniformType.FLOAT, "glassRoughness")
                    .parameter(MaterialBuilder.UniformType.FLOAT, "glassReflectance")
                    .material(frag)
                    .build()
                check(pkg.isValid) { "Failed compiling MetroTrainDoorGlass material" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder().payload(buffer, buffer.remaining()).build(engine)
            }
        )
    }

    private fun createDoorMaterialInstance(
        material: Material,
        tex: GlbMaterialTextures
    ): MaterialInstance {
        val albedo = uploadImageTexture("${tex.materialName}_base", tex.baseColorBytes, srgb = true)
        val normal = tex.normalBytes?.let { uploadImageTexture("${tex.materialName}_normal", it, srgb = false) }
            ?: uploadSolidColorTexture("${tex.materialName}_flat_nrm", 128, 128, 255, 255)
        val mr = tex.metallicRoughnessBytes?.let { uploadImageTexture("${tex.materialName}_mr", it, srgb = false) }
            ?: uploadSolidColorTexture("${tex.materialName}_default_mr", 255, 115, 190, 255)

        fun samplerFor(uploaded: UploadedTexture): TextureSampler = TextureSampler(
            if (uploaded.hasMipmaps) TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR else TextureSampler.MinFilter.LINEAR,
            TextureSampler.MagFilter.LINEAR,
            TextureSampler.WrapMode.CLAMP_TO_EDGE
        )

        val inst = material.createInstance("${tex.materialName}_CustomPbr")
        inst.setMaskThreshold(tex.alphaCutoff)
        inst.setParameter("albedoMap", albedo.texture, samplerFor(albedo))
        inst.setParameter("normalMap", normal.texture, samplerFor(normal))
        inst.setParameter("mrMap", mr.texture, samplerFor(mr))
        createdInstances.add(inst)
        return inst
    }

    private fun uploadImageTexture(texId: String, bytes: ByteArray, srgb: Boolean): UploadedTexture {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inPremultiplied = false
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: error("BitmapFactory failed decoding $texId (${bytes.size} B)")
        try {
            val mipSpec = MetroLiningTextureSpecs.forUploadedTexture(
                id = texId,
                width = bitmap.width,
                height = bitmap.height,
                srgb = srgb,
                wrapRepeat = false,
                generateMipmaps = true
            )
            val format = if (srgb) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8
            if (Texture.isTextureFormatMipmappable(engine, format)) {
                var tex: Texture? = null
                try {
                    tex = Texture.Builder()
                        .name(mipSpec.id)
                        .width(mipSpec.width)
                        .height(mipSpec.height)
                        .levels(mipSpec.levels)
                        .sampler(Texture.Sampler.SAMPLER_2D)
                        .format(format)
                        .usage(mipSpec.usageFlags)
                        .build(engine)
                    TextureHelper.setBitmap(engine, tex, 0, bitmap)
                    tex.generateMipmaps(engine)
                    createdTextures.add(tex)
                    return UploadedTexture(tex, hasMipmaps = true)
                } catch (err: Throwable) {
                    tex?.let { engine.destroyTexture(it) }
                    Log.w(TAG, "Mipmap upload failed for $texId; falling back to levels(1): ${err.message}")
                }
            }
            val fallback = Texture.Builder()
                .name("${texId}_nomip")
                .width(bitmap.width)
                .height(bitmap.height)
                .levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(format)
                .usage(FilamentTextureUsageFlags.DEFAULT)
                .build(engine)
            createdTextures.add(fallback)
            TextureHelper.setBitmap(engine, fallback, 0, bitmap)
            return UploadedTexture(fallback, hasMipmaps = false)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun uploadSolidColorTexture(name: String, r: Int, g: Int, b: Int, a: Int): UploadedTexture {
        val buf = ByteBuffer.allocateDirect(4).apply {
            put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte())
            flip()
        }
        val tex = Texture.Builder()
            .name(name)
            .width(1).height(1).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.RGBA8)
            .usage(FilamentTextureUsageFlags.DEFAULT)
            .build(engine)
        createdTextures.add(tex)
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE, 1, null, null))
        return UploadedTexture(tex, hasMipmaps = false)
    }

    private fun buildSplitSideDoors(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        doorMat: Material,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Boolean = runCatching {
        val tex = MetroTrainDoorLayout.extractMaterialTextures(
            glbBytes, MetroTrainDoorLayout.SIDE_DOORS_MATERIAL_NAME
        ) ?: error("Missing ${MetroTrainDoorLayout.SIDE_DOORS_MATERIAL_NAME} textures in GLB")
        val leaves = MetroTrainDoorLayout.extractSlidingDoorLeaves(glbBytes)
        check(leaves.size == MetroTrainDoorLayout.EXPECTED_TOTAL_LEAVES) {
            "Unexpected leaf count=${leaves.size} (expected 32)"
        }
        val sideDoorInst = createDoorMaterialInstance(doorMat, tex)
        val builtEntities = ArrayList<Pair<MetroDoorLeafMesh, TrainAttachedEntity>>(leaves.size)
        for (leaf in leaves) {
            val gpu = uploadSubmesh(leaf.positions, leaf.tangents, leaf.uvs, leaf.indices)
            val entity = renderAssembler.createRenderable(gpu, sideDoorInst, castShadows = true, receiveShadows = true)
            builtEntities.add(
                leaf to TrainAttachedEntity(
                    entity = entity,
                    mesh = gpu,
                    localX = leaf.centerLocalX.toDouble(),
                    localY = leaf.centerLocalY.toDouble(),
                    localZ = leaf.centerLocalZ.toDouble()
                )
            )
        }
        // Only remove original merged entity after ALL 32 replacement leaves built successfully.
        val merged = asset.getEntitiesByName(MetroTrainDoorLayout.SIDE_DOORS_NODE_NAME)
        if (merged.isNotEmpty()) scene.removeEntities(merged)

        for ((leaf, attached) in builtEntities) {
            outAttachedStatics.add(attached)
            if (leaf.slidesWhenDocked) {
                animatedEastLeaves.add(
                    AnimatedLeaf(attached, leaf.centerLocalZ.toDouble(), leaf.maxOpenDeltaZ.toDouble())
                )
            }
        }
        splitDoorLeafCount = leaves.size
        true
    }.getOrElse { err ->
        Log.w(TAG, "Side door split failed; keeping merged train_PuertasLaterales", err)
        false
    }

    private fun buildSplitGlass(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        glassMat: Material,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Boolean = runCatching {
        val split = MetroTrainDoorLayout.extractSplitTrainGlass(glbBytes)
            ?: error("Failed splitting ${MetroTrainDoorLayout.GLASS_NODE_NAME}")
        check(split.doorGlassLeaves.size == MetroTrainDoorLayout.EXPECTED_TOTAL_LEAVES) {
            "Unexpected door glass leaf count=${split.doorGlassLeaves.size}"
        }
        val glassInst = glassMat.createInstance("MetroTrainDoorGlassInst")
        createdInstances.add(glassInst)
        glassMaterialInstance = glassInst
        applyGlassModeParams()

        val fixedGpu = uploadSubmesh(
            split.fixedGlassPositions, split.fixedGlassTangents, split.fixedGlassUvs, split.fixedGlassIndices
        )
        val fixedEntity = renderAssembler.createRenderable(fixedGpu, glassInst, castShadows = false, receiveShadows = true)
        val builtDoorGlass = ArrayList<Pair<MetroDoorLeafMesh, TrainAttachedEntity>>(split.doorGlassLeaves.size)
        for (leaf in split.doorGlassLeaves) {
            val gpu = uploadSubmesh(leaf.positions, leaf.tangents, leaf.uvs, leaf.indices)
            val entity = renderAssembler.createRenderable(gpu, glassInst, castShadows = false, receiveShadows = true)
            builtDoorGlass.add(
                leaf to TrainAttachedEntity(
                    entity = entity,
                    mesh = gpu,
                    localX = leaf.centerLocalX.toDouble(),
                    localY = leaf.centerLocalY.toDouble(),
                    localZ = leaf.centerLocalZ.toDouble()
                )
            )
        }
        // Only remove original train_glass after fixed glass + all 32 doorway panes built cleanly.
        val merged = asset.getEntitiesByName(MetroTrainDoorLayout.GLASS_NODE_NAME)
        if (merged.isNotEmpty()) scene.removeEntities(merged)

        outAttachedStatics.add(TrainAttachedEntity(fixedEntity, fixedGpu, 0.0, 0.0, 0.0))
        for ((leaf, attached) in builtDoorGlass) {
            outAttachedStatics.add(attached)
            if (leaf.slidesWhenDocked) {
                animatedEastLeaves.add(
                    AnimatedLeaf(attached, leaf.centerLocalZ.toDouble(), leaf.maxOpenDeltaZ.toDouble())
                )
            }
        }
        splitDoorGlassCount = split.doorGlassLeaves.size
        fixedGlassTriangles = split.fixedGlassTriangleCount
        Log.i(
            TAG,
            "Split train_glass: fixed=${split.fixedGlassTriangleCount} tris, " +
                "doorGlass=${split.doorGlassTotalTris} tris (${split.doorGlassLeaves.size} panes), " +
                "strippedCabNeg=${split.strippedCabNegGlassTris}, strippedCabPos=${split.strippedCabPosGlassTris}, " +
                "strippedGangwayNeg=${split.strippedGangwayNegGlassTris}, strippedGangwayPos=${split.strippedGangwayPosGlassTris}, " +
                "mode=$glassMode"
        )
        true
    }.getOrElse { err ->
        Log.w(TAG, "Glass split failed; keeping merged train_glass", err)
        false
    }

    private fun buildFilteredEndDoors(
        asset: FilamentAsset,
        glbBytes: ByteArray,
        doorMat: Material,
        renderAssembler: WorldRenderAssembler,
        outAttachedStatics: MutableList<TrainAttachedEntity>
    ): Boolean = runCatching {
        val tex = MetroTrainDoorLayout.extractMaterialTextures(
            glbBytes, MetroTrainDoorLayout.END_DOORS_MATERIAL_NAME
        ) ?: error("Missing ${MetroTrainDoorLayout.END_DOORS_MATERIAL_NAME} textures in GLB")
        val filtered = MetroTrainDoorLayout.extractFilteredEndDoors(glbBytes)
            ?: error("Failed filtering ${MetroTrainDoorLayout.END_DOORS_NODE_NAME}")

        val endDoorInst = createDoorMaterialInstance(doorMat, tex)
        val gpu = uploadSubmesh(filtered.positions, filtered.tangents, filtered.uvs, filtered.indices)
        val entity = renderAssembler.createRenderable(gpu, endDoorInst, castShadows = true, receiveShadows = true)

        // Only remove original entity after replacement built cleanly.
        val merged = asset.getEntitiesByName(MetroTrainDoorLayout.END_DOORS_NODE_NAME)
        if (merged.isNotEmpty()) scene.removeEntities(merged)

        outAttachedStatics.add(TrainAttachedEntity(entity, gpu, 0.0, 0.0, 0.0))
        Log.i(
            TAG,
            "Filtered train_PuertaDelantera: kept=${filtered.triangleCount} tris " +
                "(strippedGangway=${filtered.strippedGangwayTris}, strippedCabNeg=${filtered.strippedCabNegTris}, " +
                "strippedCabPos=${filtered.strippedCabPosTris})"
        )
        true
    }.getOrElse { err ->
        Log.w(TAG, "End/gangway door filter failed; keeping merged train_PuertaDelantera", err)
        false
    }

    private fun uploadSubmesh(
        positions: FloatArray,
        tangents: FloatArray,
        uvs: FloatArray,
        indices: IntArray
    ): GeneratedMesh {
        val vertCount = positions.size / 3
        val idxCount = indices.size
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(positions); flip()
        }
        val tanBuf = ByteBuffer.allocateDirect(tangents.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(tangents); flip()
        }
        val uvBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(uvs); flip()
        }
        val idxBuf = ByteBuffer.allocateDirect(idxCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(indices); flip()
        }
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertCount) {
            val x = positions[i * 3]; val y = positions[i * 3 + 1]; val z = positions[i * 3 + 2]
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
            minZ = min(minZ, z); maxZ = max(maxZ, z)
        }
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

        return GeneratedMesh(
            vb, ib, idxCount,
            Box(
                (minX + maxX) * 0.5f,
                (minY + maxY) * 0.5f,
                (minZ + maxZ) * 0.5f,
                ((maxX - minX) * 0.5f).coerceAtLeast(0.05f),
                ((maxY - minY) * 0.5f).coerceAtLeast(0.05f),
                ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)
            )
        )
    }

    private fun clearBindings() {
        animatedEastLeaves.clear()
        boundEmissives.clear()
        glassMaterialInstance = null
        for (mi in createdEmissiveInstances.values) engine.destroyMaterialInstance(mi)
        createdEmissiveInstances.clear()
        for (mi in createdInstances) engine.destroyMaterialInstance(mi)
        createdInstances.clear()
        for (m in createdMaterials) engine.destroyMaterial(m)
        createdMaterials.clear()
        for (t in createdTextures) engine.destroyTexture(t)
        createdTextures.clear()
        splitDoorLeafCount = 0
        splitDoorGlassCount = 0
        fixedGlassTriangles = 0
        shadowDisabledMeshes = 0
        shadowEnabledMeshes = 0
        gangwayTriangles = 0
    }

    fun destroy() {
        clearBindings()
    }

    companion object {
        private const val TAG = "MetroTrainDoors"
    }
}
