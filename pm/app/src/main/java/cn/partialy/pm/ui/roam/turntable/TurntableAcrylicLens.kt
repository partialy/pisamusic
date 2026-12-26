package cn.partialy.pm.ui.roam.turntable

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import cn.partialy.pm.ui.widget.PmBottomNavGlassShape
import cn.partialy.pm.ui.widget.PmGlassLightController
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * L0 透明亚克力厚边折射 AGSL 透镜（API 33+，复用 PmBottomNavGlassShape SDF）：
 * - 12dp 实时背景模糊 + 24dp 折射倒角 + 内缩 5dp 双倒角导光亮线；
 * - 盘井圆区域自动透明挖孔，避免无意义折射采样；
 * - 绑定 PmGlassLightController 重力光源驱动高光方向。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object TurntableAcrylicLens {
    private const val BLUR_DP = 12f
    private const val BEVEL_DP = 24f

    fun create(
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        holeCx: Float,
        holeCy: Float,
        holeRadius: Float,
        density: Float,
        lightDirX: Float,
        lightDirY: Float,
    ): RenderEffect {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val halfW = safeW * 0.5f
        val halfH = safeH * 0.5f
        val radius = cornerRadiusPx.coerceIn(1f, minOf(halfW, halfH))
        val len = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
        val lx = if (len > 1e-4f) lightDirX / len else PmGlassLightController.DEFAULT_X
        val ly = if (len > 1e-4f) lightDirY / len else PmGlassLightController.DEFAULT_Y

        val shader = RuntimeShader(SOURCE)
        shader.setFloatUniform("viewSize", safeW, safeH)
        shader.setFloatUniform("halfSize", halfW - 1f, halfH - 1f)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("bevel", (BEVEL_DP * density).coerceAtMost(radius))
        shader.setFloatUniform("density", density.coerceAtLeast(0.5f))
        shader.setFloatUniform("holeCenter", holeCx, holeCy)
        shader.setFloatUniform("holeRadius", holeRadius.coerceAtLeast(0f))
        shader.setFloatUniform("lightDir", lx, ly)

        val blurPx = (BLUR_DP * density).coerceAtLeast(1f)
        return RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(shader, "backdrop"),
            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP),
        )
    }

    private const val SOURCE = """
        uniform shader backdrop;
        uniform float2 viewSize;
        uniform float2 halfSize;
        uniform float radius;
        uniform float bevel;
        uniform float density;
        uniform float2 holeCenter;
        uniform float holeRadius;
        uniform float2 lightDir;

        ${PmBottomNavGlassShape.SHADER}

        half4 main(float2 coord) {
            float2 center = viewSize * 0.5;
            float2 p = coord - center;
            float d = sdRoundedBox(p, halfSize, radius);
            float cov = edgeCoverage(d);
            if (cov <= 0.0) return half4(0.0);

            float holeDist = length(coord - holeCenter) - holeRadius;
            if (holeRadius > 1.0 && holeDist < -1.0) {
                return half4(0.0);
            }

            float eps = 1.0;
            float gx = sdRoundedBox(p + float2(eps, 0.0), halfSize, radius) - sdRoundedBox(p - float2(eps, 0.0), halfSize, radius);
            float gy = sdRoundedBox(p + float2(0.0, eps), halfSize, radius) - sdRoundedBox(p - float2(0.0, eps), halfSize, radius);
            float2 n = normalize(float2(gx, gy) + float2(1e-4, 0.0));

            float rimBand = pow(clamp(1.0 + d / max(bevel, 1.0), 0.0, 1.0), 2.1);
            float refractAmt = rimBand * 11.0 * density;
            float2 lo = float2(0.5);
            float2 hi = max(viewSize - float2(0.5), lo);
            half4 base = backdrop.eval(clamp(coord - n * refractAmt, lo, hi));

            // 轻微亚克力色散与冷白导光 tint
            float disp = rimBand * 1.4 * density;
            half r = backdrop.eval(clamp(coord - n * (refractAmt + disp), lo, hi)).r;
            half b = backdrop.eval(clamp(coord - n * (refractAmt - disp), lo, hi)).b;
            half3 col = half3(r, base.g, b);
            col = mix(col, half3(0.86, 0.93, 1.0), 0.14);

            // 双倒角导光亮线（外边缘 + 内缩 5dp）
            float outerHi = glassEdgeHighlight(d, n, lightDir, density, bevel);
            float innerD = d + 5.0 * density;
            float innerHair = clamp(1.0 - abs(innerD) / max(1.1 * density, 1.2), 0.0, 1.0);
            float facing = clamp(dot(n, -lightDir), 0.0, 1.0);
            col += half3(1.0) * (outerHi * 0.95 + innerHair * (0.12 + 0.18 * facing));

            float holeMask = holeRadius > 1.0 ? clamp((holeDist + 1.0) / 2.0, 0.0, 1.0) : 1.0;
            return half4(col * cov * holeMask, cov * holeMask * 0.86);
        }
    """
}

