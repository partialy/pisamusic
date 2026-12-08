package cn.partialy.pm.audioanalysis.reactive

import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame
import org.junit.Assert.*
import org.junit.Test

class AudioReactiveConfigTest {
    @Test fun validatesWireKeysAndBounds() {
        val binding=AudioReactiveBinding(AudioReactiveSource.BASS,AudioReactiveTarget.COVER_SCALE,min=1f,max=1.08f)
        assertTrue(binding.isValid())
        assertFalse(binding.copy(max=5f).isValid())
        assertFalse(binding.copy(min=Float.NaN).isValid())
        assertFalse(binding.copy(mode=AudioReactiveMode.TRIGGER).isValid())
        assertNull(AudioReactiveSource.fromKey("eval"))
        assertNull(AudioReactiveTarget.fromKey("script.run"))
        assertTrue(AudioReactiveConfig(enabled=true,bindings=listOf(binding)).isValid())
        assertEquals(setOf(AudioReactiveSource.BASS),AudioReactiveConfig(enabled=true,bindings=listOf(binding)).sources())
        assertTrue(AudioReactiveConfig(enabled=false,bindings=listOf(binding)).sources().isEmpty())
    }

    @Test fun unavailableFrameNeverProducesFakeReactiveSignal() {
        for(source in AudioReactiveSource.entries) assertNull(source.scalar(AudioAnalysisFrame.EMPTY))
        assertFalse(AudioReactiveBinding(AudioReactiveSource.BPM,AudioReactiveTarget.PARTICLES_BURST).isValid())
        assertTrue(AudioReactiveBinding(AudioReactiveSource.BEAT,AudioReactiveTarget.PARTICLES_BURST).isValid())
    }
}
