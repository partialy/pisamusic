package cn.partialy.pm.player

import androidx.media3.common.PlaybackException
import cn.partialy.pm.audioeffect.AudioEffectState

object AudioRendererPolicy {
    @Suppress("UNUSED_PARAMETER")
    fun shouldUseAudioEffectsRenderer(state: AudioEffectState): Boolean = true

    fun isAudioRendererError(error: PlaybackException): Boolean {
        if(error.errorCode in setOf(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED)) return true
        return generateSequence<Throwable>(error) { it.cause }.take(12).any { cause ->
            hasAudioRendererHint(listOf(cause.javaClass.name) + cause.stackTrace.map { it.className })
        }
    }

    internal fun hasAudioRendererHint(hints: Iterable<String?>): Boolean = hints.any { hint ->
        hint?.let { it.contains("cn.partialy.pm.audioeffect.dsp.PisaDspAudioProcessor") ||
            it.contains("cn.partialy.pm.audioeffect.dsp.DspEngine") ||
            it.contains("androidx.media3.exoplayer.audio.AudioSink\$ConfigurationException") ||
            it.contains("androidx.media3.exoplayer.audio.AudioSink\$InitializationException") ||
            it.contains("androidx.media3.exoplayer.audio.AudioSink\$WriteException") } == true
    }
}
