package cn.partialy.pm.lanlink.audio

import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncState
import cn.partialy.pm.lanlink.sync.MonotonicClockFilter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class LanJitterRenderMetrics(
    val syncState: LanLinkSyncState,
    val driftMs: Double,
    val bufferFillMs: Int,
    val playbackRate: Double,
    val droppedFrames: Int,
    val underruns: Int,
    val hardResyncCount: Int,
)

/**
 * 线程安全的子设备 PCM 抖动缓冲 + 三段式闭环纠偏器（纯 Kotlin，JVM 可单测）。
 *
 * 时间差符号约定：
 * - actualOutAtUs = clockNowUs + hardwareOutputLatencyUs（当前正要写入硬件的样本实际从扬声器出声时刻）
 * - expectedOutAtUs = 缓冲队头样本的 playAtClientUs
 * - driftMs = (actualOutAtUs - expectedOutAtUs) / 1000.0
 *   - driftMs > 0 表示本地播晚了（滞后于主设备）-> 加速追赶（rate > 1）或丢弃超前样本
 *   - driftMs < 0 表示本地播早了（超前于主设备）-> 放慢等待（rate < 1）或插入静音
 */
class LanJitterBuffer(
    private val sampleRate: Int = LanLinkProtocol.AUDIO_SAMPLE_RATE,
    private val maxBufferMs: Int = 1_200,
) {
    private val usPerSample = 1_000_000.0 / sampleRate.toDouble()
    private val maxSamples = (sampleRate * maxBufferMs) / 1000
    private val crossfadeSamples = (sampleRate * 5) / 1000 // 5ms 硬纠偏短交叉淡变

    private val lock = Any()
    private var cap = maxSamples
    private var leftRing = ShortArray(cap)
    private var rightRing = ShortArray(cap)
    private var readIdx = 0
    private var writeIdx = 0
    private var available = 0

    // 队头样本对应的目标本地单调时钟（微秒）
    private var hasHeadTime = false
    private var headPlayAtClientUs = 0.0
    private var resamplerPhase = 0.0 // 小数采样推进游标 [0, 1)

    // 5ms 硬纠偏交叉淡变状态
    private var fadeRemaining = 0
    private var lastOutL = 0f
    private var lastOutR = 0f

    // 统计与状态
    private var startedPlayback = false
    private var droppedFrames = 0
    private var underruns = 0
    private var hardResyncCount = 0
    private var lastDriftMs = 0.0
    private var lastPlaybackRate = 1.0
    private var syncState = LanLinkSyncState.BUFFERING

    fun clear() {
        synchronized(lock) {
            readIdx = 0
            writeIdx = 0
            available = 0
            hasHeadTime = false
            headPlayAtClientUs = 0.0
            resamplerPhase = 0.0
            fadeRemaining = 0
            startedPlayback = false
            lastDriftMs = 0.0
            lastPlaybackRate = 1.0
            syncState = LanLinkSyncState.BUFFERING
        }
    }

    fun resetMetrics() {
        synchronized(lock) {
            droppedFrames = 0
            underruns = 0
            hardResyncCount = 0
        }
    }

    /** 将解码后的 S16LE 立体声帧压入抖动缓冲。 */
    fun pushFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {
        val sampleCount = frame.header.sampleCount
        val payload = frame.payload
        if (sampleCount <= 0 || payload.size < sampleCount * 4) return

        synchronized(lock) {
            // 若发生 DISCONTINUITY 或空缓冲重启，用新帧时间戳重锚队头
            val isDiscontinuous = (frame.header.flags and LanLinkProtocol.FLAG_DISCONTINUITY) != 0
            if (available == 0 || isDiscontinuous) {
                if (isDiscontinuous) {
                    if (available > 0) {
                        clearLocked()
                    }
                    startedPlayback = false
                } else if (startedPlayback && hasHeadTime && abs(playAtClientUs.toDouble() - headPlayAtClientUs) > 100_000.0) {
                    // 空缓冲重连/恢复流时出现 >100ms 时间断层，重新进入静音对齐等待开声点
                    startedPlayback = false
                }
                hasHeadTime = true
                headPlayAtClientUs = playAtClientUs.toDouble()
                resamplerPhase = 0.0
            } else if (hasHeadTime) {
                // 实时追踪时钟滤波收敛、用户拖动硬件延迟补偿滑块以及主端时间线微调
                val expectedTailUs = headPlayAtClientUs + available * usPerSample
                val tailDeltaUs = playAtClientUs.toDouble() - expectedTailUs
                when {
                    abs(tailDeltaUs) > 500_000.0 -> {
                        // 超过 500ms 的大跳变（如未校时残留、暂停恢复或断流重连）：直接清旧重锚防死锁
                        clearLocked()
                        startedPlayback = false
                        hasHeadTime = true
                        headPlayAtClientUs = playAtClientUs.toDouble()
                    }
                    abs(tailDeltaUs) > 500.0 -> {
                        // 小幅平滑跟进（4 帧 ~80ms 内收敛到新偏移/新时钟，滑块拖动即时可感且无爆音）
                        headPlayAtClientUs += tailDeltaUs * 0.30
                    }
                }
            }

            // 缓冲溢出保护：丢弃最旧样本并推进队头时间戳
            val overflow = (available + sampleCount) - cap
            if (overflow > 0) {
                discardSamplesLocked(overflow)
                droppedFrames++
            }

            var byteIdx = 0
            for (i in 0 until sampleCount) {
                val l = ((payload[byteIdx].toInt() and 0xFF) or (payload[byteIdx + 1].toInt() shl 8)).toShort()
                val r = ((payload[byteIdx + 2].toInt() and 0xFF) or (payload[byteIdx + 3].toInt() shl 8)).toShort()
                byteIdx += 4
                leftRing[writeIdx] = l
                rightRing[writeIdx] = r
                writeIdx++
                if (writeIdx == cap) writeIdx = 0
            }
            available += sampleCount
        }
    }

    /**
     * 渲染一段交错立体声 S16LE 输出块，供 AudioTrack 线程消费。
     * @param outInterleaved 目标 ShortArray（长度 >= outSampleCount * 2）
     */
    fun render(
        outInterleaved: ShortArray,
        outSampleCount: Int,
        clockNowUs: Long,
        hardwareOutputLatencyUs: Long,
        driftToleranceMs: Int,
        muted: Boolean,
        volume: Float,
    ): LanJitterRenderMetrics {
        synchronized(lock) {
            val actualOutAtUs = (clockNowUs + hardwareOutputLatencyUs).toDouble()
            val gain = if (muted) 0f else volume.coerceIn(0f, 1f)

            if (available == 0 || !hasHeadTime) {
                if (startedPlayback) {
                    underruns++
                    resetPlaybackOnUnderrunLocked()
                }
                fillSilence(outInterleaved, outSampleCount)
                syncState = LanLinkSyncState.BUFFERING
                return metricsLocked()
            }

            val driftUs = actualOutAtUs - headPlayAtClientUs
            val driftMs = driftUs / 1000.0

            // 尚未到首帧目标播放时刻：精准补静音等待开声点
            if (!startedPlayback) {
                // 异常未来时间护栏（>2s 必然为时钟跳变残留），立即自愈清空防止缓冲拉满死锁
                if (headPlayAtClientUs - actualOutAtUs > 2_000_000.0) {
                    clearLocked()
                    lastDriftMs = 0.0
                    fillSilence(outInterleaved, outSampleCount)
                    syncState = LanLinkSyncState.BUFFERING
                    return metricsLocked()
                }
                if (actualOutAtUs + (outSampleCount * usPerSample) < headPlayAtClientUs) {
                    lastDriftMs = 0.0
                    fillSilence(outInterleaved, outSampleCount)
                    syncState = LanLinkSyncState.BUFFERING
                    return metricsLocked()
                }
                val waitSamples = ((headPlayAtClientUs - actualOutAtUs) / usPerSample)
                    .roundToInt()
                    .coerceIn(0, outSampleCount)
                for (i in 0 until waitSamples) {
                    outInterleaved[i * 2] = 0
                    outInterleaved[i * 2 + 1] = 0
                }
                startedPlayback = true
                lastDriftMs = 0.0
                syncState = LanLinkSyncState.SYNCED
                lastPlaybackRate = 1.0
                renderFromRingLocked(outInterleaved, waitSamples, outSampleCount - waitSamples, 1.0, gain)
                return metricsLocked()
            }

            lastDriftMs = driftMs

            // 三段式闭环纠偏
            val action = MonotonicClockFilter.computeDriftControl(driftMs, driftToleranceMs)
            lastPlaybackRate = action.playbackRate

            if (action.hardResync) {
                hardResyncCount++
                syncState = LanLinkSyncState.RESYNCING
                fadeRemaining = crossfadeSamples
                val sampleError = (driftUs / usPerSample).roundToInt()
                if (sampleError > 0) {
                    // 本地播晚了（滞后）：跳过过期样本追回 0ms
                    val drop = sampleError.coerceAtMost(available - 1).coerceAtLeast(0)
                    if (drop > 0) {
                        discardSamplesLocked(drop)
                        droppedFrames += (drop / LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME).coerceAtLeast(1)
                    }
                    lastDriftMs = (actualOutAtUs - headPlayAtClientUs) / 1000.0
                    renderFromRingLocked(outInterleaved, 0, outSampleCount, 1.0, gain)
                } else {
                    // 本地播早了（超前）：插入静音等待主时钟赶上
                    val pad = abs(sampleError).coerceAtMost(outSampleCount)
                    for (i in 0 until pad) {
                        outInterleaved[i * 2] = 0
                        outInterleaved[i * 2 + 1] = 0
                    }
                    if (pad < outSampleCount) {
                        renderFromRingLocked(outInterleaved, pad, outSampleCount - pad, 1.0, gain)
                    }
                    lastDriftMs = (actualOutAtUs + pad * usPerSample - headPlayAtClientUs) / 1000.0
                }
                return metricsLocked()
            }

            syncState = LanLinkSyncState.SYNCED
            renderFromRingLocked(outInterleaved, 0, outSampleCount, action.playbackRate, gain)
            return metricsLocked()
        }
    }

    private fun renderFromRingLocked(
        out: ShortArray,
        startSample: Int,
        count: Int,
        rate: Double,
        gain: Float,
    ) {
        if (count <= 0) return
        var hitUnderrun = false
        if (rate == 1.0 && resamplerPhase == 0.0) {
            for (i in 0 until count) {
                val outPos = (startSample + i) * 2
                if (available == 0) {
                    hitUnderrun = true
                    for (j in i until count) {
                        val pos = (startSample + j) * 2
                        out[pos] = 0
                        out[pos + 1] = 0
                    }
                    lastOutL = 0f
                    lastOutR = 0f
                    break
                }
                val rawL = leftRing[readIdx].toFloat()
                val rawR = rightRing[readIdx].toFloat()
                readIdx++
                if (readIdx == cap) readIdx = 0
                available--
                headPlayAtClientUs += usPerSample
                writeWithFade(out, outPos, rawL * gain, rawR * gain)
            }
            if (hitUnderrun) {
                underruns++
                resetPlaybackOnUnderrunLocked()
                syncState = LanLinkSyncState.BUFFERING
            }
            return
        }

        for (i in 0 until count) {
            val outPos = (startSample + i) * 2
            if (available < 2) {
                if (available == 1) {
                    val rawL = leftRing[readIdx].toFloat()
                    val rawR = rightRing[readIdx].toFloat()
                    readIdx++
                    if (readIdx == cap) readIdx = 0
                    available = 0
                    headPlayAtClientUs += usPerSample
                    resamplerPhase = 0.0
                    writeWithFade(out, outPos, rawL * gain, rawR * gain)
                } else {
                    hitUnderrun = true
                    for (j in i until count) {
                        val pos = (startSample + j) * 2
                        out[pos] = 0
                        out[pos + 1] = 0
                    }
                    lastOutL = 0f
                    lastOutR = 0f
                    break
                }
                continue
            }

            val nextIdx = if (readIdx + 1 == cap) 0 else readIdx + 1
            val t = resamplerPhase.toFloat()
            val sL = leftRing[readIdx] + (leftRing[nextIdx] - leftRing[readIdx]) * t
            val sR = rightRing[readIdx] + (rightRing[nextIdx] - rightRing[readIdx]) * t
            writeWithFade(out, outPos, sL * gain, sR * gain)

            resamplerPhase += rate
            val advance = resamplerPhase.toInt()
            if (advance > 0) {
                val actualAdv = advance.coerceAtMost(available)
                readIdx = (readIdx + actualAdv) % cap
                available -= actualAdv
                headPlayAtClientUs += actualAdv * usPerSample
                resamplerPhase -= advance
            }
        }
        if (hitUnderrun) {
            underruns++
            resetPlaybackOnUnderrunLocked()
            syncState = LanLinkSyncState.BUFFERING
        }
    }

    private fun resetPlaybackOnUnderrunLocked() {
        startedPlayback = false
        hasHeadTime = false
        headPlayAtClientUs = 0.0
        resamplerPhase = 0.0
        fadeRemaining = 0
        lastDriftMs = 0.0
        lastPlaybackRate = 1.0
    }

    private fun writeWithFade(out: ShortArray, outPos: Int, targetL: Float, targetR: Float) {
        val fL: Float
        val fR: Float
        if (fadeRemaining > 0) {
            val alpha = 1f - (fadeRemaining.toFloat() / crossfadeSamples.toFloat())
            fL = lastOutL + (targetL - lastOutL) * alpha
            fR = lastOutR + (targetR - lastOutR) * alpha
            fadeRemaining--
        } else {
            fL = targetL
            fR = targetR
        }
        lastOutL = fL
        lastOutR = fR
        out[outPos] = fL.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        out[outPos + 1] = fR.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    private fun discardSamplesLocked(count: Int) {
        val actual = count.coerceAtMost(available)
        if (actual <= 0) return
        readIdx = (readIdx + actual) % cap
        available -= actual
        headPlayAtClientUs += actual * usPerSample
    }

    private fun clearLocked() {
        readIdx = 0
        writeIdx = 0
        available = 0
        hasHeadTime = false
        headPlayAtClientUs = 0.0
        resamplerPhase = 0.0
    }

    private fun fillSilence(out: ShortArray, count: Int) {
        for (i in 0 until count * 2) out[i] = 0
        lastOutL = 0f
        lastOutR = 0f
    }

    private fun metricsLocked(): LanJitterRenderMetrics {
        val fillMs = (available * 1000L / sampleRate).toInt()
        return LanJitterRenderMetrics(
            syncState = syncState,
            driftMs = lastDriftMs,
            bufferFillMs = fillMs,
            playbackRate = lastPlaybackRate,
            droppedFrames = droppedFrames,
            underruns = underruns,
            hardResyncCount = hardResyncCount,
        )
    }

    fun availableSamples(): Int = synchronized(lock) { available }
    fun bufferedMs(): Long = synchronized(lock) { (available * 1000.0 / sampleRate).roundToLong() }
}
