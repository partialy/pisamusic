package cn.partialy.pm.ui.adaptive

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Bundle
import cn.partialy.pm.activity.PortraitCaptureActivity
import cn.partialy.pm.activity.SplashActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.lockscreen.LockScreenActivity
import cn.partialy.pm.utils.SettingsPrefs
import java.lang.ref.WeakReference

/**
 * 全局屏幕方向控制器：
 * - 自动：保持各页面默认行为（[SplashActivity] 沿用 Manifest 的 `fullSensor`，其余页面 `UNSPECIFIED`）；
 * - 横屏：锁定横屏并支持左右翻转（`SENSOR_LANDSCAPE`）；
 * - 竖屏：锁定竖屏（`PORTRAIT`）；
 * - 扫码（[PortraitCaptureActivity]）与锁屏（[LockScreenActivity]）豁免；
 * - 全屏播放器主动旋屏期间保留临时覆盖，退出播放器时由调用方恢复全局方向。
 */
object PmScreenOrientationController {

    private var installed = false
    private val liveActivities = mutableListOf<WeakReference<Activity>>()

    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                trackActivity(activity)
                if (savedInstanceState == null) {
                    applyTo(activity)
                }
            }

            override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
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
        isSplash: Boolean = false,
    ): Int = when (mode) {
        SettingsPrefs.ScreenOrientationMode.Auto -> {
            if (isSplash) ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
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
        if ((activity as? BaseActivity)?.hasTemporaryOrientationOverride() == true) return
        val target = resolveRequestedOrientation(mode, isSplash = activity is SplashActivity)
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
