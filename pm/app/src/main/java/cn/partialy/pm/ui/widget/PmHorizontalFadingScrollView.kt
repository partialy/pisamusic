package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.HorizontalScrollView
import kotlin.math.roundToInt

/**
 * 支持横向硬件边缘羽化（溢出自动淡出、到达边界自动消失）且防外层 ViewPager2 拦截的水平滚动容器。
 */
open class PmHorizontalFadingScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : HorizontalScrollView(context, attrs, defStyleAttr) {

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength((DEFAULT_FADING_LENGTH_DP * resources.displayMetrics.density).roundToInt())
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

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && canScrollHorizontally()) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (canScrollHorizontally()) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun canScrollHorizontally(): Boolean = canScrollHorizontally(-1) || canScrollHorizontally(1)

    private companion object {
        const val DEFAULT_FADING_LENGTH_DP = 22f
    }
}
