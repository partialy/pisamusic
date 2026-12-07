package cn.partialy.pm.audioeffect

import cn.partialy.pm.audioeffect.dsp.*
import cn.partialy.pm.audioeffect.dsp.stage.*
import cn.partialy.pm.audioeffect.model.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.*
import kotlin.random.Random

class DspEngineTest {
    private fun run(engine: DspEngine, bytes: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(bytes.size)
        engine.process(ByteBuffer.wrap(bytes),out)
        assertEquals(bytes.size,out.position())
        return out.array()
    }
    @Test fun bypassRetainsAll16BitPatterns() {
        val b = ByteBuffer.allocate(65536*2)
        for(i in 0..65535) {b.put(i.toByte()); b.put((i shr 8).toByte())}
        val e = DspEngine(48000,1)
        val cfg = DspConfig(enabled=false,output=OutputConfig(preampDb=12.0,balance=1.0,normalizationEnabled=true))
        e.update(DspSnapshot(1,cfg))
        assertArrayEquals(b.array(),run(e,b.array()))
        e.update(DspSnapshot(2,cfg.copy(enabled=true)))
        run(e,ByteArray(4000))
        e.update(DspSnapshot(3,cfg.copy(enabled=true),true))
        run(e,ByteArray(4000))
        assertTrue(e.isBypassed)
        assertArrayEquals(b.array(),run(e,b.array()))
    }
    @Test fun resetClearsHistoryAndInstancesAreIndependent() {
        val cfg = DspConfig(enabled=true,spatial=SpatialConfig(width=1000,depth=1000,spatialDelayUs=1200),
            tone=ToneConfig(bassBoost=900))
        val a = DspEngine(192000,2); val b = DspEngine(192000,2)
        a.update(DspSnapshot(1,cfg)); b.update(DspSnapshot(1,cfg))
        a.reset(); b.reset()
        val impulse = ByteArray(4).apply {this[1]=100}
        run(a,impulse)
        assertArrayEquals(ByteArray(4096),run(b,ByteArray(4096)))
        a.reset()
        assertArrayEquals(ByteArray(4096),run(a,ByteArray(4096)))
    }
    @Test fun limiterLinksStereoAndPreventsOverflow() {
        val stage = OutputProtectionStage(48000,2,true)
        val frame = doubleArrayOf(4.0,-2.0)
        stage.process(frame)
        assertTrue(abs(frame[0])<=.996)
        assertEquals(-.5,frame[1]/frame[0],1e-12)
        val e = DspEngine(48000,2)
        val cfg = DspConfig(enabled=true,tone=ToneConfig(bassBoost=1000,trebleAir=1000),
            output=OutputConfig(preampDb=12.0,loudnessGainDb=15.0))
        e.update(DspSnapshot(1,cfg)); e.reset()
        val input = ByteArray(48000*4).also { Random(4).nextBytes(it) }
        val out = ByteBuffer.wrap(run(e,input))
        while(out.hasRemaining()) assertTrue(abs(PcmCodec.read(out,PcmCodec.Format.PCM16))<=.996+1.0/32768)
    }
    @Test fun neutralSpatialIsExactAndLowRateToneSafe() {
        val spatial = SpatialStage(48000,SpatialConfig())
        val frame = doubleArrayOf(.13,-.71)
        spatial.process(frame)
        assertArrayEquals(doubleArrayOf(.13,-.71),frame,0.0)
        val coefficients = ToneCoefficients.build(DspConfig(tone=ToneConfig(trebleAir=1000)),8000)
        assertTrue(coefficients.all { it.isStable() })
    }
}
