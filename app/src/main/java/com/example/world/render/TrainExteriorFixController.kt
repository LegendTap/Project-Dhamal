package com.example.world.render

import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.gltfio.FilamentAsset
import java.nio.ByteBuffer

/**
 * Runtime MaterialInstance override controller for `subway_car.glb` exterior materials.
 * Uses [MaterialInstance.duplicate] so every original gltfio texture/normal/alpha state is
 * preserved untouched for instant live toggling via `TRAIN FIX ON/OFF` without reloading the GLB.
 */
class TrainExteriorFixController(
    private val engine: Engine
) {
    private data class BoundPrimitive(
        val entity: Int,
        val primIndex: Int,
        val origMi: MaterialInstance,
        val fixedMi: MaterialInstance
    )

    private val boundPrimitives = ArrayList<BoundPrimitive>()
    private val createdInstances = HashMap<String, MaterialInstance>()
    private val originalByName = HashMap<String, MaterialInstance>()
    private val createdTextures = ArrayList<Texture>()

    var enabled: Boolean = true
        private set

    var tunedMaterialCount: Int = 0
        private set

    var doorVisualMode: String = "GLB"
        private set

    fun setDoorVisualMode(mode: String) {
        doorVisualMode = mode
    }

    fun snapshot(): TrainExteriorFixSnapshot = TrainExteriorFixSnapshot(
        enabled = enabled,
        tunedMaterialCount = tunedMaterialCount,
        platformLightsReserved = TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size,
        doorVisualMode = doorVisualMode
    )

    fun attachToAsset(asset: FilamentAsset) {
        clearBindings()
        val rm = engine.renderableManager
        val tunedNames = LinkedHashSet<String>()
        val linearClampSampler = TextureSampler(
            TextureSampler.MinFilter.NEAREST,
            TextureSampler.MagFilter.NEAREST,
            TextureSampler.WrapMode.CLAMP_TO_EDGE
        )

        for (entity in asset.entities) {
            val rInst = rm.getInstance(entity)
            if (rInst == 0) continue
            val primCount = rm.getPrimitiveCount(rInst)
            for (p in 0 until primCount) {
                val origMi = rm.getMaterialInstanceAt(rInst, p)
                val miName = origMi.name
                val spec = TrainExteriorFixPolicy.overrideForMaterial(miName) ?: continue
                originalByName.putIfAbsent(miName, origMi)

                val fixedMi = createdInstances.getOrPut(miName) {
                    buildFixedInstance(origMi, spec, linearClampSampler)
                }
                boundPrimitives.add(BoundPrimitive(entity, p, origMi, fixedMi))
                tunedNames.add(miName)
            }
        }
        tunedMaterialCount = tunedNames.size
        applyCurrentState()
        Log.i(
            TAG,
            "Attached exterior fix: enabled=$enabled tunedMaterials=$tunedNames boundPrims=${boundPrimitives.size}"
        )
    }

    /** Returns the original gltfio MaterialInstance for `SubwayCar_Door_Main`, if found on the asset. */
    fun findDoorMaterialOriginal(asset: FilamentAsset?): MaterialInstance? {
        originalByName[TrainDoorMeshLayout.SOURCE_MATERIAL_NAME]?.let { return it }
        if (asset == null) return null
        val rm = engine.renderableManager
        for (entity in asset.entities) {
            val rInst = rm.getInstance(entity)
            if (rInst == 0) continue
            for (p in 0 until rm.getPrimitiveCount(rInst)) {
                val mi = rm.getMaterialInstanceAt(rInst, p)
                if (mi.name == TrainDoorMeshLayout.SOURCE_MATERIAL_NAME) {
                    originalByName[mi.name] = mi
                    return mi
                }
            }
        }
        return null
    }

    /**
     * Binds an extracted `Object_7` door bay entity so it shares the exact `SubwayCar_Door_Main`
     * orig/fixed MaterialInstance pair and toggles live with `TRAIN FIX ON/OFF`.
     */
    fun bindExtraDoorEntity(entity: Int, fallbackOrigMi: MaterialInstance) {
        val matName = TrainDoorMeshLayout.SOURCE_MATERIAL_NAME
        val origMi = originalByName.getOrPut(matName) { fallbackOrigMi }
        val spec = TrainExteriorFixPolicy.overrideForMaterial(matName) ?: return
        val sampler = TextureSampler(
            TextureSampler.MinFilter.NEAREST,
            TextureSampler.MagFilter.NEAREST,
            TextureSampler.WrapMode.CLAMP_TO_EDGE
        )
        val fixedMi = createdInstances.getOrPut(matName) {
            buildFixedInstance(origMi, spec, sampler)
        }
        boundPrimitives.add(BoundPrimitive(entity, 0, origMi, fixedMi))
        val rm = engine.renderableManager
        val rInst = rm.getInstance(entity)
        if (rInst != 0) {
            rm.setMaterialInstanceAt(rInst, 0, if (enabled) fixedMi else origMi)
        }
    }

    fun setEnabled(newEnabled: Boolean): TrainExteriorFixSnapshot {
        if (enabled != newEnabled) {
            enabled = newEnabled
            applyCurrentState()
            Log.i(TAG, "TRAIN FIX toggled -> enabled=$enabled (tuned=$tunedMaterialCount, doors=$doorVisualMode)")
        }
        return snapshot()
    }

    private fun applyCurrentState() {
        val rm = engine.renderableManager
        for (bp in boundPrimitives) {
            val rInst = rm.getInstance(bp.entity)
            if (rInst != 0 && bp.primIndex < rm.getPrimitiveCount(rInst)) {
                rm.setMaterialInstanceAt(rInst, bp.primIndex, if (enabled) bp.fixedMi else bp.origMi)
            }
        }
    }

    private fun buildFixedInstance(
        origMi: MaterialInstance,
        spec: TrainExteriorMaterialOverride,
        mrSampler: TextureSampler
    ): MaterialInstance {
        val dup = MaterialInstance.duplicate(origMi, "${spec.materialName}_Fixed")
        val mat = dup.material
        val neutralMrTex = uploadNeutralMrTexture(spec.materialName, spec.targetMetallic, spec.targetRoughness)

        if (mat.hasParameter("baseColorFactor")) {
            dup.setParameter("baseColorFactor", spec.baseColorLiftR, spec.baseColorLiftG, spec.baseColorLiftB, 1.0f)
        }
        if (mat.hasParameter("metallicRoughnessMap")) {
            dup.setParameter("metallicRoughnessMap", neutralMrTex, mrSampler)
        }
        if (mat.hasParameter("metallicFactor")) {
            dup.setParameter("metallicFactor", 1.0f)
        }
        if (mat.hasParameter("roughnessFactor")) {
            dup.setParameter("roughnessFactor", 1.0f)
        }
        if (mat.hasParameter("reflectance")) {
            dup.setParameter("reflectance", spec.reflectance)
        }
        return dup
    }

    private fun uploadNeutralMrTexture(name: String, metallic: Float, roughness: Float): Texture {
        val bytes = TrainExteriorFixPolicy.packNeutralMrRgba(metallic, roughness)
        val buf = ByteBuffer.allocateDirect(4).apply {
            put(bytes)
            flip()
        }
        val tex = Texture.Builder()
            .name("${name}_neutral_mr_1x1")
            .width(1).height(1).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.RGBA8)
            .usage(FilamentTextureUsageFlags.DEFAULT)
            .build(engine)
        createdTextures.add(tex)
        tex.setImage(
            engine,
            0,
            Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE, 1, null, null)
        )
        return tex
    }

    private fun clearBindings() {
        boundPrimitives.clear()
        originalByName.clear()
        for (mi in createdInstances.values) engine.destroyMaterialInstance(mi)
        createdInstances.clear()
        for (tex in createdTextures) engine.destroyTexture(tex)
        createdTextures.clear()
        tunedMaterialCount = 0
    }

    fun destroy() {
        clearBindings()
    }

    companion object {
        private const val TAG = "TrainExteriorFix"
    }
}
