package cn.partialy.pm.audioeffect

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import cn.partialy.pm.audioeffect.dsp.PisaDspAudioProcessor

@UnstableApi
class AudioEffectsRenderersFactory(context: Context, private val manager: AudioEffectsManager) :
    DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val processor = PisaDspAudioProcessor(manager.configSource,manager.beginSink(),manager::report)
        return DspAudioSink(DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf<AudioProcessor>(processor))
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
            .build())
    }
}
