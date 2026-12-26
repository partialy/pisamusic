package cn.partialy.pm.ui.banner

import android.app.Application
import android.app.Dialog
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import java.util.WeakHashMap

/**
 * 通用通知卡片唯一入口：
 * - 已授悬浮窗权限：走进程级 TYPE_APPLICATION_OVERLAY，跨 Activity 与 Dialog 稳定展示并支持 App 外弹出；
 * - 未授悬浮窗权限或 addView 失败：自动回退到原 Activity / Dialog 视图树宿主。
 */
object PmNotificationBanner {
    private val hosts = mutableMapOf<ComponentActivity, PmNotificationBannerHost>()
    private val dialogHosts = WeakHashMap<Dialog, PmNotificationBannerHost>()

    fun init(application: Application) {
        PmOverlayRuntime.init(application)
        PmBannerOverlayHost.init(application)
    }

    /** 进程级入口：用于 App 在后台或无绑定 Activity 时展示悬浮窗卡片；无权限时自动回退前台 Activity。 */
    @MainThread
    fun show(
        spec: BannerSpec,
        onClick: (() -> Unit)? = null,
        onDismiss: ((BannerDismissReason) -> Unit)? = null,
    ): BannerHandle {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (PmOverlayRuntime.canDrawOverlays()) {
            PmBannerOverlayHost.show(spec, onClick, onDismiss)?.let { return it }
        }
        val foreground = PmOverlayRuntime.currentForegroundComponentActivity() ?: return ClosedHandle
        return showInActivityFallback(foreground, spec, onClick, onDismiss)
    }

    @MainThread
    fun show(
        activity: ComponentActivity,
        spec: BannerSpec,
        onClick: (() -> Unit)? = null,
        onDismiss: ((BannerDismissReason) -> Unit)? = null,
    ): BannerHandle {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (PmOverlayRuntime.canDrawOverlays()) {
            PmBannerOverlayHost.show(spec, onClick, onDismiss)?.let { return it }
        }
        return showInActivityFallback(activity, spec, onClick, onDismiss)
    }

    /** 在独立 Dialog 窗口（如 BottomSheetDialog）顶层展示通知卡片，有悬浮窗权限时天然处于弹窗之上。 */
    @MainThread
    fun showInDialog(
        activity: ComponentActivity,
        dialog: Dialog,
        spec: BannerSpec,
        onClick: (() -> Unit)? = null,
        onDismiss: ((BannerDismissReason) -> Unit)? = null,
    ): BannerHandle {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (PmOverlayRuntime.canDrawOverlays()) {
            PmBannerOverlayHost.show(spec, onClick, onDismiss)?.let { return it }
        }
        if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return ClosedHandle
        val host = dialogHosts.getOrPut(dialog) {
            PmNotificationBannerHost(activity) {
                dialog.window?.findViewById<FrameLayout>(android.R.id.content)
            }.also { host ->
                val observer = object : DefaultLifecycleObserver {
                    override fun onResume(owner: LifecycleOwner) = host.resume()
                    override fun onPause(owner: LifecycleOwner) = host.pause()
                    override fun onStop(owner: LifecycleOwner) = host.stop()
                    override fun onDestroy(owner: LifecycleOwner) {
                        dialogHosts.remove(dialog)
                        host.destroy()
                        owner.lifecycle.removeObserver(this)
                    }
                }
                activity.lifecycle.addObserver(observer)
                dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = Unit
                    override fun onViewDetachedFromWindow(v: View) {
                        v.removeOnAttachStateChangeListener(this)
                        dialogHosts.remove(dialog)
                        host.destroy()
                        activity.lifecycle.removeObserver(observer)
                    }
                })
                if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.resume()
            }
        }
        return host.show(spec, onClick, onDismiss)
    }

    private fun showInActivityFallback(
        activity: ComponentActivity,
        spec: BannerSpec,
        onClick: (() -> Unit)?,
        onDismiss: ((BannerDismissReason) -> Unit)?,
    ): BannerHandle {
        if (activity.isFinishing || activity.isDestroyed) return ClosedHandle
        val host = hosts.getOrPut(activity) {
            PmNotificationBannerHost(activity).also { host ->
                activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onResume(owner: LifecycleOwner) = host.resume()
                    override fun onPause(owner: LifecycleOwner) = host.pause()
                    override fun onStop(owner: LifecycleOwner) = host.stop()
                    override fun onDestroy(owner: LifecycleOwner) {
                        hosts.remove(activity)
                        host.destroy()
                        owner.lifecycle.removeObserver(this)
                    }
                })
                if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.resume()
            }
        }
        return host.show(spec, onClick, onDismiss)
    }

    private object ClosedHandle : BannerHandle {
        override fun update(spec: BannerSpec) = Unit
        override fun dismiss() = Unit
        override fun isShowing() = false
    }
}
