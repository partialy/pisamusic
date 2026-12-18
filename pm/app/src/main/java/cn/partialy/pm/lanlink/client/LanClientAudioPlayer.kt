package cn.partialy.pm.lanlink.client

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import cn.partialy.pm.lanlink.audio.LanJitterBuffer
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 子设备低延迟 AudioTrack 播放器：
 * - 运行在独立 URGENT_AUDIO 渲染线程；
 * - 使用 AudioTrack.getTimestamp() 估算当前将要写入硬件的样本实际从扬声器出声的单调时钟位置；
 * - 驱动 LanJitterBuffer 完成预缓冲静音等待、三段式微调重采样纠偏与 5ms 硬纠偏交叉淡变。
 */
class LanClientAudioPlayer(
    private val context: Context? = null,
    private val sampleRate: Int = LanLinkProtocol.AUDIO_SAMPLE_RATE,
    private val chunkSamples: Int = LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME, // 5ms 渲染粒度 @ 48kHz
    private val driftToleranceProvider: () -> Int = { LanLinkProtocol.DRIFT_TOLERANCE_DEFAULT_MS },
    private val mutedProvider: () -> Boolean = { false },
    private val volumeProvider: () -> Float = { 1.0f },
    private val onMetrics: (
        syncState: cn.partialy.pm.lanlink.protocol.LanLinkSyncState,
        driftMs: Double,
        bufferFillMs: Int,
        droppedFrames: Int,
        underruns: Int,
        hardResyncCount: Int,
    ) -> Unit = { _, _, _, _, _, _ -> },
) {
    private val jitterBuffer = LanJitterBuffer(sampleRate = sampleRate)
    private val running = AtomicBoolean(false)
    private val threadRef = AtomicReference<Thread?>(null)
    private val estimatedLatencyMs = AtomicInteger(40)
    @Volatile private var audioFocusRequest: AudioFocusRequest? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        requestMediaAudioFocus()
        val thread = Thread({ renderLoop() }, "LanClientAudioTrack").apply {
            isDaemon = true
            start()
        }
        threadRef.set(thread)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        threadRef.getAndSet(null)?.let { t ->
            t.interrupt()
            runCatching { t.join(500L) }
        }
        abandonMediaAudioFocus()
        jitterBuffer.clear()
    }

    private fun requestMediaAudioFocus() {
        val am = context?.applicationContext?.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setOnAudioFocusChangeListener { /* 保持局域网联动同步播放，不因瞬时提示音中断 */ }
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            }
        }
    }

    private fun abandonMediaAudioFocus() {
        val am = context?.applicationContext?.getSystemService(AudioManager::class.java) ?: return
        val req = audioFocusRequest ?: return
        audioFocusRequest = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                am.abandonAudioFocusRequest(req)
            }
        }
    }

    fun resetBuffer() {
        jitterBuffer.clear()
    }

    fun pushFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {
        jitterBuffer.pushFrame(frame, playAtClientUs)
    }

    private fun renderLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(chunkSamples * 4 * 4)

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
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        val pcmChunk = ShortArray(chunkSamples * 2)
        val audioTimestamp = AudioTimestamp()
        var writtenFrames = 0L
        var smoothedLatencyUs = -1L
        var lastMetricsReportMs = 0L
        var lastLogMs = 0L

        try {
            track.play()
            while (running.get()) {
                val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
                val (rawLatencyUs, tsOk) = estimateOutputLatencyUs(track, audioTimestamp, writtenFrames)
                smoothedLatencyUs = if (smoothedLatencyUs < 0L || kotlin.math.abs(rawLatencyUs - smoothedLatencyUs) > 30_000L) {
                    rawLatencyUs
                } else {
                    smoothedLatencyUs + ((rawLatencyUs - smoothedLatencyUs) * 0.15).toLong()
                }
                val latencyUs = smoothedLatencyUs
                estimatedLatencyMs.set((latencyUs / 1000L).toInt())

                val metrics = jitterBuffer.render(
                    outInterleaved = pcmChunk,
                    outSampleCount = chunkSamples,
                    clockNowUs = nowUs,
                    hardwareOutputLatencyUs = latencyUs,
                    driftToleranceMs = driftToleranceProvider(),
                    muted = mutedProvider(),
                    volume = volumeProvider(),
                )

                val written = track.write(pcmChunk, 0, pcmChunk.size, AudioTrack.WRITE_BLOCKING)
                if (written > 0) {
                    writtenFrames += (written / 2).toLong()
                } else if (written < 0) {
                    break
                }

                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastMetricsReportMs >= 250L) {
                    lastMetricsReportMs = nowMs
                    onMetrics(
                        metrics.syncState,
                        metrics.driftMs,
                        metrics.bufferFillMs,
                        metrics.droppedFrames,
                        metrics.underruns,
                        metrics.hardResyncCount,
                    )
                }
                if (nowMs - lastLogMs >= 1000L) {
                    lastLogMs = nowMs
                    Log.i(
                        "LanLink",
                        String.format(
                            Locale.ROOT,
                            "CLIENT state=%s drift=%+.2fms buf=%dms lat=%dms(ts=%s) rate=%.4f drop=%d ur=%d resync=%d",
                            metrics.syncState.name,
                            metrics.driftMs,
                            metrics.bufferFillMs,
                            latencyUs / 1000L,
                            tsOk,
                            metrics.playbackRate,
                            metrics.droppedFrames,
                            metrics.underruns,
                            metrics.hardResyncCount,
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            // AudioTrack stop / release 退出循环
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    /**
     * 通过 AudioTrack.getTimestamp() 推算下一次 write 的第 0 帧实际出声时刻距今还有多少微秒。
     * 若硬件暂不支持时间戳，回退到已写帧数与播放头位置差估算。
     */
    private fun estimateOutputLatencyUs(
        track: AudioTrack,
        ts: AudioTimestamp,
        writtenFrames: Long,
    ): Pair<Long, Boolean> {
        if (track.getTimestamp(ts)) {
            val playedFrames = ts.framePosition
            val queuedFrames = (writtenFrames - playedFrames).coerceAtLeast(0L)
            // AudioTimestamp.nanoTime 使用 CLOCK_MONOTONIC (System.nanoTime)，不可与 elapsedRealtimeNanos 相减
            val tsAgeUs = ((System.nanoTime() - ts.nanoTime) / 1000L).coerceIn(0L, 500_000L)
            val estimatedUs = (queuedFrames * 1_000_000L / sampleRate) - tsAgeUs
            if (estimatedUs in 0L..500_000L) return estimatedUs to true
        }
        val playbackHead = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        val queuedFrames = (writtenFrames - playbackHead).coerceAtLeast(0L)
        return (queuedFrames * 1_000_000L / sampleRate).coerceIn(0L, 400_000L) to false
    }
}
