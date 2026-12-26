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
    val secondaryBaseline: Float? = null,
    val secondaryTop: Float? = null,
    val secondaryBottom: Float? = null,
) {
    companion object {
        const val SECONDARY_FONT_RATIO = 0.75f

        /** 计算紧凑的双行垂直间距。 */
        fun secondaryGapPx(primaryTextSizePx: Float, density: Float): Float =
            max(2f * density, primaryTextSizePx * 0.14f)

        /** 保留旧版 4dp 文字上边距锚点；顶部空间不足时裁切而不移动基线，双行时仅向下扩展窗口高度。 */
        fun calculate(
            yDp: Int,
            density: Float,
            ascent: Float,
            descent: Float,
            insets: LyricVisualInsets,
            transition: Boolean,
            screenHeight: Int,
            availableTop: Int = 0,
            secondaryAscent: Float? = null,
            secondaryDescent: Float? = null,
            secondaryGapPx: Float = 0f,
        ): StatusBarLyricMetrics {
            val anchorBaseline = yDp * density + 4f * density - ascent
            val travel = if (transition) StatusBarLineTransition.TRAVEL_DP * density else 0f
            val top = anchorBaseline + ascent - 4f * density - insets.top - travel
            val anchorSecondaryBaseline = if (secondaryAscent != null && secondaryDescent != null) {
                anchorBaseline + descent + secondaryGapPx - secondaryAscent
            } else {
                null
            }
            val contentBottom = if (anchorSecondaryBaseline != null && secondaryDescent != null) {
                anchorSecondaryBaseline + secondaryDescent
            } else {
                anchorBaseline + descent
            }
            val bottom = contentBottom + 4f * density + insets.bottom + travel
            val limit = (screenHeight - 1).coerceAtLeast(availableTop)
            val y = floor(top).toInt().coerceIn(availableTop, limit)
            val h = (ceil(bottom).toInt() - y).coerceIn(1, max(1, screenHeight - y))
            val baseline = anchorBaseline - y
            val secondaryBaseline = anchorSecondaryBaseline?.minus(y)
            return StatusBarLyricMetrics(
                windowY = y,
                height = h,
                baseline = baseline,
                textTop = baseline + ascent,
                textBottom = baseline + descent,
                secondaryBaseline = secondaryBaseline,
                secondaryTop = if (secondaryBaseline != null && secondaryAscent != null) secondaryBaseline + secondaryAscent else null,
                secondaryBottom = if (secondaryBaseline != null && secondaryDescent != null) secondaryBaseline + secondaryDescent else null,
            )
        }
    }
}
