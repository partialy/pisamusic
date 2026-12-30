package cn.partialy.pm.ui.navigation

import android.content.Context
import android.graphics.Outline
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 宿主内二级 Fragment 容器外壳：
 * - 手机/竖屏模式（drawerMode = false）：零开销全屏透传；
 * - 大屏横屏模式（drawerMode = true）：右侧 430dp（最大窗口 90%）圆角抽屉，支持右滑关闭与右侧安全区消费。
 */
internal class TabletSecondaryDrawerHostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 20f * density
    private val drawerElevationPx = 12f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val dismissVelocityPxPerSec = 720f * density

    private var drawerMode = false
    private var lastMeasuredDrawerWidthPx = 0
    private var downX = 0f
    private var downY = 0f
    private var dragStartTranslationX = 0f
    private var dragging = false
    private var velocityTracker: VelocityTracker? = null

    private val drawerOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            // 右侧圆角延伸至容器外，确保右边缘紧贴屏幕边缘。
            outline.setRoundRect(
                0,
                0,
                view.width + cornerRadiusPx.roundToInt(),
                view.height,
                cornerRadiusPx,
            )
        }
    }

    var swipeEnabledProvider: () -> Boolean = { false }
    var onDragProgress: ((Float) -> Unit)? = null
    var onSwipeDismissRequested: (() -> Unit)? = null
    var onSwipeCancel: (() -> Unit)? = null

    fun setDrawerMode(enabled: Boolean) {
        if (drawerMode == enabled && layoutParams != null) {
            applyLayoutGravity(enabled)
            return
        }
        drawerMode = enabled
        dragging = false
        recycleVelocityTracker()
        translationX = 0f
        lastMeasuredDrawerWidthPx = 0

        if (enabled) {
            setBackgroundResource(R.color.home_page_bg)
            outlineProvider = drawerOutlineProvider
            clipToOutline = true
            elevation = drawerElevationPx
            isClickable = true
        } else {
            background = null
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = false
            elevation = 0f
            isClickable = false
            if (paddingRight != 0) {
                updatePadding(right = 0)
            }
        }
        applyLayoutGravity(enabled)
        requestLayout()
        invalidateOutline()
    }

    fun resolveDrawerWidthPx(parentWidthFallback: Int): Int {
        if (!drawerMode) {
            return width.takeIf { it > 0 } ?: parentWidthFallback
        }
        val parentWidth = (parent as? View)?.width?.takeIf { it > 0 }
            ?: parentWidthFallback.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        return PmAdaptiveMetrics.computeActivityDrawerWidthPx(parentWidth, density)
    }

    private fun applyLayoutGravity(enabled: Boolean) {
        val lp = layoutParams as? LayoutParams ?: return
        val desiredWidth = if (enabled) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
        val desiredGravity = if (enabled) Gravity.END else Gravity.NO_GRAVITY
        if (lp.width != desiredWidth ||
            lp.height != LayoutParams.MATCH_PARENT ||
            lp.gravity != desiredGravity
        ) {
            lp.width = desiredWidth
            lp.height = LayoutParams.MATCH_PARENT
            lp.gravity = desiredGravity
            layoutParams = lp
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!drawerMode) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
            .takeIf { it > 0 }
            ?: (parent as? View)?.width?.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val drawerWidth = PmAdaptiveMetrics.computeActivityDrawerWidthPx(availableWidth, density)
        lastMeasuredDrawerWidthPx = drawerWidth
        val drawerWidthSpec = MeasureSpec.makeMeasureSpec(drawerWidth, MeasureSpec.EXACTLY)
        super.onMeasure(drawerWidthSpec, heightMeasureSpec)
    }

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (!drawerMode) {
            return super.dispatchApplyWindowInsets(insets)
        }
        val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
        val safeInsets = compat.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        if (safeInsets.right != paddingRight) {
            updatePadding(right = safeInsets.right)
        }
        // 在抽屉外壳统一消费水平安全区，避免右侧挖孔二次叠加或左侧挖孔误推抽屉内容。
        val childInsets = if (safeInsets.left > 0 || safeInsets.right > 0) {
            compat.inset(safeInsets.left, 0, safeInsets.right, 0)
        } else {
            compat
        }
        val childPlatformInsets = childInsets.toWindowInsets() ?: insets
        for (i in 0 until childCount) {
            getChildAt(i).dispatchApplyWindowInsets(childPlatformInsets)
        }
        return insets
    }

    override fun onDetachedFromWindow() {
        dragging = false
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!drawerMode || !swipeEnabledProvider()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragStartTranslationX = translationX
                dragging = false
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (dx > touchSlop && dx > abs(dy) * 1.35f) {
                    if (!hasHorizontalScrollableUnder(this, ev.rawX, ev.rawY)) {
                        downX = ev.rawX
                        dragStartTranslationX = translationX
                        dragging = true
                        animate().cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                recycleVelocityTracker()
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!drawerMode || !dragging) return super.onTouchEvent(event)
        velocityTracker?.addMovement(event)
        val widthF = (width.takeIf { it > 0 } ?: lastMeasuredDrawerWidthPx).coerceAtLeast(1).toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val tx = (dragStartTranslationX + (event.rawX - downX)).coerceIn(0f, widthF)
                translationX = tx
                onDragProgress?.invoke((tx / widthF).coerceIn(0f, 1f))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                recycleVelocityTracker()
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)

                val shouldDismiss = event.actionMasked == MotionEvent.ACTION_UP &&
                    (translationX > widthF * DISMISS_DISTANCE_RATIO || vx > dismissVelocityPxPerSec)
                if (shouldDismiss) {
                    onSwipeDismissRequested?.invoke()
                } else {
                    onSwipeCancel?.invoke()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hasHorizontalScrollableUnder(view: View, rawX: Float, rawY: Float): Boolean {
        if (view !== this) {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            if (rawX < loc[0] || rawX > loc[0] + view.width || rawY < loc[1] || rawY > loc[1] + view.height) {
                return false
            }
            if (view is SeekBar || view is HorizontalScrollView) {
                return true
            }
            // 向右滑关闭对应内容向左滚动（canScrollHorizontally(-1)）
            if (view.canScrollHorizontally(-1)) {
                return true
            }
            if (view.javaClass.simpleName.contains("SpeedScale", ignoreCase = true)) {
                return true
            }
        }
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility == View.VISIBLE && hasHorizontalScrollableUnder(child, rawX, rawY)) {
                    return true
                }
            }
        }
        return false
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private companion object {
        const val DISMISS_DISTANCE_RATIO = 0.28f
    }
}
