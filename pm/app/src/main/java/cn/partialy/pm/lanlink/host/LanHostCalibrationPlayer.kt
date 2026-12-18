package cn.partialy.pm.lanlink.host

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import android.util.Log
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 主设备独立节拍校准发生器与对齐播放器（免播歌校准）：
 * - 不依赖 ExoPlayer 是否正在播放歌曲，独立合成高辨识度 4/4 拍 1Hz 校准木鱼/滴答节拍
 *   （重拍 1480Hz + 谐波，弱拍 1000Hz，1ms 瞬态起音 + 18ms 干净衰减，拍间全静音）；
 * - 使用与 ExoPlayer 相同的标准媒体通路（USAGE_MEDIA + CONTENT_TYPE_MUSIC + 普通流模式）
 *   配合 AudioTrack.getTimestamp() 测算真实扬声器出声时刻；
 * - 本地经等长 syncBufferMs 延迟队列后出声，同时将原始 20ms PCM 帧按真实物理出声时刻
 *   `playAtHostUs = nowUs + hostTrackLatencyUs + delayDurationUs` 立即广播给全部子设备，
 *   校准得到的声学偏移与听歌场景 1:1 通用。
 */
class LanHostCalibrationPlayer(
    private val syncBufferMsProvider: () -> Int,
    private val onEncodedFrame: (pcmFrame: ByteArray, sampleCount: Int, playAtHostUs: Long) -> Unit,
    private val clockUsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() / 1000L }.getOrElse { System.nanoTime() / 1000L }
    },
) {
    private val sampleRate = LanLinkProtocol.AUDIO_SAMPLE_RATE
    private val frameSamples = LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME // 960 (20ms)
    private val frameDurationUs = LanLinkProtocol.AUDIO_FRAME_DURATION_MS * 1000L

    private val running = AtomicBoolean(false)
    private val threadRef = AtomicReference<Thread?>(null)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val thread = Thread({ renderLoop() }, "LanHostCalibrationTrack").apply {
            isDaemon = true
            start()
        }
        threadRef.set(thread)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        threadRef.getAndSet(null)?.let { t ->
            t.interrupt()
            runCatching { t.join(600L) }
        }
    }

    private fun renderLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(frameSamples * 4 * 4)

        // 使用与 ExoPlayer DefaultAudioSink 一致的标准媒体音轨（非 LOW_LATENCY），确保经由同一系统 DSP/扬声器链路
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(minBufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val audioTimestamp = AudioTimestamp()
        val delayQueue = ArrayDeque<ShortArray>()
        val silenceChunk = ShortArray(frameSamples * 2)
        var writtenFrames = 0L
        var sampleCursor = 0L
        var lastLogUs = 0L

        try {
            track.play()
            // 先预填 2 帧静音让 AudioTrack 稳定进入播放态并激活硬件时间戳
            repeat(2) {
                val w = track.write(silenceChunk, 0, silenceChunk.size, AudioTrack.WRITE_BLOCKING)
                if (w > 0) writtenFrames += (w / 2).toLong()
            }

            while (running.get()) {
                val targetDelayMs = syncBufferMsProvider().coerceIn(
                    LanLinkProtocol.SYNC_BUFFER_MIN_MS,
                    LanLinkProtocol.SYNC_BUFFER_MAX_MS,
                )
                val targetDelayFrames = (targetDelayMs / LanLinkProtocol.AUDIO_FRAME_DURATION_MS).coerceAtLeast(8)

                // 保持本地延迟队列长度与 syncBufferMs 对齐
                while (delayQueue.size < targetDelayFrames) {
                    delayQueue.addLast(silenceChunk)
                }
                while (delayQueue.size > targetDelayFrames) {
                    delayQueue.removeFirst()
                }

                val nowUs = clockUsProvider()
                val (trackLatencyUs, tsOk) = estimateOutputLatencyUs(track, audioTimestamp, writtenFrames)
                val queuedDelayUs = delayQueue.size.toLong() * frameDurationUs
                val playAtHostUs = nowUs + trackLatencyUs + queuedDelayUs

                // 生成一帧新的 20ms 校准节拍 PCM（同时生成 S16LE ByteArray 广播与 ShortArray 入本地延迟队列）
                val pcmBytes = ByteArray(LanLinkProtocol.AUDIO_PCM_BYTES_PER_FRAME)
                val pcmShorts = ShortArray(frameSamples * 2)
                fillMetronomeFrame(pcmShorts, pcmBytes, sampleCursor)
                sampleCursor += frameSamples

                onEncodedFrame(pcmBytes, frameSamples, playAtHostUs)

                delayQueue.addLast(pcmShorts)
                val toPlay = delayQueue.removeFirst()

                val written = track.write(toPlay, 0, toPlay.size, AudioTrack.WRITE_BLOCKING)
                if (written > 0) {
                    writtenFrames += (written / 2).toLong()
                } else if (written < 0) {
                    break
                }

                if (nowUs - lastLogUs >= 1_000_000L) {
                    lastLogUs = nowUs
                    Log.i(
                        "LanLink",
                        String.format(
                            Locale.ROOT,
                            "HOST_CAL lead=%dms lat=%dms(ts=%s) delayBuf=%dms",
                            (trackLatencyUs + queuedDelayUs) / 1000L,
                            trackLatencyUs / 1000L,
                            tsOk,
                            queuedDelayUs / 1000L,
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            // stop / release 退出循环
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    /**
     * 合成 1Hz（每秒 1 拍、4 拍一小节）高对比度校准木鱼节拍：
     * - 第 1 拍（重拍）：1480Hz + 2960Hz 泛音，清脆明亮；
     * - 第 2/3/4 拍（常规拍）：1000Hz + 2000Hz 泛音，利落短促；
     * - 1ms 极速起音 + 18ms 指数衰减，拍间全零静音，轻微毫秒错位立即可闻。
     */
    private fun fillMetronomeFrame(outShorts: ShortArray, outBytes: ByteArray, startSampleIndex: Long) {
        val samplesPerBeat = sampleRate // 1Hz = 48000 samples/beat
        val clickSamples = (sampleRate * 22) / 1000 // 22ms
        val attackSamples = 48 // 1ms

        for (i in 0 until frameSamples) {
            val globalIdx = startSampleIndex + i
            val beatIndex = ((globalIdx / samplesPerBeat) % 4L).toInt()
            val posInBeat = (globalIdx % samplesPerBeat).toInt()

            val sampleFloat = if (posInBeat < clickSamples) {
                val isAccent = beatIndex == 0
                val baseFreq = if (isAccent) 1480.0 else 1000.0
                val amp = if (isAccent) 0.68 else 0.52
                val attack = if (posInBeat < attackSamples) posInBeat.toDouble() / attackSamples else 1.0
                val decay = exp(-posInBeat.toDouble() / (sampleRate * 0.0055))
                val t = posInBeat.toDouble() / sampleRate
                val tone = sin(2.0 * PI * baseFreq * t) * 0.78 + sin(2.0 * PI * baseFreq * 2.0 * t) * 0.22
                (tone * amp * attack * decay).toFloat().coerceIn(-1f, 1f)
            } else {
                0f
            }

            val s = (sampleFloat * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            outShorts[i * 2] = s
            outShorts[i * 2 + 1] = s

            val off = i * 4
            val low = (s.toInt() and 0xFF).toByte()
            val high = ((s.toInt() ushr 8) and 0xFF).toByte()
            outBytes[off] = low
            outBytes[off + 1] = high
            outBytes[off + 2] = low
            outBytes[off + 3] = high
        }
    }

    private fun estimateOutputLatencyUs(
        track: AudioTrack,
        ts: AudioTimestamp,
        writtenFrames: Long,
    ): Pair<Long, Boolean> {
        if (track.getTimestamp(ts)) {
            val playedFrames = ts.framePosition
            val queuedFrames = (writtenFrames - playedFrames).coerceAtLeast(0L)
            val tsAgeUs = ((System.nanoTime() - ts.nanoTime) / 1000L).coerceIn(0L, 500_000L)
            val estimatedUs = (queuedFrames * 1_000_000L / sampleRate) - tsAgeUs
            if (estimatedUs in 0L..500_000L) return estimatedUs to true
        }
        val playbackHead = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        val queuedFrames = (writtenFrames - playbackHead).coerceAtLeast(0L)
        return (queuedFrames * 1_000_000L / sampleRate).coerceIn(0L, 400_000L) to false
    }
}
