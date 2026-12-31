package cn.partialy.pm.ui.message

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import cn.partialy.pm.R
import cn.partialy.pm.ui.insets.PmImeAnimationController
import cn.partialy.pm.ui.insets.PmImeInsetsPolicy
import cn.partialy.pm.ui.insets.PmImeState
import cn.partialy.pm.ui.insets.PmImeSubscription
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import java.lang.ref.WeakReference

/**
 * 进程级轻提示宿主：
 * - 已授悬浮窗权限：使用 TYPE_APPLICATION_OVERLAY 跨 Activity 零闪烁展示；
 *   普通提示允许在 App 外显示，Loading 仅限 App 内显示（切后台隐藏，回前台自动恢复）。
 * - 未授悬浮窗权限或 addView 失败：自动回退到原 Activity/Dialog TYPE_APPLICATION_PANEL。
 */
internal object PmMessageHost {
    private data class PendingLoading(
        val id: Long,
        val text: String,
        val createdAt: Long,
        val onShown: (() -> Unit)? = null,
    )

    private val main = Handler(Looper.getMainLooper())
    private var initialized = false
    private var foreground = WeakReference<Activity>(null)
    private var active = WeakReference<Overlay>(null)
    private var activeLoading: PendingLoading? = null
    private var persistentLoading: PendingLoading? = null
    private val dialogs = mutableListOf<WeakReference<Dialog>>()

    private val runtimeListener = object : PmOverlayRuntime.Listener {
        override fun onAppForegroundChanged(inForeground: Boolean) {
            if (!inForeground) {
                // Loading 严格限制仅在 App 内显示：切后台隐藏并停动画，保留状态等待回前台恢复。
                val current = active.get()
                if (current != null && current.type == MessageType.LOADING) {
                    current.remove()
                }
            } else {
                tryRestorePendingLoading()
            }
        }

        override fun onScreenInteractiveChanged(interactiveAndUnlocked: Boolean) {
            if (!interactiveAndUnlocked) {
                // 息屏或锁屏时隐藏悬浮窗；普通消息直接结束，Loading 保留待解锁回前台恢复。
                val current = active.get()
                if (current != null && (current.isSystemOverlay || current.type == MessageType.LOADING)) {
                    current.remove()
                }
            } else {
                tryRestorePendingLoading()
            }
        }

        override fun onForegroundActivityChanged(activity: Activity?) {
            val current = active.get()
            if (current != null && current.isSystemOverlay) {
                current.rebindHostActivity(activity)
            } else if (activity != null && current == null && (activeLoading != null || persistentLoading != null)) {
                activity.window.decorView.doOnAttach { tryRestorePendingLoading() }
            }
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            active.get()?.reposition()
        }
    }

    fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    fun resolveText(@StringRes resId: Int): CharSequence? =
        PmOverlayRuntime.application()?.getText(resId)

