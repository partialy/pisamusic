package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.cardview.widget.CardView

/**
 * 迷你播放器胶囊根卡片：旁路采集触摸落点用于驱动气泡水涟漪，并监听可见性聚合状态以便局部隐藏时停帧。
 */
class MiniPlayerCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : CardView(context, attrs, defStyleAttr) {

    var onTouchDownListener: ((x: Float, y: Float) -> Unit)? = null
    var onVisibilityAggregatedListener: ((isVisible: Boolean) -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            onTouchDownListener?.invoke(ev.x, ev.y)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        onVisibilityAggregatedListener?.invoke(isVisible)
    }
}
