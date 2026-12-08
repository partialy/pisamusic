package cn.partialy.pm.ui.player.theme.themes.planet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 12 种星体形态库（满月 / 残月 / 胖五角星 / 太阳 / 八大行星）：
 * - 完整复刻 planet-progress-canvas.html 形态细节、星球本色与自定义着色模式
 * - 残月复用单张离屏小 Bitmap 做 DST_OUT 精准扣切，避免每帧分配内存
 */
class PlanetShapeLibrary {

    private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val detailFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val detailStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val starPath = Path()
    private val clipPath = Path()
    private val tempRect = RectF()
    private val ringRect = RectF()
    private val scratchPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    private var moonScratch: Bitmap? = null
    private var moonScratchCanvas: Canvas? = null

    fun drawBackRing(
        canvas: Canvas,
        shapeId: String,
        r: Float,
        tintColor: Int,
        customTint: Boolean,
        density: Float,
    ) {
        when (shapeId) {
            ThemeIds.SHAPE_SATURN -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.55f) else 0xFFF7DFA6.toInt()
                canvas.save()
                canvas.rotate(-19.5f)
                detailStrokePaint.shader = null
                detailStrokePaint.color = withAlpha(ringCol, 0.52f)
                detailStrokePaint.strokeWidth = r * 0.28f
                ringRect.set(-r * 1.72f, -r * 0.46f, r * 1.72f, r * 0.46f)
                canvas.drawArc(ringRect, 180f, 180f, false, detailStrokePaint)
                canvas.restore()
            }
            ThemeIds.SHAPE_URANUS -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.4f) else 0xFFBAE6FD.toInt()
                canvas.save()
                canvas.rotate(67.6f)
                detailStrokePaint.shader = null
                detailStrokePaint.color = withAlpha(ringCol, 0.42f)
                detailStrokePaint.strokeWidth = 1.4f * density
                ringRect.set(-r * 1.50f, -r * 0.36f, r * 1.50f, r * 0.36f)
                canvas.drawArc(ringRect, 180f, 180f, false, detailStrokePaint)
                canvas.restore()
            }
        }
    }

    fun drawBody(
        canvas: Canvas,
        shapeId: String,
        r: Float,
        phase: Float,
        tintColor: Int,
        customTint: Boolean,
        density: Float,
    ) {
        when (shapeId) {
            ThemeIds.SHAPE_MOON_FULL -> drawFullMoon(canvas, r, tintColor, customTint, density)
            ThemeIds.SHAPE_MOON_CRESCENT -> drawCrescentMoon(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_STAR_CHUBBY -> drawChubbyStar(canvas, r, phase, tintColor, customTint, density)
            ThemeIds.SHAPE_SUN -> drawSun(canvas, r, phase, tintColor, customTint, density)
            ThemeIds.SHAPE_MERCURY -> drawMercury(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_VENUS -> drawVenus(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_EARTH -> drawEarth(canvas, r, phase, tintColor, customTint, density)
            ThemeIds.SHAPE_MARS -> drawMars(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_JUPITER -> drawJupiter(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_SATURN -> drawSaturnBody(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_URANUS -> drawUranusBody(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_NEPTUNE -> drawNeptune(canvas, r, phase, tintColor, customTint, density)
            else -> drawSaturnBody(canvas, r, tintColor, customTint)
        }
    }

    fun drawFrontRing(
        canvas: Canvas,
        shapeId: String,
        r: Float,
        tintColor: Int,
        customTint: Boolean,
        density: Float,
    ) {
        when (shapeId) {
            ThemeIds.SHAPE_SATURN -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.55f) else 0xFFF7DFA6.toInt()
                canvas.save()
                canvas.rotate(-19.5f)
                detailStrokePaint.shader = null
                detailStrokePaint.color = withAlpha(ringCol, 0.88f)
                detailStrokePaint.strokeWidth = r * 0.28f
                ringRect.set(-r * 1.72f, -r * 0.46f, r * 1.72f, r * 0.46f)
                canvas.drawArc(ringRect, 0f, 180f, false, detailStrokePaint)

                detailStrokePaint.color = withAlpha(Color.WHITE, 0.50f)
                detailStrokePaint.strokeWidth = 0.85f * density
                ringRect.set(-r * 1.58f, -r * 0.42f, r * 1.58f, r * 0.42f)
                canvas.drawArc(ringRect, 5f, 170f, false, detailStrokePaint)
                canvas.restore()
            }
            ThemeIds.SHAPE_URANUS -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.4f) else 0xFFBAE6FD.toInt()
                canvas.save()
                canvas.rotate(67.6f)
                detailStrokePaint.shader = null
                detailStrokePaint.color = withAlpha(ringCol, 0.78f)
                detailStrokePaint.strokeWidth = 1.4f * density
                ringRect.set(-r * 1.50f, -r * 0.36f, r * 1.50f, r * 0.36f)
                canvas.drawArc(ringRect, 0f, 180f, false, detailStrokePaint)
                canvas.restore()
            }
        }
    }

    fun drawFourPointStar(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Float) {
        if (radius <= 0.4f || alpha <= 0.01f) return
        starPath.reset()
        val inner = radius * 0.24f
        for (i in 0 until 8) {
            val ang = i * (PI / 4.0)
            val rad = if (i % 2 == 0) radius else inner
            val px = x + cos(ang).toFloat() * rad
            val py = y + sin(ang).toFloat() * rad
            if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
        }
        starPath.close()
        detailFillPaint.shader = null
        detailFillPaint.color = withAlpha(color, alpha)
        canvas.drawPath(starPath, detailFillPaint)
    }

    fun release() {
        moonScratch?.let { if (!it.isRecycled) it.recycle() }
        moonScratch = null
        moonScratchCanvas = null
    }

    private fun drawSphereBase(canvas: Canvas, r: Float, lightCol: Int, midCol: Int, darkCol: Int) {
        spherePaint.shader = RadialGradient(
            -r * 0.34f,
            -r * 0.36f,
            (r * 1.12f).coerceAtLeast(1f),
            intArrayOf(lightCol, midCol, darkCol),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, r, spherePaint)
    }

    private fun clipCircle(canvas: Canvas, r: Float, block: () -> Unit) {
        clipPath.reset()
        clipPath.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        block()
        canvas.restore()
    }

    private fun drawFullMoon(canvas: Canvas, r: Float, tint: Int, customTint: Boolean, density: Float) {
        val cLight = if (customTint) mixColor(Color.WHITE, tint, 0.35f) else 0xFFFFFDF5.toInt()
        val cMid = if (customTint) mixColor(Color.WHITE, tint, 0.78f) else 0xFFE6EBF5.toInt()
        val cDark = if (customTint) mixColor(tint, 0xFF1E293B.toInt(), 0.45f) else 0xFF9AA7BD.toInt()
        drawSphereBase(canvas, r, cLight, cMid, cDark)
        clipCircle(canvas, r) {
            val craterCol = if (customTint) mixColor(tint, 0xFF0F172A.toInt(), 0.55f) else 0xFF8391A8.toInt()
            detailFillPaint.shader = null
            drawCrater(canvas, -0.32f * r, -0.22f * r, 0.24f * r, craterCol, 0.26f)
            drawCrater(canvas, 0.26f * r, -0.10f * r, 0.28f * r, craterCol, 0.20f)
            drawCrater(canvas, -0.08f * r, 0.32f * r, 0.22f * r, craterCol, 0.24f)
            drawCrater(canvas, 0.34f * r, 0.34f * r, 0.14f * r, craterCol, 0.22f)
            drawCrater(canvas, -0.45f * r, 0.18f * r, 0.13f * r, craterCol, 0.20f)
        }
        detailStrokePaint.shader = null
        detailStrokePaint.color = withAlpha(Color.WHITE, 0.55f)
        detailStrokePaint.strokeWidth = 0.8f * density
        canvas.drawCircle(0f, 0f, (r - 0.4f * density).coerceAtLeast(1f), detailStrokePaint)
    }

    private fun drawCrescentMoon(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val bmp = ensureMoonScratch()
        val sc = moonScratchCanvas ?: return
        val s = bmp.width.toFloat()
        val half = s * 0.5f
        val mr = half * 0.72f
        bmp.eraseColor(Color.TRANSPARENT)

        sc.save()
        sc.translate(half, half)
        sc.rotate(-20f + sin(phase * 1.4).toFloat() * 4.6f)
        val c1 = if (customTint) mixColor(Color.WHITE, tint, 0.35f) else 0xFFFFFBE0.toInt()
        val c2 = if (customTint) tint else 0xFFFACC15.toInt()
        detailFillPaint.shader = LinearGradient(-mr, -mr, mr, mr, c1, c2, Shader.TileMode.CLAMP)
        sc.drawCircle(0f, 0f, mr, detailFillPaint)
        detailFillPaint.shader = null
        sc.drawCircle(mr * 0.46f, -mr * 0.18f, mr * 0.86f, cutPaint)
        sc.restore()

        val halfDraw = r * 1.45f
        tempRect.set(-halfDraw, -halfDraw, halfDraw, halfDraw)
        canvas.drawBitmap(bmp, null, tempRect, scratchPaint)

        val starPulse = 0.75f + 0.30f * sin(phase * 3.8).toFloat()
        drawFourPointStar(canvas, r * 0.48f, -r * 0.34f, r * 0.34f * starPulse, Color.WHITE, 0.92f)
    }

    private fun drawChubbyStar(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean, density: Float) {
        canvas.save()
        canvas.rotate(sin(phase * 1.7).toFloat() * 9.2f)
        val outerR = r * 1.24f
        val innerR = r * 0.69f
        traceChubbyStarPath(outerR, innerR, 0.44f)

        val cTop = if (customTint) mixColor(Color.WHITE, tint, 0.28f) else 0xFFFFFBEB.toInt()
        val cMid = if (customTint) mixColor(Color.WHITE, tint, 0.72f) else 0xFFFDE047.toInt()
        val cBot = if (customTint) mixColor(tint, 0xFFB45309.toInt(), 0.35f) else 0xFFF59E0B.toInt()
        detailFillPaint.shader = RadialGradient(
            -r * 0.25f,
            -r * 0.32f,
            outerR.coerceAtLeast(1f),
            intArrayOf(cTop, cMid, cBot),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(starPath, detailFillPaint)
        detailFillPaint.shader = null

        detailStrokePaint.shader = null
        detailStrokePaint.color = withAlpha(Color.WHITE, 0.68f)
        detailStrokePaint.strokeWidth = 0.9f * density
        canvas.drawPath(starPath, detailStrokePaint)

        canvas.save()
        canvas.translate(-r * 0.24f, -r * 0.28f)
        canvas.rotate(-31f)
        detailFillPaint.color = withAlpha(Color.WHITE, 0.62f)
        tempRect.set(-r * 0.24f, -r * 0.13f, r * 0.24f, r * 0.13f)
        canvas.drawOval(tempRect, detailFillPaint)
        canvas.restore()
        canvas.restore()

        val a1 = phase * 1.6
        drawFourPointStar(
            canvas,
            cos(a1).toFloat() * r * 1.45f,
            sin(a1).toFloat() * r * 1.15f,
            r * 0.26f,
            Color.WHITE,
            0.85f,
        )
    }

    private fun drawSun(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean, density: Float) {
        val coreHot = if (customTint) mixColor(Color.WHITE, tint, 0.22f) else 0xFFFFFEF0.toInt()
        val coreMid = if (customTint) tint else 0xFFFBBF24.toInt()
        val coreEdge = if (customTint) mixColor(tint, 0xFF9A3412.toInt(), 0.45f) else 0xFFEA580C.toInt()

        canvas.save()
        canvas.rotate((phase * 31.5f) % 360f)
        for (i in 0 until 12) {
            val ang = i * (PI * 2.0 / 12.0)
            val flare = 1f + 0.16f * sin(phase * 3.5 + i * 1.7).toFloat()
            val len = r * (if (i % 2 == 0) 1.58f else 1.34f) * flare
            val cosA = cos(ang).toFloat()
            val sinA = sin(ang).toFloat()
            detailStrokePaint.strokeWidth = (if (i % 2 == 0) 2.1f else 1.4f) * density
            detailStrokePaint.shader = LinearGradient(
                cosA * r * 0.78f,
                sinA * r * 0.78f,
                cosA * len,
                sinA * len,
                withAlpha(coreMid, 0.85f),
                withAlpha(coreEdge, 0f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawLine(cosA * r * 0.78f, sinA * r * 0.78f, cosA * len, sinA * len, detailStrokePaint)
        }
        detailStrokePaint.shader = null
        canvas.restore()

        drawSphereBase(canvas, r * 0.96f, coreHot, coreMid, coreEdge)
    }

    private fun drawMercury(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.35f) else 0xFFE2E8F0.toInt()
        val cM = if (customTint) tint else 0xFF94A3B8.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF0F172A.toInt(), 0.62f) else 0xFF475569.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            detailFillPaint.shader = null
            drawCrater(canvas, -0.35f * r, -0.10f * r, 0.22f * r, 0xFF1E293B.toInt(), 0.28f)
            drawCrater(canvas, 0.22f * r, -0.30f * r, 0.16f * r, 0xFF1E293B.toInt(), 0.28f)
            drawCrater(canvas, 0.18f * r, 0.28f * r, 0.24f * r, 0xFF1E293B.toInt(), 0.28f)
            drawCrater(canvas, -0.15f * r, 0.40f * r, 0.14f * r, 0xFF1E293B.toInt(), 0.28f)
        }
    }

    private fun drawVenus(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.30f) else 0xFFFEF3C7.toInt()
        val cM = if (customTint) tint else 0xFFEAB36C.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF451A03.toInt(), 0.55f) else 0xFF9A5B25.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            val drift = sin(phase * 0.7).toFloat() * r * 0.18f
            detailStrokePaint.shader = null
            detailStrokePaint.color = withAlpha(0xFFFFFBEB.toInt(), 0.35f)
            detailStrokePaint.strokeWidth = r * 0.24f
            starPath.reset()
            starPath.moveTo(-r * 1.2f, -r * 0.32f + drift * 0.4f)
            starPath.quadTo(0f, -r * 0.52f, r * 1.2f, -r * 0.18f)
            starPath.moveTo(-r * 1.2f, r * 0.26f)
            starPath.quadTo(0f, r * 0.08f + drift * 0.3f, r * 1.2f, r * 0.34f)
            canvas.drawPath(starPath, detailStrokePaint)
        }
    }

    private fun drawEarth(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean, density: Float) {
        val oceanL = if (customTint) mixColor(Color.WHITE, tint, 0.35f) else 0xFF38BDF8.toInt()
        val oceanM = if (customTint) tint else 0xFF1D4ED8.toInt()
        val oceanD = if (customTint) mixColor(tint, 0xFF082F49.toInt(), 0.65f) else 0xFF0F172A.toInt()
        drawSphereBase(canvas, r, oceanL, oceanM, oceanD)
        clipCircle(canvas, r) {
            val spinFrac = ((phase * 0.28f) % 1f).let { if (it < 0f) it + 1f else it }
            val spin = spinFrac * r * 2.6f - r * 1.3f
            val landCol = if (customTint) mixColor(Color.WHITE, tint, 0.55f) else 0xFF34D399.toInt()
            detailFillPaint.shader = null
            detailFillPaint.color = withAlpha(landCol, if (customTint) 0.42f else 0.78f)
            for (offset in floatArrayOf(spin, spin - r * 2.6f)) {
                tempRect.set(offset - r * 0.63f, -r * 0.50f, offset + r * 0.33f, r * 0.06f)
                canvas.drawOval(tempRect, detailFillPaint)
                tempRect.set(offset + r * 0.08f, -r * 0.17f, offset + r * 0.76f, r * 0.67f)
                canvas.drawOval(tempRect, detailFillPaint)
            }
            detailStrokePaint.shader = null
            detailStrokePaint.color = withAlpha(Color.WHITE, 0.52f)
            detailStrokePaint.strokeWidth = r * 0.14f
            canvas.drawLine(-r * 0.65f, -r * 0.42f, r * 0.28f, -r * 0.36f, detailStrokePaint)
            canvas.drawLine(-r * 0.20f, r * 0.45f, r * 0.65f, r * 0.38f, detailStrokePaint)
        }
        detailStrokePaint.shader = null
        detailStrokePaint.color = withAlpha(if (customTint) tint else 0xFF7DD3FC.toInt(), 0.72f)
        detailStrokePaint.strokeWidth = 1.1f * density
        canvas.drawCircle(0f, 0f, (r - 0.3f * density).coerceAtLeast(1f), detailStrokePaint)
    }

    private fun drawMars(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.30f) else 0xFFFDBA74.toInt()
        val cM = if (customTint) tint else 0xFFDC5332.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF450A0A.toInt(), 0.60f) else 0xFF6B1D14.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            detailFillPaint.shader = null
            detailFillPaint.color = withAlpha(0xFF431407.toInt(), 0.28f)
            tempRect.set(-r * 0.25f, -r * 0.09f, r * 0.65f, r * 0.39f)
            canvas.drawOval(tempRect, detailFillPaint)
            detailFillPaint.color = withAlpha(Color.WHITE, 0.78f)
            tempRect.set(-r * 0.42f, -r * 1.06f, r * 0.42f, -r * 0.70f)
            canvas.drawOval(tempRect, detailFillPaint)
        }
    }

    private fun drawJupiter(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.25f) else 0xFFFEF3C7.toInt()
        val cM = if (customTint) tint else 0xFFD99B66.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF2E1608.toInt(), 0.60f) else 0xFF7C4322.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            detailFillPaint.shader = null
            drawBand(canvas, r, -0.56f, 0.22f, 0xFFB46537.toInt(), 0.48f, tint, customTint)
            drawBand(canvas, r, -0.18f, 0.24f, 0xFFFEF3C7.toInt(), 0.42f, tint, customTint)
            drawBand(canvas, r, 0.18f, 0.26f, 0xFF9A4D26.toInt(), 0.52f, tint, customTint)
            drawBand(canvas, r, 0.56f, 0.20f, 0xFFF5D0A9.toInt(), 0.36f, tint, customTint)
            val spotX = sin(phase * 0.55).toFloat() * r * 0.42f
            val spotCol = if (customTint) mixColor(tint, 0xFFEF4444.toInt(), 0.55f) else 0xFFDC4C2E.toInt()
            detailFillPaint.color = withAlpha(spotCol, 0.85f)
            tempRect.set(spotX - r * 0.28f, r * 0.10f, spotX + r * 0.28f, r * 0.42f)
            canvas.drawOval(tempRect, detailFillPaint)
        }
    }

    private fun drawSaturnBody(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val pr = r * 0.86f
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.30f) else 0xFFFFF7DB.toInt()
        val cM = if (customTint) tint else 0xFFE4BE7A.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF3B240B.toInt(), 0.58f) else 0xFF8F6934.toInt()
        drawSphereBase(canvas, pr, cL, cM, cD)
        clipCircle(canvas, pr) {
            detailFillPaint.shader = null
            detailFillPaint.color = withAlpha(Color.WHITE, 0.20f)
            canvas.drawRect(-pr, -pr * 0.24f, pr, -pr * 0.04f, detailFillPaint)
            detailFillPaint.color = withAlpha(0xFF78350F.toInt(), 0.18f)
            canvas.drawRect(-pr, pr * 0.14f, pr, pr * 0.32f, detailFillPaint)
        }
    }

    private fun drawUranusBody(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val pr = r * 0.90f
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.25f) else 0xFFE0FAFF.toInt()
        val cM = if (customTint) tint else 0xFF67E8F9.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF083344.toInt(), 0.55f) else 0xFF0E7490.toInt()
        drawSphereBase(canvas, pr, cL, cM, cD)
    }

    private fun drawNeptune(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean, density: Float) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.35f) else 0xFF93C5FD.toInt()
        val cM = if (customTint) tint else 0xFF2563EB.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF0C1238.toInt(), 0.65f) else 0xFF172554.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            val shift = sin(phase * 0.9).toFloat() * r * 0.14f
            detailStrokePaint.shader = null
            detailStrokePaint.color = withAlpha(0xFFBAE6FD.toInt(), 0.45f)
            detailStrokePaint.strokeWidth = r * 0.14f
            canvas.drawLine(-r * 0.75f + shift, -r * 0.26f, r * 0.55f + shift, -r * 0.18f, detailStrokePaint)
            canvas.drawLine(-r * 0.45f - shift, r * 0.30f, r * 0.72f - shift, r * 0.22f, detailStrokePaint)
        }
        detailStrokePaint.shader = null
        detailStrokePaint.color = withAlpha(0xFF93C5FD.toInt(), 0.50f)
        detailStrokePaint.strokeWidth = 0.9f * density
        canvas.drawCircle(0f, 0f, (r - 0.3f * density).coerceAtLeast(1f), detailStrokePaint)
    }

    private fun drawCrater(canvas: Canvas, x: Float, y: Float, cr: Float, color: Int, alpha: Float) {
        detailFillPaint.color = withAlpha(color, alpha)
        canvas.drawCircle(x, y, cr, detailFillPaint)
    }

    private fun drawBand(
        canvas: Canvas,
        r: Float,
        yNorm: Float,
        hNorm: Float,
        baseCol: Int,
        alpha: Float,
        tint: Int,
        customTint: Boolean,
    ) {
        val col = if (customTint) mixColor(tint, baseCol, 0.35f) else baseCol
        detailFillPaint.color = withAlpha(col, alpha)
        val halfH = hNorm * r * 0.5f
        canvas.drawRect(-r, yNorm * r - halfH, r, yNorm * r + halfH, detailFillPaint)
    }

    private fun traceChubbyStarPath(outerR: Float, innerR: Float, cornerRatio: Float) {
        val xs = FloatArray(10)
        val ys = FloatArray(10)
        for (i in 0 until 10) {
            val ang = -PI * 0.5 + i * (PI / 5.0)
            val rad = if (i % 2 == 0) outerR else innerR
            xs[i] = cos(ang).toFloat() * rad
            ys[i] = sin(ang).toFloat() * rad
        }
        starPath.reset()
        for (i in 0 until 10) {
            val prev = (i + 9) % 10
            val next = (i + 1) % 10
            val k = if (i % 2 == 0) cornerRatio else cornerRatio * 0.85f
            val p1x = xs[i] + (xs[prev] - xs[i]) * k
            val p1y = ys[i] + (ys[prev] - ys[i]) * k
            val p2x = xs[i] + (xs[next] - xs[i]) * k
            val p2y = ys[i] + (ys[next] - ys[i]) * k
            if (i == 0) starPath.moveTo(p1x, p1y) else starPath.lineTo(p1x, p1y)
            starPath.quadTo(xs[i], ys[i], p2x, p2y)
        }
        starPath.close()
    }

    private fun ensureMoonScratch(): Bitmap {
        val existing = moonScratch
        if (existing != null && !existing.isRecycled) return existing
        val created = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        moonScratch = created
        moonScratchCanvas = Canvas(created)
        return created
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        CosmicBackgroundRenderer.withAlpha(color, alpha)

    private fun mixColor(a: Int, b: Int, ratio: Float): Int =
        CosmicBackgroundRenderer.mixColor(a, b, ratio)
}
