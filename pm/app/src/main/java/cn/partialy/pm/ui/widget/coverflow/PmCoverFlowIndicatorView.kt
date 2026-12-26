package cn.partialy.pm.ui.widget.coverflow

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 底部指示器（支持滑动窗口圆点与纯数字 `1/30` 两种样式）：
 * - itemCount <= 1 时自动隐藏；
 * - [PmCoverFlowIndicatorStyle.DOTS]：`<= maxVisibleIndicators` 时全量展示，超出时到达居中锚点后
 *   窗口随滚动滑动，左右按需显示 `4.5dp → 3.5dp → 2.5dp` 渐缩渐隐微缩圆点，并在中部切换时
 *   驱动「向下一个跳出 + 平滑回中」连续位移动画；
 * - [PmCoverFlowIndicatorStyle.NUMBER]：居中绘制纯数字 `${activeIndex + 1}/$itemCount`。
 */
internal class PmCoverFlowIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onDotClick: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val dotSizePx = 6f * density
    private val activeWidthPx = 22f * density
    private val dotGapPx = 6f * density
    private val cornerRadiusPx = dotSizePx * 0.5f

    // 两侧渐缩渐隐 3 个微缩圆点（由内向外：4.5 -> 3.5 -> 2.5dp）
    private val ellipsisSizesPx = floatArrayOf(4.5f * density, 3.5f * density, 2.5f * density)
    private val ellipsisAlphas = floatArrayOf(0.78f, 0.54f, 0.34f)
    private val ellipsisDotGapPx = 3f * density
    private val ellipsisGroupGapPx = 6f * density
    private val ellipsisGroupWidthPx = ellipsisSizesPx.sum() + ellipsisDotGapPx * 2f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ellipsisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val numberTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val dotRect = RectF()
    private val fillRect = RectF()
    private val hitTargets = ArrayList<HitTarget>(16)

    private var indicatorStyle = PmCoverFlowIndicatorStyle.DOTS
    private var itemCount = 0
    private var activeIndex = 0
    private var maxVisibleIndicators = PmCoverFlowMath.DEFAULT_MAX_VISIBLE_INDICATORS
    private var currentWindow = PmCoverFlowMath.computeIndicatorWindow(0, 0, maxVisibleIndicators)
    private var activeSlotInWindow = 0
    private var previousSlotInWindow = 0
    private var windowShiftDir = 0
    private var transitionFraction = 1f
    private var fillProgress = 1f
    private var transitionAnimator: ValueAnimator? = null

    private var trackBaseColor = 0x5C94A3B8
    private var gradientStart = 0xFF2563EB.toInt()
    private var gradientEnd = 0xFF38BDF8.toInt()
    private var fillShaderLeft = Float.NaN
    private var fillShaderRight = Float.NaN

    private data class HitTarget(
        val centerX: Float,
        val targetIndex: Int,
        val hitRadiusPx: Float,
    )

    init {
        refreshThemeColors()
    }

    fun setIndicatorStyle(style: PmCoverFlowIndicatorStyle) {
        if (indicatorStyle == style) return
        indicatorStyle = style
        transitionAnimator?.cancel()
        transitionAnimator = null
        windowShiftDir = 0
        transitionFraction = 1f
        invalidate()
    }

    fun setMaxVisibleIndicators(count: Int) {
        val safe = count.coerceAtLeast(PmCoverFlowMath.MIN_VISIBLE_INDICATORS)
        if (safe == maxVisibleIndicators) return
        maxVisibleIndicators = safe
        updateState(itemCount, activeIndex, animate = false)
    }

    fun updateState(count: Int, index: Int, animate: Boolean) {
        val safeCount = count.coerceAtLeast(0)
        val safeIndex = if (safeCount > 0) index.coerceIn(0, safeCount - 1) else 0
        val countChanged = safeCount != itemCount
        val prevWindowStart = currentWindow.windowStart
        val nextWindow = PmCoverFlowMath.computeIndicatorWindow(safeCount, safeIndex, maxVisibleIndicators)
        val windowDelta = nextWindow.windowStart - prevWindowStart
        val slotChanged = nextWindow.activeSlotInWindow != activeSlotInWindow

        itemCount = safeCount
        activeIndex = safeIndex
        currentWindow = nextWindow
        visibility = if (safeCount <= 1) GONE else VISIBLE

        if (indicatorStyle == PmCoverFlowIndicatorStyle.NUMBER) {
            previousSlotInWindow = nextWindow.activeSlotInWindow
            activeSlotInWindow = nextWindow.activeSlotInWindow
            windowShiftDir = 0
            transitionFraction = 1f
            transitionAnimator?.cancel()
            transitionAnimator = null
            invalidate()
            return
        }

        if (countChanged || (windowDelta == 0 && !slotChanged)) {
            previousSlotInWindow = nextWindow.activeSlotInWindow
            activeSlotInWindow = nextWindow.activeSlotInWindow
            windowShiftDir = 0
            transitionFraction = 1f
            transitionAnimator?.cancel()
            transitionAnimator = null
            invalidate()
            return
        }

        if (windowDelta != 0) {
            // 中部窗口滑动：让新激活胶囊从相邻位展开并随圆点带平滑回中，旧激活点收缩滑离
            windowShiftDir = if (windowDelta > 0) 1 else -1
            previousSlotInWindow = (nextWindow.activeSlotInWindow - windowShiftDir)
                .coerceIn(0, (nextWindow.windowCount - 1).coerceAtLeast(0))
            activeSlotInWindow = nextWindow.activeSlotInWindow
        } else {
            windowShiftDir = 0
            previousSlotInWindow = activeSlotInWindow
            activeSlotInWindow = nextWindow.activeSlotInWindow
        }

        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            windowShiftDir = 0
            transitionFraction = 1f
            invalidate()
            return
        }

        transitionAnimator?.cancel()
        transitionFraction = 0f
        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = TRANSITION_DURATION_MS
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener {
                transitionFraction = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (transitionAnimator === animation) {
                        transitionAnimator = null
                        windowShiftDir = 0
                        transitionFraction = 1f
                        invalidate()
                    }
                }
            })
            start()
        }
    }

    fun setProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (fillProgress == clamped) return
        fillProgress = clamped
        if (indicatorStyle == PmCoverFlowIndicatorStyle.DOTS) {
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (18f * density).roundToInt()
        val w = resolveSize(MeasureSpec.getSize(widthMeasureSpec), widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshThemeColors()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        transitionAnimator?.cancel()
        transitionAnimator = null
        windowShiftDir = 0
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (itemCount <= 1) return

        val cy = height * 0.5f
        if (indicatorStyle == PmCoverFlowIndicatorStyle.NUMBER) {
            val text = "${activeIndex + 1}/$itemCount"
            val baseline = cy - (numberTextPaint.descent() + numberTextPaint.ascent()) * 0.5f
            canvas.drawText(text, width * 0.5f, baseline, numberTextPaint)
            return
        }

        val win = currentWindow
        if (win.windowCount <= 0) return

        hitTargets.clear()
        val mainDotsW = (win.windowCount - 1) * dotSizePx + activeWidthPx + (win.windowCount - 1) * dotGapPx
        val leftSideW = if (win.hasLeftMore) ellipsisGroupWidthPx + ellipsisGroupGapPx else 0f
        val rightSideW = if (win.hasRightMore) ellipsisGroupGapPx + ellipsisGroupWidthPx else 0f
        val totalW = leftSideW + mainDotsW + rightSideW

        var cursorX = (width - totalW) * 0.5f
        val baseAlpha = Color.alpha(trackBaseColor)
        val baseRgb = trackBaseColor and 0x00FFFFFF

        // 左侧微缩省略点（由外向内递增：2.5 -> 3.5 -> 4.5dp）
        if (win.hasLeftMore) {
            val groupStartX = cursorX
            for (k in 2 downTo 0) {
                val d = ellipsisSizesPx[k]
                ellipsisPaint.color = ((baseAlpha * ellipsisAlphas[k]).roundToInt().coerceIn(0, 255) shl 24) or baseRgb
                canvas.drawCircle(cursorX + d * 0.5f, cy, d * 0.5f, ellipsisPaint)
                cursorX += d + if (k > 0) ellipsisDotGapPx else 0f
            }
            hitTargets.add(
                HitTarget(
                    centerX = groupStartX + ellipsisGroupWidthPx * 0.5f,
                    targetIndex = (win.windowStart - 1).coerceAtLeast(0),
                    hitRadiusPx = ellipsisGroupWidthPx * 0.65f,
                ),
            )
            cursorX += ellipsisGroupGapPx
        }

        // 主圆点与选中动态胶囊（裁剪到主圆点带，防止中部滑移过渡时盖住两侧省略点）
        val mainStartX = cursorX
        val stepPx = dotSizePx + dotGapPx
        val shiftX = if (windowShiftDir != 0 && transitionFraction < 1f) {
            windowShiftDir * stepPx * (1f - transitionFraction)
        } else {
            0f
        }
        val top = cy - dotSizePx * 0.5f
        val bottom = cy + dotSizePx * 0.5f

        val save = canvas.save()
        canvas.clipRect(mainStartX, 0f, mainStartX + mainDotsW, height.toFloat())

        // 过渡期间补绘 1 个滑出边缘的离场圆点，保证圆点带连续不断裂
        if (shiftX > 0.5f) {
            val extraLeft = mainStartX + shiftX - stepPx
            dotRect.set(extraLeft, top, extraLeft + dotSizePx, bottom)
            canvas.drawRoundRect(dotRect, cornerRadiusPx, cornerRadiusPx, trackPaint)
        } else if (shiftX < -0.5f) {
            val extraRight = mainStartX + mainDotsW + shiftX + dotGapPx
            dotRect.set(extraRight, top, extraRight + dotSizePx, bottom)
            canvas.drawRoundRect(dotRect, cornerRadiusPx, cornerRadiusPx, trackPaint)
        }

        var drawX = mainStartX + shiftX
        for (i in 0 until win.windowCount) {
            val w = when {
                i == activeSlotInWindow -> dotSizePx + (activeWidthPx - dotSizePx) * transitionFraction
                i == previousSlotInWindow && transitionFraction < 1f -> activeWidthPx - (activeWidthPx - dotSizePx) * transitionFraction
                else -> dotSizePx
            }
            dotRect.set(drawX, top, drawX + w, bottom)
            hitTargets.add(
                HitTarget(
                    centerX = dotRect.centerX(),
                    targetIndex = win.windowStart + i,
                    hitRadiusPx = (w * 0.5f + dotGapPx * 0.6f).coerceAtLeast(10f * density),
                ),
            )
            canvas.drawRoundRect(dotRect, cornerRadiusPx, cornerRadiusPx, trackPaint)

            if (i == activeSlotInWindow && fillProgress > 0.01f) {
                val fillW = (w * fillProgress).coerceAtLeast(dotSizePx * fillProgress.coerceAtMost(1f))
                fillRect.set(drawX, top, (drawX + fillW).coerceAtMost(drawX + w), bottom)
                ensureFillShader(drawX, drawX + w)
                canvas.drawRoundRect(fillRect, cornerRadiusPx, cornerRadiusPx, fillPaint)
            }
            drawX += w + if (i < win.windowCount - 1) dotGapPx else 0f
        }
        canvas.restoreToCount(save)

        cursorX = mainStartX + mainDotsW

        // 右侧微缩省略点（由内向外递减：4.5 -> 3.5 -> 2.5dp）
        if (win.hasRightMore) {
            cursorX += ellipsisGroupGapPx
            val groupStartX = cursorX
            for (k in 0..2) {
                val d = ellipsisSizesPx[k]
                ellipsisPaint.color = ((baseAlpha * ellipsisAlphas[k]).roundToInt().coerceIn(0, 255) shl 24) or baseRgb
                canvas.drawCircle(cursorX + d * 0.5f, cy, d * 0.5f, ellipsisPaint)
                cursorX += d + if (k < 2) ellipsisDotGapPx else 0f
            }
            hitTargets.add(
                HitTarget(
                    centerX = groupStartX + ellipsisGroupWidthPx * 0.5f,
                    targetIndex = (win.windowStart + win.windowCount).coerceAtMost(itemCount - 1),
                    hitRadiusPx = ellipsisGroupWidthPx * 0.65f,
                ),
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (indicatorStyle == PmCoverFlowIndicatorStyle.NUMBER || itemCount < 2 || onDotClick == null) {
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            var best: HitTarget? = null
            var bestDist = Float.MAX_VALUE
            val touchX = event.x
            for (target in hitTargets) {
                val dist = abs(touchX - target.centerX)
                if (dist < bestDist && dist <= target.hitRadiusPx) {
                    bestDist = dist
                    best = target
                }
            }
            if (best != null) {
                onDotClick?.invoke(best.targetIndex)
                return true
            }
        }
        return event.actionMasked == MotionEvent.ACTION_DOWN
    }

    private fun ensureFillShader(left: Float, right: Float) {
        if (fillShaderLeft == left && fillShaderRight == right && fillPaint.shader != null) return
        fillShaderLeft = left
        fillShaderRight = right
        fillPaint.shader = LinearGradient(
            left,
            0f,
            right.coerceAtLeast(left + 1f),
            0f,
            gradientStart,
            gradientEnd,
            Shader.TileMode.CLAMP,
        )
    }

    private fun refreshThemeColors() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (isNight) {
            trackBaseColor = 0x38FFFFFF
            gradientStart = 0xFFE2B35D.toInt()
            gradientEnd = 0xFFF5D896.toInt()
            numberTextPaint.color = Color.argb(230, 243, 244, 248)
        } else {
            trackBaseColor = 0x5C94A3B8
            gradientStart = 0xFF2563EB.toInt()
            gradientEnd = 0xFF38BDF8.toInt()
            numberTextPaint.color = 0xFF334155.toInt()
        }
        trackPaint.color = trackBaseColor
        fillShaderLeft = Float.NaN
        fillShaderRight = Float.NaN
    }

    companion object {
        private const val TRANSITION_DURATION_MS = 240L
    }
}
