package cn.partialy.pm.ui.widget.anchoredmenu

import android.content.Context
import android.content.res.Configuration
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import kotlin.math.roundToInt

/**
 * 锚点弹层的透明阴影画布与变换容器。
 * - 外层预留透明边距（左右 24dp、上 10dp、下 30dp），避免双层阴影被裁切；
 * - 外层只负责 scale / translationY，内层 panelContainer 单独负责 alpha，防止整层 alpha 吃掉阴影；
 * - 阴影通过 clipOutPath 绘制在圆角面板外侧，强度由 shadowStrength（q^1.35）驱动。
 */
internal class AnchoredPopupShadowLayout(
    context: Context,
    panelPaddingDp: Int = 8,
    cornerRadiusDp: Float = 12f,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    val padHorizontalPx: Int = (24f * density).roundToInt()
    val padTopPx: Int = (10f * density).roundToInt()
    val padBottomPx: Int = (30f * density).roundToInt()
    private val cornerRadiusPx: Float = cornerRadiusDp * density
    private val isNightMode: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    // 浅色：近影 4/1/.06、远影 18/7/.11；深色：近影 5/2/.28、远影 20/8/.36
    private val nearBlurPx = (if (isNightMode) 5f else 4f) * density
    private val nearOffsetYPx = (if (isNightMode) 2f else 1f) * density
    private val nearMaxAlpha = if (isNightMode) 0.28f else 0.06f

    private val farBlurPx = (if (isNightMode) 20f else 18f) * density
    private val farOffsetYPx = (if (isNightMode) 8f else 7f) * density
    private val farMaxAlpha = if (isNightMode) 0.36f else 0.11f

    private val nearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
        maskFilter = BlurMaskFilter(nearBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }
    private val farPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
        maskFilter = BlurMaskFilter(farBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }

    private val panelRect = RectF()
    private val nearRect = RectF()
    private val farRect = RectF()
    private val panelPath = Path()

    private var pivotXFrac: Float = 0.90f
    private var pivotYFrac: Float = 0.04f

    var shadowStrength: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    val panelContainer: FrameLayout
    val scrollView: NestedScrollView
    val itemsContainer: LinearLayout

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        setPadding(padHorizontalPx, padTopPx, padHorizontalPx, padBottomPx)

        val panelPadPx = (panelPaddingDp * density).roundToInt()
        val surfaceColor = ContextCompat.getColor(context, R.color.pm_anchored_menu_surface)
        val strokeColor = ContextCompat.getColor(context, R.color.pm_anchored_menu_stroke)

        panelContainer = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(surfaceColor)
                setStroke((0.5f * density).roundToInt().coerceAtLeast(1), strokeColor)
            }
            // 点击面板空白处不穿透、不关闭弹层
            isClickable = true
            isFocusable = false
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
        }

        itemsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(panelPadPx, panelPadPx, panelPadPx, panelPadPx)
            clipToPadding = false
        }

        scrollView = NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            isFillViewport = true
            addView(
                itemsContainer,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        }

        panelContainer.addView(
            scrollView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
        addView(
            panelContainer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
    }

    fun setTransformPivotFractions(xFrac: Float, yFrac: Float) {
        pivotXFrac = xFrac
        pivotYFrac = yFrac
        updateTransformPivot()
    }

    fun updateTransformPivot() {
        val pw = panelContainer.width.toFloat()
        val ph = panelContainer.height.toFloat()
        if (pw > 0f && ph > 0f) {
            pivotX = padHorizontalPx + pw * pivotXFrac
            pivotY = padTopPx + ph * pivotYFrac
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateTransformPivot()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateTransformPivot()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val strength = shadowStrength
        if (strength <= 0.001f) return
        val pw = panelContainer.width.toFloat()
        val ph = panelContainer.height.toFloat()
        if (pw <= 0f || ph <= 0f) return

        val l = panelContainer.left.toFloat()
        val t = panelContainer.top.toFloat()
        val r = l + pw
        val b = t + ph

        panelRect.set(l, t, r, b)
        panelPath.reset()
        panelPath.addRoundRect(panelRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

        farRect.set(l, t + farOffsetYPx, r, b + farOffsetYPx)
        nearRect.set(l, t + nearOffsetYPx, r, b + nearOffsetYPx)

        farPaint.alpha = (farMaxAlpha * strength * 255f).roundToInt().coerceIn(0, 255)
        nearPaint.alpha = (nearMaxAlpha * strength * 255f).roundToInt().coerceIn(0, 255)

        val saveCount = canvas.save()
        canvas.clipOutPath(panelPath)
        canvas.drawRoundRect(farRect, cornerRadiusPx, cornerRadiusPx, farPaint)
        canvas.drawRoundRect(nearRect, cornerRadiusPx, cornerRadiusPx, nearPaint)
        canvas.restoreToCount(saveCount)
    }
}
