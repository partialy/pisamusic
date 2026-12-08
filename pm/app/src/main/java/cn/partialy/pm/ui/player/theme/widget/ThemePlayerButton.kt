package cn.partialy.pm.ui.player.theme.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.animation.OvershootInterpolator
import androidx.appcompat.widget.AppCompatImageButton
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 播放页自绘按钮子类：
 * - 在自身 onDraw() 内基于局部圆心 (width/2, height/2) 顺序绘制「底壳层 -> super.onDraw(SVG) -> 前景霜花/积雪帽」
 * - 彻底消除外层叠绘错位与按压缩放分离问题
 * - 视觉圆底可独立缩至 38dp / 42dp / 56dp，同时保留完整 44-48dp 点击热区
 */
class ThemePlayerButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.imageButtonStyle,
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val overshootInterpolator = OvershootInterpolator(1.6f)

    var shellStyle: ButtonShellStyle = ButtonShellStyle.NONE
        private set

    var shellTintColor: Int = Color.rgb(188, 232, 255)
        private set

    var isPrimaryPlayButton: Boolean = false
        private set

    var shellDiameterDp: Float = 38f
        private set

    var frostSeed: Int = 1
        private set

    /** 当前按钮边缘结霜浓度 (0..1)，点击碎冰后回落，落雪中缓慢回涨。 */
    var frostLevel: Float = DEFAULT_FROST_LEVEL
        private set

    /** 当前按钮顶弧积雪帽厚度 (0..1)。 */
    var snowLevel: Float = DEFAULT_SNOW_LEVEL
        private set

    /** 点击时通知外部（例如触发前景碎冰粒子飞溅），不消费点击事件。 */
    var onButtonTapFeedback: ((button: ThemePlayerButton, shattered: Boolean) -> Unit)? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val snowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val snowHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val highlightRect = RectF()
    private val causticRect = RectF()
    private val clipPath = Path()
    private val snowPath = Path()

    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedShellRadius = 0f
    private var shadersDirty = true
    private var cachedFrostSprite: ButtonFrostSpriteCache.Sprite? = null

    fun configureShell(
        style: ButtonShellStyle,
        shellTint: Int,
        diameterDp: Float,
        isPrimary: Boolean = false,
        seed: Int = 1,
    ) {
        val styleChanged = shellStyle != style
        val tintChanged = shellTintColor != shellTint
        val sizeChanged = shellDiameterDp != diameterDp || isPrimaryPlayButton != isPrimary
        val seedChanged = frostSeed != seed

        shellStyle = style
        shellTintColor = shellTint
        shellDiameterDp = diameterDp.coerceIn(28f, 68f)
        isPrimaryPlayButton = isPrimary
        frostSeed = seed

        if (styleChanged || tintChanged || sizeChanged || seedChanged) {
            shadersDirty = true
            cachedFrostSprite = null
            if (style == ButtonShellStyle.NONE && (scaleX != 1f || scaleY != 1f)) {
                animate().cancel()
                scaleX = 1f
                scaleY = 1f
            }
            if (style == ButtonShellStyle.FROZEN && styleChanged) {
                frostLevel = (0.64f + (seed % 4) * 0.08f).coerceIn(0.55f, 0.96f)
                snowLevel = (0.58f + (seed % 3) * 0.10f).coerceIn(0.48f, 0.90f)
            }
            invalidate()
        }
    }

    /** 供下雪碰撞检测增加按钮积雪与冰霜。 */
    fun accumulateSnow(delta: Float) {
        if (shellStyle != ButtonShellStyle.FROZEN || delta <= 0f) return
        val nextSnow = (snowLevel + delta).coerceIn(0f, 1f)
        val nextFrost = (frostLevel + delta * 0.85f).coerceIn(0f, 1f)
        if (nextSnow != snowLevel || nextFrost != frostLevel) {
            snowLevel = nextSnow
            frostLevel = nextFrost
            invalidate()
        }
    }

    /** 点击震碎按钮表面冰霜与积雪帽，返回是否实际产生了碎冰效果。 */
    fun shatterOnTap(): Boolean {
        if (shellStyle != ButtonShellStyle.FROZEN) return false
        val hadIce = frostLevel > 0.2f || snowLevel > 0.15f
        frostLevel = (frostLevel * 0.25f).coerceAtLeast(0.12f)
        snowLevel = (snowLevel * 0.15f).coerceAtLeast(0.04f)
        invalidate()
        return hadIce
    }

    fun visualShellRadiusPx(): Float {
        if (width <= 0 || height <= 0) return shellDiameterDp * density * 0.5f
        val maxRadius = min(width, height) * 0.5f
        val desired = shellDiameterDp * density * 0.5f
        return if (isPrimaryPlayButton) {
            min(desired, maxRadius)
        } else {
            min(desired, (maxRadius - density * 1f).coerceAtLeast(desired * 0.8f))
        }
    }

    override fun setPressed(pressed: Boolean) {
        val changed = isPressed != pressed
        super.setPressed(pressed)
        if (!changed || shellStyle == ButtonShellStyle.NONE) return
        animatePressScale(pressed)
    }

    override fun performClick(): Boolean {
        val shattered = shatterOnTap()
        onButtonTapFeedback?.invoke(this, shattered)
        return super.performClick()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != cachedWidth || h != cachedHeight) {
            cachedWidth = w
            cachedHeight = h
            shadersDirty = true
            cachedFrostSprite = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        val style = shellStyle
        if (style == ButtonShellStyle.NONE || width <= 0 || height <= 0) {
            super.onDraw(canvas)
            return
        }

        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = visualShellRadiusPx()
        ensureShaders(cx, cy, radius)

        // 1. 底壳层（严格以局部圆心绘制）
        when (style) {
            ButtonShellStyle.FROSTED -> drawFrostedShell(canvas, cx, cy, radius)
            ButtonShellStyle.LIQUID -> drawLiquidShell(canvas, cx, cy, radius)
            ButtonShellStyle.FROZEN -> drawFrozenShell(canvas, cx, cy, radius)
            ButtonShellStyle.NONE -> Unit
        }

        // 2. 原生/SVG 图标层
        super.onDraw(canvas)

        // 3. 前景结冰霜花与顶弧积雪帽（仅 FROZEN）
        if (style == ButtonShellStyle.FROZEN) {
            drawFrozenForeground(canvas, cx, cy, radius)
        }
    }

    private fun animatePressScale(pressed: Boolean) {
        animate().cancel()
        val targetX = when {
            !pressed -> 1f
            shellStyle == ButtonShellStyle.LIQUID -> 0.94f
            else -> 0.88f
        }
        val targetY = when {
            !pressed -> 1f
            shellStyle == ButtonShellStyle.LIQUID -> 0.85f
            else -> 0.88f
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            scaleX = targetX
            scaleY = targetY
            return
        }
        animate()
            .scaleX(targetX)
            .scaleY(targetY)
            .setDuration(if (pressed) 110L else 220L)
            .setInterpolator(if (pressed) null else overshootInterpolator)
            .start()
    }

    private fun ensureShaders(cx: Float, cy: Float, radius: Float) {
        if (!shadersDirty && cachedShellRadius == radius) return
        shadersDirty = false
        cachedShellRadius = radius
        val safeR = radius.coerceAtLeast(1f)
        val tr = Color.red(shellTintColor)
        val tg = Color.green(shellTintColor)
        val tb = Color.blue(shellTintColor)

        when (shellStyle) {
            ButtonShellStyle.FROSTED -> {
                val topAlpha = if (isPrimaryPlayButton) 72 else 62
                val midAlpha = if (isPrimaryPlayButton) 56 else 42
                val botAlpha = if (isPrimaryPlayButton) 32 else 24
                fillPaint.shader = LinearGradient(
                    cx - safeR * 0.55f,
                    cy - safeR,
                    cx + safeR * 0.55f,
                    cy + safeR,
                    intArrayOf(
                        Color.argb(topAlpha, 255, 255, 255),
                        Color.argb(midAlpha, tr, tg, tb),
                        Color.argb(botAlpha, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.56f, 1f),
                    Shader.TileMode.CLAMP,
                )
                strokePaint.shader = LinearGradient(
                    cx,
                    cy - safeR,
                    cx,
                    cy + safeR,
                    intArrayOf(
                        Color.argb(if (isPrimaryPlayButton) 128 else 96, 255, 255, 255),
                        Color.argb(40, tr, tg, tb),
                        Color.argb(46, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                strokePaint.strokeWidth = 1f * density
            }

            ButtonShellStyle.LIQUID -> {
                fillPaint.shader = RadialGradient(
                    cx - safeR * 0.36f,
                    cy - safeR * 0.44f,
                    safeR * 1.45f,
                    intArrayOf(
                        Color.argb(if (isPrimaryPlayButton) 108 else 88, 255, 255, 255),
                        Color.argb(if (isPrimaryPlayButton) 68 else 48, tr, tg, tb),
                        Color.argb(18, tr, tg, tb),
                        Color.argb(if (isPrimaryPlayButton) 72 else 56, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.42f, 0.76f, 1f),
                    Shader.TileMode.CLAMP,
                )
                strokePaint.shader = LinearGradient(
                    cx - safeR * 0.4f,
                    cy - safeR,
                    cx + safeR * 0.4f,
                    cy + safeR,
                    intArrayOf(
                        Color.argb(if (isPrimaryPlayButton) 168 else 132, 255, 255, 255),
                        Color.argb(72, tr, tg, tb),
                        Color.argb(110, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
                strokePaint.strokeWidth = (if (isPrimaryPlayButton) 1.2f else 1f) * density

                val topArcTop = cy - safeR + 2.4f * density
                val topArcHeight = safeR * 0.62f
                highlightRect.set(
                    cx - safeR * 0.56f,
                    topArcTop,
                    cx + safeR * 0.56f,
                    topArcTop + topArcHeight,
                )
                highlightPaint.shader = LinearGradient(
                    cx,
                    highlightRect.top,
                    cx,
                    highlightRect.bottom,
                    Color.argb(156, 255, 255, 255),
                    Color.argb(0, 255, 255, 255),
                    Shader.TileMode.CLAMP,
                )

                val botArcBottom = cy + safeR - 1.8f * density
                val botArcHeight = safeR * 0.44f
                causticRect.set(
                    cx - safeR * 0.52f,
                    botArcBottom - botArcHeight,
                    cx + safeR * 0.52f,
                    botArcBottom,
                )
                causticPaint.shader = RadialGradient(
                    causticRect.centerX(),
                    causticRect.centerY(),
                    (causticRect.width() * 0.55f).coerceAtLeast(1f),
                    Color.argb(132, tr, tg, tb),
                    Color.argb(0, tr, tg, tb),
                    Shader.TileMode.CLAMP,
                )
            }

            ButtonShellStyle.FROZEN -> {
                fillPaint.shader = RadialGradient(
                    cx,
                    cy - safeR * 0.08f,
                    safeR,
                    intArrayOf(
                        Color.argb(if (isPrimaryPlayButton) 134 else 142, 14, 26, 46),
                        Color.argb(if (isPrimaryPlayButton) 104 else 112, 28, 52, 84),
                        Color.argb(if (isPrimaryPlayButton) 78 else 64, tr, tg, tb),
                    ),
                    floatArrayOf(0f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
                strokePaint.shader = null
                strokePaint.color = Color.argb(if (isPrimaryPlayButton) 128 else 92, 214, 240, 255)
                strokePaint.strokeWidth = 1f * density

                snowPaint.shader = LinearGradient(
                    cx,
                    cy - safeR - 4f * density,
                    cx,
                    cy - safeR * 0.45f,
                    Color.argb(248, 255, 255, 255),
                    Color.argb(215, 204, 236, 255),
                    Shader.TileMode.CLAMP,
                )
                snowHighlightPaint.shader = null
                snowHighlightPaint.color = Color.argb(220, 255, 255, 255)
            }

            ButtonShellStyle.NONE -> Unit
        }

        clipPath.reset()
        clipPath.addCircle(cx, cy, safeR, Path.Direction.CW)
    }

    private fun drawFrostedShell(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth * 0.5f, strokePaint)
    }

    private fun drawLiquidShell(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawOval(highlightRect, highlightPaint)
        canvas.drawOval(causticRect, causticPaint)
        canvas.restore()
        canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth * 0.5f, strokePaint)
    }

    private fun drawFrozenShell(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth * 0.5f, strokePaint)
    }

    private fun drawFrozenForeground(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val diameterPx = (radius * 2f).roundToInt().coerceAtLeast(8)
        val sprite = cachedFrostSprite?.takeIf { !it.bitmap.isRecycled }
            ?: ButtonFrostSpriteCache.getOrCreate(diameterPx, density, frostSeed)?.also {
                cachedFrostSprite = it
            }

        if (sprite != null && frostLevel > 0.02f) {
            spritePaint.alpha = (frostLevel.coerceIn(0f, 1f) * 255f).roundToInt()
            val left = cx - sprite.dimensionPx * 0.5f
            val top = cy - sprite.dimensionPx * 0.5f
            canvas.drawBitmap(sprite.bitmap, left, top, spritePaint)
        }

        if (snowLevel > 0.06f) {
            drawSnowCap(canvas, cx, cy, radius, snowLevel.coerceIn(0f, 1f))
        }
    }

    /**
     * 紧贴按钮顶弧绘制柔和 3D 起伏白色积雪帽（clipChildren="false" 保证播放键顶部微探出不裁切）。
     */
    private fun drawSnowCap(canvas: Canvas, cx: Float, cy: Float, radius: Float, level: Float) {
        val halfSpanRad = Math.toRadians((34.0 + 20.0 * level)).toFloat()
        val steps = 10
        val peakLift = (2.2f + 2.6f * level) * density * (if (isPrimaryPlayButton) 1.25f else 1f)
        val innerDrop = (1.6f + 2.0f * level) * density

        snowPath.reset()
        // 上缘：沿按钮顶弧外侧隆起的起伏雪脊
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val theta = -Math.PI.toFloat() * 0.5f - halfSpanRad + t * halfSpanRad * 2f
            val envelope = sin(t * Math.PI).toFloat()
            val mound = envelope * peakLift * (0.85f + 0.15f * sin(t * Math.PI * 3.0 + frostSeed).toFloat())
            val rOut = radius + mound
            val px = cx + cos(theta.toDouble()).toFloat() * rOut
            val py = cy + sin(theta.toDouble()).toFloat() * rOut
            if (i == 0) snowPath.moveTo(px, py) else snowPath.lineTo(px, py)
        }
        // 下缘：紧贴圆弧内侧微微垂落的融雪边
        for (i in steps downTo 0) {
            val t = i.toFloat() / steps
            val theta = -Math.PI.toFloat() * 0.5f - halfSpanRad + t * halfSpanRad * 2f
            val envelope = sin(t * Math.PI).toFloat()
            val rIn = radius - envelope * innerDrop * (0.75f + 0.25f * cos(t * Math.PI * 2.0 + frostSeed).toFloat())
            val px = cx + cos(theta.toDouble()).toFloat() * rIn
            val py = cy + sin(theta.toDouble()).toFloat() * rIn
            snowPath.lineTo(px, py)
        }
        snowPath.close()

        snowPaint.alpha = (level * 245f).roundToInt().coerceIn(30, 245)
        canvas.drawPath(snowPath, snowPaint)

        // 雪脊顶部一线微亮高光
        snowHighlightPaint.alpha = (level * 175f).roundToInt().coerceIn(0, 175)
        canvas.drawOval(
            cx - radius * 0.34f,
            cy - radius - peakLift * 0.55f,
            cx + radius * 0.26f,
            cy - radius + 0.8f * density,
            snowHighlightPaint,
        )
    }

    companion object {
        private const val DEFAULT_FROST_LEVEL = 0.72f
        private const val DEFAULT_SNOW_LEVEL = 0.66f
    }
}
