package cn.partialy.pm.audioanalysis.capture

import androidx.media3.common.C
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class PcmAudioTapTest {
    private val format = PcmFormat(48000, 2, C.ENCODING_PCM_16BIT)

    @Test fun partialConsumptionKeepsPtsAndOriginalBytes() {
        val tap = PcmAudioTap { true }
        tap.configure(format)
        val buffer = ByteBuffer.wrap(ByteArray(28) { it.toByte() })
        buffer.position(4)
        tap.before(buffer, 1000000)
        buffer.position(12)
        tap.after(buffer, false)
        tap.before(buffer, 1000000)
        buffer.position(28)
        tap.after(buffer, true)
        assertEquals(28, buffer.position())
        val pts = mutableListOf<Long>()
        val bytes = mutableListOf<Byte>()
        while (tap.ring.poll { block ->
            pts += block.ptsUs
            bytes += block.bytes.take(block.length)
        }) {}
        assertEquals(listOf(1000000L, 1000041L), pts)
        assertEquals((4 until 28).map { it.toByte() }, bytes)
    }

    @Test fun noSubscriberOrFailedWriteDoesNotCapture() {
        var enabled = false
        val tap = PcmAudioTap { enabled }
        tap.configure(format)
        val buffer = ByteBuffer.allocate(16)
        tap.before(buffer, 0)
        buffer.position(8)
        tap.after(buffer, false)
        enabled = true
        tap.before(buffer, 0)
        tap.abort()
        assertFalse(tap.ring.poll { fail() })
        tap.before(buffer, 0)
        buffer.position(16)
        tap.after(buffer, true)
        assertTrue(tap.ring.poll { assertEquals(41L, it.ptsUs) })
    }

    @Test fun partialFrameAcrossRetriesIsNotLost() {
        val tap = PcmAudioTap { true }
        tap.configure(format)
        val buffer = ByteBuffer.wrap(ByteArray(16) { it.toByte() })
        tap.before(buffer, 1000)
        buffer.position(3)
        tap.after(buffer, false)
        assertFalse(tap.ring.poll {})
        tap.before(buffer, 1000)
        buffer.position(7)
        tap.after(buffer, false)
        tap.before(buffer, 1000)
        buffer.position(16)
        tap.after(buffer, true)
        val bytes = mutableListOf<Byte>()
        val pts = mutableListOf<Long>()
        while(tap.ring.poll { block ->
            bytes += block.bytes.take(block.length)
            pts += block.ptsUs
        }) {}
        assertEquals((0 until 16).map { it.toByte() }, bytes)
        assertEquals(listOf(1000L,1020L),pts)
        assertEquals(4L,tap.ring.capturedFrames)
    }

    @Test fun enablingMidFrameDoesNotCaptureOldFragment() {
        var enabled = false
        val tap = PcmAudioTap { enabled }
        tap.configure(format)
        val buffer = ByteBuffer.wrap(ByteArray(12) { it.toByte() })
        tap.before(buffer, 0)
        buffer.position(3)
        tap.after(buffer, false)
        enabled = true
        tap.before(buffer, 0)
        buffer.position(12)
        tap.after(buffer, true)
        assertTrue(tap.ring.poll { block ->
            assertEquals((4 until 12).map { it.toByte() },block.bytes.take(block.length))
            assertEquals(20L,block.ptsUs)
        })
        assertFalse(tap.ring.poll {})
    }

    @Test fun overflowIsBoundedAndCreatesSequenceGap() {
        val ring = PcmRingBuffer(2, 32)
        ring.offer(ByteBuffer.allocate(96), format, 0L, 1L)
        assertEquals(2, ring.usage)
        assertEquals(8L, ring.droppedFrames)
        assertTrue(ring.poll {})
        ring.offer(ByteBuffer.allocate(32), format, 1000L, 1L)
        assertTrue(ring.poll { assertEquals(1L, it.sequence) })
        assertTrue(ring.poll { assertEquals(3L, it.sequence) })
        assertFalse(ring.poll {})
    }
}
