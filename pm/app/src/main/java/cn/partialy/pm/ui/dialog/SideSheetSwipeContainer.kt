package cn.partialy.pm.ui.dialog

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import kotlin.math.abs

/** 抽屉与侧拉栏共用的右滑关闭手势。 */
internal open class SideSheetSwipeContainer(
    context: Context,
    var swipeEnabledProvider: () -> Boolean = { false },
    var onDragProgress: ((Float) -> Unit)? = null,
    var onDismissRequested: (() -> Unit)? = null,
    var onCancelDrag: (() -> Unit)? = null,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val screenLocation = IntArray(2)
    private var downX = 0f
    private var downY = 0f
    private var dragOriginX = 0f
    private var startTranslationX = 0f
    private var dragging = false
    private var horizontalChildUnderDown: Boolean? = null
    private var velocityTracker: VelocityTracker? = null

    protected open val dismissVelocityPxPerSec: Float get() = 900f
    protected open val followDragAfterTouchSlop: Boolean get() = false
    protected open val limitDragToWidth: Boolean get() = false

    protected fun resetSwipeGesture() {
        val wasDragging = dragging
        dragging = false
        horizontalChildUnderDown = null
        velocityTracker?.recycle()
        velocityTracker = null
        if (wasDragging) parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun onDetachedFromWindow() {
        resetSwipeGesture()
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!swipeEnabledProvider()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetSwipeGesture()
                downX = event.rawX
                downY = event.rawY
                velocityTracker = VelocityTracker.obtain()
                trackScreenMovement(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (tryStartSwipe(event)) return true
                trackScreenMovement(event)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetSwipeGesture()
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) {
            if (event.actionMasked != MotionEvent.ACTION_MOVE || !swipeEnabledProvider() || !tryStartSwipe(event)) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    resetSwipeGesture()
                }
                return super.onTouchEvent(event)
            }
            // 起点在外壳空白处时，取消外壳已收到的点击手势。
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(cancel)
            cancel.recycle()
        }
        trackScreenMovement(event)
        val widthPx = width.coerceAtLeast(1).toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val offset = (startTranslationX + event.rawX - dragOriginX).coerceAtLeast(0f)
                translationX = if (limitDragToWidth) offset.coerceAtMost(widthPx) else offset
                onDragProgress?.invoke((translationX / widthPx).coerceIn(0f, 1f))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.computeCurrentVelocity(1000)
                val velocityX = velocityTracker?.xVelocity ?: 0f
                val shouldDismiss = event.actionMasked == MotionEvent.ACTION_UP &&
                    (translationX > widthPx * 0.28f || velocityX > dismissVelocityPxPerSec)
                resetSwipeGesture()
                if (shouldDismiss) onDismissRequested?.invoke() else settleSwipeBack()
                return true
            }
        }
        return true
    }

    protected open fun settleSwipeBack() {
        animate().translationX(0f).setDuration(200L).setInterpolator(SETTLE_INTERPOLATOR).start()
        onCancelDrag?.invoke()
    }

    private fun tryStartSwipe(event: MotionEvent): Boolean {
        if (velocityTracker == null) return false
        val dx = event.rawX - downX
        if (dx <= touchSlop || dx <= abs(event.rawY - downY) * 1.35f) return false
        val childHandlesSwipe = horizontalChildUnderDown
            ?: hasHorizontalScrollableUnder(this, downX, downY).also { horizontalChildUnderDown = it }
        if (childHandlesSwipe) return false

        dragOriginX = if (followDragAfterTouchSlop) event.rawX else downX
        startTranslationX = if (followDragAfterTouchSlop) translationX else 0f
        dragging = true
        animate().cancel()
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    private fun trackScreenMovement(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        // 抽屉随手指平移，局部坐标会抵消手指位移。速度统一用窗口坐标。
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y
        event.offsetLocation(offsetX, offsetY)
        try {
            tracker.addMovement(event)
        } finally {
            event.offsetLocation(-offsetX, -offsetY)
        }
    }

    private fun hasHorizontalScrollableUnder(view: View, rawX: Float, rawY: Float): Boolean {
        if (view !== this) {
            view.getLocationOnScreen(screenLocation)
            if (rawX < screenLocation[0] || rawX > screenLocation[0] + view.width ||
                rawY < screenLocation[1] || rawY > screenLocation[1] + view.height
            ) return false
            if (view is SeekBar || view is HorizontalScrollView || view.canScrollHorizontally(-1) ||
                view.javaClass.simpleName.contains("SpeedScale", ignoreCase = true)
            ) return true
        }
        if (view is ViewGroup) {
            for (index in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(index)
                if (child.visibility == View.VISIBLE && hasHorizontalScrollableUnder(child, rawX, rawY)) return true
            }
        }
        return false
    }

    private companion object {
        val SETTLE_INTERPOLATOR = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }
}
