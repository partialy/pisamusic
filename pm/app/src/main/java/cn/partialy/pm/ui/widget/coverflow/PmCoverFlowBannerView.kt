package cn.partialy.pm.ui.widget.coverflow

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 通用 3D 内凹弧面图片滚动器独立组件（支持 Kotlin 配置与 XML 自定义属性双入口）：
 * - 固定预分配 5 个槽位视图（-2, -1, 0, +1, +2），稳态严格仅绘制 3 张可见卡片；
 * - 支持方形 / 长方形 / 圆形与 `isCd` 圆形 CD 盘面（直接复用 CompactDiscRenderer）；
 * - 支持无限循环与非循环边界橡皮筋阻尼、自动滚动 + 动态胶囊进度条、底部悬浮镜像倒影、底层氛围光晕；
 * - 支持基于实测速度标定的两段式横向滑动：常规严格切 1 张，快滑按速度映射 2~10 张并高次方尾段减速。
 */
class PmCoverFlowBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onActiveIndexChanged: ((index: Int, item: PmCoverFlowItem, stoppedAtEnd: Boolean) -> Unit)? = null
    var onItemClick: ((index: Int, item: PmCoverFlowItem) -> Unit)? = null
    var onItemDoubleClick: ((index: Int, item: PmCoverFlowItem) -> Unit)? = null
    var onItemLongClick: ((index: Int, item: PmCoverFlowItem) -> Unit)? = null
    var onFlingPlanned: ((PmCoverFlowMath.SnapPlan) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val doubleTapSlop = ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    private val doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val reflectionGapPx = (PmCoverFlowMath.REFLECTION_GAP_DP * density).roundToInt()
    private val indicatorHeightPx = (16f * density).roundToInt()
    private val indicatorTopGapPx = (8f * density).roundToInt()
    private val stageTopPadPx = (10f * density).roundToInt()
    private val stageBottomPadPx = (8f * density).roundToInt()

    private val decelInterpolator = DecelerateInterpolator(2.6f)
    private val flingInterpolator = Interpolator { t -> PmCoverFlowMath.evaluateFlingEasing(t) }
    private val linearInterpolator = LinearInterpolator()

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paletteExtractor = CoverFlowPaletteExtractor()
    private val artworkCache = object : LruCache<String, LoadedArtwork>(MAX_CACHED_ARTWORKS) {}
    private val slots: List<SlotHolder>
    private val indicatorView = PmCoverFlowIndicatorView(context)

    @DrawableRes
    private var placeholderRes: Int = R.drawable.default_music_cover

    @DrawableRes
    private var errorRes: Int = R.drawable.default_music_cover

    private var config: PmCoverFlowConfig = PmCoverFlowConfig()
    private var items: List<PmCoverFlowItem> = emptyList()
    private var fallbackArtwork: LoadedArtwork? = null

    // 布局计算缓存
    private var cardWidthPx = 0
    private var cardHeightPx = 0
    private var reflectionHeightPx = 0
    private var stridePx = 1f
    private var stageCenterYPx = 0f

    // 滚动与状态机
    private var currentPos = 0f
    private var activeIndex = 0
    private var lastReportedIndex = -1
    private var lastReportedStopped = false
    private var lastHapticAnchorInt = Int.MIN_VALUE
    private var lastHapticTimeMs = 0L
    private var stoppedAtEnd = false
    private var manualPaused = false
    private var windowVisible = true
    private var windowHasFocus = true

    // 氛围光晕颜色插值
    private var glowColor = DEFAULT_GLOW_COLOR
    private var targetGlowColor = DEFAULT_GLOW_COLOR
    private var glowAnimator: ValueAnimator? = null
    private var glowShaderColor = 0
    private var glowShaderWidth = -1
    private var glowShaderHeight = -1

    // 动画与协程
    private var snapAnimator: ValueAnimator? = null
    private var autoScrollAnimator: ValueAnimator? = null
    private var viewScope: CoroutineScope? = null

    // 手势跟踪
    private var gestureActive = false
    private var gestureAxis = AXIS_NONE
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var startPos = 0f
    private var movedHorizontally = false
    private var stoppedFlingOnDown = false
    private var longPressTriggered = false
    private var peakVelocityXPxPerSec = 0f
    private var velocityTracker: VelocityTracker? = null

    // 单击 / 双击 / 长按仲裁（仅当前居中图片）
    private var longPressRunnable: Runnable? = null
    private var pendingSingleTapRunnable: Runnable? = null
    private var pendingSingleTapIndex = -1
    private var pendingSingleTapTimeMs = 0L
    private var pendingSingleTapX = 0f
    private var pendingSingleTapY = 0f

    init {
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(false)

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.PmCoverFlowBannerView, defStyleAttr, 0)
            try {
                val shapeValue = ta.getInt(R.styleable.PmCoverFlowBannerView_pmcf_shape, 0)
                val shape = when (shapeValue) {
                    1 -> PmCoverFlowShape.RECTANGLE
                    2 -> PmCoverFlowShape.CIRCLE
                    else -> PmCoverFlowShape.SQUARE
                }
                val cornerRadiusDp = ta.getDimension(
                    R.styleable.PmCoverFlowBannerView_pmcf_cornerRadius,
                    PmCoverFlowConfig.DEFAULT_CORNER_RADIUS_DP * density,
                ) / density
                val rectAspect = ta.getFloat(
                    R.styleable.PmCoverFlowBannerView_pmcf_rectangleAspectRatio,
                    PmCoverFlowConfig.DEFAULT_RECTANGLE_ASPECT_RATIO,
                ).coerceIn(0.6f, 4f)
                val intervalMs = ta.getInt(
                    R.styleable.PmCoverFlowBannerView_pmcf_autoScrollIntervalMs,
                    PmCoverFlowConfig.DEFAULT_AUTO_SCROLL_INTERVAL_MS.toInt(),
                ).toLong().coerceAtLeast(PmCoverFlowConfig.MIN_AUTO_SCROLL_INTERVAL_MS)
                val maxSteps = ta.getInt(
                    R.styleable.PmCoverFlowBannerView_pmcf_maxFlingSteps,
                    PmCoverFlowMath.DEFAULT_MAX_FLING_STEPS,
                ).coerceAtLeast(2)
                val indicatorStyleValue = ta.getInt(R.styleable.PmCoverFlowBannerView_pmcf_indicatorStyle, 0)
                val indicatorStyle = if (indicatorStyleValue == 1) {
                    PmCoverFlowIndicatorStyle.NUMBER
                } else {
                    PmCoverFlowIndicatorStyle.DOTS
                }
                val maxIndicators = ta.getInt(
                    R.styleable.PmCoverFlowBannerView_pmcf_maxVisibleIndicators,
                    PmCoverFlowMath.DEFAULT_MAX_VISIBLE_INDICATORS,
                ).coerceAtLeast(PmCoverFlowMath.MIN_VISIBLE_INDICATORS)
                config = PmCoverFlowConfig(
                    shape = shape,
                    cornerRadiusDp = cornerRadiusDp.coerceAtLeast(0f),
                    rectangleAspectRatio = rectAspect,
                    isCd = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_isCd, false),
                    loopEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_loopEnabled, true),
                    autoScrollEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_autoScrollEnabled, true),
                    autoScrollIntervalMs = intervalMs,
                    reflectionEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_reflectionEnabled, true),
                    showIndicator = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_showIndicator, true),
                    indicatorStyle = indicatorStyle,
                    showAmbientGlow = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_showAmbientGlow, true),
                    fastScrollEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_fastScrollEnabled, true),
                    maxFlingSteps = maxSteps,
                    maxVisibleIndicators = maxIndicators,
                    switchHapticEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_switchHapticEnabled, false),
                    longPressHapticEnabled = ta.getBoolean(R.styleable.PmCoverFlowBannerView_pmcf_longPressHapticEnabled, true),
                )
            } finally {
                ta.recycle()
            }
        }

        slots = List(SLOT_POOL_SIZE) {
            val card = PmCoverFlowCardView(context)
            addView(card, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP))
            SlotHolder(view = card)
        }

        indicatorView.setIndicatorStyle(config.indicatorStyle)
        indicatorView.setMaxVisibleIndicators(config.maxVisibleIndicators)
        indicatorView.onDotClick = { index -> scrollToIndex(index, smooth = true) }
        addView(
            indicatorView,
            LayoutParams(LayoutParams.MATCH_PARENT, indicatorHeightPx, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
                bottomMargin = stageBottomPadPx
            },
        )
        applyIndicatorVisibility()
    }

    fun getConfig(): PmCoverFlowConfig = config

    fun setConfig(newConfig: PmCoverFlowConfig) {
        val sanitized = newConfig.copy(
            cornerRadiusDp = newConfig.cornerRadiusDp.coerceAtLeast(0f),
            rectangleAspectRatio = newConfig.rectangleAspectRatio.coerceIn(0.6f, 4f),
            autoScrollIntervalMs = newConfig.autoScrollIntervalMs.coerceAtLeast(PmCoverFlowConfig.MIN_AUTO_SCROLL_INTERVAL_MS),
            maxFlingSteps = newConfig.maxFlingSteps.coerceAtLeast(2),
            maxVisibleIndicators = newConfig.maxVisibleIndicators.coerceAtLeast(PmCoverFlowMath.MIN_VISIBLE_INDICATORS),
        )
        if (sanitized == config) return
        val prev = config
        config = sanitized
        indicatorView.setIndicatorStyle(sanitized.indicatorStyle)
        indicatorView.setMaxVisibleIndicators(sanitized.maxVisibleIndicators)

        val loopChanged = prev.loopEnabled != sanitized.loopEnabled
        if (loopChanged && !sanitized.loopEnabled && items.isNotEmpty()) {
            val normalized = PmCoverFlowMath.wrapIndex(currentPos.roundToInt(), items.size)
            cancelSnapAnimator()
            currentPos = normalized.toFloat()
            lastHapticAnchorInt = normalized
            stoppedAtEnd = normalized >= items.lastIndex
        } else if (loopChanged && sanitized.loopEnabled) {
            stoppedAtEnd = false
        }

        if (loopChanged ||
            prev.isCd != sanitized.isCd ||
            prev.effectiveCircular != sanitized.effectiveCircular ||
            prev.reflectionEnabled != sanitized.reflectionEnabled
        ) {
            for (slot in slots) {
                slot.assignedVirtualIndex = Int.MIN_VALUE
                slot.boundKey = null
            }
        }

        if (prev.autoScrollEnabled != sanitized.autoScrollEnabled ||
            prev.autoScrollIntervalMs != sanitized.autoScrollIntervalMs
        ) {
            stopAutoScroll()
            if (sanitized.autoScrollEnabled && !sanitized.loopEnabled && items.isNotEmpty()) {
                stoppedAtEnd = currentPos.roundToInt() >= items.lastIndex
            } else if (sanitized.autoScrollEnabled) {
                stoppedAtEnd = false
            }
        }

        applyIndicatorVisibility()
        if (width > 0) {
            recomputeMetrics(width, height)
            configureAllSlotGeometries()
        }
        requestLayout()
        updateSlotsVisual(emitHaptic = false, forceNotify = true)
        updateGlowColorForActive(animate = true)
        invalidate()
        synchronizeAutoScroll()
    }

    inline fun updateConfig(transform: (PmCoverFlowConfig) -> PmCoverFlowConfig) {
        setConfig(transform(getConfig()))
    }

    fun setShape(shape: PmCoverFlowShape) = updateConfig { it.copy(shape = shape) }
    fun setCornerRadiusDp(radiusDp: Float) = updateConfig { it.copy(cornerRadiusDp = radiusDp) }
    fun setCdMode(isCd: Boolean) = updateConfig { it.copy(isCd = isCd) }
    fun setLoopEnabled(enabled: Boolean) = updateConfig { it.copy(loopEnabled = enabled) }
    fun setAutoScrollEnabled(enabled: Boolean) = updateConfig { it.copy(autoScrollEnabled = enabled) }
    fun setAutoScrollIntervalMs(intervalMs: Long) = updateConfig { it.copy(autoScrollIntervalMs = intervalMs) }
    fun setReflectionEnabled(enabled: Boolean) = updateConfig { it.copy(reflectionEnabled = enabled) }
    fun setIndicatorVisible(visible: Boolean) = updateConfig { it.copy(showIndicator = visible) }
    fun setIndicatorStyle(style: PmCoverFlowIndicatorStyle) = updateConfig { it.copy(indicatorStyle = style) }
    fun setAmbientGlowVisible(visible: Boolean) = updateConfig { it.copy(showAmbientGlow = visible) }
    fun setSwitchHapticEnabled(enabled: Boolean) = updateConfig { it.copy(switchHapticEnabled = enabled) }
    fun setLongPressHapticEnabled(enabled: Boolean) = updateConfig { it.copy(longPressHapticEnabled = enabled) }
    fun setMaxVisibleIndicators(count: Int) = updateConfig { it.copy(maxVisibleIndicators = count) }

    fun setPlaceholderRes(@DrawableRes resId: Int) {
        placeholderRes = resId
        fallbackArtwork = null
    }

    fun setErrorRes(@DrawableRes resId: Int) {
        errorRes = resId
    }

    fun setItems(newItems: List<PmCoverFlowItem>, resetPosition: Boolean = false) {
        cancelPendingTapAndLongPress()
        val listChanged = newItems != items
        items = newItems
        if (items.isEmpty()) {
            cancelSnapAnimator()
            stopAutoScroll()
            currentPos = 0f
            activeIndex = 0
            lastReportedIndex = -1
            stoppedAtEnd = false
            hideAllSlots()
            indicatorView.updateState(0, 0, animate = false)
            invalidate()
            return
        }

        if (resetPosition || lastReportedIndex == -1) {
            cancelSnapAnimator()
            currentPos = 0f
            activeIndex = 0
            lastHapticAnchorInt = 0
            stoppedAtEnd = false
        } else if (!config.loopEnabled) {
            currentPos = currentPos.coerceIn(0f, items.lastIndex.toFloat())
            stoppedAtEnd = currentPos.roundToInt() >= items.lastIndex
        }

        if (listChanged) {
            for (slot in slots) {
                slot.assignedVirtualIndex = Int.MIN_VALUE
                slot.boundKey = null
            }
        }

        applyIndicatorVisibility()
        if (width > 0) {
            recomputeMetrics(width, height)
            configureAllSlotGeometries()
        }
        requestLayout()
        updateSlotsVisual(emitHaptic = false, forceNotify = true)
        updateGlowColorForActive(animate = !resetPosition)
        synchronizeAutoScroll()
    }

    fun setImageModels(models: List<Any?>, resetPosition: Boolean = false) {
        setItems(PmCoverFlowItem.fromModels(models), resetPosition = resetPosition)
    }

    fun getCurrentIndex(): Int = activeIndex

    fun scrollToIndex(targetIndex: Int, smooth: Boolean = true) {
        if (items.isEmpty()) return
        cancelPendingTapAndLongPress()
        val clampedIdx = targetIndex.coerceIn(0, items.lastIndex)
        val delta = PmCoverFlowMath.shortestDelta(clampedIdx, currentPos, items.size, config.loopEnabled)
        val targetPos = PmCoverFlowMath.clampTarget((currentPos + delta).roundToInt(), items.size, config.loopEnabled)
        stopAutoScroll()
        stoppedAtEnd = !config.loopEnabled && targetPos >= items.lastIndex
        if (!smooth || !ValueAnimator.areAnimatorsEnabled()) {
            cancelSnapAnimator()
            currentPos = targetPos.toFloat()
            updateSlotsVisual(emitHaptic = false, forceNotify = true)
            updateGlowColorForActive(animate = true)
            synchronizeAutoScroll()
            return
        }
        animateToPosition(targetPos, durationMs = 360L, isFling = false)
    }

    fun pauseAutoScroll() {
        manualPaused = true
        stopAutoScroll()
    }

    fun resumeAutoScroll() {
        manualPaused = false
        synchronizeAutoScroll()
    }

    fun release() {
        cancelActiveGesture()
        cancelSnapAnimator()
        stopAutoScroll()
        glowAnimator?.cancel()
        glowAnimator = null
        viewScope?.cancel()
        viewScope = null
        for (slot in slots) {
            slot.loadJob?.cancel()
            slot.loadJob = null
            slot.assignedVirtualIndex = Int.MIN_VALUE
            slot.boundKey = null
            slot.loaded = null
            slot.view.clearArtwork()
        }
        artworkCache.evictAll()
        fallbackArtwork = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((240f * density).roundToInt())
        val contentW = (availW - paddingLeft - paddingRight).coerceAtLeast(1)
        val metrics = calculateMetrics(contentW, availH = 0)
        val indicatorBlockH = if (config.showIndicator && items.size > 1) {
            indicatorTopGapPx + indicatorHeightPx
        } else {
            0
        }
        val reflectionBlockH = if (config.reflectionEnabled) reflectionGapPx + metrics.reflectionH else 0
        val desiredH = paddingTop + paddingBottom +
            stageTopPadPx + metrics.cardH + reflectionBlockH + indicatorBlockH + stageBottomPadPx

        val measuredW = resolveSize(availW, widthMeasureSpec)
        val measuredH = resolveSize(desiredH, heightMeasureSpec)
        val innerW = (measuredW - paddingLeft - paddingRight).coerceAtLeast(1)
        val innerH = (measuredH - paddingTop - paddingBottom).coerceAtLeast(1)
        recomputeMetrics(innerW, if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) innerH else 0)
        configureAllSlotGeometries()
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(measuredH, MeasureSpec.EXACTLY),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val innerW = (w - paddingLeft - paddingRight).coerceAtLeast(1)
        recomputeMetrics(innerW, h)
        configureAllSlotGeometries()
        updateSlotsVisual(emitHaptic = false, forceNotify = false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!config.showAmbientGlow || items.isEmpty() || width <= 0 || height <= 0) return
        if (glowShaderWidth != width || glowShaderHeight != height || glowShaderColor != glowColor) {
            glowShaderWidth = width
            glowShaderHeight = height
            glowShaderColor = glowColor
            val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val maxAlpha = if (isNight) 86 else 56
            val center = ColorUtils.setAlphaComponent(glowColor, maxAlpha)
            val mid = ColorUtils.setAlphaComponent(glowColor, (maxAlpha * 0.35f).roundToInt())
            val radius = max(width * 0.42f, cardHeightPx * 0.9f).coerceAtLeast(1f)
            glowPaint.shader = RadialGradient(
                width * 0.5f,
                stageCenterYPx.coerceAtLeast(height * 0.42f),
                radius,
                intArrayOf(center, mid, Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        glowShaderColor = 0
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureScope()
        if (items.isNotEmpty()) {
            updateSlotsVisual(emitHaptic = false, forceNotify = false)
        }
        synchronizeAutoScroll()
    }

    override fun onDetachedFromWindow() {
        stopAutoScroll()
        cancelSnapAnimator()
        cancelActiveGesture()
        cancelPendingTapAndLongPress()
        glowAnimator?.cancel()
        glowAnimator = null
        viewScope?.cancel()
        viewScope = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        synchronizeAutoScroll()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        windowVisible = visibility == VISIBLE
        synchronizeAutoScroll()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        windowHasFocus = hasWindowFocus
        synchronizeAutoScroll()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty()) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 先锁住父容器（尤其是 NestedScrollView），避免略带斜角的横滑被误抢
                parent?.requestDisallowInterceptTouchEvent(true)
                stoppedFlingOnDown = snapAnimator != null
                cancelSnapAnimator()
                stopAutoScroll()

                gestureActive = true
                gestureAxis = AXIS_NONE
                movedHorizontally = false
                longPressTriggered = false
                downX = event.x
                downY = event.y
                downTimeMs = event.eventTime
                startPos = currentPos
                peakVelocityXPxPerSec = 0f

                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }

                cancelLongPressCallback()
                val nearest = PmCoverFlowMath.clampTarget(currentPos.roundToInt(), items.size, config.loopEnabled)
                if (!stoppedFlingOnDown &&
                    abs(currentPos - nearest) <= 0.04f &&
                    onItemLongClick != null &&
                    isPointInCenterCard(downX, downY)
                ) {
                    val capturedIndex = activeIndex
                    val task = Runnable {
                        longPressRunnable = null
                        if (!gestureActive || movedHorizontally || !isAttachedToWindow) return@Runnable
                        if (capturedIndex != activeIndex || capturedIndex !in items.indices) return@Runnable
                        longPressTriggered = true
                        cancelPendingSingleTap()
                        if (config.longPressHapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        onItemLongClick?.invoke(capturedIndex, items[capturedIndex])
                    }
                    longPressRunnable = task
                    postDelayed(task, longPressTimeoutMs)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!gestureActive) return false
                velocityTracker?.addMovement(event)
                val dx = event.x - downX
                val dy = event.y - downY

                if (gestureAxis == AXIS_NONE) {
                    if (abs(dx) < touchSlop && abs(dy) < touchSlop) return true
                    cancelLongPressCallback()
                    if (abs(dy) > abs(dx) * 1.25f) {
                        cancelPendingSingleTap()
                        gestureAxis = AXIS_YIELD_VERTICAL
                        gestureActive = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        recycleVelocityTracker()
                        synchronizeAutoScroll()
                        return false
                    } else {
                        cancelPendingSingleTap()
                        gestureAxis = AXIS_HORIZONTAL
                        movedHorizontally = true
                    }
                }

                if (gestureAxis == AXIS_HORIZONTAL) {
                    velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    peakVelocityXPxPerSec = max(peakVelocityXPxPerSec, abs(vx))

                    val rawPos = startPos - dx / stridePx.coerceAtLeast(1f)
                    currentPos = PmCoverFlowMath.applyEdgeRubberBand(rawPos, items.size, config.loopEnabled)
                    updateSlotsVisual(emitHaptic = true, forceNotify = false)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!gestureActive) return false
                cancelLongPressCallback()
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                val releaseVx = velocityTracker?.xVelocity ?: 0f
                peakVelocityXPxPerSec = max(peakVelocityXPxPerSec, abs(releaseVx))
                val durationSec = ((event.eventTime - downTimeMs).coerceAtLeast(1L)) / 1000f
                val avgSpeedX = abs(event.x - downX) / durationSec
                recycleVelocityTracker()
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)

                if (longPressTriggered) {
                    longPressTriggered = false
                    gestureAxis = AXIS_NONE
                    synchronizeAutoScroll()
                    return true
                }

                if (!movedHorizontally) {
                    val nearest = PmCoverFlowMath.clampTarget(currentPos.roundToInt(), items.size, config.loopEnabled)
                    if (cancelled || stoppedFlingOnDown || abs(currentPos - nearest) > 0.04f) {
                        cancelPendingSingleTap()
                        animateToPosition(nearest, durationMs = 220L, isFling = false)
                    } else {
                        handleTap(event.x, event.y, event.eventTime)
                    }
                } else if (cancelled || items.size <= 1) {
                    val fallbackTarget = PmCoverFlowMath.clampTarget(currentPos.roundToInt(), items.size, config.loopEnabled)
                    animateToPosition(fallbackTarget, durationMs = 240L, isFling = false)
                } else {
                    val plan = PmCoverFlowMath.planHorizontalSnap(
                        currentPos = currentPos,
                        startPos = startPos,
                        releaseVelocityXPxPerSec = releaseVx,
                        peakVelocityXPxPerSec = peakVelocityXPxPerSec,
                        avgSpeedXPxPerSec = avgSpeedX,
                        density = density,
                        itemCount = items.size,
                        loopEnabled = config.loopEnabled,
                        fastScrollEnabled = config.fastScrollEnabled,
                        maxFlingSteps = config.maxFlingSteps,
                    )
                    onFlingPlanned?.invoke(plan)
                    stoppedAtEnd = !config.loopEnabled && plan.targetPosition >= items.lastIndex
                    animateToPosition(plan.targetPosition, durationMs = plan.durationMs, isFling = plan.isFling)
                }
                gestureAxis = AXIS_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isPointInCenterCard(x: Float, y: Float): Boolean {
        if (cardWidthPx <= 0 || cardHeightPx <= 0) return false
        val dx = x - width * 0.5f
        val dy = y - stageCenterYPx
        return if (config.effectiveCircular) {
            val radius = min(cardWidthPx, cardHeightPx) * 0.5f
            dx * dx + dy * dy <= radius * radius
        } else {
            abs(dx) <= cardWidthPx * 0.5f && abs(dy) <= cardHeightPx * 0.5f
        }
    }

    private fun handleTap(tapX: Float, tapY: Float, eventTimeMs: Long) {
        if (items.isEmpty()) return
        if (isPointInCenterCard(tapX, tapY)) {
            if (activeIndex !in items.indices) {
                synchronizeAutoScroll()
                return
            }
            val doubleClickCallback = onItemDoubleClick
            if (doubleClickCallback == null) {
                cancelPendingSingleTap()
                onItemClick?.invoke(activeIndex, items[activeIndex])
                synchronizeAutoScroll()
                return
            }
            val pending = pendingSingleTapRunnable
            val deltaX = tapX - pendingSingleTapX
            val deltaY = tapY - pendingSingleTapY
            val isDoubleTap = pending != null &&
                pendingSingleTapIndex == activeIndex &&
                eventTimeMs - pendingSingleTapTimeMs <= doubleTapTimeoutMs &&
                deltaX * deltaX + deltaY * deltaY <= doubleTapSlop * doubleTapSlop
            if (isDoubleTap) {
                cancelPendingSingleTap()
                doubleClickCallback.invoke(activeIndex, items[activeIndex])
                synchronizeAutoScroll()
                return
            }
            cancelPendingSingleTap()
            val capturedIndex = activeIndex
            pendingSingleTapIndex = capturedIndex
            pendingSingleTapTimeMs = eventTimeMs
            pendingSingleTapX = tapX
            pendingSingleTapY = tapY
            val task = Runnable {
                pendingSingleTapRunnable = null
                if (!isAttachedToWindow || capturedIndex != activeIndex || capturedIndex !in items.indices) {
                    return@Runnable
                }
                onItemClick?.invoke(capturedIndex, items[capturedIndex])
            }
            pendingSingleTapRunnable = task
            postDelayed(task, doubleTapTimeoutMs)
            synchronizeAutoScroll()
            return
        }

        // 未命中居中卡片本体时，仅处理卡片垂直带内的左右侧卡点击切换，绝不触发点击回调
        cancelPendingSingleTap()
        val inCardBandY = abs(tapY - stageCenterYPx) <= cardHeightPx * 0.55f
        val center = width * 0.5f
        val halfCenterZone = cardWidthPx * 0.48f
        when {
            inCardBandY && items.size > 1 && tapX < center - halfCenterZone -> {
                val target = PmCoverFlowMath.clampTarget(currentPos.roundToInt() - 1, items.size, config.loopEnabled)
                stoppedAtEnd = !config.loopEnabled && target >= items.lastIndex
                animateToPosition(target, durationMs = 340L, isFling = false)
            }
            inCardBandY && items.size > 1 && tapX > center + halfCenterZone -> {
                val target = PmCoverFlowMath.clampTarget(currentPos.roundToInt() + 1, items.size, config.loopEnabled)
                stoppedAtEnd = !config.loopEnabled && target >= items.lastIndex
                animateToPosition(target, durationMs = 340L, isFling = false)
            }
            else -> {
                synchronizeAutoScroll()
            }
        }
    }

    private fun animateToPosition(targetInt: Int, durationMs: Long, isFling: Boolean) {
        cancelSnapAnimator()
        if (!ValueAnimator.areAnimatorsEnabled() || abs(currentPos - targetInt.toFloat()) < 0.001f) {
            currentPos = targetInt.toFloat()
            stoppedAtEnd = !config.loopEnabled && targetInt >= items.lastIndex
            updateSlotsVisual(emitHaptic = false, forceNotify = true)
            updateGlowColorForActive(animate = true)
            synchronizeAutoScroll()
            return
        }
        val start = currentPos
        snapAnimator = ValueAnimator.ofFloat(start, targetInt.toFloat()).apply {
            duration = durationMs
            interpolator = if (isFling) flingInterpolator else decelInterpolator
            addUpdateListener {
                currentPos = it.animatedValue as Float
                updateSlotsVisual(emitHaptic = true, forceNotify = false)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (snapAnimator === animation) snapAnimator = null
                    if (cancelled) return
                    currentPos = targetInt.toFloat()
                    stoppedAtEnd = !config.loopEnabled && targetInt >= items.lastIndex
                    updateSlotsVisual(emitHaptic = false, forceNotify = true)
                    updateGlowColorForActive(animate = true)
                    synchronizeAutoScroll()
                }
            })
            start()
        }
    }

    private fun calculateMetrics(availW: Int, availH: Int): StageMetrics {
        val safeW = availW.coerceAtLeast(1)
        val isRect = !config.isCd && config.shape == PmCoverFlowShape.RECTANGLE
        var cardW: Int
        var cardH: Int
        if (isRect) {
            cardW = (safeW * 0.62f).roundToInt().coerceAtLeast((140f * density).roundToInt())
            cardH = (cardW / config.rectangleAspectRatio).roundToInt().coerceAtLeast((84f * density).roundToInt())
        } else {
            cardW = (safeW * 0.44f).roundToInt().coerceIn((116f * density).roundToInt(), (220f * density).roundToInt())
            cardH = cardW
        }

        val reflectRatio = if (config.effectiveCircular) {
            PmCoverFlowMath.CIRCLE_REFLECTION_HEIGHT_RATIO
        } else {
            PmCoverFlowMath.REFLECTION_HEIGHT_RATIO
        }

        if (availH > 0) {
            val indicatorBlockH = if (config.showIndicator && items.size > 1) {
                indicatorTopGapPx + indicatorHeightPx
            } else {
                0
            }
            val fixedChrome = stageTopPadPx + stageBottomPadPx + indicatorBlockH +
                if (config.reflectionEnabled) reflectionGapPx else 0
            val maxStackH = (availH - fixedChrome).coerceAtLeast((72f * density).roundToInt())
            val heightFactor = if (config.reflectionEnabled) 1f + reflectRatio else 1f
            val maxCardH = (maxStackH / heightFactor).roundToInt()
            if (cardH > maxCardH && maxCardH > 0) {
                val scale = maxCardH.toFloat() / cardH.toFloat()
                cardH = maxCardH
                cardW = (cardW * scale).roundToInt().coerceAtLeast(1)
            }
        }

        val reflH = if (config.reflectionEnabled) {
            (cardH * reflectRatio).roundToInt().coerceAtLeast((24f * density).roundToInt())
        } else {
            0
        }
        val stride = cardW * if (config.effectiveCircular) 0.86f else 0.84f
        return StageMetrics(cardW, cardH, reflH, stride)
    }

    private fun recomputeMetrics(availW: Int, availH: Int) {
        val m = calculateMetrics(availW, availH)
        cardWidthPx = m.cardW
        cardHeightPx = m.cardH
        reflectionHeightPx = m.reflectionH
        stridePx = m.stride
        val stackH = cardHeightPx + if (config.reflectionEnabled) reflectionGapPx + reflectionHeightPx else 0
        val indicatorBlockH = if (config.showIndicator && items.size > 1) {
            indicatorTopGapPx + indicatorHeightPx
        } else {
            0
        }
        val availableStageH = (height - paddingTop - paddingBottom - stageTopPadPx - stageBottomPadPx - indicatorBlockH)
            .coerceAtLeast(stackH)
        val stackTop = paddingTop + stageTopPadPx + (availableStageH - stackH) * 0.5f
        stageCenterYPx = stackTop + cardHeightPx * 0.5f
    }

    private fun configureAllSlotGeometries() {
        val cornerPx = if (config.effectiveCircular) {
            min(cardWidthPx, cardHeightPx) * 0.5f
        } else {
            config.cornerRadiusDp * density
        }
        for (slot in slots) {
            slot.view.configureGeometry(
                cardW = cardWidthPx,
                cardH = cardHeightPx,
                reflectionH = reflectionHeightPx,
                cornerRadiusPx = cornerPx,
                circular = config.effectiveCircular,
                cdMode = config.isCd,
                showReflection = config.reflectionEnabled,
            )
            val lp = slot.view.layoutParams as LayoutParams
            val stackH = cardHeightPx + if (config.reflectionEnabled) reflectionGapPx + reflectionHeightPx else 0
            val indicatorBlockH = if (config.showIndicator && items.size > 1) {
                indicatorTopGapPx + indicatorHeightPx
            } else {
                0
            }
            val availStageH = (height - paddingTop - paddingBottom - stageTopPadPx - stageBottomPadPx - indicatorBlockH)
                .coerceAtLeast(stackH)
            val desiredTop = paddingTop + stageTopPadPx + ((availStageH - stackH) * 0.5f).roundToInt()
            if (lp.topMargin != desiredTop) {
                lp.topMargin = desiredTop
                slot.view.layoutParams = lp
            }
        }
    }

    private fun updateSlotsVisual(emitHaptic: Boolean, forceNotify: Boolean) {
        if (items.isEmpty()) {
            hideAllSlots()
            return
        }

        val anchorInt = currentPos.roundToInt()
        val normalizedIndex = PmCoverFlowMath.wrapIndex(
            if (config.loopEnabled) anchorInt else anchorInt.coerceIn(0, items.lastIndex),
            items.size,
        )

        if (anchorInt != lastHapticAnchorInt) {
            lastHapticAnchorInt = anchorInt
            if (emitHaptic && config.switchHapticEnabled && isShown) {
                val now = SystemClock.uptimeMillis()
                if (now - lastHapticTimeMs >= HAPTIC_MIN_INTERVAL_MS) {
                    lastHapticTimeMs = now
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

        val indexChanged = normalizedIndex != lastReportedIndex
        val stoppedChanged = stoppedAtEnd != lastReportedStopped
        activeIndex = normalizedIndex
        if (forceNotify || indexChanged || stoppedChanged) {
            lastReportedIndex = normalizedIndex
            lastReportedStopped = stoppedAtEnd
            indicatorView.updateState(items.size, activeIndex, animate = !forceNotify)
            if (config.autoScrollEnabled && !stoppedAtEnd) {
                indicatorView.setProgress(0f)
            } else {
                indicatorView.setProgress(1f)
            }
            updateGlowColorForActive(animate = !forceNotify)
            onActiveIndexChanged?.invoke(activeIndex, items[activeIndex], stoppedAtEnd)
        }

        val camDist = PmCoverFlowMath.computeCameraDistancePx(cardWidthPx.toFloat(), density)
        val count = items.size

        // 收集当前 anchorInt 周围有效的虚拟索引（最多 5 个：anchorInt - 2 .. anchorInt + 2）
        val desiredIndices = ArrayList<Int>(SLOT_POOL_SIZE)
        for (offset in -2..2) {
            val virtualIdx = anchorInt + offset
            if (!config.loopEnabled && virtualIdx !in 0 until count) continue
            if (count == 1 && offset != 0) continue
            // 两张图循环时避免左右同时出现重复卡片
            if (count == 2 && config.loopEnabled &&
                offset == if (currentPos < anchorInt) 1 else -1
            ) {
                continue
            }
            desiredIndices.add(virtualIdx)
        }

        // 第一趟（原地保留）：已在有效集合内的槽位保持不变，零重绑零倒影重建
        val keptIndices = HashSet<Int>(SLOT_POOL_SIZE)
        val freeSlots = ArrayList<SlotHolder>(SLOT_POOL_SIZE)
        for (slot in slots) {
            if (slot.assignedVirtualIndex in desiredIndices && keptIndices.add(slot.assignedVirtualIndex)) {
                continue
            }
            freeSlots.add(slot)
        }

        // 第二趟（仅回收离场槽位）：为新进入窗口的虚拟索引分配离场槽位
        var freeCursor = 0
        for (virtualIdx in desiredIndices) {
            if (virtualIdx in keptIndices) continue
            if (freeCursor >= freeSlots.size) break
            val slot = freeSlots[freeCursor++]
            slot.assignedVirtualIndex = virtualIdx
            val itemIdx = PmCoverFlowMath.wrapIndex(virtualIdx, count)
            bindSlotArtworkIfNeeded(slot, items[itemIdx])
        }
        while (freeCursor < freeSlots.size) {
            val unused = freeSlots[freeCursor++]
            unused.assignedVirtualIndex = Int.MIN_VALUE
            if (unused.view.visibility != INVISIBLE) {
                unused.view.visibility = INVISIBLE
            }
        }

        // 统一更新已分配槽位的 3D 变换（稳态下 ±2 仍保持 INVISIBLE，仅绘制 3 张可见卡）
        for (slot in slots) {
            val virtualIdx = slot.assignedVirtualIndex
            if (virtualIdx == Int.MIN_VALUE) continue
            val rel = virtualIdx - currentPos
            val tf = PmCoverFlowMath.computeCardTransform(rel)
            if (!tf.visible) {
                if (slot.view.visibility != INVISIBLE) slot.view.visibility = INVISIBLE
                continue
            }
            if (slot.view.visibility != VISIBLE) slot.view.visibility = VISIBLE

            val tx = rel * stridePx + tf.translationXFactor * cardWidthPx
            slot.view.cameraDistance = camDist
            slot.view.pivotX = slot.view.width * 0.5f
            slot.view.pivotY = cardHeightPx * 0.46f
            slot.view.translationX = tx
            slot.view.scaleX = tf.scale
            slot.view.scaleY = tf.scale
            slot.view.rotationY = tf.rotationYDeg
            slot.view.alpha = tf.alpha
            slot.view.applyShadeAndElevation(tf.shadeAlpha, tf.zFactor)
        }
    }

    private fun bindSlotArtworkIfNeeded(slot: SlotHolder, item: PmCoverFlowItem) {
        val key = "${item.id}|${item.imageModel.hashCode()}|${item.accentColor ?: 0}|${config.isCd}"
        if (slot.boundKey == key) return
        slot.boundKey = key
        slot.loadJob?.cancel()
        slot.loadJob = null

        val cached = artworkCache.get(cacheKeyFor(item))
        val centerVirtual = currentPos.roundToInt()
        if (cached != null) {
            slot.loaded = cached
            val tint = item.accentColor ?: cached.extractedColor
            slot.view.bindArtwork(cached.bitmap, tint, item.contentDescription ?: item.title)
            if (slot.assignedVirtualIndex == centerVirtual) updateGlowColorForActive(animate = true)
            return
        }

        // 先展示直传 Bitmap 或占位图，避免切换瞬间出现旧图残影
        val directBitmap = (item.imageModel as? Bitmap)?.takeIf { !it.isRecycled }
        if (directBitmap != null) {
            val quick = LoadedArtwork(directBitmap, item.accentColor)
            slot.loaded = quick
            slot.view.bindArtwork(directBitmap, item.accentColor, item.contentDescription ?: item.title)
            if (item.accentColor != null) {
                artworkCache.put(cacheKeyFor(item), quick)
                if (slot.assignedVirtualIndex == centerVirtual) updateGlowColorForActive(animate = true)
                return
            }
        } else {
            val fallback = getFallbackArtwork()
            slot.loaded = fallback
            slot.view.bindArtwork(fallback.bitmap, item.accentColor ?: fallback.extractedColor, item.contentDescription ?: item.title)
        }

        val scope = ensureScope()
        val token = ++slot.loadGeneration
        slot.loadJob = scope.launch {
            val loaded = try {
                loadArtwork(item, directBitmap)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                getFallbackArtwork()
            }
            if (token != slot.loadGeneration || slot.boundKey != key) return@launch
            slot.loaded = loaded
            val tint = item.accentColor ?: loaded.extractedColor
            slot.view.bindArtwork(loaded.bitmap, tint, item.contentDescription ?: item.title)
            if (slot.assignedVirtualIndex == currentPos.roundToInt()) {
                updateGlowColorForActive(animate = true)
            }
        }
    }

    private suspend fun loadArtwork(item: PmCoverFlowItem, directBitmap: Bitmap?): LoadedArtwork {
        val key = cacheKeyFor(item)
        artworkCache.get(key)?.let { return it }

        val bmp = directBitmap ?: run {
            val model = item.imageModel ?: return getFallbackArtwork()
            val drawable = fetchDrawable(model) ?: return getErrorArtwork()
            withContext(Dispatchers.Default) { extractBitmap(drawable) }
        }
        val color = if (item.accentColor != null) {
            item.accentColor
        } else if (config.isCd || config.showAmbientGlow) {
            runCatching {
                paletteExtractor.extractColors(BitmapDrawable(resources, bmp)).firstOrNull()
            }.getOrNull()
        } else {
            null
        }
        return LoadedArtwork(bitmap = bmp, extractedColor = color).also {
            artworkCache.put(key, it)
        }
    }

    private suspend fun fetchDrawable(model: Any): Drawable? {
        val request = ImageRequest.Builder(context)
            .data(model)
            .size(MAX_DECODE_SIZE_PX, MAX_DECODE_SIZE_PX)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request)
        return (result as? SuccessResult)?.drawable
    }

    private fun extractBitmap(drawable: Drawable): Bitmap =
        (drawable as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
            ?: drawable.toBitmap(MAX_DECODE_SIZE_PX, MAX_DECODE_SIZE_PX)

    private fun getFallbackArtwork(): LoadedArtwork {
        fallbackArtwork?.let { return it }
        val bmp = AppCompatResources.getDrawable(context, placeholderRes)?.let { extractBitmap(it) }
        return LoadedArtwork(bmp, DEFAULT_GLOW_COLOR).also { fallbackArtwork = it }
    }

    private fun getErrorArtwork(): LoadedArtwork {
        val bmp = AppCompatResources.getDrawable(context, errorRes)?.let { extractBitmap(it) }
        return LoadedArtwork(bmp, DEFAULT_GLOW_COLOR)
    }

    private fun cacheKeyFor(item: PmCoverFlowItem): String =
        "${item.id}:${item.imageModel.hashCode()}"

    private fun updateGlowColorForActive(animate: Boolean) {
        if (!config.showAmbientGlow || items.isEmpty() || activeIndex !in items.indices) return
        val activeItem = items[activeIndex]
        val centerLoaded = slots.firstOrNull { it.assignedVirtualIndex == currentPos.roundToInt() }?.loaded
        val nextColor = activeItem.accentColor
            ?: centerLoaded?.extractedColor
            ?: artworkCache.get(cacheKeyFor(activeItem))?.extractedColor
            ?: DEFAULT_GLOW_COLOR
        if (nextColor == targetGlowColor) return
        targetGlowColor = nextColor
        glowAnimator?.cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            glowColor = nextColor
            invalidate()
            return
        }
        val start = glowColor
        glowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLOW_TRANSITION_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val frac = it.animatedValue as Float
                glowColor = ColorUtils.blendARGB(start, nextColor, frac)
                invalidate()
            }
            start()
        }
    }

    private fun applyIndicatorVisibility() {
        val visible = config.showIndicator && items.size > 1
        indicatorView.visibility = if (visible) VISIBLE else GONE
    }

    private fun hideAllSlots() {
        for (slot in slots) {
            slot.view.visibility = INVISIBLE
        }
    }

    private fun synchronizeAutoScroll() {
        val canRun = config.autoScrollEnabled &&
            items.size > 1 &&
            isAttachedToWindow &&
            isShown &&
            windowVisible &&
            windowHasFocus &&
            !manualPaused &&
            !gestureActive &&
            snapAnimator == null &&
            !stoppedAtEnd &&
            ValueAnimator.areAnimatorsEnabled()

        if (!canRun) {
            stopAutoScroll()
            if (config.autoScrollEnabled && stoppedAtEnd) {
                indicatorView.setProgress(1f)
            }
            return
        }
        if (autoScrollAnimator?.isRunning == true) return
        autoScrollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = config.autoScrollIntervalMs
            interpolator = linearInterpolator
            addUpdateListener {
                indicatorView.setProgress(it.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (autoScrollAnimator === animation) autoScrollAnimator = null
                    if (cancelled || !isAttachedToWindow || items.size <= 1) return
                    val currentAnchor = currentPos.roundToInt()
                    val nextTarget = PmCoverFlowMath.clampTarget(currentAnchor + 1, items.size, config.loopEnabled)
                    if (!config.loopEnabled && nextTarget == currentAnchor) {
                        stoppedAtEnd = true
                        indicatorView.setProgress(1f)
                        return
                    }
                    stoppedAtEnd = !config.loopEnabled && nextTarget >= items.lastIndex
                    animateToPosition(nextTarget, durationMs = 460L, isFling = false)
                }
            })
            start()
        }
    }

    private fun stopAutoScroll() {
        autoScrollAnimator?.cancel()
        autoScrollAnimator = null
    }

    private fun cancelSnapAnimator() {
        snapAnimator?.cancel()
        snapAnimator = null
    }

    private fun cancelActiveGesture() {
        gestureActive = false
        gestureAxis = AXIS_NONE
        longPressTriggered = false
        cancelLongPressCallback()
        recycleVelocityTracker()
    }

    private fun cancelLongPressCallback() {
        longPressRunnable?.let { removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun cancelPendingSingleTap() {
        pendingSingleTapRunnable?.let { removeCallbacks(it) }
        pendingSingleTapRunnable = null
        pendingSingleTapIndex = -1
    }

    private fun cancelPendingTapAndLongPress() {
        cancelLongPressCallback()
        cancelPendingSingleTap()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun ensureScope(): CoroutineScope {
        return viewScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            viewScope = it
        }
    }

    private data class StageMetrics(
        val cardW: Int,
        val cardH: Int,
        val reflectionH: Int,
        val stride: Float,
    )

    private data class LoadedArtwork(
        val bitmap: Bitmap?,
        val extractedColor: Int?,
    )

    private data class SlotHolder(
        val view: PmCoverFlowCardView,
        var assignedVirtualIndex: Int = Int.MIN_VALUE,
        var boundKey: String? = null,
        var loadGeneration: Int = 0,
        var loadJob: Job? = null,
        var loaded: LoadedArtwork? = null,
    )

    companion object {
        private const val SLOT_POOL_SIZE = 5
        private const val AXIS_NONE = 0
        private const val AXIS_HORIZONTAL = 1
        private const val AXIS_YIELD_VERTICAL = 2
        private const val MAX_CACHED_ARTWORKS = 24
        private const val MAX_DECODE_SIZE_PX = 512
        private const val HAPTIC_MIN_INTERVAL_MS = 35L
        private const val GLOW_TRANSITION_MS = 420L
        private const val DEFAULT_GLOW_COLOR = 0xFF60A5FA.toInt()
    }
}
