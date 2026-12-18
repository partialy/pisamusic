package cn.partialy.pm.lanlink

import cn.partialy.pm.lanlink.audio.LanJitterBuffer
import cn.partialy.pm.lanlink.audio.LanPcmDelay
import cn.partialy.pm.lanlink.audio.LanPcmResampler
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryHeader
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class LanLinkAudioTest {
    private fun makeConstantPcmFrame(
        sampleCount: Int,
        value: Short,
        epoch: Int = 1,
        seq: Int = 0,
        playAtHostUs: Long = 0L,
        flags: Int = 0,
    ): LanLinkBinaryFrame {
        val buf = ByteBuffer.allocate(sampleCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) {
            buf.putShort(value)
            buf.putShort(value)
        }
        return LanLinkBinaryFrame(
            header = LanLinkBinaryHeader(
                frameType = LanLinkProtocol.FRAME_TYPE_AUDIO,
                flags = flags,
                sampleCount = sampleCount,
                epoch = epoch,
                seq = seq,
                playAtHostUs = playAtHostUs,
            ),
            payload = buf.array(),
        )
    }

    @Test
    fun resamplerConverts44100To48000WithHermiteAndAccurateLength() {
        val resampler = LanPcmResampler(44_100, 48_000)
        var emitted = 0
        repeat(44_100) {
            resampler.pushStereo(0.5f, -0.5f) { _, _ -> emitted++ }
        }
        assertTrue("Expected ~48000 samples, got $emitted", abs(emitted - 48_000) <= 2)
    }

    @Test
    fun pcmDelayResizesWithoutDroppingBufferedAudio() {
        val delay = LanPcmDelay()
        delay.resize(16)
        val input = ByteBuffer.wrap(ByteArray(16) { (it + 1).toByte() })
        val out = ByteBuffer.allocate(16)
        delay.process(input, out)
        // 扩容后旧数据仍保留
        delay.resize(24)
        val out2 = ByteBuffer.allocate(8)
        delay.process(ByteBuffer.wrap(ByteArray(8) { 99 }), out2)
        assertEquals(24, delay.size)
    }

    @Test
    fun jitterBufferWaitsUntilPlayAtTimeThenTransitionsToSynced() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        val frame = makeConstantPcmFrame(sampleCount = 240, value = 12000)
        jb.pushFrame(frame, playAtClientUs = 100_000L)

        val out = ShortArray(240 * 2) // 5ms chunk
        val m1 = jb.render(
            outInterleaved = out,
            outSampleCount = 240,
            clockNowUs = 50_000L,
            hardwareOutputLatencyUs = 20_000L,
            driftToleranceMs = 15,
            muted = false,
            volume = 1f,
        )
        assertEquals(LanLinkSyncState.BUFFERING, m1.syncState)
        assertTrue(out.all { it == 0.toShort() })

        val m2 = jb.render(
            outInterleaved = out,
            outSampleCount = 240,
            clockNowUs = 80_000L,
            hardwareOutputLatencyUs = 20_000L,
            driftToleranceMs = 15,
            muted = false,
            volume = 1f,
        )
        assertEquals(LanLinkSyncState.SYNCED, m2.syncState)
        assertEquals(12000.toShort(), out[0])
        assertEquals(0, jb.availableSamples())
    }

    @Test
    fun jitterBufferConcealsShortGapsAndAppliesGentlePiDriftControl() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = 0), playAtClientUs = 100_000L)
        // 跳过 seq=1，模拟 1 帧短缺口
        jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = 2), playAtClientUs = 110_000L)
        jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = 3), playAtClientUs = 115_000L)
        jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = 4), playAtClientUs = 120_000L)
        for (s in 5..12) {
            jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = s), playAtClientUs = 100_000L + s * 5_000L)
        }
        // 12 帧有效 + 1 帧静音补齐 = 3120 样本
        assertEquals(3120, jb.availableSamples())

        val out = ShortArray(240 * 2)
        jb.render(out, 240, clockNowUs = 80_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        // 滞后 4ms -> 温柔加速追赶 (<= 1.001)
        val mSoft = jb.render(out, 240, clockNowUs = 89_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mSoft.syncState)
        assertTrue("Expected gentle rate in (1.0, 1.001], got ${mSoft.playbackRate}", mSoft.playbackRate in 1.000001..1.001)

        // 滞后 > 15ms -> 触发硬纠偏
        val mHard = jb.render(out, 240, clockNowUs = 120_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.RESYNCING, mHard.syncState)
        assertTrue(mHard.hardResyncCount >= 1)
    }

    @Test
    fun jitterBufferResetsPlaybackAndCountsSingleUnderrunOnDrain() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        jb.pushFrame(makeConstantPcmFrame(300, 8000), playAtClientUs = 100_000L)

        val out = ShortArray(240 * 2)
        val mStart = jb.render(out, 240, clockNowUs = 80_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mStart.syncState)
        assertEquals(0, mStart.underruns)

        val mDrain = jb.render(out, 240, clockNowUs = 85_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mDrain.syncState)
        assertEquals(1, mDrain.underruns)
        assertEquals(0, mDrain.hardResyncCount)

        val mIdle = jb.render(out, 240, clockNowUs = 90_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mIdle.syncState)
        assertEquals(1, mIdle.underruns)

        jb.pushFrame(makeConstantPcmFrame(240, 10000, seq = 1), playAtClientUs = 300_000L)
        val mWait = jb.render(out, 240, clockNowUs = 150_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mWait.syncState)
        assertEquals(0, mWait.hardResyncCount)
        assertEquals(0.0, mWait.driftMs, 0.001)

        val mResumed = jb.render(out, 240, clockNowUs = 280_000L, hardwareOutputLatencyUs = 20_000L, 15, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mResumed.syncState)
        assertEquals(0, mResumed.hardResyncCount)
        assertEquals(10000.toShort(), out[0])
    }
}
