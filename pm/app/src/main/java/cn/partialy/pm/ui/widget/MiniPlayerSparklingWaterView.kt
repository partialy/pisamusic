package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 52dp 迷你播放器「气泡水」Canvas 动画底盘：
 * - 底部稀疏冒泡（三级层次：微泡、空心中泡、带反光弧大气泡），状态阻尼联动；
 * - 点击落点单道拟真圆形折射水波（微凹散光 + 惊起 2 颗微泡 + 波谷暗影 + 波峰柔光 + 定向焦散高光弧 + 波前推气泡）；
 * - 对象池与单位圆 Shader 复用，绘制循环零对象分配；支持 30/60/90/120/不限帧率。
 */
class MiniPlayerSparklingWaterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private class Bubble {
        var tier: Int = 0
        var radiusPx: Float = 0f
        var baseX: Float = 0f
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var speedPx: Float = 0f
        var swayAmpPx: Float = 0f
        var swayFreq: Float = 0f
        var phase: Float = 0f
        var ageSec: Float = 0f
        var alphaSeed: Float = 1f
    }

    private class SparkBubble {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var radiusPx: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var lifeSec: Float = 0f
        var maxLifeSec: Float = 1f
    }

    private class Ripple {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var maxRadiusPx: Float = 0f
        var elapsedMs: Float = 0f
        var durationMs: Float = 2100f
        var prevPrimaryR: Float = 0f
        var seed: Float = 0f
        val sparks = Array(2) { SparkBubble() }
    }

    private val density = resources.displayMetrics.density
    private val choreographer = Choreographer.getInstance()
    private val random = Random(System.nanoTime())

    private val bubbles = Array(MAX_BUBBLES) { Bubble() }
    private val ripples = Array(MAX_RIPPLES) { Ripple() }
    private var nextRippleSlot = 0

    private var config = MiniPlayerAppearanceConfig()

    /** 设置预览等无实时磨砂背景的场景下绘制柔和实底渐变。 */
    var drawSolidFallbackBackground: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            lastShaderPrimary = 0
            invalidate()
        }
    private var isPlaying = false
    private var isBuffering = false
    private var playWhenReady = false
    private var active = false
    private var initializedBubbles = false

    private var flowFactor = 1.0f
    private var sheenTimeSec = random.nextFloat() * 10f
    private var autoRippleOriginXPx: Float = -1f
    private var autoRippleOriginYPx: Float = -1f
    private var autoRippleElapsedMs: Float = 0f
    private val tempTargetLoc = IntArray(2)
    private val tempSelfLoc = IntArray(2)

    private var currentPalette = MiniPlayerWaterPalette.ICE_BLUE
    private var fromPalette = currentPalette
    private var targetPalette = currentPalette
    private var paletteAnimProgress = 1f

    var onPaletteInterpolated: ((MiniPlayerAccentPalette) -> Unit)? = null

    private var frameScheduled = false
    private var lastFrameNanos = 0L
    private var lastRenderedNanos = 0L

    // 复用绘制工具（零 onDraw 分配）
    private val solidBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val baseGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bubbleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dimplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val swellShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val swellGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()
    private val shaderMatrix = Matrix()

    // 单位圆 / 单位渐变 Shader（仅在尺寸或色板变化时重建）
    private var unitCausticLightShader: RadialGradient? = null
    private var unitCausticGlowShader: RadialGradient? = null
    private var unitBubbleWallShader: RadialGradient? = null
    private var unitDimpleShader: RadialGradient? = null

    // 复用波纹环带渐变数组（避免每帧分配数组）
    private val swellShadowColors = IntArray(4)
    private val swellShadowStops = FloatArray(4)
    private val swellGlowColors = IntArray(4)
    private val swellGlowStops = FloatArray(4)

    private var lastShaderNightMode: Boolean? = null
    private var lastShaderPrimary: Int = 0
    private var lastShaderLight: Int = 0
    private var lastShaderGlow: Int = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!canRunFrames()) {
                lastFrameNanos = 0L
                lastRenderedNanos = 0L
                return
            }

            val minIntervalNanos = targetFrameIntervalNanos()
            if (minIntervalNanos > 0L && lastRenderedNanos != 0L) {
                val sinceRender = frameTimeNanos - lastRenderedNanos
                if (sinceRender < minIntervalNanos - FRAME_JITTER_ALLOWANCE_NANOS) {
                    scheduleNextFrame()
                    return
                }
            }

            val dtSec = if (lastRenderedNanos == 0L) {
                1f / 30f
            } else {
                ((frameTimeNanos - lastRenderedNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            lastRenderedNanos = frameTimeNanos

            stepPhysics(dtSec)
            invalidate()

            if (needsContinuousFrames()) {
                scheduleNextFrame()
            } else {
                lastFrameNanos = 0L
                lastRenderedNanos = 0L
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun applyConfig(newConfig: MiniPlayerAppearanceConfig) {
        val normalized = newConfig.normalized()
        val modeChanged = config.backdropMode != normalized.backdropMode
        config = normalized
        if (!normalized.backdropMode.isWaterEnabled) {
            clearRipples()
            stopFrameLoop()
            visibility = GONE
            return
        }
        if (visibility != VISIBLE) {
            visibility = VISIBLE
        }
        if (modeChanged || width > 0 && height > 0) {
            rebuildStaticShaders(force = true)
        }
        invalidate()
        syncFrameLoop()
    }

    fun setPlaybackState(playing: Boolean, buffering: Boolean, playWhenReady: Boolean) {
        this.isPlaying = playing
        this.isBuffering = buffering
        this.playWhenReady = playWhenReady
        if (!playing || !playWhenReady) {
            autoRippleElapsedMs = 0f
        }
        syncFrameLoop()
    }

    fun setTargetPalette(palette: MiniPlayerAccentPalette, animate: Boolean) {
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !canRunFrames()) {
            fromPalette = palette
            targetPalette = palette
            currentPalette = palette
            paletteAnimProgress = 1f
            rebuildPaletteShadersIfNeeded()
            onPaletteInterpolated?.invoke(currentPalette)
            invalidate()
            return
        }
        if (targetPalette == palette) return
        fromPalette = currentPalette
        targetPalette = palette
        paletteAnimProgress = 0f
        syncFrameLoop()
    }

    fun getCurrentPalette(): MiniPlayerAccentPalette = currentPalette

    fun setActive(active: Boolean) {
        if (this.active == active) return
        this.active = active
        if (!active) {
            stopFrameLoop()
        } else {
            autoRippleElapsedMs = 0f
            invalidate()
            syncFrameLoop()
        }
    }

    /** 设置封面位置定时波纹的发射圆心（相对本 View 坐标）。 */
    fun setAutoRippleOrigin(xPx: Float, yPx: Float) {
        autoRippleOriginXPx = xPx
        autoRippleOriginYPx = yPx
    }

    /** 重置定时波纹计时器；[fireSoon] 为 true 时约 450ms 后先触发一轮预览波纹。 */
    fun resetAutoRippleTimer(fireSoon: Boolean = false) {
        val intervalMs = config.autoRippleFrequency.intervalMs
        autoRippleElapsedMs = if (fireSoon && isPlaying && playWhenReady && intervalMs > 0L) {
            (intervalMs - 450L).coerceAtLeast(0L).toFloat()
        } else {
            0f
        }
        syncFrameLoop()
    }

    /** 在指定子控件（如播放键或队列键）中心触发一道水波。 */
    fun triggerRippleAtViewCenter(target: View) {
        if (!config.backdropMode.isWaterEnabled || width <= 0 || height <= 0) return
        if (!target.isAttachedToWindow || !isAttachedToWindow) return
        target.getLocationInWindow(tempTargetLoc)
        getLocationInWindow(tempSelfLoc)
        val cx = (tempTargetLoc[0] - tempSelfLoc[0]) + target.width * 0.5f
        val cy = (tempTargetLoc[1] - tempSelfLoc[1]) + target.height * 0.5f
        triggerRipple(cx, cy)
    }

    fun triggerRipple(xPx: Float, yPx: Float) {
        if (!config.backdropMode.isWaterEnabled || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = xPx.coerceIn(0f, w)
        val cy = yPx.coerceIn(0f, h)
        val maxDx = max(cx, w - cx)
        val maxDy = max(cy, h - cy)
        val maxR = hypot(maxDx, maxDy) + 18f * density

        val slot = ripples[nextRippleSlot]
        nextRippleSlot = (nextRippleSlot + 1) % MAX_RIPPLES
        slot.active = true
        slot.x = cx
        slot.y = cy
        slot.maxRadiusPx = maxR
        slot.elapsedMs = 0f
        slot.durationMs = config.rippleDurationMs.toFloat()
        slot.prevPrimaryR = 0f
        slot.seed = random.nextFloat() * (PI.toFloat() * 2f)

        for (k in slot.sparks.indices) {
            val sp = slot.sparks[k]
            sp.active = true
            sp.x = cx + (random.nextFloat() - 0.5f) * 14f * density
            sp.y = cy + (random.nextFloat() - 0.5f) * 8f * density
            sp.radiusPx = (1.1f + random.nextFloat() * 1.1f) * density
            sp.vx = (random.nextFloat() - 0.5f) * 8f * density
            sp.vy = -(7f + random.nextFloat() * 6f) * density
            sp.lifeSec = 0f
            sp.maxLifeSec = 1.1f + random.nextFloat() * 0.7f
        }

        syncFrameLoop()
    }

    fun release() {
        active = false
        stopFrameLoop()
        clearRipples()
        onPaletteInterpolated = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            stopFrameLoop()
        } else {
            syncFrameLoop()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        if (!initializedBubbles) {
            initializedBubbles = true
            for (i in bubbles.indices) {
                initBubble(bubbles[i], i, scatterY = true, widthPx = w.toFloat(), heightPx = h.toFloat())
            }
        }
        rebuildStaticShaders(force = true)
    }

    override fun onDraw(canvas: Canvas) {
        if (!config.backdropMode.isWaterEnabled || width <= 0 || height <= 0) return
        rebuildPaletteShadersIfNeeded()

        val w = width.toFloat()
        val h = height.toFloat()
        val dark = isNightTheme()
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()

        // 0. 实底渐变背景（用于设置预览等无实时磨砂背景的场景）
        if (drawSolidFallbackBackground) {
            canvas.drawRect(0f, 0f, w, h, solidBgPaint)
        }

        // 1. 底部柔和液体氛围底光
        canvas.drawRect(0f, 0f, w, h, baseGlowPaint)

        // 2. 底部 2 条超慢漂移折射光斑
        val sheenX1 = w * (0.28f + 0.14f * sin(sheenTimeSec * 0.24f))
        val sheenX2 = w * (0.72f + 0.13f * cos(sheenTimeSec * 0.18f + 1.2f))
        drawCausticSpot(
            canvas = canvas,
            shader = unitCausticLightShader,
            cx = sheenX1,
            cy = h + 4f * density,
            rx = w * 0.28f,
            ry = 22f * density,
            alpha = if (dark) 0.13f else 0.14f,
        )
        drawCausticSpot(
            canvas = canvas,
            shader = unitCausticGlowShader,
            cx = sheenX2,
            cy = h + 6f * density,
            rx = w * 0.24f,
            ry = 18f * density,
            alpha = if (dark) 0.09f else 0.16f,
        )

        // 3. 底部稀疏冒泡（三级层次）
        val activeCount = config.bubbleCount.coerceIn(0, MAX_BUBBLES)
        val bAlphaMul = config.bubbleAlphaX100 / 100f
        val topFadeZone = h * 0.26f
        val primary = currentPalette.primary
        val light = currentPalette.light
        val glow = currentPalette.glow

        for (i in 0 until activeCount) {
            val b = bubbles[i]
            if (b.y - b.radiusPx > h + 2f * density || b.y + b.radiusPx < -2f * density) continue

            val birthScale = if (reduceMotion) 1f else min(1f, b.ageSec / 0.42f)
            val r = b.radiusPx * (0.55f + 0.45f * birthScale)
            val topFade = ((b.y - 2f * density) / topFadeZone).coerceIn(0f, 1f)
            val bottomFade = ((h + b.radiusPx - b.y) / (b.radiusPx * 2f + 6f * density)).coerceIn(0f, 1f)
            val alpha = (birthScale * topFade * bottomFade * b.alphaSeed * bAlphaMul).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue

            if (b.tier == 0) {
                bubbleFillPaint.shader = null
                bubbleFillPaint.color = if (dark) glow else primary
                bubbleFillPaint.alpha = ((if (dark) 0.42f else 0.28f) * alpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(b.x, b.y, r, bubbleFillPaint)
            } else {
                // 空心玻璃气泡内壁渐变（复用单位圆 Shader）
                val wallShader = unitBubbleWallShader
                if (wallShader != null) {
                    shaderMatrix.setScale(r, r)
                    shaderMatrix.postTranslate(b.x, b.y)
                    wallShader.setLocalMatrix(shaderMatrix)
                    bubbleFillPaint.shader = wallShader
                    bubbleFillPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    canvas.drawCircle(b.x, b.y, r, bubbleFillPaint)
                }

                // 细亮描边
                bubbleStrokePaint.strokeWidth = (if (b.tier == 2) 1.05f else 0.85f) * density
                bubbleStrokePaint.color = if (dark) glow else primary
                bubbleStrokePaint.alpha = ((if (dark) 0.56f else 0.36f) * alpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(b.x, b.y, r, bubbleStrokePaint)

                // 左上角高光亮点
                bubbleFillPaint.shader = null
                bubbleFillPaint.color = Color.WHITE
                bubbleFillPaint.alpha = ((if (dark) 0.78f else 0.92f) * alpha * 255f).roundToInt().coerceIn(0, 255)
                val hlR = max(0.65f * density, r * 0.24f)
                canvas.drawCircle(b.x - r * 0.34f, b.y - r * 0.34f, hlR, bubbleFillPaint)

                // 大气泡右下微弱反光弧
                if (b.tier == 2) {
                    val arcR = r * 0.76f
                    arcRect.set(b.x - arcR, b.y - arcR, b.x + arcR, b.y + arcR)
                    bubbleStrokePaint.strokeWidth = 0.7f * density
                    bubbleStrokePaint.color = if (dark) light else Color.WHITE
                    bubbleStrokePaint.alpha = ((if (dark) 0.32f else 0.65f) * alpha * 255f).roundToInt().coerceIn(0, 255)
                    canvas.drawArc(arcRect, 14f, 52f, false, bubbleStrokePaint)
                }
            }
        }

        // 4. 点击单道拟真圆形水波
        val rAlphaMul = config.rippleAlphaX100 / 100f
        for (i in ripples.indices) {
            val rp = ripples[i]
            if (!rp.active) continue

            // 落点惊起微气泡
            for (k in rp.sparks.indices) {
                val sp = rp.sparks[k]
                if (!sp.active) continue
                val spT = (sp.lifeSec / sp.maxLifeSec).coerceIn(0f, 1f)
                val spAlpha = sin(spT * PI.toFloat()) * 0.72f * bAlphaMul
                if (spAlpha <= 0.01f) continue

                bubbleFillPaint.shader = null
                bubbleFillPaint.color = Color.WHITE
                bubbleFillPaint.alpha = ((if (dark) 0.65f else 0.85f) * spAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(sp.x, sp.y, sp.radiusPx, bubbleFillPaint)

                bubbleStrokePaint.strokeWidth = 0.65f * density
                bubbleStrokePaint.color = if (dark) glow else primary
                bubbleStrokePaint.alpha = ((if (dark) 0.45f else 0.32f) * spAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(sp.x, sp.y, sp.radiusPx, bubbleStrokePaint)
            }

            // 落点前 420ms 水面微凹散光
            if (rp.elapsedMs < 420f) {
                val dt0 = (rp.elapsedMs / 420f).coerceIn(0f, 1f)
                val ease0 = 1f - (1f - dt0).pow(2.2f)
                val dimpleR = (4f + 20f * ease0) * density
                val dimpleA = ((1f - dt0).pow(1.4f) * rAlphaMul).coerceIn(0f, 1f)
                val dimpleShader = unitDimpleShader
                if (dimpleShader != null && dimpleA > 0.01f) {
                    shaderMatrix.setScale(dimpleR, dimpleR)
                    shaderMatrix.postTranslate(rp.x, rp.y)
                    dimpleShader.setLocalMatrix(shaderMatrix)
                    dimplePaint.shader = dimpleShader
                    dimplePaint.alpha = (dimpleA * 255f).roundToInt().coerceIn(0, 255)
                    canvas.drawCircle(rp.x, rp.y, dimpleR, dimplePaint)
                }
            }

            if (reduceMotion) continue

            if (rp.elapsedMs > 0f && rp.elapsedMs < rp.durationMs) {
                val t = (rp.elapsedMs / rp.durationMs).coerceIn(0f, 1f)
                val ease = 1f - (1f - t).pow(2.75f)
                val radiusPx = 3f * density + (rp.maxRadiusPx - 3f * density) * ease
                val envIn = min(1f, t / 0.10f)
                val envOut = (1f - t).pow(1.18f)
                val alpha = (envIn * envOut * rAlphaMul).coerceIn(0f, 1f)
                val bandW = 28f * density * (0.72f + 0.52f * ease)
                drawWaterSwell(
                    canvas = canvas,
                    cx = rp.x,
                    cy = rp.y,
                    radiusPx = radiusPx,
                    bandWPx = bandW,
                    alpha = alpha,
                    t = t,
                    dark = dark,
                    seed = rp.seed,
                )
            }
        }
    }

    private fun drawCausticSpot(
        canvas: Canvas,
        shader: RadialGradient?,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        alpha: Float,
    ) {
        if (shader == null || rx <= 1f || ry <= 1f) return
        shaderMatrix.setScale(rx, ry)
        shaderMatrix.postTranslate(cx, cy)
        shader.setLocalMatrix(shaderMatrix)
        causticPaint.shader = shader
        causticPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, causticPaint)
    }

    private fun drawWaterSwell(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        bandWPx: Float,
        alpha: Float,
        t: Float,
        dark: Boolean,
        seed: Float,
    ) {
        if (alpha <= 0.008f || radiusPx <= 2f * density) return
        val p = currentPalette

        // 1. 波谷暗影层（严格使用 innerR..outerR 空心环带，避免大半径时整圆发虚）
        val innerShadowR = max(0f, radiusPx - bandWPx * 1.15f)
        val outerShadowR = radiusPx + bandWPx * 0.22f
        if (outerShadowR > innerShadowR + 1f) {
            val sx = cx + 1.8f * density
            val sy = cy + 2.2f * density
            val inStop = (innerShadowR / outerShadowR).coerceIn(0f, 0.96f)
            val span = 1f - inStop
            val shadowBase = if (dark) {
                0x00060E1C
            } else {
                Color.rgb(
                    (Color.red(p.primary) * 0.32f).roundToInt(),
                    (Color.green(p.primary) * 0.50f).roundToInt(),
                    (Color.blue(p.primary) * 0.74f).roundToInt(),
                ) and 0x00FFFFFF
            }
            val shadowPeak = ((if (dark) 0.34f else 0.22f) * alpha).coerceIn(0f, 1f)
            swellShadowColors[0] = shadowBase
            swellShadowColors[1] = ((shadowPeak * 255f).roundToInt() shl 24) or shadowBase
            swellShadowColors[2] = ((shadowPeak * 0.38f * 255f).roundToInt() shl 24) or shadowBase
            swellShadowColors[3] = shadowBase
            swellShadowStops[0] = inStop
            swellShadowStops[1] = inStop + span * 0.52f
            swellShadowStops[2] = inStop + span * 0.84f
            swellShadowStops[3] = 1f

            swellShadowPaint.shader = RadialGradient(
                sx, sy, outerShadowR,
                swellShadowColors, swellShadowStops,
                Shader.TileMode.CLAMP,
            )
            swellShadowPaint.alpha = 255
            canvas.drawCircle(sx, sy, outerShadowR, swellShadowPaint)
        }

        // 2. 波峰柔光折射体（严格使用 innerR..outerR 空心环带，保持波脊锐利立体感）
        val innerGlowR = max(0f, radiusPx - bandWPx * 0.78f)
        val outerGlowR = radiusPx + bandWPx * 0.32f
        if (outerGlowR > innerGlowR + 1f) {
            val hx = cx - 1.5f * density
            val hy = cy - 1.9f * density
            val inStop = (innerGlowR / outerGlowR).coerceIn(0f, 0.96f)
            val span = 1f - inStop
            val midAlpha = ((if (dark) 0.16f else 0.18f) * alpha * 255f).roundToInt().coerceIn(0, 255)
            val peakAlpha = ((if (dark) 0.34f else 0.68f) * alpha * 255f).roundToInt().coerceIn(0, 255)
            swellGlowColors[0] = ColorUtils.setAlphaComponent(p.light, 0)
            swellGlowColors[1] = ColorUtils.setAlphaComponent(p.light, midAlpha)
            swellGlowColors[2] = if (dark) {
                ColorUtils.setAlphaComponent(p.glow, peakAlpha)
            } else {
                ColorUtils.setAlphaComponent(Color.WHITE, peakAlpha)
            }
            swellGlowColors[3] = ColorUtils.setAlphaComponent(p.light, 0)
            swellGlowStops[0] = inStop
            swellGlowStops[1] = inStop + span * 0.45f
            swellGlowStops[2] = inStop + span * 0.74f
            swellGlowStops[3] = 1f

            swellGlowPaint.shader = RadialGradient(
                hx, hy, outerGlowR,
                swellGlowColors, swellGlowStops,
                Shader.TileMode.CLAMP,
            )
            swellGlowPaint.alpha = 255
            canvas.drawCircle(hx, hy, outerGlowR, swellGlowPaint)
        }

        // 3. 定向水面焦散高光弧（左上 10:30 主光源 + 右下 4:30 微弱二次折射 + 柔和有机波动）
        val segments = 64
        val lightAngle = -PI.toFloat() * 0.72f
        val oppAngle = lightAngle + PI.toFloat()
        val crestWidth = max(0.9f, 2.4f - 1.0f * t) * density
        val wobbleAmp = 0.65f * density
        val stepRad = (PI.toFloat() * 2f) / segments
        val light = p.light
        val glow = p.glow

        for (s in 0 until segments) {
            val a0 = s * stepRad
            val a1 = (s + 1) * stepRad
            val aMid = (a0 + a1) * 0.5f

            val cosMain = max(0f, cos(aMid - lightAngle))
            val cosOpp = max(0f, cos(aMid - oppAngle))
            val alignMain = cosMain.pow(2.2f)
            val alignOpp = cosOpp.pow(2.8f) * 0.46f
            val directional = alignMain + alignOpp
            if (directional < 0.04f) continue

            val r0 = radiusPx + sin(a0 * 3f + seed) * wobbleAmp + cos(a0 * 5f - seed * 1.3f) * wobbleAmp * 0.45f
            val r1 = radiusPx + sin(a1 * 3f + seed) * wobbleAmp + cos(a1 * 5f - seed * 1.3f) * wobbleAmp * 0.45f

            val x0 = cx + cos(a0) * r0
            val y0 = cy + sin(a0) * r0
            val x1 = cx + cos(a1) * r1
            val y1 = cy + sin(a1) * r1

            val segAlpha = (directional * alpha * (if (dark) 0.72f else 0.88f)).coerceIn(0f, 1f)
            if (segAlpha <= 0.01f) continue

            crestPaint.strokeWidth = crestWidth * (0.55f + 0.65f * directional)
            if (alignMain >= alignOpp) {
                crestPaint.color = Color.WHITE
                crestPaint.alpha = (segAlpha * 255f).roundToInt().coerceIn(0, 255)
            } else {
                crestPaint.color = if (dark) glow else light
                crestPaint.alpha = (segAlpha * (if (dark) 0.92f else 0.88f) * 255f).roundToInt().coerceIn(0, 255)
            }
            canvas.drawLine(x0, y0, x1, y1, crestPaint)
        }
    }

    private fun stepPhysics(dtSec: Float) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()

        // 色板平滑过渡（420ms）
        if (paletteAnimProgress < 1f) {
            paletteAnimProgress = if (reduceMotion) 1f else (paletteAnimProgress + dtSec / 0.42f).coerceAtMost(1f)
            currentPalette = MiniPlayerWaterPalette.lerp(fromPalette, targetPalette, paletteAnimProgress)
            rebuildPaletteShadersIfNeeded()
            onPaletteInterpolated?.invoke(currentPalette)
        }

        // 状态阻尼：播放=1.0，缓冲=1.18，暂停平滑降至 0.14
        val targetFlow = when {
            reduceMotion -> 0f
            isBuffering && playWhenReady -> 1.18f
            isPlaying -> 1.0f
            else -> 0.14f
        }
        flowFactor += (targetFlow - flowFactor) * min(1f, dtSec * 3.8f)

        if (!reduceMotion) {
            sheenTimeSec += dtSec * (0.35f + 0.65f * flowFactor)
        }

        val activeCount = config.bubbleCount.coerceIn(0, MAX_BUBBLES)
        if (!reduceMotion) {
            val speedMul = (config.riseSpeedX100 / 100f) * flowFactor
            val drag = exp(-dtSec * 2.8f)
            for (i in 0 until activeCount) {
                val b = bubbles[i]
                b.ageSec += dtSec
                b.baseX += b.vx * dtSec
                b.y -= (b.speedPx * speedMul - b.vy) * dtSec
                b.vx *= drag
                b.vy *= drag
                b.x = b.baseX + sin(b.ageSec * b.swayFreq + b.phase) * b.swayAmpPx

                if (b.y < -b.radiusPx - 2f * density) {
                    respawnBubble(b, w, h)
                }
            }
        }

        val dtMs = dtSec * 1000f
        val autoIntervalMs = config.autoRippleFrequency.intervalMs
        if (!reduceMotion && isPlaying && playWhenReady && autoIntervalMs > 0L && config.backdropMode.isWaterEnabled) {
            autoRippleElapsedMs += dtMs
            if (autoRippleElapsedMs >= autoIntervalMs) {
                autoRippleElapsedMs %= autoIntervalMs
                val ox = if (autoRippleOriginXPx >= 0f) autoRippleOriginXPx else 26f * density
                val oy = if (autoRippleOriginYPx >= 0f) autoRippleOriginYPx else h * 0.5f
                triggerRipple(ox, oy)
            }
        } else {
            autoRippleElapsedMs = 0f
        }

        val pushStrength = config.pushStrengthX100 / 100f
        for (i in ripples.indices) {
            val rp = ripples[i]
            if (!rp.active) continue
            rp.elapsedMs += if (reduceMotion) dtMs * 2.2f else dtMs
            if (rp.elapsedMs >= rp.durationMs) {
                rp.active = false
                continue
            }

            if (reduceMotion) continue

            // 惊起微气泡
            for (k in rp.sparks.indices) {
                val sp = rp.sparks[k]
                if (!sp.active) continue
                sp.lifeSec += dtSec
                sp.x += sp.vx * dtSec + sin(sp.lifeSec * 3.5f + k) * 0.08f * density
                sp.y += sp.vy * dtSec
                sp.vx *= exp(-dtSec * 2.5f)
                if (sp.lifeSec >= sp.maxLifeSec || sp.y < -3f * density) {
                    sp.active = false
                }
            }

            // 波前推开沿途气泡
            if (pushStrength > 0.01f) {
                val t1 = (rp.elapsedMs / rp.durationMs).coerceIn(0f, 1f)
                val ease1 = 1f - (1f - t1).pow(2.75f)
                val curR = 4f * density + (rp.maxRadiusPx - 4f * density) * ease1
                val prevR = rp.prevPrimaryR
                rp.prevPrimaryR = curR

                if (t1 < 0.85f) {
                    val bandStrength = (1f - t1).pow(1.2f) * pushStrength
                    val bandPaddingBack = 6f * density
                    val bandPaddingFront = 10f * density
                    for (bIdx in 0 until activeCount) {
                        val b = bubbles[bIdx]
                        val dx = b.x - rp.x
                        val dy = b.y - rp.y
                        val dist = hypot(dx, dy)
                        if (dist > 1f && dist >= prevR - bandPaddingBack && dist <= curR + bandPaddingFront) {
                            val nx = dx / dist
                            val ny = dy / dist
                            val impulse = (18f + b.tier * 5.5f) * density * bandStrength
                            b.vx += nx * impulse
                            b.vy += ny * impulse * 0.50f - 6.5f * density * bandStrength
                        }
                    }
                }
            }
        }
    }

    private fun initBubble(b: Bubble, index: Int, scatterY: Boolean, widthPx: Float, heightPx: Float) {
        val roll = (index * 0.6180339887f) % 1f
        val tier: Int
        val radiusDp: Float
        val speedDp: Float
        if (roll > 0.88f) {
            tier = 2
            radiusDp = 3.9f + random.nextFloat() * 1.15f
            speedDp = 7.2f + random.nextFloat() * 3.0f
        } else if (roll > 0.50f) {
            tier = 1
            radiusDp = 2.25f + random.nextFloat() * 1.25f
            speedDp = 5.6f + random.nextFloat() * 2.8f
        } else {
            tier = 0
            radiusDp = 1.15f + random.nextFloat() * 0.75f
            speedDp = 4.4f + random.nextFloat() * 2.6f
        }
        b.tier = tier
        b.radiusPx = radiusDp * density
        b.speedPx = speedDp * density
        b.swayAmpPx = (1.6f + random.nextFloat() * (if (tier == 0) 1.8f else 3.4f)) * density
        b.swayFreq = 0.58f + random.nextFloat() * 0.68f
        b.phase = random.nextFloat() * (PI.toFloat() * 2f)
        b.alphaSeed = 0.72f + random.nextFloat() * 0.28f

        val margin = 10f * density + b.radiusPx
        b.baseX = margin + random.nextFloat() * max(10f * density, widthPx - margin * 2f)
        b.x = b.baseX
        b.y = if (scatterY) {
            4f * density + random.nextFloat() * (heightPx + 6f * density)
        } else {
            heightPx + b.radiusPx + random.nextFloat() * 14f * density
        }
        b.vx = 0f
        b.vy = 0f
        b.ageSec = if (scatterY) 0.8f + random.nextFloat() * 3f else 0f
    }

    private fun respawnBubble(b: Bubble, widthPx: Float, heightPx: Float) {
        val margin = 10f * density + b.radiusPx
        b.baseX = margin + random.nextFloat() * max(10f * density, widthPx - margin * 2f)
        b.x = b.baseX
        b.y = heightPx + b.radiusPx + 2f * density + random.nextFloat() * 10f * density
        b.vx = 0f
        b.vy = 0f
        b.ageSec = 0f
        b.phase = random.nextFloat() * (PI.toFloat() * 2f)
    }

    private fun rebuildPaletteShadersIfNeeded() {
        val dark = isNightTheme()
        val p = currentPalette
        if (lastShaderNightMode == dark &&
            lastShaderPrimary == p.primary &&
            lastShaderLight == p.light &&
            lastShaderGlow == p.glow
        ) {
            return
        }
        rebuildStaticShaders(force = true)
    }

    private fun rebuildStaticShaders(force: Boolean) {
        if (!force || width <= 0 || height <= 0) return
        val dark = isNightTheme()
        val p = currentPalette
        lastShaderNightMode = dark
        lastShaderPrimary = p.primary
        lastShaderLight = p.light
        lastShaderGlow = p.glow

        val h = height.toFloat()
        // 实底渐变背景（用于设置预览等无实时磨砂背景的场景）
        if (drawSolidFallbackBackground) {
            val topBg = if (dark) {
                ColorUtils.blendARGB(0xFF161F2C.toInt(), p.primary, 0.08f)
            } else {
                ColorUtils.blendARGB(0xFFF7FCFF.toInt(), p.light, 0.05f)
            }
            val bottomBg = if (dark) {
                ColorUtils.blendARGB(0xFF0F1826.toInt(), p.primary, 0.14f)
            } else {
                ColorUtils.blendARGB(0xFFE8F5FF.toInt(), p.light, 0.10f)
            }
            solidBgPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                ColorUtils.setAlphaComponent(topBg, 245),
                ColorUtils.setAlphaComponent(bottomBg, 247),
                Shader.TileMode.CLAMP,
            )
        } else {
            solidBgPaint.shader = null
        }

        // 底部柔和液体氛围底光
        baseGlowPaint.shader = if (dark) {
            LinearGradient(
                0f, h, 0f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(p.light, 43),
                    ColorUtils.setAlphaComponent(p.primary, 15),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            LinearGradient(
                0f, h, 0f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(p.light, 46),
                    ColorUtils.setAlphaComponent(p.primary, 13),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        // 单位圆焦散光斑
        unitCausticLightShader = RadialGradient(
            0f, 0f, 1f,
            p.light, ColorUtils.setAlphaComponent(p.light, 0),
            Shader.TileMode.CLAMP,
        )
        unitCausticGlowShader = RadialGradient(
            0f, 0f, 1f,
            p.glow, ColorUtils.setAlphaComponent(p.glow, 0),
            Shader.TileMode.CLAMP,
        )

        // 单位圆空心气泡内壁渐变
        unitBubbleWallShader = if (dark) {
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Color.WHITE, 61),
                    ColorUtils.setAlphaComponent(p.light, 26),
                    ColorUtils.setAlphaComponent(p.light, 71),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Color.WHITE, 184),
                    ColorUtils.setAlphaComponent(p.light, 26),
                    ColorUtils.setAlphaComponent(p.primary, 56),
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        // 单位圆落点微凹散光
        unitDimpleShader = if (dark) {
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    0x3D060C18,
                    ColorUtils.setAlphaComponent(p.light, 46),
                    ColorUtils.setAlphaComponent(p.light, 0),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(p.primary, 31),
                    ColorUtils.setAlphaComponent(Color.WHITE, 115),
                    ColorUtils.setAlphaComponent(p.light, 0),
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    private fun clearRipples() {
        for (i in ripples.indices) {
            ripples[i].active = false
            for (k in ripples[i].sparks.indices) {
                ripples[i].sparks[k].active = false
            }
        }
    }

    private fun targetFrameIntervalNanos(): Long {
        val fps = config.targetFps
        if (fps <= 0) return 0L
        return 1_000_000_000L / fps.toLong()
    }

    private fun needsContinuousFrames(): Boolean {
        if (!canRunFrames()) return false
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        if (!reduceMotion) return true
        // 禁动效时仅在落点散光或颜色插值未完成时推进
        return paletteAnimProgress < 1f || ripples.any { it.active }
    }

    private fun canRunFrames(): Boolean =
        active && config.backdropMode.isWaterEnabled && isAttachedToWindow && isShown

    private fun syncFrameLoop() {
        if (needsContinuousFrames()) {
            scheduleNextFrame()
        } else {
            stopFrameLoop()
        }
    }

    private fun scheduleNextFrame() {
        if (frameScheduled) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(frameCallback)
        }
        lastFrameNanos = 0L
        lastRenderedNanos = 0L
    }

    private fun isNightTheme(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private companion object {
        const val MAX_BUBBLES = 28
        const val MAX_RIPPLES = 4
        const val FRAME_JITTER_ALLOWANCE_NANOS = 1_500_000L
    }
}
