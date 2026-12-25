package cn.partialy.pm.ui.home.fm.radio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 纯 Kotlin 预合成 25ms 低延迟「嗒嗒嗒」机械棘轮 PCM 音效引擎。
 * 无需打包外部音频资源，通过 3 条 `MODE_STATIC` AudioTrack 瞬时回放。
 */
internal class FmRadioKnobAudioEngine {
    enum class ClickType {
        UP,
        DOWN,
        LIMIT,
    }

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "fm-knob-audio").apply { isDaemon = true }
    }

    @Volatile
    private var released = false

    @Volatile
    private var trackUp: AudioTrack? = null

    @Volatile
    private var trackDown: AudioTrack? = null

    @Volatile
    private var trackLimit: AudioTrack? = null

    init {
        executor.execute {
            if (released) return@execute
            trackUp = buildStaticTrack(synthesizeClick(ClickType.UP))
            trackDown = buildStaticTrack(synthesizeClick(ClickType.DOWN))
            trackLimit = buildStaticTrack(synthesizeClick(ClickType.LIMIT))
        }
    }

    fun play(type: ClickType) {
        if (released) return
        val track = when (type) {
            ClickType.UP -> trackUp
            ClickType.DOWN -> trackDown
            ClickType.LIMIT -> trackLimit
        } ?: return
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
            track.reloadStaticData()
            track.play()
        }
    }

    fun release() {
        released = true
        val up = trackUp
        val down = trackDown
        val limit = trackLimit
        trackUp = null
        trackDown = null
        trackLimit = null
        executor.execute {
            runCatching { up?.release() }
            runCatching { down?.release() }
            runCatching { limit?.release() }
        }
        executor.shutdown()
    }

    private fun buildStaticTrack(pcm: ShortArray): AudioTrack? = runCatching {
        val byteSize = pcm.size * 2
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(byteSize)
            .build()
            .apply {
                write(pcm, 0, pcm.size)
            }
    }.getOrNull()

    private fun synthesizeClick(type: ClickType): ShortArray {
        val samples = (SAMPLE_RATE * DURATION_MS / 1000.0).toInt()
        val out = ShortArray(samples)
        val fStart = when (type) {
            ClickType.UP -> 1680.0
            ClickType.DOWN -> 1280.0
            ClickType.LIMIT -> 420.0
        }
        val fEnd = when (type) {
            ClickType.UP -> 520.0
            ClickType.DOWN -> 390.0
            ClickType.LIMIT -> 140.0
        }
        val oscGain = if (type == ClickType.LIMIT) 0.36 else 0.48
        val noiseGain = if (type == ClickType.LIMIT) 0.14 else 0.24
        val noiseCutoff = if (type == ClickType.UP) 0.52 else 0.34
        val rng = Random(type.ordinal * 997 + 42)
        var phase = 0.0
        var prevNoise = 0.0
        for (i in 0 until samples) {
            val t = i.toDouble() / samples
            val freq = fStart * (fEnd / fStart).pow(t.coerceAtMost(0.75) / 0.75)
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val wave = if (type == ClickType.LIMIT) {
                val p = (phase / (2.0 * PI)) % 1.0
                if (p < 0.5) (p * 4.0 - 1.0) else (3.0 - p * 4.0)
            } else {
                sin(phase)
            }
            val env = if (t < 0.08) t / 0.08 else exp(-(t - 0.08) * 6.5)
            val white = rng.nextDouble(-1.0, 1.0)
            val hpNoise = white - prevNoise * (1.0 - noiseCutoff)
            prevNoise = white
            val noiseEnv = exp(-t * 8.5)
            val mixed = (wave * oscGain * env + hpNoise * noiseGain * noiseEnv).coerceIn(-1.0, 1.0)
            out[i] = (mixed * Short.MAX_VALUE).toInt().toShort()
        }
        // 轻微收尾防爆音
        val fadeCount = minOf(32, samples)
        for (i in 0 until fadeCount) {
            val idx = samples - 1 - i
            out[idx] = (out[idx] * (i.toFloat() / fadeCount)).toInt().toShort()
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val DURATION_MS = 25
    }
}
