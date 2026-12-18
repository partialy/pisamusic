package cn.partialy.pm.ui.guide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 原生 Canvas + Path(EVEN_ODD) 全屏镂空遮罩：
 * - 真实页面保持渲染，不截屏；
 * - 多目标高亮先执行 `Path.Op.UNION` 合并，避免重叠区域反向填充；
 * - 可选绘制柔和描边突出聚焦边界，`onDraw` 全程零对象分配。
 */
internal class FeatureGuideMaskView(context: Context) : View(context) {

    data class ResolvedTarget(
        val bounds: GuideBounds,
        val shape: GuideShape,
        @param:ColorInt val strokeColor: Int,
        val strokeWidthPx: Float,
    )

    private val density = resources.displayMetrics.density
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fullMaskPath = Path()
    private val unionHighlightPath = Path()
    private val tempTargetPath = Path()
    private val tempRectF = RectF()
    private val resolvedTargets = mutableListOf<ResolvedTarget>()

    private var customScrimAlpha: Float? = null

    init {
        refreshThemeColors()
    }

    fun setScrimAlpha(alpha: Float?) {
        customScrimAlpha = alpha?.coerceIn(0f, 1f)
        refreshThemeColors()
        invalidate()
    }

    fun refreshThemeColors() {
        val baseScrim = ContextCompat.getColor(context, R.color.pm_feature_guide_scrim)
        val alphaOverride = customScrimAlpha
        maskPaint.color = if (alphaOverride != null) {
            ColorUtils.setAlphaComponent(baseScrim, (alphaOverride * 255f).roundToInt().coerceIn(0, 255))
        } else {
            baseScrim
        }
    }

    fun updateTargets(targets: List<ResolvedTarget>) {
        resolvedTargets.clear()
        resolvedTargets.addAll(targets)
        rebuildPaths()
        invalidate()
    }

    fun containsPointInTargets(x: Float, y: Float): Boolean {
        for (i in 0 until resolvedTargets.size) {
            val target = resolvedTargets[i]
            val b = target.bounds
            if (!b.contains(x, y)) continue
            if (target.shape is GuideShape.Circle) {
                val radius = max(b.width, b.height) * 0.5f
                val dx = x - b.centerX
                val dy = y - b.centerY
                if (dx * dx + dy * dy <= radius * radius) return true
            } else {
                return true
            }
        }
        return false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPaths()
    }

    private fun rebuildPaths() {
        fullMaskPath.rewind()
        unionHighlightPath.rewind()
        if (width <= 0 || height <= 0) return

        for (i in 0 until resolvedTargets.size) {
            val target = resolvedTargets[i]
            val b = target.bounds
            if (b.width <= 0f || b.height <= 0f) continue

            tempTargetPath.rewind()
            when (val shape = target.shape) {
                GuideShape.Circle -> {
                    val radius = max(b.width, b.height) * 0.5f
                    tempTargetPath.addCircle(b.centerX, b.centerY, radius, Path.Direction.CW)
                }
                GuideShape.Rect -> {
                    tempTargetPath.addRect(b.left, b.top, b.right, b.bottom, Path.Direction.CW)
                }
                is GuideShape.RoundedRect -> {
                    val r = (shape.radiusDp * density).coerceAtLeast(0f)
                    tempRectF.set(b.left, b.top, b.right, b.bottom)
                    tempTargetPath.addRoundRect(tempRectF, r, r, Path.Direction.CW)
                }
                GuideShape.Pill -> {
                    val r = minOf(b.width, b.height) * 0.5f
                    tempRectF.set(b.left, b.top, b.right, b.bottom)
                    tempTargetPath.addRoundRect(tempRectF, r, r, Path.Direction.CW)
                }
            }

            if (unionHighlightPath.isEmpty) {
                unionHighlightPath.set(tempTargetPath)
            } else {
                unionHighlightPath.op(tempTargetPath, Path.Op.UNION)
            }
        }

        fullMaskPath.fillType = Path.FillType.EVEN_ODD
        fullMaskPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        if (!unionHighlightPath.isEmpty) {
            fullMaskPath.addPath(unionHighlightPath)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        canvas.drawPath(fullMaskPath, maskPaint)
        if (!unionHighlightPath.isEmpty && resolvedTargets.isNotEmpty()) {
            val primary = resolvedTargets[0]
            if (primary.strokeWidthPx > 0f) {
                strokePaint.color = primary.strokeColor
                strokePaint.strokeWidth = primary.strokeWidthPx
                canvas.drawPath(unionHighlightPath, strokePaint)
            }
        }
    }
}
