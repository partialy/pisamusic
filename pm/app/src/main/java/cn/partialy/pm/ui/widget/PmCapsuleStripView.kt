package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import kotlin.math.roundToInt

/**
 * 通用横滑胶囊条单项模型。
 */
data class PmCapsuleItem(
    val id: String,
    val label: String,
    @ColorInt val dotColor: Int? = null,
    val contentDescription: String? = null,
)

/**
 * 通用横滑胶囊条样式配置，默认对齐「首页-歌单 / 所有分类」30dp 无框胶囊规范，
 * 同时内置「我的页面」28dp 常态与吸顶态预设。
 */
data class PmCapsuleStyle(
    val heightDp: Float = 30f,
    val horizontalPaddingDp: Float = 12f,
    val itemSpacingDp: Float = 6f,
    val textSizeSp: Float = 12f,
    val dotSizeDp: Float = 6f,
    val dotGapDp: Float = 5f,
    @DrawableRes val activeBackgroundRes: Int = R.drawable.bg_playlist_cat_anchor_active,
    @DrawableRes val inactiveBackgroundRes: Int = R.drawable.bg_playlist_cat_anchor_inactive,
    @ColorRes val activeTextColorRes: Int = R.color.playlist_cat_anchor_active_text,
    @ColorRes val inactiveTextColorRes: Int = R.color.playlist_cat_anchor_inactive_text,
) {
    internal fun hasSameLayoutMetrics(other: PmCapsuleStyle): Boolean =
        heightDp == other.heightDp &&
            horizontalPaddingDp == other.horizontalPaddingDp &&
            itemSpacingDp == other.itemSpacingDp &&
            textSizeSp == other.textSizeSp &&
            dotSizeDp == other.dotSizeDp &&
            dotGapDp == other.dotGapDp

    companion object {
        val DEFAULT = PmCapsuleStyle()

        val MINE_NORMAL = PmCapsuleStyle(
            heightDp = 28f,
            horizontalPaddingDp = 11f,
            itemSpacingDp = 7f,
            textSizeSp = 11.5f,
            dotSizeDp = 6f,
            dotGapDp = 5f,
            activeBackgroundRes = R.drawable.bg_mine_refreshed_source_pill_active,
            inactiveBackgroundRes = R.drawable.bg_mine_refreshed_source_pill_inactive,
            activeTextColorRes = R.color.mine_refreshed_canvas_bg,
            inactiveTextColorRes = R.color.mine_refreshed_text_secondary,
        )

        val MINE_STUCK = MINE_NORMAL.copy(
            inactiveBackgroundRes = R.drawable.bg_mine_refreshed_source_pill_stuck,
        )
    }
}

/**
 * 通用横滑单选胶囊条（支持可选彩色圆点、左右边缘硬件羽化、防 ViewPager2 手势冲突、选中自动平滑居中）。
 * 适用于搜索页音源选择、首页歌单音源、所有分类分组锚点、我的页面歌单来源筛选等场景。
 */
class PmCapsuleStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : PmHorizontalFadingScrollView(context, attrs, defStyleAttr) {

    private class PillViews(
        val root: LinearLayout,
        val dot: View,
        val label: TextView,
    )

    private val rowContainer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val pillMap = linkedMapOf<String, PillViews>()
    private var currentItems: List<PmCapsuleItem> = emptyList()
    private var selectedId: String? = null
    private var style: PmCapsuleStyle = PmCapsuleStyle.DEFAULT

    var onItemClick: ((PmCapsuleItem) -> Unit)? = null

    init {
        clipToPadding = false
        addView(
            rowContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
        )
    }

    fun currentSelectedId(): String? = selectedId

    fun setStyle(newStyle: PmCapsuleStyle) {
        if (style == newStyle) return
        val metricsChanged = !style.hasSameLayoutMetrics(newStyle)
        style = newStyle
        if (currentItems.isEmpty()) return
        if (metricsChanged) {
            rebuildPills(currentItems)
        }
        applySelectionStyles()
    }

    fun submitItems(
        items: List<PmCapsuleItem>,
        selectedId: String? = this.selectedId,
        scrollToSelected: Boolean = false,
        animateScroll: Boolean = true,
    ) {
        if (currentItems != items) {
            currentItems = items
            rebuildPills(items)
        }
        this.selectedId = selectedId
        applySelectionStyles()
        if (scrollToSelected && selectedId != null) {
            scrollToItem(selectedId, animate = animateScroll)
        }
    }

    fun setSelectedId(
        id: String?,
        scrollToSelected: Boolean = true,
        animateScroll: Boolean = true,
    ) {
        val changed = selectedId != id
        selectedId = id
        if (changed) {
            applySelectionStyles()
        }
        if (scrollToSelected && id != null) {
            scrollToItem(id, animate = animateScroll)
        }
    }

    private fun rebuildPills(items: List<PmCapsuleItem>) {
        rowContainer.removeAllViews()
        pillMap.clear()
        if (items.isEmpty()) return

        val heightPx = dp(style.heightDp)
        val padHPx = dp(style.horizontalPaddingDp)
        val spacingPx = dp(style.itemSpacingDp)
        val dotSizePx = dp(style.dotSizeDp)
        val dotGapPx = dp(style.dotGapDp)

        items.forEachIndexed { index, item ->
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                contentDescription = item.contentDescription ?: item.label
                setPaddingRelative(padHPx, 0, padHPx, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx,
                ).apply {
                    marginEnd = if (index == items.lastIndex) 0 else spacingPx
                }
            }

            val dotView = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dotSizePx, dotSizePx).apply {
                    marginEnd = dotGapPx
                }
                val color = item.dotColor
                if (color != null) {
                    isVisible = true
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                    }
                } else {
                    isVisible = false
                }
            }

            val labelView = TextView(context).apply {
                text = item.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSizeSp)
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }

            pill.addView(dotView)
            pill.addView(labelView)
            pill.setOnClickListener { onItemClick?.invoke(item) }

            pillMap[item.id] = PillViews(pill, dotView, labelView)
            rowContainer.addView(pill)
        }
    }

    private fun applySelectionStyles() {
        val activeTextColor = ContextCompat.getColor(context, style.activeTextColorRes)
        val inactiveTextColor = ContextCompat.getColor(context, style.inactiveTextColorRes)
        val padHPx = dp(style.horizontalPaddingDp)

        pillMap.forEach { (id, views) ->
            val active = id == selectedId
            views.root.isSelected = active
            views.root.setBackgroundResource(
                if (active) style.activeBackgroundRes else style.inactiveBackgroundRes,
            )
            views.root.setPaddingRelative(padHPx, 0, padHPx, 0)
            views.label.setTextColor(if (active) activeTextColor else inactiveTextColor)
        }
    }

    private fun scrollToItem(id: String, animate: Boolean) {
        val target = pillMap[id]?.root ?: return
        post {
            if (!isAttachedToWindow) return@post
            val targetX = (target.left + target.width / 2 - width / 2).coerceAtLeast(0)
            if (animate) {
                smoothScrollTo(targetX, 0)
            } else {
                scrollTo(targetX, 0)
            }
        }
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
}
