package cn.partialy.pm.audioanalysis.dsp

import kotlin.math.exp

internal class EnvelopeFollower(private val count: Int) {
    private val values = FloatArray(count)
    private var ready = false
    fun update(input: FloatArray, dt: Double): FloatArray {
        if (input.size != count) return input
        for (i in values.indices) {
            val target = input[i]
            val tau = if (target >= values[i]) 0.03 else 0.22
            val alpha = if (ready) (1 - exp(-dt.coerceIn(0.0, 0.2) / tau)).toFloat() else 1f
            values[i] += (target - values[i]) * alpha
        }
        ready = true
        return values.copyOf()
    }
}
