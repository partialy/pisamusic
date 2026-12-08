package cn.partialy.pm.ui.player.theme.widget

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession

/**
 * 底层主题背景画布：非触摸、无无障碍焦点，置于 bgScrim 之下。
 */
class ThemeBackgroundView @JvmOverloads constructor(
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
            session.onBackgroundResize(width, height)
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
            session?.onBackgroundResize(w, h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        session?.drawBackground(canvas)
    }
}
