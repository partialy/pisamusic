package cn.partialy.pm.audioeffect.model

import kotlinx.serialization.Serializable

@Serializable
enum class FilterType { PEAK, LOW_SHELF, HIGH_SHELF, NOTCH, BAND_PASS }
@Serializable
data class PeqBand(val frequencyHz: Double, val gainDb: Double = 0.0, val q: Double = 1.2,
    val enabled: Boolean = true, val filterType: FilterType = FilterType.PEAK)
@Serializable
data class PeqConfig(val bands: List<PeqBand> = defaultBands(),
    val hpfEnabled: Boolean = false, val hpfHz: Double = 20.0,
    val lpfEnabled: Boolean = false, val lpfHz: Double = 20000.0) {
    companion object {
        fun defaultBands() = listOf(31.25,62.5,125.0,250.0,500.0,1000.0,2000.0,4000.0,8000.0,16000.0).map { PeqBand(it) }
    }
}
@Serializable
data class ToneConfig(val bassBoost: Int = 0, val bassPunch: Int = 0, val transientAttack: Int = 0,
    val bassFrequencyHz: Int = 60, val vocalClarity: Int = 0, val deEsser: Int = 0,
    val trebleAir: Int = 0, val analogWarmth: Int = 0)
@Serializable
data class SpatialConfig(val width: Int = 0, val centerRetention: Int = 100, val spatialDelayUs: Int = 0,
    val bassProtectHz: Int = 0, val depth: Int = 0, val crossfeed: Int = 0, val rotation: Int = 0)
@Serializable
enum class ReverbMode { NONE, SMALL_ROOM, MEDIUM_ROOM, LARGE_ROOM, HALL, AUDITORIUM, PLATE }
@Serializable
data class ReverbConfig(val mode: ReverbMode = ReverbMode.NONE, val wet: Int = 0,
    val preDelayMs: Int = 0, val damping: Int = 350)
@Serializable
data class OutputConfig(val preampDb: Double = 0.0, val loudnessGainDb: Double = 0.0,
    val balance: Double = 0.0, val equalLoudnessEnabled: Boolean = false,
    val normalizationEnabled: Boolean = false, val antiClippingEnabled: Boolean = true)
@Serializable
data class DspConfig(val schemaVersion: Int = 2, val enabled: Boolean = false,
    val peq: PeqConfig = PeqConfig(), val tone: ToneConfig = ToneConfig(),
    val spatial: SpatialConfig = SpatialConfig(), val reverb: ReverbConfig = ReverbConfig(),
    val output: OutputConfig = OutputConfig())
@Serializable
data class DspPreset(val id: String, val name: String, val config: DspConfig, val builtIn: Boolean = false)
@Serializable
enum class PeqSlot { A, B, C }
@Serializable
data class PeqSlotValue(val peq: PeqConfig, val preampDb: Double)
@Serializable
data class AudioEffectsStateV2(val config: DspConfig = DspConfig(), val selectedPresetId: String = "default",
    val manualConfig: DspConfig = DspConfig(), val customPresets: List<DspPreset> = emptyList(),
    val peqSlots: Map<PeqSlot, PeqSlotValue> = emptyMap())
data class DspSnapshot(val revision: Long, val config: DspConfig, val abBypass: Boolean = false)
fun interface DspConfigSource { fun snapshot(): DspSnapshot }
