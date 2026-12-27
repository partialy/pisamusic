package cn.partialy.pm.ui.dialog

import android.app.Application
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import cn.partialy.pm.R
import cn.partialy.pm.databinding.DialogPmLoadingBinding
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.overlay.PmOverlayRuntime

/**
 * 独立的阻塞加载层；关闭只释放界面，不取消调用方的业务任务。
 * - 已授悬浮窗权限：使用进程级 TYPE_APPLICATION_OVERLAY 跨 Activity 零闪烁展示，
 *   严格限制仅在 App 内显示（切后台/锁屏移除窗口并暂停动画，回前台自动恢复）；
 * - 未授悬浮窗权限或 addView 失败：自动回退到原 Dialog(activity)。
 */
object PmLoadingDialog {
    const val DEFAULT_TIMEOUT_MS = 15_000L

    internal interface Session {
        val isShowing: Boolean
        fun updateMessage(message: CharSequence)
        fun dismiss()
    }

    class Handle internal constructor(
        private val session: Session,
    ) {
        val isShowing: Boolean get() = session.isShowing

        @MainThread
        fun updateMessage(message: CharSequence) = session.updateMessage(message)

        @MainThread
        fun dismiss() = session.dismiss()
    }

    private class OverlaySession(
        var message: CharSequence,
        val timeoutMs: Long?,
    ) : Session {
        var dismissed = false
        var timeoutRunnable: Runnable? = null

        override val isShowing: Boolean get() = !dismissed

        override fun updateMessage(message: CharSequence) {
            if (dismissed) return
            this.message = message
            if (sessions.lastOrNull() === this) {
                activeBinding?.loadingMessage?.text = message
            }
        }

        override fun dismiss() {
            if (dismissed) return
            dismissed = true
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            timeoutRunnable = null
            sessions.remove(this)
            syncOverlayWindow()
        }
    }

    private object ClosedSession : Session {
        override val isShowing: Boolean = false
        override fun updateMessage(message: CharSequence) = Unit
        override fun dismiss() = Unit
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessions = mutableListOf<OverlaySession>()
    private var initialized = false
    private var windowManager: WindowManager? = null
    private var overlayRoot: FrameLayout? = null
    private var activeBinding: DialogPmLoadingBinding? = null

    private val runtimeListener = object : PmOverlayRuntime.Listener {
        override fun onAppForegroundChanged(inForeground: Boolean) {
            syncOverlayWindow()
        }

        override fun onScreenInteractiveChanged(interactiveAndUnlocked: Boolean) {
            syncOverlayWindow()
        }
    }

    fun init(application: Application) {
        if (initialized) return
        initialized = true
        PmOverlayRuntime.init(application)
        PmOverlayRuntime.addListener(runtimeListener)
        windowManager = application.getSystemService(WindowManager::class.java)
    }

    @MainThread
    fun show(
        @StringRes message: Int,
        timeoutMs: Long? = DEFAULT_TIMEOUT_MS,
    ): Handle {
        val text = PmOverlayRuntime.application()?.getText(message) ?: return Handle(ClosedSession)
        return show(text, timeoutMs)
    }

    @MainThread
    fun show(
        message: CharSequence,
        timeoutMs: Long? = DEFAULT_TIMEOUT_MS,
    ): Handle {
        require(timeoutMs == null || timeoutMs > 0) { "timeoutMs must be positive" }
        if (PmOverlayRuntime.canDrawOverlays()) {
            showOverlaySession(message, timeoutMs)?.let { return Handle(it) }
        }
        val activity = PmOverlayRuntime.currentForegroundComponentActivity() ?: return Handle(ClosedSession)
        return showInDialog(activity, message, timeoutMs)
    }

    @MainThread
    fun show(
        activity: ComponentActivity,
        message: CharSequence = activity.getText(R.string.pm_loading_message),
        timeoutMs: Long? = DEFAULT_TIMEOUT_MS,
    ): Handle {
        require(timeoutMs == null || timeoutMs > 0) { "timeoutMs must be positive" }
        check(!activity.isFinishing && !activity.isDestroyed) { "Loading requires an active activity" }
        if (PmOverlayRuntime.canDrawOverlays()) {
            showOverlaySession(message, timeoutMs)?.let { return Handle(it) }
        }
        return showInDialog(activity, message, timeoutMs)
    }

