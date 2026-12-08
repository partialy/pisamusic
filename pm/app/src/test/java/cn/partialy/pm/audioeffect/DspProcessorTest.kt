package cn.partialy.pm.audioeffect

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import cn.partialy.pm.audioeffect.dsp.PisaDspAudioProcessor
import cn.partialy.pm.audioeffect.model.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

class DspProcessorTest {
    private fun process(p:PisaDspAudioProcessor,bytes:ByteArray):ByteArray {
        val input=ByteBuffer.wrap(bytes)
        p.queueInput(input)
        assertEquals(input.limit(),input.position())
        val output=p.output
        return ByteArray(output.remaining()).also{output.get(it)}
    }
    @Test fun constantActivePcmAndGaplessDrainFlush() {
        val snap=AtomicReference(DspSnapshot(1,DspConfig(enabled=true,
            spatial=SpatialConfig(width=1000,depth=1000,spatialDelayUs=1000),
            tone=ToneConfig(bassBoost=500))))
        val p=PisaDspAudioProcessor(DspConfigSource{snap.get()},1){}
        val format=AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_16BIT)
        assertEquals(format,p.configure(format))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(p.isActive)
        val impulse=byteArrayOf(0,110,0,0)
        assertEquals(4,process(p,impulse).size)
        p.queueEndOfStream()
        assertTrue(p.isEnded)
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertArrayEquals(ByteArray(4096),process(p,ByteArray(4096)))
        snap.set(DspSnapshot(2,DspConfig(enabled=false)))
        process(p,ByteArray(8192))
        val random=ByteArray(4096){it.toByte()}
        assertArrayEquals(random,process(p,random))
        assertTrue(p.isActive)
        p.reset()
        assertFalse(p.isActive)
    }
    @Test fun monoSupportedMultichannelNotSet() {
        val p=PisaDspAudioProcessor(DspConfigSource{DspSnapshot(0,DspConfig())},1){}
        val mono=AudioProcessor.AudioFormat(44100,1,C.ENCODING_PCM_16BIT)
        assertEquals(mono,p.configure(mono))
        assertEquals(AudioProcessor.AudioFormat.NOT_SET,p.configure(AudioProcessor.AudioFormat(48000,6,C.ENCODING_PCM_16BIT)))
    }
}
