package com.example.player

import com.example.world.AabbCollider
import com.google.android.filament.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class FirstPersonController {
    // Double-precision world coordinates (1 unit = 1 meter), scalable to 4x4 km with zero float jitter
    var worldX: Double = 0.4
    var worldY: Double = 0.0
    var worldZ: Double = 2.0

    var yawRad: Float = 2.85f // Looking diagonally toward the 3-car subway train docked beside the platform
    var pitchRad: Float = -0.02f

    var moveInputX: Float = 0f // strafe (-1 left .. +1 right)
    var moveInputY: Float = 0f // forward (+1 forward .. -1 backward)
    var isSprinting: Boolean = false

    var anomalyProximity: Float = 0.0f
        private set
    private var anomalyPulseTimer: Float = 0f

    private var stridePhase: Float = 0f
    private var lastStepSign: Float = 1f

    var eyeHeightOffset: Float = 1.66f
        private set
    var cameraShakeX: Float = 0f
        private set
    var cameraShakeY: Float = 0f
        private set
    var currentSpeedMps: Float = 0f
        private set

    fun look(deltaYawRad: Float, deltaPitchRad: Float) {
        yawRad += deltaYawRad
        pitchRad = (pitchRad + deltaPitchRad).coerceIn(-1.35f, 1.35f)
    }

    fun triggerAnomalyPulse() {
        anomalyPulseTimer = 6.0f
    }

    fun update(
        dt: Float,
        colliders: List<AabbCollider>,
        isTransitMode: Boolean,
        trainSwayOffsetX: Float,
        trainSwayRollRad: Float
    ): Boolean {
        var stepTriggered = false

        // Update anomaly proximity (either pulsed manually or subtly rises deep in procedural tunnels)
        val tunnelDepth = ((worldX - 24.0) / 80.0).coerceAtLeast(0.0).toFloat()
        val ambientTunnelAnomaly = (tunnelDepth * 0.35f).coerceIn(0f, 0.45f)
        if (anomalyPulseTimer > 0f) {
            anomalyPulseTimer = (anomalyPulseTimer - dt).coerceAtLeast(0f)
            val pulse = sin((6.0f - anomalyPulseTimer) * 1.15f).coerceAtLeast(0f)
            anomalyProximity = maxOf(ambientTunnelAnomaly, (0.35f + 0.65f * pulse).coerceIn(0f, 1f))
        } else {
            anomalyProximity += (ambientTunnelAnomaly - anomalyProximity) * (dt * 2.5f).coerceIn(0f, 1f)
        }

        // Compute horizontal forward & right vectors from yawRad
        val fwdX = cos(yawRad.toDouble())
        val fwdZ = sin(yawRad.toDouble())
        val rightX = -fwdZ
        val rightZ = fwdX

        val rawInputLen = hypot(moveInputX.toDouble(), moveInputY.toDouble())
        val normScale = if (rawInputLen > 1.0) 1.0 / rawInputLen else 1.0
        val inputFwd = moveInputY.toDouble() * normScale
        val inputStrafe = moveInputX.toDouble() * normScale

        val targetSpeed = if (isSprinting) SPRINT_SPEED else WALK_SPEED
        val moveVecX = (fwdX * inputFwd + rightX * inputStrafe) * targetSpeed
        val moveVecZ = (fwdZ * inputFwd + rightZ * inputStrafe) * targetSpeed

        val prevX = worldX
        val prevZ = worldZ

        // Sliding AABB collision resolution on X then Z
        val nextX = worldX + moveVecX * dt
        if (!collidesWithAny(nextX, worldZ, PLAYER_RADIUS, colliders)) {
            worldX = nextX
        }
        val nextZ = worldZ + moveVecZ * dt
        if (!collidesWithAny(worldX, nextZ, PLAYER_RADIUS, colliders)) {
            worldZ = nextZ
        }

        val movedDist = hypot(worldX - prevX, worldZ - prevZ).toFloat()
        currentSpeedMps = if (dt > 1e-5f) movedDist / dt else 0f

        // Head-bob & synchronized footstep cadence
        if (currentSpeedMps > 0.25f) {
            val cadence = if (isSprinting) 12.5f else 8.6f
            stridePhase += dt * cadence * (currentSpeedMps / targetSpeed).toFloat().coerceIn(0.4f, 1.15f)
            val bobAmp = if (isSprinting) 0.055f else 0.034f
            eyeHeightOffset = 1.66f + sin(stridePhase) * bobAmp

            val stepSign = sin(stridePhase)
            if (lastStepSign >= 0f && stepSign < 0f) {
                stepTriggered = true
            }
            lastStepSign = stepSign
        } else {
            // Subtle breathing sway while idle
            stridePhase += dt * 1.4f
            eyeHeightOffset = 1.66f + sin(stridePhase) * 0.008f
            lastStepSign = 1f
        }

        // Diegetic bodycam tremor from Train Transit or Anomaly Proximity
        val shakeMag = anomalyProximity * 0.024f + if (isTransitMode) 0.006f else 0f
        if (shakeMag > 0.0005f) {
            val t = stridePhase * 7.3f + anomalyPulseTimer * 19.0f
            cameraShakeX = sin(t * 1.7f) * shakeMag + trainSwayOffsetX
            cameraShakeY = cos(t * 2.3f) * shakeMag
        } else {
            cameraShakeX = trainSwayOffsetX
            cameraShakeY = 0f
        }

        if (abs(yawRad) > (2f * PI.toFloat())) {
            yawRad %= (2f * PI.toFloat())
        }
        return stepTriggered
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

    fun applyToFilamentCamera(camera: Camera, trainSwayRollRad: Float) {
        val fwd = FloatArray(3)
        getForwardDirection(fwd)

        val eyeX = cameraShakeX.toDouble()
        val eyeY = (eyeHeightOffset + cameraShakeY).toDouble()
        val eyeZ = 0.0

        val roll = trainSwayRollRad + (anomalyProximity * 0.025f * sin(anomalyPulseTimer * 11f))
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
        private const val WALK_SPEED = 2.85
        private const val SPRINT_SPEED = 5.10
        private const val PLAYER_RADIUS = 0.36
    }
}
