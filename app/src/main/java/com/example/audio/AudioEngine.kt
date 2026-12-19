package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class AudioEngine(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var soundPool: SoundPool? = null
    private var rawFootstepSoundId: Int = 0

    private val running = AtomicBoolean(false)
    private var droneThread: Thread? = null
    private var droneTrack: AudioTrack? = null
    private var footstepTrack: AudioTrack? = null

    @Volatile
    var anomalyIntensity: Float = 0f

    @Volatile
    var transitIntensity: Float = 0f

    @Volatile
    var stalkerIntensity: Float = 0f

    @Volatile
    var isStalkerChasing: Boolean = false

    fun start() {
        if (running.getAndSet(true)) return

        val rawDroneId = context.resources.getIdentifier("metro_drone", "raw", context.packageName)
        val rawStepId = context.resources.getIdentifier("footstep", "raw", context.packageName)

        if (rawDroneId != 0) {
            mediaPlayer = MediaPlayer.create(context, rawDroneId)?.apply {
                isLooping = true
                setVolume(0.55f, 0.55f)
                start()
            }
        } else {
            startProceduralDroneFallback()
        }

        if (rawStepId != 0) {
            soundPool = SoundPool.Builder().setMaxStreams(4).build().also { pool ->
                rawFootstepSoundId = pool.load(context, rawStepId, 1)
            }
        } else {
            prepareProceduralFootstepTrack()
        }
    }

    fun playFootstep(sprinting: Boolean) {
        if (!running.get()) return
        val pool = soundPool
        if (pool != null && rawFootstepSoundId != 0) {
            val vol = if (sprinting) 0.75f else 0.48f
            val rate = if (sprinting) 1.12f else 0.96f
            pool.play(rawFootstepSoundId, vol, vol, 1, 0, rate)
            return
        }

        val track = footstepTrack ?: return
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
            track.reloadStaticData()
            val gain = if (sprinting) 0.65f else 0.42f
            track.setVolume(gain)
            track.play()
        } catch (_: IllegalStateException) {
            // Ignore transient AudioTrack state race during shutdown
        }
    }

    fun playBreakerOnline() {
        playOneShotPcm(durationSec = 0.55f) { t, _ ->
            val clunk = if (t < 0.09) sin(2.0 * PI * 92.0 * t) * exp(-t * 32.0) * 0.65 else 0.0
            val hum = (sin(2.0 * PI * 220.0 * t) * 0.45 + sin(2.0 * PI * 330.0 * t) * 0.35) *
                exp(-((t - 0.08).coerceAtLeast(0.0)) * 4.8) * (if (t >= 0.08) 1.0 else 0.0)
            (clunk + hum) * 0.65
        }
    }

    fun playDoorSlide() {
        playOneShotPcm(durationSec = 0.48f) { t, noise ->
            val env = sin((t / 0.48).coerceIn(0.0, 1.0) * PI)
            val grind = sin(2.0 * PI * (68.0 + t * 28.0) * t) * 0.28
            (noise * 0.42 + grind) * env * 0.62
        }
    }

    fun playScreechAlert() {
        playOneShotPcm(durationSec = 0.72f) { t, noise ->
            val env = exp(-t * 3.1) * (1.0 - exp(-t * 80.0))
            val f1 = 440.0 + sin(t * 24.0) * 55.0 - t * 140.0
            val f2 = 622.0 + sin(t * 31.0) * 70.0
            val shriek = sin(2.0 * PI * f1 * t) * 0.42 + sin(2.0 * PI * f2 * t) * 0.30
            (shriek + noise * 0.28) * env * 0.55
        }
    }

    fun playHitStatic() {
        playOneShotPcm(durationSec = 0.36f) { t, noise ->
            val env = exp(-t * 6.5)
            val impact = sin(2.0 * PI * (120.0 - t * 220.0).coerceAtLeast(32.0) * t) * 0.75
            (impact + noise * 0.85) * env * 0.78
        }
    }

    private fun playOneShotPcm(
        durationSec: Float,
        generator: (tSec: Double, rawNoise: Double) -> Double
    ) {
        if (!running.get()) return
        val sampleRate = 22050
        val count = (sampleRate * durationSec).toInt().coerceAtLeast(512)
        Thread {
            runCatching {
                val pcm = ShortArray(count)
                val rng = Random(System.nanoTime())
                for (i in 0 until count) {
                    val t = i.toDouble() / sampleRate
                    val n = rng.nextDouble() * 2.0 - 1.0
                    val sample = generator(t, n).coerceIn(-0.95, 0.95)
                    pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
                }
                val track = AudioTrack.Builder()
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
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(count * 2)
                    .build()
                track.write(pcm, 0, count)
                track.play()
                Thread.sleep((durationSec * 1000f).toLong() + 120L)
                runCatching { track.stop() }
                track.release()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun startProceduralDroneFallback() {
        val sampleRate = 22050
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val track = AudioTrack.Builder()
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
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf * 2)
            .build()

        droneTrack = track
        track.play()

        droneThread = Thread {
            val chunkSamples = 1024
            val pcm = ShortArray(chunkSamples)
            var phase1 = 0.0
            var phase2 = 0.0
            var phase3 = 0.0
            var lfoPhase = 0.0
            var railClock = 0.0
            var heartClock = 0.0
            var filteredNoise = 0.0
            val rng = Random(1337)

            while (running.get()) {
                val anomaly = anomalyIntensity.coerceIn(0f, 1f)
                val transit = transitIntensity.coerceIn(0f, 1f)
                val stalker = stalkerIntensity.coerceIn(0f, 1f)
                val chasing = isStalkerChasing

                val beatPeriod = when {
                    chasing -> 0.48
                    stalker > 0.25f -> 0.88 - stalker * 0.34
                    else -> 1.1
                }

                for (i in 0 until chunkSamples) {
                    lfoPhase += (2.0 * PI * 0.14) / sampleRate
                    val lfo = 0.5 + 0.5 * sin(lfoPhase)

                    val f1 = 41.0 + transit * 14.0 + stalker * 6.0
                    val f2 = 61.5 + anomaly * 4.5 + if (chasing) 9.0 else 0.0
                    val f3 = 123.0 + anomaly * 28.0 + stalker * 44.0

                    phase1 += (2.0 * PI * f1) / sampleRate
                    phase2 += (2.0 * PI * f2) / sampleRate
                    phase3 += (2.0 * PI * f3) / sampleRate

                    val rawNoise = (rng.nextDouble() * 2.0 - 1.0)
                    filteredNoise = filteredNoise * 0.94 + rawNoise * 0.06

                    // Procedural rhythmic rail-joint "ba-dum ... ba-dum" clack during transit
                    var railClack = 0.0
                    if (transit > 0.05f) {
                        railClock = (railClock + 1.0 / sampleRate) % 0.62
                        val pulseA = if (railClock < 0.06) exp(-railClock * 75.0) else 0.0
                        val dtB = railClock - 0.14
                        val pulseB = if (dtB in 0.0..0.06) exp(-dtB * 75.0) else 0.0
                        val env = (pulseA + pulseB * 0.85) * transit
                        railClack = (rawNoise * 0.45 + sin(phase1 * 2.8) * 0.55) * env * 0.65
                    } else {
                        railClock = 0.0
                    }

                    // Tension heartbeat thump when Stalker is near or chasing
                    var heartbeat = 0.0
                    if (stalker > 0.22f || chasing) {
                        heartClock = (heartClock + 1.0 / sampleRate) % beatPeriod
                        val lub = if (heartClock < 0.09) exp(-heartClock * 42.0) else 0.0
                        val dtDub = heartClock - 0.16
                        val dub = if (dtDub in 0.0..0.09) exp(-dtDub * 48.0) * 0.72 else 0.0
                        val gain = (if (chasing) 0.78 else stalker * 0.58)
                        heartbeat = sin(phase1 * 1.35) * (lub + dub) * gain
                    } else {
                        heartClock = 0.0
                    }

                    val sub = sin(phase1) * 0.42 + sin(phase2) * (0.24 + 0.12 * lfo)
                    val hum = sin(phase3) * (0.04 + anomaly * 0.16 + stalker * 0.12)
                    val rumble = filteredNoise * (0.14 + transit * 0.30 + anomaly * 0.22 + stalker * 0.18)

                    val sample = ((sub + hum + rumble + railClack + heartbeat) * 0.38).coerceIn(-0.95, 0.95)
                    pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
                }
                if (running.get()) {
                    track.write(pcm, 0, chunkSamples)
                }
            }
        }.apply {
            name = "UnknownAudioDrone"
            isDaemon = true
            start()
        }
    }

    private fun prepareProceduralFootstepTrack() {
        val sampleRate = 22050
        val durationSec = 0.14f
        val sampleCount = (sampleRate * durationSec).toInt()
        val pcm = ShortArray(sampleCount)
        val rng = Random(42)
        var lowPass = 0.0

        for (i in 0 until sampleCount) {
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 28.0)
            val thud = sin(2.0 * PI * (95.0 - t * 280.0).coerceAtLeast(38.0) * t) * env
            val grit = (rng.nextDouble() * 2.0 - 1.0) * exp(-t * 42.0)
            lowPass = lowPass * 0.72 + grit * 0.28
            val sample = ((thud * 0.65 + lowPass * 0.45) * 0.75).coerceIn(-0.95, 0.95)
            pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }

        val track = AudioTrack.Builder()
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
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(sampleCount * 2)
            .build()

        track.write(pcm, 0, sampleCount)
        footstepTrack = track
    }

    fun stop() {
        if (!running.getAndSet(false)) return

        mediaPlayer?.let {
            runCatching { it.stop() }
            it.release()
        }
        mediaPlayer = null

        soundPool?.release()
        soundPool = null

        droneThread?.join(250)
        droneThread = null

        droneTrack?.let {
            runCatching { it.stop() }
            it.release()
        }
        droneTrack = null

        footstepTrack?.let {
            runCatching { it.stop() }
            it.release()
        }
        footstepTrack = null
    }
}