    private fun showOverlaySession(
        message: CharSequence,
        timeoutMs: Long?,
    ): OverlaySession? {
        val session = OverlaySession(message, timeoutMs)
        sessions.add(session)
        timeoutMs?.let { duration ->
            val runnable = Runnable {
                if (session.dismissed) return@Runnable
                val wasForeground = PmOverlayRuntime.isAppInForeground() && PmOverlayRuntime.isScreenInteractiveAndUnlocked()
                session.dismiss()
                if (wasForeground) {
                    PmMessage.error(R.string.pm_loading_timeout)
                }
            }
            session.timeoutRunnable = runnable
            mainHandler.postDelayed(runnable, duration)
        }
        if (!syncOverlayWindow()) {
            // 若当前在前台且亮屏仍挂载失败（如权限瞬间失效或厂商拦截），立即回退。
            if (PmOverlayRuntime.isAppInForeground() && PmOverlayRuntime.isScreenInteractiveAndUnlocked()) {
                session.dismiss()
                return null
            }
        }
        return session
    }

    private fun syncOverlayWindow(): Boolean {
        val top = sessions.lastOrNull()
        val shouldShow = top != null &&
            PmOverlayRuntime.isAppInForeground() &&
            PmOverlayRuntime.isScreenInteractiveAndUnlocked() &&
            PmOverlayRuntime.canDrawOverlays()

        if (!shouldShow) {
            removeOverlayWindow()
            return true
        }

        val currentRoot = overlayRoot
        val currentBinding = activeBinding
        if (currentRoot != null && currentBinding != null) {
            currentBinding.loadingMessage.text = top.message
            currentBinding.loadingAnimation.start()
            return true
        }

        return attachOverlayWindow(top)
    }

    private fun attachOverlayWindow(session: OverlaySession): Boolean {
        val wm = windowManager ?: return false
        val context = runCatching { PmOverlayRuntime.createThemedOverlayContext() }.getOrNull() ?: return false
        val root = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
        }
        val binding = DialogPmLoadingBinding.inflate(LayoutInflater.from(context), root, true)
        binding.loadingMessage.text = session.message
        binding.loadingCard.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(context, R.color.pm_loading_surface),
        )
        binding.loadingMessage.setTextColor(
            ContextCompat.getColor(context, R.color.pm_loading_on_surface),
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
            setTitle("PmLoadingOverlay")
        }

        val added = try {
            wm.addView(root, params)
            true
        } catch (_: WindowManager.BadTokenException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!added) {
            binding.loadingAnimation.cancelAnimation()
            return false
        }

        overlayRoot = root
        activeBinding = binding
        root.requestFocus()
        binding.loadingAnimation.start()
        return true
    }

    private fun removeOverlayWindow() {
        val root = overlayRoot
        val binding = activeBinding
        overlayRoot = null
        activeBinding = null
        binding?.loadingAnimation?.cancelAnimation()
        if (root != null) {
            runCatching { windowManager?.removeViewImmediate(root) }
        }
    }

    private fun showInDialog(
        activity: ComponentActivity,
        message: CharSequence,
        timeoutMs: Long?,
    ): Handle {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogPmLoadingBinding.inflate(dialog.layoutInflater)
        binding.loadingMessage.text = message
        binding.loadingCard.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(activity, R.color.pm_loading_surface),
        )
        binding.loadingMessage.setTextColor(
            ContextCompat.getColor(activity, R.color.pm_loading_on_surface),
        )
        dialog.setContentView(binding.root)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)

        val timeout = Runnable {
            if (dialog.isShowing) {
                dialog.dismiss()
                PmMessage.error(activity, R.string.pm_loading_timeout)
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (!dialog.isShowing) return
                binding.loadingAnimation.start()
            }

            override fun onStop(owner: LifecycleOwner) {
                binding.loadingAnimation.pauseAnimation()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            mainHandler.removeCallbacks(timeout)
            binding.loadingAnimation.cancelAnimation()
            activity.lifecycle.removeObserver(observer)
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            WindowCompat.getInsetsController(this, decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        activity.lifecycle.addObserver(observer)
        timeoutMs?.let { mainHandler.postDelayed(timeout, it) }

        val dialogSession = object : Session {
            override val isShowing: Boolean get() = dialog.isShowing
            override fun updateMessage(message: CharSequence) {
                if (dialog.isShowing) binding.loadingMessage.text = message
            }
            override fun dismiss() = dialog.dismiss()
        }
        return Handle(dialogSession)
    }
}
