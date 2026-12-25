package cn.partialy.pm.ui.dev

import java.util.Locale
import kotlin.math.abs

/**
 * 单次手势滑动测速采样结果（用于开发者页面校准旋钮物理参数）。
 */
data class SwipeSpeedResult(
    val directionLabel: String,
    val durationMs: Long,
    val sampleCount: Int,
    val dxPx: Float,
    val dyPx: Float,
    val dxDp: Float,
    val dyDp: Float,
    val pathPx: Float,
    val pathDp: Float,
    val avgSpeedYPxPerSec: Float,
    val avgSpeedYDpPerSec: Float,
    val avgSpeedTotalDpPerSec: Float,
    val peakSpeedYPxPerSec: Float,
    val peakSpeedYDpPerSec: Float,
    val peakSpeedTotalDpPerSec: Float,
    val releaseSpeedYPxPerSec: Float,
    val releaseSpeedYDpPerSec: Float,
    val frameSpeedP50DpPerSec: Float,
    val frameSpeedP90DpPerSec: Float,
    val frameSpeedMaxDpPerSec: Float,
    val simulatedKnobSteps: Int,
    val triggeredFastSwipe: Boolean,
    val density: Float,
    val densityDpi: Int,
    val refreshRateHz: Float,
) {
    fun formatDisplayText(): String = buildString {
        appendLine("方向：$directionLabel   耗时：${durationMs} ms   采样：$sampleCount 帧")
        appendLine("净位移 Y：${fmt(dyDp)} dp (${fmtInt(dyPx)} px) | X：${fmt(dxDp)} dp")
        appendLine("轨迹总长：${fmt(pathDp)} dp (${fmtInt(pathPx)} px)")
        appendLine("平均速度 Y：${fmtInt(avgSpeedYDpPerSec)} dp/s | 合速度：${fmtInt(avgSpeedTotalDpPerSec)} dp/s")
        appendLine("峰值速度 Y：${fmtInt(peakSpeedYDpPerSec)} dp/s (${fmtInt(peakSpeedYPxPerSec)} px/s)")
        appendLine("合峰值速度：${fmtInt(peakSpeedTotalDpPerSec)} dp/s | 离手 Y：${fmtInt(releaseSpeedYDpPerSec)} dp/s")
        appendLine(
            "帧瞬时 Y：P50 ${fmtInt(frameSpeedP50DpPerSec)} / P90 ${fmtInt(frameSpeedP90DpPerSec)} / Max ${fmtInt(frameSpeedMaxDpPerSec)} dp/s",
        )
        appendLine(
            "旋钮模拟：$simulatedKnobSteps 格 · 快滑限幅：${if (triggeredFastSwipe) "已触发" else "未触发"}",
        )
        append("屏幕：density=${fmt2(density)} (${densityDpi}dpi) · ${fmtInt(refreshRateHz)}Hz")
    }

    fun formatCopyText(index: Int? = null): String = buildString {
        val header = if (index != null) "#$index 滑动测速记录" else "滑动测速记录"
        appendLine("[$header]")
        appendLine("direction=$directionLabel")
        appendLine("durationMs=$durationMs, sampleCount=$sampleCount")
        appendLine("dx=${fmt(dxDp)}dp(${fmtInt(dxPx)}px), dy=${fmt(dyDp)}dp(${fmtInt(dyPx)}px), path=${fmt(pathDp)}dp(${fmtInt(pathPx)}px)")
        appendLine("avgSpeedY=${fmtInt(avgSpeedYDpPerSec)}dp/s(${fmtInt(avgSpeedYPxPerSec)}px/s), avgSpeedTotal=${fmtInt(avgSpeedTotalDpPerSec)}dp/s")
        appendLine("peakSpeedY=${fmtInt(peakSpeedYDpPerSec)}dp/s(${fmtInt(peakSpeedYPxPerSec)}px/s), peakSpeedTotal=${fmtInt(peakSpeedTotalDpPerSec)}dp/s")
        appendLine("releaseSpeedY=${fmtInt(releaseSpeedYDpPerSec)}dp/s(${fmtInt(releaseSpeedYPxPerSec)}px/s)")
        appendLine("frameSpeedY_dp_s: P50=${fmtInt(frameSpeedP50DpPerSec)}, P90=${fmtInt(frameSpeedP90DpPerSec)}, Max=${fmtInt(frameSpeedMaxDpPerSec)}")
        appendLine("knobSim: steps=$simulatedKnobSteps, fastSwipeTriggered=$triggeredFastSwipe")
        append("screen: density=${fmt2(density)}, dpi=$densityDpi, refreshRate=${fmtInt(refreshRateHz)}Hz")
    }

    companion object {
        fun resolveDirection(dxPx: Float, dyPx: Float, totalPathPx: Float, density: Float): String {
            val tapThreshold = 8f * density.coerceAtLeast(1f)
            if (totalPathPx < tapThreshold) return "轻点"
            return if (abs(dyPx) >= abs(dxPx)) {
                if (dyPx < 0f) "上滑" else "下滑"
            } else {
                if (dxPx < 0f) "左滑" else "右滑"
            }
        }

        fun percentile(sortedValues: List<Float>, p: Float): Float {
            if (sortedValues.isEmpty()) return 0f
            val idx = ((sortedValues.size - 1) * p.coerceIn(0f, 1f)).toInt()
            return sortedValues[idx]
        }

        private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)
        private fun fmt2(v: Float): String = String.format(Locale.US, "%.2f", v)
        private fun fmtInt(v: Float): String = String.format(Locale.US, "%.0f", v)
    }
}
