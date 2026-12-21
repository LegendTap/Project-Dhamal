package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import java.util.EnumMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Stereo procedural + optional asset-backed environmental audio engine.
 * Driven by [EnvironmentAudioController] for smooth 6-region acoustic crossfading,
 * material-aware pre-synthesized footsteps, listener-relative positional one-shots,
 * and bounded worker voice concurrency (zero unbounded Thread spawning, zero render-thread audio work).
 */
class AudioEngine(private val context: Context) {

    val controller = EnvironmentAudioController()

    private var mediaPlayer: MediaPlayer? = null
    private var soundPool: SoundPool? = null
    private var rawFootstepSoundId: Int = 0

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val droneTrackLock = Any()
    private val footstepLock = Any()
    private var droneThread: Thread? = null
    @Volatile
    private var droneTrack: AudioTrack? = null
    private val footstepTracks = EnumMap<SurfaceMaterialType, AudioTrack>(SurfaceMaterialType::class.java)
    @Volatile
    private var oneShotExecutor: ExecutorService? = null

    fun isRunning(): Boolean = running.get()

    @Volatile
    var anomalyIntensity: Float = 0f

    @Volatile
    var transitIntensity: Float = 0f

    @Volatile
    var stalkerIntensity: Float = 0f

    @Volatile
    var isStalkerChasing: Boolean = false

    fun setEnvironmentRegion(regionId: String, busId: String? = null) {
        controller.setTargetRegion(regionId, busId)
    }

    fun start() {
        if (running.getAndSet(true)) {
            resume()
            return
        }
        paused.set(false)
        controller.start()

        oneShotExecutor = Executors.newFixedThreadPool(MAX_WORKER_THREADS) { r ->
            Thread(r, "UnknownAudioOneShot").apply { isDaemon = true }
        }

        val rawDroneId = context.resources.getIdentifier("metro_drone", "raw", context.packageName)
        val rawStepId = context.resources.getIdentifier("footstep", "raw", context.packageName)

        if (rawDroneId != 0) {
            mediaPlayer = runCatching {
                MediaPlayer.create(context, rawDroneId)?.apply {
                    isLooping = true
                    setVolume(0.55f, 0.55f)
                    start()
                }
            }.getOrNull()
        }
        if (mediaPlayer == null) {
            controller.usingProceduralFallback = true
            startProceduralStereoAmbience()
        } else {
            controller.usingProceduralFallback = false
        }

        if (rawStepId != 0) {
            soundPool = runCatching {
                SoundPool.Builder().setMaxStreams(4).build().also { pool ->
                    rawFootstepSoundId = pool.load(context, rawStepId, 1)
                }
            }.getOrNull()
        }
        if (soundPool == null || rawFootstepSoundId == 0) {
            prepareProceduralFootstepTracks()
        }
    }

    fun pause() {
        if (!running.get() || paused.getAndSet(true)) return
        controller.pause()
        runCatching { mediaPlayer?.pause() }
        synchronized(droneTrackLock) {
            runCatching { droneTrack?.pause() }
        }
    }

    fun resume() {
        if (!running.get() || !paused.getAndSet(false)) return
        controller.resume()
        runCatching { mediaPlayer?.start() }
        synchronized(droneTrackLock) {
            runCatching { droneTrack?.play() }
        }
    }

