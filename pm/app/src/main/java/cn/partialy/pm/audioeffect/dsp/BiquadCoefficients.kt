package cn.partialy.pm.audioeffect.dsp

import kotlin.math.*

data class BiquadCoefficients(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    // Jury stability criterion for the real second-order denominator.
    fun isStable(): Boolean = b0.isFinite() && b1.isFinite() && b2.isFinite() &&
        a1.isFinite() && a2.isFinite() && abs(a2) < 1.0 &&
        1.0 + a1 + a2 > 0.0 && 1.0 - a1 + a2 > 0.0

    fun magnitudeSquared(frequencyHz: Double, sampleRate: Int): Double {
        val w = 2 * PI * frequencyHz / sampleRate
        val c = cos(w); val s = sin(w); val c2 = cos(2*w); val s2 = sin(2*w)
        val nr = b0 + b1*c + b2*c2; val ni = b1*s + b2*s2
        val dr = 1 + a1*c + a2*c2; val di = a1*s + a2*s2
        return (nr*nr + ni*ni) / (dr*dr + di*di).coerceAtLeast(1e-30)
    }

    companion object {
        val IDENTITY = BiquadCoefficients(1.0,0.0,0.0,0.0,0.0)
        fun normalized(b0: Double,b1: Double,b2: Double,a0: Double,a1: Double,a2: Double): BiquadCoefficients {
            if (!a0.isFinite() || a0 == 0.0) return IDENTITY
            val c = BiquadCoefficients(b0/a0,b1/a0,b2/a0,a1/a0,a2/a0)
            return if (c.isStable()) c else IDENTITY
        }
    }
}
