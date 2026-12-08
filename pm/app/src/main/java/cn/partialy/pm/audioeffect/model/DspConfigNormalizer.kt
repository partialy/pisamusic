package cn.partialy.pm.audioeffect.model

import java.util.Collections
import kotlin.math.abs

object DspConfigNormalizer {
    private fun Double.safe(default: Double, min: Double, max: Double) =
        if (isFinite()) coerceIn(min, max) else default
    private fun Int.strength() = coerceIn(0, 1000)
    private fun nearest(value: Int, values: List<Int>) = values.minBy { abs(it.toLong() - value.toLong()) }
    private fun <T> freeze(values: List<T>): List<T> = Collections.unmodifiableList(ArrayList(values))

    fun normalizePeq(p: PeqConfig): PeqConfig {
        val bands = PeqConfig.defaultBands().mapIndexed { i, default ->
            val b = p.bands.getOrNull(i) ?: default
            b.copy(frequencyHz = b.frequencyHz.safe(default.frequencyHz,
                (default.frequencyHz * .55).coerceAtLeast(20.0), (default.frequencyHz * 1.8).coerceAtMost(20000.0)),
                gainDb = b.gainDb.safe(0.0,-12.0,12.0), q = b.q.safe(1.2,.3,8.0))
        }
        return p.copy(bands = freeze(bands), hpfHz = p.hpfHz.safe(20.0,20.0,120.0),
            lpfHz = p.lpfHz.safe(20000.0,8000.0,20000.0))
    }

    fun normalize(c: DspConfig): DspConfig {
        require(c.schemaVersion == 2) { "Unsupported DSP schema" }
        val t = c.tone; val s = c.spatial; val r = c.reverb; val o = c.output
        return c.copy(peq = normalizePeq(c.peq), tone = t.copy(
            bassBoost = t.bassBoost.strength(), bassPunch = t.bassPunch.strength(),
            transientAttack = t.transientAttack.strength(), bassFrequencyHz = nearest(t.bassFrequencyHz,listOf(40,55,60,75,95,110)),
            vocalClarity = t.vocalClarity.strength(), deEsser = t.deEsser.strength(),
            trebleAir = t.trebleAir.strength(), analogWarmth = t.analogWarmth.strength()),
            spatial = s.copy(width = s.width.strength(), centerRetention = s.centerRetention.coerceIn(70,100),
                spatialDelayUs = s.spatialDelayUs.coerceIn(0,1200), bassProtectHz = nearest(s.bassProtectHz,listOf(0,120,180,250)),
                depth = s.depth.strength(), crossfeed = s.crossfeed.strength(), rotation = s.rotation.coerceIn(0,100)),
            reverb = r.copy(wet = r.wet.strength(), preDelayMs = r.preDelayMs.coerceIn(0,80), damping = r.damping.coerceIn(50,900)),
            output = o.copy(preampDb = o.preampDb.safe(0.0,-12.0,12.0),
                loudnessGainDb = o.loudnessGainDb.safe(0.0,0.0,15.0), balance = o.balance.safe(0.0,-1.0,1.0)))
    }

    fun normalizeState(s: AudioEffectsStateV2): AudioEffectsStateV2 {
        val presets = s.customPresets.filter { it.id.startsWith("custom_") }.distinctBy { it.id }
            .map { it.copy(config = normalize(it.config).copy(enabled = false), builtIn = false) }
        val valid = setOf("default","3d_beauty","bass_boost","vocal_boost","pop","rock","manual") + DspMvpPresets.ids + presets.map { it.id }
        val slots = s.peqSlots.mapValues { (_,v) -> v.copy(peq = normalizePeq(v.peq), preampDb = v.preampDb.safe(0.0,-12.0,12.0)) }
        return s.copy(config = normalize(s.config), manualConfig = normalize(s.manualConfig).copy(enabled = false),
            selectedPresetId = s.selectedPresetId.takeIf { it in valid } ?: "manual",
            customPresets = freeze(presets), peqSlots = Collections.unmodifiableMap(LinkedHashMap(slots)))
    }
}
