package cn.partialy.pm.audioeffect.migration

import cn.partialy.pm.audioeffect.AudioEffectPreset
import cn.partialy.pm.audioeffect.AudioEffectState
import cn.partialy.pm.audioeffect.model.*
import kotlin.math.roundToInt

object AudioEffectsMigrationV2 {
    fun fromLegacy(s: AudioEffectState): AudioEffectsStateV2 {
        val c = fromPreset(AudioEffectPreset.manualFrom(s)).copy(enabled = s.enabled)
        return DspConfigNormalizer.normalizeState(AudioEffectsStateV2(config = c,
            selectedPresetId = s.selectedPresetId, manualConfig = c.copy(enabled = false),
            customPresets = s.customPresets.map { DspPreset(it.id,it.name,fromPreset(it)) }))
    }

    fun fromPreset(p: AudioEffectPreset): DspConfig {
        val n = p.normalized()
        return DspConfigNormalizer.normalize(DspConfig(
            peq = PeqConfig(bands = PeqConfig.defaultBands().mapIndexed { i,b -> b.copy(gainDb = n.eqGains[i].toDouble()) }),
            tone = ToneConfig(bassBoost = n.bass * 10, vocalClarity = n.vocal * 10),
            spatial = SpatialConfig(width = ((n.stereoWidth - 100) * 12.5).roundToInt(),
                centerRetention = n.centerRetention, spatialDelayUs = n.spatialDelayUs,
                bassProtectHz = n.bassMonoProtectHz)))
    }

    fun builtIns(): List<DspPreset> = AudioEffectPreset.builtIns().map { DspPreset(it.id,it.name,fromPreset(it),true) } + DspMvpPresets.builtIns()

    fun project(s: AudioEffectsStateV2): AudioEffectState {
        val p = projectPreset(DspPreset(s.selectedPresetId,s.selectedPresetId,s.config))
        return AudioEffectState(s.config.enabled,p.id,p.eqGains,p.bass,p.vocal,p.stereoWidth,
            p.centerRetention,p.spatialDelayUs,p.bassMonoProtectHz,s.customPresets.map(::projectPreset))
    }

    fun projectPreset(p: DspPreset): AudioEffectPreset {
        val c = p.config
        return AudioEffectPreset(p.id,p.name,c.peq.bands.map { it.gainDb.roundToInt() },
            (c.tone.bassBoost / 10.0).roundToInt(),(c.tone.vocalClarity / 10.0).roundToInt(),
            (100 + c.spatial.width * .08).roundToInt(),c.spatial.centerRetention,
            c.spatial.spatialDelayUs,c.spatial.bassProtectHz,p.builtIn).normalized()
    }
}
