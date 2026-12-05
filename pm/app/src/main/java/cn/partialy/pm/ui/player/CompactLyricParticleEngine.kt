package cn.partialy.pm.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal object CompactLyricParticleMath {
    const val DISPERSE_DURATION_MS = 520f

    /**
     * 旧文本在前 28% 时间内快速融化为星尘（对齐 yixi `1 - disperseRaw / 0.28`）。
     */
    fun disperseTextAlpha(rawProgress: Float): Float {
        val p = rawProgress.coerceIn(0f, 1f)
        return (1f - p / 0.28f).coerceIn(0f, 1f)
    }

    /**
     * 按粒子左到右的延迟波次计算局部消散进度。
     */
    fun particleLocalProgress(rawProgress: Float, delay: Float): Float {
        val p = rawProgress.coerceIn(0f, 1f)
        return ((p - delay * 0.6f) / 0.78f).coerceIn(0f, 1f)
    }

    fun easeInCubic(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return clamped * clamped * clamped
    }

    /**
     * 星尘配色：跟随当前歌词高亮色 + 45% 提亮混色 + 纯白高光点缀。
     */
    fun resolveParticleColor(tone: Float, primaryColorArgb: Int): Int = when {
        tone > 0.68f -> 0xFFFFFFFF.toInt()
        tone > 0.34f -> blendWithWhite(primaryColorArgb, 0.45f)
        else -> (0xFF shl 24) or (primaryColorArgb and 0x00FFFFFF)
    }

    private fun blendWithWhite(color: Int, whiteWeight: Float): Int {
        val w = whiteWeight.coerceIn(0f, 1f)
        val inv = 1f - w
        val r = (((color ushr 16) and 0xFF) * inv + 255f * w).roundToInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * inv + 255f * w).roundToInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * inv + 255f * w).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * 封面歌词星尘粒子消散引擎（移植自 yixi `particleStyle.ts`）：
 * 使用 SOA 原始数组池 + 复用的离屏采样位图，零每帧装箱分配。
 */
internal class CompactLyricParticleEngine {
    private val tx = FloatArray(MAX_PARTICLES)
    private val ty = FloatArray(MAX_PARTICLES)
    private val ex = FloatArray(MAX_PARTICLES)
    private val ey = FloatArray(MAX_PARTICLES)
    private val delay = FloatArray(MAX_PARTICLES)
    private val size = FloatArray(MAX_PARTICLES)
    private val tone = FloatArray(MAX_PARTICLES)
    private val phase = FloatArray(MAX_PARTICLES)

    private var count = 0
    private var active = false
    private var elapsedMs = 0f
    private var primaryColorArgb = Color.WHITE

    private var sampleBitmap: Bitmap? = null
    private var sampleCanvas: Canvas? = null
    private var pixelBuf = IntArray(0)
    private val samplePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    val isActive: Boolean
        get() = active && count > 0

    val rawProgress: Float
        get() = if (!active) 1f else (elapsedMs / CompactLyricParticleMath.DISPERSE_DURATION_MS).coerceIn(0f, 1f)

