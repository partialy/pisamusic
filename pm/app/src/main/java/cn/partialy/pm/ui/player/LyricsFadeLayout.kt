package cn.partialy.pm.ui.player

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** 两种完整歌词共用硬件垂直边缘淡出，只对顶底窄条做透明遮罩，避免全屏 saveLayer 开销。 */
class LyricsFadeLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    init {
        setWillNotDraw(false)
        isVerticalFadingEdgeEnabled = true
    }

    override fun getTopFadingEdgeStrength(): Float = 1f

    override fun getBottomFadingEdgeStrength(): Float = 1f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return
        val fadePx = (24f * resources.displayMetrics.density).roundToInt()
            .coerceAtMost((h * 0.25f).roundToInt())
        setFadingEdgeLength(fadePx)
    }
}
