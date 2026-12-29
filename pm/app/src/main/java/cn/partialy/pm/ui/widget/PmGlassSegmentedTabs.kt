package cn.partialy.pm.ui.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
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
 * 底部悬浮岛同款液态玻璃分段器（平板横屏首页顶栏使用）：
 * - 自带精准 wrap_content 测量，避免 glassView 撑满父容器；
 * - API 33+ 且开启「液态玻璃」时接入原生 AGSL 透镜、溢出折射水滴、6 通道解析弹簧物理与重力感应动态高光；
 * - 「毛玻璃」/「经典」模式（或 API < 33）自动回退到标准指示器动画，保持交互一致。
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
    private val defaultPillHeightPx = dp(36f)
    private val overflowPadH = dp(12f)
    private val overflowPadV = dp(10f)
    private val macDockEase = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private val pillCard = FrameLayout(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        elevation = 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        clipToOutline = true
        clipChildren = false
        clipToPadding = false
    }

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
        clipChildren = false
        clipToPadding = false
    }

    private val liquidDroplet = PmBottomNavLiquidDroplet(context).apply {
        visibility = GONE
    }

    private val dropletPhysics = PmLiquidDropletPhysics()
    private var physicsRunning = false
    private var physicsLastMs = 0L

    private val shadowRect = RectF()
    private val shadowClipPath = Path()
    private val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.TRANSPARENT
    }
    private val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.TRANSPARENT
    }

    private val tabSlots = mutableListOf<FrameLayout>()
    private val labels = mutableListOf<TextView>()
    private val badgeDots = mutableListOf<View>()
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
    private var sensorHighlightEnabled = true
    private var lastEffect = SettingsPrefs.BottomNavEffect.LiquidGlass
    private var hostActive = true
    private var lightSensorRegistered = false

    private var backdropSource: View? = null
    private var backdropExclude: View? = null

    private var downX = 0f
    private var downY = 0f
    private var downIndex = -1
    private var hoveredIndex = -1
    private var isFingerDragging = false
    private var isPagerDragging = false
    private var indicatorOffsetDirty = false
    private var velocityTracker: VelocityTracker? = null
    private var lastPagerCenterX = Float.NaN
    private var lastPagerTimeMs = 0L

    private val physicsTick = object : Runnable {
        override fun run() {
            if (!physicsRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - physicsLastMs).coerceIn(1L, 50L)) / 1000f
            physicsLastMs = now
            val active = dropletPhysics.step(dt)
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            if (active && isAttachedToWindow && isDropletInteractionActive()) {
                postOnAnimation(this)
            } else {
                physicsRunning = false
            }
        }
    }

    private val lightDirectionListener: (Float, Float) -> Unit = { dx, dy ->
        glassView.updateLiquidLightDirection(dx, dy)
        liquidDroplet.updateLightDirection(dx, dy)
    }

    var onTabSelected: ((Int) -> Unit)? = null

    init {
        isHapticFeedbackEnabled = true
        setWillNotDraw(false)
        setBackgroundColor(Color.TRANSPARENT)
        foreground = null
        elevation = 0f
        clipChildren = false
        clipToPadding = false
        clipToOutline = false

        glassView.onBackdropRecorded = {
            if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
                liquidDroplet.invalidate()
            }
        }

        pillCard.addView(glassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pillCard.addView(
            indicatorView,
            LayoutParams(0, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            },
        )
        pillCard.addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        addView(pillCard, LayoutParams(LayoutParams.WRAP_CONTENT, defaultPillHeightPx))
        addView(liquidDroplet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        liquidDroplet.bindOverlayTargets(renderLayer = pillCard, targetCard = pillCard)

        attachRowTouchListener()
        applyAppearanceFromPrefs()
    }

    fun setTabs(titles: List<String>, selectedIndex: Int = 0) {
        stopIndicatorAnimation()
        stopDropletPhysicsLoop()
        row.removeAllViews()
        tabSlots.clear()
        labels.clear()
        badgeDots.clear()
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
            val dot = View(context).apply {
                setBackgroundResource(R.drawable.bg_sidebar_red_dot)
                visibility = GONE
                isClickable = false
                isFocusable = false
            }
            val slot = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                addView(
                    tv,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.CENTER),
                )
                addView(
                    dot,
                    LayoutParams(dp(6f), dp(6f), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(5f)
                        marginEnd = dp(6f)
                    },
                )
            }
            tabSlots.add(slot)
            labels.add(tv)
            badgeDots.add(dot)
            row.addView(
                slot,
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                    if (idx > 0) marginStart = dp(2f)
                },
            )
        }
        this.selectedIndex = selectedIndex.coerceIn(0, (titles.size - 1).coerceAtLeast(0))
        indicatorInitialized = false
        indicatorOffsetDirty = false
        updateTextStyles(this.selectedIndex)
        requestLayout()
        post { snapIndicatorToIndex(this.selectedIndex) }
    }

    /** 控制指定 Tab 右上角小红点（如发现页「签到」今日未签提示），不影响槽位宽度与水滴物理几何。 */
    fun setTabBadgeVisible(index: Int, visible: Boolean) {
        val dot = badgeDots.getOrNull(index) ?: return
        val targetVis = if (visible) VISIBLE else GONE
        if (dot.visibility == targetVis) return
        dot.visibility = targetVis
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
        }
    }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        if (!active) {
            cancelActiveTouch()
            stopDropletPhysicsLoop()
        }
        syncLightSensorRegistration()
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSource === source && backdropExclude === excludeBranch) return
        backdropSource = source
        backdropExclude = excludeBranch
        glassView.bindBackdropSource(source, excludeBranch)
        liquidDroplet.bindBackdropSource(source, excludeBranch)
    }

    fun applyAppearanceFromPrefs() {
        refreshShadowPaints()
        lastEffect = SettingsPrefs.getBottomNavEffect(context)
        sensorHighlightEnabled = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(context)
        activeColor = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
        inactiveColor = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)
        tapHapticEnabled = SettingsPrefs.isBottomNavTapHapticEnabled(context)
        dragHapticEnabled = SettingsPrefs.isBottomNavDragHapticEnabled(context)

        val liquidActive = isLiquidGlassActive()
        val frostedLensActive = isFrostedLensActive()
        val dropletActive = liquidActive || frostedLensActive
        val night = isNightTheme()
        val glassTint = ContextCompat.getColor(context, R.color.floating_nav_glass_surface)
        val solidBg = ContextCompat.getColor(context, R.color.floating_nav_solid_surface)
        val fallbackBg = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)

        liquidDroplet.setFallbackBaseColor(fallbackBg)
        liquidDroplet.renderMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PmBottomNavLiquidDroplet.RenderMode.LIQUID_REFRACTION
        } else {
            PmBottomNavLiquidDroplet.RenderMode.FROSTED_LENS
        }
        glassView.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        glassView.edgeFeatherEnabled = false
        glassView.liquidGlassEnabled = liquidActive
        glassView.frostedLensEnabled = frostedLensActive
        glassView.frostedGlassEnabled = lastEffect != SettingsPrefs.BottomNavEffect.Classic
        glassView.setSurfaceColors(glassTint, solidBg)
        glassView.glassProgress = 1f
        glassView.bindBackdropSource(backdropSource, backdropExclude)

        indicatorView.setBackgroundResource(R.drawable.bg_floating_nav_indicator)
        if (dropletActive) {
            pillCard.foreground = null
            indicatorView.visibility = INVISIBLE
            liquidDroplet.visibility = VISIBLE
            liquidDroplet.setNightTheme(night)
            liquidDroplet.bindBackdropSource(backdropSource, backdropExclude)
            snapIndicatorToIndex(selectedIndex)
        } else {
            stopDropletPhysicsLoop()
            pillCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            liquidDroplet.visibility = GONE
            indicatorView.visibility = VISIBLE
            snapIndicatorToIndex(selectedIndex)
        }

        if (labels.isNotEmpty()) {
            updateTextStyles(if (isFingerDragging && hoveredIndex in labels.indices) hoveredIndex else selectedIndex)
        }
        syncLightSensorRegistration()
        notifyBackdropChanged()
        invalidate()
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE) return
        glassView.notifyBackdropChanged()
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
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
            stopDropletPhysicsLoop()
            snapIndicatorToIndex(target)
        } else {
            animateIndicatorToIndex(target)
        }
    }

    /** ViewPager2 手势拖动开始/结束时的果冻水滴放大与回弹。 */
    fun setPagerScrollActive(active: Boolean) {
        isPagerDragging = active
        if (active) {
            lastPagerCenterX = Float.NaN
            lastPagerTimeMs = 0L
            stopIndicatorAnimation()
            indicatorOffsetDirty = true
            if (isDropletInteractionActive()) {
                if (!isFingerDragging && tabSlots.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
                    val cur = tabSlots.getOrNull(selectedIndex) ?: tabSlots.first()
                    if (cur.width > 0) {
                        val (minCx, maxCx) = computeCenterBounds(cur.width.toFloat())
                        dropletPhysics.onDragStart(
                            fingerX = (cur.left + cur.right) * 0.5f,
                            tabWidth = cur.width.toFloat(),
                            minCenterX = minCx,
                            maxCenterX = maxCx,
                        )
                        startDropletPhysicsLoop()
                    }
                }
            } else {
                animateJellyScale(active = true, sx = 1.05f, sy = 1.08f)
            }
        } else {
            lastPagerCenterX = Float.NaN
            lastPagerTimeMs = 0L
            if (!isDropletInteractionActive()) {
                animateJellyScale(active = false)
            }
        }
    }

    /** ViewPager2 手势拖动期间实时插值水滴位置、宽度、速度与文字色。 */
    fun setPagerScrollProgress(progress: Float) {
        if (tabSlots.isEmpty() || isFingerDragging) return
        val clamped = progress.coerceIn(0f, tabSlots.lastIndex.toFloat())
        val leftIdx = floor(clamped).toInt()
        val rightIdx = ceil(clamped).toInt()
        val fraction = clamped - leftIdx
        val leftView = tabSlots[leftIdx]
        val rightView = tabSlots[rightIdx]
        if (leftView.width <= 0 || rightView.width <= 0) return

        indicatorOffsetDirty = true
        val x = leftView.left + (rightView.left - leftView.left) * fraction
        val w = (leftView.width + (rightView.width - leftView.width) * fraction).coerceAtLeast(1f)
        val centerX = x + w * 0.5f

        if (isDropletInteractionActive()) {
            val now = SystemClock.uptimeMillis()
            val vx = if (!lastPagerCenterX.isNaN() && now > lastPagerTimeMs) {
                val dt = ((now - lastPagerTimeMs).coerceIn(1L, 50L)) / 1000f
                ((centerX - lastPagerCenterX) / dt).coerceIn(-MAX_PAGER_VELOCITY_PX, MAX_PAGER_VELOCITY_PX)
            } else {
                0f
            }
            lastPagerCenterX = centerX
            lastPagerTimeMs = now
            val (minCx, maxCx) = computeCenterBounds(w)
            dropletPhysics.onDragMove(centerX, vx, w, minCx, maxCx)
            startDropletPhysicsLoop()
        } else {
            applyIndicatorBounds(x, w.roundToInt().coerceAtLeast(1))
        }

        labels.forEachIndexed { idx, tv ->
            val weight = when (idx) {
                leftIdx -> 1f - fraction
                rightIdx -> fraction
                else -> 0f
            }
            tv.setTextColor(ColorUtils.blendARGB(inactiveColor, activeColor, weight))
            tv.typeface = if (weight > 0.5f) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (isDropletInteractionActive()) {
            liquidDroplet.invalidate()
        }
    }

    /** ViewPager2 手势结束回到 IDLE 时弹性落定到目标 Tab。 */
    fun finishPagerScroll(targetIndex: Int) {
        if (labels.isEmpty()) return
        val target = targetIndex.coerceIn(0, labels.lastIndex)
        isPagerDragging = false
        lastPagerCenterX = Float.NaN
        lastPagerTimeMs = 0L
        selectedIndex = target
        indicatorOffsetDirty = false
        updateTextStyles(target)

        if (isDropletInteractionActive()) {
            val targetView = tabSlots[target]
            if (targetView.width > 0) {
                dropletPhysics.onReleaseTo(
                    targetCenterX = (targetView.left + targetView.right) * 0.5f,
                    targetWidth = targetView.width.toFloat(),
                    animate = ValueAnimator.areAnimatorsEnabled(),
                )
                liquidDroplet.updateDropletState(dropletPhysics.snapshot())
                startDropletPhysicsLoop()
            }
        } else {
            animateJellyScale(active = false)
            animateIndicatorToIndex(target, withJellyPulse = false)
        }
    }

    fun release() {
        stopIndicatorAnimation()
        stopDropletPhysicsLoop()
        unregisterLightSensor()
        recycleVelocityTracker()
        indicatorView.animate().cancel()
        tabSlots.forEach { it.animate().cancel() }
        liquidDroplet.release()
        glassView.bindBackdropSource(null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLightSensorRegistration()
    }

    override fun onDetachedFromWindow() {
        stopDropletPhysicsLoop()
        unregisterLightSensor()
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncLightSensorRegistration()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val pillH = if (hMode == MeasureSpec.EXACTLY && hSize > overflowPadV * 2) {
            hSize - overflowPadV * 2
        } else {
            defaultPillHeightPx
        }

        val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE / 2
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val maxPillW = (maxW - overflowPadH * 2).coerceAtLeast(1)

        // 先按 AT_MOST 测量内容行，再反推胶囊本体与玻璃层精确尺寸，避免 match_parent 子项撑满整行。
        row.measure(
            MeasureSpec.makeMeasureSpec(maxPillW, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY),
        )
        val pillW = row.measuredWidth.coerceAtLeast(suggestedMinimumWidth)
        pillCard.measure(
            MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY),
        )
        val totalW = pillW + overflowPadH * 2
        val totalH = pillH + overflowPadV * 2
        liquidDroplet.measure(
            MeasureSpec.makeMeasureSpec(totalW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(totalH, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(totalW, totalH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val totalW = right - left
        val totalH = bottom - top
        val pillW = pillCard.measuredWidth
        val pillH = pillCard.measuredHeight
        pillCard.layout(overflowPadH, overflowPadV, overflowPadH + pillW, overflowPadV + pillH)
        liquidDroplet.layout(0, 0, totalW, totalH)

        val indH = (pillH - insetPx * 2).coerceAtLeast(1)
        val indW = if (lastAppliedIndicatorW > 0) {
            lastAppliedIndicatorW
        } else {
            tabSlots.getOrNull(selectedIndex)?.width ?: 0
        }
        indicatorView.layout(0, insetPx, indW, insetPx + indH)
        indicatorView.pivotX = indW * 0.5f
        indicatorView.pivotY = indH * 0.5f

        val targetWidth = tabSlots.getOrNull(selectedIndex)?.width ?: 0
        if (!indicatorInitialized && targetWidth > 0) {
            snapIndicatorToIndex(selectedIndex)
        } else if (
            indicatorInitialized &&
            indicatorAnimator?.isRunning != true &&
            !isFingerDragging &&
            !isPagerDragging &&
            !physicsRunning
        ) {
            snapIndicatorToIndex(selectedIndex)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        drawPillShadow(canvas)
        super.dispatchDraw(canvas)
    }

    private fun drawPillShadow(canvas: Canvas) {
        if (pillCard.visibility != VISIBLE || pillCard.width <= 0 || pillCard.height <= 0) return
        val cx = pillCard.left + pillCard.translationX + pillCard.width * 0.5f
        val cy = pillCard.top + pillCard.translationY + pillCard.height * 0.5f
        val halfW = pillCard.width * 0.5f * pillCard.scaleX
        val halfH = pillCard.height * 0.5f * pillCard.scaleY

        shadowRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val radius = minOf(shadowRect.width(), shadowRect.height()) * 0.5f
        if (radius <= 0f) return

        shadowClipPath.rewind()
        shadowClipPath.addRoundRect(shadowRect, radius, radius, Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.clipOutPath(shadowClipPath)
        canvas.drawRoundRect(shadowRect, radius, radius, ambientShadowPaint)
        canvas.drawRoundRect(shadowRect, radius, radius, contactShadowPaint)
        canvas.restoreToCount(saveCount)
    }

    private fun refreshShadowPaints() {
        val night = isNightTheme()
        val ambientColor = if (night) 0x55000000 else 0x160F172A
        val contactColor = if (night) 0x38000000 else 0x0E0F172A
        ambientShadowPaint.setShadowLayer(dpF(8f), 0f, dpF(2.5f), ambientColor)
        contactShadowPaint.setShadowLayer(dpF(2.5f), 0f, dpF(1f), contactColor)
    }

    private fun isLiquidGlassActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun isFrostedLensActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.Frosted

    private fun isDropletInteractionActive(): Boolean =
        isLiquidGlassActive() || isFrostedLensActive()

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun startDropletPhysicsLoop() {
        if (!physicsRunning && isDropletInteractionActive()) {
            physicsRunning = true
            physicsLastMs = SystemClock.uptimeMillis()
            postOnAnimation(physicsTick)
        }
    }

    private fun stopDropletPhysicsLoop() {
        removeCallbacks(physicsTick)
        physicsRunning = false
    }

    private fun resetLightDirectionsToDefault() {
        val dx = PmGlassLightController.DEFAULT_X
        val dy = PmGlassLightController.DEFAULT_Y
        glassView.updateLiquidLightDirection(dx, dy)
        liquidDroplet.updateLightDirection(dx, dy)
    }

    private fun syncLightSensorRegistration() {
        val shouldListen = isAttachedToWindow &&
            hostActive &&
            visibility == VISIBLE &&
            isDropletInteractionActive() &&
            sensorHighlightEnabled
        if (shouldListen) {
            if (!lightSensorRegistered) {
                lightSensorRegistered = true
                PmGlassLightController.register(
                    context = context,
                    listener = lightDirectionListener,
                    displayRotationProvider = { display?.rotation ?: Surface.ROTATION_0 },
                )
            }
        } else {
            unregisterLightSensor()
            resetLightDirectionsToDefault()
        }
    }

    private fun unregisterLightSensor() {
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun computeCenterBounds(pillWidth: Float): Pair<Float, Float> {
        val first = tabSlots.first()
        val last = tabSlots.last()
        val minCx = first.left + pillWidth * 0.5f
        val maxCx = (last.right - pillWidth * 0.5f).coerceAtLeast(minCx)
        return minCx to maxCx
    }

    private fun interpolateWidthAtX(fingerX: Float): Float {
        val centers = tabSlots.map { (it.left + it.right) * 0.5f }
        if (fingerX <= centers.first()) return tabSlots.first().width.toFloat().coerceAtLeast(1f)
        if (fingerX >= centers.last()) return tabSlots.last().width.toFloat().coerceAtLeast(1f)
        for (i in 0 until centers.lastIndex) {
            if (fingerX >= centers[i] && fingerX <= centers[i + 1]) {
                val span = (centers[i + 1] - centers[i]).coerceAtLeast(1f)
                val t = ((fingerX - centers[i]) / span).coerceIn(0f, 1f)
                return (tabSlots[i].width + (tabSlots[i + 1].width - tabSlots[i].width) * t).coerceAtLeast(1f)
            }
        }
        return tabSlots.first().width.toFloat().coerceAtLeast(1f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachRowTouchListener() {
        row.setOnTouchListener { v, event ->
            if (labels.isEmpty()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = findDirectIndexAtX(event.x)
                    if (hit < 0) return@setOnTouchListener false
                    downX = event.x
                    downY = event.y
                    downIndex = hit
                    hoveredIndex = hit
                    isFingerDragging = false
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }

                    if (isDropletInteractionActive() && hit == selectedIndex && ValueAnimator.areAnimatorsEnabled()) {
                        dropletPhysics.onPressDown(atCurrentTab = true)
                        startDropletPhysicsLoop()
                    } else {
                        animateLabelPress(tabSlots[hit], pressed = true)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    return@setOnTouchListener true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (downIndex < 0) return@setOnTouchListener false
                    velocityTracker?.addMovement(event)
                    val dx = event.x - downX
                    if (!isFingerDragging && abs(dx) > touchSlopPx * 0.65f) {
                        isFingerDragging = true
                        stopIndicatorAnimation()
                        resetAllLabelPressScales()
                        if (isDropletInteractionActive() && ValueAnimator.areAnimatorsEnabled()) {
                            val pillW = interpolateWidthAtX(event.x)
                            val (minCx, maxCx) = computeCenterBounds(pillW)
                            dropletPhysics.onDragStart(event.x, pillW, minCx, maxCx)
                            startDropletPhysicsLoop()
                        } else {
                            animateJellyScale(active = true, sx = 1.06f, sy = 1.09f)
                        }
                    }
                    if (isFingerDragging) {
                        updateDraggedIndicator(event.x)
                    }
                    return@setOnTouchListener true
                }

                MotionEvent.ACTION_UP -> {
                    velocityTracker?.addMovement(event)
                    recycleVelocityTracker()
                    val initialDown = downIndex
                    val wasDragging = isFingerDragging
                    downIndex = -1
                    isFingerDragging = false
                    resetAllLabelPressScales()
                    v.parent?.requestDisallowInterceptTouchEvent(false)

                    if (initialDown < 0) {
                        hoveredIndex = -1
                        if (!isDropletInteractionActive()) animateJellyScale(active = false)
                        return@setOnTouchListener true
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
                        if (isDropletInteractionActive()) {
                            val tv = tabSlots[target]
                            if (tv.width > 0) {
                                dropletPhysics.onReleaseTo(
                                    targetCenterX = (tv.left + tv.right) * 0.5f,
                                    targetWidth = tv.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                                liquidDroplet.updateDropletState(dropletPhysics.snapshot())
                                startDropletPhysicsLoop()
                            }
                        } else {
                            animateJellyScale(active = false)
                            animateIndicatorToIndex(target, withJellyPulse = false)
                        }
                        if (changed) {
                            onTabSelected?.invoke(target)
                        }
                    } else {
                        hoveredIndex = -1
                        val insideVertical = event.y >= -dpF(24f) && event.y <= row.height + dpF(24f)
                        val releasedIdx = findDirectIndexAtX(event.x)
                        val validTap = insideVertical && (releasedIdx == initialDown || abs(event.x - downX) <= touchSlopPx)
                        if (!isDropletInteractionActive()) {
                            animateJellyScale(active = false)
                        } else if (initialDown == selectedIndex) {
                            val tv = tabSlots[selectedIndex]
                            if (tv.width > 0) {
                                dropletPhysics.onReleaseTo(
                                    targetCenterX = (tv.left + tv.right) * 0.5f,
                                    targetWidth = tv.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                                startDropletPhysicsLoop()
                            }
                        }
                        if (validTap) {
                            if (tapHapticEnabled) {
                                row.performHapticFeedback(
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
                    return@setOnTouchListener true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    cancelActiveTouch()
                    return@setOnTouchListener true
                }
            }
            false
        }
    }

    private fun cancelActiveTouch() {
        recycleVelocityTracker()
        val wasDragging = isFingerDragging
        downIndex = -1
        hoveredIndex = -1
        isFingerDragging = false
        resetAllLabelPressScales()
        if (isDropletInteractionActive()) {
            val tv = tabSlots.getOrNull(selectedIndex)
            if (tv != null && tv.width > 0) {
                dropletPhysics.onReleaseTo(
                    targetCenterX = (tv.left + tv.right) * 0.5f,
                    targetWidth = tv.width.toFloat(),
                    animate = ValueAnimator.areAnimatorsEnabled(),
                )
                startDropletPhysicsLoop()
            }
            if (wasDragging) {
                indicatorOffsetDirty = false
                updateTextStyles(selectedIndex)
            }
        } else {
            animateJellyScale(active = false)
            if (wasDragging) {
                indicatorOffsetDirty = false
                updateTextStyles(selectedIndex)
                animateIndicatorToIndex(selectedIndex, withJellyPulse = false)
            }
        }
    }

    private fun updateDraggedIndicator(fingerX: Float) {
        val first = tabSlots.first()
        val last = tabSlots.last()
        val pillW = interpolateWidthAtX(fingerX)

        if (isDropletInteractionActive()) {
            velocityTracker?.computeCurrentVelocity(1000)
            val vx = velocityTracker?.xVelocity ?: 0f
            val (minCx, maxCx) = computeCenterBounds(pillW)
            dropletPhysics.onDragMove(fingerX, vx, pillW, minCx, maxCx)
            startDropletPhysicsLoop()
            liquidDroplet.invalidate()
        } else {
            val minLeft = first.left.toFloat()
            val maxLeft = (last.right - pillW).coerceAtLeast(minLeft)
            val desiredLeft = (fingerX - pillW * 0.5f).coerceIn(minLeft, maxLeft)
            applyIndicatorBounds(desiredLeft, pillW.roundToInt().coerceAtLeast(1))
        }

        val nearest = findNearestIndexAtX(fingerX)
        if (nearest >= 0 && nearest != hoveredIndex) {
            hoveredIndex = nearest
            updateTextStyles(nearest)
            if (dragHapticEnabled) {
                row.performHapticFeedback(
                    HapticFeedbackConstants.CLOCK_TICK,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
        }
    }

    private fun snapIndicatorToIndex(index: Int) {
        val target = tabSlots.getOrNull(index) ?: return
        if (target.width <= 0) return
        if (isDropletInteractionActive()) {
            dropletPhysics.snapTo((target.left + target.right) * 0.5f, target.width.toFloat())
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
        }
        applyIndicatorBounds(target.left.toFloat(), target.width)
        indicatorView.scaleX = 1f
        indicatorView.scaleY = 1f
        indicatorInitialized = true
    }

    private fun animateIndicatorToIndex(index: Int, withJellyPulse: Boolean = true) {
        val target = tabSlots.getOrNull(index) ?: return
        if (target.width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            snapIndicatorToIndex(index)
            return
        }
        if (isDropletInteractionActive()) {
            dropletPhysics.onTapSwitchTo(
                targetCenterX = (target.left + target.right) * 0.5f,
                targetWidth = target.width.toFloat(),
                animate = true,
            )
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            startDropletPhysicsLoop()
            applyIndicatorBounds(target.left.toFloat(), target.width)
            indicatorInitialized = true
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
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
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
            val indH = (pillCard.height.takeIf { it > 0 } ?: defaultPillHeightPx) - insetPx * 2
            val safeH = indH.coerceAtLeast(1)
            indicatorView.layout(0, insetPx, w, insetPx + safeH)
            indicatorView.pivotX = w * 0.5f
            indicatorView.pivotY = safeH * 0.5f
        }
        indicatorView.translationX = x
    }

    private fun updateTextStyles(highlighted: Int) {
        labels.forEachIndexed { idx, tv ->
            val selected = idx == highlighted
            tv.setTextColor(if (selected) activeColor else inactiveColor)
            tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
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
        tabSlots.forEach { slot ->
            if (slot.scaleX != 1f || slot.scaleY != 1f) {
                animateLabelPress(slot, pressed = false)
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
        tabSlots.indexOfFirst { slot -> slot.width > 0 && x >= slot.left && x <= slot.right }

    private fun findNearestIndexAtX(x: Float): Int {
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        tabSlots.forEachIndexed { idx, slot ->
            val center = (slot.left + slot.right) * 0.5f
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
        const val MAX_PAGER_VELOCITY_PX = 3600f
    }
}
