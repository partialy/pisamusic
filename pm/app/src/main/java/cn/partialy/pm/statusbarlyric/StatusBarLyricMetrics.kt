package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.ui.player.lyricstyle.LyricVisualInsets
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

internal data class StatusBarLyricMetrics(
    val windowY: Int,
    val height: Int,
    val baseline: Float,
    val textTop: Float,
    val textBottom: Float,
) {
    companion object {
        /** 保留旧版 4dp 文字上边距锚点；顶部空间不足时裁切而不移动基线。 */
        fun calculate(yDp: Int, density: Float, ascent: Float, descent: Float,
            insets: LyricVisualInsets, transition: Boolean, screenHeight: Int,
            availableTop: Int = 0): StatusBarLyricMetrics {
            val anchorBaseline = yDp * density + 4f * density - ascent
            val travel = if (transition) StatusBarLineTransition.TRAVEL_DP * density else 0f
            val top = anchorBaseline + ascent - 4f * density - insets.top - travel
            val bottom = anchorBaseline + descent + 4f * density + insets.bottom + travel
            val limit = (screenHeight - 1).coerceAtLeast(availableTop)
            val y = floor(top).toInt().coerceIn(availableTop, limit)
            val h = (ceil(bottom).toInt() - y).coerceIn(1, max(1, screenHeight - y))
            val baseline = anchorBaseline - y
            return StatusBarLyricMetrics(y, h, baseline, baseline + ascent, baseline + descent)
        }
    }
}
