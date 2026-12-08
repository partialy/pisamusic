package cn.partialy.pm.audioeffect.dsp

import kotlin.math.abs

/** 单声道历史；每条处理路径/声道独立持有。 */
class BiquadFilter(var coefficients: BiquadCoefficients = BiquadCoefficients.IDENTITY) {
    private var z1 = 0.0
    private var z2 = 0.0
    fun process(input: Double): Double {
        val c = coefficients
        val y = c.b0 * input + z1
        z1 = c.b1 * input - c.a1 * y + z2
        z2 = c.b2 * input - c.a2 * y
        if (!y.isFinite() || !z1.isFinite() || !z2.isFinite()) { reset(); return 0.0 }
        if (abs(z1) < 1e-30) z1 = 0.0
        if (abs(z2) < 1e-30) z2 = 0.0
        return y
    }
    fun reset() { z1 = 0.0; z2 = 0.0 }
}