    fun init(application: Application) {
        if (initialized) return
        initialized = true
        PmOverlayRuntime.init(application)
        PmOverlayRuntime.addListener(runtimeListener)
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { foreground = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) {
                if (foreground.get() === activity) foreground.clear()
                val tagged = activity.window.decorView.getTag(R.id.pm_message_host) as? Overlay
                if (tagged != null && !tagged.isSystemOverlay) {
                    tagged.remove()
                }
            }
            override fun onActivityDestroyed(activity: Activity) {
                val tagged = activity.window.decorView.getTag(R.id.pm_message_host) as? Overlay
                if (tagged != null && !tagged.isSystemOverlay) {
                    tagged.remove()
                }
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }

    fun register(dialog: Dialog) = onMain {
        if (!dialog.isShowing) return@onMain
        val decor = dialog.window?.decorView ?: return@onMain
        if (dialogs.any { it.get() === dialog }) return@onMain
        val ref = WeakReference(dialog)
        dialogs.add(ref)
        decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                ref.get()?.let { unregister(it) }
                view.removeOnAttachStateChangeListener(this)
            }
        })
        // 仅回退 Panel 模式需要随新弹窗清理，避免旧消息压在新弹窗遮罩下方。
        val current = active.get()
        if (current != null && !current.isSystemOverlay) {
            current.remove()
        } else if (current != null && current.isSystemOverlay) {
            current.rebindHostActivity(foreground.get() ?: PmOverlayRuntime.currentForegroundActivity())
        }
    }

    fun unregister(dialog: Dialog) = onMain {
        dialogs.removeAll { it.get() == null || it.get() === dialog }
        val current = active.get()
        if (current != null && !current.isSystemOverlay && current.dialog.get() === dialog) {
            current.remove()
        } else if (current != null && current.isSystemOverlay) {
            current.rebindHostActivity(foreground.get() ?: PmOverlayRuntime.currentForegroundActivity())
        }
    }

    private var lastStaleNotice = -60_000L
    fun notifyStaleRequestCache() = onMain {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStaleNotice < 30_000L) return@onMain
        lastStaleNotice = now
        val activity = foreground.get() ?: PmOverlayRuntime.currentForegroundActivity()
        if (activity != null) {
            PmMessage.warning(activity, R.string.request_cache_stale_notice)
        } else if (PmOverlayRuntime.canDrawOverlays()) {
            PmMessage.warning(R.string.request_cache_stale_notice)
        }
    }

    fun dismiss(id: Long) = onMain {
        if (activeLoading?.id == id) activeLoading = null
        if (persistentLoading?.id == id) persistentLoading = null
        active.get()?.takeIf { it.id == id }?.dismiss()
    }

    fun showPersistentLoading(handle: MessageHandle, text: String, onShown: (() -> Unit)?) {
        if (handle.dismissed.get() || text.isBlank()) return
        persistentLoading = PendingLoading(handle.id, text, SystemClock.uptimeMillis(), onShown)
        tryRestorePendingLoading()
    }

    fun updatePersistentLoading(id: Long, text: String) {
        val pending = persistentLoading?.takeIf { it.id == id } ?: return
        if (text.isBlank() || pending.text == text) return
        persistentLoading = pending.copy(text = text)
        active.get()?.takeIf { it.id == id }?.updateText(text)
    }

    fun show(
        requestedActivity: Activity?,
        type: MessageType,
        text: String,
        durationMs: Long,
        explicit: Dialog?,
        handle: MessageHandle,
        fragmentView: View? = null,
    ) {
        if (handle.dismissed.get() || text.isBlank()) return
        val now = SystemClock.uptimeMillis()
        val old = active.get()
        val canOverlay = PmOverlayRuntime.canDrawOverlays()
        val interactive = PmOverlayRuntime.isScreenInteractiveAndUnlocked()
        val inForeground = PmOverlayRuntime.isAppInForeground()

        // 严格校验未授悬浮窗时调用方 Activity 的有效性，避免后台/已退出宿主弹窗。
        val resolvedActivity = requestedActivity
            ?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: (foreground.get() ?: PmOverlayRuntime.currentForegroundActivity())
                ?.takeIf { !it.isFinishing && !it.isDestroyed }

        if (fragmentView != null && !fragmentView.isAttachedToWindow) return

        // Loading 仅限 App 内显示
        if (type == MessageType.LOADING) {
            if (old != null && type.priority < old.type.priority) return
            activeLoading = PendingLoading(handle.id, text, now)
            if (!inForeground || !interactive) return
            old?.remove()
            if (canOverlay && showAsSystemOverlay(resolvedActivity, explicit, handle.id, type, text, now, durationMs)) {
                return
            }
            val panelActivity = resolvedActivity ?: return
            if (foreground.get() !== panelActivity && PmOverlayRuntime.currentForegroundActivity() !== panelActivity) return
            showAsPanel(panelActivity, explicit, handle.id, type, text, now, durationMs, fragmentView)
            return
        }

        // 普通消息（INFO / SUCCESS / WARNING / ERROR）
        if (canOverlay) {
            if (!interactive) return
            if (old != null) {
                if (old.type == type && old.text == text && now - old.createdAt < 800) return
                if (type.priority < old.type.priority) return
                if (old.type == MessageType.LOADING) activeLoading = null
                old.remove()
            } else if (activeLoading != null && type.priority >= MessageType.LOADING.priority) {
                activeLoading = null
            }
            if (showAsSystemOverlay(resolvedActivity, explicit, handle.id, type, text, now, durationMs)) {
                return
            }
        }

        // 无悬浮窗权限或系统悬浮窗添加失败，回退现有 Activity/Dialog Panel 模式。
        val activity = resolvedActivity ?: return
        if (foreground.get() !== activity && PmOverlayRuntime.currentForegroundActivity() !== activity) return
        dialogs.removeAll { it.get()?.isShowing != true }
        val dialog = findHostDialog(activity, explicit)
        if (old != null) {
            if (old.activity === activity && old.dialog.get() === dialog && old.type == type && old.text == text && now - old.createdAt < 800) return
            if (type.priority < old.type.priority) return
            if (old.type == MessageType.LOADING) activeLoading = null
            old.remove()
        } else if (activeLoading != null && type.priority >= MessageType.LOADING.priority) {
            activeLoading = null
        }
        showAsPanel(activity, explicit, handle.id, type, text, now, durationMs, fragmentView)
    }

    private fun tryRestorePendingLoading() {
        val pending = activeLoading ?: persistentLoading ?: return
        if (active.get() != null) return
        if (!PmOverlayRuntime.isAppInForeground() || !PmOverlayRuntime.isScreenInteractiveAndUnlocked()) return
        val activity = (foreground.get() ?: PmOverlayRuntime.currentForegroundActivity())
            ?.takeIf { !it.isFinishing && !it.isDestroyed }
        val shownAsOverlay = PmOverlayRuntime.canDrawOverlays() &&
            showAsSystemOverlay(activity, null, pending.id, MessageType.LOADING, pending.text, pending.createdAt, 0L)
        val shown = shownAsOverlay || (activity != null &&
            showAsPanel(activity, null, pending.id, MessageType.LOADING, pending.text, pending.createdAt, 0L, null)
        )
        if (shown && pending.onShown != null) {
            persistentLoading = pending.copy(onShown = null)
            pending.onShown.invoke()
        }
    }

    private fun showAsSystemOverlay(
        activity: Activity?,
        explicit: Dialog?,
        id: Long,
        type: MessageType,
        text: String,
        createdAt: Long,
        durationMs: Long,
    ): Boolean {
        val context = runCatching { PmOverlayRuntime.createThemedOverlayContext() }.getOrNull() ?: return false
        val overlay = Overlay(
            context = context,
            initialActivity = activity,
            ownerDialog = explicit,
            initialHostView = activity?.window?.decorView,
            id = id,
            type = type,
            text = text,
            createdAt = createdAt,
            fragmentView = null,
            isSystemOverlay = true,
        )
        return if (overlay.attach(durationMs)) {
            active = WeakReference(overlay)
            true
        } else {
            false
        }
    }

    private fun showAsPanel(
        activity: Activity,
        explicit: Dialog?,
        id: Long,
        type: MessageType,
        text: String,
        createdAt: Long,
        durationMs: Long,
        fragmentView: View?,
    ): Boolean {
        dialogs.removeAll { it.get()?.isShowing != true }
        val dialog = findHostDialog(activity, explicit)
        val hostView = dialog?.window?.decorView ?: activity.window.decorView
        if (!hostView.isAttachedToWindow || hostView.windowToken == null) return false
        val overlay = Overlay(
            context = activity,
            initialActivity = activity,
            ownerDialog = dialog,
            initialHostView = hostView,
            id = id,
            type = type,
            text = text,
            createdAt = createdAt,
            fragmentView = fragmentView,
            isSystemOverlay = false,
        )
        return if (overlay.attach(durationMs)) {
            activity.window.decorView.setTag(R.id.pm_message_host, overlay)
            active = WeakReference(overlay)
            true
        } else {
            false
        }
    }

    private fun findHostDialog(activity: Activity, explicit: Dialog?): Dialog? =
        explicit?.takeIf {
            it.isShowing && it.window?.decorView?.isAttachedToWindow == true &&
                (it.ownerActivity === activity || findActivity(it.context) === activity)
        } ?: dialogs.asReversed().firstNotNullOfOrNull {
            it.get()?.takeIf { value -> value.ownerActivity === activity || findActivity(value.context) === activity }
        }

    private fun findActivity(context: Context): Activity? {
        var current = context
        while (current is android.content.ContextWrapper) {
            if (current is Activity) return current
            val base = current.baseContext
            if (base === current) break
            current = base
        }
        return current as? Activity
    }

    private class Overlay(
        private val context: Context,
        initialActivity: Activity?,
        ownerDialog: Dialog?,
        initialHostView: View?,
        val id: Long,
        val type: MessageType,
        text: String,
        val createdAt: Long,
        fragmentView: View?,
        val isSystemOverlay: Boolean,
    ) {
        val activity: Activity? get() = activityRef.get()
        private var activityRef = WeakReference(initialActivity)
        val dialog = WeakReference(ownerDialog)
        private var hostViewRef = WeakReference(initialHostView)
        private val fragmentView = WeakReference(fragmentView)
        private val manager = context.getSystemService(WindowManager::class.java)
        private val root = FrameLayout(context)
        private val capsule = LinearLayout(context)
        private val label = TextView(context)
        var text: String = text
            private set
        private val iconSize = if (type == MessageType.LOADING) 32 else 24
        private var loadingAnimation: PmLoadingAnimationView? = null
        private var removed = false
        private var exiting = false
        private var hostImeState: PmImeState? = null
        private var hostImeSubscription: PmImeSubscription? = null
        private val timeout = Runnable { dismiss() }
        private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { position() }
        private val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                if (!isSystemOverlay) remove()
            }
        }
        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()

        fun attach(duration: Long): Boolean {
            capsule.orientation = LinearLayout.HORIZONTAL
            capsule.gravity = Gravity.CENTER_VERTICAL
            capsule.setPadding(dp(20), dp(10), dp(20), dp(10))
            capsule.setBackgroundResource(R.drawable.bg_capsule_message)
            capsule.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            capsule.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            val icon = if (type == MessageType.LOADING) {
                (capsule.background.mutate() as GradientDrawable).setColor(
                    ContextCompat.getColor(context, R.color.pm_message_loading_surface),
                )
                capsule.elevation = dp(4).toFloat()
                createLoadingAnimation().also { loadingAnimation = it }
            } else {
                ImageView(context).apply {
                    setImageResource(type.icon)
                    imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, type.tint))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            }
            capsule.addView(icon, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)))
            label.apply {
                this.text = this@Overlay.text
                setTextColor(if (type == MessageType.LOADING) ContextCompat.getColor(context, R.color.pm_message_loading_text) else Color.WHITE)
                textSize = 14f
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            capsule.addView(
                label,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(8) },
            )
            root.addView(capsule, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val hostView = hostViewRef.get()
            val windowType = if (isSystemOverlay) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
            }
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                if (!isSystemOverlay) token = hostView?.windowToken
                gravity = Gravity.TOP or Gravity.START
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
                setTitle("PmMessage")
            }
            try {
                manager.addView(root, params)
            } catch (_: WindowManager.BadTokenException) {
                return false
            } catch (_: IllegalArgumentException) {
                return false
            } catch (_: SecurityException) {
                return false
            }
            loadingAnimation?.start()
            bindHostObservers(hostView)
            if (!isSystemOverlay) {
                fragmentView.get()?.addOnAttachStateChangeListener(detachListener)
            }
            root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
            ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets -> root.post { position() }; insets }
            root.post { position() }
            if (ValueAnimator.areAnimatorsEnabled()) {
                capsule.startAnimation(AnimationUtils.loadAnimation(context, R.anim.capsule_message_enter))
            }
            if (duration > 0) {
                val accessibility = context.getSystemService(AccessibilityManager::class.java)
                val adjusted = accessibility?.getRecommendedTimeoutMillis(
                    duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS,
                ) ?: 0
                main.postDelayed(timeout, maxOf(duration, adjusted.toLong()))
            }
            return true
        }

        fun rebindHostActivity(newActivity: Activity?) {
            if (!isSystemOverlay || removed) return
            unbindHostObservers()
            activityRef = WeakReference(newActivity)
            val newDialog = newActivity?.let { findHostDialog(it, null) }
            val newHostView = newDialog?.window?.decorView ?: newActivity?.window?.decorView
            hostViewRef = WeakReference(newHostView)
            bindHostObservers(newHostView)
            root.post { position() }
        }

        fun reposition() {
            if (!removed && root.isAttachedToWindow) root.post { position() }
        }

        fun updateText(message: String) {
            text = message
            label.text = message
            reposition()
        }

        private fun bindHostObservers(hostView: View?) {
            if (hostView == null) return
            hostView.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            if (!isSystemOverlay) {
                hostView.addOnAttachStateChangeListener(detachListener)
            }
            hostImeSubscription = findHostImeController(hostView)?.addStateListener { state ->
                hostImeState = state
                if (!removed && root.isAttachedToWindow) {
                    root.post { position() }
                }
            }
        }

        private fun unbindHostObservers() {
            hostImeSubscription?.dispose()
            hostImeSubscription = null
            hostImeState = null
            val oldHost = hostViewRef.get()
            if (oldHost != null) {
                if (oldHost.viewTreeObserver.isAlive) {
                    oldHost.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
                }
                if (!isSystemOverlay) {
                    oldHost.removeOnAttachStateChangeListener(detachListener)
                }
            }
        }

        private fun createLoadingAnimation(): PmLoadingAnimationView {
            // 胶囊的明暗与页面相反，动画和静态回退都按胶囊底色选资源。
            val config = Configuration(context.resources.configuration)
            val nightMask = Configuration.UI_MODE_NIGHT_MASK
            val animationNightMode = if ((config.uiMode and nightMask) == Configuration.UI_MODE_NIGHT_YES) {
                Configuration.UI_MODE_NIGHT_NO
            } else {
                Configuration.UI_MODE_NIGHT_YES
            }
            config.uiMode = (config.uiMode and nightMask.inv()) or animationNightMode
            val themedContext = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_Pm)
            return PmLoadingAnimationView(themedContext)
        }

        private fun position() {
            if (removed || !root.isAttachedToWindow) return
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            val rootInsets = ViewCompat.getRootWindowInsets(root)
            val sysBars = rootInsets?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val topInset = maxOf(
                sysBars?.top ?: 0,
                if (isSystemOverlay) PmOverlayRuntime.computeTopSafeInsetPx(manager, context) else 0,
            )
            val leftInset = sysBars?.left ?: 0
            val rightInset = sysBars?.right ?: 0
            val navBottom = maxOf(
                rootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0,
                hostImeState?.navBottomPx ?: 0,
            )
            val imeBottom = maxOf(
                rootInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0,
                hostImeState?.currentImePx ?: 0,
            )
            val usableHeight = PmImeInsetsPolicy.computeUsableWindowHeightPx(
                windowHeightPx = root.height,
                topInsetPx = topInset,
                navBottomPx = navBottom,
                imeBottomPx = imeBottom,
            )
            val bounds = Rect(
                location[0] + leftInset,
                location[1] + topInset,
                location[0] + root.width - rightInset,
                location[1] + topInset + usableHeight,
            )
            if (isSystemOverlay && PmOverlayRuntime.isAppInForeground()) {
                val decor = activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.window?.decorView
                if (decor != null && decor.isAttachedToWindow) {
                    val visible = Rect()
                    decor.getWindowVisibleDisplayFrame(visible)
                    if (!visible.isEmpty) bounds.intersect(visible)
                }
            } else if (!isSystemOverlay) {
                val decor = activityRef.get()?.window?.decorView
                if (decor != null) {
                    val visible = Rect()
                    decor.getWindowVisibleDisplayFrame(visible)
                    if (!visible.isEmpty && !bounds.intersect(visible)) return
                }
            }
            if (bounds.isEmpty) return
            val available = (bounds.width() - dp(48)).coerceAtLeast(1)
            val width = minOf(dp(300), available)
            val labelWidth = (width - dp(48 + iconSize)).coerceAtLeast(1)
            if (label.maxWidth != labelWidth) label.maxWidth = labelWidth
            capsule.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(bounds.height().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
            )
            val params = capsule.layoutParams as FrameLayout.LayoutParams
            val left = bounds.centerX() - location[0] - capsule.measuredWidth / 2
            val targetCenterY = bounds.top + (bounds.height() * 0.33f).toInt()
            val topOnScreen = (targetCenterY - capsule.measuredHeight / 2)
                .coerceIn(bounds.top, (bounds.bottom - capsule.measuredHeight).coerceAtLeast(bounds.top))
            val top = topOnScreen - location[1]
            if (params.width != capsule.measuredWidth || params.leftMargin != left || params.topMargin != top) {
                params.width = capsule.measuredWidth
                params.leftMargin = left
                params.topMargin = top
                capsule.layoutParams = params
            }
        }

        private fun findHostImeController(host: View): PmImeAnimationController? {
            PmImeAnimationController.find(host)?.let { return it }
            host.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.let { PmImeAnimationController.find(it) }
                ?.let { return it }
            val content = host.findViewById<ViewGroup>(android.R.id.content) ?: return null
            PmImeAnimationController.find(content)?.let { return it }
            for (index in 0 until content.childCount) {
                PmImeAnimationController.find(content.getChildAt(index))?.let { return it }
            }
            return null
        }

        fun dismiss() {
            if (removed || exiting) return
            exiting = true
            main.removeCallbacks(timeout)
            if (!ValueAnimator.areAnimatorsEnabled()) { remove(); return }
            capsule.clearAnimation()
            val animation = AnimationUtils.loadAnimation(context, R.anim.capsule_message_exit)
            animation.setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation?) = Unit
                override fun onAnimationRepeat(animation: Animation?) = Unit
                override fun onAnimationEnd(animation: Animation?) { remove() }
            })
            capsule.startAnimation(animation)
        }

        fun remove() {
            if (removed) return
            removed = true
            main.removeCallbacks(timeout)
            capsule.clearAnimation()
            loadingAnimation?.cancelAnimation()
            unbindHostObservers()
            ViewCompat.setOnApplyWindowInsetsListener(root, null)
            fragmentView.get()?.removeOnAttachStateChangeListener(detachListener)
            fragmentView.clear()
            if (!isSystemOverlay) {
                val decor = activityRef.get()?.window?.decorView
                if (decor?.getTag(R.id.pm_message_host) === this) {
                    decor.setTag(R.id.pm_message_host, null)
                }
            }
            if (active.get() === this) {
                active.clear()
                if (persistentLoading != null) main.post { tryRestorePendingLoading() }
            }
            try {
                manager.removeViewImmediate(root)
            } catch (_: IllegalArgumentException) {
                /* 窗口可能已随宿主移除。 */
            }
        }
    }
}
