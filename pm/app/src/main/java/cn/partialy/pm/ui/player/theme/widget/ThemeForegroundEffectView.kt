package cn.partialy.pm.ui.player.theme.widget

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession

/**
 * 前景轻特效画布：置于 contentLayout 之上，仅绘碎冰粒子或封面雪脊等非交互装饰。
 */
class ThemeForegroundEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var session: ThemeRenderSession? = null
    var onHostVisibilityChanged: (() -> Unit)? = null

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bindSession(session: ThemeRenderSession?) {
        this.session = session
        if (session != null && width > 0 && height > 0) {
            session.onForegroundResize(width, height)
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        onHostVisibilityChanged?.invoke()
    }

    override fun onDetachedFromWindow() {
        onHostVisibilityChanged?.invoke()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        onHostVisibilityChanged?.invoke()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            session?.onForegroundResize(w, h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        session?.drawForeground(canvas)
    }
}
