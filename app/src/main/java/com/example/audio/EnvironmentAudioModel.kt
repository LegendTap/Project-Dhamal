package com.example.audio

import com.example.world.render.AcousticFamily
import com.example.world.render.EnvironmentProfileCatalog
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin environmental audio model (zero android.* imports) so region acoustics,
 * crossfade interpolation, distance attenuation, stereo panning, surface-material footsteps,
 * bounded voice pools, and lifecycle state transitions are all JVM-unit-testable.
 */
enum class SurfaceMaterialType(
    val thudFreqHz: Float,
    val gritGain: Float,
    val decayRate: Float,
    val durationSec: Float,
    val splashGain: Float,
    val metallicRingGain: Float
) {
    STATION_TILE(thudFreqHz = 112f, gritGain = 0.28f, decayRate = 34f, durationSec = 0.13f, splashGain = 0.0f, metallicRingGain = 0.05f),
    TRAIN_METAL(thudFreqHz = 148f, gritGain = 0.18f, decayRate = 26f, durationSec = 0.15f, splashGain = 0.0f, metallicRingGain = 0.42f),
    CONCRETE(thudFreqHz = 95f, gritGain = 0.42f, decayRate = 28f, durationSec = 0.14f, splashGain = 0.0f, metallicRingGain = 0.0f),
    WATER(thudFreqHz = 68f, gritGain = 0.65f, decayRate = 16f, durationSec = 0.22f, splashGain = 0.58f, metallicRingGain = 0.0f),
    TRACK_BALLAST(thudFreqHz = 82f, gritGain = 0.72f, decayRate = 22f, durationSec = 0.17f, splashGain = 0.0f, metallicRingGain = 0.08f)
}

enum class AudioPlaybackState {
    IDLE,
    RUNNING,
    PAUSED,
    RELEASED
}

enum class PositionalSoundKind {
    BREAKER_HUM,
    WATER_DRIP,
    DOOR_SLIDE,
    STALKER_ALERT
}

data class AmbientMixParams(
    val regionId: String,
    val busId: String,
    val subFreqHz: Float,
    val harmonicFreqHz: Float,
    val droneGain: Float,
    val humGain: Float,
    val windGain: Float,
    val dripRateHz: Float,
    val reverbWetness: Float,
    val stereoWidth: Float
) {
    companion object {
        fun forRegion(regionId: String, busId: String? = null): AmbientMixParams {
            val profile = EnvironmentProfileCatalog.forRegion(regionId)
            val resolvedBus = busId ?: EnvironmentProfileCatalog.defaultBusForRegion(regionId)
            val busHumMult = EnvironmentProfileCatalog.forBus(resolvedBus)?.electricalHumMultiplier ?: 1.0f
            val (subHz, harmHz, drone, wind, width) = when (profile.acousticFamily) {
                AcousticFamily.TILED_HUM -> AcousticTuple(41.0f, 120.0f, 0.38f, 0.14f, 0.55f)
                AcousticFamily.METALLIC_DRONE -> AcousticTuple(48.0f, 148.0f, 0.48f, 0.18f, 0.70f)
                AcousticFamily.DRIP_SLOSH -> AcousticTuple(36.0f, 96.0f, 0.32f, 0.22f, 0.85f)
                AcousticFamily.DEAD_AIR_VENT -> AcousticTuple(54.0f, 165.0f, 0.42f, 0.26f, 0.40f)
                AcousticFamily.CAVERN_STONE -> AcousticTuple(33.5f, 82.0f, 0.40f, 0.20f, 0.92f)
                AcousticFamily.TUBE_GRAVEL -> AcousticTuple(39.0f, 110.0f, 0.36f, 0.24f, 0.72f)
            }
            return AmbientMixParams(
                regionId = profile.regionId,
                busId = resolvedBus,
                subFreqHz = subHz,
                harmonicFreqHz = harmHz,
                droneGain = drone,
                humGain = (profile.humGain * busHumMult).coerceIn(0.05f, 1.0f),
                windGain = wind,
                dripRateHz = profile.dripRateHz,
                reverbWetness = profile.reverbWetness,
                stereoWidth = width
            )
        }

        fun lerp(a: AmbientMixParams, b: AmbientMixParams, tRaw: Float): AmbientMixParams {
            val t = tRaw.coerceIn(0f, 1f)
            val inv = 1f - t
            return AmbientMixParams(
                regionId = if (t >= 0.5f) b.regionId else a.regionId,
                busId = if (t >= 0.5f) b.busId else a.busId,
                subFreqHz = a.subFreqHz * inv + b.subFreqHz * t,
                harmonicFreqHz = a.harmonicFreqHz * inv + b.harmonicFreqHz * t,
                droneGain = a.droneGain * inv + b.droneGain * t,
                humGain = a.humGain * inv + b.humGain * t,
                windGain = a.windGain * inv + b.windGain * t,
                dripRateHz = a.dripRateHz * inv + b.dripRateHz * t,
                reverbWetness = a.reverbWetness * inv + b.reverbWetness * t,
                stereoWidth = a.stereoWidth * inv + b.stereoWidth * t
            )
        }
    }

    private data class AcousticTuple(
        val subHz: Float,
        val harmHz: Float,
        val drone: Float,
        val wind: Float,
        val width: Float
    )
}

