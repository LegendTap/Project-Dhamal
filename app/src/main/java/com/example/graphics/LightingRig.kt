package com.example.graphics

import com.example.player.FirstPersonController
import com.example.world.ChunkLayoutGenerator
import com.example.world.WorldChunkManager
import com.example.world.blueprint.RegionCatalog
import com.example.world.render.EnvironmentProfileCatalog
import com.example.world.render.TrainExteriorFixPolicy
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class LightingRig(
    private val engine: Engine,
    private val scene: Scene,
    private val view: View
) {
    val flashlightEntity: Int
    private val ambientBounceEntity: Int
    private val indirectLight: IndirectLight
    private var activeColorGrading: ColorGrading? = null
    private val colorGradingRetirer = DeferredHandleRetirer<ColorGrading>(
        retireAfterFrames = DeferredHandleRetirer.DEFAULT_RETIRE_AFTER_FRAMES
    )
    private var isDestroyed: Boolean = false
    private val toneMapper = ToneMapper.ACES()

    private val pointLightPool = IntArray(POOL_SIZE)
    private val platformTrainFixtureEntities = IntArray(TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size)
    private val lightFlickerSeeds = FloatArray(POOL_SIZE) { idx -> (idx + 1) * 1.73f }
    private val slotSelector = LightPoolSlotSelector(
        poolSize = POOL_SIZE,
        maxCandidatesTracked = MAX_CANDIDATE_TRACKED,
        hysteresisAdvantageM = HYSTERESIS_ADVANTAGE_M
    )

    private val regionProfiles = EnvironmentProfileCatalog.regions
    // Smooth ~2.0s 6-region blend weights matching EnvironmentProfileCatalog.regions order
    private val regionWeights = FloatArray(regionProfiles.size) { if (it == 0) 1f else 0f }
    private val blendedFogColor = floatArrayOf(0.011f, 0.014f, 0.016f)
    private val candidateBuffer = ArrayList<LightAnchorCandidate>(64)
    private val colorGradingTracker = ColorGradingCacheTracker()

    private val smoothFlashDir = floatArrayOf(1f, 0f, 0f)
    private val targetFwd = FloatArray(3)
    private val targetRight = FloatArray(3)

    var isFlashlightOn: Boolean = true
    private var elapsedTime: Float = 0f

    init {
        val irradianceBands = floatArrayOf(
            0.20f, 0.24f, 0.27f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f
        )
        indirectLight = IndirectLight.Builder()
            .irradiance(3, irradianceBands)
            .intensity(58_000f)
            .build(engine)
        scene.indirectLight = indirectLight

        ambientBounceEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.66f, 0.76f, 0.80f)
            .intensity(26_000.0f)
            .direction(-0.35f, -0.82f, 0.45f)
            .castShadows(false)
            .build(engine, ambientBounceEntity)
        scene.addEntity(ambientBounceEntity)

        flashlightEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.FOCUSED_SPOT)
            .color(1.0f, 0.94f, 0.85f)
            .intensity(1_650_000.0f)
            .falloff(48.0f)
            .position(0.16f, 1.32f, 0.0f)
            .direction(1.0f, 0.0f, 0.0f)
            .spotLightCone(0.28f, 0.64f)
            .castShadows(true)
            .shadowOptions(
                LightManager.ShadowOptions().apply {
                    mapSize = 1024
                    normalBias = 2.6f
                    constantBias = 0.0045f
                    shadowNearHint = 0.65f
                    shadowFarHint = 42.0f
                }
            )
            .build(engine, flashlightEntity)
        scene.addEntity(flashlightEntity)

        for (i in 0 until POOL_SIZE) {
            val entity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.POINT)
                .color(0.76f, 0.94f, 0.89f)
                .intensity(3_200_000.0f)
                .falloff(28.0f)
                .position(0f, -500f, 0f)
                .castShadows(false)
                .build(engine, entity)
            scene.addEntity(entity)
            pointLightPool[i] = entity
        }

        // Dedicated platform-fixture SPOT lights reserved OUTSIDE pointLightPool so LOW preset keeps them active.
        TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.forEachIndexed { idx, spec ->
            val entity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.SPOT)
                .color(spec.colorR, spec.colorG, spec.colorB)
                .intensity(spec.intensity)
                .falloff(spec.falloffM)
                .position(spec.worldX.toFloat(), spec.worldY.toFloat(), spec.worldZ.toFloat())
                .direction(spec.dirX, spec.dirY, spec.dirZ)
                .spotLightCone(spec.innerConeRad, spec.outerConeRad)
                .castShadows(false)
                .build(engine, entity)
            scene.addEntity(entity)
            platformTrainFixtureEntities[idx] = entity
        }

        updateColorGradingIfDirty(ColorGradingKey.BASELINE)
    }

    fun toggleFlashlight(): Boolean {
        isFlashlightOn = !isFlashlightOn
        return isFlashlightOn
    }

    fun update(
        dt: Float,
        controller: FirstPersonController,
        worldManager: WorldChunkManager,
        materialFactory: MaterialFactory,
        settingsManager: GraphicsSettingsManager,
        trainFixEnabled: Boolean = true
    ) {
        if (isDestroyed) return
        elapsedTime += dt
        val lm = engine.lightManager

        // 0. Smooth ~2.0s 6-Region Atmosphere Blending (Fog tint, ambient bounce, light color temp, grading)
        val activeRegionIdx = resolveRegionIndex(controller.worldX, controller.worldZ, worldManager.isTransitMode)
        val blendAlpha = (dt / DISTRICT_BLEND_SECONDS).coerceIn(0f, 1f)
        var wSum = 0f
        for (k in regionProfiles.indices) {
            val target = if (k == activeRegionIdx) 1f else 0f
            regionWeights[k] += (target - regionWeights[k]) * blendAlpha
            wSum += regionWeights[k]
        }
        val invSum = 1f / wSum.coerceAtLeast(1e-4f)

        var fogR = 0f; var fogG = 0f; var fogB = 0f; var fogDensityScale = 0f
        var ambR = 0f; var ambG = 0f; var ambB = 0f; var ambInt = 0f
        var blendedLightR = 0f; var blendedLightG = 0f; var blendedLightB = 0f
        var targetExp = 0f; var targetContrast = 0f; var targetSat = 0f
        for (k in regionProfiles.indices) {
            val w = regionWeights[k] * invSum
            val p = regionProfiles[k]
            fogR += w * p.fogR; fogG += w * p.fogG; fogB += w * p.fogB
            fogDensityScale += w * p.fogDensityScale
            ambR += w * p.ambientR; ambG += w * p.ambientG; ambB += w * p.ambientB
            ambInt += w * p.ambientIntensity
            blendedLightR += w * p.fixtureR
            blendedLightG += w * p.fixtureG
            blendedLightB += w * p.fixtureB
            targetExp += w * p.exposureDelta
            targetContrast += w * p.contrast
            targetSat += w * p.saturation
        }
        blendedFogColor[0] = fogR
        blendedFogColor[1] = fogG
        blendedFogColor[2] = fogB

        val cavernWeight = com.example.world.render.FaultlineCavernBuilder.cavernAtmosphereWeight(
            worldX = controller.worldX,
            worldZ = controller.worldZ,
            worldY = controller.worldY,
            activeTier = worldManager.currentTier
        )
        // Replace DEEP_BUNKER clay-red ambient wash with cool dark-slate basalt hemisphere fill inside cavern
        val effAmbR = ambR + (0.62f - ambR) * cavernWeight
        val effAmbG = ambG + (0.68f - ambG) * cavernWeight
        val effAmbB = ambB + (0.76f - ambB) * cavernWeight
        val effAmbInt = ambInt + (38_000f - ambInt) * cavernWeight
        val bounceInst = lm.getInstance(ambientBounceEntity)
        if (bounceInst != 0) {
            lm.setColor(bounceInst, effAmbR, effAmbG, effAmbB)
            lm.setIntensity(bounceInst, effAmbInt)
        }

        // 1. Smoothed Flashlight Lag + Anomaly Flicker
        controller.getForwardDirection(targetFwd)
        controller.getRightDirection(targetRight)

        val lagAlpha = 1f - exp(-11.5f * dt)
        smoothFlashDir[0] += (targetFwd[0] - smoothFlashDir[0]) * lagAlpha
        smoothFlashDir[1] += (targetFwd[1] - smoothFlashDir[1]) * lagAlpha
        smoothFlashDir[2] += (targetFwd[2] - smoothFlashDir[2]) * lagAlpha
        val len = sqrt(
            smoothFlashDir[0] * smoothFlashDir[0] +
                smoothFlashDir[1] * smoothFlashDir[1] +
                smoothFlashDir[2] * smoothFlashDir[2]
        ).coerceAtLeast(1e-4f)
        val dx = smoothFlashDir[0] / len
        val dy = smoothFlashDir[1] / len
        val dz = smoothFlashDir[2] / len

        val flashInst = lm.getInstance(flashlightEntity)
        if (flashInst != 0) {
            val handOffsetX = targetRight[0] * 0.16f + controller.cameraShakeX
            val handOffsetY = controller.eyeHeightOffset - 0.16f + controller.cameraShakeY
            val handOffsetZ = targetRight[2] * 0.16f
            lm.setPosition(flashInst, handOffsetX, handOffsetY, handOffsetZ)
            lm.setDirection(flashInst, dx, dy, dz)

            val baseFlashInt = 1_650_000.0f + (3_800_000.0f - 1_650_000.0f) * cavernWeight
            val flashFalloff = 48.0f + (115.0f - 48.0f) * cavernWeight
            lm.setFalloff(flashInst, flashFalloff)
            var beamIntensity = if (isFlashlightOn) baseFlashInt else 0f
            val anomaly = com.example.game.EntityFeatureConfig.effectiveAnomalyProximity(controller.anomalyProximity)
            if (isFlashlightOn && anomaly > 0.25f) {
                val glitch = sin(elapsedTime * 47.0f) * sin(elapsedTime * 19.3f)
                if (glitch > 0.45f) {
                    beamIntensity *= (1f - anomaly * 0.85f)
                }
            }
            lm.setIntensity(flashInst, beamIntensity)
        }

        // 2. Gather closest fluorescent/emergency light anchors with 19m->26m fade & 2.5m hysteresis
        val activePoolCap = settingsManager.currentConfig.maxPooledLights.coerceIn(1, POOL_SIZE)
        candidateBuffer.clear()
        val px = controller.worldX
        val py = controller.worldY
        val pz = controller.worldZ

        val trainPose = worldManager.currentTrainPose
        fun addAnchor(ax: Double, ay: Double, az: Double, isTrain: Boolean, rIdx: Int) {
            val ddx = ax - px
            val ddz = az - pz
            val dSq = ddx * ddx + ddz * ddz
            if (dSq <= CUTOFF_DIST_SQ && candidateBuffer.size < MAX_CANDIDATE_TRACKED) {
                candidateBuffer.add(LightAnchorCandidate(ax, ay, az, isTrain, rIdx, dSq))
            }
        }

        val interiorLightY = trainPose.originY + trainPose.floorOffsetY + 2.75
        addAnchor(trainPose.originX, interiorLightY, trainPose.originZ - 13.5, true, 0)
        addAnchor(trainPose.originX, interiorLightY, trainPose.originZ, true, 0)
        addAnchor(trainPose.originX, interiorLightY, trainPose.originZ + 13.5, true, 0)

        if (!worldManager.isTransitMode) {
            val stationAnchors = worldManager.stationLightAnchors
            for (idx in stationAnchors.indices) {
                val anchor = stationAnchors[idx]
                addAnchor(anchor.first, anchor.second, anchor.third, false, 0)
            }
            for ((coord, list) in worldManager.tunnelLightAnchors) {
                val rId = RegionCatalog.regionForChunk(coord.cx, coord.cz).id
                val rIdx = regionIndexById(rId)
                for (idx in list.indices) {
                    val anchor = list[idx]
                    addAnchor(anchor.first, anchor.second, anchor.third, false, rIdx)
                }
            }
            val lmAnchors = worldManager.renderAssembler.getLandmarkLightAnchors()
            for (idx in lmAnchors.indices) {
                val a = lmAnchors[idx]
                val rIdx = if (a.emergency) regionIndexById("INDUSTRIAL_NETWORK") else 0
                addAnchor(a.x, a.y, a.z, false, rIdx)
            }
        }

        val assignedAnchors = slotSelector.select(candidateBuffer, activePoolCap)

        var avgTubeFlicker = 0f
        var activeCount = 0
        for (i in 0 until POOL_SIZE) {
            val inst = lm.getInstance(pointLightPool[i])
            if (inst == 0) continue

            val anchor = if (i < activePoolCap) assignedAnchors[i] else null
            if (anchor != null) {
                val relX = (anchor.x - px).toFloat()
                val relY = (anchor.y - py).toFloat()
                val relZ = (anchor.z - pz).toFloat()
                lm.setPosition(inst, relX, relY, relZ)

                val dist = sqrt(anchor.distSq)
                val distanceFade = if (dist <= FADE_START_M) {
                    1.0f
                } else {
                    val t = ((dist - FADE_START_M) / (CUTOFF_DIST_M - FADE_START_M)).coerceIn(0.0, 1.0)
                    (1.0 - t * t * (3.0 - 2.0 * t)).toFloat()
                }

                val seed = lightFlickerSeeds[i]
                val buzz = sin(elapsedTime * 11.0f + seed * 4.0f) * sin(elapsedTime * 37.0f + seed)
                val anomalyDip = com.example.game.EntityFeatureConfig.effectiveAnomalyProximity(controller.anomalyProximity) * 0.65f
                val flickerFactor = when {
                    buzz > 0.72f -> 0.25f
                    buzz > 0.52f -> 0.62f
                    else -> 1.0f - anomalyDip * 0.45f
                }.coerceIn(0.12f, 1.10f)

                avgTubeFlicker += flickerFactor
                activeCount++
                if (worldManager.isTransitMode || anchor.isTrainInterior) {
                    lm.setColor(inst, 0.98f, 0.56f, 0.34f)
                    lm.setIntensity(inst, 920_000.0f * flickerFactor * distanceFade)
                } else {
                    // Mix anchor region temperature with player's smoothed 6-region atmosphere
                    val p = regionProfiles[anchor.regionIndex]
                    lm.setColor(
                        inst,
                        p.fixtureR * 0.55f + blendedLightR * 0.45f,
                        p.fixtureG * 0.55f + blendedLightG * 0.45f,
                        p.fixtureB * 0.55f + blendedLightB * 0.45f
                    )
                    lm.setIntensity(inst, 3_200_000.0f * p.fixtureIntensityScale * flickerFactor * distanceFade)
                }
            } else {
                lm.setIntensity(inst, 0f)
                lm.setPosition(inst, 0f, -500f, 0f)
            }
        }

        // Dedicated reserved platform fixture lights aimed at the docked train east side (active even on LOW).
        TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.forEachIndexed { idx, spec ->
            val inst = lm.getInstance(platformTrainFixtureEntities[idx])
            if (inst != 0) {
                if (!worldManager.isTransitMode && trainFixEnabled) {
                    lm.setPosition(
                        inst,
                        (spec.worldX - px).toFloat(),
                        (spec.worldY - py).toFloat(),
                        (spec.worldZ - pz).toFloat()
                    )
                    lm.setDirection(inst, spec.dirX, spec.dirY, spec.dirZ)
                    lm.setIntensity(inst, spec.intensity)
                } else {
                    lm.setIntensity(inst, 0f)
                    lm.setPosition(inst, 0f, -500f, 0f)
                }
            }
        }

        val normalizedFlicker = if (activeCount > 0) {
            (avgTubeFlicker / activeCount).coerceIn(0.45f, 1.0f)
        } else {
            0.75f
        }
        materialFactory.updateFluorescentFlicker(
            mainIntensity = 2.4f * normalizedFlicker,
            emergencyIntensity = if (worldManager.isTransitMode) 2.8f else 1.8f
        )

        materialFactory.updateWaterTime(elapsedTime)

        // 3. Steady normal FPP exposure with dirty-checked regional + preset ColorGrading
        val anomaly = com.example.game.EntityFeatureConfig.effectiveAnomalyProximity(controller.anomalyProximity)
        val desiredGrading = ColorGradingKey(
            exposure = targetExp.coerceIn(-0.08f, 0.08f),
            contrast = targetContrast.coerceIn(1.00f, 1.16f),
            saturation = targetSat.coerceIn(0.75f, 1.00f),
            presetName = settingsManager.currentConfig.preset.name
        )
        updateColorGradingIfDirty(desiredGrading)

        val effectiveFogColor = if (cavernWeight > 0.001f) {
            floatArrayOf(
                blendedFogColor[0] + (GraphicsSettingsManager.CAVERN_FOG_R - blendedFogColor[0]) * cavernWeight,
                blendedFogColor[1] + (GraphicsSettingsManager.CAVERN_FOG_G - blendedFogColor[1]) * cavernWeight,
                blendedFogColor[2] + (GraphicsSettingsManager.CAVERN_FOG_B - blendedFogColor[2]) * cavernWeight
            )
        } else {
            blendedFogColor
        }
        val baseDensity = settingsManager.currentConfig.fogDensity.coerceAtLeast(1e-4f)
        val cavernDensityScale = (GraphicsSettingsManager.CAVERN_FOG_DENSITY / baseDensity)
        val effectiveDensityScale = fogDensityScale + (cavernDensityScale - fogDensityScale) * cavernWeight
        val effectiveCutOff = GraphicsSettingsManager.STANDARD_FOG_CUTOFF_M +
            (GraphicsSettingsManager.CAVERN_FOG_CUTOFF_M - GraphicsSettingsManager.STANDARD_FOG_CUTOFF_M) * cavernWeight
        val effectiveMinDensity = GraphicsSettingsManager.STANDARD_MIN_FOG_DENSITY +
            (GraphicsSettingsManager.CAVERN_FOG_DENSITY - GraphicsSettingsManager.STANDARD_MIN_FOG_DENSITY) * cavernWeight

        settingsManager.applyToFilamentView(
            view = view,
            engine = engine,
            flashlightEntity = flashlightEntity,
            anomalyBloomBoost = anomaly * 0.22f,
            anomalyFogBoost = anomaly * 0.04f,
            fogColor = effectiveFogColor,
            fogDensityScale = effectiveDensityScale,
            fogCutOffDistance = effectiveCutOff,
            minFogDensity = effectiveMinDensity
        )
    }

    private fun resolveRegionIndex(worldX: Double, worldZ: Double, isTransitMode: Boolean): Int {
        if (isTransitMode || (worldX <= ChunkLayoutGenerator.STATION_MAX_X && worldZ in -51.0..76.0)) {
            return 0 // CENTRAL_METRO_CORE
        }
        val coord = ChunkLayoutGenerator.chunkCoordForWorldPos(worldX, worldZ)
        return regionIndexById(RegionCatalog.regionForChunk(coord.cx, coord.cz).id)
    }

    private fun regionIndexById(regionId: String): Int {
        for (i in regionProfiles.indices) {
            if (regionProfiles[i].regionId == regionId) return i
        }
        return 0
    }

    private fun updateColorGradingIfDirty(candidate: ColorGradingKey) {
        if (isDestroyed) return
        if (!colorGradingTracker.markIfDirty(candidate)) return
        val next = ColorGrading.Builder()
            .toneMapper(toneMapper)
            .exposure(candidate.exposure)
            .contrast(candidate.contrast)
            .saturation(candidate.saturation)
            .build(engine)
        // Bind new ColorGrading first; defer destroying prior handle by >= 3 rendered frames.
        view.colorGrading = next
        activeColorGrading?.let { colorGradingRetirer.enqueue(it) }
        activeColorGrading = next
    }

    /** Call once after renderer.endFrame() so retired ColorGrading handles are destroyed safely. */
    fun tickDeferredDestroy() {
        if (isDestroyed) return
        val destroyed = colorGradingRetirer.tickFrame { cg ->
            engine.destroyColorGrading(cg)
        }
        if (destroyed > 0) {
            colorGradingTracker.onDeferredDestroyed(destroyed)
        }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        slotSelector.clear()

        scene.remove(flashlightEntity)
        engine.destroyEntity(flashlightEntity)
        EntityManager.get().destroy(flashlightEntity)

        scene.remove(ambientBounceEntity)
        engine.destroyEntity(ambientBounceEntity)
        EntityManager.get().destroy(ambientBounceEntity)

        pointLightPool.forEach { entity ->
            scene.remove(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        platformTrainFixtureEntities.forEach { entity ->
            scene.remove(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }

        view.colorGrading = null
        var destroyedCount = colorGradingRetirer.drainAll { cg ->
            engine.destroyColorGrading(cg)
        }
        activeColorGrading?.let {
            if (colorGradingRetirer.destroyActiveIfNeeded(it) { cg -> engine.destroyColorGrading(cg) }) {
                destroyedCount++
            }
            activeColorGrading = null
        }
        colorGradingTracker.onDestroy(destroyedCount)
        colorGradingRetirer.reset()

        scene.indirectLight = null
        engine.destroyIndirectLight(indirectLight)
    }

    companion object {
        private const val POOL_SIZE = 14
        private const val MAX_CANDIDATE_TRACKED = 128
        private const val FADE_START_M = 19.0
        private const val CUTOFF_DIST_M = 26.0
        private const val CUTOFF_DIST_SQ = CUTOFF_DIST_M * CUTOFF_DIST_M
        private const val HYSTERESIS_ADVANTAGE_M = 2.5
        private const val DISTRICT_BLEND_SECONDS = 2.0f
    }
}
