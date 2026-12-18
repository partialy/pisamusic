package cn.partialy.pm.lanlink.audio

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 主设备侧旁路采集与真实出声时刻对齐处理器（挂载于 PisaDspAudioProcessor 之后）：
 * - 非 HOST 模式：零重采样、零额外延迟，原样直通本地播放；
 * - HOST 模式：
 *   1. 通过 DspAudioSink 的 getCurrentPositionUs() 与 handleBuffer(presentationTimeUs)
 *      精确测算当前 PCM 真正经由 ExoPlayer AudioTrack + HAL 扬声器出声的主机单调时刻
 *      `playAtHostUs = smoothedAnchorUs + frameStartPtsUs + extraDelayUs`；
 *   2. 由于 ExoPlayer DefaultAudioSink 自身已预缓冲 ~250~400ms，默认 syncBufferMs <= 250ms 时
 *      不再额外叠加本地 delayRing（避免主端双重缓冲导致比从机慢半秒），仅当用户调高缓冲 >250ms 时
 *      补充差额本地延迟；
 *   3. 将输入 PCM 旁路重采样为 48kHz / 2ch / S16LE，每 20ms（960 采样点/声道）切帧推给子设备。
 */
@UnstableApi
class LanHostTapAudioProcessor(
    private val hostStateProvider: () -> HostTapConfig,
    private val onEncodedFrame: (pcmFrame: ByteArray, sampleCount: Int, playAtHostUs: Long) -> Unit,
    private val clockUsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() / 1000L }.getOrElse { System.nanoTime() / 1000L }
    },
) : BaseAudioProcessor() {

    data class HostTapConfig(
        val active: Boolean = false,
        val syncBufferMs: Int = LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS,
        val calibrationTone: Boolean = false,
    )

    private var resampler: LanPcmResampler? = null
    private var localCalibrationGen: LanCalibrationPulseGenerator? = null
    private val frameBytes = ByteArray(LanLinkProtocol.AUDIO_PCM_BYTES_PER_FRAME)
    private var frameSampleCursor = 0
    private var currentFrameStartPtsUs = Long.MIN_VALUE
    private var lastCalibrationEnabled = false
    private var lastHostLogUs = 0L

    // ExoPlayer DefaultAudioSink 真实扬声器出声锚点（handleBuffer PTS 与 getCurrentPositionUs 同源）
    @Volatile private var lastSinkPositionUs: Long = Long.MIN_VALUE
    @Volatile private var lastSinkPositionClockUs: Long = 0L
    @Volatile private var smoothedAnchorUs: Long = Long.MIN_VALUE
    @Volatile private var playbackSpeed: Float = 1.0f

    private var trackedInputBuffer: ByteBuffer? = null
    private var trackedInputBasePos: Int = 0
    private var trackedInputBasePtsUs: Long = Long.MIN_VALUE
    private var nextInputPtsUs: Long = Long.MIN_VALUE

    // 仅在 syncBufferMs > 250ms 时补充差额本地延迟环（默认 0ms，避免叠加 ExoPlayer 自带缓冲）
    private var delayRing = ByteArray(0)
    private var delayRead = 0
    private var delayWrite = 0
    private var delayFill = 0
    private var activeExtraDelayMs = 0
    private var lastActive = false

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
        currentFrameStartPtsUs = Long.MIN_VALUE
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
        val fmt = inputAudioFormat
        if (fmt.sampleRate > 0 && fmt.channelCount in 1..2) {
            resampler = LanPcmResampler(fmt.sampleRate, LanLinkProtocol.AUDIO_SAMPLE_RATE)
            localCalibrationGen = LanCalibrationPulseGenerator(fmt.sampleRate)
        } else {
            resampler = null
            localCalibrationGen = null
        }
        frameSampleCursor = 0
        currentFrameStartPtsUs = Long.MIN_VALUE
        lastCalibrationEnabled = false
        localCalibrationGen?.reset()
        resetDelayRing(computeExtraDelayMs(hostStateProvider().syncBufferMs))
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val cfg = hostStateProvider()
        val fmt = inputAudioFormat
        val channels = fmt.channelCount
        val frameSizeBytes = channels * 2
        val byteCount = inputBuffer.remaining()

        if (!cfg.active || cfg.calibrationTone || fmt.sampleRate <= 0 || byteCount % frameSizeBytes != 0) {
            if (lastActive) {
                lastActive = false
                frameSampleCursor = 0
                currentFrameStartPtsUs = Long.MIN_VALUE
                resampler?.reset()
                resetDelayRing(0)
            }
            val out = replaceOutputBuffer(byteCount)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val extraDelayMs = computeExtraDelayMs(cfg.syncBufferMs)
        if (!lastActive || activeExtraDelayMs != extraDelayMs) {
            lastActive = true
            frameSampleCursor = 0
            currentFrameStartPtsUs = Long.MIN_VALUE
            resampler?.reset()
            localCalibrationGen?.reset()
            resetDelayRing(extraDelayMs)
        }

        val tapResampler = resampler ?: LanPcmResampler(fmt.sampleRate, LanLinkProtocol.AUDIO_SAMPLE_RATE).also {
            resampler = it
        }

        val out = replaceOutputBuffer(byteCount)
        val inOrder = inputBuffer.order()
        val startPos = inputBuffer.position()
        val sampleFrames = byteCount / frameSizeBytes
        val useCal = cfg.calibrationTone
        val calBaseRate = fmt.sampleRate
        if (useCal != lastCalibrationEnabled) {
            lastCalibrationEnabled = useCal
            if (useCal) {
                (localCalibrationGen ?: LanCalibrationPulseGenerator(calBaseRate).also {
                    localCalibrationGen = it
                }).reset()
            }
        }
        val batchStartPtsUs = nextInputPtsUs
        if (nextInputPtsUs != Long.MIN_VALUE) {
            nextInputPtsUs += sampleFrames.toLong() * 1_000_000L / fmt.sampleRate
        }

        val localBytes = ByteArray(byteCount)
        inputBuffer.get(localBytes)
        inputBuffer.position(startPos)

        val localBuf = ByteBuffer.wrap(localBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleFrames) {
            val lShort = localBuf.getShort(i * frameSizeBytes)
            val rShort = if (channels == 2) localBuf.getShort(i * frameSizeBytes + 2) else lShort
            var lFloat = lShort / 32768f
            var rFloat = rShort / 32768f
            val samplePtsUs = if (batchStartPtsUs != Long.MIN_VALUE) {
                batchStartPtsUs + i.toLong() * 1_000_000L / fmt.sampleRate
            } else {
                Long.MIN_VALUE
            }

            // 单源叠加 1Hz 校准脉冲：同时进入本机输出和重采样推流，确保主/从机波形相位 100% 同源
            if (useCal) {
                val localGen = localCalibrationGen ?: LanCalibrationPulseGenerator(calBaseRate).also {
                    localCalibrationGen = it
                }
                val pulse = localGen.nextSample()
                if (pulse != 0f) {
                    lFloat = (lFloat + pulse).coerceIn(-1f, 1f)
                    rFloat = (rFloat + pulse).coerceIn(-1f, 1f)
                    val nl = (lFloat * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    localBuf.putShort(i * frameSizeBytes, nl)
                    if (channels == 2) {
                        val nr = (rFloat * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        localBuf.putShort(i * frameSizeBytes + 2, nr)
                    }
                }
            }

            tapResampler.pushStereo(lFloat, rFloat) { outL, outR ->
                if (frameSampleCursor == 0) {
                    currentFrameStartPtsUs = samplePtsUs
                }
                val sL = (outL.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val sR = (outR.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

                val off = frameSampleCursor * 4
                frameBytes[off] = (sL and 0xFF).toByte()
                frameBytes[off + 1] = ((sL ushr 8) and 0xFF).toByte()
                frameBytes[off + 2] = (sR and 0xFF).toByte()
                frameBytes[off + 3] = ((sR ushr 8) and 0xFF).toByte()
                frameSampleCursor++

                if (frameSampleCursor == LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME) {
                    val snapshotFrame = frameBytes.copyOf()
                    val framePtsUs = currentFrameStartPtsUs
                    frameSampleCursor = 0
                    currentFrameStartPtsUs = Long.MIN_VALUE
                    val playAtHostUs = computeHostSpeakerPlayAtUs(framePtsUs, extraDelayMs, cfg.syncBufferMs)
                    onEncodedFrame(snapshotFrame, LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME, playAtHostUs)
                }
            }
        }

        inputBuffer.position(startPos + byteCount)
        inputBuffer.order(inOrder)
        if (delayRing.isEmpty()) {
            out.put(localBytes)
        } else {
            val outBytes = ByteArray(byteCount)
            for (i in 0 until byteCount) {
                val emitByte = if (delayFill >= delayRing.size) {
                    val b = delayRing[delayRead]
                    delayRead++
                    if (delayRead == delayRing.size) delayRead = 0
                    delayFill--
                    b
                } else {
                    0
                }
                outBytes[i] = emitByte
                delayRing[delayWrite] = localBytes[i]
                delayWrite++
                if (delayWrite == delayRing.size) delayWrite = 0
                delayFill++
            }
            out.put(outBytes)
        }
        out.flip()
    }

    private fun computeHostSpeakerPlayAtUs(
        framePtsUs: Long,
        extraDelayMs: Int,
        syncBufferMs: Int,
    ): Long {
        val nowUs = clockUsProvider()
        val extraDelayUs = extraDelayMs * 1000L
        if (framePtsUs != Long.MIN_VALUE) {
            val anchor = smoothedAnchorUs
            val speed = playbackSpeed
            val candidate = when {
                anchor != Long.MIN_VALUE && abs(speed - 1.0f) < 0.001f ->
                    anchor + framePtsUs + extraDelayUs
                lastSinkPositionUs != Long.MIN_VALUE ->
                    lastSinkPositionClockUs + ((framePtsUs - lastSinkPositionUs) / speed).toLong() + extraDelayUs
                else -> Long.MIN_VALUE
            }
            if (candidate != Long.MIN_VALUE) {
                val leadUs = candidate - nowUs
                if (leadUs in 40_000L..1_500_000L) {
                    if (nowUs - lastHostLogUs >= 1_000_000L) {
                        lastHostLogUs = nowUs
                        Log.i(
                            "LanLink",
                            "HOST lead=${leadUs / 1000}ms anchorOk=${anchor != Long.MIN_VALUE} extraDelay=${extraDelayMs}ms",
                        )
                    }
                    return candidate
                }
            }
        }
        // Sink 尚未上报有效播放头前的兜底：估算 ExoPlayer 默认缓冲 (~250ms) + 差额延迟
        val fallbackMs = maxOf(syncBufferMs, LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS)
        if (nowUs - lastHostLogUs >= 1_000_000L) {
            lastHostLogUs = nowUs
            Log.i("LanLink", "HOST fallbackLead=${fallbackMs}ms framePtsOk=${framePtsUs != Long.MIN_VALUE}")
        }
        return nowUs + (fallbackMs * 1000L)
    }

    private fun computeExtraDelayMs(syncBufferMs: Int): Int =
        (syncBufferMs - LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS).coerceAtLeast(0)

    override fun onReset() {
        resampler = null
        localCalibrationGen = null
        frameSampleCursor = 0
        currentFrameStartPtsUs = Long.MIN_VALUE
        lastCalibrationEnabled = false
        onSinkDiscontinuity()
        resetDelayRing(0)
        lastActive = false
    }

    private fun resetDelayRing(delayMs: Int) {
        activeExtraDelayMs = delayMs
        val fmt = inputAudioFormat
        if (delayMs <= 0 || fmt.sampleRate <= 0 || fmt.channelCount !in 1..2) {
            delayRing = ByteArray(0)
            delayRead = 0
            delayWrite = 0
            delayFill = 0
            return
        }
        val bytesPerSampleFrame = fmt.channelCount * 2
        val targetFrames = (fmt.sampleRate.toLong() * delayMs / 1000L).toInt().coerceAtLeast(1)
        delayRing = ByteArray(targetFrames * bytesPerSampleFrame)
        delayRead = 0
        delayWrite = 0
        delayFill = 0
    }
}