/**
 * 透明亚克力皮肤专用 L0 实时透底视图（API 33+ AGSL / API 31–32 实时模糊 / API ≤ 30 静态半透明降级）。
 */
internal class TurntableAcrylicBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var cornerRadiusPx = 22f * density
    private var holeCx = 0f
    private var holeCy = 0f
    private var holeRadius = 0f
    private var lightDirX = PmGlassLightController.DEFAULT_X
    private var lightDirY = PmGlassLightController.DEFAULT_Y

    private var backdropSource: View? = null
    private var excludeBranch: View? = null
    private var renderNode: RenderNode? = null
    private var effectDirty = true
    private var recording = false
    private var agslSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var lastW = 0
    private var lastH = 0

    private val selfLoc = IntArray(2)
    private val sourceLoc = IntArray(2)

    private val fallbackPath = Path()
    private val fallbackRect = RectF()
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSource === source && this.excludeBranch === excludeBranch) return
        backdropSource = source
        this.excludeBranch = excludeBranch
        effectDirty = true
        invalidate()
    }

    fun configureGeometry(cornerRadiusPx: Float, holeCx: Float, holeCy: Float, holeRadius: Float) {
        if (abs(this.cornerRadiusPx - cornerRadiusPx) < 0.5f &&
            abs(this.holeCx - holeCx) < 0.5f &&
            abs(this.holeCy - holeCy) < 0.5f &&
            abs(this.holeRadius - holeRadius) < 0.5f
        ) return
        this.cornerRadiusPx = cornerRadiusPx
        this.holeCx = holeCx
        this.holeCy = holeCy
        this.holeRadius = holeRadius
        effectDirty = true
        invalidate()
    }

    fun updateLightDirection(dx: Float, dy: Float) {
        if (abs(lightDirX - dx) < 0.008f && abs(lightDirY - dy) < 0.008f) return
        lightDirX = dx
        lightDirY = dy
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslSupported) {
            effectDirty = true
            if (visibility == VISIBLE) invalidate()
        }
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE) return
        effectDirty = true
        invalidate()
    }

    fun release() {
        backdropSource = null
        excludeBranch = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            renderNode?.discardDisplayList()
        }
        renderNode = null
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val source = backdropSource
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            canvas.isHardwareAccelerated &&
            source != null &&
            source.isLaidOut &&
            !recording
        ) {
            val node = renderNode ?: RenderNode("TurntableAcrylicL0").also { renderNode = it }
            if (lastW != width || lastH != height || effectDirty) {
                node.setPosition(0, 0, width, height)
                val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslSupported) {
                    try {
                        TurntableAcrylicLens.create(
                            width = width.toFloat(),
                            height = height.toFloat(),
                            cornerRadiusPx = cornerRadiusPx,
                            holeCx = holeCx,
                            holeCy = holeCy,
                            holeRadius = holeRadius,
                            density = density,
                            lightDirX = lightDirX,
                            lightDirY = lightDirY,
                        )
                    } catch (_: Throwable) {
                        agslSupported = false
                        RenderEffect.createBlurEffect(12f * density, 12f * density, Shader.TileMode.CLAMP)
                    }
                } else {
                    RenderEffect.createBlurEffect(12f * density, 12f * density, Shader.TileMode.CLAMP)
                }
                node.setRenderEffect(effect)
                lastW = width
                lastH = height
                effectDirty = false
            }

            source.getLocationInWindow(sourceLoc)
            getLocationInWindow(selfLoc)
            val dx = (sourceLoc[0] - selfLoc[0]).toFloat()
            val dy = (sourceLoc[1] - selfLoc[1]).toFloat()

            recording = true
            val rec = node.beginRecording(width, height)
            try {
                rec.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                rec.translate(dx, dy)
                drawSourceExcludingBranch(rec, source, excludeBranch)
            } finally {
                node.endRecording()
                recording = false
            }

            val useFullShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslSupported
            if (useFullShader) {
                canvas.drawRenderNode(node)
            } else {
                // API 31-32：保留 12dp 实时模糊 + Canvas 双倒角描边
                fallbackRect.set(0f, 0f, width.toFloat(), height.toFloat())
                fallbackPath.rewind()
                fallbackPath.addRoundRect(fallbackRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
                val save = canvas.save()
                canvas.clipPath(fallbackPath)
                canvas.drawRenderNode(node)
                drawGlassOverlayTint(canvas)
                canvas.restoreToCount(save)
                drawDoubleBevelStroke(canvas)
            }
            return
        }

        // API ≤ 30：半透明玻璃底色 + 斜向微光 + 双倒角描边
        fallbackRect.set(0f, 0f, width.toFloat(), height.toFloat())
        fallbackPath.rewind()
        fallbackPath.addRoundRect(fallbackRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(fallbackPath)
        drawGlassOverlayTint(canvas)
        canvas.restoreToCount(save)
        drawDoubleBevelStroke(canvas)
    }

    private fun drawGlassOverlayTint(canvas: Canvas) {
        fallbackPaint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(
                Color.argb(66, 255, 255, 255),
                Color.argb(28, 210, 232, 255),
                Color.argb(46, 120, 155, 215),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fallbackPaint)
        fallbackPaint.shader = null
    }

    private fun drawDoubleBevelStroke(canvas: Canvas) {
        rimPaint.color = Color.argb(120, 255, 255, 255)
        canvas.drawRoundRect(
            0.6f * density, 0.6f * density,
            width - 0.6f * density, height - 0.6f * density,
            cornerRadiusPx, cornerRadiusPx, rimPaint,
        )
        val inset = 5f * density
        rimPaint.color = Color.argb(54, 255, 255, 255)
        canvas.drawRoundRect(
            inset, inset,
            width - inset, height - inset,
            (cornerRadiusPx - 4f * density).coerceAtLeast(1f),
            (cornerRadiusPx - 4f * density).coerceAtLeast(1f),
            rimPaint,
        )
    }

    private fun drawSourceExcludingBranch(canvas: Canvas, source: View, exclude: View?) {
        if (source === exclude) return
        if (source !is ViewGroup) {
            source.draw(canvas)
            return
        }
        source.background?.let { bg ->
            bg.setBounds(0, 0, source.width, source.height)
            bg.draw(canvas)
        }
        val sx = source.scrollX.toFloat()
        val sy = source.scrollY.toFloat()
        for (i in 0 until source.childCount) {
            val child = source.getChildAt(i)
            if (child === exclude || child.visibility != VISIBLE || child.alpha <= 0.01f) continue
            val save = canvas.save()
            canvas.translate(child.left - sx, child.top - sy)
            if (!child.matrix.isIdentity) canvas.concat(child.matrix)
            if (child is ViewGroup && containsView(child, exclude)) {
                drawSourceExcludingBranch(canvas, child, exclude)
            } else {
                child.draw(canvas)
            }
            canvas.restoreToCount(save)
        }
    }

    private fun containsView(group: ViewGroup, target: View?): Boolean {
        if (target == null) return false
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child === target) return true
            if (child is ViewGroup && containsView(child, target)) return true
        }
        return false
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }
}
