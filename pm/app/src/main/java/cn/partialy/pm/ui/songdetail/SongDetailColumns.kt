package cn.partialy.pm.ui.songdetail

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics

internal class SongDetailColumnsHost(
    val root: View,
    private val applyInsetsImpl: (topPx: Int, leftPx: Int, rightPx: Int, bottomPx: Int) -> Unit,
    private val currentOffsetImpl: () -> Int,
) {
    fun applyContentInsets(topPx: Int, leftPx: Int, rightPx: Int, bottomPx: Int) =
        applyInsetsImpl(topPx, leftPx, rightPx, bottomPx)

    fun currentScrollOffset(): Int = currentOffsetImpl()
}

/**
 * 歌曲详情共享自适应两栏容器：
 * - 横屏窗口高度 >= 500dp、内容实测宽 >= 720dp：左右分栏，两栏独立滚动；
 * - 窄屏或非横屏：单个 NestedScrollView 承载整页滚动；
 * - 滚动容器默认 clipToPadding=false，便于顶部内容滑入范式一磨砂顶栏下方。
 */
internal fun createSongDetailColumns(
    context: Context,
    primary: View,
    secondary: View,
    primaryWeight: Float = 0.45f,
    onScrollChanged: ((offsetPx: Int) -> Unit)? = null,
): SongDetailColumnsHost {
    val res = context.resources
    val minSplitWidthPx = res.getDimensionPixelSize(R.dimen.song_detail_split_min_width)
    val halfGapPx = res.getDimensionPixelSize(R.dimen.song_detail_column_gap) / 2
    val dividerWidthPx = res.getDimensionPixelSize(R.dimen.song_detail_column_divider_width)
    val safePrimaryWeight = primaryWeight.coerceIn(0.2f, 0.8f)

    var splitMode = false
    var insetTop = 0
    var insetLeft = 0
    var insetRight = 0
    var insetBottom = 0

    lateinit var singleScroll: NestedScrollView
    lateinit var primaryScroll: NestedScrollView
    lateinit var secondaryScroll: NestedScrollView
    lateinit var splitRow: LinearLayout

    fun currentOffset(): Int = if (splitMode) {
        maxOf(primaryScroll.scrollY, secondaryScroll.scrollY).coerceAtLeast(0)
    } else {
        singleScroll.scrollY.coerceAtLeast(0)
    }

    val notifyScroll = NestedScrollView.OnScrollChangeListener { _, _, _, _, _ ->
        onScrollChanged?.invoke(currentOffset())
    }

    singleScroll = NestedScrollView(context).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        isFillViewport = true
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        setOnScrollChangeListener(notifyScroll)
    }
    val singleStack = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    singleScroll.addView(singleStack, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    primaryScroll = NestedScrollView(context).apply {
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        setOnScrollChangeListener(notifyScroll)
    }
    val divider = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dividerWidthPx, MATCH_PARENT)
        setBackgroundResource(R.color.search_hairline)
    }
    secondaryScroll = NestedScrollView(context).apply {
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        setOnScrollChangeListener(notifyScroll)
    }
    splitRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        addView(primaryScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, safePrimaryWeight))
        addView(divider)
        addView(secondaryScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f - safePrimaryWeight))
        isVisible = false
    }

    fun applyScrollPaddings() {
        singleScroll.updatePadding(left = insetLeft, top = insetTop, right = insetRight, bottom = insetBottom)
        primaryScroll.updatePadding(left = insetLeft, top = insetTop, right = halfGapPx, bottom = insetBottom)
        secondaryScroll.updatePadding(left = halfGapPx, top = insetTop, right = insetRight, bottom = insetBottom)
    }

    fun attachChild(parent: ViewGroup, child: View) {
        val previous = child.layoutParams
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        if (previous is ViewGroup.MarginLayoutParams) {
            lp.setMargins(previous.leftMargin, previous.topMargin, previous.rightMargin, previous.bottomMargin)
            lp.marginStart = previous.marginStart
            lp.marginEnd = previous.marginEnd
        }
        (child.parent as? ViewGroup)?.removeView(child)
        parent.addView(child, lp)
    }

    lateinit var root: LinearLayout

    fun syncLayout() {
        val widthPx = root.width - root.paddingStart - root.paddingEnd
        val shouldSplit = PmAdaptiveMetrics.isLandscape(context) &&
            widthPx >= minSplitWidthPx && root.height > 0 &&
            res.configuration.screenHeightDp >= 500
        if (shouldSplit == splitMode) return
        splitMode = shouldSplit
        if (splitMode) {
            singleScroll.isVisible = false
            splitRow.isVisible = true
            attachChild(primaryScroll, primary)
            attachChild(secondaryScroll, secondary)
        } else {
            splitRow.isVisible = false
            singleScroll.isVisible = true
            attachChild(singleStack, primary)
            attachChild(singleStack, secondary)
        }
        onScrollChanged?.invoke(currentOffset())
    }

    root = object : LinearLayout(context) {
        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            syncLayout()
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        addView(singleScroll)
        addView(splitRow)
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncLayout() }
    }

    attachChild(singleStack, primary)
    attachChild(singleStack, secondary)
    return SongDetailColumnsHost(
        root = root,
        applyInsetsImpl = { topPx, leftPx, rightPx, bottomPx ->
            insetTop = topPx
            insetLeft = leftPx
            insetRight = rightPx
            insetBottom = bottomPx
            applyScrollPaddings()
        },
        currentOffsetImpl = ::currentOffset,
    )
}
