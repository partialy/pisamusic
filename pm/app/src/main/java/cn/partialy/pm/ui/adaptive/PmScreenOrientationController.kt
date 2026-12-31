package cn.partialy.pm.ui.adaptive

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Bundle
import cn.partialy.pm.activity.PortraitCaptureActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.lockscreen.LockScreenActivity
import cn.partialy.pm.utils.SettingsPrefs
import java.lang.ref.WeakReference

/**
 * 默认锁定竖屏，横屏设置允许在两侧横屏之间翻转。
 * 扫码与锁屏各自管理方向。全屏播放器的手动方向优先于设置，退出后恢复全局方向。
 */
object PmScreenOrientationController {

    private var installed = false
    private val liveActivities = mutableListOf<WeakReference<Activity>>()

    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (savedInstanceState == null) {
                    applyTo(activity)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                trackActivity(activity)
            }

            override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
                // 重建时等播放器恢复临时方向，再重新应用。
                applyTo(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                applyTo(activity)
            }

            override fun onActivityDestroyed(activity: Activity) {
                liveActivities.removeAll { ref ->
                    val current = ref.get()
                    current == null || current === activity
                }
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    internal fun resolveRequestedOrientation(
        mode: SettingsPrefs.ScreenOrientationMode,
    ): Int = when (mode) {
        SettingsPrefs.ScreenOrientationMode.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        SettingsPrefs.ScreenOrientationMode.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    fun isExemptActivity(activity: Activity): Boolean =
        activity is PortraitCaptureActivity || activity is LockScreenActivity

    fun applyTo(
        activity: Activity,
        mode: SettingsPrefs.ScreenOrientationMode = SettingsPrefs.getScreenOrientationMode(activity),
    ) {
        if (activity.isFinishing || activity.isDestroyed || isExemptActivity(activity)) return
        val effectiveMode = (activity as? BaseActivity)?.temporaryScreenOrientation() ?: mode
        val target = resolveRequestedOrientation(effectiveMode)
        if (activity.requestedOrientation != target) {
            runCatching { activity.requestedOrientation = target }
        }
    }

    fun applyToAll(mode: SettingsPrefs.ScreenOrientationMode) {
        val iterator = liveActivities.iterator()
        while (iterator.hasNext()) {
            val activity = iterator.next().get()
            if (activity == null) {
                iterator.remove()
            } else {
                applyTo(activity, mode)
            }
        }
    }

    private fun trackActivity(activity: Activity) {
        liveActivities.removeAll { ref ->
            val current = ref.get()
            current == null || current === activity
        }
        liveActivities.add(WeakReference(activity))
    }
}
