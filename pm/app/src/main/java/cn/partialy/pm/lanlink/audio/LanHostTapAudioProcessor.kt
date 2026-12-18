package cn.partialy.pm.lanlink.audio

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 从 DSP 后取样。以首个样本的 PTS 和 Sink 的播放头推算出声时刻，
 * 只给主机补足尚未由播放器预留的延迟。每个 Sink 独占所有音频临时区。
 */
@UnstableApi
class LanHostTapAudioProcessor(
    private val hostStateProvider: () -> HostTapConfig,
    private val onEncodedFrame: (HostTapConfig, ByteArray, Long) -> Unit,
    private val clockUsProvider: () -> Long = { SystemClock.elapsedRealtimeNanos() / 1000L },
) : BaseAudioProcessor() {
    data class HostTapConfig(
        val active: Boolean = false,
        val syncBufferMs: Int = LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS,
        val generation: Long = 0,
        val epoch: Int = 0,
    )

    private val localDelay = LanPcmDelay()
    private var extraDelayUs = 0L
    private var sinkLeadUs = 0L
    private var resampler: LanPcmResampler? = null
    private val frameBytes = ByteArray(LanLinkProtocol.AUDIO_PCM_BYTES_PER_FRAME)
    private var frameByteCursor = 0
    private var currentFrameStartPtsUs = Long.MIN_VALUE
    private var activeConfig: HostTapConfig? = null
    private var fallbackAnchorUs = Long.MIN_VALUE
    private var lastSpeed = 1f

    // ExoPlayer DefaultAudioSink 真实扬声器出声锚点（handleBuffer PTS 与 getCurrentPositionUs 同源）
    @Volatile private var lastSinkPositionUs: Long = Long.MIN_VALUE
    @Volatile private var lastSinkPositionClockUs: Long = 0L
    @Volatile private var smoothedAnchorUs: Long = Long.MIN_VALUE
    @Volatile private var playbackSpeed: Float = 1.0f

    private var trackedInputBuffer: ByteBuffer? = null
    private var trackedInputBasePos: Int = 0
    private var trackedInputBasePtsUs: Long = Long.MIN_VALUE
    private var nextInputPtsUs: Long = Long.MIN_VALUE

    fun onSinkPosition(positionUs: Long, speed: Float) {
        val nowUs = clockUsProvider()
        val safeSpeed = speed.coerceIn(0.25f, 4.0f)
        lastSinkPositionUs = positionUs
        lastSinkPositionClockUs = nowUs
        playbackSpeed = safeSpeed
        if (abs(safeSpeed - 1.0f) < 0.001f) {
            val rawAnchor = nowUs - positionUs
            val prev = smoothedAnchorUs
            smoothedAnchorUs = if (prev == Long.MIN_VALUE || abs(rawAnchor - prev) > 50_000L) {
                rawAnchor
            } else {
                prev + ((rawAnchor - prev) * 0.15).toLong()
            }
        } else {
            smoothedAnchorUs = Long.MIN_VALUE
        }
    }

    fun onSinkHandleBufferBefore(buffer: ByteBuffer, presentationTimeUs: Long, speed: Float) {
        playbackSpeed = speed.coerceIn(0.25f, 4.0f)
        if (presentationTimeUs < 0L) return
        val fmt = inputAudioFormat
        if (trackedInputBuffer !== buffer || trackedInputBasePtsUs != presentationTimeUs) {
            trackedInputBuffer = buffer
            trackedInputBasePos = buffer.position()
            trackedInputBasePtsUs = presentationTimeUs
            nextInputPtsUs = presentationTimeUs
        } else if (fmt.sampleRate > 0 && fmt.channelCount > 0) {
            val frameBytesWidth = fmt.channelCount * 2
            val consumedFrames = ((buffer.position() - trackedInputBasePos).coerceAtLeast(0)) / frameBytesWidth
            nextInputPtsUs = presentationTimeUs + consumedFrames.toLong() * 1_000_000L / fmt.sampleRate
        }
    }

    fun onSinkDiscontinuity() {
        lastSinkPositionUs = Long.MIN_VALUE
        lastSinkPositionClockUs = 0L
        smoothedAnchorUs = Long.MIN_VALUE
        trackedInputBuffer = null
        trackedInputBasePtsUs = Long.MIN_VALUE
        nextInputPtsUs = Long.MIN_VALUE
        clearCapture()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount in 1..2 &&
            inputAudioFormat.sampleRate > 0
        ) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        clearCapture()
        val fmt = inputAudioFormat
        resampler = if (fmt.sampleRate > 0 && fmt.channelCount in 1..2) {
            LanPcmResampler(fmt.sampleRate, LanLinkProtocol.AUDIO_SAMPLE_RATE)
        } else null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val cfg = hostStateProvider()
        val fmt = inputAudioFormat
        val width = fmt.channelCount * 2
        val count = inputBuffer.remaining()
        val output = replaceOutputBuffer(count)
        if (!cfg.active || fmt.sampleRate <= 0 || width <= 0 || count % width != 0) {
            if (activeConfig != null) clearCapture()
            output.put(inputBuffer)
            output.flip()
            return
        }

        val speed = playbackSpeed
        val batchPtsUs = nextInputPtsUs
        if (batchPtsUs != Long.MIN_VALUE) nextInputPtsUs += (count / width) * 1_000_000L / fmt.sampleRate
        if (cfg != activeConfig || speed != lastSpeed) {
            configureStream(cfg, batchPtsUs, speed, width)
        }
        val pos = inputBuffer.position()
        if (fmt.sampleRate == LanLinkProtocol.AUDIO_SAMPLE_RATE && width == 4 && speed == 1f) {
            // 标准格式不经过浮点转换，直接保留原始位深。
            while (inputBuffer.hasRemaining()) {
                if (frameByteCursor == 0) {
                    currentFrameStartPtsUs = samplePts(batchPtsUs, (inputBuffer.position() - pos) / 4, fmt.sampleRate)
                }
                val n = minOf(inputBuffer.remaining(), frameBytes.size - frameByteCursor)
                inputBuffer.get(frameBytes, frameByteCursor, n)
                frameByteCursor += n
                if (frameByteCursor == frameBytes.size) emitFrame(cfg)
            }
            inputBuffer.position(pos)
        } else {
            resample(inputBuffer, batchPtsUs, width, fmt.sampleRate, speed, cfg)
        }
        localDelay.process(inputBuffer, output)
        output.flip()
    }

    private fun configureStream(cfg: HostTapConfig, ptsUs: Long, speed: Float, width: Int) {
        val previous = activeConfig
        val onlyDelayChange = previous != null && previous.generation == cfg.generation &&
            previous.syncBufferMs != cfg.syncBufferMs && lastSpeed == speed
        frameByteCursor = 0
        resampler?.reset()
        if (!onlyDelayChange) {
            localDelay.reset()
            fallbackAnchorUs = Long.MIN_VALUE
            // 同一代内保持估算不变，避免每个 PCM 块随着调度抖动伸缩。
            val lead = speakerTimeUs(ptsUs, speed)?.minus(clockUsProvider())
            sinkLeadUs = lead?.takeIf { it in 15_000L..1_500_000L }
                ?: LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS * 1000L
        }
        val targetUs = (cfg.syncBufferMs * 1000L - sinkLeadUs).coerceAtLeast(0)
        val samples = (targetUs * inputAudioFormat.sampleRate * speed.toDouble() / 1_000_000).roundToInt()
        localDelay.resize(samples * width)
        extraDelayUs = (samples * 1_000_000.0 / inputAudioFormat.sampleRate / speed).roundToLong()
        activeConfig = cfg
        lastSpeed = speed
    }

    private fun resample(input: ByteBuffer, ptsUs: Long, width: Int, rate: Int, speed: Float, cfg: HostTapConfig) {
        val sampler = resampler ?: return
        val order = input.order()
        input.order(ByteOrder.LITTLE_ENDIAN)
        val start = input.position()
        var index = 0
        // 每块仅创建一次回调，避免每秒数万次闭包分配。
        val emit = LanPcmResampler.StereoEmitter { l, r ->
            if (frameByteCursor == 0) currentFrameStartPtsUs = samplePts(ptsUs, index, rate)
            appendSample(l)
            appendSample(r)
            if (frameByteCursor == frameBytes.size) emitFrame(cfg)
        }
        val ratio = speed.toDouble()
        while (index < input.remaining() / width) {
            val offset = start + index * width
            val l = input.getShort(offset) / 32768f
            val r = if (width == 4) input.getShort(offset + 2) / 32768f else l
            sampler.pushStereo(l, r, ratio, emit)
            index++
        }
        input.order(order)
    }

    private fun samplePts(start: Long, index: Int, rate: Int): Long =
        if (start == Long.MIN_VALUE) Long.MIN_VALUE else start + index * 1_000_000L / rate

    private fun appendSample(value: Float) {
        val sample = (value * 32768f).roundToInt().coerceIn(-32768, 32767)
        frameBytes[frameByteCursor++] = sample.toByte()
        frameBytes[frameByteCursor++] = (sample shr 8).toByte()
    }

    private fun speakerTimeUs(ptsUs: Long, speed: Float): Long? {
        if (ptsUs == Long.MIN_VALUE) return null
        val anchor = smoothedAnchorUs
        return when {
            anchor != Long.MIN_VALUE && abs(speed - 1f) < 0.001f -> anchor + ptsUs
            lastSinkPositionUs != Long.MIN_VALUE ->
                lastSinkPositionClockUs + ((ptsUs - lastSinkPositionUs) / speed.toDouble()).roundToLong()
            else -> null
        }
    }

    private fun emitFrame(cfg: HostTapConfig) {
        val now = clockUsProvider()
        val pts = currentFrameStartPtsUs
        val candidate = speakerTimeUs(pts, lastSpeed)
        val playAt = when {
            candidate != null && candidate - now in -20_000L..1_500_000L -> candidate
            pts == Long.MIN_VALUE -> now + sinkLeadUs
            else -> {
                // 启动时多个解码块可能在同一毫秒被连续提交，仍要保留采样间隔。
                val elapsed = (pts / lastSpeed.toDouble()).roundToLong()
                if (fallbackAnchorUs == Long.MIN_VALUE || abs(fallbackAnchorUs + elapsed - now - sinkLeadUs) > 500_000L) {
                    fallbackAnchorUs = now + sinkLeadUs - elapsed
                }
                fallbackAnchorUs + elapsed
            }
        }
        frameByteCursor = 0
        // 主服务在返回前完成编码，下一帧可直接复用此数组。
        onEncodedFrame(cfg, frameBytes, playAt + extraDelayUs)
    }

    override fun onQueueEndOfStream() {
        val cfg = activeConfig ?: return
        if (frameByteCursor > 0 && cfg == hostStateProvider()) {
            frameBytes.fill(0, frameByteCursor)
            emitFrame(cfg)
        }
        if (localDelay.size > 0) {
            val tail = replaceOutputBuffer(localDelay.size)
            localDelay.drain(tail)
            tail.flip()
        }
    }

    private fun clearCapture() {
        resampler?.reset()
        frameByteCursor = 0
        currentFrameStartPtsUs = Long.MIN_VALUE
        fallbackAnchorUs = Long.MIN_VALUE
        activeConfig = null
        localDelay.resize(0)
    }

    override fun onReset() {
        resampler = null
        onSinkDiscontinuity()
    }
}
