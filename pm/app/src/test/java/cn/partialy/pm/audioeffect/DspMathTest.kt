package cn.partialy.pm.audioeffect

import cn.partialy.pm.audioeffect.dsp.*
import cn.partialy.pm.audioeffect.model.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.*

class DspMathTest {
    @Test fun filterStabilityAndCenterGain() {
        for (rate in listOf(8000,16000,22050,32000,44100,48000,96000,192000)) {
            for (type in FilterType.entries) for (q in listOf(.3,1.2,8.0)) for (gain in listOf(-12.0,0.0,12.0)) {
                val c = DspCoefficientFactory.band(PeqBand(1000.0,gain,q,filterType=type),rate)
                assertTrue(c.isStable())
                val f = BiquadFilter(c)
                repeat(500) { assertTrue(f.process(if(it==0) 1.0 else 0.0).isFinite()) }
                if(type == FilterType.PEAK) assertEquals(gain,FrequencyResponse.gainDb(listOf(c),1000.0,rate),.001)
                if(type == FilterType.NOTCH) assertTrue(c.magnitudeSquared(1000.0,rate)<1e-12)
                if(type == FilterType.BAND_PASS) assertEquals(1.0,c.magnitudeSquared(1000.0,rate),1e-9)
            }
            assertEquals(BiquadCoefficients.IDENTITY,DspCoefficientFactory.band(PeqBand(rate*.49,6.0),rate))
        }
    }
    @Test fun pcmFullScaleAndFloatNonFinite() {
        for (format in PcmCodec.Format.entries) {
            val b = ByteBuffer.allocate(2*format.bytes)
            PcmCodec.write(b,format,-1.0); PcmCodec.write(b,format,1.0); b.flip()
            assertEquals(-1.0,PcmCodec.read(b,format),0.0)
            assertEquals(1.0,PcmCodec.read(b,format),1.0/32768)
        }
        val b = ByteBuffer.wrap(byteArrayOf(0,0,0xc0.toByte(),0x7f))
        assertEquals(0.0,PcmCodec.read(b,PcmCodec.Format.FLOAT32),0.0)
    }
    @Test fun delayWrapAndResetAt192k() {
        val line = DelayLine(192000,80.0)
        for(i in 0..20000) {
            line.push(i.toDouble())
            assertEquals(i.toDouble(),line.read(0.0),0.0)
            if(i>15360) assertEquals(i-15360.0,line.read(15360.0),0.0)
        }
        line.reset(); assertEquals(0.0,line.read(15360.0),0.0)
    }
    @Test fun smoothRampsAndRetarget() {
        val s = ParameterSmoother(0.0)
        s.setTarget(1.0,10)
        repeat(5){ s.next() }
        assertEquals(.5,s.current,1e-12)
        s.setTarget(-1.0,10); repeat(10){s.next()}
        assertEquals(-1.0,s.current,0.0)
    }
}
