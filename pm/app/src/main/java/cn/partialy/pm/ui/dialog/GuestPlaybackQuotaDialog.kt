package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.ui.message.PmMessage
import java.lang.ref.WeakReference

/** 后台仅保留待显示事件；恢复前台后在 Activity 上显示一次。 */
object GuestPlaybackQuotaDialog {
    private val main = Handler(Looper.getMainLooper())
    private var foreground = WeakReference<Activity>(null)
    private var pending: GuestPlaybackQuotaException? = null
    private var dialog: Dialog? = null

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                foreground = WeakReference(activity)
                showPending()
            }
            override fun onActivityPaused(activity: Activity) {
                if (foreground.get() === activity) foreground.clear()
            }
            override fun onActivityDestroyed(activity: Activity) {
                if (dialog?.ownerActivity === activity) { dialog?.dismiss(); dialog = null }
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }

    fun handle(error: Throwable): Boolean {
        val quota = GuestPlaybackQuotaException.find(error) ?: return false
        main.post {
            if (dialog?.isShowing != true) {
                pending = quota
                showPending()
            }
        }
        return true
    }

    private fun showPending() {
        val activity = foreground.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        val quota = pending ?: return
        pending = null
        if (AccountSessionStore.read(activity).loggedIn) return
        if (!quota.exhausted) { PmMessage.warning(activity, quota.message.orEmpty()); return }
        if (dialog?.isShowing == true) return
        dialog = PmMinimalDialog.show(
            context = activity,
            title = "播放次数已用完",
            message = quota.message.orEmpty(),
            cancelText = "取消",
            confirmText = "去登录",
            singleButton = false,
            onConfirm = { LoginActivity.start(activity) },
        ).also { it.setOwnerActivity(activity) }
    }
}
