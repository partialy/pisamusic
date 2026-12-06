package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.roundToInt

/**
 * PM 范式二通用独立滚动列表（对齐 UI_DESIGN_SPEC.md §3.2 & §5.1 / §5.3）。
 *
 * - 列表位于顶端（<= 4dp）时零羽化、零分割线，完全融于淡蓝白背景。
 * - 滚离顶端（> 4dp）时，顶部按当前「外观设置 → 边缘羽化 / 羽化程度（10–40dp）」渐隐收口；
 *   底缘始终不启用淡出，避免影响底部悬浮 MiniPlayer 视觉。
 */
open class PmTopFadingRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : RecyclerView(context, attrs, defStyleAttr) {

    private var edgeFeatherEnabled: Boolean = true
    private var featherHeightDp: Int = SettingsPrefs.DEFAULT_HEADER_FEATHER_DP

    init {
        setWillNotDraw(false)
        if (!isInEditMode) {
            applyAppearanceFromPrefs()
        } else {
            applyFeatherMetrics()
        }
    }

    /** 从「外观设置」热同步边缘羽化开关与 10–40dp 羽化程度。 */
    fun applyAppearanceFromPrefs() {
        edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(context)
        featherHeightDp = SettingsPrefs.getHeaderFeatherHeightDp(context)
        applyFeatherMetrics()
    }

    private fun applyFeatherMetrics() {
        isVerticalFadingEdgeEnabled = edgeFeatherEnabled
        val lengthPx = if (edgeFeatherEnabled) {
            (featherHeightDp * resources.displayMetrics.density).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        setFadingEdgeLength(lengthPx)
        invalidate()
    }

    override fun isPaddingOffsetRequired(): Boolean =
        PmFadingEdgePaddingPolicy.isPaddingOffsetRequired(clipToPadding)

    override fun getTopPaddingOffset(): Int =
        PmFadingEdgePaddingPolicy.resolveTopPaddingOffset(clipToPadding, paddingTop)

    override fun getBottomPaddingOffset(): Int =
        PmFadingEdgePaddingPolicy.resolveBottomPaddingOffset(clipToPadding, paddingBottom)

    override fun getLeftPaddingOffset(): Int =
        PmFadingEdgePaddingPolicy.resolveLeftPaddingOffset(clipToPadding, paddingLeft)

    override fun getRightPaddingOffset(): Int =
        PmFadingEdgePaddingPolicy.resolveRightPaddingOffset(clipToPadding, paddingRight)

    override fun getTopFadingEdgeStrength(): Float {
        if (!edgeFeatherEnabled) return 0f
        val scrollOffset = computeVerticalScrollOffset().toFloat()
        return SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(
            scrollYPx = scrollOffset,
            density = resources.displayMetrics.density,
        )
    }

    override fun getBottomFadingEdgeStrength(): Float = 0f
}
