package cn.partialy.pm.audioeffect

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.audioanalysis.capture.PcmFormat
import cn.partialy.pm.lanlink.audio.LanHostTapAudioProcessor
import java.nio.ByteBuffer

/**
 * 不对 PCM 进行额外 downmix。Media3 的 discontinuity 分支会 drain 后 flush
 * AudioProcessingPipeline，再接收下一段 PCM；历史在 Processor.onFlush 清除。
 */
@UnstableApi
class DspAudioSink(
    sink: AudioSink,
    private val analysis: AudioAnalysisManager,
    private val lanTap: LanHostTapAudioProcessor? = null,
) : ForwardingAudioSink(sink) {
    private val tap = analysis.newTap()

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        super.configure(audioSinkConfig)
        val format = audioSinkConfig.format
        runCatching { tap.configure(PcmFormat(format.sampleRate, format.channelCount, format.pcmEncoding)) }
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        runCatching { tap.before(buffer, presentationTimeUs) }.onFailure { tap.abort() }
        runCatching { lanTap?.onSinkHandleBufferBefore(buffer, presentationTimeUs, playbackParameters.speed) }
        val consumed = try {
            super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        } catch (error: Throwable) {
            tap.abort()
            throw error
        }
        runCatching { tap.after(buffer, consumed) }.onFailure { tap.abort() }
        return consumed
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
        super.getCurrentPositionUs(sourceEnded).also { pos ->
            tap.updatePosition(pos)
            if (pos != AudioSink.CURRENT_POSITION_NOT_SET && pos >= 0L) {
                lanTap?.onSinkPosition(pos, playbackParameters.speed)
            }
        }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        tap.offset(outputStreamOffsetUs)
    }

    override fun handleDiscontinuity() {
        super.handleDiscontinuity()
        tap.discontinuity()
        lanTap?.onSinkDiscontinuity()
    }

    override fun flush() {
        super.flush()
        tap.discontinuity()
        lanTap?.onSinkDiscontinuity()
    }

    override fun reset() {
        super.reset()
        tap.discontinuity()
        lanTap?.onSinkDiscontinuity()
    }

    override fun release() {
        try { super.release() } finally { analysis.detach(tap) }
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getFormatSupport(format: Format): Int =
        if(format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport = AudioOffloadSupport.DEFAULT_UNSUPPORTED
    override fun setOffloadMode(offloadMode: Int) = super.setOffloadMode(AudioSink.OFFLOAD_MODE_DISABLED)
}
