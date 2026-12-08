package cn.partialy.pm.player

import cn.partialy.pm.audioeffect.AudioEffectState
import org.junit.Assert.*
import org.junit.Test

class AudioRendererPolicyTest {
    @Test fun configurationNeverChangesRendererPolicy() {
        assertTrue(AudioRendererPolicy.shouldUseAudioEffectsRenderer(AudioEffectState()))
        assertTrue(AudioRendererPolicy.shouldUseAudioEffectsRenderer(AudioEffectState(enabled=true,bass=70)))
        assertTrue(AudioRendererPolicy.shouldUseAudioEffectsRenderer(AudioEffectState(enabled=true,stereoWidth=140)))
    }
    @Test fun onlyExplicitDspAndSinkCausesQualify() {
        assertTrue(AudioRendererPolicy.hasAudioRendererHint(listOf("cn.partialy.pm.audioeffect.dsp.PisaDspAudioProcessor")))
        assertTrue(AudioRendererPolicy.hasAudioRendererHint(listOf("androidx.media3.exoplayer.audio.AudioSink\$WriteException")))
        assertFalse(AudioRendererPolicy.hasAudioRendererHint(listOf("audio network request failed","AudioTrack info")))
    }
}
