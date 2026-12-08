package cn.partialy.pm.audioanalysis.rhythm.upstream

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Adapted from BeatSense TempoDetector (MIT), commit
 * 431e64f7c9ee8e37661be8dec00fec734f995003.
 * Copyright (c) 2026 The BeatSense contributors.
 * See assets/licenses/audio-analysis-BeatSense-MIT.txt.
 *
 * The upstream FFT and microphone feeder are replaced by the shared PM FFT
 * flux input. Frame rate is the actual analysis hop rate; the confidence gate
 * uses periodic contrast and signal activity instead of a fixed FFT magnitude.
 */
internal class BeatSenseTempoCore(
    private val framesPerSecond: Double,
    historySeconds: Double,
) {
    data class Estimate(
        val bpm: Double,
        val confidence: Double,
        val periodSec: Double,
        val lastBeatAgoSec: Double,
    )
    private val capacity = (framesPerSecond * historySeconds).toInt().coerceAtLeast(16)
    private val envelope = DoubleArray(capacity)
    private val raw = DoubleArray(capacity)
    private val prefix = DoubleArray(capacity + 1)
    private val d = DoubleArray(capacity)
    private val maxLag = (60.0 * framesPerSecond / MIN_BPM).toInt() + 1
    private val acf = DoubleArray(3 * maxLag + 4)
    private var write = 0
    private var count = 0

    fun push(flux: Double) {
        envelope[write] = if (flux.isFinite()) flux.coerceAtLeast(0.0) else 0.0
        write = (write + 1) % capacity
        count = min(count + 1, capacity)
    }

    fun estimate(): Estimate? {
        val n = count
        if (n < framesPerSecond * 4 || maxLag >= n / 2) return null
        val start = (write - n + capacity) % capacity
        prefix[0] = 0.0
        for (i in 0 until n) {
            raw[i] = envelope[(start + i) % capacity]
            prefix[i + 1] = prefix[i] + raw[i]
        }
        val half = (framesPerSecond * 0.2).toInt().coerceAtLeast(1)
        var active = 0
        var peak = 0.0
        for (t in 0 until n) {
            val a = max(0, t - half)
            val b = min(n, t + half + 1)
            d[t] = max(0.0, raw[t] - (prefix[b] - prefix[a]) / (b - a))
            peak = max(peak, d[t])
        }
        if (peak < 1e-5) return null
        for (t in 0 until n) if (d[t] >= peak * 0.15) active++
        if (active < 3) return null

        val minLag = (60.0 * framesPerSecond / MAX_BPM).toInt().coerceAtLeast(2)
        val acfLen = min(n - 1, 3 * maxLag + 2)
        for (lag in 0..acfLen) {
            var sum = 0.0
            for (t in 0 until n - lag) sum += d[t] * d[t + lag]
            acf[lag] = sum / (n - lag)
        }
        if (acf[0] < 1e-9) return null

        fun acfAt(x: Double): Double {
            val i = x.toInt()
            if (i < 0 || i + 1 > acfLen) return 0.0
            val f = x - i
            return acf[i] * (1 - f) + acf[i + 1] * f
        }
        fun score(lag: Double): Double {
            val bpm = 60.0 * framesPerSecond / lag
            val octaves = ln(bpm / 120.0) / ln(2.0)
            val prior = exp(-0.5 * octaves * octaves)
            return (acfAt(lag) + 0.5 * acfAt(2 * lag) + 0.25 * acfAt(3 * lag)) * prior
        }

        var bestLag = minLag
        var bestScore = -1.0
        for (lag in minLag..maxLag) {
            val s = score(lag.toDouble())
            if (s > bestScore) { bestScore = s; bestLag = lag }
        }
        // Select the shortest strong periodic peak when the winning peak is its multiple.
        // Quantization may make a double-period autocorrelation peak taller than the true beat.
        for (lag in minLag until bestLag) {
            if (acf[lag] < acf[lag - 1] || acf[lag] < acf[lag + 1]) continue
            val multiple = bestLag.toDouble() / lag
            if (kotlin.math.abs(multiple - kotlin.math.round(multiple)) > 0.10) continue
            if (acf[lag] >= acf[bestLag] * 0.70 && score(lag.toDouble()) >= bestScore * 0.65) {
                bestLag = lag
                break
            }
        }
        // Do not unconditionally fold into 80..160 BPM: PM supports fast and slow songs.
        // Parabolic interpolation of the harmonic score refines the integer-hop peak.
        val centre = bestLag.toDouble()
        val a = score(centre - 1.0)
        val b = score(centre)
        val c = score(centre + 1.0)
        val denominator = a - 2 * b + c
        val correction = if (denominator < -1e-12) (0.5 * (a - c) / denominator).coerceIn(-0.5, 0.5) else 0.0
        val lag = (centre + correction).coerceIn(60.0 * framesPerSecond / MAX_BPM, 60.0 * framesPerSecond / MIN_BPM)
        val mean = (minLag..maxLag).sumOf { acf[it] } / (maxLag - minLag + 1)
        val contrast = (max(acfAt(lag), acfAt(2 * lag)) - mean) / acf[0]
        val periodicity = (acfAt(lag) / acf[0]).coerceIn(0.0, 1.0)
        val confidence = (contrast * 1.6).coerceIn(0.0, 1.0) * periodicity
        if (confidence < 0.15) return null

        var bestPhase = 0.0
        var bestPhaseScore = -1.0
        val recent = min(n, (framesPerSecond * 6).toInt())
        var phase = 0.0
        while (phase < lag) {
            var sum = 0.0
            var pos = n - 1 - phase
            while (pos >= n - recent) {
                val i = pos.toInt().coerceIn(0, n - 1)
                val f = pos - i
                sum += d[i] * (1 - f) + d[min(i + 1, n - 1)] * f
                pos -= lag
            }
            if (sum > bestPhaseScore) { bestPhaseScore = sum; bestPhase = phase }
            phase += 0.25
        }
        return Estimate(60.0 * framesPerSecond / lag, confidence,
            lag / framesPerSecond, bestPhase / framesPerSecond)
    }

    companion object {
        private const val MIN_BPM = 50.0
        private const val MAX_BPM = 220.0
    }
}
