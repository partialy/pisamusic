package cn.partialy.pm.ui.banner

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.lang.ref.WeakReference

internal class PmNotificationBannerHost(
    private val activity: ComponentActivity,
    private val contentRootProvider: () -> FrameLayout? = { activity.findViewById(android.R.id.content) },
) {
    private class Entry(var spec: BannerSpec, var click: (() -> Unit)?, var dismissed: ((BannerDismissReason) -> Unit)?) {
        var remaining = spec.durationMs
        var closed = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private val queue = BannerQueue<Entry> { it.spec }
    private var current: Entry? = null
    private var root: FrameLayout? = null
    private var view: PmBannerCard? = null
    private var resumed = false
    private var destroyed = false
    private var entering = false
    private var exiting = false
    private var touching = false
    private var startedAt: Long? = null
    private val timeout = Runnable { current?.let { close(it, BannerDismissReason.TIMEOUT) } }

    fun show(spec: BannerSpec, click: (() -> Unit)?, dismissed: ((BannerDismissReason) -> Unit)?): BannerHandle {
        val previous = current?.takeIf { it.spec.id == spec.id && !it.closed } ?: queue.find(spec.id)
        val entry = previous ?: Entry(spec, click, dismissed)
        if (previous != null) {
            entry.click = click
            entry.dismissed = dismissed
            update(entry, spec)
        } else if (!destroyed) {
            queue.add(entry)
            reconsider()
        }
        val weak = WeakReference(this)
        return object : BannerHandle {
            override fun update(spec: BannerSpec) { weak.get()?.update(entry, spec) }
            override fun dismiss() { weak.get()?.close(entry, BannerDismissReason.PROGRAMMATIC) }
            override fun isShowing(): Boolean = weak.get()?.let { it.current === entry && it.view != null && !entry.closed } == true
        }
    }

    fun resume() {
        if (destroyed) return
        resumed = true
        view?.setSamplingEnabled(true)
        if (current != null && view == null) attach()
        reconsider()
        schedule()
    }

    fun pause() {
        resumed = false
        freeze()
        view?.setSamplingEnabled(false)
    }

    fun stop() {
        freeze()
        if (exiting) finishExit() else detach()
    }

    fun destroy() {
        destroyed = true
        freeze()
        detach()
        val entries = listOfNotNull(current) + queue.drain()
        current = null
        entries.forEach { notifyClosed(it, BannerDismissReason.HOST_DESTROYED) }
    }

    private fun update(entry: Entry, spec: BannerSpec) {
        if (destroyed || entry.closed || spec.id != entry.spec.id) return
        if (current === entry) freeze()
        entry.spec = spec
        entry.remaining = spec.durationMs
        if (current === entry) {
            view?.bind(spec, entry.click != null)
            schedule()
        }
        reconsider()
    }

    private fun reconsider() {
        if (!resumed || destroyed || exiting || entering || touching) return
        val active = current
        if (active == null) {
            current = queue.next()
            attach()
            return
        }
        if (view == null) { attach(); return }
        val next = queue.preempting(active.spec) ?: return
        freeze()
        queue.suspendEntry(active)
        detach()
        current = next
        attach()
    }

    private fun attach() {
        val entry = current ?: return
        if (!resumed || destroyed || view != null || entry.closed) return
        val source = contentRootProvider() ?: return
        val overlay = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val card: PmBannerCard = if (entry.spec.imMessage != null) {
            ImMessageBannerView(activity)
        } else {
            PmNotificationBannerView(activity)
        }
        val cardView = card.asView
        val margin = dp(12)
        val lp = FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = margin
            rightMargin = margin
            topMargin = dp(8)
        }
        root = overlay
        view = card
        source.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(cardView, lp)
        overlay.bringToFront()
        fun position(insets: WindowInsetsCompat?) {
            val safe = insets?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            val loc = IntArray(2)
            overlay.getLocationInWindow(loc)
            val params = cardView.layoutParams as FrameLayout.LayoutParams
            params.topMargin = ((safe?.top ?: 0) - loc[1]).coerceAtLeast(0) + dp(8)
            params.leftMargin = ((safe?.left ?: 0) - loc[0]).coerceAtLeast(0) + margin
            params.rightMargin = (safe?.right ?: 0) + margin
            cardView.layoutParams = params
        }
        ViewCompat.setOnApplyWindowInsetsListener(overlay) { _, insets -> position(insets); insets }
        position(ViewCompat.getRootWindowInsets(source))
        ViewCompat.requestApplyInsets(overlay)
        card.bind(entry.spec, entry.click != null)
        card.bindBackdrop(source, overlay)
        card.onActivate = {
            if (current === entry && !entry.closed && !exiting) {
                val action = entry.click
                if (entry.spec.dismissOnClick) close(entry, BannerDismissReason.CLICK)
                action?.invoke()
            }
        }
        card.onSwipe = { if (current === entry) close(entry, BannerDismissReason.SWIPE) }
        card.onTouching = { value ->
            touching = value
            if (value) freeze() else { schedule(); reconsider() }
        }
        entering = true
        cardView.isEnabled = false
        cardView.alpha = 0f
        cardView.post {
            if (view !== card || destroyed || exiting) return@post
            cardView.translationY = -(cardView.height + lp.topMargin + dp(12)).toFloat()
            card.syncSamplingPosition()
            if (ValueAnimator.areAnimatorsEnabled()) {
                cardView.alpha = 1f
                cardView.animate().translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator())
                    .setUpdateListener { card.syncSamplingPosition() }
                    .withEndAction { entered(card) }.start()
            } else {
                cardView.alpha = 1f
                cardView.translationY = 0f
                entered(card)
            }
        }
    }

    private fun entered(card: PmBannerCard) {
        if (view !== card || exiting) return
        entering = false
        card.asView.isEnabled = true
        card.syncSamplingPosition()
        schedule()
        reconsider()
    }

    private fun freeze() {
        handler.removeCallbacks(timeout)
        startedAt?.let { start ->
            current?.let { it.remaining = it.remaining?.let { ms -> (ms - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0) } }
        }
        startedAt = null
    }

    private fun schedule() {
        if (!resumed || entering || exiting || touching || view == null || startedAt != null) return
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
        val card = view
        notifyClosed(entry, reason)
        if (card == null || !resumed || !ValueAnimator.areAnimatorsEnabled()) {
            finishExit()
        } else {
            val cardView = card.asView
            cardView.isEnabled = false
            cardView.animate().cancel()
            val top = (cardView.layoutParams as FrameLayout.LayoutParams).topMargin
            cardView.animate().translationY(-(cardView.height + top + dp(12)).toFloat()).setDuration(240)
                .setUpdateListener { card.syncSamplingPosition() }
                .withEndAction { if (view === card && exiting) finishExit() }.start()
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
        val old = view
        view = null
        old?.release()
        root?.let { (it.parent as? FrameLayout)?.removeView(it) }
        root = null
        entering = false
        touching = false
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density + .5f).toInt()
}
