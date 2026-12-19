package com.example.player

import com.example.net.CoordinateFrame
import com.example.world.AabbCollider
import com.example.world.TrainPose
import com.google.android.filament.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class FirstPersonController {
    // Authoritative 64-bit world coordinates (1 unit = 1 meter), scalable to 4x4 km with zero float jitter
    var worldX: Double = 1.2
    var worldY: Double = 0.0
    var worldZ: Double = 3.9

    var yawRad: Float = 2.95f // Facing Door 3 of the larger 2-car train across the platform gap
    var pitchRad: Float = -0.02f

    var currentFrame: CoordinateFrame = CoordinateFrame.WORLD
        private set

    // Train-local coordinates when currentFrame == CoordinateFrame.TRAIN
    var trainLocalX: Double = 0.0
        private set
    var trainLocalY: Double = 0.0
        private set
    var trainLocalZ: Double = 0.0
        private set
    var trainLocalYawRad: Float = 0f
        private set

    var moveInputX: Float = 0f // strafe (-1 left .. +1 right)
    var moveInputY: Float = 0f // forward (+1 forward .. -1 backward)
    var isSprinting: Boolean = false

    var anomalyProximity: Float = 0.0f
        private set
    private var anomalyPulseTimer: Float = 0f

    private var stridePhase: Float = 0f
    private var lastStepSign: Float = 1f

    var eyeHeightOffset: Float = BASE_EYE_HEIGHT
        private set
    var cameraShakeX: Float = 0f
        private set
    var cameraShakeY: Float = 0f
        private set
    var currentSpeedMps: Float = 0f
        private set

    fun look(deltaYawRad: Float, deltaPitchRad: Float) {
        if (currentFrame == CoordinateFrame.TRAIN) {
            trainLocalYawRad += deltaYawRad
            if (abs(trainLocalYawRad) > (2f * PI.toFloat())) {
                trainLocalYawRad %= (2f * PI.toFloat())
            }
        } else {
            yawRad += deltaYawRad
            if (abs(yawRad) > (2f * PI.toFloat())) {
                yawRad %= (2f * PI.toFloat())
            }
        }
        pitchRad = (pitchRad + deltaPitchRad).coerceIn(-1.12f, 1.12f)
    }

    fun triggerAnomalyPulse() {
        anomalyPulseTimer = 6.0f
    }

    fun currentTrainSectionLabel(): String {
        if (currentFrame != CoordinateFrame.TRAIN) return "--"
        return when {
            trainLocalZ < -1.2 -> "CAR 1 [CMD]"
            trainLocalZ <= 1.2 -> "GANGWAY"
            else -> "CAR 2 [AFT]"
        }
    }

    fun respawnAtStation() {
        currentFrame = CoordinateFrame.WORLD
        worldX = 1.2
        worldY = 0.0
        worldZ = 3.9
        yawRad = 2.95f
        pitchRad = -0.02f
        trainLocalX = 0.0
        trainLocalY = 0.0
        trainLocalZ = 0.0
        trainLocalYawRad = 0f
        moveInputX = 0f
        moveInputY = 0f
        anomalyPulseTimer = 0f
        anomalyProximity = 0f
    }

    fun applyHitKnockback(fromWorldX: Double, fromWorldZ: Double, worldColliders: List<AabbCollider>) {
        if (currentFrame == CoordinateFrame.TRAIN) return
        val dx = worldX - fromWorldX
        val dz = worldZ - fromWorldZ
        val len = hypot(dx, dz).coerceAtLeast(0.01)
        val push = 1.35
        val targetX = worldX + (dx / len) * push
        val targetZ = worldZ + (dz / len) * push
        if (!collidesWithAny(targetX, worldZ, PLAYER_RADIUS, worldColliders)) {
            worldX = targetX
        }
        if (!collidesWithAny(worldX, targetZ, PLAYER_RADIUS, worldColliders)) {
            worldZ = targetZ
        }
        anomalyPulseTimer = 3.2f
    }

    /**
     * If a player triggers Transit while standing in or just outside an open doorway threshold,
     * gently nudge them inside the TRAIN coordinate frame before door colliders lock shut.
     */
    fun ensureSafeAboardForTransit(trainPose: TrainPose) {
        if (currentFrame == CoordinateFrame.TRAIN) {
            if (trainLocalX > 1.35) {
                trainLocalX = 1.20
            }
            syncWorldFromTrainPose(trainPose)
            return
        }

        // Convert world position into train-local space and pull inside if standing near the doorway sill
        val (lx, lz, localYaw) = worldToTrainLocal(worldX, worldZ, yawRad, trainPose)
        if (lx in -1.78..2.65 && lz in -19.0..19.0) {
            currentFrame = CoordinateFrame.TRAIN
            trainLocalX = lx.coerceIn(-1.55, 1.20)
            trainLocalY = 0.0
            trainLocalZ = lz.coerceIn(-17.3, 18.2)
            trainLocalYawRad = localYaw
            syncWorldFromTrainPose(trainPose)
        }
    }

    fun update(
        dt: Float,
        worldColliders: List<AabbCollider>,
        trainLocalColliders: List<AabbCollider>,
        trainPose: TrainPose,
        canBoardOrExitTrain: Boolean,
        sampleFloorHeight: (Double, Double) -> Double,
        isAtDoorwayZ: (Double) -> Boolean,
        isTransitMode: Boolean
    ): Boolean {
        var stepTriggered = false

        // Update anomaly proximity
        val tunnelDepth = ((worldX - 24.0) / 80.0).coerceAtLeast(0.0).toFloat()
        val ambientTunnelAnomaly = (tunnelDepth * 0.35f).coerceIn(0f, 0.45f)
        if (anomalyPulseTimer > 0f) {
            anomalyPulseTimer = (anomalyPulseTimer - dt).coerceAtLeast(0f)
            val pulse = sin((6.0f - anomalyPulseTimer) * 1.15f).coerceAtLeast(0f)
            anomalyProximity = maxOf(ambientTunnelAnomaly, (0.35f + 0.65f * pulse).coerceIn(0f, 1f))
        } else {
            anomalyProximity += (ambientTunnelAnomaly - anomalyProximity) * (dt * 2.5f).coerceIn(0f, 1f)
        }

        val rawInputLen = hypot(moveInputX.toDouble(), moveInputY.toDouble())
        val normScale = if (rawInputLen > 1.0) 1.0 / rawInputLen else 1.0
        val inputFwd = moveInputY.toDouble() * normScale
        val inputStrafe = moveInputX.toDouble() * normScale
        val targetSpeed = if (isSprinting) SPRINT_SPEED else WALK_SPEED

        val prevWorldX = worldX
        val prevWorldZ = worldZ

        if (currentFrame == CoordinateFrame.TRAIN) {
            val prevLocalX = trainLocalX
            val prevLocalZ = trainLocalZ

            val fwdX = cos(trainLocalYawRad.toDouble())
            val fwdZ = sin(trainLocalYawRad.toDouble())
            val rightX = -fwdZ
            val rightZ = fwdX
            val moveVecX = (fwdX * inputFwd + rightX * inputStrafe) * targetSpeed
            val moveVecZ = (fwdZ * inputFwd + rightZ * inputStrafe) * targetSpeed

            val nextLocalX = trainLocalX + moveVecX * dt
            if (!collidesWithAny(nextLocalX, trainLocalZ, TRAIN_PLAYER_RADIUS, trainLocalColliders)) {
                trainLocalX = nextLocalX
            }
            val nextLocalZ = trainLocalZ + moveVecZ * dt
            if (!collidesWithAny(trainLocalX, nextLocalZ, TRAIN_PLAYER_RADIUS, trainLocalColliders)) {
                trainLocalZ = nextLocalZ
            }

            // Disembark cleanly onto the platform when stepping out through an open +X doorway bay
            if (canBoardOrExitTrain && trainLocalX > 2.00 && isAtDoorwayZ(trainLocalZ)) {
                syncWorldFromTrainPose(trainPose)
                if (!collidesWithAny(worldX, worldZ, PLAYER_RADIUS, worldColliders)) {
                    currentFrame = CoordinateFrame.WORLD
                } else {
                    trainLocalX = prevLocalX
                    trainLocalZ = prevLocalZ
                }
            }

            if (currentFrame == CoordinateFrame.TRAIN) {
                syncWorldFromTrainPose(trainPose)
            }
            val movedDist = hypot(trainLocalX - prevLocalX, trainLocalZ - prevLocalZ).toFloat()
            currentSpeedMps = if (dt > 1e-5f) movedDist / dt else 0f
        } else {
            val fwdX = cos(yawRad.toDouble())
            val fwdZ = sin(yawRad.toDouble())
            val rightX = -fwdZ
            val rightZ = fwdX
            val moveVecX = (fwdX * inputFwd + rightX * inputStrafe) * targetSpeed
            val moveVecZ = (fwdZ * inputFwd + rightZ * inputStrafe) * targetSpeed

            val nextX = worldX + moveVecX * dt
            if (!collidesWithAny(nextX, worldZ, PLAYER_RADIUS, worldColliders)) {
                worldX = nextX
            }
            val nextZ = worldZ + moveVecZ * dt
            if (!collidesWithAny(worldX, nextZ, PLAYER_RADIUS, worldColliders)) {
                worldZ = nextZ
            }

            // Board seamlessly into TRAIN coordinate space when crossing into the car threshold
            if (canBoardOrExitTrain) {
                val (lx, lz, localYaw) = worldToTrainLocal(worldX, worldZ, yawRad, trainPose)
                if (lx in -1.78..1.98 && lz in -19.0..19.0 &&
                    !collidesWithAny(lx, lz, TRAIN_PLAYER_RADIUS, trainLocalColliders)
                ) {
                    currentFrame = CoordinateFrame.TRAIN
                    trainLocalX = lx
                    trainLocalY = 0.0
                    trainLocalZ = lz
                    trainLocalYawRad = localYaw
                    syncWorldFromTrainPose(trainPose)
                }
            }

            val movedDist = hypot(worldX - prevWorldX, worldZ - prevWorldZ).toFloat()
            currentSpeedMps = if (dt > 1e-5f) movedDist / dt else 0f
        }

        // Smooth elevation update via sampleFloorHeight(x, z)
        val targetFloorY = if (currentFrame == CoordinateFrame.TRAIN) {
            trainPose.originY + trainPose.floorOffsetY
        } else {
            sampleFloorHeight(worldX, worldZ)
        }
        val elevAlpha = (dt * 14.0).coerceIn(0.0, 1.0)
        worldY += (targetFloorY - worldY) * elevAlpha

        // Head-bob & synchronized footstep cadence
        if (currentSpeedMps > 0.25f) {
            val cadence = if (isSprinting) 12.5f else 8.6f
            stridePhase += dt * cadence * (currentSpeedMps / targetSpeed).toFloat().coerceIn(0.4f, 1.15f)
            val bobAmp = if (isSprinting) 0.048f else 0.028f
            eyeHeightOffset = BASE_EYE_HEIGHT + sin(stridePhase) * bobAmp

            val stepSign = sin(stridePhase)
            if (lastStepSign >= 0f && stepSign < 0f) {
                stepTriggered = true
            }
            lastStepSign = stepSign
        } else {
            stridePhase += dt * 1.4f
            eyeHeightOffset = BASE_EYE_HEIGHT + sin(stridePhase) * 0.007f
            lastStepSign = 1f
        }

        // Diegetic bodycam tremor from Train Transit or Anomaly Proximity
        val shakeMag = anomalyProximity * 0.024f + if (isTransitMode) 0.007f else 0f
        val activeTrainSway = if (currentFrame == CoordinateFrame.TRAIN) trainPose.swayOffsetX else 0f
        if (shakeMag > 0.0005f) {
            val t = stridePhase * 7.3f + anomalyPulseTimer * 19.0f
            cameraShakeX = sin(t * 1.7f) * shakeMag + activeTrainSway
            cameraShakeY = cos(t * 2.3f) * shakeMag
        } else {
            cameraShakeX = activeTrainSway
            cameraShakeY = 0f
        }

        return stepTriggered
    }

    private fun syncWorldFromTrainPose(trainPose: TrainPose) {
        val c = cos(trainPose.yawRad.toDouble())
        val s = sin(trainPose.yawRad.toDouble())
        worldX = trainPose.originX + c * trainLocalX + s * trainLocalZ
        worldZ = trainPose.originZ - s * trainLocalX + c * trainLocalZ
        worldY = trainPose.originY + trainPose.floorOffsetY + trainLocalY
        yawRad = trainLocalYawRad - trainPose.yawRad
    }

    private fun worldToTrainLocal(
        wx: Double,
        wz: Double,
        wYaw: Float,
        trainPose: TrainPose
    ): Triple<Double, Double, Float> {
        val dx = wx - trainPose.originX
        val dz = wz - trainPose.originZ
        val c = cos(trainPose.yawRad.toDouble())
        val s = sin(trainPose.yawRad.toDouble())
        val lx = c * dx - s * dz
        val lz = s * dx + c * dz
        val lYaw = wYaw + trainPose.yawRad
        return Triple(lx, lz, lYaw)
    }

    fun getForwardDirection(out: FloatArray) {
        val cosPitch = cos(pitchRad)
        out[0] = cos(yawRad) * cosPitch
        out[1] = sin(pitchRad)
        out[2] = sin(yawRad) * cosPitch
    }

    fun getRightDirection(out: FloatArray) {
        out[0] = -sin(yawRad)
        out[1] = 0f
        out[2] = cos(yawRad)
    }

    fun applyToFilamentCamera(camera: Camera, trainPose: TrainPose) {
        val fwd = FloatArray(3)
        getForwardDirection(fwd)

        val eyeX = cameraShakeX.toDouble()
        val eyeY = (eyeHeightOffset + cameraShakeY).toDouble()
        val eyeZ = 0.0

        val rollOffset = if (currentFrame == CoordinateFrame.TRAIN) trainPose.swayRollRad else 0f
        val roll = rollOffset + (anomalyProximity * 0.025f * sin(anomalyPulseTimer * 11f))
        val rightX = -sin(yawRad)
        val rightZ = cos(yawRad)
        val upX = (rightX * sin(roll)).toDouble()
        val upY = cos(roll).toDouble()
        val upZ = (rightZ * sin(roll)).toDouble()

        camera.lookAt(
            eyeX, eyeY, eyeZ,
            eyeX + fwd[0], eyeY + fwd[1], eyeZ + fwd[2],
            upX, upY, upZ
        )
    }

    private fun collidesWithAny(
        px: Double,
        pz: Double,
        radius: Double,
        colliders: List<AabbCollider>
    ): Boolean {
        for (i in colliders.indices) {
            val c = colliders[i]
            if (px + radius > c.minX && px - radius < c.maxX &&
                pz + radius > c.minZ && pz - radius < c.maxZ
            ) {
                return true
            }
        }
        return false
    }

    companion object {
        private const val BASE_EYE_HEIGHT = 1.44f
        private const val WALK_SPEED = 2.65
        private const val SPRINT_SPEED = 4.95
        private const val PLAYER_RADIUS = 0.24
        private const val TRAIN_PLAYER_RADIUS = 0.22
    }
}
