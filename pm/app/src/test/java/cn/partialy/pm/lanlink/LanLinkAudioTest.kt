package cn.partialy.pm.lanlink

import cn.partialy.pm.lanlink.audio.LanCalibrationPulseGenerator
import cn.partialy.pm.lanlink.audio.LanJitterBuffer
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
    fun resamplerConverts44100To48000WithAccurateLength() {
        val resampler = LanPcmResampler(44_100, 48_000)
        var emitted = 0
        repeat(44_100) {
            resampler.pushStereo(0.5f, -0.5f) { _, _ -> emitted++ }
        }
        assertTrue("Expected ~48000 samples, got $emitted", abs(emitted - 48_000) <= 2)
    }

    @Test
    fun calibrationPulseEmitsNonZeroWithinFirst15MsAndSilenceAfter() {
        val gen = LanCalibrationPulseGenerator(sampleRate = 48_000, intervalMs = 1000, pulseDurationMs = 15)
        var peak = 0f
        repeat(720) { peak = maxOf(peak, abs(gen.nextSample())) }
        assertTrue("Expected audible calibration pulse peak", peak > 0.1f)

        var tailPeak = 0f
        repeat(48_000 - 720) { tailPeak = maxOf(tailPeak, abs(gen.nextSample())) }
        assertEquals(0f, tailPeak, 0f)
    }

    @Test
    fun jitterBufferWaitsUntilPlayAtTimeThenTransitionsToSynced() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        val frame = makeConstantPcmFrame(sampleCount = 960, value = 12000)
        jb.pushFrame(frame, playAtClientUs = 100_000L)

        val out = ShortArray(480 * 2) // 10ms chunk
        // 当前实际出声时刻 = 50_000 + 20_000 = 70_000 < 100_000 -> 输出静音等待
        val m1 = jb.render(
            outInterleaved = out,
            outSampleCount = 480,
            clockNowUs = 50_000L,
            hardwareOutputLatencyUs = 20_000L,
            driftToleranceMs = 20,
            muted = false,
            volume = 1f,
        )
        assertEquals(LanLinkSyncState.BUFFERING, m1.syncState)
        assertTrue(out.all { it == 0.toShort() })

        // 到达开声点 100_000us -> 转 SYNCED 并输出音频样本
        val m2 = jb.render(
            outInterleaved = out,
            outSampleCount = 480,
            clockNowUs = 80_000L,
            hardwareOutputLatencyUs = 20_000L,
            driftToleranceMs = 20,
            muted = false,
            volume = 1f,
        )
        assertEquals(LanLinkSyncState.SYNCED, m2.syncState)
        assertEquals(12000.toShort(), out[0])
        assertEquals(480, jb.availableSamples())
    }

    @Test
    fun jitterBufferTriggersSoftResampleAndHardResyncWithinTolerance() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        jb.pushFrame(makeConstantPcmFrame(960, 10000), playAtClientUs = 100_000L)
        jb.pushFrame(makeConstantPcmFrame(960, 10000, seq = 1), playAtClientUs = 120_000L)
        jb.pushFrame(makeConstantPcmFrame(960, 10000, seq = 2), playAtClientUs = 140_000L)
        jb.pushFrame(makeConstantPcmFrame(960, 10000, seq = 3), playAtClientUs = 160_000L)

        val out = ShortArray(480 * 2)
        // 启动播放对齐 100_000us
        jb.render(out, 480, clockNowUs = 80_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        // 此时队头 playAt = 110_000us；模拟本地滞后 12ms -> actual = 122_000us -> 软追赶 rate > 1
        val mSoft = jb.render(out, 480, clockNowUs = 102_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mSoft.syncState)
        assertTrue("Expected soft catch-up rate > 1.0, got ${mSoft.playbackRate}", mSoft.playbackRate > 1.0)

        // 模拟突刺滞后 35ms (> 20ms 容差) -> 触发硬纠偏 resync（仍有后续帧，不应触发欠载）
        val mHard = jb.render(out, 480, clockNowUs = 140_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.RESYNCING, mHard.syncState)
        assertTrue(mHard.hardResyncCount >= 1)
        assertEquals(0, mHard.underruns)
    }

    @Test
    fun jitterBufferResetsPlaybackAndCountsSingleUnderrunOnDrain() {
        val jb = LanJitterBuffer(sampleRate = 48_000)
        // 只压入 600 样本（12.5ms），首块 480 样本正常播，次块 480 样本在中途排空（剩 120 样本）
        jb.pushFrame(makeConstantPcmFrame(600, 8000), playAtClientUs = 100_000L)

        val out = ShortArray(480 * 2)
        val mStart = jb.render(out, 480, clockNowUs = 80_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mStart.syncState)
        assertEquals(0, mStart.underruns)

        // 中途排空：只应记 1 次 underrun，且切回 BUFFERING
        val mDrain = jb.render(out, 480, clockNowUs = 90_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mDrain.syncState)
        assertEquals(1, mDrain.underruns)
        assertEquals(0, mDrain.hardResyncCount)

        // 暂停期间持续空缓冲渲染：underruns 不应再递增
        val mIdle = jb.render(out, 480, clockNowUs = 100_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mIdle.syncState)
        assertEquals(1, mIdle.underruns)

        // 恢复播放（新帧在未来 300ms）：应平滑等待开声点，不触发 RESYNCING 风暴
        jb.pushFrame(makeConstantPcmFrame(960, 10000, seq = 1), playAtClientUs = 450_000L)
        val mWait = jb.render(out, 480, clockNowUs = 150_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.BUFFERING, mWait.syncState)
        assertEquals(0, mWait.hardResyncCount)
        assertEquals(0.0, mWait.driftMs, 0.001)

        // 到达新开声点 450_000us -> 无缝回到 SYNCED
        val mResumed = jb.render(out, 480, clockNowUs = 430_000L, hardwareOutputLatencyUs = 20_000L, 20, false, 1f)
        assertEquals(LanLinkSyncState.SYNCED, mResumed.syncState)
        assertEquals(0, mResumed.hardResyncCount)
        assertEquals(10000.toShort(), out[0])
    }
}
