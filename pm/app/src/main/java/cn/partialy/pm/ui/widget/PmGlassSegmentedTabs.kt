package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 底部悬浮岛同款毛玻璃分段器：
 * - 自带精准 wrap_content 测量，避免 glassView 撑满父容器；
 * - 支持点击切换果冻水滴滑行、手指按压左右拨动实时跟随（含触感反馈）与 ViewPager2 手势滚动联动。
 */
class PmGlassSegmentedTabs @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val insetPx = dp(3f)
    private val labelPadPx = dp(14f)
    private val defaultHeightPx = dp(36f)
    private val macDockEase = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private val glassView = PmFeatheredGlassView(context).apply {
        featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        edgeFeatherEnabled = false
        glassProgress = 1f
    }

    private val indicatorView = View(context).apply {
        setBackgroundResource(R.drawable.bg_floating_nav_indicator)
        isClickable = false
        isFocusable = false
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(insetPx, insetPx, insetPx, insetPx)
    }

    private val labels = mutableListOf<TextView>()
    private var selectedIndex = 0
    private var indicatorAnimator: ValueAnimator? = null
    private var indicatorInitialized = false
    private var currentIndicatorWidthPx = 0
    private var lastAppliedIndicatorX = 0f
    private var lastAppliedIndicatorW = 0

    private var activeColor = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
    private var inactiveColor = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)
    private var tapHapticEnabled = true
    private var dragHapticEnabled = true

    private var backdropSource: View? = null
    private var downX = 0f
    private var downY = 0f
    private var downIndex = -1
    private var hoveredIndex = -1
    private var isFingerDragging = false
    private var isPagerDragging = false
    private var indicatorOffsetDirty = false

    var onTabSelected: ((Int) -> Unit)? = null

    init {
        isHapticFeedbackEnabled = true
        setBackgroundColor(Color.TRANSPARENT)
        foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
        elevation = 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        clipToOutline = true

        addView(glassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            indicatorView,
            LayoutParams(0, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            },
        )
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        applyAppearanceFromPrefs()
    }

    fun setTabs(titles: List<String>, selectedIndex: Int = 0) {
        stopIndicatorAnimation()
        row.removeAllViews()
        labels.clear()
        titles.forEachIndexed { idx, title ->
            val tv = TextView(context).apply {
                text = title
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(labelPadPx, 0, labelPadPx, 0)
                // 预留加粗态宽度，切换选中态时宽度零抖动
                val tp = TextPaint(paint).apply { typeface = Typeface.DEFAULT_BOLD }
                val boldW = tp.measureText(title)
                tp.typeface = Typeface.DEFAULT
                val normalW = tp.measureText(title)
                minWidth = ceil(maxOf(boldW, normalW)).toInt() + labelPadPx * 2
            }
            labels.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                if (idx > 0) marginStart = dp(2f)
            })
        }
        this.selectedIndex = selectedIndex.coerceIn(0, (titles.size - 1).coerceAtLeast(0))
        indicatorInitialized = false
        indicatorOffsetDirty = false
        updateTextStyles(this.selectedIndex)
        requestLayout()
        post { snapIndicatorToIndex(this.selectedIndex) }
    }

    fun bindBackdropSource(source: View?) {
        if (backdropSource === source) return
        backdropSource = source
        glassView.bindBackdropSource(source)
    }

    fun applyAppearanceFromPrefs() {
        activeColor = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
        inactiveColor = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)
        tapHapticEnabled = SettingsPrefs.isBottomNavTapHapticEnabled(context)
        dragHapticEnabled = SettingsPrefs.isBottomNavDragHapticEnabled(context)
        val frosted = SettingsPrefs.isBottomNavFrostedGlassEnabled(context)
        val glassTint = ContextCompat.getColor(context, R.color.floating_nav_glass_surface)
        val solidBg = ContextCompat.getColor(context, R.color.floating_nav_solid_surface)
        glassView.frostedGlassEnabled = frosted
        glassView.setSurfaceColors(glassTint, solidBg)
        glassView.glassProgress = 1f
        glassView.bindBackdropSource(backdropSource)
        foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
        indicatorView.setBackgroundResource(R.drawable.bg_floating_nav_indicator)
        if (labels.isNotEmpty()) {
            updateTextStyles(if (isFingerDragging && hoveredIndex in labels.indices) hoveredIndex else selectedIndex)
        }
        notifyBackdropChanged()
    }

    fun notifyBackdropChanged() {
        if (visibility == VISIBLE) {
            glassView.notifyBackdropChanged()
        }
    }

    /** 外部代码或 ViewPager2 选中回调入口：同索引且无偏移时直接忽略，避免打断点击滑行动画。 */
    fun setSelectedIndex(index: Int, animate: Boolean = true) {
        if (labels.isEmpty()) return
        val target = index.coerceIn(0, labels.lastIndex)
        if (target == selectedIndex && !indicatorOffsetDirty) {
            if (!animate) {
                stopIndicatorAnimation()
                snapIndicatorToIndex(target)
            }
            return
        }
        selectedIndex = target
        indicatorOffsetDirty = false
        updateTextStyles(target)
        if (!animate || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            stopIndicatorAnimation()
            snapIndicatorToIndex(target)
        } else {
            animateIndicatorToIndex(target)
        }
    }

    /** ViewPager2 手势拖动开始/结束时的果冻水滴放大与回弹。 */
    fun setPagerScrollActive(active: Boolean) {
        isPagerDragging = active
        if (active) {
            stopIndicatorAnimation()
            indicatorOffsetDirty = true
            animateJellyScale(active = true, sx = 1.05f, sy = 1.08f)
        } else {
            animateJellyScale(active = false)
        }
    }

    /** ViewPager2 手势拖动期间实时插值水滴位置、宽度与文字色。 */
    fun setPagerScrollProgress(progress: Float) {
        if (labels.isEmpty() || isFingerDragging) return
        val clamped = progress.coerceIn(0f, labels.lastIndex.toFloat())
        val leftIdx = floor(clamped).toInt()
        val rightIdx = ceil(clamped).toInt()
        val fraction = clamped - leftIdx
        val leftView = labels[leftIdx]
        val rightView = labels[rightIdx]
        if (leftView.width <= 0 || rightView.width <= 0) return

        indicatorOffsetDirty = true
        val x = leftView.left + (rightView.left - leftView.left) * fraction
        val w = (leftView.width + (rightView.width - leftView.width) * fraction).roundToInt().coerceAtLeast(1)
        applyIndicatorBounds(x, w)

        labels.forEachIndexed { idx, tv ->
            val weight = when (idx) {
                leftIdx -> 1f - fraction
                rightIdx -> fraction
                else -> 0f
            }
            tv.setTextColor(ColorUtils.blendARGB(inactiveColor, activeColor, weight))
            tv.typeface = if (weight > 0.5f) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    fun release() {
        stopIndicatorAnimation()
        indicatorView.animate().cancel()
        labels.forEach { it.animate().cancel() }
        glassView.bindBackdropSource(null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val targetH = if (hMode == MeasureSpec.EXACTLY && hSize > 0) hSize else defaultHeightPx

        val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE / 2
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }

        // 先按 AT_MOST 测量内容行，再反推容器与玻璃层精确尺寸，避免 match_parent 子项撑满整行。
        row.measure(
            MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
        )
        val finalW = row.measuredWidth.coerceAtLeast(suggestedMinimumWidth)
        glassView.measure(
            MeasureSpec.makeMeasureSpec(finalW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
        )
        val indH = (targetH - insetPx * 2).coerceAtLeast(1)
        val indW = if (currentIndicatorWidthPx > 0) currentIndicatorWidthPx else 0
        indicatorView.measure(
            MeasureSpec.makeMeasureSpec(indW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(indH, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(finalW, targetH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        glassView.layout(0, 0, w, h)
        row.layout(0, 0, w, h)
        val indH = (h - insetPx * 2).coerceAtLeast(1)
        val indW = if (lastAppliedIndicatorW > 0) lastAppliedIndicatorW else labels.getOrNull(selectedIndex)?.width ?: 0
        indicatorView.layout(0, insetPx, indW, insetPx + indH)
        indicatorView.pivotX = indW * 0.5f
        indicatorView.pivotY = indH * 0.5f
        if (!indicatorInitialized && labels.getOrNull(selectedIndex)?.width ?: 0 > 0) {
            snapIndicatorToIndex(selectedIndex)
        } else if (indicatorInitialized && indicatorAnimator?.isRunning != true && !isFingerDragging && !isPagerDragging) {
            snapIndicatorToIndex(selectedIndex)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (labels.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findDirectIndexAtX(event.x)
                if (hit < 0) return false
                downX = event.x
                downY = event.y
                downIndex = hit
                hoveredIndex = hit
                isFingerDragging = false
                animateLabelPress(labels[hit], pressed = true)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (downIndex < 0) return false
                val dx = event.x - downX
                if (!isFingerDragging && abs(dx) > touchSlopPx * 0.65f) {
                    isFingerDragging = true
                    stopIndicatorAnimation()
                    resetAllLabelPressScales()
                    animateJellyScale(active = true, sx = 1.06f, sy = 1.09f)
                }
                if (isFingerDragging) {
                    updateDraggedIndicator(event.x)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val initialDown = downIndex
                val wasDragging = isFingerDragging
                downIndex = -1
                isFingerDragging = false
                resetAllLabelPressScales()
                animateJellyScale(active = false)
                parent?.requestDisallowInterceptTouchEvent(false)

                if (initialDown < 0) {
                    hoveredIndex = -1
                    return true
                }

                if (wasDragging) {
                    val target = findNearestIndexAtX(event.x).takeIf { it >= 0 }
                        ?: hoveredIndex.takeIf { it >= 0 }
                        ?: selectedIndex
                    hoveredIndex = -1
                    val changed = target != selectedIndex
                    selectedIndex = target
                    indicatorOffsetDirty = false
                    updateTextStyles(target)
                    animateIndicatorToIndex(target, withJellyPulse = false)
                    if (changed) {
                        onTabSelected?.invoke(target)
                    }
                } else {
                    hoveredIndex = -1
                    val insideVertical = event.y >= -dpF(24f) && event.y <= height + dpF(24f)
                    val releasedIdx = findDirectIndexAtX(event.x)
                    if (insideVertical && (releasedIdx == initialDown || abs(event.x - downX) <= touchSlopPx)) {
                        if (tapHapticEnabled) {
                            performHapticFeedback(
                                HapticFeedbackConstants.CLOCK_TICK,
                                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                            )
                        }
                        if (initialDown != selectedIndex) {
                            selectedIndex = initialDown
                            indicatorOffsetDirty = false
                            updateTextStyles(initialDown)
                            animateIndicatorToIndex(initialDown, withJellyPulse = true)
                            onTabSelected?.invoke(initialDown)
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                downIndex = -1
                hoveredIndex = -1
                val wasDragging = isFingerDragging
                isFingerDragging = false
                resetAllLabelPressScales()
                animateJellyScale(active = false)
                if (wasDragging) {
                    indicatorOffsetDirty = false
                    updateTextStyles(selectedIndex)
                    animateIndicatorToIndex(selectedIndex, withJellyPulse = false)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateDraggedIndicator(fingerX: Float) {
        val first = labels.first()
        val last = labels.last()
        val centers = labels.map { (it.left + it.right) * 0.5f }
        // 在相邻两个中心之间线性插值宽度与高亮，消除跨项突变。
        var leftIdx = 0
        var rightIdx = 0
        var t = 0f
        if (fingerX <= centers.first()) {
            leftIdx = 0; rightIdx = 0; t = 0f
        } else if (fingerX >= centers.last()) {
            leftIdx = labels.lastIndex; rightIdx = labels.lastIndex; t = 0f
        } else {
            for (i in 0 until centers.lastIndex) {
                if (fingerX >= centers[i] && fingerX <= centers[i + 1]) {
                    leftIdx = i
                    rightIdx = i + 1
                    val span = (centers[i + 1] - centers[i]).coerceAtLeast(1f)
                    t = ((fingerX - centers[i]) / span).coerceIn(0f, 1f)
                    break
                }
            }
        }
        val pillW = labels[leftIdx].width + (labels[rightIdx].width - labels[leftIdx].width) * t
        val minLeft = first.left.toFloat()
        val maxLeft = (last.right - pillW).coerceAtLeast(minLeft)
        val desiredLeft = (fingerX - pillW * 0.5f).coerceIn(minLeft, maxLeft)
        applyIndicatorBounds(desiredLeft, pillW.roundToInt().coerceAtLeast(1))

        val nearest = findNearestIndexAtX(fingerX)
        if (nearest >= 0 && nearest != hoveredIndex) {
            hoveredIndex = nearest
            updateTextStyles(nearest)
            if (dragHapticEnabled) {
                performHapticFeedback(
                    HapticFeedbackConstants.CLOCK_TICK,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
        }
    }

    private fun snapIndicatorToIndex(index: Int) {
        val target = labels.getOrNull(index) ?: return
        if (target.width <= 0) return
        applyIndicatorBounds(target.left.toFloat(), target.width)
        indicatorView.scaleX = 1f
        indicatorView.scaleY = 1f
        indicatorInitialized = true
    }

    private fun animateIndicatorToIndex(index: Int, withJellyPulse: Boolean = true) {
        val target = labels.getOrNull(index) ?: return
        if (target.width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            snapIndicatorToIndex(index)
            return
        }
        val startX = if (indicatorInitialized) lastAppliedIndicatorX else target.left.toFloat()
        val startW = if (lastAppliedIndicatorW > 0) lastAppliedIndicatorW else target.width
        val endX = target.left.toFloat()
        val endW = target.width

        stopIndicatorAnimation()
        indicatorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = INDICATOR_SLIDE_DURATION_MS
            interpolator = macDockEase
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val rawFraction = anim.animatedFraction
                val x = startX + (endX - startX) * f
                val w = (startW + (endW - startW) * f).roundToInt().coerceAtLeast(1)
                applyIndicatorBounds(x, w)
                if (withJellyPulse) {
                    val pulse = sin(rawFraction * PI).toFloat()
                    indicatorView.scaleX = 1f + 0.07f * pulse
                    indicatorView.scaleY = 1f + 0.08f * pulse
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    indicatorAnimator = null
                    if (!cancelled && !isFingerDragging && !isPagerDragging) {
                        indicatorView.scaleX = 1f
                        indicatorView.scaleY = 1f
                    }
                }
            })
            start()
        }
        indicatorInitialized = true
    }

    private fun applyIndicatorBounds(x: Float, w: Int) {
        lastAppliedIndicatorX = x
        lastAppliedIndicatorW = w
        if (currentIndicatorWidthPx != w) {
            currentIndicatorWidthPx = w
            val indH = (height - insetPx * 2).coerceAtLeast(1)
            indicatorView.layout(0, insetPx, w, insetPx + indH)
            indicatorView.pivotX = w * 0.5f
            indicatorView.pivotY = indH * 0.5f
        }
        indicatorView.translationX = x
    }

    private fun updateTextStyles(highlighted: Int) {
        labels.forEachIndexed { idx, tv ->
            val selected = idx == highlighted
            tv.setTextColor(if (selected) activeColor else inactiveColor)
            tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun animateLabelPress(target: View, pressed: Boolean) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        target.animate().cancel()
        target.animate()
            .scaleX(if (pressed) 0.93f else 1f)
            .scaleY(if (pressed) 0.93f else 1f)
            .setDuration(if (pressed) 140L else 260L)
            .setInterpolator(macDockEase)
            .start()
    }

    private fun resetAllLabelPressScales() {
        labels.forEach { tv ->
            if (tv.scaleX != 1f || tv.scaleY != 1f) {
                animateLabelPress(tv, pressed = false)
            }
        }
    }

    private fun animateJellyScale(active: Boolean, sx: Float = 1.06f, sy: Float = 1.09f) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        indicatorView.animate().cancel()
        indicatorView.animate()
            .scaleX(if (active) sx else 1f)
            .scaleY(if (active) sy else 1f)
            .setDuration(if (active) 180L else 260L)
            .setInterpolator(macDockEase)
            .start()
    }

    private fun stopIndicatorAnimation() {
        indicatorAnimator?.removeAllListeners()
        indicatorAnimator?.cancel()
        indicatorAnimator = null
    }

    private fun findDirectIndexAtX(x: Float): Int =
        labels.indexOfFirst { tv -> tv.width > 0 && x >= tv.left && x <= tv.right }

    private fun findNearestIndexAtX(x: Float): Int {
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        labels.forEachIndexed { idx, tv ->
            val center = (tv.left + tv.right) * 0.5f
            val dist = abs(x - center)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    private companion object {
        const val INDICATOR_SLIDE_DURATION_MS = 380L
    }
}
