package cn.partialy.pm.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import androidx.cardview.widget.CardView
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 迷你播放器胶囊根卡片：
 * - 旁路采集触摸落点用于驱动气泡水涟漪，并监听可见性聚合状态以便局部隐藏时停帧；
 * - 支持 [horizontalRevealWidthPx] 零重排水平对联式伸缩裁切：收起态自动裁为左侧正圆封面岛，
 *   右侧未展开区域的触摸直接透传给下层页面，不拦截滑动与点击；
 * - 通过父容器（或单子层无留白预览框的祖父容器）overlay 绘制与底部悬浮岛完全一致的外镂空
 *   双层柔光阴影（[PmCapsuleOuterShadow]）：热路径零对象分配、局部脏区重绘、零每帧重建 ShadowLayer，
 *   并在磨砂背景采样期间自动避让以免阴影污染玻璃内部。
 */
class MiniPlayerCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : CardView(context, attrs, defStyleAttr) {

    var onTouchDownListener: ((x: Float, y: Float) -> Unit)? = null
    var onVisibilityAggregatedListener: ((isVisible: Boolean) -> Unit)? = null

    private var morphHidesAnchor = false
    private var requestedVisibility = VISIBLE

    /** 形变期间暂存宿主的可见性请求，直到覆盖层交还真实迷你条。 */
    internal fun setMorphAnchorHidden(hidden: Boolean) {
        if (morphHidesAnchor == hidden) return
        if (hidden) requestedVisibility = visibility
        morphHidesAnchor = hidden
        setVisibility(requestedVisibility)
    }

    override fun setVisibility(visibility: Int) {
        if (morphHidesAnchor) {
            requestedVisibility = visibility
            super.setVisibility(if (visibility == VISIBLE) INVISIBLE else visibility)
        } else {
            super.setVisibility(visibility)
        }
    }

