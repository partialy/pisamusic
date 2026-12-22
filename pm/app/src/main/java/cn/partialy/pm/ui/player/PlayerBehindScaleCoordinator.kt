package cn.partialy.pm.ui.player

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import cn.partialy.pm.activity.PlayerActivity
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 协调透明底窗播放页（未开启封面联动时）进出及下拉收起期间，背后宿主页面的 0.95x 缩放。
 * 本协调器不持有独立动画器，由 PlayerActivity 或 ApplePullDismissController 在同一 VSync 帧内驱动。
 * 缩放期间临时将宿主窗口背景置黑并给 content 施加顶部两角圆角，退出时恢复原状。
 */
internal object PlayerBehindScaleCoordinator {
    private const val BEHIND_TARGET_SCALE = 0.95f
    private const val CORNER_RADIUS_DP = 24f
    private const val CORNER_CHANGE_THRESHOLD_PX = 0.25f

    private var hostActivityRef: WeakReference<Activity>? = null
    private var originalWindowBackground: Drawable? = null
    private var hostContentView: View? = null
    private var originalOutlineProvider: ViewOutlineProvider? = null
    private var originalClipToOutline = false
    private var maxCornerRadiusPx = 0f
    private var currentCornerRadiusPx = 0f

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
        maxCornerRadiusPx = CORNER_RADIUS_DP * hostActivity.resources.displayMetrics.density
        // 缩放后四周露出的是宿主窗口背景，临时置黑以统一浅色/深色模式的观感
        val window = hostActivity.window
        originalWindowBackground = window.decorView.background
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        // 给宿主 content 施加"仅顶部两角圆角"的轮廓，半径随缩放进度增长
        val content = hostActivity.findViewById<View>(android.R.id.content)
        if (content != null) {
            hostContentView = content
            originalOutlineProvider = content.outlineProvider
            originalClipToOutline = content.clipToOutline
            content.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = currentCornerRadiusPx
                    if (r <= 0.5f) {
                        outline.setRect(0, 0, view.width, view.height)
                    } else {
                        // 向下多延展一个圆角半径，使底部保持直角、仅顶部两角呈现圆角裁剪
                        outline.setRoundRect(0, 0, view.width, view.height + r.roundToInt(), r)
                    }
                }
            }
        }
        hostActivityRef = WeakReference(hostActivity)
    }

    /**
     * progress = 0f 时宿主页为 1.0f（完全复原），progress = 1f 时为 0.95f（完全退后缩放）。
     */
    fun applyBehindProgress(progress: Float) {
        val host = hostActivityRef?.get() ?: return
        if (host.isDestroyed) {
            restoreImmediate()
            return
        }
        val content = hostContentView ?: host.findViewById<View>(android.R.id.content) ?: return
        applyCenterPivot(content)
        val clamped = progress.coerceIn(0f, 1f)
        val scale = 1f - (1f - BEHIND_TARGET_SCALE) * clamped
        content.scaleX = scale
        content.scaleY = scale

        // 圆角随缩放进度同步增长，仅顶部两角可见
        val radius = maxCornerRadiusPx * clamped
        if (abs(radius - currentCornerRadiusPx) > CORNER_CHANGE_THRESHOLD_PX ||
            (radius > 0.5f && !content.clipToOutline)
        ) {
            currentCornerRadiusPx = radius
            content.clipToOutline = radius > 0.5f
            content.invalidateOutline()
        }
    }

    fun restoreImmediate() {
        val host = hostActivityRef?.get()
        if (host != null && !host.isDestroyed) {
            host.window.setBackgroundDrawable(originalWindowBackground)
        }
        hostContentView?.let { view ->
            view.scaleX = 1f
            view.scaleY = 1f
            view.outlineProvider = originalOutlineProvider
            view.clipToOutline = originalClipToOutline
            view.invalidateOutline()
        }
        originalWindowBackground = null
        hostContentView = null
        originalOutlineProvider = null
        originalClipToOutline = false
        maxCornerRadiusPx = 0f
        currentCornerRadiusPx = 0f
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
