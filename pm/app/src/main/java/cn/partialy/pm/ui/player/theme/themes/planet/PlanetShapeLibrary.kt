package cn.partialy.pm.ui.player.theme.themes.planet

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 12 种星体形态库（满月 / 弯月 / 胖星星 / 太阳 / 八大行星）：
 * - 统一采用柔光 3D 立体质感，去除了小尺寸下显脏的细白描边与多余漂浮装饰
 * - 全矢量 Path / Shader 绘制，无离屏 Bitmap 分配，兼容任意 DPI 与自定义着色模式
 */
class PlanetShapeLibrary {

    private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val detailFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val detailStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val workPath = Path()
    private val clipPath = Path()
    private val tempRect = RectF()
    private val ringRect = RectF()
    private val starXs = FloatArray(10)
    private val starYs = FloatArray(10)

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
                val ringLeft = if (customTint) mixColor(tintColor, 0xFF9A5B08.toInt(), 0.42f) else 0xFFD48A10.toInt()
                val ringRight = if (customTint) mixColor(Color.WHITE, tintColor, 0.48f) else 0xFFF7D138.toInt()
                val rx = r * SATURN_RING_RX
                val ry = r * SATURN_RING_RY
                canvas.save()
                canvas.rotate(SATURN_TILT_DEG)
                detailStrokePaint.strokeCap = Paint.Cap.ROUND
                detailStrokePaint.strokeWidth = (r * SATURN_RING_STROKE).coerceAtLeast(1.4f * density)
                detailStrokePaint.shader = LinearGradient(-rx, 0f, rx, 0f, ringLeft, ringRight, Shader.TileMode.CLAMP)
                ringRect.set(-rx, -ry, rx, ry)
                canvas.drawArc(ringRect, 180f, 180f, false, detailStrokePaint)
                detailStrokePaint.shader = null
                canvas.restore()
            }
            ThemeIds.SHAPE_URANUS -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.36f) else 0xFFB0F0EA.toInt()
                val rx = r * URANUS_RING_RX
                val ry = r * URANUS_RING_RY
                canvas.save()
                canvas.rotate(URANUS_TILT_DEG)
                detailStrokePaint.shader = null
                detailStrokePaint.strokeCap = Paint.Cap.ROUND
                detailStrokePaint.color = withAlpha(ringCol, 0.78f)
                detailStrokePaint.strokeWidth = (r * URANUS_RING_STROKE).coerceAtLeast(1.1f * density)
                ringRect.set(-rx, -ry, rx, ry)
                // 右下弧段从球体后方穿过
                canvas.drawArc(ringRect, 0f, 180f, false, detailStrokePaint)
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
            ThemeIds.SHAPE_MOON_FULL -> drawFullMoon(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_MOON_CRESCENT -> drawCrescentMoon(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_STAR_CHUBBY -> drawChubbyStar(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_SUN -> drawSun(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_MERCURY -> drawMercury(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_VENUS -> drawVenus(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_EARTH -> drawEarth(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_MARS -> drawMars(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_JUPITER -> drawJupiter(canvas, r, phase, tintColor, customTint)
            ThemeIds.SHAPE_SATURN -> drawSaturnBody(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_URANUS -> drawUranusBody(canvas, r, tintColor, customTint)
            ThemeIds.SHAPE_NEPTUNE -> drawNeptune(canvas, r, tintColor, customTint)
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
                val ringLeft = if (customTint) mixColor(tintColor, 0xFFB45309.toInt(), 0.32f) else 0xFFE69F14.toInt()
                val ringRight = if (customTint) mixColor(Color.WHITE, tintColor, 0.36f) else 0xFFFFE74C.toInt()
                val rx = r * SATURN_RING_RX
                val ry = r * SATURN_RING_RY
                canvas.save()
                canvas.rotate(SATURN_TILT_DEG)
                detailStrokePaint.strokeCap = Paint.Cap.ROUND
                detailStrokePaint.strokeWidth = (r * SATURN_RING_STROKE).coerceAtLeast(1.4f * density)
                detailStrokePaint.shader = LinearGradient(-rx, 0f, rx, 0f, ringLeft, ringRight, Shader.TileMode.CLAMP)
                ringRect.set(-rx, -ry, rx, ry)
                canvas.drawArc(ringRect, 0f, 180f, false, detailStrokePaint)

                // 环面受光细高光
                detailStrokePaint.shader = null
                val ringSpec = if (customTint) mixColor(Color.WHITE, tintColor, 0.15f) else 0xFFFFF8C2.toInt()
                detailStrokePaint.color = withAlpha(ringSpec, 0.45f)
                detailStrokePaint.strokeWidth = (r * 0.055f).coerceAtLeast(0.7f * density)
                ringRect.set(-rx * 0.96f, -ry * 0.88f, rx * 0.96f, ry * 0.88f)
                canvas.drawArc(ringRect, 8f, 164f, false, detailStrokePaint)
                canvas.restore()
            }
            ThemeIds.SHAPE_URANUS -> {
                val ringCol = if (customTint) mixColor(Color.WHITE, tintColor, 0.28f) else 0xFFC8FBF5.toInt()
                val rx = r * URANUS_RING_RX
                val ry = r * URANUS_RING_RY
                canvas.save()
                canvas.rotate(URANUS_TILT_DEG)
                detailStrokePaint.shader = null
                detailStrokePaint.strokeCap = Paint.Cap.ROUND
                detailStrokePaint.color = withAlpha(ringCol, 0.96f)
                detailStrokePaint.strokeWidth = (r * URANUS_RING_STROKE).coerceAtLeast(1.1f * density)
                ringRect.set(-rx, -ry, rx, ry)
                // 左上弧段清晰跨过球体前方
                canvas.drawArc(ringRect, 180f, 180f, false, detailStrokePaint)
                canvas.restore()
            }
        }
    }

    fun drawFourPointStar(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Float) {
        if (radius <= 0.4f || alpha <= 0.01f) return
        workPath.reset()
        val inner = radius * 0.24f
        for (i in 0 until 8) {
            val ang = i * (PI / 4.0)
            val rad = if (i % 2 == 0) radius else inner
            val px = x + cos(ang).toFloat() * rad
            val py = y + sin(ang).toFloat() * rad
            if (i == 0) workPath.moveTo(px, py) else workPath.lineTo(px, py)
        }
        workPath.close()
        detailFillPaint.shader = null
        detailFillPaint.color = withAlpha(color, alpha)
        canvas.drawPath(workPath, detailFillPaint)
    }

    fun release() {
        // 全矢量实现无离屏位图，保留空方法兼容现有生命周期调用
    }

    private fun drawSphereBase(
        canvas: Canvas,
        r: Float,
        lightCol: Int,
        midCol: Int,
        darkCol: Int,
        lightOffsetX: Float = -0.32f,
        lightOffsetY: Float = -0.34f,
    ) {
        spherePaint.shader = RadialGradient(
            r * lightOffsetX,
            r * lightOffsetY,
            (r * 1.42f).coerceAtLeast(1f),
            intArrayOf(lightCol, midCol, darkCol),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, r, spherePaint)
        spherePaint.shader = null
    }

    private fun clipCircle(canvas: Canvas, r: Float, block: () -> Unit) {
        clipPath.reset()
        clipPath.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        block()
        canvas.restore()
    }

    private fun drawSpecularDisc(
        canvas: Canvas,
        r: Float,
        cxNorm: Float = -0.30f,
        cyNorm: Float = -0.28f,
        radNorm: Float = 0.35f,
        color: Int = Color.WHITE,
        alpha: Float = 0.22f,
    ) {
        val cx = cxNorm * r
        val cy = cyNorm * r
        val dr = (radNorm * r).coerceAtLeast(0.8f)
        detailFillPaint.shader = LinearGradient(
            cx - dr,
            cy - dr,
            cx + dr,
            cy + dr,
            withAlpha(color, alpha),
            withAlpha(color, alpha * 0.58f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, dr, detailFillPaint)
        detailFillPaint.shader = null
    }

    private fun drawSculptedCrater(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        cr: Float,
        shadowCol: Int,
        litCol: Int,
        rimCol: Int,
        alpha: Float,
    ) {
        if (cr <= 0.4f) return
        // 凹陷内阴影：左上偏暗、右下受光微亮
        detailFillPaint.shader = LinearGradient(
            cx - cr * 0.85f,
            cy - cr * 0.85f,
            cx + cr * 0.85f,
            cy + cr * 0.85f,
            withAlpha(shadowCol, alpha),
            withAlpha(litCol, alpha * 0.42f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, cr, detailFillPaint)
        detailFillPaint.shader = null

        // 右下受光边缘柔光，强化 3D 凹坑层次
        detailStrokePaint.shader = null
        detailStrokePaint.strokeCap = Paint.Cap.ROUND
        detailStrokePaint.strokeWidth = (cr * 0.16f).coerceAtLeast(0.6f)
        detailStrokePaint.color = withAlpha(rimCol, alpha * 0.46f)
        tempRect.set(cx - cr, cy - cr, cx + cr, cy + cr)
        canvas.drawArc(tempRect, 12f, 105f, false, detailStrokePaint)
    }

    private fun drawFullMoon(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cLight = if (customTint) mixColor(Color.WHITE, tint, 0.22f) else 0xFFFFF8B8.toInt()
        val cMid = if (customTint) mixColor(Color.WHITE, tint, 0.68f) else 0xFFF9CA62.toInt()
        val cWarm = if (customTint) tint else 0xFFEB9855.toInt()
        val cDark = if (customTint) mixColor(tint, 0xFF3E1C1A.toInt(), 0.42f) else 0xFFD27254.toInt()

        spherePaint.shader = RadialGradient(
            r * 0.24f,
            -r * 0.30f,
            (r * 1.48f).coerceAtLeast(1f),
            intArrayOf(cLight, cMid, cWarm, cDark),
            floatArrayOf(0f, 0.44f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, r, spherePaint)
        spherePaint.shader = null

        clipCircle(canvas, r) {
            val craterShadow = if (customTint) mixColor(tint, 0xFF5A2E0E.toInt(), 0.48f) else 0xFFC98632.toInt()
            val craterLit = if (customTint) mixColor(Color.WHITE, tint, 0.55f) else 0xFFFCE088.toInt()
            val craterRim = if (customTint) mixColor(Color.WHITE, tint, 0.18f) else 0xFFFFF8C8.toInt()
            val roseShadow = if (customTint) mixColor(tint, 0xFF6B1E2E.toInt(), 0.45f) else 0xFFC25E5B.toInt()

            drawSculptedCrater(canvas, -0.42f * r, -0.22f * r, 0.23f * r, craterShadow, craterLit, craterRim, 0.76f)
            drawSculptedCrater(canvas, 0.34f * r, -0.32f * r, 0.16f * r, craterShadow, craterLit, craterRim, 0.64f)
            drawSculptedCrater(canvas, -0.02f * r, -0.60f * r, 0.11f * r, craterShadow, craterLit, craterRim, 0.54f)
            drawSculptedCrater(canvas, 0.03f * r, 0.34f * r, 0.19f * r, craterShadow, craterLit, craterRim, 0.72f)
            drawSculptedCrater(canvas, 0.68f * r, 0.26f * r, 0.19f * r, craterShadow, craterLit, craterRim, 0.56f)
            drawSculptedCrater(canvas, -0.56f * r, 0.58f * r, 0.26f * r, roseShadow, cWarm, cLight, 0.74f)
            drawSculptedCrater(canvas, -0.80f * r, 0.16f * r, 0.10f * r, craterShadow, craterLit, craterRim, 0.48f)
        }
    }

    private fun drawCrescentMoon(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val outerR = r * 1.06f
        val cutX = -0.36f * outerR
        val cutY = -0.40f * outerR
        val cutR = 0.87f * outerR

        buildRoundedCrescentPath(outerR, cutX, cutY, cutR)

        val cLight = if (customTint) mixColor(Color.WHITE, tint, 0.22f) else 0xFFFFF6AC.toInt()
        val cMid = if (customTint) tint else 0xFFFCD160.toInt()
        val cDark = if (customTint) mixColor(tint, 0xFF7C2D12.toInt(), 0.38f) else 0xFFF19550.toInt()

        canvas.save()
        if (phase != 0f) {
            canvas.rotate(sin(phase * 1.4).toFloat() * 4.2f)
        }

        // 1. 主体暖金渐变填充
        detailFillPaint.shader = LinearGradient(
            -outerR * 0.25f,
            -outerR * 0.80f,
            outerR * 0.65f,
            outerR * 0.92f,
            intArrayOf(cLight, cMid, cDark),
            floatArrayOf(0f, 0.54f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(workPath, detailFillPaint)
        detailFillPaint.shader = null

        // 2. 裁剪在月牙内部绘制立体柔光与浅坑
        canvas.save()
        canvas.clipPath(workPath)

        // 月腹中央柔和立体高光
        detailFillPaint.shader = RadialGradient(
            outerR * 0.22f,
            outerR * 0.10f,
            (outerR * 0.92f).coerceAtLeast(1f),
            intArrayOf(withAlpha(cLight, 0.55f), withAlpha(cMid, 0f)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(outerR * 0.22f, outerR * 0.10f, outerR * 0.92f, detailFillPaint)
        detailFillPaint.shader = null

        // 内弧受光高光边，突出饱满厚度
        detailStrokePaint.shader = null
        detailStrokePaint.strokeCap = Paint.Cap.ROUND
        detailStrokePaint.color = withAlpha(cLight, 0.42f)
        detailStrokePaint.strokeWidth = outerR * 0.08f
        canvas.drawCircle(cutX, cutY, cutR, detailStrokePaint)

        // 月腹 4 枚柔和浅坑
        val craterShadow = if (customTint) mixColor(tint, 0xFF6B2D0E.toInt(), 0.45f) else 0xFFD98B38.toInt()
        val craterLit = if (customTint) mixColor(Color.WHITE, tint, 0.50f) else 0xFFFEE28C.toInt()
        val craterRim = if (customTint) mixColor(Color.WHITE, tint, 0.18f) else 0xFFFFF8CA.toInt()
        drawSculptedCrater(canvas, 0.32f * outerR, 0.30f * outerR, 0.19f * outerR, craterShadow, craterLit, craterRim, 0.56f)
        drawSculptedCrater(canvas, 0.62f * outerR, -0.18f * outerR, 0.13f * outerR, craterShadow, craterLit, craterRim, 0.48f)
        drawSculptedCrater(canvas, -0.26f * outerR, 0.66f * outerR, 0.14f * outerR, craterShadow, craterLit, craterRim, 0.50f)
        drawSculptedCrater(canvas, 0.48f * outerR, -0.54f * outerR, 0.08f * outerR, craterShadow, craterLit, craterRim, 0.42f)

        canvas.restore()
        canvas.restore()
    }

    private fun buildRoundedCrescentPath(outerR: Float, cutX: Float, cutY: Float, cutR: Float) {
        val d = hypot(cutX.toDouble(), cutY.toDouble()).toFloat().coerceAtLeast(0.001f)
        val phiRad = atan2(cutY.toDouble(), cutX.toDouble())
        val cosAlpha = ((outerR * outerR + d * d - cutR * cutR) / (2f * outerR * d)).coerceIn(-1f, 1f)
        val alphaRad = acos(cosAlpha.toDouble())

        val a1Rad = phiRad + alphaRad
        val a2Rad = phiRad - alphaRad
        val p1x = (cos(a1Rad) * outerR).toFloat()
        val p1y = (sin(a1Rad) * outerR).toFloat()
        val p2x = (cos(a2Rad) * outerR).toFloat()
        val p2y = (sin(a2Rad) * outerR).toFloat()

        val a1Deg = Math.toDegrees(a1Rad).toFloat()
        val alphaDeg = Math.toDegrees(alphaRad).toFloat()
        val outerSweep = 360f - 2f * alphaDeg

        val b1Deg = Math.toDegrees(atan2((p1y - cutY).toDouble(), (p1x - cutX).toDouble())).toFloat()
        val b2Deg = Math.toDegrees(atan2((p2y - cutY).toDouble(), (p2x - cutX).toDouble())).toFloat()
        var innerSweep = b1Deg - b2Deg
        while (innerSweep > 0f) innerSweep -= 360f
        while (innerSweep <= -360f) innerSweep += 360f

        val tipInsetOuter = 4.6f
        val tipInsetInner = 5.4f
        val outerStart = a1Deg + tipInsetOuter
        val outerSweepTrimmed = (outerSweep - tipInsetOuter * 2f).coerceAtLeast(10f)
        val innerStart = b2Deg - tipInsetInner
        val innerSweepTrimmed = (innerSweep + tipInsetInner * 2f).coerceAtMost(-10f)

        val outerStartRad = Math.toRadians(outerStart.toDouble())
        val outerStartX = (cos(outerStartRad) * outerR).toFloat()
        val outerStartY = (sin(outerStartRad) * outerR).toFloat()

        val innerStartRad = Math.toRadians(innerStart.toDouble())
        val innerStartX = cutX + (cos(innerStartRad) * cutR).toFloat()
        val innerStartY = cutY + (sin(innerStartRad) * cutR).toFloat()

        workPath.reset()
        tempRect.set(-outerR, -outerR, outerR, outerR)
        workPath.arcTo(tempRect, outerStart, outerSweepTrimmed, true)
        workPath.quadTo(p2x, p2y, innerStartX, innerStartY)
        tempRect.set(cutX - cutR, cutY - cutR, cutX + cutR, cutY + cutR)
        workPath.arcTo(tempRect, innerStart, innerSweepTrimmed, false)
        workPath.quadTo(p1x, p1y, outerStartX, outerStartY)
        workPath.close()
    }

    private fun drawChubbyStar(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val outerR = r * 1.18f
        val innerR = r * 0.66f
        traceChubbyStarPath(outerR, innerR, 0.46f)

        val cRimTop = if (customTint) mixColor(tint, 0xFF78350F.toInt(), 0.16f) else 0xFFEBAC1C.toInt()
        val cRimBot = if (customTint) mixColor(tint, 0xFF5A2A00.toInt(), 0.44f) else 0xFFCC800C.toInt()
        val cMid = if (customTint) tint else 0xFFF9CE2C.toInt()
        val cBright = if (customTint) mixColor(Color.WHITE, tint, 0.42f) else 0xFFFFE548.toInt()
        val cGlow = if (customTint) mixColor(Color.WHITE, tint, 0.18f) else 0xFFFFF482.toInt()

        canvas.save()
        canvas.translate(0f, r * 0.06f)
        if (phase != 0f) {
            canvas.rotate(sin(phase * 1.6).toFloat() * 5.8f)
        }

        // 1. 琥珀金暗部基底（形成边缘 3D 厚度）
        detailFillPaint.shader = LinearGradient(
            0f,
            -outerR,
            0f,
            outerR,
            cRimTop,
            cRimBot,
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(workPath, detailFillPaint)
        detailFillPaint.shader = null

        // 2. 多层柔光向内收敛，营造饱满枕状 3D 体积感
        canvas.save()
        canvas.clipPath(workPath)

        // 中层暖黄隆起
        canvas.save()
        canvas.translate(0f, -r * 0.03f)
        canvas.scale(0.93f, 0.93f)
        detailFillPaint.color = withAlpha(cMid, 0.82f)
        canvas.drawPath(workPath, detailFillPaint)
        canvas.restore()

        // 内层亮黄饱满面
        canvas.save()
        canvas.translate(0f, -r * 0.055f)
        canvas.scale(0.84f, 0.84f)
        detailFillPaint.shader = RadialGradient(
            0f,
            -r * 0.12f,
            (outerR * 0.95f).coerceAtLeast(1f),
            intArrayOf(cGlow, cBright, cMid),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(workPath, detailFillPaint)
        detailFillPaint.shader = null
        canvas.restore()

        // 上半柔和聚光与底部柔和阴影
        detailFillPaint.shader = LinearGradient(
            0f,
            -outerR * 0.92f,
            0f,
            outerR * 0.92f,
            intArrayOf(withAlpha(cGlow, 0.34f), Color.TRANSPARENT, withAlpha(cRimBot, 0.24f)),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(workPath, detailFillPaint)
        detailFillPaint.shader = null

        canvas.restore()
        canvas.restore()
    }

    private fun drawSun(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val coronaTop = if (customTint) mixColor(Color.WHITE, tint, 0.45f) else 0xFFFFA530.toInt()
        val coronaMid = if (customTint) mixColor(tint, 0xFFEA580C.toInt(), 0.35f) else 0xFFF57E25.toInt()
        val coronaBot = if (customTint) mixColor(tint, 0xFF9A3412.toInt(), 0.52f) else 0xFFDE5222.toInt()

        val coreHot = if (customTint) mixColor(Color.WHITE, tint, 0.20f) else 0xFFFFEF5E.toInt()
        val coreMid = if (customTint) tint else 0xFFFAC629.toInt()
        val coreEdge = if (customTint) mixColor(tint, 0xFF9A3412.toInt(), 0.38f) else 0xFFE9891D.toInt()

        // 1. 12 瓣连续圆润波浪橘红日冕
        buildWavySunCoronaPath(r, petals = 12)
        canvas.save()
        if (phase != 0f) {
            canvas.rotate((phase * 18f) % 360f)
        }
        detailFillPaint.shader = LinearGradient(
            -r * 0.9f,
            -r * 1.1f,
            r * 0.9f,
            r * 1.1f,
            intArrayOf(coronaTop, coronaMid, coronaBot),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(workPath, detailFillPaint)
        detailFillPaint.shader = null
        canvas.restore()

        // 2. 日冕与内核交界处的柔和立体压暗
        val coreR = r * 0.84f
        detailFillPaint.shader = RadialGradient(
            0f,
            0f,
            (r * 1.02f).coerceAtLeast(1f),
            intArrayOf(withAlpha(coronaBot, 0.34f), withAlpha(coronaBot, 0.16f), Color.TRANSPARENT),
            floatArrayOf(0.76f, 0.88f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, r * 1.02f, detailFillPaint)
        detailFillPaint.shader = null

        // 3. 暖金立体内核
        drawSphereBase(
            canvas = canvas,
            r = coreR,
            lightCol = coreHot,
            midCol = coreMid,
            darkCol = coreEdge,
            lightOffsetX = -0.22f,
            lightOffsetY = -0.28f,
        )
    }

    private fun buildWavySunCoronaPath(r: Float, petals: Int) {
        val steps = petals * 6
        workPath.reset()
        for (i in 0 until steps) {
            val theta = -PI * 0.5 + (i.toDouble() / steps) * (PI * 2.0)
            val rad = r * (1.035f + 0.128f * cos(petals * (theta + PI * 0.5)).toFloat())
            val px = cos(theta).toFloat() * rad
            val py = sin(theta).toFloat() * rad
            if (i == 0) workPath.moveTo(px, py) else workPath.lineTo(px, py)
        }
        workPath.close()
    }

    private fun drawMercury(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.28f) else 0xFFB6B1AD.toInt()
        val cM = if (customTint) tint else 0xFFA49F9B.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF1F242D.toInt(), 0.34f) else 0xFF8E8985.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            drawSpecularDisc(canvas, r, alpha = 0.22f)
        }
    }

    private fun drawVenus(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.28f) else 0xFFECD09F.toInt()
        val cM = if (customTint) tint else 0xFFDFBC84.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF3A2410.toInt(), 0.34f) else 0xFFC79D63.toInt()
        val bandCol = if (customTint) mixColor(tint, 0xFF3A2410.toInt(), 0.42f) else 0xFFB08856.toInt()
        drawBandedPlanet(canvas, r, phase, cL, cM, cD, bandCol, specularAlpha = 0.20f)
    }

    private fun drawJupiter(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.26f) else 0xFFD8B69D.toInt()
        val cM = if (customTint) tint else 0xFFC59F83.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF2E1A0E.toInt(), 0.36f) else 0xFFAB8165.toInt()
        val bandCol = if (customTint) mixColor(tint, 0xFF2E1A0E.toInt(), 0.44f) else 0xFF966D53.toInt()
        drawBandedPlanet(canvas, r, phase, cL, cM, cD, bandCol, specularAlpha = 0.20f)
    }

    private fun drawBandedPlanet(
        canvas: Canvas,
        r: Float,
        phase: Float,
        cLight: Int,
        cMid: Int,
        cDark: Int,
        bandCol: Int,
        specularAlpha: Float,
    ) {
        drawSphereBase(canvas, r, cLight, cMid, cDark)
        clipCircle(canvas, r) {
            val drift = if (phase == 0f) 0f else sin(phase * 0.65).toFloat() * r * 0.025f

            // 两条柔和向下弯曲的同色系大气条带
            detailStrokePaint.shader = null
            detailStrokePaint.strokeCap = Paint.Cap.BUTT
            detailStrokePaint.color = withAlpha(bandCol, 0.84f)
            detailStrokePaint.strokeWidth = r * 0.145f
            workPath.reset()
            workPath.moveTo(-r * 1.15f, -r * 0.31f + drift)
            workPath.quadTo(0f, -r * 0.07f + drift, r * 1.15f, -r * 0.31f + drift)
            canvas.drawPath(workPath, detailStrokePaint)

            detailStrokePaint.strokeWidth = r * 0.152f
            workPath.reset()
            workPath.moveTo(-r * 1.15f, r * 0.18f - drift * 0.7f)
            workPath.quadTo(0f, r * 0.42f - drift * 0.7f, r * 1.15f, r * 0.18f - drift * 0.7f)
            canvas.drawPath(workPath, detailStrokePaint)

            // 底部居中的克制短条细节
            detailFillPaint.shader = null
            detailFillPaint.color = withAlpha(bandCol, 0.84f)
            val barHalfW = r * 0.48f
            val barHalfH = r * 0.068f
            val barCy = r * 0.64f + drift * 0.4f
            tempRect.set(-barHalfW, barCy - barHalfH, barHalfW, barCy + barHalfH)
            canvas.drawRoundRect(tempRect, r * 0.025f, r * 0.025f, detailFillPaint)

            // 左上柔和半透圆斑高光
            drawSpecularDisc(canvas, r, alpha = specularAlpha)
        }
    }

    private fun drawEarth(canvas: Canvas, r: Float, phase: Float, tint: Int, customTint: Boolean) {
        val oceanL = if (customTint) mixColor(Color.WHITE, tint, 0.30f) else 0xFF47DAFF.toInt()
        val oceanM = if (customTint) tint else 0xFF3A8CF5.toInt()
        val oceanD = if (customTint) mixColor(tint, 0xFF1E1B4B.toInt(), 0.46f) else 0xFF4452D2.toInt()
        drawSphereBase(
            canvas = canvas,
            r = r,
            lightCol = oceanL,
            midCol = oceanM,
            darkCol = oceanD,
            lightOffsetX = 0.24f,
            lightOffsetY = -0.34f,
        )
        clipCircle(canvas, r) {
            val period = r * 2.5f
            val spin = if (phase == 0f) {
                0f
            } else {
                val frac = ((phase * 0.16f) % 1f).let { if (it < 0f) it + 1f else it }
                frac * period
            }
            val landTop = if (customTint) mixColor(Color.WHITE, tint, 0.56f) else 0xFF90FBB5.toInt()
            val landMid = if (customTint) mixColor(Color.WHITE, tint, 0.38f) else 0xFF56E2A2.toInt()
            val landBot = if (customTint) mixColor(tint, 0xFF0F172A.toInt(), 0.18f) else 0xFF33B98F.toInt()

            detailFillPaint.shader = LinearGradient(
                r * 0.55f,
                -r * 0.85f,
                -r * 0.55f,
                r * 0.85f,
                intArrayOf(landTop, landMid, landBot),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )

            drawEarthContinentsAt(canvas, r, spin)
            if (spin > 0.001f) {
                drawEarthContinentsAt(canvas, r, spin - period)
            }
            detailFillPaint.shader = null

            // 柔和球面边缘压暗，使陆地自然贴合球体弧度
            detailFillPaint.shader = RadialGradient(
                r * 0.22f,
                -r * 0.32f,
                (r * 1.38f).coerceAtLeast(1f),
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, withAlpha(oceanD, 0.28f)),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(0f, 0f, r, detailFillPaint)
            detailFillPaint.shader = null
        }
    }

    private fun drawEarthContinentsAt(canvas: Canvas, r: Float, ox: Float) {
        // 1. 右上有机轮廓主大陆
        workPath.reset()
        workPath.moveTo(ox - 0.14f * r, -0.96f * r)
        workPath.cubicTo(ox + 0.34f * r, -1.00f * r, ox + 0.86f * r, -0.74f * r, ox + 1.00f * r, -0.28f * r)
        workPath.cubicTo(ox + 0.94f * r, -0.02f * r, ox + 0.72f * r, 0.04f * r, ox + 0.50f * r, -0.08f * r)
        workPath.cubicTo(ox + 0.36f * r, -0.16f * r, ox + 0.30f * r, -0.32f * r, ox + 0.14f * r, -0.24f * r)
        workPath.cubicTo(ox - 0.04f * r, -0.15f * r, ox - 0.22f * r, -0.26f * r, ox - 0.20f * r, -0.44f * r)
        workPath.cubicTo(ox - 0.18f * r, -0.58f * r, ox - 0.02f * r, -0.60f * r, ox - 0.10f * r, -0.76f * r)
        workPath.cubicTo(ox - 0.16f * r, -0.84f * r, ox - 0.20f * r, -0.92f * r, ox - 0.14f * r, -0.96f * r)
        workPath.close()
        canvas.drawPath(workPath, detailFillPaint)

        // 2. 中下弯曲延伸大陆
        workPath.reset()
        workPath.moveTo(ox - 0.62f * r, -0.22f * r)
        workPath.cubicTo(ox - 0.36f * r, -0.30f * r, ox - 0.12f * r, -0.14f * r, ox + 0.16f * r, -0.04f * r)
        workPath.cubicTo(ox + 0.38f * r, 0.04f * r, ox + 0.40f * r, 0.24f * r, ox + 0.24f * r, 0.44f * r)
        workPath.cubicTo(ox + 0.12f * r, 0.60f * r, ox + 0.06f * r, 0.80f * r, ox - 0.12f * r, 0.80f * r)
        workPath.cubicTo(ox - 0.28f * r, 0.80f * r, ox - 0.28f * r, 0.56f * r, ox - 0.36f * r, 0.38f * r)
        workPath.cubicTo(ox - 0.46f * r, 0.22f * r, ox - 0.72f * r, 0.12f * r, ox - 0.68f * r, -0.08f * r)
        workPath.cubicTo(ox - 0.67f * r, -0.14f * r, ox - 0.65f * r, -0.20f * r, ox - 0.62f * r, -0.22f * r)
        workPath.close()
        canvas.drawPath(workPath, detailFillPaint)

        // 3. 左上与右下点缀小岛
        workPath.reset()
        workPath.moveTo(ox - 0.84f * r, -0.54f * r)
        workPath.cubicTo(ox - 0.68f * r, -0.64f * r, ox - 0.48f * r, -0.54f * r, ox - 0.54f * r, -0.38f * r)
        workPath.cubicTo(ox - 0.60f * r, -0.26f * r, ox - 0.84f * r, -0.34f * r, ox - 0.84f * r, -0.54f * r)
        workPath.close()
        canvas.drawPath(workPath, detailFillPaint)

        workPath.reset()
        workPath.moveTo(ox + 0.54f * r, 0.30f * r)
        workPath.cubicTo(ox + 0.72f * r, 0.26f * r, ox + 0.78f * r, 0.44f * r, ox + 0.62f * r, 0.54f * r)
        workPath.cubicTo(ox + 0.48f * r, 0.60f * r, ox + 0.40f * r, 0.36f * r, ox + 0.54f * r, 0.30f * r)
        workPath.close()
        canvas.drawPath(workPath, detailFillPaint)
    }

    private fun drawMars(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.28f) else 0xFFC97254.toInt()
        val cM = if (customTint) tint else 0xFFB86043.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF2E100A.toInt(), 0.36f) else 0xFF9E4B32.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            drawSpecularDisc(canvas, r, color = 0xFFFFF2EA.toInt(), alpha = 0.20f)
        }
    }

    private fun drawSaturnBody(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val pr = r * SATURN_BODY_RATIO
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.26f) else 0xFFFDA662.toInt()
        val cM = if (customTint) tint else 0xFFF27B43.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF3E180B.toInt(), 0.42f) else 0xFFD6562E.toInt()
        drawSphereBase(canvas, pr, cL, cM, cD, lightOffsetX = -0.34f, lightOffsetY = -0.30f)

        clipCircle(canvas, pr) {
            canvas.save()
            canvas.rotate(SATURN_TILT_DEG)
            val warmStripe = if (customTint) mixColor(Color.WHITE, tint, 0.52f) else 0xFFFFCC78.toInt()
            val deepStripe = if (customTint) mixColor(tint, 0xFF3E180B.toInt(), 0.40f) else 0xFFCA4824.toInt()

            detailFillPaint.shader = null
            detailFillPaint.color = withAlpha(warmStripe, 0.38f)
            canvas.drawRect(-pr * 1.2f, -pr * 0.56f, pr * 1.2f, -pr * 0.32f, detailFillPaint)

            detailFillPaint.color = withAlpha(warmStripe, 0.56f)
            canvas.drawRect(-pr * 1.2f, -pr * 0.04f, pr * 1.2f, pr * 0.34f, detailFillPaint)

            detailFillPaint.color = withAlpha(deepStripe, 0.26f)
            canvas.drawRect(-pr * 1.2f, pr * 0.48f, pr * 1.2f, pr * 0.78f, detailFillPaint)
            canvas.restore()
        }
    }

    private fun drawUranusBody(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val pr = r * URANUS_BODY_RATIO
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.26f) else 0xFFB9F6EF.toInt()
        val cM = if (customTint) tint else 0xFF9EE7DF.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF0B3240.toInt(), 0.34f) else 0xFF80D2C9.toInt()
        drawSphereBase(canvas, pr, cL, cM, cD)
        clipCircle(canvas, pr) {
            drawSpecularDisc(canvas, pr, cxNorm = -0.30f, cyNorm = -0.28f, radNorm = 0.36f, alpha = 0.24f)
        }
    }

    private fun drawNeptune(canvas: Canvas, r: Float, tint: Int, customTint: Boolean) {
        val cL = if (customTint) mixColor(Color.WHITE, tint, 0.28f) else 0xFF6C8EEB.toInt()
        val cM = if (customTint) tint else 0xFF5B7DE0.toInt()
        val cD = if (customTint) mixColor(tint, 0xFF131D4F.toInt(), 0.38f) else 0xFF4969CF.toInt()
        drawSphereBase(canvas, r, cL, cM, cD)
        clipCircle(canvas, r) {
            drawSpecularDisc(canvas, r, alpha = 0.22f)
        }
    }

    private fun traceChubbyStarPath(outerR: Float, innerR: Float, cornerRatio: Float) {
        for (i in 0 until 10) {
            val ang = -PI * 0.5 + i * (PI / 5.0)
            val rad = if (i % 2 == 0) outerR else innerR
            starXs[i] = cos(ang).toFloat() * rad
            starYs[i] = sin(ang).toFloat() * rad
        }
        workPath.reset()
        for (i in 0 until 10) {
            val prev = (i + 9) % 10
            val next = (i + 1) % 10
            val k = if (i % 2 == 0) cornerRatio else cornerRatio * 0.88f
            val p1x = starXs[i] + (starXs[prev] - starXs[i]) * k
            val p1y = starYs[i] + (starYs[prev] - starYs[i]) * k
            val p2x = starXs[i] + (starXs[next] - starXs[i]) * k
            val p2y = starYs[i] + (starYs[next] - starYs[i]) * k
            if (i == 0) workPath.moveTo(p1x, p1y) else workPath.lineTo(p1x, p1y)
            workPath.quadTo(starXs[i], starYs[i], p2x, p2y)
        }
        workPath.close()
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        CosmicBackgroundRenderer.withAlpha(color, alpha)

    private fun mixColor(a: Int, b: Int, ratio: Float): Int =
        CosmicBackgroundRenderer.mixColor(a, b, ratio)

    companion object {
        private const val SATURN_TILT_DEG = -42f
        private const val SATURN_BODY_RATIO = 0.78f
        private const val SATURN_RING_RX = 1.36f
        private const val SATURN_RING_RY = 0.34f
        private const val SATURN_RING_STROKE = 0.22f

        private const val URANUS_TILT_DEG = -58f
        private const val URANUS_BODY_RATIO = 0.90f
        private const val URANUS_RING_RX = 1.44f
        private const val URANUS_RING_RY = 0.34f
        private const val URANUS_RING_STROKE = 0.125f
    }
}
