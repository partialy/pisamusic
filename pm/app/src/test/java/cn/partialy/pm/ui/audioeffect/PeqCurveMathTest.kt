package cn.partialy.pm.ui.audioeffect

import cn.partialy.pm.audioeffect.dsp.DspCoefficientFactory
import cn.partialy.pm.audioeffect.dsp.FrequencyResponse
import cn.partialy.pm.audioeffect.model.DspConfig
import cn.partialy.pm.audioeffect.model.DspConfigNormalizer
import cn.partialy.pm.audioeffect.model.FilterType
import cn.partialy.pm.audioeffect.model.PeqBand
import cn.partialy.pm.audioeffect.model.PeqConfig
import cn.partialy.pm.audioeffect.model.SpatialConfig
import cn.partialy.pm.audioeffect.model.ToneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PeqCurveMathTest {

    @Test
    fun logFrequencyRoundTripMatchesBoundariesAndMidpoints() {
        assertEquals(0f, PeqCurveMath.hzToNormalized(20.0), 1e-5f)
        assertEquals(1f, PeqCurveMath.hzToNormalized(20_000.0), 1e-5f)
        for (hz in listOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 4000.0, 16000.0)) {
            val t = PeqCurveMath.hzToNormalized(hz)
            val restored = PeqCurveMath.normalizedToHz(t)
            assertEquals(hz, restored, hz * 0.002)
        }
    }

    @Test
    fun dbVerticalMappingRoundTripsAndClamps() {
        assertEquals(0.5f, PeqCurveMath.dbToNormalizedY(0.0), 1e-5f)
        assertEquals(0f, PeqCurveMath.dbToNormalizedY(14.0), 1e-5f)
        assertEquals(1f, PeqCurveMath.dbToNormalizedY(-14.0), 1e-5f)
        assertEquals(6.0, PeqCurveMath.normalizedYToDb(PeqCurveMath.dbToNormalizedY(6.0)), 1e-3)
        assertEquals(-9.5, PeqCurveMath.normalizedYToDb(PeqCurveMath.dbToNormalizedY(-9.5)), 1e-3)
    }

    @Test
    fun bandFrequencyBoundsMatchDspConfigNormalizer() {
        val defaultBands = PeqConfig.defaultBands()
        defaultBands.forEachIndexed { idx, band ->
            val bounds = PeqCurveMath.bandFrequencyBounds(idx)
            val loNormalized = DspConfigNormalizer.normalizePeq(
                PeqConfig(bands = defaultBands.mapIndexed { i, b -> if (i == idx) b.copy(frequencyHz = 1.0) else b }),
            ).bands[idx].frequencyHz
            val hiNormalized = DspConfigNormalizer.normalizePeq(
                PeqConfig(bands = defaultBands.mapIndexed { i, b -> if (i == idx) b.copy(frequencyHz = 99999.0) else b }),
            ).bands[idx].frequencyHz
            assertEquals(loNormalized, bounds.start, 1e-6)
            assertEquals(hiNormalized, bounds.endInclusive, 1e-6)
            assertTrue(band.frequencyHz in bounds)
        }
    }

    @Test
    fun flatConfigSamplesToZeroDbAcrossSpectrum() {
        val coeffs = PeqCurveMath.buildCoefficients(DspConfig(), includeTone = true)
        assertTrue(coeffs.isEmpty())
        val sample = PeqCurveMath.sampleCurve(coeffs)
        assertEquals(PeqCurveMath.DEFAULT_SAMPLES + 1, sample.normalizedXs.size)
        assertEquals(0.0, sample.peakDb, 1e-6)
        assertTrue(sample.gainDbs.all { abs(it) < 1e-6 })
    }

    @Test
    fun peqCurvePeakAlignsWithFrequencyResponseEngine() {
        val bands = PeqConfig.defaultBands().mapIndexed { idx, band ->
            when (idx) {
                2 -> band.copy(gainDb = 4.5, q = 1.4, filterType = FilterType.PEAK)
                5 -> band.copy(gainDb = -3.0, q = 1.2, filterType = FilterType.PEAK)
                8 -> band.copy(gainDb = 6.0, q = 1.0, filterType = FilterType.HIGH_SHELF)
                else -> band
            }
        }
        val peq = PeqConfig(bands = bands, hpfEnabled = true, hpfHz = 40.0)
        val config = DspConfig(enabled = true, peq = peq)
        val coeffs = PeqCurveMath.buildCoefficients(config, includeTone = false)
        val sample = PeqCurveMath.sampleCurve(coeffs)
        val enginePeak = FrequencyResponse.peakDb(
            DspCoefficientFactory.peq(peq, PeqCurveMath.SAMPLE_RATE),
            PeqCurveMath.SAMPLE_RATE,
            bands.map { it.frequencyHz },
        )
        assertEquals(enginePeak, sample.peakDb, 0.25)
    }

    @Test
    fun toneOverlayAddsLowAndAirBoostToPreviewCurve() {
        val withTone = DspConfig(
            enabled = true,
            tone = ToneConfig(bassBoost = 500, vocalClarity = 400, trebleAir = 500),
        )
        val coeffs = PeqCurveMath.buildCoefficients(withTone, includeTone = true)
        val sample = PeqCurveMath.sampleCurve(coeffs)
        assertTrue(sample.peakDb > 2.0)
        // 低频端应明显抬升
        assertTrue(sample.gainDbs[2] > 1.0)
        // 无 tone 叠加时纯 PEQ 为平直
        assertTrue(PeqCurveMath.buildCoefficients(withTone, includeTone = false).isEmpty())
    }

    @Test
    fun singleBandSamplingReflectsEnabledState() {
        val active = PeqBand(frequencyHz = 1000.0, gainDb = 6.0, q = 1.5, enabled = true, filterType = FilterType.PEAK)
        val disabled = active.copy(enabled = false)
        val activeCurve = PeqCurveMath.sampleSingleBand(active)
        val disabledCurve = PeqCurveMath.sampleSingleBand(disabled)
        assertTrue(activeCurve.max() > 5.5)
        assertTrue(disabledCurve.all { it == 0.0 })
    }

    @Test
    fun spatialStageGeometryRespondsToWidthDepthRotationAndRetention() {
        val base = SpatialStageMath.computeGeometry(SpatialConfig(width = 0, depth = 0, centerRetention = 70, crossfeed = 0, rotation = 0))
        val wideDeep = SpatialStageMath.computeGeometry(SpatialConfig(width = 1000, depth = 1000, centerRetention = 100, crossfeed = 600, rotation = 80))

        assertTrue(wideDeep.halfAngleDeg > base.halfAngleDeg)
        assertTrue(wideDeep.stageRadiusRatio > base.stageRadiusRatio)
        assertTrue(wideDeep.centerAnchorRadiusDp > base.centerAnchorRadiusDp)
        assertEquals(0f, base.crossfeedAlpha, 1e-6f)
        assertTrue(wideDeep.crossfeedAlpha > 0.5f)
        assertEquals(0f, base.rotationDeg, 1e-6f)
        assertTrue(wideDeep.rotationDeg > 0f)
    }
}