    fun playFootstep(
        sprinting: Boolean,
        surface: SurfaceMaterialType = SurfaceMaterialType.CONCRETE
    ) {
        if (!running.get() || paused.get()) return
        val pool = soundPool
        if (pool != null && rawFootstepSoundId != 0) {
            val vol = if (sprinting) 0.75f else 0.48f
            val baseRate = when (surface) {
                SurfaceMaterialType.TRAIN_METAL -> 1.12f
                SurfaceMaterialType.STATION_TILE -> 1.04f
                SurfaceMaterialType.WATER -> 0.80f
                SurfaceMaterialType.TRACK_BALLAST -> 0.90f
                SurfaceMaterialType.CONCRETE -> 0.96f
            }
            val rate = if (sprinting) baseRate * 1.10f else baseRate
            pool.play(rawFootstepSoundId, vol, vol, 1, 0, rate)
            return
        }

        synchronized(footstepLock) {
            if (!running.get() || paused.get()) return
            val track = footstepTracks[surface] ?: footstepTracks[SurfaceMaterialType.CONCRETE] ?: return
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.reloadStaticData()
                val gain = if (sprinting) 0.65f else 0.42f
                track.setVolume(gain)
                track.play()
            } catch (_: Throwable) {
                // Ignore transient AudioTrack/HAL errors during pause/stop/route change
            }
        }
    }

    fun playBreakerOnline() {
        playOneShotPcm(durationSec = 0.55f, leftGain = 0.9f, rightGain = 0.9f) { t, _ ->
            val clunk = if (t < 0.09) sin(2.0 * PI * 92.0 * t) * exp(-t * 32.0) * 0.65 else 0.0
            val hum = (sin(2.0 * PI * 220.0 * t) * 0.45 + sin(2.0 * PI * 330.0 * t) * 0.35) *
                exp(-((t - 0.08).coerceAtLeast(0.0)) * 4.8) * (if (t >= 0.08) 1.0 else 0.0)
            (clunk + hum) * 0.65
        }
    }

    fun playDoorSlide() {
        playOneShotPcm(durationSec = 0.48f, leftGain = 0.9f, rightGain = 0.9f) { t, noise ->
            val env = sin((t / 0.48).coerceIn(0.0, 1.0) * PI)
            val grind = sin(2.0 * PI * (68.0 + t * 28.0) * t) * 0.28
            (noise * 0.42 + grind) * env * 0.62
        }
    }

    fun playScreechAlert() {
        playOneShotPcm(durationSec = 0.72f, leftGain = 1.0f, rightGain = 1.0f) { t, noise ->
            val env = exp(-t * 3.1) * (1.0 - exp(-t * 80.0))
            val f1 = 440.0 + sin(t * 24.0) * 55.0 - t * 140.0
            val f2 = 622.0 + sin(t * 31.0) * 70.0
            val shriek = sin(2.0 * PI * f1 * t) * 0.42 + sin(2.0 * PI * f2 * t) * 0.30
            (shriek + noise * 0.28) * env * 0.55
        }
    }

    fun playHitStatic() {
        playOneShotPcm(durationSec = 0.36f, leftGain = 1.0f, rightGain = 1.0f) { t, noise ->
            val env = exp(-t * 6.5)
            val impact = sin(2.0 * PI * (120.0 - t * 220.0).coerceAtLeast(32.0) * t) * 0.75
            (impact + noise * 0.85) * env * 0.78
        }
    }

    fun playPositionalOneShot(
        kind: PositionalSoundKind,
        srcX: Double,
        srcZ: Double,
        listenerX: Double,
        listenerZ: Double,
        listenerYawRad: Float,
        maxDistanceM: Double = 36.0
    ) {
        val gain = EnvironmentAudioController.computeStereoGain(
            srcX = srcX,
            srcZ = srcZ,
            listenerX = listenerX,
            listenerZ = listenerZ,
            listenerYawRad = listenerYawRad,
            maxDistanceM = maxDistanceM
        )
        if (gain.distanceAttenuation < 0.03f) return
        when (kind) {
            PositionalSoundKind.WATER_DRIP ->
                playOneShotPcm(0.18f, gain.left, gain.right) { t, _ ->
                    val env = exp(-t * 26.0)
                    sin(2.0 * PI * (820.0 + t * 2400.0) * t) * env * 0.42
                }
            PositionalSoundKind.BREAKER_HUM ->
                playOneShotPcm(0.32f, gain.left, gain.right) { t, _ ->
                    val env = sin((t / 0.32).coerceIn(0.0, 1.0) * PI)
                    (sin(2.0 * PI * 120.0 * t) * 0.45 + sin(2.0 * PI * 240.0 * t) * 0.25) * env * 0.36
                }
            PositionalSoundKind.DOOR_SLIDE ->
                playOneShotPcm(0.45f, gain.left, gain.right) { t, noise ->
                    val env = sin((t / 0.45).coerceIn(0.0, 1.0) * PI)
                    (noise * 0.38 + sin(2.0 * PI * 72.0 * t) * 0.24) * env * 0.55
                }
            PositionalSoundKind.STALKER_ALERT ->
                playOneShotPcm(0.55f, gain.left, gain.right) { t, noise ->
                    val env = exp(-t * 3.8)
                    (sin(2.0 * PI * (410.0 - t * 110.0) * t) * 0.4 + noise * 0.3) * env * 0.52
                }
        }
    }

    private fun playOneShotPcm(
        durationSec: Float,
        leftGain: Float,
        rightGain: Float,
        generator: (tSec: Double, rawNoise: Double) -> Double
    ) {
        if (!running.get() || paused.get()) return
        val exec = oneShotExecutor ?: return
        if (!controller.tryAcquireVoice()) return

        try {
            exec.execute {
            var track: AudioTrack? = null
            try {
                val sampleRate = SAMPLE_RATE
                val frames = (sampleRate * durationSec).toInt().coerceAtLeast(512)
                val pcm = ShortArray(frames * 2) // interleaved stereo
                val rng = Random(System.nanoTime())
                val lG = leftGain.coerceIn(0f, 1f)
                val rG = rightGain.coerceIn(0f, 1f)
                for (i in 0 until frames) {
                    val t = i.toDouble() / sampleRate
                    val n = rng.nextDouble() * 2.0 - 1.0
                    val s = generator(t, n).coerceIn(-0.95, 0.95)
                    pcm[i * 2] = (s * lG * Short.MAX_VALUE).toInt().toShort()
                    pcm[i * 2 + 1] = (s * rG * Short.MAX_VALUE).toInt().toShort()
                }
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((durationSec * 1000f).toLong() + 80L)
            } catch (_: Throwable) {
                // Guard against transient audio hardware errors during shutdown
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                controller.releaseVoice()
            }
            }
        } catch (_: RejectedExecutionException) {
            controller.releaseVoice()
        }
    }

    private fun startProceduralStereoAmbience() {
        val sampleRate = SAMPLE_RATE
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
        }.getOrNull() ?: return

        droneTrack = track
        runCatching { track.play() }

        droneThread = Thread {
            val frames = 1024
            val chunkDt = frames.toFloat() / sampleRate.toFloat()
            val pcm = ShortArray(frames * 2)
            val delayBufL = DoubleArray(REVERB_DELAY_SAMPLES)
            val delayBufR = DoubleArray(REVERB_DELAY_SAMPLES)
            var delayIdx = 0

            var phase1 = 0.0
            var phase2 = 0.0
            var phase3 = 0.0
            var lfoPhase = 0.0
            var railClock = 0.0
            var heartClock = 0.0
            var dripClock = 0.0
            var dripPan = 0.0
            var filteredNoiseL = 0.0
            var filteredNoiseR = 0.0
            val rng = Random(1337)

            while (running.get()) {
                if (paused.get()) {
                    try {
                        Thread.sleep(40L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val mix = controller.stepCrossfade(chunkDt)
                val anomaly = anomalyIntensity.coerceIn(0f, 1f)
                val transit = transitIntensity.coerceIn(0f, 1f)
                val stalker = stalkerIntensity.coerceIn(0f, 1f)
                val chasing = isStalkerChasing

                val beatPeriod = when {
                    chasing -> 0.48
                    stalker > 0.25f -> 0.88 - stalker * 0.34
                    else -> 1.1
                }
                val dripInterval = if (mix.dripRateHz > 0.01f) 1.0 / mix.dripRateHz else 999.0

                for (i in 0 until frames) {
                    lfoPhase += (2.0 * PI * 0.13) / sampleRate
                    val lfo = 0.5 + 0.5 * sin(lfoPhase)

                    val f1 = mix.subFreqHz + transit * 14.0 + stalker * 5.0
                    val f2 = f1 * 1.5 + anomaly * 4.5 + if (chasing) 9.0 else 0.0
                    val f3 = mix.harmonicFreqHz + anomaly * 26.0 + stalker * 38.0

                    phase1 += (2.0 * PI * f1) / sampleRate
                    phase2 += (2.0 * PI * f2) / sampleRate
                    phase3 += (2.0 * PI * f3) / sampleRate

                    val rawL = rng.nextDouble() * 2.0 - 1.0
                    val rawR = rng.nextDouble() * 2.0 - 1.0
                    filteredNoiseL = filteredNoiseL * 0.94 + rawL * 0.06
                    filteredNoiseR = filteredNoiseR * 0.94 + rawR * 0.06

                    var railClack = 0.0
                    if (transit > 0.05f) {
                        railClock = (railClock + 1.0 / sampleRate) % 0.62
                        val pulseA = if (railClock < 0.06) exp(-railClock * 75.0) else 0.0
                        val dtB = railClock - 0.14
                        val pulseB = if (dtB in 0.0..0.06) exp(-dtB * 75.0) else 0.0
                        val env = (pulseA + pulseB * 0.85) * transit
                        railClack = (rawL * 0.45 + sin(phase1 * 2.8) * 0.55) * env * 0.62
                    } else {
                        railClock = 0.0
                    }

                    var heartbeat = 0.0
                    if (stalker > 0.22f || chasing) {
                        heartClock = (heartClock + 1.0 / sampleRate) % beatPeriod
                        val lub = if (heartClock < 0.09) exp(-heartClock * 42.0) else 0.0
                        val dtDub = heartClock - 0.16
                        val dub = if (dtDub in 0.0..0.09) exp(-dtDub * 48.0) * 0.72 else 0.0
                        val gain = if (chasing) 0.78 else stalker * 0.56
                        heartbeat = sin(phase1 * 1.35) * (lub + dub) * gain
                    } else {
                        heartClock = 0.0
                    }

                    var dripL = 0.0
                    var dripR = 0.0
                    if (mix.dripRateHz > 0.05f) {
                        dripClock += 1.0 / sampleRate
                        if (dripClock >= dripInterval) {
                            dripClock = 0.0
                            dripPan = rng.nextDouble() * 2.0 - 1.0
                        }
                        if (dripClock < 0.09) {
                            val dEnv = exp(-dripClock * 42.0)
                            val dSig = sin(2.0 * PI * (760.0 + dripClock * 2100.0) * dripClock) * dEnv * 0.18
                            val lPan = (0.5 - dripPan * 0.45).coerceIn(0.05, 0.95)
                            dripL = dSig * lPan
                            dripR = dSig * (1.0 - lPan)
                        }
                    }

                    val sub = sin(phase1) * mix.droneGain + sin(phase2) * (0.20 + 0.10 * lfo)
                    val hum = sin(phase3) * (0.04 * mix.humGain + anomaly * 0.14 + stalker * 0.11)
                    val windGain = mix.windGain + transit * 0.28 + anomaly * 0.18 + stalker * 0.14

                    val dryL = (sub + hum + filteredNoiseL * windGain + railClack + heartbeat + dripL) * 0.36
                    val dryR = (sub + hum + (filteredNoiseR * mix.stereoWidth + filteredNoiseL * (1.0 - mix.stereoWidth)) * windGain + railClack + heartbeat + dripR) * 0.36

                    // Lightweight stereo feedback comb tail scaled by region reverbWetness
                    val wet = mix.reverbWetness.toDouble().coerceIn(0.0, 0.72)
                    val revL = delayBufL[delayIdx]
                    val revR = delayBufR[delayIdx]
                    delayBufL[delayIdx] = dryL + revR * 0.38
                    delayBufR[delayIdx] = dryR + revL * 0.38
                    delayIdx = (delayIdx + 1) % REVERB_DELAY_SAMPLES

                    val outL = (dryL + revL * wet * 0.42).coerceIn(-0.95, 0.95)
                    val outR = (dryR + revR * wet * 0.42).coerceIn(-0.95, 0.95)
                    pcm[i * 2] = (outL * Short.MAX_VALUE).toInt().toShort()
                    pcm[i * 2 + 1] = (outR * Short.MAX_VALUE).toInt().toShort()
                }
                if (running.get() && !paused.get()) {
                    synchronized(droneTrackLock) {
                        val liveTrack = droneTrack
                        if (liveTrack != null && running.get() && !paused.get()) {
                            runCatching { liveTrack.write(pcm, 0, pcm.size) }
                        }
                    }
                }
            }
        }.apply {
            name = "UnknownStereoAmbience"
            isDaemon = true
            start()
        }
    }

    private fun prepareProceduralFootstepTracks() {
        for (surface in SurfaceMaterialType.entries) {
            val pcm = EnvironmentAudioController.synthesizeFootstepPcm(surface, SAMPLE_RATE)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                    .apply { write(pcm, 0, pcm.size) }
            }.getOrNull()
            if (track != null) {
                footstepTracks[surface] = track
            }
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        paused.set(false)
        controller.release()

        val exec = oneShotExecutor
        oneShotExecutor = null
        runCatching { exec?.shutdownNow() }

        mediaPlayer?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        mediaPlayer = null

        runCatching { soundPool?.release() }
        soundPool = null

        val threadToStop = droneThread
        droneThread = null
        threadToStop?.interrupt()

        // Release AudioTracks without blocking the UI thread via Thread.join().
        synchronized(droneTrackLock) {
            droneTrack?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            droneTrack = null
        }

        synchronized(footstepLock) {
            footstepTracks.values.forEach { track ->
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            footstepTracks.clear()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 22050
        private const val REVERB_DELAY_SAMPLES = 2205 // ~100 ms cavern/tunnel echo tap
        private const val MAX_WORKER_THREADS = 4
    }
}
