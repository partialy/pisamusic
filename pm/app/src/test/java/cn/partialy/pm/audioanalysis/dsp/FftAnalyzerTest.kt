package cn.partialy.pm.audioanalysis.dsp

import cn.partialy.pm.audioanalysis.capture.PcmResampler
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class FftAnalyzerTest {
    @Test fun antiPhaseStereoStillHasEnergy() {
        val size = 2048
        val rate = 24000
        val a = FloatArray(size) { sin(2 * PI * 100 * it / rate).toFloat() }
        val b = FloatArray(size) { -a[it] }
        val result = FftAnalyzer(rate,size,64,256,false).analyze(a,b)
        assertEquals(0.707f,result.rms,0.015f)
        assertTrue(result.energy[1] > result.energy[3])
        assertTrue(result.waveform.any { kotlin.math.abs(it) > 0.8f })
    }

    @Test fun silenceProducesZeroAndNoFlux() {
        val fft = FftAnalyzer(24000,2048,64,256,true)
        val a = FloatArray(2048)
        repeat(3) {
            val r = fft.analyze(a,a)
            assertEquals(0f,r.rms,0f)
            assertEquals(0.0,r.flux,0.0)
            assertTrue(r.spectrum.all { it == 0f })
        }
    }

    @Test fun decimationRejectsOutOfBandToneAndKeepsTime() {
        fun rms(hz: Int): Double {
            val resampler = PcmResampler(48000,16000)
            var total = 0.0
            var count = 0
            var last = -1L
            for (i in 0 until 48000) {
                val v = sin(2 * PI * hz * i / 48000).toFloat()
                resampler.push(v,v) { l,_,time ->
                    assertTrue(time > last)
                    last = time
                    total += l*l
                    count++
                }
            }
            assertTrue(count in 15800..16000)
            return sqrt(total/count)
        }
        assertTrue(rms(1000) > 0.65)
        assertTrue(rms(12000) < 0.05)
    }
}
