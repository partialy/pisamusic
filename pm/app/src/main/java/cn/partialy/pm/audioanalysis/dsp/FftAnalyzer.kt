package cn.partialy.pm.audioanalysis.dsp

import org.jtransforms.fft.FloatFFT_1D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sqrt

/** Stereo spectral power is aggregated before dB conversion, avoiding phase cancellation. */
internal class FftAnalyzer(
    private val sampleRate: Int,
    private val size: Int,
    private val bandCount: Int,
    private val waveformPoints: Int,
    private val mono: Boolean,
    maxFrequencyHz: Int = sampleRate / 2,
) {
    private val fft by lazy(LazyThreadSafetyMode.NONE) { FloatFFT_1D(size.toLong()) }
    private val hann = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / (size - 1))).toFloat() }
    private val windowSum = hann.sum()
    private val left = FloatArray(size)
    private val right = FloatArray(size)
    private val previousLog = FloatArray(size / 2 + 1)
    private var hasPrevious = false
    private val bands = FloatArray(bandCount)
    private val six = FloatArray(6)
    private val edges = doubleArrayOf(20.0, 60.0, 250.0, 500.0, 2000.0, 4000.0, Double.POSITIVE_INFINITY)
    private val minFrequency = 20.0
    private val maxFrequency = minOf(sampleRate / 2.0, maxFrequencyHz.toDouble())

    init { require(size >= 2 && size % 2 == 0 && bandCount > 0 && waveformPoints in 1..size) }

    internal data class Features(
        val rms: Float, val peak: Float, val spectrum: FloatArray,
        val energy: FloatArray, val waveform: FloatArray, val flux: Double, val fftTimeUs: Long,
    )

    fun analyze(l: FloatArray, r: FloatArray, spectrum: Boolean = true, waveform: Boolean = true): Features {
        require(l.size == size && r.size == size)
        var squares = 0.0
        var peak = 0f
        var correlation = 0.0
        for (i in 0 until size) {
            val a = l[i]
            val b = r[i]
            squares += (a * a + b * b) * 0.5
            peak = maxOf(peak, kotlin.math.abs(a), kotlin.math.abs(b))
            correlation += a * b
            if (spectrum) {
                left[i] = a * hann[i]
                if (!mono) right[i] = b * hann[i]
            }
        }
        var flux = 0.0
        var fftTimeUs = 0L
        if (spectrum) {
            val fftStart = System.nanoTime()
            fft.realForward(left)
            if (!mono) fft.realForward(right)
            fftTimeUs = (System.nanoTime() - fftStart) / 1000L
            bands.fill(0f)
            six.fill(0f)
            for (k in 0..size / 2) {
                val a = binPower(left, k)
                val b = if (mono) a else binPower(right, k)
                val rawPower = (a + b) * 0.5f
                val scale = if (k == 0 || k == size / 2) 1f else 2f
                val normalized = rawPower * scale * scale / (windowSum * windowSum)
                val hz = k.toDouble() * sampleRate / size
                if (k > 0 && k < size / 2) {
                    val log = ln(1.0 + 100.0 * sqrt(rawPower.toDouble()) * 1024.0 / size).toFloat()
                    if (hasPrevious) flux += maxOf(0f, log - previousLog[k]).toDouble()
                    previousLog[k] = log
                }
                if (hz < minFrequency || hz > maxFrequency) continue
                val band = (ln(hz / minFrequency) / ln(maxFrequency / minFrequency) * bandCount)
                    .toInt().coerceIn(0, bandCount - 1)
                bands[band] = maxOf(bands[band], normalized)
                for (j in six.indices) {
                    if (hz >= edges[j] && hz < edges[j+1]) {
                        six[j] += normalized
                        break
                    }
                }
            }
            hasPrevious = true
        } else {
            hasPrevious = false
        }
        val visibleSpectrum = if (!spectrum) FloatArray(0) else FloatArray(bands.size) { dbNormalize(bands[it]) }
        val visibleEnergy = if (!spectrum) FloatArray(0) else FloatArray(6) { dbNormalize(six[it]) }
        val wave = if (!waveform) FloatArray(0) else FloatArray(waveformPoints) { j ->
            val start = j * size / waveformPoints
            val end = (j + 1) * size / waveformPoints
            var best = 0f
            for (i in start until end) {
                val v = if (correlation < 0.0) l[i] else (l[i] + r[i]) * 0.5f
                if (kotlin.math.abs(v) > kotlin.math.abs(best)) best = v
            }
            best.coerceIn(-1f, 1f)
        }
        return Features(sqrt(squares / size).toFloat().coerceIn(0f, 1f), peak.coerceIn(0f, 1f),
            visibleSpectrum, visibleEnergy, wave, flux, fftTimeUs)
    }

    private fun binPower(data: FloatArray, k: Int): Float = when (k) {
        0 -> data[0] * data[0]
        size / 2 -> data[1] * data[1]
        else -> data[k * 2] * data[k * 2] + data[k * 2 + 1] * data[k * 2 + 1]
    }
    private fun dbNormalize(value: Float): Float =
        ((10f * log10(value.coerceAtLeast(1e-12f)) + 70f) / 70f).coerceIn(0f, 1f)
}
