package cn.partialy.pm.ui.player.theme.widget

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.widget.AppCompatSeekBar
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry

/**
 * 兼容原生 AppCompatSeekBar 的主题进度条：
 * - Classic 模式或未绑定自定义 ProgressRenderer 时，100% 走 super.onDraw(canvas)，零视觉回归
 * - Refreshed 且存在自定义 ProgressRenderer 时，按原生 padding/RTL 计算精确几何并自绘进度条
 * - 完整保留原生触摸拖动、ACTION_CANCEL、键盘方向键与 TalkBack 无障碍契约
 */
class ThemeSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle,
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    private var session: ThemeRenderSession? = null
    private var stylizedEnabled: Boolean = false

    fun bindSession(session: ThemeRenderSession?) {
        this.session = session
        val active = session?.hasActiveProgressCanvas == true
        stylizedEnabled = active
        if (session != null && width > 0 && height > 0) {
            session.onProgressResize(width, height)
        }
        invalidate()
    }

    fun isStylizedActive(): Boolean = stylizedEnabled && session?.hasActiveProgressCanvas == true

    /**
     * 计算当前进度对应的轨道坐标（供 ScrubBubbleOverlay 对齐悬浮时间气泡）。
     */
    fun computeTrackGeometry(progressFraction: Float = currentProgressFraction()): SeekBarTrackGeometry =
        SeekBarTrackGeometry.compute(
            width = width,
            height = height,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            paddingTop = paddingTop,
            paddingBottom = paddingBottom,
            progressFraction = progressFraction,
            isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL,
        )

    fun currentProgressFraction(): Float {
        val currentMax = max
        if (currentMax <= 0) return 0f
        return (progress.toFloat() / currentMax.toFloat()).coerceIn(0f, 1f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            session?.onProgressResize(w, h)
        }
    }

    @Synchronized
    override fun onDraw(canvas: Canvas) {
        val activeSession = session
        if (!stylizedEnabled || activeSession == null || !activeSession.hasActiveProgressCanvas) {
            super.onDraw(canvas)
            return
        }
        val geometry = computeTrackGeometry(activeSession.latestState.displayProgress)
        activeSession.drawProgress(canvas, geometry)
    }
}
