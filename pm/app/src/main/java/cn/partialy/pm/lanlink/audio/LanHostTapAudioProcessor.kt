package cn.partialy.pm.lanlink.audio

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * 主设备侧旁路采集与本地等长对齐延迟处理器（挂载于 PisaDspAudioProcessor 之后）：
 * - 非 HOST 模式：零重采样、原样直通本地播放；
 * - HOST 模式：
 *   1. 将输入 PCM（1..2ch, 任意采样率）旁路重采样为 48kHz / 2ch / S16LE，每 20ms（960 采样点/声道）切帧；
 *   2. 可选叠加 1Hz 1kHz/15ms 节拍校准音，同时打标 `playAtHostUs = hostNowUs + syncBufferMs * 1000L` 推送到子设备；
 *   3. 对主设备本地输出串接等长 `syncBufferMs` 环形延迟（保持原采样率与声道数，不损本地音质），实现主/子设备同拍齐播。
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
    private val calibrationGen = LanCalibrationPulseGenerator(LanLinkProtocol.AUDIO_SAMPLE_RATE)
    private var localCalibrationGen: LanCalibrationPulseGenerator? = null
    private val frameBytes = ByteArray(LanLinkProtocol.AUDIO_PCM_BYTES_PER_FRAME)
    private var frameSampleCursor = 0

    // 本地等长对齐延迟环（原始采样率与声道数，按字节存储，每采样点 2 * channels 字节）
    private var delayRing = ByteArray(0)
    private var delayRead = 0
    private var delayWrite = 0
    private var delayFill = 0
    private var activeDelayMs = 0
    private var lastActive = false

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
        calibrationGen.reset()
        localCalibrationGen?.reset()
        resetDelayRing(hostStateProvider().syncBufferMs)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val cfg = hostStateProvider()
        val fmt = inputAudioFormat
        val channels = fmt.channelCount
        val frameSizeBytes = channels * 2
        val byteCount = inputBuffer.remaining()

        if (!cfg.active || fmt.sampleRate <= 0 || byteCount % frameSizeBytes != 0) {
            if (lastActive) {
                lastActive = false
                frameSampleCursor = 0
                resampler?.reset()
                resetDelayRing(0)
            }
            val out = replaceOutputBuffer(byteCount)
            out.put(inputBuffer)
            out.flip()
            return
        }

        if (!lastActive || activeDelayMs != cfg.syncBufferMs) {
            lastActive = true
            frameSampleCursor = 0
            resampler?.reset()
            calibrationGen.reset()
            resetDelayRing(cfg.syncBufferMs)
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

        // 1. 若开启校准脉冲，在本地副本中叠加脉冲以便主端自己也同步响起滴答声
        val localBytes = ByteArray(byteCount)
        inputBuffer.get(localBytes)
        inputBuffer.position(startPos)

        val localBuf = ByteBuffer.wrap(localBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleFrames) {
            val lShort = localBuf.getShort(i * frameSizeBytes)
            val rShort = if (channels == 2) localBuf.getShort(i * frameSizeBytes + 2) else lShort
            val lFloat = lShort / 32768f
            val rFloat = rShort / 32768f

            tapResampler.pushStereo(lFloat, rFloat) { outL, outR ->
                val pulse = if (useCal) calibrationGen.nextSample() else 0f
                val mixL = (outL + pulse).coerceIn(-1f, 1f)
                val mixR = (outR + pulse).coerceIn(-1f, 1f)
                val sL = (mixL * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val sR = (mixR * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

                val off = frameSampleCursor * 4
                frameBytes[off] = (sL and 0xFF).toByte()
                frameBytes[off + 1] = ((sL ushr 8) and 0xFF).toByte()
                frameBytes[off + 2] = (sR and 0xFF).toByte()
                frameBytes[off + 3] = ((sR ushr 8) and 0xFF).toByte()
                frameSampleCursor++

                if (frameSampleCursor == LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME) {
                    val snapshotFrame = frameBytes.copyOf()
                    frameSampleCursor = 0
                    val playAtHostUs = clockUsProvider() + cfg.syncBufferMs * 1000L
                    onEncodedFrame(snapshotFrame, LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME, playAtHostUs)
                }
            }

            if (useCal) {
                val localGen = localCalibrationGen ?: LanCalibrationPulseGenerator(calBaseRate).also {
                    localCalibrationGen = it
                }
                val localPulse = localGen.nextSample()
                if (localPulse != 0f) {
                    val nl = ((lFloat + localPulse).coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    localBuf.putShort(i * frameSizeBytes, nl)
                    if (channels == 2) {
                        val nr = ((rFloat + localPulse).coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                        localBuf.putShort(i * frameSizeBytes + 2, nr)
                    }
                }
            }
        }

        // 2. 通过等长环形缓冲延迟主设备本地输出，对齐远端子设备出声点
        inputBuffer.position(startPos + byteCount)
        inputBuffer.order(inOrder)
        if (delayRing.isEmpty()) {
            out.put(localBytes)
        } else {
            val outBytes = ByteArray(byteCount)
            for (i in 0 until byteCount) {
                // 若缓冲未满，先输出静音填充等待，直至积满 syncBufferMs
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

    override fun onReset() {
        resampler = null
        frameSampleCursor = 0
        calibrationGen.reset()
        resetDelayRing(0)
        lastActive = false
    }

    private fun resetDelayRing(delayMs: Int) {
        activeDelayMs = delayMs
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
