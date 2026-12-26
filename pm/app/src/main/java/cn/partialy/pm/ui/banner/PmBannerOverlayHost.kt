package cn.partialy.pm.ui.banner

import android.animation.ValueAnimator
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import java.lang.ref.WeakReference

/**
 * 进程级悬浮窗通知卡片宿主（TYPE_APPLICATION_OVERLAY）：
 * - 跨 Activity 切换与 Dialog/BottomSheet 保持稳定展示，且支持在 App 外弹出；
 * - 仅包裹顶部卡片区域（WRAP_CONTENT），下方全屏触摸 100% 透传；
 * - 息屏/锁屏时自动隐藏（临时卡片结束，常驻卡片等待解锁恢复）。
 */
internal object PmBannerOverlayHost {
    private class Entry(
        var spec: BannerSpec,
        var click: (() -> Unit)?,
        var dismissed: ((BannerDismissReason) -> Unit)?,
    ) {
        var remaining = spec.durationMs
        var closed = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private val queue = BannerQueue<Entry> { it.spec }

    private var initialized = false
    private var current: Entry? = null
    private var windowManager: WindowManager? = null
    private var windowRoot: FrameLayout? = null
    private var card: PmBannerCard? = null
    private var entering = false
    private var exiting = false
    private var touching = false
    private var startedAt: Long? = null
    private val timeout = Runnable { current?.let { close(it, BannerDismissReason.TIMEOUT) } }

    private val runtimeListener = object : PmOverlayRuntime.Listener {
        override fun onScreenInteractiveChanged(interactiveAndUnlocked: Boolean) {
            if (!interactiveAndUnlocked) {
                freeze()
                val active = current
                detach()
                if (active != null && active.spec.durationMs != null) {
                    notifyClosed(active, BannerDismissReason.PROGRAMMATIC)
                    current = null
                }
                exiting = false
            } else {
                reconsider()
                schedule()
            }
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            updateSafePadding()
        }
    }

    fun init(application: Application) {
        if (initialized) return
        initialized = true
        PmOverlayRuntime.init(application)
        PmOverlayRuntime.addListener(runtimeListener)
        windowManager = application.getSystemService(WindowManager::class.java)
    }

    /**
     * 返回 null 表示当前无法通过悬浮窗展示（如 addView 抛异常），调用方可无缝降级到 Activity/Dialog 宿主。
     */
    fun show(
        spec: BannerSpec,
        click: (() -> Unit)?,
        dismissed: ((BannerDismissReason) -> Unit)?,
    ): BannerHandle? {
        if (!PmOverlayRuntime.canDrawOverlays()) return null
        val interactive = PmOverlayRuntime.isScreenInteractiveAndUnlocked()
        if (!interactive && spec.durationMs != null) {
            // 锁屏期间不堆积有限时长的临时卡片，避免解锁瞬间连弹旧通知。
            return ClosedHandle
        }

        val previous = current?.takeIf { it.spec.id == spec.id && !it.closed } ?: queue.find(spec.id)
        val entry = previous ?: Entry(spec, click, dismissed)
        if (previous != null) {
            entry.click = click
            entry.dismissed = dismissed
            update(entry, spec)
        } else {
            queue.add(entry)
            if (!reconsider()) {
                queue.remove(entry.spec.id)
                return null
            }
        }
        val weak = WeakReference(this)
        return object : BannerHandle {
            override fun update(spec: BannerSpec) { weak.get()?.update(entry, spec) }
            override fun dismiss() { weak.get()?.close(entry, BannerDismissReason.PROGRAMMATIC) }
            override fun isShowing(): Boolean = weak.get()?.let { it.current === entry && it.card != null && !entry.closed } == true
        }
    }

    private fun update(entry: Entry, spec: BannerSpec) {
        if (entry.closed || spec.id != entry.spec.id) return
        if (current === entry) freeze()
        entry.spec = spec
        entry.remaining = spec.durationMs
        if (current === entry) {
            card?.bind(spec, entry.click != null)
            schedule()
        }
        reconsider()
    }

    private fun reconsider(): Boolean {
        if (exiting || entering || touching) return true
        if (!PmOverlayRuntime.isScreenInteractiveAndUnlocked()) return true
        val active = current
        if (active == null) {
            val next = queue.next() ?: return true
            current = next
            return if (tryAttach()) {
                true
            } else {
                current = null
                false
            }
        }
        if (card == null) {
            return tryAttach()
        }
        val next = queue.preempting(active.spec) ?: return true
        freeze()
        queue.suspendEntry(active)
        detach()
        current = next
        return tryAttach()
    }

    private fun tryAttach(): Boolean {
        val entry = current ?: return true
        if (card != null || entry.closed) return true
        if (!PmOverlayRuntime.isScreenInteractiveAndUnlocked()) return true
        val wm = windowManager ?: return false
        val context = runCatching { PmOverlayRuntime.createThemedOverlayContext() }.getOrNull() ?: return false
        val topPadding = computeTopPadding(wm, context)
        val horizontalMargin = dp(context, 12)
        val bottomPadding = dp(context, 14)

        val overlayRoot = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(horizontalMargin, topPadding, horizontalMargin, bottomPadding)
        }
        val bannerCard: PmBannerCard = if (entry.spec.imMessage != null) {
            ImMessageBannerView(context)
        } else {
            PmNotificationBannerView(context)
        }
        bannerCard.setOverlayMode(true)
        val cardView = bannerCard.asView
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        )
        overlayRoot.addView(cardView, lp)

