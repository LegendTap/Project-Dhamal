package com.example.world.render

import android.content.res.AssetManager
import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.FilamentInstance
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider

/**
 * Debug-only (POS DBG) renderer for models/test_modular.glb.
 * Lazy-loads ONLY when the user toggles the modular preview ON inside POS DBG, so normal gameplay
 * incurs zero GPU texture RAM (~64 MiB), zero parse time, and zero draw calls.
 * Never adds colliders and automatically detaches when hidden or during transit.
 */
class TestModularPreviewRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val assetManager: AssetManager
) {
    private data class BoundSlot(
        val instance: FilamentInstance,
        val entityIds: IntArray,
        val spec: TestModularSlotSpec
    )

    private var materialProvider: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var templateAsset: FilamentAsset? = null
    private val pooledInstances = arrayOfNulls<FilamentInstance>(TestModularLayout.TOTAL_INSTANCES)
    private val boundSlots = ArrayList<BoundSlot>(TestModularLayout.TOTAL_INSTANCES)
    private val matrixScratch = FloatArray(16)

    var snapshot: TestModularDebugSnapshot = TestModularDebugSnapshot()
        private set

    private var previewEnabled: Boolean = false
    private var attached: Boolean = false
    private var currentScale: Float = TestModularLayout.DEFAULT_SCALE

    fun setPreviewEnabled(enabled: Boolean) {
        if (previewEnabled == enabled) return
        previewEnabled = enabled
        if (enabled) {
            if (templateAsset == null && snapshot.status != "FAILED") {
                loadAsset()
            }
            if (templateAsset != null) {
                rebuildSlots(currentScale)
                attachAll(true)
            }
        } else {
            attachAll(false)
        }
        snapshot = snapshot.copy(visible = enabled)
    }

    fun retryLoadIfFailed() {
        if (snapshot.status == "FAILED") {
            snapshot = snapshot.copy(status = "IDLE", error = null)
        }
        if (previewEnabled && templateAsset == null) {
            loadAsset()
            if (templateAsset != null) {
                rebuildSlots(currentScale)
                attachAll(true)
            }
        }
    }

    fun setScale(scale: Float) {
        currentScale = scale
        if (templateAsset != null) {
            rebuildSlots(scale)
            if (previewEnabled) attachAll(true)
        }
        snapshot = snapshot.copy(
            activeScale = scale,
            tileStepZ = TestModularLayout.TILE_REPEAT_M * scale
        )
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        if (!previewEnabled) return
        attachAll(!hidden)
    }

    fun updateTransforms(camX: Double, camY: Double, camZ: Double) {
        if (!attached || boundSlots.isEmpty()) return
        val tm = engine.transformManager
        val m = matrixScratch
        for (slot in boundSlots) {
            val s = slot.spec
            val mod = s.module
            RenderTransforms.setPivotScaleYawTranslation(
                out = m,
                tx = (s.worldX - camX).toFloat(),
                ty = (s.worldY - camY).toFloat(),
                tz = (s.worldZ - camZ).toFloat(),
                rotY = s.rotYRad,
                scale = s.scale,
                pivotX = mod.pivotOffsetX,
                pivotY = mod.pivotOffsetY,
                pivotZ = mod.pivotOffsetZ
            )
            val rootInst = tm.getInstance(slot.instance.root)
            if (rootInst != 0) {
                tm.setTransform(rootInst, m)
            }
        }
    }

    private fun loadAsset() {
        val startNs = System.nanoTime()
        runCatching {
            val buffer = TestModularAssetCache.getOrLoad(assetManager)
                ?: error(TestModularAssetCache.lastError ?: "Missing ${TestModularAssetCache.ASSET_PATH}")
            val provider = UbershaderProvider(engine)
            val loader = AssetLoader(engine, provider, EntityManager.get())
            val resLoader = ResourceLoader(engine)
            val asset = loader.createInstancedAsset(buffer, pooledInstances) ?: run {
                resLoader.destroy()
                loader.destroy()
                provider.destroy()
                error("gltfio createInstancedAsset returned null")
            }
            resLoader.loadResources(asset)
            asset.releaseSourceData()

            val rm = engine.renderableManager
            for (inst in pooledInstances) {
                if (inst == null) continue
                for (e in inst.entities) {
                    val ri = rm.getInstance(e)
                    if (ri != 0) {
                        rm.setCastShadows(ri, false)
                        rm.setReceiveShadows(ri, true)
                    }
                }
            }

            materialProvider = provider
            assetLoader = loader
            resourceLoader = resLoader
            templateAsset = asset
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            snapshot = TestModularDebugSnapshot(
                visible = previewEnabled,
                status = "OK",
                activeScale = currentScale,
                loadTimeMs = elapsedMs,
                shaVerifyMs = TestModularAssetCache.lastShaVerifyMs.coerceAtLeast(0L),
                diskBytes = TestModularAssetCache.cachedBytes,
                tileStepZ = TestModularLayout.TILE_REPEAT_M * currentScale,
                error = null
            )
            Log.i(TAG, "Loaded ${TestModularAssetCache.ASSET_PATH} OK in ${elapsedMs}ms (${TestModularLayout.TOTAL_INSTANCES} pooled instances)")
        }.onFailure { err ->
            val msg = err.message ?: err.javaClass.simpleName
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            snapshot = TestModularDebugSnapshot(
                visible = previewEnabled,
                status = "FAILED",
                activeScale = currentScale,
                loadTimeMs = elapsedMs,
                shaVerifyMs = TestModularAssetCache.lastShaVerifyMs.coerceAtLeast(0L),
                diskBytes = 0,
                estimatedGpuMipsBytes = 0L,
                tileStepZ = TestModularLayout.TILE_REPEAT_M * currentScale,
                error = msg
            )
            Log.e(TAG, "Failed loading ${TestModularAssetCache.ASSET_PATH}: $msg", err)
        }
    }

    private fun rebuildSlots(scale: Float) {
        attachAll(false)
        boundSlots.clear()
        val asset = templateAsset ?: return
        val rm = engine.renderableManager
        val specs = TestModularLayout.buildTiledSlots(scale)

        for ((idx, spec) in specs.withIndex()) {
            val inst = pooledInstances.getOrNull(idx) ?: continue
            // Match by mesh/node name first; fall back to renderable entity order (0..4).
            val matched = inst.entities.filter { e ->
                asset.getName(e) == spec.module.meshName && rm.getInstance(e) != 0
            }
            val entityIds = if (matched.isNotEmpty()) {
                matched.toIntArray()
            } else {
                val renderables = inst.entities.filter { e -> rm.getInstance(e) != 0 }
                val fallback = renderables.getOrNull(spec.module.nodeIndex) ?: continue
                intArrayOf(fallback)
            }
            boundSlots.add(BoundSlot(inst, entityIds, spec))
        }
    }

    private fun attachAll(attach: Boolean) {
        if (attached == attach) return
        attached = attach
        for (slot in boundSlots) {
            if (attach) {
                scene.addEntities(slot.entityIds)
            } else {
                scene.removeEntities(slot.entityIds)
            }
        }
    }

    fun destroy() {
        attachAll(false)
        boundSlots.clear()
        templateAsset?.let { assetLoader?.destroyAsset(it) }
        for (i in pooledInstances.indices) pooledInstances[i] = null
        templateAsset = null
        resourceLoader?.destroy(); resourceLoader = null
        assetLoader?.destroy(); assetLoader = null
        materialProvider?.destroy(); materialProvider = null
        previewEnabled = false
    }

    companion object {
        private const val TAG = "TestModularPreview"
    }
}
