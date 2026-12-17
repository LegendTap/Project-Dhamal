package com.example.graphics

import com.example.player.FirstPersonController
import com.example.world.WorldChunkManager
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
    private val lightFlickerSeeds = FloatArray(POOL_SIZE) { idx -> (idx + 1) * 1.73f }

    private val smoothFlashDir = floatArrayOf(1f, 0f, 0f)
    private val targetFwd = FloatArray(3)
    private val targetRight = FloatArray(3)

    var isFlashlightOn: Boolean = true
    private var elapsedTime: Float = 0f
    private var lastAppliedExposure: Float = -999f

    init {
        // Cold underground spherical harmonics irradiance calibrated for standard EV100=15.0 exposure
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
            .intensity(10_500f)
            .build(engine)
        scene.indirectLight = indirectLight

        // Subtle overhead/platform-side directional bounce so concrete puddles & 2-car train contours read clearly
        ambientBounceEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.55f, 0.68f, 0.74f)
            .intensity(6_200.0f)
            .direction(-0.35f, -0.82f, 0.45f)
            .castShadows(false)
            .build(engine, ambientBounceEntity)
        scene.addEntity(ambientBounceEntity)

        // Handheld bodycam / tactical flashlight (FOCUSED_SPOT calibrated for EV100=15.0)
        flashlightEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.FOCUSED_SPOT)
            .color(1.0f, 0.94f, 0.84f)
            .intensity(920_000.0f)
            .falloff(42.0f)
            .position(0.16f, 1.32f, 0.0f)
            .direction(1.0f, 0.0f, 0.0f)
            .spotLightCone(0.20f, 0.52f)
            .castShadows(true)
            .shadowOptions(
                LightManager.ShadowOptions().apply {
                    mapSize = 1024
                    normalBias = 1.2f
                    constantBias = 0.0012f
                    shadowNearHint = 0.15f
                    shadowFarHint = 42.0f
                }
            )
            .build(engine, flashlightEntity)
        scene.addEntity(flashlightEntity)

        // Pooled flickering overhead station & tunnel POINT lights
        for (i in 0 until POOL_SIZE) {
            val entity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.POINT)
                .color(0.76f, 0.94f, 0.89f)
                .intensity(560_000.0f)
                .falloff(26.0f)
                .position(0f, -500f, 0f)
                .castShadows(false)
                .build(engine, entity)
            scene.addEntity(entity)
            pointLightPool[i] = entity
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
        settingsManager: GraphicsSettingsManager
    ) {
        elapsedTime += dt
        val lm = engine.lightManager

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

            var beamIntensity = if (isFlashlightOn) 920_000.0f else 0f
            if (isFlashlightOn && controller.anomalyProximity > 0.25f) {
                val glitch = sin(elapsedTime * 47.0f) * sin(elapsedTime * 19.3f)
                if (glitch > 0.45f) {
                    beamIntensity *= (1f - controller.anomalyProximity * 0.85f)
                }
            }
            lm.setIntensity(flashInst, beamIntensity)
        }

        // 2. Gather closest fluorescent/emergency light anchors & assign pooled POINT lights
        val anchors = ArrayList<Pair<Double, Triple<Double, Double, Double>>>(32)
        val px = controller.worldX
        val py = controller.worldY
        val pz = controller.worldZ

        val trainPose = worldManager.currentTrainPose
        fun addAnchor(ax: Double, ay: Double, az: Double) {
            val ddx = ax - px
            val ddz = az - pz
            anchors.add((ddx * ddx + ddz * ddz) to Triple(ax, ay, az))
        }

        // Warm interior carriage lights inside the enlarged 39.4m train moving with TrainPose
        val interiorLightY = trainPose.originY + trainPose.floorOffsetY + 2.75
        for (dz in listOf(-13.5, 0.0, 13.5)) {
            addAnchor(trainPose.originX, interiorLightY, trainPose.originZ + dz)
        }

        if (!worldManager.isTransitMode) {
            worldManager.stationLightAnchors.forEach { anchor ->
                addAnchor(anchor.first, anchor.second, anchor.third)
            }
            worldManager.tunnelLightAnchors.values.forEach { list ->
                list.forEach { anchor ->
                    addAnchor(anchor.first, anchor.second, anchor.third)
                }
            }
        }

        anchors.sortBy { it.first }

        var avgTubeFlicker = 0f
        for (i in 0 until POOL_SIZE) {
            val inst = lm.getInstance(pointLightPool[i])
            if (inst == 0) continue

            if (i < anchors.size && anchors[i].first < 4900.0) {
                val anchor = anchors[i].second
                val relX = (anchor.first - px).toFloat()
                val relY = (anchor.second - py).toFloat()
                val relZ = (anchor.third - pz).toFloat()
                lm.setPosition(inst, relX, relY, relZ)

                val seed = lightFlickerSeeds[i]
                val buzz = sin(elapsedTime * 11.0f + seed * 4.0f) * sin(elapsedTime * 37.0f + seed)
                val anomalyDip = controller.anomalyProximity * 0.65f
                val flickerFactor = when {
                    buzz > 0.72f -> 0.25f
                    buzz > 0.52f -> 0.62f
                    else -> 1.0f - anomalyDip * 0.45f
                }.coerceIn(0.12f, 1.10f)

                avgTubeFlicker += flickerFactor
                val isTrainInteriorLight = abs(anchor.first - trainPose.originX) < 0.8
                if (worldManager.isTransitMode || isTrainInteriorLight) {
                    lm.setColor(inst, 0.98f, 0.56f, 0.34f)
                    lm.setIntensity(inst, 270_000.0f * flickerFactor)
                } else {
                    lm.setColor(inst, 0.76f, 0.94f, 0.89f)
                    lm.setIntensity(inst, 560_000.0f * flickerFactor)
                }
            } else {
                lm.setIntensity(inst, 0f)
                lm.setPosition(inst, 0f, -500f, 0f)
            }
        }

        val normalizedFlicker = (avgTubeFlicker / POOL_SIZE.coerceAtLeast(1)).coerceIn(0.45f, 1.0f)
        materialFactory.updateFluorescentFlicker(
            mainIntensity = 2.4f * normalizedFlicker,
            emergencyIntensity = if (worldManager.isTransitMode) 2.8f else 1.8f
        )

        // 3. Diegetic Found-Footage Exposure & Bloom/Fog Spikes from Anomaly Proximity
        val anomaly = controller.anomalyProximity
        val exposureSpike = if (anomaly > 0.15f) {
            sin(elapsedTime * 27f) * anomaly * 0.40f - anomaly * 0.25f
        } else {
            0f
        }
        val targetExposure = 0.0f + exposureSpike
        if (abs(targetExposure - lastAppliedExposure) > 0.04f) {
            updateColorGrading(
                exposure = targetExposure,
                contrast = 1.06f + anomaly * 0.22f,
                saturation = (0.88f - anomaly * 0.36f).coerceIn(0.35f, 1.0f)
            )
            lastAppliedExposure = targetExposure
        }

        settingsManager.applyToFilamentView(
            view = view,
            engine = engine,
            flashlightEntity = flashlightEntity,
            anomalyBloomBoost = anomaly * 0.22f,
            anomalyFogBoost = anomaly * 0.04f
        )
    }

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
    }
}
