package cn.partialy.pm.audioeffect.dsp

import kotlin.math.*

object FrequencyResponse {
    fun gainDb(coefficients: List<BiquadCoefficients>, hz: Double, rate: Int): Double =
        coefficients.sumOf { 10 * log10(it.magnitudeSquared(hz,rate).coerceAtLeast(1e-30)) }

    fun peakDb(coefficients: List<BiquadCoefficients>, rate: Int, centers: List<Double> = emptyList()): Double {
        require(rate > 0)
        val upper = rate * .475
        if (upper <= 20) return 0.0
        var peak = 0.0
        for (i in 0..511) {
            val hz = 20 * (upper/20).pow(i/511.0)
            peak = max(peak,gainDb(coefficients,hz,rate))
        }
        for (center in centers) for (i in -16..16) {
            val hz = center * 2.0.pow(i/192.0)
            if (hz in 20.0..upper) peak = max(peak,gainDb(coefficients,hz,rate))
        }
        return peak
    }
}
