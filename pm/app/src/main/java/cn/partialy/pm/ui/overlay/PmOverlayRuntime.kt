package cn.partialy.pm.ui.overlay

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 进程级悬浮窗运行时：
 * - 统一追踪 App 前后台状态、当前前台 Activity、息屏/锁屏状态与系统配置变更；
 * - 统一提供悬浮窗权限判定、主题同步 Context 与顶部安全区计算。
 */
internal object PmOverlayRuntime {
    interface Listener {
        fun onAppForegroundChanged(inForeground: Boolean) = Unit
        fun onScreenInteractiveChanged(interactiveAndUnlocked: Boolean) = Unit
        fun onForegroundActivityChanged(activity: Activity?) = Unit
        fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var appContext: Application? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var startedActivityCount = 0

    @Volatile
    private var foregroundActivityRef = WeakReference<Activity>(null)

    @Volatile
    private var lastInteractiveAndUnlocked = true

    private var screenReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            dispatchScreenStateIfChanged()
        }
    }

    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            onMain {
                listeners.forEach { it.onConfigurationChanged(newConfig) }
            }
        }

        override fun onLowMemory() = Unit
    }

    fun init(application: Application) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = application
            initialized = true
            lastInteractiveAndUnlocked = queryScreenInteractiveAndUnlocked(application)
            application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    val prev = startedActivityCount
                    startedActivityCount = prev + 1
                    if (prev == 0) {
                        onMain {
                            listeners.forEach { it.onAppForegroundChanged(true) }
                        }
                    }
                }

                override fun onActivityStopped(activity: Activity) {
                    val prev = startedActivityCount
                    val next = (prev - 1).coerceAtLeast(0)
                    startedActivityCount = next
                    if (prev > 0 && next == 0) {
                        onMain {
                            listeners.forEach { it.onAppForegroundChanged(false) }
                        }
                    }
                }

                override fun onActivityResumed(activity: Activity) {
                    val prev = foregroundActivityRef.get()
                    foregroundActivityRef = WeakReference(activity)
                    if (prev !== activity) {
                        onMain {
                            listeners.forEach { it.onForegroundActivityChanged(activity) }
                        }
                    }
                    dispatchScreenStateIfChanged()
                }

                override fun onActivityPaused(activity: Activity) {
                    if (foregroundActivityRef.get() === activity) {
                        foregroundActivityRef.clear()
                        onMain {
                            listeners.forEach { it.onForegroundActivityChanged(null) }
                        }
                    }
                }

                override fun onActivityDestroyed(activity: Activity) {
                    if (foregroundActivityRef.get() === activity) {
                        foregroundActivityRef.clear()
                        onMain {
                            listeners.forEach { it.onForegroundActivityChanged(null) }
                        }
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            })
            if (!screenReceiverRegistered) {
                screenReceiverRegistered = runCatching {
                    ContextCompat.registerReceiver(
                        application,
                        screenReceiver,
                        IntentFilter().apply {
                            addAction(Intent.ACTION_SCREEN_OFF)
                            addAction(Intent.ACTION_SCREEN_ON)
                            addAction(Intent.ACTION_USER_PRESENT)
                        },
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
            }
            application.registerComponentCallbacks(configurationCallbacks)
        }
    }

    fun application(): Application? = appContext

    fun canDrawOverlays(): Boolean {
        val app = appContext ?: return false
        return runCatching { Settings.canDrawOverlays(app) }.getOrDefault(false)
    }

    fun isAppInForeground(): Boolean = startedActivityCount > 0

    fun isScreenInteractiveAndUnlocked(): Boolean {
        val app = appContext ?: return true
        return queryScreenInteractiveAndUnlocked(app)
    }

    fun currentForegroundActivity(): Activity? =
        foregroundActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun currentForegroundComponentActivity(): ComponentActivity? =
        currentForegroundActivity() as? ComponentActivity

    /**
     * 构造与 App 当前昼夜模式一致的悬浮窗主题 Context，
     * 确保悬浮窗内颜色属性与 raw / raw-night Lottie 资源正确切换。
     */
    fun createThemedOverlayContext(): Context {
        val app = requireNotNull(appContext) { "PmOverlayRuntime is not initialized" }
        val config = Configuration(app.resources.configuration)
        val nightMask = Configuration.UI_MODE_NIGHT_MASK
        val desiredNight = when (AppCompatDelegate.getDefaultNightMode()) {
            AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
            AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
            else -> config.uiMode and nightMask
        }
        config.uiMode = (config.uiMode and nightMask.inv()) or desiredNight
        return ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_Pm)
    }

    fun computeTopSafeInsetPx(windowManager: WindowManager, context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                val insets = windowManager.currentWindowMetrics.windowInsets
                insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            }.getOrElse { readStatusBarHeightFallback(context) }
        }
        return readStatusBarHeightFallback(context)
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    private fun queryScreenInteractiveAndUnlocked(context: Context): Boolean = runCatching {
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        (power?.isInteractive != false) && (keyguard?.isKeyguardLocked != true)
    }.getOrDefault(true)

    private fun dispatchScreenStateIfChanged() {
        val app = appContext ?: return
        val next = queryScreenInteractiveAndUnlocked(app)
        if (next == lastInteractiveAndUnlocked) return
        lastInteractiveAndUnlocked = next
        onMain {
            listeners.forEach { it.onScreenInteractiveChanged(next) }
        }
    }

    private fun readStatusBarHeightFallback(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }
}
