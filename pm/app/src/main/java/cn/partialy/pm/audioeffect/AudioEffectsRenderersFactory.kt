package cn.partialy.pm.audioeffect

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import cn.partialy.pm.audioeffect.dsp.PisaDspAudioProcessor
import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.lanlink.LanLinkManager
import cn.partialy.pm.lanlink.audio.LanHostTapAudioProcessor

@UnstableApi
class AudioEffectsRenderersFactory(context: Context, private val manager: AudioEffectsManager,
    private val analysis: AudioAnalysisManager) :
    DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val processor = PisaDspAudioProcessor(manager.configSource,manager.beginSink(),manager::report)
        val lanTap = LanHostTapAudioProcessor(
            hostStateProvider = LanLinkManager::hostTapConfig,
            onEncodedFrame = LanLinkManager::onHostEncodedFrame,
        )
        return DspAudioSink(DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf<AudioProcessor>(processor, lanTap))
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(false)
            .build(), analysis, lanTap)
    }
}
