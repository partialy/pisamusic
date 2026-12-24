package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import androidx.cardview.widget.CardView
import kotlin.math.roundToInt

/**
 * 迷你播放器胶囊根卡片：
 * - 旁路采集触摸落点用于驱动气泡水涟漪，并监听可见性聚合状态以便局部隐藏时停帧；
 * - 支持 [horizontalRevealWidthPx] 零重排水平对联式伸缩裁切：收起态自动裁为左侧正圆封面岛，
 *   右侧未展开区域的触摸直接透传给下层页面，不拦截滑动与点击。
 */
class MiniPlayerCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : CardView(context, attrs, defStyleAttr) {

    var onTouchDownListener: ((x: Float, y: Float) -> Unit)? = null
    var onVisibilityAggregatedListener: ((isVisible: Boolean) -> Unit)? = null

    private val revealClipRect = RectF()
    private val revealClipPath = Path()
    private val defaultOutlineProvider: ViewOutlineProvider? = outlineProvider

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
            invalidate()
        }

    /** 当前实际可见右边界（像素），用于触摸命中与侧栏手势判定。 */
    fun visibleWidthPx(): Int {
        val w = width
        if (w <= 0) return 0
        val rw = horizontalRevealWidthPx
        return if (rw > 0f) rw.roundToInt().coerceIn(1, w) else w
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
        onVisibilityAggregatedListener?.invoke(isVisible)
    }
}
