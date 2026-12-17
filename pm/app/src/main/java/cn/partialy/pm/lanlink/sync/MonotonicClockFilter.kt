package cn.partialy.pm.lanlink.sync

import cn.partialy.pm.lanlink.protocol.LanLinkDriftZone
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncMath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class ClockSampleRecord(
    val rttUs: Long,
    val offsetUs: Long,
    val recordedAtUs: Long,
)

data class ClockFilterSnapshot(
    val calibrated: Boolean = false,
    val sampleCount: Int = 0,
    val offsetUs: Long = 0L,
    val bestRttUs: Long = 0L,
    val lastRttUs: Long = 0L,
)

data class DriftControlAction(
    val zone: LanLinkDriftZone,
    /** 建议消费速率倍率：1.0 原速，>1.0 加速追赶，<1.0 减速等待 */
    val playbackRate: Double,
    val hardResync: Boolean,
)

/**
 * 与桌面端 MonotonicClockFilter 对称的单调时钟同步滤波器：
 * - 滑动窗口保留最近 10 次样本；
 * - 取 RTT 最小 3 次样本中位数抑制 Wi-Fi 突发排队尖峰；
 * - 校准阶段快速收敛，稳态阶段一阶低通平滑（突跳 >50ms 直接重锁）。
 */
class MonotonicClockFilter(
    private val windowSize: Int = 10,
    private val bestCount: Int = 3,
    private val minCalibratedSamples: Int = 3,
    private val smoothingAlpha: Double = 0.25,
) {
    private val samples = ArrayDeque<ClockSampleRecord>()
    private var filteredOffsetUs: Long = 0L
    private var calibrated: Boolean = false
    private var lastRttUs: Long = 0L

    @Synchronized
    fun reset() {
        samples.clear()
        filteredOffsetUs = 0L
        calibrated = false
        lastRttUs = 0L
    }

    @Synchronized
    fun addTimestampExchange(
        cSendUs: Long,
        hRecvUs: Long,
        hSendUs: Long,
        cRecvUs: Long,
    ): ClockFilterSnapshot {
        val sample = LanLinkSyncMath.computeClockSample(cSendUs, hRecvUs, hSendUs, cRecvUs)
        lastRttUs = sample.rttUs
        samples.addLast(ClockSampleRecord(sample.rttUs, sample.offsetUs, cRecvUs))
        while (samples.size > windowSize) {
            samples.removeFirst()
        }

        val best = samples.sortedBy { it.rttUs }.take(min(bestCount, samples.size))
        val sortedOffsets = best.map { it.offsetUs }.sorted()
        val mid = sortedOffsets.size / 2
        val targetOffsetUs = if (sortedOffsets.size % 2 == 1) {
            sortedOffsets[mid]
        } else {
            ((sortedOffsets[mid - 1] + sortedOffsets[mid]) / 2.0).roundToLong()
        }

        if (!calibrated) {
            filteredOffsetUs = targetOffsetUs
            if (samples.size >= minCalibratedSamples) {
                calibrated = true
            }
        } else {
            filteredOffsetUs = if (abs(targetOffsetUs - filteredOffsetUs) > 50_000L) {
                targetOffsetUs
            } else {
                (filteredOffsetUs + smoothingAlpha * (targetOffsetUs - filteredOffsetUs)).roundToLong()
            }
        }
        return snapshot()
    }

    @Synchronized
    fun hostToClientUs(playAtHostUs: Long, deviceOffsetMs: Int = 0): Long =
        playAtHostUs - filteredOffsetUs + deviceOffsetMs * 1000L

    @Synchronized
    fun clientToHostUs(clientNowUs: Long): Long = clientNowUs + filteredOffsetUs

    @Synchronized
    fun snapshot(): ClockFilterSnapshot = ClockFilterSnapshot(
        calibrated = calibrated,
        sampleCount = samples.size,
        offsetUs = filteredOffsetUs,
        bestRttUs = samples.minOfOrNull { it.rttUs } ?: 0L,
        lastRttUs = lastRttUs,
    )

    companion object {
        fun computeDriftControl(driftMs: Double, driftToleranceMs: Int): DriftControlAction {
            val zone = LanLinkSyncMath.classifyDriftZone(driftMs, driftToleranceMs)
            return when (zone) {
                LanLinkDriftZone.DEADBAND -> DriftControlAction(zone, 1.0, false)
                LanLinkDriftZone.HARD_RESYNC -> DriftControlAction(zone, 1.0, true)
                LanLinkDriftZone.SOFT_RESAMPLE -> {
                    val ratio = min(1.0, abs(driftMs) / max(1, driftToleranceMs).toDouble())
                    val delta = max(0.002, ratio * LanLinkProtocol.SOFT_RESAMPLE_MAX_DELTA_RATIO)
                    val rate = if (driftMs > 0.0) 1.0 + delta else 1.0 - delta
                    DriftControlAction(zone, rate, false)
                }
            }
        }
    }
}