    /** 液态玻璃模式时与底部悬浮岛保持相同的内缩轮廓，避免阴影与边缘抗锯齿缝隙。 */
    var useLiquidShadowInset: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            shadowStateDirty = true
            outerShadowDrawable.invalidateSelf()
        }

    private val density = resources.displayMetrics.density
    private val shadowPadH = ceil(16f * density).toInt()
    private val shadowPadTop = ceil(14f * density).toInt()
    private val shadowPadBottom = ceil(18f * density).toInt()

    private val revealClipRect = RectF()
    private val revealClipPath = Path()
    private val defaultOutlineProvider: ViewOutlineProvider? = outlineProvider

    private val shadowRect = RectF()
    private val shadowClipPath = Path()
    private val localLayerRect = RectF()
    private val newBoundsRect = Rect()
    private val lastBoundsRect = Rect()
    private val dirtyBoundsRect = Rect()

    private val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private var overlayParent: ViewGroup? = null
    private var overlayDirectParent: ViewGroup? = null
    private var preDrawAttached: Boolean = false
    private var shadowStateDirty: Boolean = true
    private var lastShadowNight: Boolean = isNightTheme()

    // 原始字段快照（零对象分配）
    private var hasShadowSnapshot: Boolean = false
    private var lastRenderedVisible: Boolean = false
    private var lastLeft: Int = 0
    private var lastTop: Int = 0
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0
    private var lastVisW: Float = 0f
    private var lastTx: Float = 0f
    private var lastTy: Float = 0f
    private var lastSx: Float = 1f
    private var lastSy: Float = 1f
    private var lastPx: Float = 0f
    private var lastPy: Float = 0f
    private var lastAlpha: Float = 1f
    private var lastVisibility: Int = GONE
    private var lastShown: Boolean = false
    private var lastLiquidInset: Boolean = false
    private var lastOffsetX: Float = 0f
    private var lastOffsetY: Float = 0f
    private var lastParentW: Int = 0
    private var lastParentH: Int = 0

    private val outerShadowDrawable = object : Drawable() {
        override fun draw(canvas: Canvas) {
            if (PmFeatheredGlassView.isAnyRecordingBackdrop) return
            val viewAlpha = this@MiniPlayerCardView.alpha
            if (!isAttachedToWindow || visibility != VISIBLE || !isShown || viewAlpha <= 0.01f) return
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return

            val visW = if (horizontalRevealWidthPx > 0f) {
                horizontalRevealWidthPx.coerceIn(1f, w.toFloat())
            } else {
                w.toFloat()
            }
            val inset = if (useLiquidShadowInset) PmBottomNavGlassShape.CONTOUR_INSET_PX else 0f
            val right = (visW - inset).coerceAtLeast(inset + 1f)
            val bottom = (h - inset).coerceAtLeast(inset + 1f)
            shadowRect.set(inset, inset, right, bottom)
            val radius = minOf(shadowRect.width(), shadowRect.height()) * 0.5f
            if (radius <= 0f) return

            val night = isNightTheme()
            if (night != lastShadowNight) {
                lastShadowNight = night
                PmCapsuleOuterShadow.configurePaints(
                    ambientPaint = ambientShadowPaint,
                    contactPaint = contactShadowPaint,
                    density = density,
                    isNight = night,
                    alphaScale = 1f,
                )
            }

            shadowClipPath.rewind()
            shadowClipPath.addRoundRect(shadowRect, radius, radius, Path.Direction.CW)

            val offsetX = lastOffsetX
            val offsetY = lastOffsetY
            val save = canvas.save()
            canvas.translate(offsetX + left + translationX, offsetY + top + translationY)
            if (scaleX != 1f || scaleY != 1f) {
                canvas.scale(scaleX, scaleY, pivotX, pivotY)
            }
            if (viewAlpha < 0.995f) {
                localLayerRect.set(
                    -shadowPadH.toFloat(),
                    -shadowPadTop.toFloat(),
                    visW + shadowPadH,
                    h + shadowPadBottom.toFloat(),
                )
                val layerAlpha = (viewAlpha * 255f).roundToInt().coerceIn(0, 255)
                val layerSave = canvas.saveLayerAlpha(localLayerRect, layerAlpha)
                canvas.clipOutPath(shadowClipPath)
                canvas.drawRoundRect(shadowRect, radius, radius, ambientShadowPaint)
                canvas.drawRoundRect(shadowRect, radius, radius, contactShadowPaint)
                canvas.restoreToCount(layerSave)
            } else {
                canvas.clipOutPath(shadowClipPath)
                canvas.drawRoundRect(shadowRect, radius, radius, ambientShadowPaint)
                canvas.drawRoundRect(shadowRect, radius, radius, contactShadowPaint)
            }
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) = Unit

        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        syncOuterShadowState()
        true
    }

    private val revealOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return
            val rw = horizontalRevealWidthPx
            val right = if (rw > 0f) rw.roundToInt().coerceIn(1, w) else w
            val radius = minOf(right.toFloat(), h.toFloat()) * 0.5f
            outline.setRoundRect(0, 0, right, h, radius)
        }
    }

    /**
     * 水平对联式裁切宽度（像素）。
     * <= 0f 表示关闭裁切，按正常全宽渲染；> 0f 表示从左边缘向右仅显示 [0, horizontalRevealWidthPx] 胶囊区域。
     */
    var horizontalRevealWidthPx: Float = -1f
        set(value) {
            if (field == value) return
            val wasActive = field > 0f
            val isActive = value > 0f
            field = value
            if (isActive != wasActive) {
                outlineProvider = if (isActive) revealOutlineProvider else defaultOutlineProvider
                clipToOutline = true
            }
            if (isActive) {
                invalidateOutline()
            }
            shadowStateDirty = true
            invalidate()
        }

    init {
        PmCapsuleOuterShadow.configurePaints(
            ambientPaint = ambientShadowPaint,
            contactPaint = contactShadowPaint,
            density = density,
            isNight = lastShadowNight,
            alphaScale = 1f,
        )
    }

    /** 当前实际可见右边界（像素），用于触摸命中与侧栏手势判定。 */
    fun visibleWidthPx(): Int {
        val w = width
        if (w <= 0) return 0
        val rw = horizontalRevealWidthPx
        return if (rw > 0f) rw.roundToInt().coerceIn(1, w) else w
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachOuterShadowOverlay()
    }

    override fun onDetachedFromWindow() {
        detachOuterShadowOverlay()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastShadowNight = isNightTheme()
        PmCapsuleOuterShadow.configurePaints(
            ambientPaint = ambientShadowPaint,
            contactPaint = contactShadowPaint,
            density = density,
            isNight = lastShadowNight,
            alphaScale = 1f,
        )
        shadowStateDirty = true
        outerShadowDrawable.invalidateSelf()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val rw = horizontalRevealWidthPx
        if (rw > 0f && ev.actionMasked == MotionEvent.ACTION_DOWN && ev.x > rw) {
            return false
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            onTouchDownListener?.invoke(ev.x, ev.y)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val rw = horizontalRevealWidthPx
        if (rw > 0f && width > 0 && height > 0 && rw < width - 0.5f) {
            val right = rw.coerceIn(1f, width.toFloat())
            val radius = minOf(right, height.toFloat()) * 0.5f
            revealClipRect.set(0f, 0f, right, height.toFloat())
            revealClipPath.rewind()
            revealClipPath.addRoundRect(revealClipRect, radius, radius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(revealClipPath)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)
        } else {
            super.dispatchDraw(canvas)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        shadowStateDirty = true
        outerShadowDrawable.invalidateSelf()
        onVisibilityAggregatedListener?.invoke(isVisible)
    }

    private fun resolveOverlayHost(): ViewGroup? {
        val directParent = parent as? ViewGroup ?: return null
        val grandParent = directParent.parent as? ViewGroup
        // 设置预览等场景下直接父容器常为紧贴卡片的单子层 FrameLayout，
        // 若直接挂载其 overlay，祖父容器的圆角/边界可能会裁切四周外阴影；上浮一层并补偿偏移。
        val needsGrandParent = grandParent != null &&
            directParent.childCount == 1 &&
            width > 0 && height > 0 &&
            (directParent.height <= height + shadowPadBottom || directParent.width <= width + shadowPadH)
        return if (needsGrandParent) grandParent else directParent
    }

    private fun attachOuterShadowOverlay() {
        val directParent = parent as? ViewGroup ?: return
        val targetParent = resolveOverlayHost() ?: directParent
        if (overlayParent !== targetParent) {
            overlayParent?.overlay?.remove(outerShadowDrawable)
            overlayParent = targetParent
            overlayDirectParent = if (targetParent !== directParent) directParent else null
            targetParent.overlay.add(outerShadowDrawable)
            lastBoundsRect.setEmpty()
            hasShadowSnapshot = false
        }
        if (!preDrawAttached && viewTreeObserver.isAlive) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            preDrawAttached = true
        }
        shadowStateDirty = true
        syncOuterShadowState()
    }

    private fun detachOuterShadowOverlay() {
        if (preDrawAttached) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            preDrawAttached = false
        }
        overlayParent?.overlay?.remove(outerShadowDrawable)
        overlayParent = null
        overlayDirectParent = null
        lastBoundsRect.setEmpty()
        hasShadowSnapshot = false
        lastRenderedVisible = false
    }

    private fun syncOuterShadowState() {
        val directParent = parent as? ViewGroup ?: return
        // 首次 layout 完成后若发现直接父容器紧贴卡片（无阴影留白），自动切换到祖父 overlay。
        if (overlayDirectParent == null && width > 0 && height > 0) {
            val preferred = resolveOverlayHost()
            if (preferred != null && preferred !== overlayParent) {
                overlayParent?.overlay?.remove(outerShadowDrawable)
                overlayParent = preferred
                overlayDirectParent = directParent
                preferred.overlay.add(outerShadowDrawable)
                lastBoundsRect.setEmpty()
                hasShadowSnapshot = false
                shadowStateDirty = true
            }
        }
        val targetParent = overlayParent ?: return

        val viewVisible = isAttachedToWindow && visibility == VISIBLE && isShown && alpha > 0.01f &&
            width > 0 && height > 0
        if (!viewVisible && !lastRenderedVisible) {
            shadowStateDirty = false
            return
        }

        val w = width
        val h = height
        val visW = if (horizontalRevealWidthPx > 0f) {
            horizontalRevealWidthPx.coerceIn(1f, w.toFloat().coerceAtLeast(1f))
        } else {
            w.toFloat()
        }
        val offsetParent = overlayDirectParent
        val offsetX = if (offsetParent != null) offsetParent.left + offsetParent.translationX else 0f
        val offsetY = if (offsetParent != null) offsetParent.top + offsetParent.translationY else 0f
        val parentW = targetParent.width
        val parentH = targetParent.height
        val liquidInset = useLiquidShadowInset

        if (!shadowStateDirty && hasShadowSnapshot &&
            lastRenderedVisible == viewVisible &&
            lastLeft == left &&
            lastTop == top &&
            lastWidth == w &&
            lastHeight == h &&
            lastVisW == visW &&
            lastTx == translationX &&
            lastTy == translationY &&
            lastSx == scaleX &&
            lastSy == scaleY &&
            lastPx == pivotX &&
            lastPy == pivotY &&
            lastAlpha == alpha &&
            lastVisibility == visibility &&
            lastShown == isShown &&
            lastLiquidInset == liquidInset &&
            lastOffsetX == offsetX &&
            lastOffsetY == offsetY &&
            lastParentW == parentW &&
            lastParentH == parentH
        ) {
            return
        }

        shadowStateDirty = false
        hasShadowSnapshot = true
        lastRenderedVisible = viewVisible
        lastLeft = left
        lastTop = top
        lastWidth = w
        lastHeight = h
        lastVisW = visW
        lastTx = translationX
        lastTy = translationY
        lastSx = scaleX
        lastSy = scaleY
        lastPx = pivotX
        lastPy = pivotY
        lastAlpha = alpha
        lastVisibility = visibility
        lastShown = isShown
        lastLiquidInset = liquidInset
        lastOffsetX = offsetX
        lastOffsetY = offsetY
        lastParentW = parentW
        lastParentH = parentH

        if (parentW <= 0 || parentH <= 0) return

        if (viewVisible) {
            val baseX = offsetX + left + translationX
            val baseY = offsetY + top + translationY
            val scaledLeft = baseX + (0f - pivotX) * scaleX + pivotX
            val scaledRight = baseX + (visW - pivotX) * scaleX + pivotX
            val scaledTop = baseY + (0f - pivotY) * scaleY + pivotY
            val scaledBottom = baseY + (h - pivotY) * scaleY + pivotY
            val l = (minOf(scaledLeft, scaledRight) - shadowPadH).toInt().coerceIn(0, parentW)
            val t = (minOf(scaledTop, scaledBottom) - shadowPadTop).toInt().coerceIn(0, parentH)
            val r = (maxOf(scaledLeft, scaledRight) + shadowPadH).toInt().coerceIn(0, parentW)
            val b = (maxOf(scaledTop, scaledBottom) + shadowPadBottom).toInt().coerceIn(0, parentH)
            newBoundsRect.set(l, t, r, b)
        } else {
            newBoundsRect.setEmpty()
        }

        if (lastBoundsRect.isEmpty) {
            dirtyBoundsRect.set(newBoundsRect)
        } else if (newBoundsRect.isEmpty) {
            dirtyBoundsRect.set(lastBoundsRect)
        } else {
            dirtyBoundsRect.set(lastBoundsRect)
            dirtyBoundsRect.union(newBoundsRect)
        }

        if (!dirtyBoundsRect.isEmpty) {
            outerShadowDrawable.setBounds(dirtyBoundsRect)
            outerShadowDrawable.invalidateSelf()
        }
        lastBoundsRect.set(newBoundsRect)
    }

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}
