package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 横屏全高右侧拉栏弹窗：
 * - 宽度按 `min(screenWidth * 48%, 400dp)` 自适应，高度占满全屏
 * - 自动隐藏顶部 BottomSheet 拖拽抓手并清除原顶部双圆角背景，统一为左圆角右贴边样式
 * - 自动适配状态栏/挖孔/导航栏/输入法安全区，支持右滑手势关闭与平滑滑入/滑出过渡
 */
class PmSideSheetDialog(
    context: Context,
    private val cancelableOutside: Boolean = true,
    private val swipeDismissEnabled: Boolean = cancelableOutside,
    private val wrapInScrollView: Boolean = false,
    private val transparentSurface: Boolean = false,
) : AppCompatDialog(context, R.style.ThemeOverlay_Pm_BottomSheetDialog) {

    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val density = context.resources.displayMetrics.density

    private lateinit var rootFrame: FrameLayout
    private lateinit var dimView: View
    private lateinit var sheetHost: SideSheetSwipeContainer

    private var pendingContentView: View? = null
    private var dismissing = false
    private var entered = false

    init {
        supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(cancelableOutside)
        setCanceledOnTouchOutside(cancelableOutside)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWindow()
        ensureContainer()
        pendingContentView?.let { attachContent(it) }
        pendingContentView = null

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (cancelableOutside) {
                        dismiss()
                    }
                }
            },
        )
    }

    override fun setContentView(view: View) {
        if (::sheetHost.isInitialized) {
            attachContent(view)
        } else {
            pendingContentView = view
        }
    }

    override fun setContentView(layoutResID: Int) {
        setContentView(layoutInflater.inflate(layoutResID, null))
    }

    override fun setContentView(view: View, params: ViewGroup.LayoutParams?) {
        setContentView(view)
    }

    override fun show() {
        dismissing = false
        entered = false
        super.show()
        configureWindow()
        if (::sheetHost.isInitialized) {
            playEnterAnimation()
        }
    }

    override fun dismiss() {
        if (dismissing) return
        val hostActivity = findActivity(context)
        if (!isShowing || !::sheetHost.isInitialized || hostActivity?.isFinishing == true || hostActivity?.isDestroyed == true) {
            dismissing = true
            super.dismiss()
            return
        }
        dismissing = true
        sheetHost.animate().cancel()
        dimView.animate().cancel()
        val exitX = (sheetHost.width.takeIf { it > 0 } ?: resolveSheetWidthPx()).toFloat()
        dimView.animate()
            .alpha(0f)
            .setDuration(EXIT_DURATION_MS)
            .setInterpolator(interpolator)
            .start()
        sheetHost.animate()
            .translationX(exitX)
            .setDuration(EXIT_DURATION_MS)
            .setInterpolator(interpolator)
            .withEndAction {
                if (isShowing) {
                    super.dismiss()
                }
            }
            .start()
    }

    private fun configureWindow() {
        val win = window ?: return
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setDimAmount(0f)
        @Suppress("DEPRECATION")
        win.navigationBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        win.statusBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            win.attributes = win.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(win, false)
        win.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
        )
        win.setWindowAnimations(0)
    }

    private fun ensureContainer() {
        if (::rootFrame.isInitialized) return
        rootFrame = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            clipChildren = false
            clipToPadding = false
        }

        dimView = View(context).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            alpha = 0f
            isClickable = true
            isFocusable = false
            setOnClickListener {
                if (cancelableOutside) dismiss()
            }
        }
        rootFrame.addView(
            dimView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val sheetWidth = resolveSheetWidthPx()
        sheetHost = SideSheetSwipeContainer(
            context = context,
            swipeEnabledProvider = { swipeDismissEnabled && !dismissing },
            onDragProgress = { progress ->
                dimView.alpha = (1f - progress).coerceIn(0f, 1f)
            },
            onDismissRequested = { dismiss() },
            onCancelDrag = {
                dimView.animate()
                    .alpha(1f)
                    .setDuration(180L)
                    .setInterpolator(interpolator)
                    .start()
            },
        ).apply {
            if (transparentSurface) {
                background = null
                elevation = 0f
                clipToOutline = false
            } else {
                setBackgroundResource(R.drawable.bg_side_sheet)
                elevation = 16f * density
                clipToOutline = true
            }
            isClickable = true
            isFocusable = true
        }
        rootFrame.addView(
            sheetHost,
            FrameLayout.LayoutParams(
                sheetWidth,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END,
            ),
        )

        val baseTopPad = if (transparentSurface) 0 else (12f * density).roundToInt()
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val topSafe = maxOf(bars.top, cutout.top) + baseTopPad
            val rightSafe = maxOf(bars.right, cutout.right)
            val bottomSafe = maxOf(bars.bottom, ime.bottom)
            if (sheetHost.paddingTop != topSafe ||
                sheetHost.paddingRight != rightSafe ||
                sheetHost.paddingBottom != bottomSafe
            ) {
                sheetHost.updatePadding(
                    left = 0,
                    top = topSafe,
                    right = rightSafe,
                    bottom = bottomSafe,
                )
            }
            insets
        }

        super.setContentView(rootFrame)
        ViewCompat.requestApplyInsets(rootFrame)
    }

    private fun attachContent(view: View) {
        sheetHost.removeAllViews()
        // 隐藏 BottomSheet 顶部横向抓手，释放全高内容空间
        view.findViewById<View>(R.id.pmSheetDragHandle)?.visibility = View.GONE
        view.findViewById<View>(R.id.pmConfirmSheetDragHandle)?.visibility = View.GONE
        // 清除原顶部双圆角背景，统一由 sheetHost 提供左圆角右贴边表面
        if (view.background != null) {
            view.background = null
        }

        val child: View = if (wrapInScrollView) {
            NestedScrollView(context).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(
                    view,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        } else {
            view
        }

        sheetHost.addView(
            child,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun playEnterAnimation() {
        if (entered) return
        entered = true
        val initialShift = resolveSheetWidthPx().toFloat()
        sheetHost.translationX = initialShift
        dimView.alpha = 0f
        sheetHost.post {
            if (dismissing || !isShowing) return@post
            val actualShift = (sheetHost.width.takeIf { it > 0 } ?: resolveSheetWidthPx()).toFloat()
            sheetHost.translationX = actualShift
            dimView.animate()
                .alpha(1f)
                .setDuration(ENTER_DURATION_MS)
                .setInterpolator(interpolator)
                .start()
            sheetHost.animate()
                .translationX(0f)
                .setDuration(ENTER_DURATION_MS)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun resolveSheetWidthPx(): Int {
        val dm = context.resources.displayMetrics
        return PmAdaptiveMetrics.computeSideSheetWidthPx(dm.widthPixels, dm.density)
    }

    private fun findActivity(ctx: Context?): Activity? {
        var current = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    companion object {
        private const val ENTER_DURATION_MS = 300L
        private const val EXIT_DURATION_MS = 220L
    }
}

/**
 * 支持右滑跟手拖出关闭的侧拉栏容器，自动规避内部可横向滚动控件（SeekBar / HorizontalScrollView / 横向列表等）。
 */
internal class SideSheetSwipeContainer(
    context: Context,
    private val swipeEnabledProvider: () -> Boolean,
    private val onDragProgress: (Float) -> Unit,
    private val onDismissRequested: () -> Unit,
    private val onCancelDrag: () -> Unit,
) : FrameLayout(context) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val settleInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var velocityTracker: VelocityTracker? = null

    override fun onDetachedFromWindow() {
        dragging = false
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!swipeEnabledProvider()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (dx > touchSlop && dx > abs(dy) * 1.35f) {
                    if (!hasHorizontalScrollableUnder(this, ev.rawX, ev.rawY)) {
                        dragging = true
                        animate().cancel()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        velocityTracker?.addMovement(event)
        val widthF = width.coerceAtLeast(1).toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val tx = (event.rawX - downX).coerceAtLeast(0f)
                translationX = tx
                onDragProgress((tx / widthF).coerceIn(0f, 1f))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null
                dragging = false

                val shouldDismiss = event.actionMasked == MotionEvent.ACTION_UP &&
                    (translationX > widthF * 0.28f || vx > 900f)
                if (shouldDismiss) {
                    onDismissRequested()
                } else {
                    animate()
                        .translationX(0f)
                        .setDuration(200L)
                        .setInterpolator(settleInterpolator)
                        .start()
                    onCancelDrag()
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
            // 保护自定义横向刻度条等控件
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
}
