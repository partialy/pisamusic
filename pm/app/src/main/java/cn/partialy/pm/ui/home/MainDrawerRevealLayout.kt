package cn.partialy.pm.ui.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import kotlin.math.abs

/** 用同一个展开进度驱动主页面、底层侧栏和双向手势。 */
class MainDrawerRevealLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var canSwipeOpen: () -> Boolean = { false }
    /** 额外起点区域，参数为 ACTION_DOWN 的屏幕坐标；不改变原顶栏手势。 */
    var canSwipeOpenFromContent: (Float, Float) -> Boolean = { _, _ -> false }
    var onDrawerActiveChanged: (Boolean) -> Unit = {}
    var statusBarInsetTop: Int = 0
    var isDrawerActive: Boolean = false
        private set

    private lateinit var panel: ViewGroup
    private lateinit var stage: View
    private lateinit var page: ViewGroup
    private lateinit var closeArea: View

    private val density = resources.displayMetrics.density
    private val headerHeight = resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
    private val openSwipeWidth = resources.getDimensionPixelSize(R.dimen.main_drawer_header_actions_width)
    private val basePanelLeftMargin = resources.getDimensionPixelSize(R.dimen.main_drawer_content_inset)
    private val configuration = ViewConfiguration.get(context)
    private val touchSlop = configuration.scaledTouchSlop
    private val peek = 42f * density
    private val stageCornerRadius = 20f * density
    private val settleInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val isWideLandscape: Boolean
        get() = PmAdaptiveMetrics.isWideLandscape(width, height, density)
    private val activeMinScale: Float
        get() = if (isWideLandscape) MIN_SCALE_WIDE else MIN_SCALE
    private val travel: Float
        get() = if (isWideLandscape) {
            val drawerW = PmAdaptiveMetrics.computeWideDrawerWidthPx(width, density)
            (drawerW - width * (1f - MIN_SCALE_WIDE) / 2f).coerceAtLeast(1f)
        } else {
            (width * (1f + MIN_SCALE) / 2f - peek).coerceAtLeast(1f)
        }

    private var progress = 0f
    private var targetOpen = false
    private var animator: ValueAnimator? = null
    private val isOpenAndIdle: Boolean
        get() = progress == 1f && animator == null && !dragging

    private var velocityTracker: VelocityTracker? = null
    private var pointerId = INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var dragStartX = 0f
    private var dragStartProgress = 0f
    private var dragStartTargetOpen = false
    private var dragging = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        panel = findViewById(R.id.mainDrawerPanel)
        stage = findViewById(R.id.mainDrawerStage)
        page = findViewById(R.id.mainDrawerPage)
        closeArea = findViewById(R.id.mainDrawerCloseArea)
        closeArea.setOnClickListener { close() }
        ViewCompat.setAccessibilityPaneTitle(panel, context.getString(R.string.drawer_accessibility_title))
        stage.clipToOutline = true
        stage.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (progress == 0f) {
                    outline.setRect(0, 0, view.width, view.height)
                } else {
                    val radius = stageCornerRadius * progress / view.scaleX
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
        }
        updateAccessibility()
    }

    fun open() {
        resetGesture()
        settle(open = true)
    }

    fun close() {
        if (!isDrawerActive) return
        resetGesture()
        settle(open = false)
    }

    fun closeImmediately() {
        if (!isDrawerActive) return
        resetGesture()
        stopAnimation()
        targetOpen = false
        finishSettle(open = false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updatePanelBounds(w, h)
        render(progress)
    }

    private fun updatePanelBounds(w: Int, h: Int) {
        if (!::panel.isInitialized || w <= 0 || h <= 0) return
        val lp = panel.layoutParams as? LayoutParams ?: return
        val wide = PmAdaptiveMetrics.isWideLandscape(w, h, density)
        val desiredWidth = if (wide) PmAdaptiveMetrics.computeWideDrawerWidthPx(w, density) else LayoutParams.MATCH_PARENT
        val desiredLeftMargin = if (wide) 0 else basePanelLeftMargin
        val desiredGravity = if (wide) Gravity.END else Gravity.NO_GRAVITY
        if (lp.width != desiredWidth || lp.leftMargin != desiredLeftMargin || lp.gravity != desiredGravity) {
            lp.width = desiredWidth
            lp.leftMargin = desiredLeftMargin
            lp.gravity = desiredGravity
            panel.layoutParams = lp
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                val gestures = ViewCompat.getRootWindowInsets(this)
                    ?.getInsets(WindowInsetsCompat.Type.systemGestures())
                val insideGestureEdges = event.x >= (gestures?.left ?: 0) &&
                    event.x < width - (gestures?.right ?: 0)
                val insideHeaderArea = event.x >= width - openSwipeWidth &&
                    event.y >= statusBarInsetTop && event.y < statusBarInsetTop + headerHeight
                // 仅在合法手势起点判定一次；后续 MOVE 完全交给现有线性拖动状态机。
                val eligible = insideGestureEdges && (isDrawerActive || (canSwipeOpen() &&
                    (insideHeaderArea || canSwipeOpenFromContent(event.rawX, event.rawY))))
                if (eligible) {
                    pointerId = event.getPointerId(0)
                    downX = event.x
                    downY = event.y
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                }
                return isDrawerActive && !isOpenAndIdle
            }

            MotionEvent.ACTION_MOVE -> return tryStartDrag(event)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return velocityTracker != null || isDrawerActive
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    velocityTracker?.addMovement(event)
                    updateDrag(event)
                } else {
                    tryStartDrag(event)
                }
            }

            MotionEvent.ACTION_UP -> {
                val tracker = velocityTracker
                if (dragging && tracker != null) {
                    updateDrag(event)
                    tracker.addMovement(event)
                    tracker.computeCurrentVelocity(1000, configuration.scaledMaximumFlingVelocity.toFloat())
                    val velocity = tracker.getXVelocity(pointerId)
                    val threshold = 350f * density
                    val open = when {
                        velocity < -threshold -> true
                        velocity > threshold -> false
                        else -> progress >= SETTLE_THRESHOLD
                    }
                    resetGesture()
                    settle(open)
                } else {
                    resetGesture()
                }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                resetGesture()
                if (wasDragging) settle(dragStartTargetOpen)
            }
        }
        return true
    }

    private fun tryStartDrag(event: MotionEvent): Boolean {
        val tracker = velocityTracker ?: return false
        val pointerIndex = event.findPointerIndex(pointerId)
        if (pointerIndex < 0) {
            resetGesture()
            return false
        }
        tracker.addMovement(event)
        val x = event.getX(pointerIndex)
        val dx = x - downX
        val dy = event.getY(pointerIndex) - downY
        if (abs(dx) <= touchSlop && abs(dy) <= touchSlop) return false
        if (abs(dx) <= abs(dy) * 1.15f || (progress == 0f && dx > 0f) ||
            (progress == 1f && dx < 0f)
        ) {
            resetGesture()
            return false
        }

        dragStartProgress = progress
        dragStartTargetOpen = targetOpen
        dragStartX = downX + if (dx < 0f) -touchSlop else touchSlop
        dragging = true
        stopAnimation()
        setActive(true)
        updateAccessibility()
        render(dragStartProgress - (x - dragStartX) / travel)
        return true
    }

    private fun updateDrag(event: MotionEvent) {
        val pointerIndex = event.findPointerIndex(pointerId)
        if (pointerIndex >= 0) {
            render(dragStartProgress - (event.getX(pointerIndex) - dragStartX) / travel)
        }
    }

    private fun resetGesture() {
        dragging = false
        pointerId = INVALID_POINTER_ID
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun settle(open: Boolean) {
        if (targetOpen == open && animator != null) return
        stopAnimation()
        targetOpen = open
        if (open) setActive(true)
        val target = if (open) 1f else 0f
        val remaining = abs(target - progress)
        if (remaining <= 0.001f || !ValueAnimator.areAnimatorsEnabled()) {
            finishSettle(open)
            return
        }

        val animation = ValueAnimator.ofFloat(progress, target).apply {
            duration = (SETTLE_DURATION_MS * remaining.coerceAtLeast(0.45f)).toLong()
            interpolator = settleInterpolator
            addUpdateListener { render(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) {
                        animator = null
                        finishSettle(open)
                    }
                }
            })
        }
        animator = animation
        updateAccessibility()
        animation.start()
    }

    private fun finishSettle(open: Boolean) {
        render(if (open) 1f else 0f)
        if (open) {
            updateAccessibility()
        } else {
            setActive(false)
        }
    }

    private fun render(value: Float) {
        progress = value.coerceIn(0f, 1f)
        val minScale = activeMinScale
        val stageScale = 1f - (1f - minScale) * progress
        stage.scaleX = stageScale
        stage.scaleY = stageScale
        stage.translationX = -travel * progress
        stage.elevation = 12f * density * progress
        stage.invalidateOutline()

        val drawerMinScale = if (isWideLandscape) DRAWER_MIN_SCALE_WIDE else DRAWER_MIN_SCALE
        val panelScale = drawerMinScale + (1f - drawerMinScale) * progress
        panel.scaleX = panelScale
        panel.scaleY = panelScale
    }

    private fun setActive(active: Boolean) {
        if (isDrawerActive == active) return
        isDrawerActive = active
        setBackgroundColor(context.getColor(if (active) R.color.drawer_page_bg else R.color.home_page_bg))
        panel.visibility = if (active) VISIBLE else INVISIBLE
        closeArea.visibility = if (active) VISIBLE else INVISIBLE
        updateAccessibility()
        onDrawerActiveChanged(active)
    }

    private fun updateAccessibility() {
        page.descendantFocusability = if (isDrawerActive) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
        page.importantForAccessibility =
            if (isDrawerActive) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        panel.descendantFocusability = if (isOpenAndIdle) FOCUS_BEFORE_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
        panel.importantForAccessibility =
            if (isOpenAndIdle) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        closeArea.isFocusable = isOpenAndIdle
        closeArea.importantForAccessibility =
            if (isOpenAndIdle) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun stopAnimation() {
        val animation = animator
        animator = null
        animation?.cancel()
    }

    override fun onDetachedFromWindow() {
        resetGesture()
        stopAnimation()
        targetOpen = false
        render(0f)
        setActive(false)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val DRAWER_MIN_SCALE = 0.84f
        const val DRAWER_MIN_SCALE_WIDE = 0.94f
        const val SETTLE_DURATION_MS = 500L
        const val INVALID_POINTER_ID = -1
        const val MIN_SCALE = 0.855f
        const val MIN_SCALE_WIDE = 0.96f
        const val SETTLE_THRESHOLD = 0.42f
    }
}
