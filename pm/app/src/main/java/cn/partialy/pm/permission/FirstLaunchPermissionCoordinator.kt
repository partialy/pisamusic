package cn.partialy.pm.permission

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.PermissionSettingsActivity
import cn.partialy.pm.ui.banner.BannerDismissReason
import cn.partialy.pm.ui.banner.BannerHandle
import cn.partialy.pm.ui.banner.BannerPriority
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner

/** 仅在启动阻塞流程结束且 Main 取得焦点时推进；拒绝不会阻断播放。 */
internal class FirstLaunchPermissionCoordinator(
    private val activity: ComponentActivity,
    private val onGuideIdle: (() -> Unit)? = null,
) {
    private val prefs by lazy { PermissionGuidePrefs(activity) }
    private val handler = Handler(Looper.getMainLooper())
    private val requests = PermissionRequestController(activity) { refresh() }
    private var ready = false
    private var released = false
    private var banner: BannerHandle? = null
    private val advance = Runnable { advance() }

    /** 当前是否正在执行首次权限请求弹窗（不与功能引导重叠）。 */
    fun isRequestingPermissions(): Boolean {
        if (requests.inFlight) return true
        if (prefs.isGuideDismissed() || prefs.isGuideFinished()) return false
        return PmPermissionManager.missingForGuide(activity).any { !prefs.wasGuideAttempted(it) }
    }

    fun markReady() {
        ready = true
        refresh()
    }

    fun refresh() {
        handler.removeCallbacks(advance)
        if (!ready || released || activity.isFinishing || activity.isDestroyed) return
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !activity.hasWindowFocus()) return
        val missing = PmPermissionManager.missingForGuide(activity)
        if (missing.isEmpty()) {
            if (!prefs.isGuideFinished()) prefs.finishGuide()
            if (!prefs.isGuideDismissed()) prefs.dismissGuide()
            banner?.dismiss()
            banner = null
            onGuideIdle?.invoke()
            return
        }
        if (prefs.isGuideDismissed()) {
            onGuideIdle?.invoke()
            return
        }
        val spec = BannerSpec(
            id = "permission_guide",
            title = activity.getText(R.string.permission_guide_title),
            content = activity.getText(R.string.permission_guide_content),
            badgeCount = missing.size,
            priority = BannerPriority.HIGH,
            dismissOnClick = false,
        )
        if (banner == null) {
            banner = PmNotificationBanner.show(activity, spec,
                onClick = { if (!requests.inFlight) PermissionSettingsActivity.start(activity) },
                onDismiss = { reason ->
                    banner = null
                    if (reason == BannerDismissReason.SWIPE) {
                        prefs.dismissGuide()
                        prefs.finishGuide()
                        handler.removeCallbacks(advance)
                        onGuideIdle?.invoke()
                    }
                },
            )
        } else banner?.update(spec)
        if (!prefs.isGuideFinished() && !requests.inFlight) {
            handler.postDelayed(advance, 400)
        } else if (prefs.isGuideFinished() && !requests.inFlight) {
            onGuideIdle?.invoke()
        }
    }

    private fun advance() {
        if (released || !ready || activity.isFinishing || activity.isDestroyed ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            !activity.hasWindowFocus() || requests.inFlight || prefs.isGuideDismissed() || prefs.isGuideFinished()) return
        val next = PmPermissionManager.missingForGuide(activity).firstOrNull { !prefs.wasGuideAttempted(it) }
        if (next == null) {
            prefs.finishGuide()
            refresh()
            return
        }
        prefs.markGuideAttempted(next)
        // Android 10–12 的通知关闭、永久拒绝等不自动跳转设置；卡片提供用户主动入口。
        if (!requests.request(next, allowSettings = false)) refresh()
    }

    fun pause() { handler.removeCallbacks(advance) }

    fun release() {
        released = true
        handler.removeCallbacks(advance)
        banner?.dismiss()
        banner = null
    }
}
