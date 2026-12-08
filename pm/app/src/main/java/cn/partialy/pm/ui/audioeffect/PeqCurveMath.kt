package cn.partialy.pm.ui.audioeffect

import cn.partialy.pm.audioeffect.dsp.BiquadCoefficients
import cn.partialy.pm.audioeffect.dsp.DspCoefficientFactory
import cn.partialy.pm.audioeffect.dsp.FrequencyResponse
import cn.partialy.pm.audioeffect.model.DspConfig
import cn.partialy.pm.audioeffect.model.FilterType
import cn.partialy.pm.audioeffect.model.PeqBand
import cn.partialy.pm.audioeffect.model.PeqConfig
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * DSP V2 频响曲线纯数学引擎：
 * - 直接复用 [DspCoefficientFactory] 与 [FrequencyResponse] 计算真实复频响，保证可视化与听感 100% 同源；
 * - 提供 20Hz–20kHz 对数坐标映射、±14dB 纵轴映射、频段频率边界（对齐 DspConfigNormalizer）与 160 点曲线采样。
 */
object PeqCurveMath {

    const val SAMPLE_RATE = 48_000
    const val MIN_HZ = 20.0
    const val MAX_HZ = 20_000.0
    const val DEFAULT_MAX_DB = 14.0
    const val GAIN_MIN_DB = -12.0
    const val GAIN_MAX_DB = 12.0
    const val DEFAULT_SAMPLES = 160

    private val LOG_MIN = log10(MIN_HZ)
    private val LOG_MAX = log10(MAX_HZ)
    private val LOG_SPAN = LOG_MAX - LOG_MIN
    private val DEFAULT_BAND_FREQS: List<Double> = PeqConfig.defaultBands().map { it.frequencyHz }

    data class CurveSample(
        val normalizedXs: FloatArray,
        val gainDbs: DoubleArray,
        val peakDb: Double,
    )

    fun hzToNormalized(hz: Double): Float {
        val clamped = hz.coerceIn(MIN_HZ, MAX_HZ)
        return ((log10(clamped) - LOG_MIN) / LOG_SPAN).toFloat().coerceIn(0f, 1f)
    }

    fun normalizedToHz(t: Float): Double {
        val clamped = t.coerceIn(0f, 1f).toDouble()
        return 10.0.pow(LOG_MIN + clamped * LOG_SPAN)
    }

    /** 0f 对应顶部 +maxDb，0.5f 对应 0 dB，1f 对应底部 -maxDb。 */
    fun dbToNormalizedY(db: Double, maxDb: Double = DEFAULT_MAX_DB): Float {
        if (maxDb <= 0.0) return 0.5f
        val clamped = db.coerceIn(-maxDb, maxDb)
        return ((maxDb - clamped) / (2.0 * maxDb)).toFloat().coerceIn(0f, 1f)
    }

    fun normalizedYToDb(t: Float, maxDb: Double = DEFAULT_MAX_DB): Double {
        val clamped = t.coerceIn(0f, 1f).toDouble()
        return maxDb - clamped * 2.0 * maxDb
    }

    /** 对齐 DspConfigNormalizer.normalizePeq 的单频段合法频率范围。 */
    fun bandFrequencyBounds(bandIndex: Int): ClosedFloatingPointRange<Double> {
        val base = DEFAULT_BAND_FREQS.getOrElse(bandIndex) { 1000.0 }
        val lo = (base * 0.55).coerceAtLeast(MIN_HZ)
        val hi = (base * 1.8).coerceAtMost(MAX_HZ)
        return lo..hi
    }

    fun snapGainDb(db: Double, step: Double = 0.1): Double {
        val clamped = db.coerceIn(GAIN_MIN_DB, GAIN_MAX_DB)
        val snapped = if (step > 0.0) {
            (clamped / step).roundToInt() * step
        } else {
            clamped
        }
        return if (abs(snapped) < 0.04) 0.0 else snapped.coerceIn(GAIN_MIN_DB, GAIN_MAX_DB)
    }

