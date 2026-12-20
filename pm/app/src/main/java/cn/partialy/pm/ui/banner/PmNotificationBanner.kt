package cn.partialy.pm.ui.banner

import android.app.Dialog
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.WeakHashMap

/** App 内通知卡片；不使用系统悬浮窗，不替代 PmMessage。主线程调用。 */
object PmNotificationBanner {
    private val hosts = mutableMapOf<ComponentActivity, PmNotificationBannerHost>()
    private val dialogHosts = WeakHashMap<Dialog, PmNotificationBannerHost>()

    @MainThread
    fun show(
        activity: ComponentActivity,
        spec: BannerSpec,
        onClick: (() -> Unit)? = null,
        onDismiss: ((BannerDismissReason) -> Unit)? = null,
    ): BannerHandle {
        check(Looper.myLooper() == Looper.getMainLooper())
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

    /** 在独立 Dialog 窗口（如 BottomSheetDialog）顶层展示通知卡片，避免被弹窗遮罩压在底层。 */
    @MainThread
    fun showInDialog(
        activity: ComponentActivity,
        dialog: Dialog,
        spec: BannerSpec,
        onClick: (() -> Unit)? = null,
        onDismiss: ((BannerDismissReason) -> Unit)? = null,
    ): BannerHandle {
        check(Looper.myLooper() == Looper.getMainLooper())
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

    private object ClosedHandle : BannerHandle {
        override fun update(spec: BannerSpec) = Unit
        override fun dismiss() = Unit
        override fun isShowing() = false
    }
}
