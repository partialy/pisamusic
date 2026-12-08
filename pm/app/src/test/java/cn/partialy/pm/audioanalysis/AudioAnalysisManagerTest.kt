package cn.partialy.pm.audioanalysis

import androidx.media3.common.C
import cn.partialy.pm.audioanalysis.capture.PcmFormat
import cn.partialy.pm.audioanalysis.model.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AudioAnalysisManagerTest {
    private fun waitFor(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!condition() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test fun sharedWorkerUsesSinkClockAndStopsAfterLastSubscriber() {
        val manager = AudioAnalysisManager()
        val tap = manager.newTap()
        tap.configure(PcmFormat(24000,1,C.ENCODING_PCM_16BIT))
        manager.setPlaying(true)
        val a = manager.subscribe(setOf(AudioAnalysisCapability.SPECTRUM))
        val b = manager.subscribe(setOf(AudioAnalysisCapability.SPECTRUM))
        try {
            fun feed(start: Int, count: Int) {
                val pcm = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(count) { i -> pcm.putShort((sin(2*PI*100*(i+start)/24000)*20000).toInt().toShort()) }
                pcm.flip()
                tap.before(pcm,start * 1_000_000L / 24000)
                pcm.position(pcm.limit())
                tap.after(pcm,true)
            }
            tap.updatePosition(0)
            repeat(20) { feed(it*480,480) }
            waitFor { manager.status.value.analysisFrames > 0 }
            assertFalse(manager.currentFrame().isValid)
            tap.updatePosition(200000)
            waitFor { manager.currentFrame().isValid }
            val frame = manager.currentFrame()
            assertTrue(frame.presentationTimeUs <= 200000L)
            assertTrue(frame.spectrumSize > 0)
            manager.setPlaying(false)
            assertFalse(manager.currentFrame().isValid)
            manager.setPlaying(true)
            tap.discontinuity()
            assertFalse(manager.currentFrame().isValid)
            a.close()
            a.close()
            waitFor { manager.status.value.activeConsumers == 1 }
            b.close()
            waitFor { manager.status.value.state == AudioAnalysisState.IDLE }
            val queued = tap.ring.usage
            feed(0,480)
            assertEquals(queued,tap.ring.usage)
            assertFalse(manager.currentFrame().isValid)
        } finally {
            a.close()
            b.close()
        }
    }
}
