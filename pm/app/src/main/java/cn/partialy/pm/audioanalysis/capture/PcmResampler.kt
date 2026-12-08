package cn.partialy.pm.audioanalysis.capture

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Streaming windowed-sinc polyphase decimator. Output timestamps identify the
 * centre of the filter; lower input rates are never upsampled.
 */
internal class PcmResampler(private val inputRate: Int, requestedRate: Int) {
    val outputRate = minOf(inputRate, requestedRate)
    init { require(inputRate > 0 && outputRate > 0) }
    private val ratio = inputRate.toDouble() / outputRate
    val maxFrequencyHz: Int = if (ratio == 1.0) outputRate / 2 else (outputRate * 0.45).toInt()
    private val half = if (ratio == 1.0) 0 else ceil(16 * ratio).toInt().coerceIn(31, 255)
    private val taps = 2 * half + 1
    private val left = FloatArray(taps + 4)
    private val right = FloatArray(taps + 4)
    private val table = if (half == 0) emptyArray<FloatArray>() else Array(PHASES) { phase ->
        val fraction = phase.toDouble() / PHASES
        val cutoff = 0.45 / ratio
        val kernel = DoubleArray(taps) { i ->
            val x = i - half - fraction
            val window = 0.5 + 0.5 * cos(PI * (i - half) / (half + 1))
            (if (kotlin.math.abs(x) < 1e-9) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)) * window
        }
        val sum = kernel.sum()
        FloatArray(taps) { (kernel[it] / sum).toFloat() }
    }
    private var inputIndex = -1L
    private var nextNumerator = half.toLong() * outputRate

    fun push(l: Float, r: Float, emit: (Float, Float, Long) -> Unit) {
        val index = ++inputIndex
        if (half == 0) {
            emit(l, r, index * 1_000_000L / inputRate)
            return
        }
        left[(index % left.size).toInt()] = l
        right[(index % right.size).toInt()] = r
        val centre = nextNumerator / outputRate
        if (index < centre + half) return
        val phase = ((nextNumerator % outputRate) * PHASES / outputRate).toInt()
        val weights = table[phase]
        var outL = 0f
        var outR = 0f
        for (i in 0 until taps) {
            val slot = ((centre - half + i) % left.size).toInt()
            outL += left[slot] * weights[i]
            outR += right[slot] * weights[i]
        }
        // Split quotient and remainder to avoid overflow on very long streams.
        val timeUs = centre * 1_000_000L / inputRate +
            (nextNumerator % outputRate) * 1_000_000L / (outputRate.toLong() * inputRate)
        emit(outL.coerceIn(-1f, 1f), outR.coerceIn(-1f, 1f), timeUs)
        nextNumerator += inputRate
    }

    companion object { private const val PHASES = 64 }
}
