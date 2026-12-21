package cn.partialy.pm.ui.player

import android.app.Activity
import android.view.View
import cn.partialy.pm.activity.PlayerActivity
import java.lang.ref.WeakReference

/**
 * 协调透明底窗播放页（未开启封面联动时）进出及下拉收起期间，背后宿主页面的 0.95x 缩放。
 * 本协调器不持有独立动画器，由 PlayerActivity 或 ApplePullDismissController 在同一 VSync 帧内驱动。
 */
internal object PlayerBehindScaleCoordinator {
    private const val BEHIND_TARGET_SCALE = 0.95f

    private var hostActivityRef: WeakReference<Activity>? = null

    fun prepareHost(hostActivity: Activity?) {
        if (hostActivity == null ||
            hostActivity is PlayerActivity ||
            hostActivity.isFinishing ||
            hostActivity.isDestroyed
        ) {
            return
        }
        val previous = hostActivityRef?.get()
        if (previous != null && previous !== hostActivity) {
            restoreImmediate()
        }
        hostActivityRef = WeakReference(hostActivity)
    }

    /**
     * progress = 0f 时宿主页为 1.0f（完全复原），progress = 1f 时为 0.95f（完全退后缩放）。
     */
    fun applyBehindProgress(progress: Float) {
        val host = hostActivityRef?.get() ?: return
        if (host.isDestroyed) {
            hostActivityRef = null
            return
        }
        val content = host.findViewById<View>(android.R.id.content) ?: return
        applyCenterPivot(content)
        val clamped = progress.coerceIn(0f, 1f)
        val scale = 1f - (1f - BEHIND_TARGET_SCALE) * clamped
        content.scaleX = scale
        content.scaleY = scale
    }

    fun restoreImmediate() {
        val host = hostActivityRef?.get()
        if (host != null && !host.isDestroyed) {
            host.findViewById<View>(android.R.id.content)?.let { view ->
                view.scaleX = 1f
                view.scaleY = 1f
            }
        }
        hostActivityRef = null
    }

    fun onHostActivityResumed(activity: Activity) {
        if (hostActivityRef?.get() === activity) {
            restoreImmediate()
        }
    }

    private fun applyCenterPivot(view: View) {
        if (view.width > 0 && view.height > 0) {
            view.pivotX = view.width * 0.5f
            view.pivotY = view.height * 0.5f
        }
    }
}
