package com.example.game

import com.example.graphics.MaterialFactory
import com.example.world.Axis
import com.example.world.GeneratedMesh
import com.example.world.MeshBatchBuilder
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the Stalker entity (tall hunched industrial horror silhouette + glowing red optical slits)
 * and objective Breaker beacon pylons using existing compiled materials (zero extra shader builds).
 */
class StalkerRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: MaterialFactory
) {
    private val bodyMesh: GeneratedMesh = buildStalkerBodyMesh(engine)
    private val eyesMesh: GeneratedMesh = buildStalkerEyesMesh(engine)
    private val beaconPylonMesh: GeneratedMesh = buildBeaconPylonMesh(engine)
    private val beaconLampMesh: GeneratedMesh = buildBeaconLampMesh(engine)

    private val bodyEntity: Int = createEntity(bodyMesh, materials.silhouetteInstance, castShadows = true)
    private val eyesEntity: Int = createEntity(eyesMesh, materials.emergencyLightInstance, castShadows = false)

    private val beaconPylons = ArrayList<Int>(3)
    private val beaconLamps = ArrayList<Int>(3)
    private val beaconRestoredFlags = BooleanArray(3)

    private val matrixBuffer = FloatArray(16)
    private var stalkerVisible = false

    init {
        scene.addEntity(bodyEntity)
        scene.addEntity(eyesEntity)
        stalkerVisible = true

        for (i in 0 until GameSessionManager.REQUIRED_BREAKERS) {
            val pylon = createEntity(beaconPylonMesh, materials.rustedMetalInstance, castShadows = true)
            val lamp = createEntity(beaconLampMesh, materials.emergencyLightInstance, castShadows = false)
            scene.addEntity(pylon)
            scene.addEntity(lamp)
            beaconPylons.add(pylon)
            beaconLamps.add(lamp)
        }
    }

    fun update(
        stalker: StalkerEntity,
        breakers: List<BreakerObjective>,
        localCamX: Double,
        localCamY: Double,
        localCamZ: Double,
        isTransitMode: Boolean,
        elapsedTimeSec: Float
    ) {
        val tm = engine.transformManager
        val showStalker = stalker.isActive && !isTransitMode
        if (showStalker != stalkerVisible) {
            if (showStalker) {
                scene.addEntity(bodyEntity)
                scene.addEntity(eyesEntity)
            } else {
                scene.remove(bodyEntity)
                scene.remove(eyesEntity)
            }
            stalkerVisible = showStalker
        }

        if (showStalker) {
            val swayRoll = sin(stalker.gaitPhase) * if (stalker.state == StalkerState.CHASE) 0.085f else 0.042f
            val bobY = kotlin.math.abs(sin(stalker.gaitPhase)) * if (stalker.state == StalkerState.CHASE) 0.14f else 0.06f
            val rx = (stalker.worldX - localCamX).toFloat()
            val ry = (stalker.worldY - localCamY).toFloat() + bobY
            val rz = (stalker.worldZ - localCamZ).toFloat()

            // Pulse red aura brighter during CHASE
            val glowTarget = when (stalker.state) {
                StalkerState.CHASE -> 0.92f + sin(elapsedTimeSec * 14f) * 0.08f
                StalkerState.INVESTIGATE -> 0.56f
                StalkerState.SEARCH -> 0.42f
                else -> 0.24f
            }
            materials.silhouetteInstance.setParameter("anomalyGlow", glowTarget.coerceIn(0f, 1f))

            setYawRollTranslationMatrix(matrixBuffer, rx, ry, rz, stalker.yawRad, swayRoll)
            tm.getInstance(bodyEntity).takeIf { it != 0 }?.let { tm.setTransform(it, matrixBuffer) }
            tm.getInstance(eyesEntity).takeIf { it != 0 }?.let { tm.setTransform(it, matrixBuffer) }
        }

        // Update Breaker Objective Beacons (clearly visible amber/red until restored -> green)
        val rm = engine.renderableManager
        for (i in 0 until beaconPylons.size) {
            val pylon = beaconPylons[i]
            val lamp = beaconLamps[i]
            val obj = breakers.getOrNull(i)
            if (obj == null || isTransitMode) {
                tm.getInstance(pylon).takeIf { it != 0 }?.let {
                    setYawRollTranslationMatrix(matrixBuffer, 0f, -80f, 0f, 0f, 0f)
                    tm.setTransform(it, matrixBuffer)
                }
                tm.getInstance(lamp).takeIf { it != 0 }?.let {
                    setYawRollTranslationMatrix(matrixBuffer, 0f, -80f, 0f, 0f, 0f)
                    tm.setTransform(it, matrixBuffer)
                }
                continue
            }

            if (beaconRestoredFlags[i] != obj.restored) {
                beaconRestoredFlags[i] = obj.restored
                rm.getInstance(lamp).takeIf { it != 0 }?.let { rInst ->
                    rm.setMaterialInstanceAt(
                        rInst,
                        0,
                        if (obj.restored) materials.statusGreenLedInstance else materials.emergencyLightInstance
                    )
                }
            }

            val rx = (obj.worldX - localCamX).toFloat()
            val ry = (-localCamY).toFloat()
            val rz = (obj.worldZ - localCamZ).toFloat()
            setYawRollTranslationMatrix(matrixBuffer, rx, ry, rz, elapsedTimeSec * 0.4f, 0f)
            tm.getInstance(pylon).takeIf { it != 0 }?.let { tm.setTransform(it, matrixBuffer) }
            val bob = if (obj.restored) 0f else sin(elapsedTimeSec * 4.2f + i) * 0.04f
            setYawRollTranslationMatrix(matrixBuffer, rx, ry + bob, rz, elapsedTimeSec * 1.1f, 0f)
            tm.getInstance(lamp).takeIf { it != 0 }?.let { tm.setTransform(it, matrixBuffer) }
        }
    }

    private fun createEntity(
        mesh: GeneratedMesh,
        material: com.google.android.filament.MaterialInstance,
        castShadows: Boolean
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(mesh.boundingBox)
            .geometry(
                0,
                RenderableManager.PrimitiveType.TRIANGLES,
                mesh.vertexBuffer,
                mesh.indexBuffer,
                0,
                mesh.indexCount
            )
            .material(0, material)
            .castShadows(castShadows)
            .receiveShadows(true)
            .build(engine, entity)
        return entity
    }

    private fun buildStalkerBodyMesh(engine: Engine): GeneratedMesh {
        val batch = MeshBatchBuilder()
        // Long gaunt digitigrade legs (~1.25m)
        batch.addBox(-0.18f, 0.62f, -0.04f, 0.14f, 1.24f, 0.16f, 1.0f)
        batch.addBox(0.18f, 0.62f, -0.04f, 0.14f, 1.24f, 0.16f, 1.0f)
        // Narrow hunched ribcage/torso reaching ~2.08m
        batch.addBox(0f, 1.56f, 0.04f, 0.56f, 0.78f, 0.30f, 1.0f)
        // Jagged dorsal spine ridge
        batch.addBox(0f, 1.82f, -0.14f, 0.12f, 0.52f, 0.14f, 1.0f)
        // Broad shoulders & unnaturally long drooping arms
        batch.addBox(-0.38f, 1.28f, 0.12f, 0.13f, 1.18f, 0.14f, 1.0f)
        batch.addBox(0.38f, 1.28f, 0.12f, 0.13f, 1.18f, 0.14f, 1.0f)
        // Elongated forward-tilted skull / industrial mask silhouette (~2.32m peak)
        batch.addCylinder(0f, 2.15f, 0.18f, 0.16f, 0.36f, Axis.Y, 10, 1.0f)
        return batch.build(engine)
    }

    private fun buildStalkerEyesMesh(engine: Engine): GeneratedMesh {
        val batch = MeshBatchBuilder()
        // Faint menacing twin optical slits facing +Z forward
        batch.addBox(-0.075f, 2.18f, 0.33f, 0.075f, 0.032f, 0.035f, 1.0f)
        batch.addBox(0.075f, 2.18f, 0.33f, 0.075f, 0.032f, 0.035f, 1.0f)
        return batch.build(engine)
    }

    private fun buildBeaconPylonMesh(engine: Engine): GeneratedMesh {
        val batch = MeshBatchBuilder()
        // Industrial tripod / base pedestal & mast next to breaker cabinet
        batch.addBox(0f, 0.08f, 0f, 0.58f, 0.16f, 0.58f, 0.5f)
        batch.addCylinder(0f, 0.96f, 0f, 0.055f, 1.72f, Axis.Y, 8, 0.5f)
        batch.addBox(0f, 1.82f, 0f, 0.30f, 0.14f, 0.30f, 0.5f)
        return batch.build(engine)
    }

    private fun buildBeaconLampMesh(engine: Engine): GeneratedMesh {
        val batch = MeshBatchBuilder()
        batch.addBox(0f, 2.02f, 0f, 0.22f, 0.26f, 0.22f, 1.0f)
        return batch.build(engine)
    }

    private fun setYawRollTranslationMatrix(
        out: FloatArray,
        x: Float,
        y: Float,
        z: Float,
        yawRad: Float,
        rollRad: Float
    ) {
        val cy = cos(yawRad)
        val sy = sin(yawRad)
        val cr = cos(rollRad)
        val sr = sin(rollRad)

        // R = Ry(yaw) * Rz(roll)
        out[0] = cy * cr
        out[1] = sr
        out[2] = -sy * cr
        out[3] = 0f

        out[4] = -cy * sr
        out[5] = cr
        out[6] = sy * sr
        out[7] = 0f

        out[8] = sy
        out[9] = 0f
        out[10] = cy
        out[11] = 0f

        out[12] = x
        out[13] = y
        out[14] = z
        out[15] = 1f
    }

    fun destroy() {
        if (stalkerVisible) {
            scene.remove(bodyEntity)
            scene.remove(eyesEntity)
            stalkerVisible = false
        }
        engine.destroyEntity(bodyEntity)
        EntityManager.get().destroy(bodyEntity)
        engine.destroyEntity(eyesEntity)
        EntityManager.get().destroy(eyesEntity)

        beaconPylons.forEach { e ->
            scene.remove(e)
            engine.destroyEntity(e)
            EntityManager.get().destroy(e)
        }
        beaconLamps.forEach { e ->
            scene.remove(e)
            engine.destroyEntity(e)
            EntityManager.get().destroy(e)
        }
        beaconPylons.clear()
        beaconLamps.clear()

        bodyMesh.destroy(engine)
        eyesMesh.destroy(engine)
        beaconPylonMesh.destroy(engine)
        beaconLampMesh.destroy(engine)
    }
}