data class StereoGain(
    val left: Float,
    val right: Float,
    val distanceAttenuation: Float
)

/**
 * Pure-Kotlin state tracker for smooth ambient crossfades, bounded one-shot voice slots,
 * surface classification, stereo panning, and safe playback lifecycle.
 */
class EnvironmentAudioController(
    val maxConcurrentVoices: Int = DEFAULT_MAX_VOICES
) {
    private val activeVoiceCounter = AtomicInteger(0)
    private val droppedVoiceCounter = AtomicInteger(0)

    @Volatile
    var state: AudioPlaybackState = AudioPlaybackState.IDLE
        private set

    val activeVoices: Int
        get() = activeVoiceCounter.get()

    val droppedVoices: Int
        get() = droppedVoiceCounter.get()

    @Volatile
    var usingProceduralFallback: Boolean = true

    @Volatile
    var currentMix: AmbientMixParams = AmbientMixParams.forRegion("CENTRAL_METRO_CORE")
        private set

    @Volatile
    var targetMix: AmbientMixParams = currentMix
        private set

    fun start() {
        if (state == AudioPlaybackState.RELEASED) return
        state = AudioPlaybackState.RUNNING
    }

    fun pause() {
        if (state == AudioPlaybackState.RUNNING) {
            state = AudioPlaybackState.PAUSED
        }
    }

    fun resume() {
        if (state == AudioPlaybackState.PAUSED) {
            state = AudioPlaybackState.RUNNING
        }
    }

    fun release() {
        state = AudioPlaybackState.RELEASED
        activeVoiceCounter.set(0)
    }

    fun setTargetRegion(regionId: String, busId: String? = null) {
        val next = AmbientMixParams.forRegion(regionId, busId)
        val cur = targetMix
        if (next.regionId != cur.regionId || next.busId != cur.busId) {
            targetMix = next
        }
    }

    fun stepCrossfade(dtSec: Float, crossfadeDurationSec: Float = DEFAULT_CROSSFADE_SEC): AmbientMixParams {
        val alpha = (dtSec / crossfadeDurationSec.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        val next = AmbientMixParams.lerp(currentMix, targetMix, alpha)
        currentMix = next
        return next
    }

    fun tryAcquireVoice(): Boolean {
        if (state != AudioPlaybackState.RUNNING) return false
        while (true) {
            val cur = activeVoiceCounter.get()
            if (cur >= maxConcurrentVoices) {
                droppedVoiceCounter.incrementAndGet()
                return false
            }
            if (activeVoiceCounter.compareAndSet(cur, cur + 1)) {
                return true
            }
        }
    }

    fun releaseVoice() {
        while (true) {
            val cur = activeVoiceCounter.get()
            if (cur <= 0) return
            if (activeVoiceCounter.compareAndSet(cur, cur - 1)) return
        }
    }

    companion object {
        const val DEFAULT_MAX_VOICES = 8
        const val DEFAULT_CROSSFADE_SEC = 1.8f

        fun classifySurface(
            inTrainFrame: Boolean,
            inStationConcourse: Boolean,
            inTrackBed: Boolean,
            regionId: String
        ): SurfaceMaterialType = when {
            inTrainFrame -> SurfaceMaterialType.TRAIN_METAL
            inTrackBed -> SurfaceMaterialType.TRACK_BALLAST
            regionId == "FLOODED_INFRASTRUCTURE" -> SurfaceMaterialType.WATER
            inStationConcourse -> SurfaceMaterialType.STATION_TILE
            else -> SurfaceMaterialType.CONCRETE
        }

        /**
         * Elevation-aware surface classification for UNI 5D sunken basins:
         * dry upper stair steps (`>= -0.58 m`) sound like concrete, while submerged
         * lower steps & basin floor (`< -0.58 m`) trigger wet wading water footsteps.
         */
        fun classifyBasinSurface(
            inTrainFrame: Boolean,
            inStationConcourse: Boolean,
            inTrackBed: Boolean,
            playerGroundY: Float
        ): SurfaceMaterialType = when {
            inTrainFrame -> SurfaceMaterialType.TRAIN_METAL
            inTrackBed -> SurfaceMaterialType.TRACK_BALLAST
            com.example.world.FloodedBasinLayout.isSubmerged(playerGroundY) -> SurfaceMaterialType.WATER
            inStationConcourse -> SurfaceMaterialType.STATION_TILE
            else -> SurfaceMaterialType.CONCRETE
        }

        /**
         * Computes listener-relative distance attenuation and equal-power stereo pan.
         * Convention matches FirstPersonController: yaw=0 faces +X, right = (-sin(yaw), cos(yaw)).
         */
        fun computeStereoGain(
            srcX: Double,
            srcZ: Double,
            listenerX: Double,
            listenerZ: Double,
            listenerYawRad: Float,
            maxDistanceM: Double = 36.0,
            refDistanceM: Double = 2.0
        ): StereoGain {
            val dx = srcX - listenerX
            val dz = srcZ - listenerZ
            val dist = sqrt(dx * dx + dz * dz)
            if (dist >= maxDistanceM) {
                return StereoGain(0f, 0f, 0f)
            }
            val atten = if (dist <= refDistanceM) {
                1.0f
            } else {
                val norm = ((dist - refDistanceM) / (maxDistanceM - refDistanceM)).coerceIn(0.0, 1.0)
                ((1.0 - norm) * (1.0 - norm)).toFloat()
            }
            // Listener right vector matching yaw=0 facing +X
            val rx = -sin(listenerYawRad.toDouble())
            val rz = cos(listenerYawRad.toDouble())
            val pan = if (dist > 1e-4) {
                ((dx * rx + dz * rz) / dist).coerceIn(-1.0, 1.0).toFloat()
            } else {
                0f
            }
            // Equal-power stereo panning angle [0 .. PI/2]
            val angle = ((pan + 1f) * 0.25f * PI.toFloat())
            val left = cos(angle) * atten
            val right = sin(angle) * atten
            return StereoGain(left.coerceIn(0f, 1f), right.coerceIn(0f, 1f), atten)
        }

        /**
         * Pure-Kotlin deterministic waveform synthesizer for reusable surface-specific footsteps.
         */
        fun synthesizeFootstepPcm(surface: SurfaceMaterialType, sampleRate: Int = 22050): ShortArray {
            val count = (sampleRate * surface.durationSec).toInt().coerceAtLeast(512)
            val pcm = ShortArray(count)
            var lowPass = 0.0
            var seed = 0x1337BEEFL xor surface.ordinal.toLong()
            fun nextNoise(): Double {
                seed = seed * 6364136223846793005L + 1442695040888963407L
                val v = ((seed ushr 33) and 0x7FFFFFFFL).toDouble() / 0x3FFFFFFFL.toDouble()
                return v - 1.0
            }

            for (i in 0 until count) {
                val t = i.toDouble() / sampleRate
                val env = exp(-t * surface.decayRate.toDouble())
                val freq = (surface.thudFreqHz - t * 220.0).coerceAtLeast(36.0)
                val thud = sin(2.0 * PI * freq * t) * env
                val noise = nextNoise()
                val gritEnv = exp(-t * (surface.decayRate * 1.4))
                lowPass = lowPass * 0.68 + noise * gritEnv * 0.32
                val splash = if (surface.splashGain > 0f) {
                    val wave = sin(2.0 * PI * (380.0 + t * 420.0) * t) * 0.35 + noise * 0.65
                    wave * exp(-t * 11.0) * surface.splashGain
                } else {
                    0.0
                }
                val ring = if (surface.metallicRingGain > 0f) {
                    (sin(2.0 * PI * 420.0 * t) * 0.5 + sin(2.0 * PI * 760.0 * t) * 0.3) *
                        exp(-t * 19.0) * surface.metallicRingGain
                } else {
                    0.0
                }
                val sample = ((thud * 0.60 + lowPass * surface.gritGain + splash + ring) * 0.78)
                    .coerceIn(-0.95, 0.95)
                pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
            }
            return pcm
        }
    }
}
