package cn.partialy.pm.ui.widget.coverflow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import cn.partialy.pm.ui.player.CompactDiscRenderer
import kotlin.math.roundToInt

/**
 * 通用 Cover Flow 单张卡片复用槽位视图：
 * - 上层为卡片本体（普通 ImageView 或复用 CompactDiscRenderer 的 0° 正向 CD 盘面），
 *   叠加侧翼立体暗角与随形态变化的柔光描边；
 * - 下层为可选的 7dp 间隔悬浮镜像倒影。
 */
internal class PmCoverFlowCardView(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val reflectionGapPx = (PmCoverFlowMath.REFLECTION_GAP_DP * density).roundToInt()

    private val contentColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }

    private val cardContainer = FrameLayout(context).apply {
        setBackgroundColor(0xFF141822.toInt())
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                if (isCircular) {
                    outline.setOval(0, 0, view.width, view.height)
                } else {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
        }
    }

    private val imageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }

    private val cdSurfaceView = CdDiscSurfaceView(context, density).apply {
        visibility = GONE
    }

    private val shadeView = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x14080A10, 0x6B080A10),
        )
        alpha = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val rimView = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val reflectionView = PmCoverFlowReflectionView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private var cornerRadiusPx = PmCoverFlowConfig.DEFAULT_CORNER_RADIUS_DP * density
    private var isCircular = false
    private var isCd = false
    private var reflectionEnabled = true
    private var lastCardW = -1
    private var lastCardH = -1
    private var lastReflectionH = -1

    init {
        clipChildren = false
        clipToPadding = false

        val fill = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        cardContainer.addView(imageView, fill)
        cardContainer.addView(cdSurfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        cardContainer.addView(shadeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        cardContainer.addView(rimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        contentColumn.addView(cardContainer, LinearLayout.LayoutParams(0, 0))
        contentColumn.addView(
            reflectionView,
            LinearLayout.LayoutParams(0, 0).apply {
                topMargin = reflectionGapPx
            },
        )
        addView(contentColumn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        updateRimDrawable()
    }

    fun configureGeometry(
        cardW: Int,
        cardH: Int,
        reflectionH: Int,
        cornerRadiusPx: Float,
        circular: Boolean,
        cdMode: Boolean,
        showReflection: Boolean,
    ) {
        val shapeChanged = this.cornerRadiusPx != cornerRadiusPx || this.isCircular != circular
        val cdChanged = this.isCd != cdMode
        val reflectionChanged = this.reflectionEnabled != showReflection
        val sizeChanged = cardW != lastCardW || cardH != lastCardH || reflectionH != lastReflectionH

        this.cornerRadiusPx = cornerRadiusPx
        this.isCircular = circular
        this.isCd = cdMode
        this.reflectionEnabled = showReflection

        if (sizeChanged || reflectionChanged) {
            lastCardW = cardW
            lastCardH = cardH
            lastReflectionH = reflectionH

            (cardContainer.layoutParams as LinearLayout.LayoutParams).apply {
                width = cardW
                height = cardH
            }
            (reflectionView.layoutParams as LinearLayout.LayoutParams).apply {
                width = cardW
                height = if (showReflection) reflectionH else 0
                topMargin = if (showReflection) reflectionGapPx else 0
            }
            reflectionView.visibility = if (showReflection) VISIBLE else GONE
            cardContainer.requestLayout()
            reflectionView.requestLayout()
        }

        if (shapeChanged || cdChanged) {
            cardContainer.setBackgroundColor(if (cdMode) Color.TRANSPARENT else 0xFF141822.toInt())
            imageView.visibility = if (cdMode) GONE else VISIBLE
            cdSurfaceView.visibility = if (cdMode) VISIBLE else GONE
            cardContainer.invalidateOutline()
            updateRimDrawable()
            reflectionView.setShape(cornerRadiusPx, circular)
        }
    }

    fun bindArtwork(bitmap: Bitmap?, cdTint: Int?, contentDesc: String?) {
        contentDescription = contentDesc
        imageView.setImageBitmap(bitmap)
        cdSurfaceView.bind(bitmap, cdTint)
        if (reflectionEnabled) {
            reflectionView.setSourceBitmap(bitmap, isCd = isCd, cdTint = cdTint)
        } else {
            reflectionView.clear()
        }
    }

    fun applyShadeAndElevation(shadeAlpha: Float, zFactor: Float) {
        shadeView.alpha = shadeAlpha
        cardContainer.elevation = (2f + 12f * zFactor) * density
        // 同步 cardContainer 高度差，保证 3D 透视下侧翼严格落在主卡后方
        translationZ = zFactor * 24f * density
    }

    fun clearArtwork() {
        imageView.setImageDrawable(null)
        cdSurfaceView.clear()
        reflectionView.clear()
        contentDescription = null
    }

    private fun updateRimDrawable() {
        if (isCd) {
            rimView.background = null
            return
        }
        val strokePx = (1f * density).roundToInt().coerceAtLeast(1)
        rimView.background = GradientDrawable().apply {
            shape = if (isCircular) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircular) {
                cornerRadius = cornerRadiusPx
            }
            setColor(Color.TRANSPARENT)
            setStroke(strokePx, 0x38FFFFFF)
        }
    }

    private class CdDiscSurfaceView(
        context: Context,
        density: Float,
    ) : View(context) {
        private val renderer = CompactDiscRenderer(density).apply {
            setStyle(CompactDiscRenderer.DiscStyle.COMPACT_DISC)
        }

        fun bind(bitmap: Bitmap?, tint: Int?) {
            renderer.setArtwork(bitmap)
            renderer.setSurfaceTint(tint)
            invalidate()
        }

        fun clear() {
            renderer.setArtwork(null)
            renderer.setSurfaceTint(null)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            renderer.setSize(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // 卡片内 CD 始终 0° 正向排布，不旋转也不倾斜
            renderer.draw(canvas, 0f)
        }
    }
}
