package cn.partialy.pm.audioanalysis.reactive

import cn.partialy.pm.audioanalysis.model.AudioAnalysisCapability
import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame

/** Stable wire keys for future declarative theme bindings; never execute theme code. */
enum class AudioReactiveSource(val key: String, val capability: AudioAnalysisCapability) {
    RMS("rms",AudioAnalysisCapability.ENERGY),
    PEAK("peak",AudioAnalysisCapability.ENERGY),
    BASS("bass",AudioAnalysisCapability.ENERGY),
    MID("mid",AudioAnalysisCapability.ENERGY),
    TREBLE("treble",AudioAnalysisCapability.ENERGY),
    ONSET("onset",AudioAnalysisCapability.ONSET),
    BEAT("beat",AudioAnalysisCapability.BEAT),
    BEAT_PHASE("beatPhase",AudioAnalysisCapability.BEAT),
    BPM("bpm",AudioAnalysisCapability.TEMPO),
    SPECTRUM("spectrum",AudioAnalysisCapability.SPECTRUM);

    /** Null means unavailable. BPM is in beats/minute; SPECTRUM is accessed via frame.spectrumAt. */
    fun scalar(frame: AudioAnalysisFrame): Float? {
        if (!frame.hasCapability(capability)) return null
        return when(this) {
            RMS -> frame.rms
            PEAK -> frame.peak
            BASS -> frame.bass
            MID -> frame.mid
            TREBLE -> frame.treble
            ONSET -> frame.onsetStrength
            BEAT -> frame.beatStrength
            BEAT_PHASE -> frame.beatPhase
            BPM -> frame.bpm
            SPECTRUM -> null
        }
    }
    companion object { fun fromKey(key: String) = entries.firstOrNull { it.key == key } }
}
