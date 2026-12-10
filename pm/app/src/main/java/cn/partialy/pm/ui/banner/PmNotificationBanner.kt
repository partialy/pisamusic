package cn.partialy.pm.ui.banner

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/** App 内通知卡片；不使用系统悬浮窗，不替代 PmMessage。主线程调用。 */
object PmNotificationBanner {
    private val hosts = mutableMapOf<ComponentActivity, PmNotificationBannerHost>()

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

    private object ClosedHandle : BannerHandle {
        override fun update(spec: BannerSpec) = Unit
        override fun dismiss() = Unit
        override fun isShowing() = false
    }
}
