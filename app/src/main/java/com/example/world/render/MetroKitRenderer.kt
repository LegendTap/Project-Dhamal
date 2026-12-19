package com.example.world.render

import android.content.res.AssetManager
import android.util.Log
import com.example.world.AabbCollider
import com.example.world.streaming.StreamingQuality
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.FilamentInstance
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared-resource Filament renderer for MetroKit props.
 * Parses Metro.glb ONCE per Engine lifetime via MetroAssetCache and creates lightweight
 * FilamentInstance handles sharing all vertex/index buffers, textures, and materials.
 * Only entities belonging to each slot's USE NOW MetroKitPart are attached to the Scene;
 * all skipped station shell / glass / negative-scale nodes stay detached (zero draw calls).
 * Rebuilt cleanly on Engine recreation or backend switch.
 */
class MetroKitRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val assetManager: AssetManager
) {
    private data class PooledPropSlot(
        val instance: FilamentInstance,
        val entityIds: IntArray,
        val worldX: Double,
        val worldY: Double,
        val worldZ: Double,
        val yawRad: Float,
        val scale: Float,
        val localOffsetX: Float,
        val localOffsetY: Float,
        val localOffsetZ: Float
    )

    private var materialProvider: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var templateAsset: FilamentAsset? = null
    private val pooledInstances = arrayOfNulls<FilamentInstance>(POOL_SIZE)

    private val stationSlots = ArrayList<PooledPropSlot>()
    val stationColliders = ArrayList<AabbCollider>()
    private var attached: Boolean = true
    private var initialized: Boolean = false
    private val matrixScratch = FloatArray(16)

    val isReady: Boolean get() = initialized && templateAsset != null

    fun init(quality: StreamingQuality) {
        if (initialized) return
        initialized = true
        runCatching {
            val buffer = MetroAssetCache.getOrLoad(assetManager) ?: return
            val provider = UbershaderProvider(engine)
            val loader = AssetLoader(engine, provider, EntityManager.get())
            val resLoader = ResourceLoader(engine)

            // Parse Metro.glb once; allocate a fixed shared-resource pool of MetroKit instances.
            val asset = loader.createInstancedAsset(buffer, pooledInstances) ?: run {
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                return
            }
            resLoader.loadResources(asset)
            asset.releaseSourceData()
            // Do NOT attach the full asset scene; only selectively attach USE NOW prop entities.

            materialProvider = provider
            assetLoader = loader
            resourceLoader = resLoader
            templateAsset = asset

            val rm = engine.renderableManager
            for (inst in pooledInstances) {
                if (inst == null) continue
                for (entity in inst.entities) {
                    val rInst = rm.getInstance(entity)
                    if (rInst != 0) {
                        rm.setCastShadows(rInst, false)
                        rm.setReceiveShadows(rInst, true)
                    }
                }
            }

            rebuildStationProps(quality)
            Log.i(TAG, "MetroKit initialized: pool=$POOL_SIZE, activeStationProps=${stationSlots.size}")
        }.onFailure { err ->
            Log.e(TAG, "MetroKit init failed (continuing without Metro.glb props): ${err.message}", err)
        }
    }

    fun rebuildStationProps(quality: StreamingQuality) {
        clearStationProps()
        val asset = templateAsset ?: return
        val specs = MetroKit.resolveStationProps(quality)
        var slotIdx = 0
        for (spec in specs) {
            if (slotIdx >= pooledInstances.size) break
            val inst = pooledInstances[slotIdx++] ?: continue
            val entityList = ArrayList<Int>(spec.part.nodeNames.size)
            for (e in inst.entities) {
                val nm = asset.getName(e)
                if (nm != null && nm in spec.part.nodeNames) {
                    entityList.add(e)
                }
            }
            if (entityList.isEmpty()) continue
            val ids = entityList.toIntArray()
            if (attached) {
                scene.addEntities(ids)
            }
            spec.collider?.let { stationColliders.add(it) }
            stationSlots.add(
                PooledPropSlot(
                    instance = inst,
                    entityIds = ids,
                    worldX = spec.worldX,
                    worldY = spec.worldY,
                    worldZ = spec.worldZ,
                    yawRad = spec.yawRad,
                    scale = spec.scale,
                    localOffsetX = -spec.part.pivotOffsetX,
                    localOffsetY = -spec.part.pivotOffsetY,
                    localOffsetZ = -spec.part.pivotOffsetZ
                )
            )
        }
        Log.d(TAG, "Station MetroKit props bound: ${stationSlots.size}/${specs.size} (quality=$quality)")
    }

    fun setStationPropsAttached(attach: Boolean) {
        if (attached == attach) return
        attached = attach
        for (slot in stationSlots) {
            if (attach) {
                scene.addEntities(slot.entityIds)
            } else {
                scene.removeEntities(slot.entityIds)
            }
        }
    }

    fun updateTransforms(camX: Double, camY: Double, camZ: Double) {
        if (!attached || stationSlots.isEmpty()) return
        val tm = engine.transformManager
        val m = matrixScratch
        for (slot in stationSlots) {
            val c = cos(slot.yawRad) * slot.scale
            val s = sin(slot.yawRad) * slot.scale
            val tx = (slot.worldX - camX).toFloat()
            val ty = (slot.worldY - camY).toFloat()
            val tz = (slot.worldZ - camZ).toFloat()
            m[0] = c; m[1] = 0f; m[2] = -s; m[3] = 0f
            m[4] = 0f; m[5] = slot.scale; m[6] = 0f; m[7] = 0f
            m[8] = s; m[9] = 0f; m[10] = c; m[11] = 0f
            m[12] = tx + c * slot.localOffsetX + s * slot.localOffsetZ
            m[13] = ty + slot.scale * slot.localOffsetY
            m[14] = tz - s * slot.localOffsetX + c * slot.localOffsetZ
            m[15] = 1f
            val rootInst = tm.getInstance(slot.instance.root)
            if (rootInst != 0) {
                tm.setTransform(rootInst, m)
            }
        }
    }

    fun debugSummary(): String = "${MetroAssetCache.debugSummary()} P=${stationSlots.size}"

    private fun clearStationProps() {
        for (slot in stationSlots) {
            scene.removeEntities(slot.entityIds)
        }
        stationSlots.clear()
        stationColliders.clear()
    }

    fun destroy() {
        clearStationProps()
        templateAsset?.let { asset ->
            assetLoader?.destroyAsset(asset)
        }
        for (i in pooledInstances.indices) pooledInstances[i] = null
        templateAsset = null
        resourceLoader?.destroy(); resourceLoader = null
        assetLoader?.destroy(); assetLoader = null
        materialProvider?.destroy(); materialProvider = null
        initialized = false
    }

    companion object {
        private const val TAG = "MetroKitRenderer"
        private const val POOL_SIZE = MetroKit.MAX_PROPS_HIGH
    }
}
