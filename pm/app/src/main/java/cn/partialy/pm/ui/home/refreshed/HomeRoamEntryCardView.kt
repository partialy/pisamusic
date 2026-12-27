package cn.partialy.pm.ui.home.refreshed

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 首页「随听空间」全天候黑暖金宽幅入口卡片（800:250）高性能自绘视图。
 *
 * 性能设计：
 * - 静态底板、黑胶唱片（空闲黑金厂牌 / 播放态专辑封面）、固定倾角各向异性反光与中心主轴、
 *   以及黄铜金属唱臂全部按 1.5x 离屏烘焙为 Bitmap 缓存；
 * - 运行时每帧零 Shader/Paint 分配，仅执行 4 次 drawBitmap + 8 颗轻量浮尘 + 落针星尘；
 * - Choreographer 节流至 ~36fps，自动无限旋转（无传感器/手势跟随），离屏或不可见自动停帧。
 */
internal class HomeRoamEntryCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private data class DustParticle(
        val baseX: Float,
        var y: Float,
        val radius: Float,
        val speedY: Float,
        val driftX: Float,
        var phase: Float,
        val baseAlpha: Float,
    )

    private data class BurstParticle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val radius: Float,
        var life: Float,
        val maxLife: Float,
    )

    private val choreographer = Choreographer.getInstance()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val fullDstRect = RectF(0f, 0f, LOGICAL_W, LOGICAL_H)
    private val discDstRect = RectF()
    private val sheenDstRect = RectF()
    private val armDstRect = RectF()
    private val borderRect = RectF()

    private var staticBgBitmap: Bitmap? = null
    private var vinylIdleBitmap: Bitmap? = null
    private var vinylCoverBitmap: Bitmap? = null
    private var sheenAndSpindleBitmap: Bitmap? = null
    private var tonearmBitmap: Bitmap? = null
    private var coverArtwork: Bitmap? = null

    private var foregroundActive = false
    private var isPlayingState = false
    private var frameScheduled = false
    private var lastFrameNanos = 0L
    private var frameAccumSec = 0f

    // 物理动画态（自动无限旋转 + 唱臂落针缓动）
    private var angleDeg = 0f
    private var angularVelDegPerSec = IDLE_VEL_DEG_PER_SEC
    private var armProgress = 0f // 0 = 停靠, 1 = 落针
    private var strobePhase = 0f

    private val dustParticles = Array(8) { i ->
        DustParticle(
            baseX = 425f + (i * 47) % 340,
            y = 20f + (i * 39) % 215,
            radius = 1.1f + (i % 3) * 0.55f,
            speedY = 6.5f + (i % 4) * 2.6f,
            driftX = (if (i % 2 == 0) 1f else -1f) * (3.5f + (i % 3) * 1.6f),
            phase = i * 1.1f,
            baseAlpha = 0.28f + (i % 3) * 0.14f,
        )
    }
    private val burstParticles = ArrayList<BurstParticle>(12)

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!shouldAnimate()) {
                lastFrameNanos = 0L
                return
            }
            val dtSec = if (lastFrameNanos == 0L) {
                FRAME_INTERVAL_SEC
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            frameAccumSec += dtSec
            if (frameAccumSec >= FRAME_INTERVAL_SEC) {
                stepSimulation(frameAccumSec)
                frameAccumSec = 0f
                invalidate()
            }
            scheduleNextFrame()
        }
    }

    init {
        val discSize = (VINYL_R + 4f) * 2f
        val discHalf = discSize * 0.5f
        discDstRect.set(-discHalf, -discHalf, discHalf, discHalf)
        sheenDstRect.set(
            PLATTER_CX - discHalf,
            PLATTER_CY - discHalf,
            PLATTER_CX + discHalf,
            PLATTER_CY + discHalf,
        )
        armDstRect.set(-ARM_OX, -ARM_OY, ARM_W - ARM_OX, ARM_H - ARM_OY)
    }

    fun setForegroundActive(active: Boolean) {
        if (foregroundActive == active) return
        foregroundActive = active
        if (active) {
            lastFrameNanos = 0L
            frameAccumSec = 0f
            scheduleNextFrame()
        } else {
            cancelScheduledFrame()
        }
        invalidate()
    }

    fun setPlayingState(playing: Boolean, animateArm: Boolean = true) {
        val changed = isPlayingState != playing
        isPlayingState = playing
        if (!animateArm || !ValueAnimator.areAnimatorsEnabled()) {
            armProgress = if (playing) 1f else 0f
            angularVelDegPerSec = if (playing) PLAYING_VEL_DEG_PER_SEC else IDLE_VEL_DEG_PER_SEC
        }
        if (changed) {
            invalidate()
        }
    }

    fun setCoverArtwork(bitmap: Bitmap?) {
        if (coverArtwork === bitmap) return
        coverArtwork = bitmap
        vinylCoverBitmap?.recycle()
        vinylCoverBitmap = null
        if (bitmap != null && !bitmap.isRecycled && staticBgBitmap != null) {
            vinylCoverBitmap = bakeVinylDiscBitmap(bitmap)
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureStaticLayersBaked()
        if (shouldAnimate()) {
            lastFrameNanos = 0L
            scheduleNextFrame()
        }
    }

    override fun onDetachedFromWindow() {
        cancelScheduledFrame()
        recycleBakedLayers()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && shouldAnimate()) {
            lastFrameNanos = 0L
            scheduleNextFrame()
        } else {
            cancelScheduledFrame()
        }
    }

    private fun shouldAnimate(): Boolean =
        foregroundActive && isAttachedToWindow && visibility == VISIBLE && ValueAnimator.areAnimatorsEnabled()

    private fun scheduleNextFrame() {
        if (frameScheduled || !shouldAnimate()) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun cancelScheduledFrame() {
        if (frameScheduled) {
            choreographer.removeFrameCallback(frameCallback)
            frameScheduled = false
        }
        lastFrameNanos = 0L
    }

    private fun stepSimulation(dt: Float) {
        val targetVel = if (isPlayingState) PLAYING_VEL_DEG_PER_SEC else IDLE_VEL_DEG_PER_SEC
        angularVelDegPerSec += (targetVel - angularVelDegPerSec) * min(1f, dt * 3.8f)
        angleDeg = (angleDeg + angularVelDegPerSec * dt) % 360f
        strobePhase += dt * 2.0f

        val prevArm = armProgress
        val targetArm = if (isPlayingState) 1f else 0f
        val armStep = dt / 0.50f
        armProgress = when {
            armProgress < targetArm -> min(targetArm, armProgress + armStep)
            armProgress > targetArm -> (armProgress - armStep).coerceAtLeast(targetArm)
            else -> armProgress
        }
        if (prevArm < 0.96f && armProgress >= 0.96f && targetArm == 1f) {
            triggerStylusBurst(692f, 180f)
        }

        val speedFactor = if (isPlayingState) 1f else 0.45f
        for (p in dustParticles) {
            p.y -= p.speedY * dt * speedFactor
            p.phase += dt * 1.3f
            if (p.y < 10f) {
                p.y = LOGICAL_H - 6f
            }
        }

        for (i in burstParticles.lastIndex downTo 0) {
            val b = burstParticles[i]
            b.life += dt
            if (b.life >= b.maxLife) {
                burstParticles.removeAt(i)
                continue
            }
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.vx *= 0.94f
            b.vy *= 0.94f
        }
    }

    private fun triggerStylusBurst(x: Float, y: Float) {
        if (burstParticles.size > 16) return
        repeat(10) {
            val a = Random.nextFloat() * (2f * PI.toFloat())
            val sp = 28f + Random.nextFloat() * 58f
            burstParticles.add(
                BurstParticle(
                    x = x,
                    y = y,
                    vx = cos(a) * sp,
                    vy = sin(a) * sp - 10f,
                    radius = 1.2f + Random.nextFloat() * 1.5f,
                    life = 0f,
                    maxLife = 0.50f + Random.nextFloat() * 0.30f,
                ),
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ensureStaticLayersBaked()

        val saveCount = canvas.save()
        canvas.scale(w / LOGICAL_W, h / LOGICAL_H)

        // 1. 静态底板贴图（含拉丝唱机底盘、凹槽、频闪点、左侧暗角）
        staticBgBitmap?.let { canvas.drawBitmap(it, null, fullDstRect, bitmapPaint) }

        // 2. 左下频闪暖灯珠呼吸
        val lampAlpha = if (isPlayingState) {
            0.68f + sin(strobePhase) * 0.22f
        } else {
            0.24f
        }
        fxPaint.style = Paint.Style.FILL
        fxPaint.color = Color.argb((lampAlpha * 0.22f * 255f).roundToInt().coerceIn(0, 255), 255, 200, 96)
        canvas.drawCircle(514f, 210f, 14f, fxPaint)
        fxPaint.color = Color.argb(((0.42f + lampAlpha * 0.55f) * 255f).roundToInt().coerceIn(0, 255), 255, 234, 182)
        canvas.drawCircle(514f, 210f, 3.1f, fxPaint)

        // 3. 旋转黑胶唱片（自动无限旋转）
        val discBitmap = if (isPlayingState && vinylCoverBitmap != null) vinylCoverBitmap else vinylIdleBitmap
        if (discBitmap != null) {
            val discSave = canvas.save()
            canvas.translate(PLATTER_CX, PLATTER_CY)
            canvas.rotate(angleDeg)
            canvas.drawBitmap(discBitmap, null, discDstRect, bitmapPaint)
            canvas.restoreToCount(discSave)
        }

        // 4. 固定倾角各向异性高光 + 金属主轴
        sheenAndSpindleBitmap?.let { canvas.drawBitmap(it, null, sheenDstRect, bitmapPaint) }

        // 5. 黄铜金属唱臂
        tonearmBitmap?.let { armBmp ->
            val t = armProgress
            val eased = if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
            val microSwayDeg = if (isPlayingState) sin(strobePhase * 0.7f) * 0.65f else 0f
            val armDeg = -18.3f + eased * 25.2f + microSwayDeg
            val armSave = canvas.save()
            canvas.translate(PIVOT_X, PIVOT_Y)
            canvas.rotate(armDeg)
            canvas.drawBitmap(armBmp, null, armDstRect, bitmapPaint)
            canvas.restoreToCount(armSave)
        }

        // 6. 8 颗轻量上浮暖金浮尘
        for (p in dustParticles) {
            val x = p.baseX + sin(p.phase) * p.driftX
            val edgeFade = min(1f, min(p.y / 42f, (LOGICAL_H - p.y) / 34f)).coerceAtLeast(0f)
            val a = (p.baseAlpha * edgeFade * 255f).roundToInt().coerceIn(0, 255)
            if (a > 2) {
                fxPaint.color = Color.argb(a, 250, 222, 158)
                canvas.drawRect(x - p.radius, p.y - p.radius, x + p.radius, p.y + p.radius, fxPaint)
            }
        }

        // 7. 落针瞬间星尘迸发
        for (b in burstParticles) {
            val progress = (1f - b.life / b.maxLife).coerceIn(0f, 1f)
            val a = (progress * 0.88f * 255f).roundToInt().coerceIn(0, 255)
            if (a > 2) {
                fxPaint.color = Color.argb(a, 255, 236, 184)
                canvas.drawCircle(b.x, b.y, b.radius * progress, fxPaint)
            }
        }

        // 8. 暖金细微内描边（呼应每日推荐的细腻轮廓感）
        val strokeW = 1.5f
        borderPaint.strokeWidth = strokeW
        borderPaint.color = Color.argb(56, 232, 185, 102)
        borderRect.set(strokeW * 0.5f, strokeW * 0.5f, LOGICAL_W - strokeW * 0.5f, LOGICAL_H - strokeW * 0.5f)
        canvas.drawRoundRect(borderRect, 25.25f, 25.25f, borderPaint)

        canvas.restoreToCount(saveCount)
    }

    private fun ensureStaticLayersBaked() {
        if (staticBgBitmap != null) return
        staticBgBitmap = bakeStaticBackground()
        vinylIdleBitmap = bakeVinylDiscBitmap(null)
        sheenAndSpindleBitmap = bakeSheenAndSpindle()
        tonearmBitmap = bakeTonearm()
        coverArtwork?.takeIf { !it.isRecycled }?.let { bmp ->
            vinylCoverBitmap = bakeVinylDiscBitmap(bmp)
        }
    }

    private fun recycleBakedLayers() {
        staticBgBitmap?.recycle()
        staticBgBitmap = null
        vinylIdleBitmap?.recycle()
        vinylIdleBitmap = null
        vinylCoverBitmap?.recycle()
        vinylCoverBitmap = null
        sheenAndSpindleBitmap?.recycle()
        sheenAndSpindleBitmap = null
        tonearmBitmap?.recycle()
        tonearmBitmap = null
    }

    private fun createBakedBitmap(logicalW: Float, logicalH: Float): Pair<Bitmap, Canvas> {
        val bmp = Bitmap.createBitmap(
            (logicalW * BAKE_SCALE).roundToInt().coerceAtLeast(1),
            (logicalH * BAKE_SCALE).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val c = Canvas(bmp)
        c.scale(BAKE_SCALE, BAKE_SCALE)
        return bmp to c
    }

    private fun bakeStaticBackground(): Bitmap {
        val (bmp, g) = createBakedBitmap(LOGICAL_W, LOGICAL_H)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // 黑曜石暖金底板
        p.shader = LinearGradient(
            0f, 0f, LOGICAL_W, LOGICAL_H,
            intArrayOf(0xFF0A0908.toInt(), 0xFF13100B.toInt(), 0xFF20180D.toInt()),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawRect(0f, 0f, LOGICAL_W, LOGICAL_H, p)

        // 右侧常驻暖金氛围晕
        p.shader = RadialGradient(
            580f, 125f, 260f,
            intArrayOf(
                Color.argb(62, 236, 188, 102),
                Color.argb(20, 196, 138, 52),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawRect(0f, 0f, LOGICAL_W, LOGICAL_H, p)

        // 左下暗金托底
        p.shader = RadialGradient(
            130f, 245f, 220f,
            intArrayOf(Color.argb(28, 218, 163, 72), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawRect(0f, 0f, LOGICAL_W, LOGICAL_H, p)

        // 唱机微缩拉丝底盘
        val plinthRect = RectF(486f, 12f, 788f, 238f)
        val plinthPath = Path().apply { addRoundRect(plinthRect, 24f, 24f, Path.Direction.CW) }
        p.shader = LinearGradient(
            plinthRect.left, plinthRect.top, plinthRect.right, plinthRect.bottom,
            intArrayOf(
                Color.argb(224, 34, 29, 22),
                Color.argb(240, 18, 15, 11),
                Color.argb(230, 28, 22, 14),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawPath(plinthPath, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        p.color = Color.argb(42, 244, 211, 145)
        g.drawPath(plinthPath, p)

        // 横向拉丝纹理
        val clipSave = g.save()
        g.clipPath(plinthPath)
        p.strokeWidth = 1f
        p.color = Color.argb(7, 255, 232, 185)
        var y = plinthRect.top + 4f
        while (y < plinthRect.bottom) {
            g.drawLine(plinthRect.left, y, plinthRect.right, y, p)
            y += 5f
        }
        g.restoreToCount(clipSave)

        // 唱盘凹槽 + 黄铜倒角环
        p.style = Paint.Style.FILL
        p.color = 0xFF070605.toInt()
        g.drawCircle(PLATTER_CX, PLATTER_CY, WELL_R, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.8f
        p.shader = LinearGradient(
            PLATTER_CX - WELL_R, PLATTER_CY - WELL_R, PLATTER_CX + WELL_R, PLATTER_CY + WELL_R,
            intArrayOf(
                Color.argb(132, 250, 224, 168),
                Color.argb(62, 166, 116, 40),
                Color.argb(112, 246, 212, 144),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawCircle(PLATTER_CX, PLATTER_CY, WELL_R, p)

        // 36 颗静态频闪测速点
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = Color.argb(56, 248, 206, 122)
        val dotRadius = WELL_R - 4.5f
        for (i in 0 until 36) {
            val a = (i / 36f) * (2f * PI.toFloat())
            g.drawCircle(PLATTER_CX + cos(a) * dotRadius, PLATTER_CY + sin(a) * dotRadius, 1.3f, p)
        }

        // 唱臂底座阴影与精密轴承
        p.color = Color.argb(122, 0, 0, 0)
        g.drawCircle(PIVOT_X + 2f, PIVOT_Y + 4f, 21f, p)
        p.shader = LinearGradient(
            PIVOT_X - 18f, PIVOT_Y - 18f, PIVOT_X + 18f, PIVOT_Y + 18f,
            intArrayOf(0xFF362B1C.toInt(), 0xFF19140D.toInt(), 0xFF2D2214.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawCircle(PIVOT_X, PIVOT_Y, 19.5f, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f
        p.color = Color.argb(128, 246, 214, 146)
        g.drawCircle(PIVOT_X, PIVOT_Y, 19.5f, p)

        // 左侧文字保护暗角
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, 450f, 0f,
            intArrayOf(
                Color.argb(184, 10, 9, 8),
                Color.argb(56, 10, 9, 8),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawRect(0f, 0f, 450f, LOGICAL_H, p)

        return bmp
    }

    private fun bakeVinylDiscBitmap(cover: Bitmap?): Bitmap {
        val size = (VINYL_R + 4f) * 2f
        val half = size * 0.5f
        val (bmp, g) = createBakedBitmap(size, size)
        g.translate(half, half)

        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = RadialGradient(
            0f, 0f, VINYL_R,
            intArrayOf(0xFF141210.toInt(), 0xFF0D0C0B.toInt(), 0xFF171410.toInt(), 0xFF090807.toInt()),
            floatArrayOf(0f, 0.55f, 0.88f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawCircle(0f, 0f, VINYL_R, p)

        // 同心微沟槽
        p.shader = null
        p.style = Paint.Style.STROKE
        var r = 44f
        while (r <= VINYL_R - 3f) {
            val isGap = kotlin.math.abs(r - 66f) < 2f || kotlin.math.abs(r - 86f) < 2f
            p.strokeWidth = if (isGap) 1.1f else 0.75f
            p.color = if (isGap) Color.argb(41, 248, 218, 152) else Color.argb(17, 255, 236, 194)
            g.drawCircle(0f, 0f, r, p)
            r += 3.6f
        }

        // 中心 Label（播放态嵌圆形封面 / 空闲态 PISA VINYL 黑金厂牌）
        val labelR = 37f
        val clipSave = g.save()
        val labelClip = Path().apply { addCircle(0f, 0f, labelR, Path.Direction.CW) }
        g.clipPath(labelClip)
        p.style = Paint.Style.FILL

        if (cover != null && !cover.isRecycled) {
            val cw = cover.width
            val ch = cover.height
            val side = min(cw, ch)
            val left = (cw - side) / 2
            val top = (ch - side) / 2
            val srcRect = Rect(left, top, left + side, top + side)
            val dstRect = RectF(-labelR, -labelR, labelR, labelR)
            g.drawBitmap(cover, srcRect, dstRect, p)
        } else {
            p.shader = RadialGradient(
                -8f, -8f, labelR,
                intArrayOf(0xFF302413.toInt(), 0xFF140F08.toInt()),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            g.drawRect(-labelR, -labelR, labelR, labelR, p)
            p.shader = null
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.1f
            p.color = Color.argb(140, 238, 192, 108)
            g.drawCircle(0f, 0f, labelR - 6f, p)

            p.style = Paint.Style.FILL
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            p.textSize = 8.5f
            p.color = 0xFFF7DEA8.toInt()
            g.drawText("PISA", 0f, -13f, p)
            p.textSize = 7f
            p.color = Color.argb(204, 232, 185, 102)
            g.drawText("VINYL", 0f, 21f, p)
        }
        g.restoreToCount(clipSave)

        // Label 金色外圈
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f
        p.color = Color.argb(166, 246, 214, 146)
        g.drawCircle(0f, 0f, labelR, p)

        return bmp
    }

    private fun bakeSheenAndSpindle(): Bitmap {
        val size = (VINYL_R + 4f) * 2f
        val half = size * 0.5f
        val (bmp, g) = createBakedBitmap(size, size)
        g.translate(half, half)

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val wedgeSave = g.save()
        g.rotate(-39f)
        val arcRect = RectF(-(VINYL_R - 1f), -(VINYL_R - 1f), VINYL_R - 1f, VINYL_R - 1f)
        p.shader = LinearGradient(
            -VINYL_R, -28f, VINYL_R, 28f,
            intArrayOf(
                Color.argb(0, 255, 235, 190),
                Color.argb(44, 252, 224, 162),
                Color.argb(0, 255, 235, 190),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        repeat(2) { side ->
            if (side == 1) g.rotate(180f)
            g.drawArc(arcRect, -19.5f, 39f, true, p)
        }
        g.restoreToCount(wedgeSave)

        // 中心金属主轴
        p.shader = RadialGradient(
            -2f, -2f, 8.5f,
            intArrayOf(0xFFFFF5D8.toInt(), 0xFFCFA04C.toInt(), 0xFF3B290F.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawCircle(0f, 0f, 8.2f, p)
        p.shader = null
        p.color = 0xFF120E09.toInt()
        g.drawCircle(0f, 0f, 3.1f, p)

        return bmp
    }

    private fun bakeTonearm(): Bitmap {
        val (bmp, g) = createBakedBitmap(ARM_W, ARM_H)
        g.translate(ARM_OX, ARM_OY)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        val armPath = Path().apply {
            moveTo(0f, -12f)
            lineTo(-4f, 88f)
            quadTo(-6f, 114f, -34f, 132f)
        }
        val shadowPath = Path().apply {
            moveTo(0f, -18f)
            lineTo(-4f, 88f)
            quadTo(-6f, 114f, -34f, 132f)
        }

        // 投影
        val shadowSave = g.save()
        g.translate(3f, 6f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 7.5f
        p.strokeCap = Paint.Cap.ROUND
        p.color = Color.argb(108, 0, 0, 0)
        g.drawPath(shadowPath, p)
        g.restoreToCount(shadowSave)

        // 尾部平衡锤
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            -9f, -24f, 9f, -8f,
            intArrayOf(0xFFF7DEA6.toInt(), 0xFFB68332.toInt(), 0xFF4C3513.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawRoundRect(RectF(-8f, -24f, 8f, -9f), 4f, 4f, p)

        // 黄铜臂管
        p.style = Paint.Style.STROKE
        p.strokeWidth = 5.4f
        p.strokeCap = Paint.Cap.ROUND
        p.shader = LinearGradient(
            -8f, 0f, 8f, 0f,
            intArrayOf(0xFF8D6220.toInt(), 0xFFFCE6B2.toInt(), 0xFFD5A149.toInt(), 0xFF634315.toInt()),
            floatArrayOf(0f, 0.42f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawPath(armPath, p)

        // 唱头壳
        val headSave = g.save()
        g.translate(-35f, 133f)
        g.rotate(41.25f)
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = 0xFF20180E.toInt()
        val headRect = RectF(-7f, -4f, 7f, 18f)
        g.drawRoundRect(headRect, 3.5f, 3.5f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.4f
        p.color = 0xFFF3D18A.toInt()
        g.drawRoundRect(headRect, 3.5f, 3.5f, p)
        p.style = Paint.Style.FILL
        p.color = 0xFFFFF3CF.toInt()
        g.drawCircle(0f, 15f, 2.3f, p)
        g.restoreToCount(headSave)

        // 轴承中心顶盖
        p.shader = RadialGradient(
            -3f, -3f, 9f,
            intArrayOf(0xFFFFF2CF.toInt(), 0xFFD19E49.toInt(), 0xFF5D4016.toInt()),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP,
        )
        g.drawCircle(0f, 0f, 8.5f, p)

        return bmp
    }

    private companion object {
        const val LOGICAL_W = 800f
        const val LOGICAL_H = 250f
        const val PLATTER_CX = 616f
        const val PLATTER_CY = 128f
        const val WELL_R = 114f
        const val VINYL_R = 104f
        const val PIVOT_X = 752f
        const val PIVOT_Y = 56f
        const val ARM_W = 110f
        const val ARM_H = 210f
        const val ARM_OX = 66f
        const val ARM_OY = 36f
        const val BAKE_SCALE = 1.5f

        const val FRAME_INTERVAL_SEC = 1f / 36f
        const val PLAYING_VEL_DEG_PER_SEC = 64f
        const val IDLE_VEL_DEG_PER_SEC = 14f
    }
}
