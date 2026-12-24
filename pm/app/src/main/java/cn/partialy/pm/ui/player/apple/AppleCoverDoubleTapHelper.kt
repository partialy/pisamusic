package cn.partialy.pm.ui.player.apple

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * 为类 Apple Music 播放页与锁屏页封面绑定双击手势（可选支持单击与长按回调）：
 * - 在 [isEnabled] 返回 false 时不消费事件，避免与转场动画或横屏布局冲突。
 */
internal object AppleCoverDoubleTapHelper {

    @SuppressLint("ClickableViewAccessibility")
    fun attach(
        view: View?,
        isEnabled: () -> Boolean,
        onDoubleTap: () -> Unit,
        onSingleTap: (() -> Unit)? = null,
        onLongPress: (() -> Unit)? = null,
    ) {
        if (view == null) return
        val detector = GestureDetector(
            view.context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = isEnabled()

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (!isEnabled()) return false
                    onDoubleTap()
                    return true
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (!isEnabled() || onSingleTap == null) return false
                    onSingleTap()
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    if (!isEnabled() || onLongPress == null) return
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onLongPress()
                }
            },
        ).apply {
            setIsLongpressEnabled(onLongPress != null)
        }
        view.setOnTouchListener { _, event ->
            if (!isEnabled()) return@setOnTouchListener false
            detector.onTouchEvent(event)
        }
    }
}
