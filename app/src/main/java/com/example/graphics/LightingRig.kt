package com.example.graphics

import com.example.player.FirstPersonController
import com.example.world.ChunkLayoutGenerator
import com.example.world.DistrictType
import com.example.world.WorldChunkManager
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
    private val toneMapper = ToneMapper.ACES()

    private val pointLightPool = IntArray(POOL_SIZE)
    private val platformTrainFixtureEntities = IntArray(TrainExteriorFixPolicy.PLATFORM_FIXTURE_LIGHTS.size)
    private val lightFlickerSeeds = FloatArray(POOL_SIZE) { idx -> (idx + 1) * 1.73f }
    private val assignedAnchors = arrayOfNulls<LightCandidate>(POOL_SIZE)

    // Smooth ~2.0s district blend weights: [0]=ABANDONED_METRO, [1]=FLOODED_MAINTENANCE, [2]=DEEP_BUNKER
    private val districtWeights = floatArrayOf(1f, 0f, 0f)
    private val blendedFogColor = floatArrayOf(0.011f, 0.014f, 0.016f)

    private data class LightCandidate(
        val x: Double,
        val y: Double,
        val z: Double,
        val isTrainInterior: Boolean,
        val district: DistrictType,
        val distSq: Double = 0.0
    ) {
        fun samePosition(other: LightCandidate): Boolean =
            abs(x - other.x) < 0.15 &&
                abs(z - other.z) < 0.15 &&
                isTrainInterior == other.isTrainInterior
    }

    private val smoothFlashDir = floatArrayOf(1f, 0f, 0f)
    private val targetFwd = FloatArray(3)
    private val targetRight = FloatArray(3)

    var isFlashlightOn: Boolean = true
    private var elapsedTime: Float = 0f
    private var lastAppliedExposure: Float = -999f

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

        updateColorGrading(exposure = 0.0f, contrast = 1.06f, saturation = 0.88f)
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
        elapsedTime += dt
        val lm = engine.lightManager

        // 0. Smooth ~2.0s District Atmosphere Blending (Fog tint, ambient bounce, light color temp)
        val activeDistrict = worldManager.getDistrictAtWorldPos(controller.worldX, controller.worldZ)
        val targetWeights = when (activeDistrict) {
            DistrictType.ABANDONED_METRO -> floatArrayOf(1f, 0f, 0f)
            DistrictType.FLOODED_MAINTENANCE -> floatArrayOf(0f, 1f, 0f)
            DistrictType.DEEP_BUNKER -> floatArrayOf(0f, 0f, 1f)
        }
        val blendAlpha = (dt / DISTRICT_BLEND_SECONDS).coerceIn(0f, 1f)
        for (k in 0..2) {
            districtWeights[k] += (targetWeights[k] - districtWeights[k]) * blendAlpha
        }
        val wSum = (districtWeights[0] + districtWeights[1] + districtWeights[2]).coerceAtLeast(1e-4f)
        val wM = districtWeights[0] / wSum
        val wF = districtWeights[1] / wSum
        val wB = districtWeights[2] / wSum

        blendedFogColor[0] = wM * 0.011f + wF * 0.008f + wB * 0.018f
        blendedFogColor[1] = wM * 0.014f + wF * 0.016f + wB * 0.009f
        blendedFogColor[2] = wM * 0.016f + wF * 0.019f + wB * 0.009f
        val fogDensityScale = wM * 1.0f + wF * 1.08f + wB * 1.12f

        val bounceInst = lm.getInstance(ambientBounceEntity)
        if (bounceInst != 0) {
            lm.setColor(
                bounceInst,
                wM * 0.66f + wF * 0.44f + wB * 0.74f,
                wM * 0.76f + wF * 0.68f + wB * 0.44f,
                wM * 0.80f + wF * 0.72f + wB * 0.38f
            )
            lm.setIntensity(bounceInst, wM * 26_000f + wF * 17_000f + wB * 16_500f)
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

            var beamIntensity = if (isFlashlightOn) 1_650_000.0f else 0f
            if (isFlashlightOn && controller.anomalyProximity > 0.25f) {
                val glitch = sin(elapsedTime * 47.0f) * sin(elapsedTime * 19.3f)
                if (glitch > 0.45f) {
                    beamIntensity *= (1f - controller.anomalyProximity * 0.85f)
                }
            }
            lm.setIntensity(flashInst, beamIntensity)
        }

        // 2. Gather closest fluorescent/emergency light anchors with 19m->26m fade & 2.5m hysteresis
        val activePoolCap = settingsManager.currentConfig.maxPooledLights.coerceIn(1, POOL_SIZE)
        val candidates = ArrayList<LightCandidate>(64)
        val px = controller.worldX
        val py = controller.worldY
        val pz = controller.worldZ

        val trainPose = worldManager.currentTrainPose
        fun addAnchor(ax: Double, ay: Double, az: Double, isTrain: Boolean, district: DistrictType) {
            val ddx = ax - px
            val ddz = az - pz
            val dSq = ddx * ddx + ddz * ddz
            if (dSq <= CUTOFF_DIST_SQ) {
                candidates.add(LightCandidate(ax, ay, az, isTrain, district, dSq))
            }
        }

        val interiorLightY = trainPose.originY + trainPose.floorOffsetY + 2.75
        for (dzOff in listOf(-13.5, 0.0, 13.5)) {
            addAnchor(trainPose.originX, interiorLightY, trainPose.originZ + dzOff, isTrain = true, district = DistrictType.ABANDONED_METRO)
        }

        if (!worldManager.isTransitMode) {
            worldManager.stationLightAnchors.forEach { anchor ->
                addAnchor(anchor.first, anchor.second, anchor.third, isTrain = false, district = DistrictType.ABANDONED_METRO)
            }
            worldManager.tunnelLightAnchors.forEach { (coord, list) ->
                val chunkDistrict = ChunkLayoutGenerator.getDistrictForChunk(worldManager.worldSeed, coord.cx, coord.cz)
                list.forEach { anchor ->
                    addAnchor(anchor.first, anchor.second, anchor.third, isTrain = false, district = chunkDistrict)
                }
            }
        }

        candidates.sortBy { it.distSq }

        for (i in activePoolCap until POOL_SIZE) {
            assignedAnchors[i] = null
        }

        val candidateTaken = BooleanArray(candidates.size)
        for (slot in 0 until activePoolCap) {
            val prev = assignedAnchors[slot] ?: continue
            var matchedIdx = -1
            for (cIdx in candidates.indices) {
                if (!candidateTaken[cIdx] && prev.samePosition(candidates[cIdx])) {
                    matchedIdx = cIdx
                    break
                }
            }
            if (matchedIdx >= 0) {
                assignedAnchors[slot] = candidates[matchedIdx]
                candidateTaken[matchedIdx] = true
            } else {
                assignedAnchors[slot] = null
            }
        }

        for (slot in 0 until activePoolCap) {
            if (assignedAnchors[slot] != null) continue
            val nextIdx = candidateTaken.indexOfFirst { !it }
            if (nextIdx >= 0) {
                assignedAnchors[slot] = candidates[nextIdx]
                candidateTaken[nextIdx] = true
            }
        }

        for (cIdx in candidates.indices) {
            if (candidateTaken[cIdx]) continue
            val cand = candidates[cIdx]
            val candDist = sqrt(cand.distSq)
            var worstSlot = -1
            var worstDist = candDist
            for (slot in 0 until activePoolCap) {
                val cur = assignedAnchors[slot] ?: continue
                val curDist = sqrt(cur.distSq)
                if (curDist > worstDist) {
                    worstDist = curDist
                    worstSlot = slot
                }
            }
            if (worstSlot >= 0 && candDist + HYSTERESIS_ADVANTAGE_M < worstDist) {
                assignedAnchors[worstSlot] = cand
                candidateTaken[cIdx] = true
            } else {
                break
            }
        }

        val blendedLightR = wM * 0.76f + wF * 0.62f + wB * 0.95f
        val blendedLightG = wM * 0.94f + wF * 0.88f + wB * 0.54f
        val blendedLightB = wM * 0.89f + wF * 0.85f + wB * 0.34f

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
                val anomalyDip = controller.anomalyProximity * 0.65f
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
                    // Mix anchor district temperature with player's smoothed district atmosphere for gentle transitions
                    val (ar, ag, ab, scale) = when (anchor.district) {
                        DistrictType.ABANDONED_METRO -> Quad(0.76f, 0.94f, 0.89f, 1.00f)
                        DistrictType.FLOODED_MAINTENANCE -> Quad(0.62f, 0.88f, 0.85f, 0.88f)
                        DistrictType.DEEP_BUNKER -> Quad(0.95f, 0.54f, 0.34f, 0.86f)
                    }
                    lm.setColor(
                        inst,
                        ar * 0.55f + blendedLightR * 0.45f,
                        ag * 0.55f + blendedLightG * 0.45f,
                        ab * 0.55f + blendedLightB * 0.45f
                    )
                    lm.setIntensity(inst, 3_200_000.0f * scale * flickerFactor * distanceFade)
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

        // 3. Steady normal FPP exposure (bodycam flicker/glitch spikes removed)
        val anomaly = controller.anomalyProximity
        if (abs(lastAppliedExposure) > 0.01f) {
            updateColorGrading(
                exposure = 0.0f,
                contrast = 1.06f,
                saturation = 0.88f
            )
            lastAppliedExposure = 0.0f
        }

        settingsManager.applyToFilamentView(
            view = view,
            engine = engine,
            flashlightEntity = flashlightEntity,
            anomalyBloomBoost = anomaly * 0.22f,
            anomalyFogBoost = anomaly * 0.04f,
            fogColor = blendedFogColor,
            fogDensityScale = fogDensityScale
        )
    }

    private data class Quad(val r: Float, val g: Float, val b: Float, val intensityScale: Float)

    private fun updateColorGrading(exposure: Float, contrast: Float, saturation: Float) {
        val next = ColorGrading.Builder()
            .toneMapper(toneMapper)
            .exposure(exposure)
            .contrast(contrast)
            .saturation(saturation)
            .build(engine)
        view.colorGrading = next
        activeColorGrading?.let { engine.destroyColorGrading(it) }
        activeColorGrading = next
    }

    fun destroy() {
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

        activeColorGrading?.let {
            view.colorGrading = null
            engine.destroyColorGrading(it)
            activeColorGrading = null
        }
        scene.indirectLight = null
        engine.destroyIndirectLight(indirectLight)
    }

    companion object {
        private const val POOL_SIZE = 14
        private const val FADE_START_M = 19.0
        private const val CUTOFF_DIST_M = 26.0
        private const val CUTOFF_DIST_SQ = CUTOFF_DIST_M * CUTOFF_DIST_M
        private const val HYSTERESIS_ADVANTAGE_M = 2.5
        private const val DISTRICT_BLEND_SECONDS = 2.0f
    }
}