    fun triggerDisperse(
        text: String,
        paint: TextPaint,
        drawX: Float,
        baselineY: Float,
        clipLeft: Float,
        clipRight: Float,
        primaryColorArgb: Int,
        density: Float,
    ) {
        clear()
        if (text.isBlank() || clipRight <= clipLeft + 2f) return

        val fm = paint.fontMetrics
        val padX = (8f * density).roundToInt()
        val padY = (6f * density).roundToInt()
        val visibleLeft = clipLeft.roundToInt()
        val visibleRight = clipRight.roundToInt()
        val sampleW = (visibleRight - visibleLeft + padX * 2).coerceIn(16, MAX_SAMPLE_WIDTH)
        val textTop = baselineY + fm.ascent
        val textBottom = baselineY + fm.descent
        val sampleH = (textBottom - textTop + padY * 2).roundToInt().coerceIn(16, MAX_SAMPLE_HEIGHT)

        val bmp = ensureSampleBitmap(sampleW, sampleH) ?: return
        val canvas = sampleCanvas ?: return
        bmp.eraseColor(Color.TRANSPARENT)

        samplePaint.set(paint)
        samplePaint.color = Color.WHITE
        samplePaint.clearShadowLayer()
        samplePaint.shader = null
        val localX = drawX - visibleLeft + padX
        val localBaseline = -fm.ascent + padY
        canvas.drawText(text, localX, localBaseline, samplePaint)

        val needed = sampleW * sampleH
        if (pixelBuf.size < needed) {
            pixelBuf = IntArray(needed)
        }
        bmp.getPixels(pixelBuf, 0, sampleW, 0, 0, sampleW, sampleH)

        val baseStep = max(2, (2.6f * density).roundToInt())
        var hits = 0
        var y = 0
        while (y < sampleH) {
            var x = 0
            while (x < sampleW) {
                val a = (pixelBuf[y * sampleW + x] ushr 24) and 0xFF
                if (a >= ALPHA_THRESHOLD) hits++
                x += baseStep
            }
            y += baseStep
        }
        if (hits == 0) return

        val stride = max(1, (hits + MAX_PARTICLES - 1) / MAX_PARTICLES)
        val originWorldX = (visibleLeft - padX).toFloat()
        val originWorldY = textTop - padY
        val visibleWidth = max(1f, (visibleRight - visibleLeft).toFloat())

        var seen = 0
        var out = 0
        y = 0
        while (y < sampleH && out < MAX_PARTICLES) {
            var x = 0
            while (x < sampleW && out < MAX_PARTICLES) {
                val a = (pixelBuf[y * sampleW + x] ushr 24) and 0xFF
                if (a >= ALPHA_THRESHOLD) {
                    if (seen % stride == 0) {
                        val px = originWorldX + x
                        val py = originWorldY + y
                        val nx = ((px - visibleLeft) / visibleWidth).coerceIn(0f, 1f)
                        val windAngle = -PI / 6.0 + (Random.nextFloat() - 0.5f) * 1.4
                        val exitDist = (26f + Random.nextFloat() * 52f) * density

                        tx[out] = px
                        ty[out] = py
                        ex[out] = px + cos(windAngle).toFloat() * exitDist + 10f * density
                        ey[out] = py + sin(windAngle).toFloat() * exitDist - 10f * density
                        delay[out] = nx * 0.24f + Random.nextFloat() * 0.08f
                        size[out] = (1.6f + Random.nextFloat() * 1.2f) * density
                        tone[out] = Random.nextFloat()
                        phase[out] = (Random.nextFloat() * PI * 2.0).toFloat()
                        out++
                    }
                    seen++
                }
                x += baseStep
            }
            y += baseStep
        }

        if (out > 0) {
            this.count = out
            this.primaryColorArgb = primaryColorArgb
            this.elapsedMs = 0f
            this.active = true
        }
    }

    fun step(dtMs: Float): Boolean {
        if (!isActive) return false
        elapsedMs += dtMs.coerceAtLeast(0f)
        if (elapsedMs >= CompactLyricParticleMath.DISPERSE_DURATION_MS) {
            clear()
            return false
        }
        return true
    }

    fun draw(canvas: Canvas, density: Float) {
        if (!isActive) return
        val raw = rawProgress
        for (i in 0 until count) {
            val localD = CompactLyricParticleMath.particleLocalProgress(raw, delay[i])
            if (localD >= 0.98f) continue
            val e = CompactLyricParticleMath.easeInCubic(localD)
            val x = tx[i] + (ex[i] - tx[i]) * e
            val y = ty[i] + (ey[i] - ty[i]) * e -
                sin(localD * PI + phase[i]).toFloat() * (3.5f * density)
            val alpha = ((1f - localD) * 0.95f * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 4) continue
            val radius = max(0.8f, size[i] * (1f - localD * 0.45f) * 0.55f)
            val baseColor = CompactLyricParticleMath.resolveParticleColor(tone[i], primaryColorArgb)
            particlePaint.color = Color.argb(
                alpha,
                Color.red(baseColor),
                Color.green(baseColor),
                Color.blue(baseColor),
            )
            canvas.drawCircle(x, y, radius, particlePaint)
        }
    }

    fun clear() {
        count = 0
        elapsedMs = 0f
        active = false
    }

    fun release() {
        clear()
        sampleCanvas = null
        sampleBitmap?.recycle()
        sampleBitmap = null
        pixelBuf = IntArray(0)
    }

    private fun ensureSampleBitmap(width: Int, height: Int): Bitmap? {
        val current = sampleBitmap
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.recycle()
        val created = runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return null
        sampleBitmap = created
        sampleCanvas = Canvas(created)
        return created
    }

    private companion object {
        const val MAX_PARTICLES = 420
        const val ALPHA_THRESHOLD = 75
        const val MAX_SAMPLE_WIDTH = 1600
        const val MAX_SAMPLE_HEIGHT = 240
    }
}
