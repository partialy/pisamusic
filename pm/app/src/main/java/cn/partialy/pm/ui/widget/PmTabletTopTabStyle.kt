package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 平板横屏居中导航与左侧分段器共用的胶囊外观。 */
internal object PmTabletTopTabStyle {
    const val PILL_HEIGHT_DP = 42f
    const val INDICATOR_INSET_DP = 4f
    const val OVERFLOW_HORIZONTAL_DP = 12f
    const val OVERFLOW_VERTICAL_DP = 7f
    const val ITEM_GAP_DP = 2f

    private val capsuleOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    fun createPill(context: Context) = FrameLayout(context).apply {
        outlineProvider = capsuleOutline
        clipToOutline = true
        clipChildren = false
        clipToPadding = false
    }

    fun createGlass(context: Context) = PmFeatheredGlassView(context).apply {
        useBottomNavLiquidMaterial = true
        featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        edgeFeatherEnabled = false
        glassProgress = 1f
    }

    fun applyGlassSurface(
        glass: PmFeatheredGlassView,
        droplet: PmBottomNavLiquidDroplet,
        liquid: Boolean,
        frosted: Boolean,
        liveBackdrop: Boolean,
    ) {
        val context = glass.context
        val backdropTint = ContextCompat.getColor(context, R.color.tablet_top_tab_backdrop_tint)
        glass.backdropSampleTint = backdropTint
        droplet.backdropSampleTint = backdropTint
        glass.liquidGlassEnabled = liquid
        glass.frostedLensEnabled = frosted
        glass.frostedGlassEnabled = liveBackdrop
        glass.setSurfaceColors(
            ContextCompat.getColor(context, R.color.floating_nav_glass_surface),
            ContextCompat.getColor(context, R.color.floating_nav_solid_surface),
        )
        glass.glassProgress = 1f
    }

    fun createLabel(context: Context, title: String) = TextView(context).apply {
        val horizontalPadding = (12f * resources.displayMetrics.density).roundToInt()
        text = title
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        setPadding(horizontalPadding, 0, horizontalPadding, 0)
        // 预留选中态字重所需宽度，避免切换时槽位移动。
        val measurePaint = TextPaint(paint).apply { typeface = Typeface.DEFAULT_BOLD }
        val boldWidth = measurePaint.measureText(title)
        measurePaint.typeface = Typeface.DEFAULT
        val normalWidth = measurePaint.measureText(title)
        minWidth = ceil(maxOf(boldWidth, normalWidth)).toInt() + horizontalPadding * 2
    }

    class Shadow(private val density: Float) {
        private val bounds = RectF()
        private val clip = Path()
        private val ambient = Paint(Paint.ANTI_ALIAS_FLAG)
        private val contact = Paint(Paint.ANTI_ALIAS_FLAG)

        fun updateTheme(night: Boolean) {
            PmCapsuleOuterShadow.configurePaints(ambient, contact, density, night)
        }

        fun draw(canvas: Canvas, card: View, liquid: Boolean) {
            if (PmFeatheredGlassView.isAnyRecordingBackdrop ||
                card.visibility != View.VISIBLE || card.width <= 0 || card.height <= 0
            ) return

            val inset = if (liquid) PmBottomNavGlassShape.CONTOUR_INSET_PX else 0f
            val centerX = card.left + card.translationX + card.width * 0.5f
            val centerY = card.top + card.translationY + card.height * 0.5f
            val halfWidth = (card.width * 0.5f - inset) * card.scaleX
            val halfHeight = (card.height * 0.5f - inset) * card.scaleY
            bounds.set(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight)
            val radius = minOf(halfWidth, halfHeight)
            if (radius <= 0f) return

            clip.rewind()
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipOutPath(clip)
            canvas.drawRoundRect(bounds, radius, radius, ambient)
            canvas.drawRoundRect(bounds, radius, radius, contact)
            canvas.restoreToCount(save)
        }
    }
}
