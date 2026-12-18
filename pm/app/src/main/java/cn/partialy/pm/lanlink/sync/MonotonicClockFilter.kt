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
    val skewPpm: Double = 0.0,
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
 * 与桌面端 MonotonicClockFilter 对称的单调时钟同步滤波器（支持晶振频偏 Clock Skew 估算）：
 * - 滑动窗口保留最近 20 次样本；
 * - 选取 RTT 最小的 6 次样本抑制排队尖峰；
 * - 时间跨度 >= 4s 时通过最小二乘（OLS）估算 ±250ppm 晶振频偏，消除长时漂移。
 */
class MonotonicClockFilter(
    private val windowSize: Int = 20,
    private val bestCount: Int = 6,
    private val minCalibratedSamples: Int = 3,
    private val smoothingAlpha: Double = 0.25,
) {
    private val samples = ArrayDeque<ClockSampleRecord>()
    private var anchorClientUs: Long = 0L
    private var anchorOffsetUs: Long = 0L
    private var skewPpm: Double = 0.0
    private var calibrated: Boolean = false
    private var lastRttUs: Long = 0L

    @Synchronized
    fun reset() {
        samples.clear()
        anchorClientUs = 0L
        anchorOffsetUs = 0L
        skewPpm = 0.0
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
        val medianOffsetUs = if (sortedOffsets.size % 2 == 1) {
            sortedOffsets[mid]
        } else {
            ((sortedOffsets[mid - 1] + sortedOffsets[mid]) / 2.0).roundToLong()
        }

        if (!calibrated) {
            anchorClientUs = cRecvUs
            anchorOffsetUs = medianOffsetUs
            if (samples.size >= minCalibratedSamples) {
                calibrated = true
            }
            return snapshot()
        }

        val predictedNow = offsetAtClientUsLocked(cRecvUs)
        if (abs(medianOffsetUs - predictedNow) > 50_000L) {
            anchorClientUs = cRecvUs
            anchorOffsetUs = medianOffsetUs
            skewPpm = 0.0
            return snapshot()
        }

        var targetNow = medianOffsetUs
        if (best.size >= 4) {
            val minT = best.minOf { it.recordedAtUs }
            val maxT = best.maxOf { it.recordedAtUs }
            if (maxT - minT >= 4_000_000L) {
                val meanT = best.sumOf { (it.recordedAtUs - minT).toDouble() } / best.size
                val meanO = best.sumOf { it.offsetUs.toDouble() } / best.size
                var num = 0.0
                var den = 0.0
                for (s in best) {
                    val dt = (s.recordedAtUs - minT).toDouble() - meanT
                    num += dt * (s.offsetUs.toDouble() - meanO)
                    den += dt * dt
                }
                if (den > 0.0) {
                    val slope = num / den
                    val rawSkewPpm = (slope * 1_000_000.0).coerceIn(-250.0, 250.0)
                    skewPpm += 0.2 * (rawSkewPpm - skewPpm)
                    targetNow = (meanO + slope * ((cRecvUs - minT).toDouble() - meanT)).roundToLong()
                }
            }
        }

        anchorOffsetUs = (predictedNow + smoothingAlpha * (targetNow - predictedNow)).roundToLong()
        anchorClientUs = cRecvUs
        return snapshot()
    }

    private fun offsetAtClientUsLocked(clientNowUs: Long?): Long {
        if (!calibrated || clientNowUs == null || skewPpm == 0.0) return anchorOffsetUs
        return anchorOffsetUs + ((clientNowUs - anchorClientUs).toDouble() * skewPpm * 1e-6).roundToLong()
    }

    @Synchronized
    fun hostToClientUs(playAtHostUs: Long, deviceOffsetMs: Int = 0, clientNowUs: Long? = null): Long =
        playAtHostUs - offsetAtClientUsLocked(clientNowUs) + deviceOffsetMs * 1000L

    @Synchronized
    fun clientToHostUs(clientNowUs: Long): Long = clientNowUs + offsetAtClientUsLocked(clientNowUs)

    @Synchronized
    fun snapshot(): ClockFilterSnapshot = ClockFilterSnapshot(
        calibrated = calibrated,
        sampleCount = samples.size,
        offsetUs = anchorOffsetUs,
        skewPpm = (skewPpm * 100.0).roundToLong() / 100.0,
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
                    val deadband = min(
                        LanLinkProtocol.DEADBAND_MAX_MS,
                        driftToleranceMs * LanLinkProtocol.DEADBAND_TOLERANCE_RATIO,
                    )
                    val excess = max(0.0, abs(driftMs) - deadband)
                    val delta = min(
                        LanLinkProtocol.SOFT_RESAMPLE_MAX_DELTA_RATIO,
                        max(0.00005, excess * 0.0003),
                    )
                    val rate = if (driftMs > 0.0) 1.0 + delta else 1.0 - delta
                    DriftControlAction(zone, rate, false)
                }
            }
        }
    }
}