        val windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
            setTitle("PmNotificationBanner")
        }

        val added = try {
            wm.addView(overlayRoot, windowParams)
            true
        } catch (_: WindowManager.BadTokenException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!added) {
            bannerCard.release()
            return false
        }

        windowRoot = overlayRoot
        card = bannerCard
        bannerCard.bind(entry.spec, entry.click != null)
        bannerCard.onActivate = {
            if (current === entry && !entry.closed && !exiting) {
                val action = entry.click
                if (entry.spec.dismissOnClick) close(entry, BannerDismissReason.CLICK)
                action?.invoke()
            }
        }
        bannerCard.onSwipe = {
            if (current === entry) close(entry, BannerDismissReason.SWIPE)
        }
        bannerCard.onTouching = { value ->
            touching = value
            if (value) freeze() else { schedule(); reconsider() }
        }

        entering = true
        cardView.isEnabled = false
        cardView.alpha = 0f
        cardView.post {
            if (card !== bannerCard || exiting) return@post
            cardView.translationY = -(cardView.height + topPadding + dp(context, 12)).toFloat()
            if (ValueAnimator.areAnimatorsEnabled()) {
                cardView.alpha = 1f
                cardView.animate()
                    .translationY(0f)
                    .setDuration(320)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { entered(bannerCard) }
                    .start()
            } else {
                cardView.alpha = 1f
                cardView.translationY = 0f
                entered(bannerCard)
            }
        }
        return true
    }

    private fun entered(bannerCard: PmBannerCard) {
        if (card !== bannerCard || exiting) return
        entering = false
        bannerCard.asView.isEnabled = true
        schedule()
        reconsider()
    }

    private fun freeze() {
        handler.removeCallbacks(timeout)
        startedAt?.let { start ->
            current?.let { entry ->
                entry.remaining = entry.remaining?.let { ms ->
                    (ms - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0)
                }
            }
        }
        startedAt = null
    }

    private fun schedule() {
        if (entering || exiting || touching || card == null || startedAt != null) return
        val ms = current?.remaining ?: return
        startedAt = SystemClock.elapsedRealtime()
        handler.postDelayed(timeout, ms)
    }

    private fun close(entry: Entry, reason: BannerDismissReason) {
        if (entry.closed) return
        if (entry !== current) {
            queue.remove(entry.spec.id)
            notifyClosed(entry, reason)
            return
        }
        freeze()
        exiting = true
        entering = false
        touching = false
        val activeCard = card
        val root = windowRoot
        notifyClosed(entry, reason)
        if (activeCard == null || root == null || !ValueAnimator.areAnimatorsEnabled()) {
            finishExit()
        } else {
            val cardView = activeCard.asView
            cardView.isEnabled = false
            cardView.animate().cancel()
            val offset = (cardView.height + root.paddingTop + dp(root.context, 12)).toFloat()
            cardView.animate()
                .translationY(-offset)
                .setDuration(240)
                .withEndAction { if (card === activeCard && exiting) finishExit() }
                .start()
        }
    }

    private fun notifyClosed(entry: Entry, reason: BannerDismissReason) {
        if (entry.closed) return
        entry.closed = true
        val callback = entry.dismissed
        entry.click = null
        entry.dismissed = null
        callback?.invoke(reason)
    }

    private fun finishExit() {
        detach()
        current = null
        exiting = false
        reconsider()
    }

    private fun detach() {
        val oldCard = card
        val oldRoot = windowRoot
        card = null
        windowRoot = null
        oldCard?.release()
        if (oldRoot != null) {
            runCatching { windowManager?.removeViewImmediate(oldRoot) }
        }
        entering = false
        touching = false
    }

    private fun updateSafePadding() {
        val root = windowRoot ?: return
        val wm = windowManager ?: return
        val context = root.context
        val horizontalMargin = dp(context, 12)
        val topPadding = computeTopPadding(wm, context)
        val bottomPadding = dp(context, 14)
        root.setPadding(horizontalMargin, topPadding, horizontalMargin, bottomPadding)
    }

    private fun computeTopPadding(wm: WindowManager, context: Context): Int =
        PmOverlayRuntime.computeTopSafeInsetPx(wm, context) + dp(context, 8)

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + .5f).toInt()

    private object ClosedHandle : BannerHandle {
        override fun update(spec: BannerSpec) = Unit
        override fun dismiss() = Unit
        override fun isShowing() = false
    }
}
