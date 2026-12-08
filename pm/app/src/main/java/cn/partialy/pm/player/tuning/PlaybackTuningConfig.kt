package cn.partialy.pm.player.tuning

import kotlin.math.pow

data class PlaybackTuningConfig(
    val enabled: Boolean = false,
    val speedStep: Int = 10,
    val pitchSemitones: Int = 0,
) {
    fun normalized() = copy(speedStep = speedStep.coerceIn(5, 15), pitchSemitones = pitchSemitones.coerceIn(-5, 5))

    fun target(roomActive: Boolean): TuningParameters =
        if (!enabled || roomActive) TuningParameters.NORMAL
        else TuningParameters(speedStep.coerceIn(5, 15) / 10f, 2.0.pow(pitchSemitones.coerceIn(-5, 5) / 12.0).toFloat())
}

data class TuningParameters(val speed: Float, val pitch: Float) {
    companion object { val NORMAL = TuningParameters(1f, 1f) }
}
