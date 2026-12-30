package cn.partialy.pm.ui.navigation

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import java.util.ArrayList

/**
 * 管理 [cn.partialy.pm.activity.MainActivity] 内的二级 Fragment 页面栈与可插拔进退场动画。
 * - 从根 Tab 推入第一层时同步驱动底部 Chrome（底栏隐藏 + MiniPlayer 16dp 吸底）。
 * - 弹回根 Tab 时同步恢复底部 Chrome 与当前 Tab 的状态栏外观。
 */
internal class MainSecondaryPageNavigator(
    private val activity: FragmentActivity,
    private val fragmentManager: FragmentManager,
    private val container: FrameLayout,
    private val rootContentProvider: () -> View?,
    private val onChromeStateChanged: (
        pageProgress: Float,
        miniHideProgress: Float,
        rootTransitionSuppressesMini: Boolean,
    ) -> Unit,
    private val onStackStateChanged: (hasPages: Boolean) -> Unit,
    private val onFrameChanged: () -> Unit,
    private val onReturnedToRoot: () -> Unit,
    private val onMiniPlayerSuppressedAnimated: (Boolean) -> Unit = {},
) {
    private data class Entry(
        val tag: String,
        val routeTag: String,
        val spec: PmFragmentTransitionSpec,
        var miniPlayerSuppressed: Boolean = false,
    )

    private val entries = mutableListOf<Entry>()
    private var seq = 0
    private var activeAnimator: ValueAnimator? = null
    private var pendingFinishAction: (() -> Unit)? = null
    private var activeFrontView: View? = null
    private var activeBackView: View? = null
    private var activeSpec: PmFragmentTransitionSpec? = null
    private var transitionScrimView: View? = null
    private var pendingEnterFragment: Fragment? = null
    private var pendingEnterTrigger: (() -> Unit)? = null
    private var pendingEnterTimeoutRunnable: Runnable? = null
    private var pendingEnterStartRunnable: Runnable? = null
    private var activeEnterPage: PmSecondaryPageFragment? = null
    private var activeEnterAnimating: Boolean = false

    val hasPages: Boolean
        get() = entries.isNotEmpty()

    fun saveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SEQ, seq)
        outState.putStringArrayList(STATE_TAGS, ArrayList(entries.map { it.tag }))
        outState.putStringArrayList(STATE_ROUTE_TAGS, ArrayList(entries.map { it.routeTag }))
    }

    fun restoreInstanceState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        seq = savedInstanceState.getInt(STATE_SEQ, 0)
        val tags = savedInstanceState.getStringArrayList(STATE_TAGS).orEmpty()
        val routeTags = savedInstanceState.getStringArrayList(STATE_ROUTE_TAGS).orEmpty()
        entries.clear()
        tags.forEachIndexed { index, tag ->
            val fragment = fragmentManager.findFragmentByTag(tag) ?: return@forEachIndexed
            val routeTag = routeTags.getOrNull(index).orEmpty()
            val spec = PmFragmentTransitions.resolve(routeTag)
            val page = fragment as? PmSecondaryPageFragment
            entries.add(Entry(tag, routeTag, spec, page?.suppressSecondaryMiniPlayerOnEntry == true))
            val isTop = index == tags.lastIndex
            fragment.view?.visibility = if (isTop) View.VISIBLE else View.INVISIBLE
            page?.onSecondaryPageForegroundChanged(isTop)
        }
        if (entries.isNotEmpty()) {
            // 确保仅最后一项可见（防止中间 tag 缺失）
            entries.forEachIndexed { idx, entry ->
                val f = fragmentManager.findFragmentByTag(entry.tag) ?: return@forEachIndexed
                val isTop = idx == entries.lastIndex
                f.view?.visibility = if (isTop) View.VISIBLE else View.INVISIBLE
                (f as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(isTop)
            }
            container.visibility = View.VISIBLE
            onChromeStateChanged(1f, topHideProgress(), false)
            onStackStateChanged(true)
            onFrameChanged()
        } else {
            container.visibility = View.GONE
            onChromeStateChanged(0f, 0f, false)
            onStackStateChanged(false)
        }
    }

    fun push(
        fragment: Fragment,
        routeTag: String,
        transitionSpec: PmFragmentTransitionSpec? = null,
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed || fragmentManager.isStateSaved) {
            return false
        }
        finishActiveAnimationImmediately()

        val spec = PmFragmentTransitions.resolve(routeTag, transitionSpec)
        val fromRoot = entries.isEmpty()
        val prevSuppressed = entries.lastOrNull()?.miniPlayerSuppressed == true
        val previousTop = entries.lastOrNull()?.let { fragmentManager.findFragmentByTag(it.tag) }
        val backView = if (fromRoot) rootContentProvider() else previousTop?.view

        val tag = "sec_${++seq}_$routeTag"
        val args = fragment.arguments ?: Bundle()
        args.putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, true)
        fragment.arguments = args

        (previousTop as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)

        val wasContainerGone = container.visibility != View.VISIBLE
        container.visibility = View.VISIBLE
        fragmentManager.beginTransaction()
            .add(container.id, fragment, tag)
            .commitNow()

        val page = fragment as? PmSecondaryPageFragment
        val nextSuppressed = page?.suppressSecondaryMiniPlayerOnEntry == true
        val startHide = if (fromRoot) 0f else if (prevSuppressed) 1f else 0f
        val rootSuppress = fromRoot && nextSuppressed
        val newEntry = Entry(tag, routeTag, spec, nextSuppressed)
        entries.add(newEntry)
        onStackStateChanged(true)

        val frontView = fragment.requireView()
        val initialWidth = resolveContainerWidthPx()
        if (!ValueAnimator.areAnimatorsEnabled() || initialWidth <= 0) {
            spec.resetView(frontView)
            backView?.let {
                spec.resetView(it)
                if (!fromRoot) it.visibility = View.INVISIBLE
            }
            val endHideNow = if (newEntry.miniPlayerSuppressed) 1f else 0f
            onChromeStateChanged(1f, endHideNow, rootSuppress)
            page?.onSecondaryEnterTransitionStateChanged(false)
            page?.onSecondaryPageForegroundChanged(true)
            onFrameChanged()
            return true
        }

        // 放到屏幕右侧外并保持 VISIBLE，避免冷启动首次 layout 时在 x=0 闪现且允许首屏提前完成测量绘制
        val usesScrim = spec.resolveScrimAlpha(1f, isPush = true) > 0.001f ||
            spec.resolveScrimAlpha(0f, isPush = true) > 0.001f
        if (usesScrim) {
            attachScrimBelow(frontView, spec.resolveScrimAlpha(0f, isPush = true))
        }
        spec.applyFrame(frontView, backView, progress = 0f, isPush = true, containerWidthPx = initialWidth)
        frontView.visibility = View.VISIBLE

        val finalize: () -> Unit = {
            cancelPendingEnterRunnables()
            if (activeEnterAnimating) {
                activeEnterAnimating = false
                val enterPage = activeEnterPage
                activeEnterPage = null
                enterPage?.onSecondaryEnterTransitionStateChanged(false)
            } else {
                activeEnterPage = null
                page?.onSecondaryEnterTransitionStateChanged(false)
            }
            detachScrim()
            spec.resetView(frontView)
            frontView.visibility = View.VISIBLE
            backView?.let {
                spec.resetView(it)
                if (!fromRoot) it.visibility = View.INVISIBLE
            }
            val endHideNow = if (newEntry.miniPlayerSuppressed) 1f else 0f
            onChromeStateChanged(1f, endHideNow, rootSuppress)
            page?.onSecondaryPageForegroundChanged(true)
            onFrameChanged()
        }
        pendingFinishAction = finalize
        activeFrontView = frontView
        activeBackView = backView
        activeSpec = spec
        activeEnterPage = page

        var prewarmStarted = false
        val beginPrewarmAndStart: () -> Unit = {
            if (!prewarmStarted && pendingFinishAction === finalize) {
                prewarmStarted = true
                clearPendingEnterGate()
                frontView.invalidate()
                frontView.doOnPreDraw {
                    if (pendingFinishAction !== finalize) return@doOnPreDraw
                    val width = resolveContainerWidthPx()
                    if (width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
                        pendingFinishAction = null
                        clearActiveRefs()
                        finalize()
                        return@doOnPreDraw
                    }
                    spec.applyFrame(frontView, backView, progress = 0f, isPush = true, containerWidthPx = width)
                    frontView.visibility = View.VISIBLE
                    val initialEndHide = if (newEntry.miniPlayerSuppressed) 1f else 0f
                    if (fromRoot || startHide != initialEndHide) {
                        val initialEased = spec.resolveChromeProgress(0f, isPush = true)
                        val initialPageProgress = if (fromRoot) initialEased else 1f
                        val initialHideProgress = startHide + (initialEndHide - startHide) * initialEased
                        onChromeStateChanged(initialPageProgress, initialHideProgress, rootSuppress)
                    }

                    val startAnimator: () -> Unit = {
                        activeEnterPage = page
                        activeEnterAnimating = true
                        page?.onSecondaryEnterTransitionStateChanged(true)

                        var reanchored = false
                        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                            duration = spec.enterDurationMs.coerceAtLeast(1L)
                            if (spec.useLinearTime) {
                                interpolator = LinearInterpolator()
                            }
                            addUpdateListener { anim ->
                                val p = anim.animatedValue as Float
                                if (p > 0f && shouldReanchorFirstEnterFrame(p, reanchored)) {
                                    reanchored = true
                                    anim.currentPlayTime = FIRST_FRAME_REANCHOR_MS
                                    return@addUpdateListener
                                }
                                if (p > 0f) reanchored = true
                                spec.applyFrame(frontView, backView, p, isPush = true, containerWidthPx = width)
                                if (usesScrim) updateScrimAlpha(spec.resolveScrimAlpha(p, isPush = true))
                                val currentEndHide = if (newEntry.miniPlayerSuppressed) 1f else 0f
                                if (fromRoot || startHide != currentEndHide) {
                                    val eased = spec.resolveChromeProgress(p, isPush = true)
                                    val pageProgress = if (fromRoot) eased else 1f
                                    val hideProgress = startHide + (currentEndHide - startHide) * eased
                                    onChromeStateChanged(pageProgress, hideProgress, rootSuppress)
                                }
                                onFrameChanged()
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    if (activeAnimator === animation) {
                                        activeAnimator = null
                                        if (pendingFinishAction === finalize) {
                                            pendingFinishAction = null
                                            clearActiveRefs()
                                            finalize()
                                        }
                                    }
                                }
                            })
                        }
                        activeAnimator = animator
                        animator.start()
                    }

                    // 等待当前帧 RenderNode/DisplayList 提交完成后再起表；冷启动首次展示额外多等 1 帧离屏预热
                    var secondTask: Runnable? = null
                    var startTask: Runnable? = null
                    startTask = Runnable {
                        if (pendingFinishAction !== finalize || pendingEnterStartRunnable !== startTask) {
                            return@Runnable
                        }
                        pendingEnterStartRunnable = null
                        if (wasContainerGone) {
                            secondTask = Runnable {
                                if (pendingFinishAction !== finalize || pendingEnterStartRunnable !== secondTask) {
                                    return@Runnable
                                }
                                pendingEnterStartRunnable = null
                                startAnimator()
                            }
                            pendingEnterStartRunnable = secondTask
                            frontView.postOnAnimation(secondTask)
                        } else {
                            startAnimator()
                        }
                    }
                    pendingEnterStartRunnable = startTask
                    frontView.postOnAnimation(startTask)
                }
            }
        }

        val postponeMs = page?.enterTransitionPostponeTimeoutMs?.coerceAtLeast(0L) ?: 0L
        if (postponeMs > 0L && page?.isSecondaryEnterContentReady == false) {
            pendingEnterFragment = fragment
            pendingEnterTrigger = beginPrewarmAndStart
            val timeout = Runnable {
                if (pendingEnterFragment === fragment) {
                    beginPrewarmAndStart()
                }
            }
            pendingEnterTimeoutRunnable = timeout
            frontView.postDelayed(timeout, postponeMs)
        } else {
            beginPrewarmAndStart()
        }
        return true
    }

    fun notifyEnterContentReady(fragment: Fragment) {
        if (pendingEnterFragment !== fragment) return
        val trigger = pendingEnterTrigger
        clearPendingEnterGate()
        trigger?.invoke()
    }

    fun pop(animated: Boolean = true): Boolean {
        if (entries.isEmpty()) return false
        finishActiveAnimationImmediately()
        val topEntry = entries.lastOrNull() ?: return false
        return popTopInternal(topEntry, animated)
    }

    fun setMiniPlayerSuppressed(fragment: Fragment, suppressed: Boolean) {
        val index = entries.indexOfFirst { fragmentManager.findFragmentByTag(it.tag) === fragment }
        if (index < 0) return
        val entry = entries[index]
        if (entry.miniPlayerSuppressed == suppressed) return
        entry.miniPlayerSuppressed = suppressed
        if (index == entries.lastIndex) {
            onMiniPlayerSuppressedAnimated(suppressed)
        }
    }

    private fun topHideProgress(): Float = if (entries.lastOrNull()?.miniPlayerSuppressed == true) 1f else 0f

    fun close(fragment: Fragment, animated: Boolean = true) {
        val index = entries.indexOfFirst { fragmentManager.findFragmentByTag(it.tag) === fragment }
        if (index < 0) return
        if (index != entries.lastIndex) {
            val entry = entries.removeAt(index)
            val target = fragmentManager.findFragmentByTag(entry.tag)
            if (target != null && !fragmentManager.isStateSaved) {
                fragmentManager.beginTransaction().remove(target).commitNowAllowingStateLoss()
            }
            onChromeStateChanged(if (entries.isNotEmpty()) 1f else 0f, topHideProgress(), false)
            onStackStateChanged(entries.isNotEmpty())
            return
        }
        pop(animated = animated)
    }

    fun handleBackPressed(): Boolean {
        if (entries.isEmpty()) return false
        val topFragment = entries.lastOrNull()?.let { fragmentManager.findFragmentByTag(it.tag) }
        if ((topFragment as? PmSecondaryPageFragment)?.onSecondaryBackPressed() == true) {
            return true
        }
        return pop(animated = true)
    }

    fun clearAll() {
        finishActiveAnimationImmediately()
        if (entries.isEmpty()) {
            container.visibility = View.GONE
            onStackStateChanged(false)
            return
        }
        val toRemove = entries.mapNotNull { fragmentManager.findFragmentByTag(it.tag) }
        entries.clear()
        if (!fragmentManager.isStateSaved && toRemove.isNotEmpty()) {
            val tx = fragmentManager.beginTransaction()
            toRemove.forEach {
                (it as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)
                tx.remove(it)
            }
            tx.commitNowAllowingStateLoss()
        }
        rootContentProvider()?.let {
            PmFragmentTransitions.defaultSpec.resetView(it)
            HyperOsSpringSlideTransitionSpec.resetView(it)
        }
        detachScrim()
        container.visibility = View.GONE
        onChromeStateChanged(0f, 0f, false)
        onStackStateChanged(false)
        onReturnedToRoot()
        onFrameChanged()
    }

    fun release() {
        cancelPendingEnterRunnables()
        activeAnimator?.cancel()
        activeAnimator = null
        pendingFinishAction = null
        activeEnterAnimating = false
        activeEnterPage = null
        detachScrim()
        clearActiveRefs()
    }

    private fun popTopInternal(topEntry: Entry, animated: Boolean): Boolean {
        val topFragment = fragmentManager.findFragmentByTag(topEntry.tag)
        val toRoot = entries.size == 1
        val backFragment = if (!toRoot) {
            fragmentManager.findFragmentByTag(entries[entries.lastIndex - 1].tag)
        } else {
            null
        }
        val frontView = topFragment?.view
        val backView = if (toRoot) rootContentProvider() else backFragment?.view
        val spec = topEntry.spec

        val backEntry = if (!toRoot) entries.getOrNull(entries.lastIndex - 1) else null
        val fromSuppressed = topEntry.miniPlayerSuppressed
        val startHide = if (fromSuppressed) 1f else 0f
        val rootSuppress = toRoot && fromSuppressed

        (topFragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)
        backView?.visibility = View.VISIBLE

        val finalize: () -> Unit = {
            detachScrim()
            frontView?.let(spec::resetView)
            backView?.let(spec::resetView)
            entries.remove(topEntry)
            if (topFragment != null && !fragmentManager.isStateSaved) {
                fragmentManager.beginTransaction().remove(topFragment).commitNowAllowingStateLoss()
            }
            if (entries.isEmpty()) {
                container.visibility = View.GONE
                onChromeStateChanged(0f, 0f, false)
                onStackStateChanged(false)
                onReturnedToRoot()
            } else {
                val endHideNow = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
                onChromeStateChanged(1f, endHideNow, false)
                (backFragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(true)
            }
            onFrameChanged()
        }

        val width = resolveContainerWidthPx()
        if (!animated || !ValueAnimator.areAnimatorsEnabled() || frontView == null || width <= 0) {
            finalize()
            return true
        }

        pendingFinishAction = finalize
        activeFrontView = frontView
        activeBackView = backView
        activeSpec = spec

        val usesScrim = spec.resolveScrimAlpha(1f, isPush = false) > 0.001f ||
            spec.resolveScrimAlpha(0f, isPush = false) > 0.001f
        if (usesScrim) {
            attachScrimBelow(frontView, spec.resolveScrimAlpha(1f, isPush = false))
        }
        spec.applyFrame(frontView, backView, progress = 1f, isPush = false, containerWidthPx = width)
        val initialEndHide = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
        if (toRoot || startHide != initialEndHide) {
            val initialEased = spec.resolveChromeProgress(1f, isPush = false)
            onChromeStateChanged(
                if (toRoot) initialEased else 1f,
                initialEndHide + (startHide - initialEndHide) * initialEased,
                rootSuppress,
            )
        }

        val animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = spec.exitDurationMs.coerceAtLeast(1L)
            if (spec.useLinearTime) {
                interpolator = LinearInterpolator()
            }
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                spec.applyFrame(frontView, backView, p, isPush = false, containerWidthPx = width)
                if (usesScrim) updateScrimAlpha(spec.resolveScrimAlpha(p, isPush = false))
                val currentEndHide = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
                if (toRoot || startHide != currentEndHide) {
                    val eased = spec.resolveChromeProgress(p, isPush = false)
                    val pageProgress = if (toRoot) eased else 1f
                    val hideProgress = currentEndHide + (startHide - currentEndHide) * eased
                    onChromeStateChanged(pageProgress, hideProgress, rootSuppress)
                }
                onFrameChanged()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimator === animation) {
                        activeAnimator = null
                        if (pendingFinishAction === finalize) {
                            pendingFinishAction = null
                            clearActiveRefs()
                            finalize()
                        }
                    }
                }
            })
        }
        activeAnimator = animator
        animator.start()
        return true
    }

    private fun finishActiveAnimationImmediately() {
        cancelPendingEnterRunnables()
        val action = pendingFinishAction
        pendingFinishAction = null
        val anim = activeAnimator
        activeAnimator = null
        anim?.cancel()
        detachScrim()
        val front = activeFrontView
        val back = activeBackView
        val spec = activeSpec
        clearActiveRefs()
        if (spec != null) {
            front?.let(spec::resetView)
            back?.let(spec::resetView)
        }
        action?.invoke()
    }

    private fun clearPendingEnterGate() {
        val timeout = pendingEnterTimeoutRunnable
        pendingEnterTimeoutRunnable = null
        if (timeout != null) {
            activeFrontView?.removeCallbacks(timeout)
        }
        pendingEnterFragment = null
        pendingEnterTrigger = null
    }

    private fun cancelPendingEnterRunnables() {
        clearPendingEnterGate()
        val start = pendingEnterStartRunnable
        pendingEnterStartRunnable = null
        if (start != null) {
            activeFrontView?.removeCallbacks(start)
        }
    }

    private fun attachScrimBelow(frontView: View, initialAlpha: Float) {
        val scrim = transitionScrimView ?: View(activity).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also { transitionScrimView = it }
        (scrim.parent as? ViewGroup)?.removeView(scrim)
        val frontIndex = container.indexOfChild(frontView)
        if (frontIndex >= 0) {
            container.addView(
                scrim,
                frontIndex,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            scrim.alpha = initialAlpha.coerceIn(0f, 1f)
            scrim.visibility = View.VISIBLE
        }
    }

    private fun updateScrimAlpha(alpha: Float) {
        transitionScrimView?.alpha = alpha.coerceIn(0f, 1f)
    }

    private fun detachScrim() {
        val scrim = transitionScrimView ?: return
        scrim.alpha = 0f
        (scrim.parent as? ViewGroup)?.removeView(scrim)
    }

    private fun resolveContainerWidthPx(): Int =
        container.width.takeIf { it > 0 }
            ?: (container.parent as? View)?.width?.takeIf { it > 0 }
            ?: activity.resources.displayMetrics.widthPixels

    private fun clearActiveRefs() {
        activeFrontView = null
        activeBackView = null
        activeSpec = null
    }

    internal companion object {
        const val STATE_SEQ = "cn.partialy.pm.state.SECONDARY_SEQ"
        const val STATE_TAGS = "cn.partialy.pm.state.SECONDARY_TAGS"
        const val STATE_ROUTE_TAGS = "cn.partialy.pm.state.SECONDARY_ROUTE_TAGS"
        const val FIRST_FRAME_REANCHOR_THRESHOLD = 0.12f
        const val FIRST_FRAME_REANCHOR_MS = 8L

        internal fun shouldReanchorFirstEnterFrame(
            rawProgress: Float,
            alreadyReanchored: Boolean,
        ): Boolean = !alreadyReanchored && rawProgress > FIRST_FRAME_REANCHOR_THRESHOLD
    }
}