    /**
     * 组装用于频响曲线展示的 Biquad 系数链。
     * @param includeTone 为 true 时叠加低音、人声、空气感与暖度的听感预览滤波器（音效首页与基础调音使用）；
     *                    为 false 时仅渲染纯 PEQ（PEQ 专业调音页使用）。
     */
    fun buildCoefficients(
        config: DspConfig,
        includeTone: Boolean = true,
        sampleRate: Int = SAMPLE_RATE,
    ): List<BiquadCoefficients> {
        val peqList = DspCoefficientFactory.peq(config.peq, sampleRate)
        if (!includeTone) return peqList
        val tone = config.tone
        return buildList(peqList.size + 5) {
            addAll(peqList)
            if (tone.bassBoost > 0) {
                add(
                    DspCoefficientFactory.band(
                        PeqBand(
                            frequencyHz = tone.bassFrequencyHz.toDouble().coerceIn(40.0, 110.0),
                            gainDb = (tone.bassBoost / 1000.0) * 5.0,
                            q = 0.85,
                            enabled = true,
                            filterType = FilterType.LOW_SHELF,
                        ),
                        sampleRate,
                    ),
                )
            }
            if (tone.vocalClarity > 0) {
                add(
                    DspCoefficientFactory.band(
                        PeqBand(
                            frequencyHz = 2400.0,
                            gainDb = (tone.vocalClarity / 1000.0) * 4.2,
                            q = 1.1,
                            enabled = true,
                            filterType = FilterType.PEAK,
                        ),
                        sampleRate,
                    ),
                )
            }
            if (tone.trebleAir > 0) {
                add(
                    DspCoefficientFactory.band(
                        PeqBand(
                            frequencyHz = 10500.0,
                            gainDb = (tone.trebleAir / 1000.0) * 4.5,
                            q = 0.8,
                            enabled = true,
                            filterType = FilterType.HIGH_SHELF,
                        ),
                        sampleRate,
                    ),
                )
            }
            if (tone.analogWarmth > 0) {
                val ratio = tone.analogWarmth / 1000.0
                add(
                    DspCoefficientFactory.band(
                        PeqBand(
                            frequencyHz = 180.0,
                            gainDb = ratio * 2.4,
                            q = 0.75,
                            enabled = true,
                            filterType = FilterType.LOW_SHELF,
                        ),
                        sampleRate,
                    ),
                )
                add(
                    DspCoefficientFactory.band(
                        PeqBand(
                            frequencyHz = 9000.0,
                            gainDb = -ratio * 2.0,
                            q = 0.75,
                            enabled = true,
                            filterType = FilterType.HIGH_SHELF,
                        ),
                        sampleRate,
                    ),
                )
            }
        }.filter { it != BiquadCoefficients.IDENTITY }
    }

    fun sampleCurve(
        coefficients: List<BiquadCoefficients>,
        sampleCount: Int = DEFAULT_SAMPLES,
        sampleRate: Int = SAMPLE_RATE,
    ): CurveSample {
        val count = sampleCount.coerceAtLeast(16)
        val xs = FloatArray(count + 1)
        val dbs = DoubleArray(count + 1)
        if (coefficients.isEmpty()) {
            for (i in 0..count) {
                xs[i] = i.toFloat() / count
                dbs[i] = 0.0
            }
            return CurveSample(xs, dbs, 0.0)
        }
        var peak = Double.NEGATIVE_INFINITY
        for (i in 0..count) {
            val t = i.toFloat() / count
            xs[i] = t
            val hz = normalizedToHz(t)
            val db = FrequencyResponse.gainDb(coefficients, hz, sampleRate)
            dbs[i] = db
            peak = max(peak, db)
        }
        return CurveSample(xs, dbs, if (peak.isFinite()) peak else 0.0)
    }

    fun sampleSingleBand(
        band: PeqBand,
        sampleCount: Int = DEFAULT_SAMPLES,
        sampleRate: Int = SAMPLE_RATE,
    ): DoubleArray {
        val count = sampleCount.coerceAtLeast(16)
        val dbs = DoubleArray(count + 1)
        if (!band.enabled) return dbs
        val coeff = DspCoefficientFactory.band(band, sampleRate)
        if (coeff == BiquadCoefficients.IDENTITY) return dbs
        val list = listOf(coeff)
        for (i in 0..count) {
            val hz = normalizedToHz(i.toFloat() / count)
            dbs[i] = FrequencyResponse.gainDb(list, hz, sampleRate)
        }
        return dbs
    }

    fun formatHzShort(hz: Double): String = when {
        hz >= 1000.0 -> "${(hz / 1000.0).roundToInt()}k"
        else -> "${hz.roundToInt()}"
    }

    fun formatDb(db: Double, decimals: Int = 1): String {
        val safe = if (abs(db) < 0.04) 0.0 else db
        return if (decimals <= 0) {
            val v = safe.roundToInt()
            if (v == 0) "0 dB" else if (v > 0) "+$v dB" else "$v dB"
        } else {
            val fmt = "%.${decimals}f"
            val formatted = String.format(Locale.US, fmt, abs(safe))
            when {
                safe > 0.0 -> "+$formatted dB"
                safe < 0.0 -> "-$formatted dB"
                else -> "$formatted dB"
            }
        }
    }
}
