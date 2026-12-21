package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import cn.partialy.pm.R
import cn.partialy.pm.lyric.SecondaryLyricMode
import kotlin.math.roundToInt

/**
 * 歌词页右下角副歌词（音译/翻译）线条切换控件：
 * - 同时支持音译和翻译时呈现竖向小药丸（上「音」/ 下「译」互斥二选一）；
 * - 仅支持一种时呈现圆形单字按钮；
 * - 未激活为 60% 透明次级色（类似未唱歌词），激活态为 100% 纯白。
 */
class SecondaryLyricToggleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onSelectMode: ((SecondaryLyricMode) -> Unit)? = null

    private var hasTranslation = false
    private var hasRomanization = false
    private var effectiveMode = SecondaryLyricMode.OFF

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val shapeRect = RectF()
    private val activeBgRect = RectF()

    private val dm = resources.displayMetrics
    private val strokeWidthPx = 1.15f * dm.density
    private val dividerWidthPx = 0.85f * dm.density
    private val pillW = 24f * dm.density
    private val pillH = 42f * dm.density
    private val circleD = 26f * dm.density
    private val touchW = 38f * dm.density
    private val touchDualH = 50f * dm.density
    private val touchSingleH = 38f * dm.density

    private val inactiveColor = Color.argb(0x99, 0xBF, 0xBF, 0xBF)
    private val activeColor = Color.WHITE
    private val activeBgTint = Color.argb(0x22, 0xFF, 0xFF, 0xFF)

    init {
        isClickable = true
        isFocusable = true
        visibility = GONE
    }

    fun bind(
        hasTranslation: Boolean,
        hasRomanization: Boolean,
        effectiveMode: SecondaryLyricMode,
    ) {
        val visible = hasTranslation || hasRomanization
        val shapeChanged =
            (this.hasTranslation && this.hasRomanization) != (hasTranslation && hasRomanization) ||
                (visibility == VISIBLE) != visible
        this.hasTranslation = hasTranslation
        this.hasRomanization = hasRomanization
        this.effectiveMode = if (visible) effectiveMode else SecondaryLyricMode.OFF
        visibility = if (visible) VISIBLE else GONE
        contentDescription = buildContentDescription()
        if (shapeChanged) requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val targetW = touchW.roundToInt()
        val targetH = (if (hasTranslation && hasRomanization) touchDualH else touchSingleH).roundToInt()
        setMeasuredDimension(
            resolveSize(targetW, widthMeasureSpec),
            resolveSize(targetH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasTranslation && !hasRomanization) return

        val cx = width / 2f
        val cy = height / 2f
        strokePaint.strokeWidth = strokeWidthPx
        dividerPaint.strokeWidth = dividerWidthPx

        if (hasTranslation && hasRomanization) {
            drawPill(canvas, cx, cy)
        } else {
            drawCircle(canvas, cx, cy)
        }
    }

    private fun drawPill(canvas: Canvas, cx: Float, cy: Float) {
        val left = cx - pillW / 2f
        val top = cy - pillH / 2f
        val right = cx + pillW / 2f
        val bottom = cy + pillH / 2f
        val radius = pillW / 2f
        shapeRect.set(left, top, right, bottom)

        val romaActive = effectiveMode == SecondaryLyricMode.ROMANIZATION
        val transActive = effectiveMode == SecondaryLyricMode.TRANSLATION
        val anyActive = romaActive || transActive

        // 激活半区淡淡透白底托，保证线条清晰同时方便辨识选中半区
        if (anyActive) {
            canvas.save()
            val clipPath = android.graphics.Path().apply {
                addRoundRect(shapeRect, radius, radius, android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(clipPath)
            fillPaint.color = activeBgTint
            if (romaActive) {
                activeBgRect.set(left, top, right, cy)
            } else {
                activeBgRect.set(left, cy, right, bottom)
            }
            canvas.drawRect(activeBgRect, fillPaint)
            canvas.restore()
        }

        // 外框线条：关闭态 60% 次级色，激活态 100% 纯白
        strokePaint.color = if (anyActive) activeColor else inactiveColor
        canvas.drawRoundRect(shapeRect, radius, radius, strokePaint)

        // 中间分隔线
        dividerPaint.color = inactiveColor
        canvas.drawLine(left + strokeWidthPx, cy, right - strokeWidthPx, cy, dividerPaint)

        textPaint.textSize = 10.5f * dm.scaledDensity
        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f

        // 上半：音
        textPaint.color = if (romaActive) activeColor else inactiveColor
        textPaint.typeface = if (romaActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        canvas.drawText("音", cx, top + pillH * 0.25f + baselineOffset, textPaint)

        // 下半：译
        textPaint.color = if (transActive) activeColor else inactiveColor
        textPaint.typeface = if (transActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        canvas.drawText("译", cx, top + pillH * 0.75f + baselineOffset, textPaint)
    }

    private fun drawCircle(canvas: Canvas, cx: Float, cy: Float) {
        val radius = circleD / 2f
        val active = effectiveMode != SecondaryLyricMode.OFF

        if (active) {
            fillPaint.color = activeBgTint
            canvas.drawCircle(cx, cy, radius, fillPaint)
        }

        strokePaint.color = if (active) activeColor else inactiveColor
        canvas.drawCircle(cx, cy, radius, strokePaint)

        val label = if (hasTranslation) "译" else "音"
        textPaint.textSize = 11f * dm.scaledDensity
        textPaint.color = if (active) activeColor else inactiveColor
        textPaint.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        canvas.drawText(label, cx, cy + baselineOffset, textPaint)
    }

    private var downY = 0f
    private val pressDownInterpolator = DecelerateInterpolator()
    private val pressUpInterpolator = OvershootInterpolator(1.5f)

    private fun animatePressScale(pressed: Boolean) {
        animate().cancel()
        val target = if (pressed) 0.88f else 1f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            scaleX = target
            scaleY = target
            return
        }
        animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(if (pressed) 100L else 220L)
            .setInterpolator(if (pressed) pressDownInterpolator else pressUpInterpolator)
            .start()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || visibility != VISIBLE) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                animatePressScale(pressed = true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                animatePressScale(pressed = false)
                val x = event.x
                val y = event.y
                if (x in 0f..width.toFloat() && y in 0f..height.toFloat()) {
                    playSoundEffect(SoundEffectConstants.CLICK)
                    dispatchToggleClick((downY + y) / 2f)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animatePressScale(pressed = false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dispatchToggleClick(touchY: Float) {
        val next = if (hasTranslation && hasRomanization) {
            val clickedRoma = touchY < height / 2f
            if (clickedRoma) {
                if (effectiveMode == SecondaryLyricMode.ROMANIZATION) SecondaryLyricMode.OFF
                else SecondaryLyricMode.ROMANIZATION
            } else {
                if (effectiveMode == SecondaryLyricMode.TRANSLATION) SecondaryLyricMode.OFF
                else SecondaryLyricMode.TRANSLATION
            }
        } else {
            val onlyMode = if (hasTranslation) SecondaryLyricMode.TRANSLATION else SecondaryLyricMode.ROMANIZATION
            if (effectiveMode == SecondaryLyricMode.OFF) onlyMode else SecondaryLyricMode.OFF
        }
        onSelectMode?.invoke(next)
    }

    private fun buildContentDescription(): String = when {
        hasTranslation && hasRomanization -> when (effectiveMode) {
            SecondaryLyricMode.TRANSLATION -> context.getString(R.string.lyric_settings_secondary_translation)
            SecondaryLyricMode.ROMANIZATION -> context.getString(R.string.lyric_settings_secondary_romanization)
            SecondaryLyricMode.OFF -> context.getString(R.string.lyric_settings_secondary_off)
        }
        hasTranslation -> context.getString(R.string.lyric_settings_secondary_translation)
        hasRomanization -> context.getString(R.string.lyric_settings_secondary_romanization)
        else -> context.getString(R.string.lyric_settings_secondary_label)
    }
}
