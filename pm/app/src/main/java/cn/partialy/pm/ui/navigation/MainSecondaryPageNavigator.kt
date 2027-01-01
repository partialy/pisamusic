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
 * 管理 [cn.partialy.pm.activity.MainActivity] 内的二级 Fragment 页面栈与可插拔进退场动画：
 * - 手机/竖屏模式：全屏入栈，从根 Tab 推入首层时同步驱动底部 Chrome（底栏隐藏 + MiniPlayer 16dp 吸底）；
 * - 大屏横屏模式（[isTabletDrawerMode] = true）：在导航栏与 MiniPlayer 之下的右侧圆角抽屉内托管页面栈，
 *   外层抽屉滑动与淡遮罩统一采用 [HyperOsSpringSlideTransitionSpec] 物理弹簧曲线，抽屉内后续深跳继续叠加 Fragment。
 */
internal class MainSecondaryPageNavigator(
    private val activity: FragmentActivity,
    private val fragmentManager: FragmentManager,
    private val overlayContainer: FrameLayout,
    private val drawerScrimView: View,
    private val drawerHostView: TabletSecondaryDrawerHostView,
    private val container: FrameLayout,
    private val isTabletDrawerMode: Boolean,
    private val rootContentProvider: () -> View?,
    private val onChromeStateChanged: (
        pageProgress: Float,
        miniHideProgress: Float,
        rootTransitionSuppressesMini: Boolean,
    ) -> Unit,
    private val onStackStateChanged: (hasPages: Boolean) -> Unit,
    private val onFrameChanged: () -> Unit,
    private val onReturnedToRoot: () -> Unit,
    private val onMiniPlayerSuppressedAnimated: (Boolean) -> Unit,
    private val onBeginMiniPlayerTransition: () -> Float,
    private val onTabletDrawerProgressChanged: ((Float) -> Unit)? = null,
    private val hostedInMain: Boolean = true,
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
    private var isDismissingToRoot: Boolean = false
    private var exitingEntry: Entry? = null
    private val restoredViewVisibility = mutableMapOf<String, Int>()
    private val restoredViewCallback = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(fm: FragmentManager, fragment: Fragment, view: View, state: Bundle?) {
            val tag = fragment.tag ?: return
            val visibility = restoredViewVisibility.remove(tag) ?: return
            view.visibility = visibility
            (fragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(visibility == View.VISIBLE)
            if (restoredViewVisibility.isEmpty()) fm.unregisterFragmentLifecycleCallbacks(this)
        }
    }

    val hasPages: Boolean
        get() = entries.isNotEmpty() && !isDismissingToRoot

    val topPage: Fragment?
        get() = entries.lastOrNull()?.let { fragmentManager.findFragmentByTag(it.tag) }

    init {
        drawerHostView.setDrawerMode(isTabletDrawerMode)
        if (isTabletDrawerMode) {
            drawerScrimView.setOnClickListener {
                if (hasPages) clearAll(animated = true)
            }
            drawerHostView.swipeEnabledProvider = {
                hasPages && activeAnimator == null && !isDismissingToRoot
            }
            drawerHostView.onDragProgress = { progress ->
                val clamped = progress.coerceIn(0f, 1f)
                drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA * (1f - clamped)
                notifyTabletDrawerProgress(1f - clamped)
                onFrameChanged()
            }
            drawerHostView.onDismissRequested = {
                if (!clearAll(animated = true)) animateTabletDrawerSettleBack()
            }
            drawerHostView.onCancelDrag = {
                animateTabletDrawerSettleBack()
            }
        } else {
            drawerScrimView.setOnClickListener(null)
            drawerScrimView.visibility = View.GONE
            drawerScrimView.alpha = 0f
            drawerHostView.swipeEnabledProvider = { false }
            drawerHostView.onDragProgress = null
            drawerHostView.onDismissRequested = null
            drawerHostView.onCancelDrag = null
        }
    }

    fun saveInstanceState(outState: Bundle) {
        val retained = if (isDismissingToRoot) emptyList() else entries.filter { it !== exitingEntry }
        outState.putInt(STATE_SEQ, seq)
        outState.putStringArrayList(STATE_TAGS, ArrayList(retained.map { it.tag }))
        outState.putStringArrayList(STATE_ROUTE_TAGS, ArrayList(retained.map { it.routeTag }))
    }

    fun restoreInstanceState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        seq = savedInstanceState.getInt(STATE_SEQ, 0)
        val tags = savedInstanceState.getStringArrayList(STATE_TAGS).orEmpty()
        val routeTags = savedInstanceState.getStringArrayList(STATE_ROUTE_TAGS).orEmpty()
        entries.clear()
        val restored = tags.mapIndexedNotNull { index, tag ->
            val fragment = fragmentManager.findFragmentByTag(tag) ?: return@mapIndexedNotNull null
            val route = routeTags.getOrNull(index).orEmpty()
            val suppress = (fragment as? PmSecondaryPageFragment)?.suppressSecondaryMiniPlayerOnEntry == true
            entries.add(Entry(tag, route, PmFragmentTransitions.resolve(route), suppress))
            fragment
        }
        // 退场中的页面可能还在 FragmentManager 的快照中，但已经不属于保存的页面栈。
        val stale = fragmentManager.fragments.filter { it.id == container.id && it !in restored }
        if (stale.isNotEmpty()) {
            val transaction = fragmentManager.beginTransaction()
            stale.forEach(transaction::remove)
            transaction.commitNow()
        }
        restoredViewVisibility.clear()
        restored.forEachIndexed { index, fragment ->
            val isTop = index == restored.lastIndex
            val visibility = if (isTop) View.VISIBLE else View.INVISIBLE
            val view = fragment.view
            if (view == null) {
                fragment.tag?.let { restoredViewVisibility[it] = visibility }
            } else {
                view.visibility = visibility
                (fragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(isTop)
            }
        }
        if (restoredViewVisibility.isNotEmpty()) {
            fragmentManager.registerFragmentLifecycleCallbacks(restoredViewCallback, false)
        }
        if (entries.isEmpty()) {
            hideOverlayAndContainer()
            onChromeStateChanged(0f, 0f, false)
            onStackStateChanged(false)
            return
        }
        overlayContainer.visibility = View.VISIBLE
        container.visibility = View.VISIBLE
        if (isTabletDrawerMode) {
            drawerScrimView.visibility = View.VISIBLE
            drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA
            setDrawerExitInteractive(true)
            drawerHostView.translationX = 0f
            onChromeStateChanged(0f, 0f, false)
            notifyTabletDrawerProgress(1f)
        } else {
            drawerScrimView.visibility = View.GONE
            drawerScrimView.alpha = 0f
            drawerHostView.translationX = 0f
            onChromeStateChanged(1f, topHideProgress(), false)
        }
        onStackStateChanged(true)
        onFrameChanged()
    }

    fun push(
        fragment: Fragment,
        routeTag: String,
        transitionSpec: PmFragmentTransitionSpec? = null,
        animate: Boolean = true,
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed || fragmentManager.isStateSaved) {
            return false
        }
        finishActiveAnimationImmediately()

        val spec = PmFragmentTransitions.resolve(routeTag, transitionSpec)
        val fromRoot = entries.isEmpty()
        val animateOuterDrawer = isTabletDrawerMode && fromRoot
        val startHide = if (isTabletDrawerMode || fromRoot) 0f else onBeginMiniPlayerTransition()
        val previousTop = entries.lastOrNull()?.let { fragmentManager.findFragmentByTag(it.tag) }
        val backView = if (fromRoot) {
            if (isTabletDrawerMode) null else rootContentProvider()
        } else {
            previousTop?.view
        }

        val tag = "sec_${++seq}_$routeTag"
        val args = fragment.arguments ?: Bundle()
        args.putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
        fragment.arguments = args

        (previousTop as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)

        val wasContainerGone = overlayContainer.visibility != View.VISIBLE || container.visibility != View.VISIBLE
        overlayContainer.visibility = View.VISIBLE
        container.visibility = View.VISIBLE
        if (isTabletDrawerMode && fromRoot) {
            drawerScrimView.visibility = View.VISIBLE
            drawerScrimView.alpha = 0f
            setDrawerExitInteractive(true)
            drawerHostView.translationX = resolveDrawerWidthPx().toFloat()
        }
        fragmentManager.beginTransaction()
            .add(container.id, fragment, tag)
            .commitNow()

        val page = fragment as? PmSecondaryPageFragment
        val nextSuppressed = page?.suppressSecondaryMiniPlayerOnEntry == true
        val rootSuppress = !isTabletDrawerMode && fromRoot && nextSuppressed
        val newEntry = Entry(tag, routeTag, spec, nextSuppressed)
        entries.add(newEntry)
        onStackStateChanged(true)

        val frontView = fragment.requireView()
        val initialWidth = if (animateOuterDrawer) resolveDrawerWidthPx() else resolveContainerWidthPx()
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || initialWidth <= 0) {
            spec.resetView(frontView)
            backView?.let {
                spec.resetView(it)
                if (!fromRoot) it.visibility = View.INVISIBLE
            }
            if (isTabletDrawerMode) {
                drawerHostView.translationX = 0f
                drawerScrimView.visibility = View.VISIBLE
                drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA
                onChromeStateChanged(0f, 0f, false)
                notifyTabletDrawerProgress(1f)
            } else {
                val endHideNow = if (newEntry.miniPlayerSuppressed) 1f else 0f
                onChromeStateChanged(1f, endHideNow, rootSuppress)
            }
            page?.onSecondaryEnterTransitionStateChanged(false)
            page?.onSecondaryPageForegroundChanged(true)
            onFrameChanged()
            return true
        }

        // 放到右侧外并保持 VISIBLE，避免冷启动首次 layout 闪现且允许首屏提前完成测量绘制
        val usesScrim = !animateOuterDrawer && (
            spec.resolveScrimAlpha(1f, isPush = true) > 0.001f ||
                spec.resolveScrimAlpha(0f, isPush = true) > 0.001f
            )
        if (animateOuterDrawer) {
            spec.resetView(frontView)
            drawerHostView.translationX = initialWidth.toFloat()
            drawerScrimView.visibility = View.VISIBLE
            drawerScrimView.alpha = 0f
            setDrawerExitInteractive(true)
        } else {
            if (usesScrim) {
                attachScrimBelow(frontView, spec.resolveScrimAlpha(0f, isPush = true))
            }
            applyInnerTransitionFrame(spec, frontView, backView, progress = 0f, isPush = true, containerWidthPx = initialWidth)
        }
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
            if (isTabletDrawerMode) {
                drawerHostView.translationX = 0f
                drawerScrimView.visibility = View.VISIBLE
                drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA
                onChromeStateChanged(0f, 0f, false)
                notifyTabletDrawerProgress(1f)
            } else {
                val endHideNow = if (newEntry.miniPlayerSuppressed) 1f else 0f
                onChromeStateChanged(1f, endHideNow, rootSuppress)
            }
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
                    val width = if (animateOuterDrawer) resolveDrawerWidthPx() else resolveContainerWidthPx()
                    if (width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
                        pendingFinishAction = null
                        clearActiveRefs()
                        finalize()
                        return@doOnPreDraw
                    }
                    if (animateOuterDrawer) {
                        spec.resetView(frontView)
                        drawerHostView.translationX = width.toFloat()
                        drawerScrimView.alpha = 0f
                        onChromeStateChanged(0f, 0f, false)
                        notifyTabletDrawerProgress(0f)
                    } else {
                        applyInnerTransitionFrame(spec, frontView, backView, progress = 0f, isPush = true, containerWidthPx = width)
                        if (!isTabletDrawerMode) {
                            val initialEndHide = if (newEntry.miniPlayerSuppressed) 1f else 0f
                            if (fromRoot || startHide != initialEndHide) {
                                val initialEased = spec.resolveChromeProgress(0f, isPush = true)
                                val initialPageProgress = if (fromRoot) initialEased else 1f
                                val initialHideProgress = startHide + (initialEndHide - startHide) * initialEased
                                onChromeStateChanged(initialPageProgress, initialHideProgress, rootSuppress)
                            }
                        }
                    }
                    frontView.visibility = View.VISIBLE

                    val startAnimator: () -> Unit = {
                        activeEnterPage = page
                        activeEnterAnimating = true
                        page?.onSecondaryEnterTransitionStateChanged(true)

                        var reanchored = false
                        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                            duration = if (animateOuterDrawer) {
                                HyperOsSpringSlideTransitionSpec.enterDurationMs
                            } else {
                                spec.enterDurationMs
                            }.coerceAtLeast(1L)
                            if (animateOuterDrawer || spec.useLinearTime) {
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
                                if (animateOuterDrawer) {
                                    val eased = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(p)
                                    drawerHostView.translationX = width * (1f - eased)
                                    drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA * eased
                                    notifyTabletDrawerProgress(eased)
                                } else {
                                    applyInnerTransitionFrame(spec, frontView, backView, p, isPush = true, containerWidthPx = width)
                                    if (usesScrim) updateScrimAlpha(spec.resolveScrimAlpha(p, isPush = true))
                                    if (!isTabletDrawerMode) {
                                        val currentEndHide = if (newEntry.miniPlayerSuppressed) 1f else 0f
                                        if (fromRoot || startHide != currentEndHide) {
                                            val eased = spec.resolveChromeProgress(p, isPush = true)
                                            val pageProgress = if (fromRoot) eased else 1f
                                            val hideProgress = startHide + (currentEndHide - startHide) * eased
                                            onChromeStateChanged(pageProgress, hideProgress, rootSuppress)
                                        }
                                    }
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
        if (entries.isEmpty() || isDismissingToRoot) return false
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
        if (!isTabletDrawerMode && index == entries.lastIndex && pendingFinishAction == null) {
            onMiniPlayerSuppressedAnimated(suppressed)
        }
    }

    private fun topHideProgress(): Float = if (entries.lastOrNull()?.miniPlayerSuppressed == true) 1f else 0f

    fun close(fragment: Fragment, animated: Boolean = true) {
        if (isDismissingToRoot) return
        val index = entries.indexOfFirst { fragmentManager.findFragmentByTag(it.tag) === fragment }
        if (index < 0) return
        if (index != entries.lastIndex) {
            val entry = entries.removeAt(index)
            val target = fragmentManager.findFragmentByTag(entry.tag)
            if (target != null && !fragmentManager.isStateSaved) {
                fragmentManager.beginTransaction().remove(target).commitNowAllowingStateLoss()
            }
            onStackStateChanged(entries.isNotEmpty())
            return
        }
        pop(animated = animated)
    }

    fun handleBackPressed(): Boolean {
        if (exitingEntry != null) finishActiveAnimationImmediately()
        if (entries.isEmpty() || isDismissingToRoot) return false
        val topFragment = entries.lastOrNull()?.let { fragmentManager.findFragmentByTag(it.tag) }
        if ((topFragment as? PmSecondaryPageFragment)?.onSecondaryBackPressed() == true) {
            return true
        }
        return pop(animated = true)
    }

    /**
     * 返回 true 表示立即开始关闭。需要确认时，批准后的导航由 [onDeferredApproval] 接续。
     */
    fun clearAll(animated: Boolean = false, onDeferredApproval: () -> Unit = {}): Boolean {
        if (isDismissingToRoot) return true
        if (fragmentManager.isStateSaved) return false
        if (exitingEntry != null) finishActiveAnimationImmediately()
        return clearAllAfterApproval(entries.toList(), entries.lastIndex, animated, onDeferredApproval)
    }

    private fun clearAllAfterApproval(
        expected: List<Entry>,
        startIndex: Int,
        animated: Boolean,
        onDeferredApproval: () -> Unit,
    ): Boolean {
        for (index in startIndex downTo 0) {
            val page = fragmentManager.findFragmentByTag(expected[index].tag) as? PmSecondaryPageFragment
            val intercepted = page?.interceptSecondaryStackDismiss {
                if (!activity.isDestroyed && !fragmentManager.isStateSaved && !isDismissingToRoot &&
                    entries == expected &&
                    clearAllAfterApproval(expected, index - 1, animated, onDeferredApproval)
                ) {
                    onDeferredApproval()
                }
            }
            if (intercepted == true) return false
        }
        clearAllUnchecked(animated)
        return true
    }

    private fun clearAllUnchecked(animated: Boolean) {
        finishActiveAnimationImmediately()
        if (entries.isEmpty()) {
            hideOverlayAndContainer()
            onStackStateChanged(false)
            return
        }
        val shouldAnimateDrawerExit = isTabletDrawerMode &&
            animated &&
            ValueAnimator.areAnimatorsEnabled() &&
            overlayContainer.visibility == View.VISIBLE
        if (shouldAnimateDrawerExit) {
            val width = resolveDrawerWidthPx()
            if (width > 0) {
                val startX = drawerHostView.translationX
                val startAlpha = drawerScrimView.alpha
                isDismissingToRoot = true
                setDrawerExitInteractive(false)
                onStackStateChanged(false)
                entries.lastOrNull()?.let { top ->
                    (fragmentManager.findFragmentByTag(top.tag) as? PmSecondaryPageFragment)
                        ?.onSecondaryPageForegroundChanged(false)
                }
                val finalize: () -> Unit = {
                    isDismissingToRoot = false
                    clearAllImmediately()
                }
                pendingFinishAction = finalize
                val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = HyperOsSpringSlideTransitionSpec.exitDurationMs.coerceAtLeast(1L)
                    interpolator = LinearInterpolator()
                    addUpdateListener { anim ->
                        val eased = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(
                            anim.animatedValue as Float,
                        )
                        val currentX = startX + (width.toFloat() - startX) * eased
                        drawerHostView.translationX = currentX
                        drawerScrimView.alpha = startAlpha * (1f - eased)
                        notifyTabletDrawerProgress(1f - currentX / width.toFloat())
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
                return
            }
        }
        clearAllImmediately()
    }

    private fun clearAllImmediately() {
        val toRemove = entries.mapNotNull { fragmentManager.findFragmentByTag(it.tag) }
        entries.clear()
        isDismissingToRoot = false
        if (toRemove.isNotEmpty() && !activity.isDestroyed) {
            val tx = fragmentManager.beginTransaction()
            toRemove.forEach {
                (it as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)
                tx.remove(it)
            }
            tx.commitNowAllowingStateLoss()
        }
        if (!isTabletDrawerMode) {
            rootContentProvider()?.let {
                PmFragmentTransitions.defaultSpec.resetView(it)
                HyperOsSpringSlideTransitionSpec.resetView(it)
            }
        }
        detachScrim()
        hideOverlayAndContainer()
        onChromeStateChanged(0f, 0f, false)
        onStackStateChanged(false)
        onReturnedToRoot()
        onFrameChanged()
    }

    fun release() {
        fragmentManager.unregisterFragmentLifecycleCallbacks(restoredViewCallback)
        restoredViewVisibility.clear()
        cancelPendingEnterRunnables()
        val animator = activeAnimator
        activeAnimator = null
        pendingFinishAction = null
        animator?.cancel()
        activeEnterAnimating = false
        activeEnterPage = null
        isDismissingToRoot = false
        setDrawerExitInteractive(false)
        notifyTabletDrawerProgress(0f)
        detachScrim()
        clearActiveRefs()
    }

    private fun popTopInternal(topEntry: Entry, animated: Boolean): Boolean {
        val topFragment = fragmentManager.findFragmentByTag(topEntry.tag)
        val toRoot = entries.size == 1
        val animateOuterDrawer = isTabletDrawerMode && toRoot
        val backFragment = if (!toRoot) {
            fragmentManager.findFragmentByTag(entries[entries.lastIndex - 1].tag)
        } else {
            null
        }
        val frontView = topFragment?.view
        val backView = if (toRoot) {
            if (isTabletDrawerMode) null else rootContentProvider()
        } else {
            backFragment?.view
        }
        val spec = topEntry.spec

        val backEntry = if (!toRoot) entries.getOrNull(entries.lastIndex - 1) else null
        val fromSuppressed = topEntry.miniPlayerSuppressed
        val startHide = if (isTabletDrawerMode) 0f else onBeginMiniPlayerTransition()
        val rootSuppress = !isTabletDrawerMode && toRoot && (fromSuppressed || startHide > 0f)

        (topFragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(false)
        backView?.visibility = View.VISIBLE

        val finalize: () -> Unit = {
            isDismissingToRoot = false
            exitingEntry = null
            detachScrim()
            frontView?.let(spec::resetView)
            backView?.let(spec::resetView)
            entries.remove(topEntry)
            if (topFragment != null && !activity.isDestroyed) {
                fragmentManager.beginTransaction().remove(topFragment).commitNowAllowingStateLoss()
            }
            if (entries.isEmpty()) {
                hideOverlayAndContainer()
                onChromeStateChanged(0f, 0f, false)
                onStackStateChanged(false)
                onReturnedToRoot()
            } else {
                if (isTabletDrawerMode) {
                    drawerHostView.translationX = 0f
                    drawerScrimView.visibility = View.VISIBLE
                    drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA
                    setDrawerExitInteractive(true)
                    onChromeStateChanged(0f, 0f, false)
                } else {
                    val endHideNow = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
                    onChromeStateChanged(1f, endHideNow, false)
                }
                (backFragment as? PmSecondaryPageFragment)?.onSecondaryPageForegroundChanged(true)
                onStackStateChanged(true)
            }
            onFrameChanged()
        }

        if (animateOuterDrawer) {
            val width = resolveDrawerWidthPx()
            if (!animated || !ValueAnimator.areAnimatorsEnabled() || width <= 0) {
                finalize()
                return true
            }
            val startX = drawerHostView.translationX
            val startAlpha = drawerScrimView.alpha
            isDismissingToRoot = true
            setDrawerExitInteractive(false)
            onStackStateChanged(false)
            pendingFinishAction = finalize
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = HyperOsSpringSlideTransitionSpec.exitDurationMs.coerceAtLeast(1L)
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val eased = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(
                        anim.animatedValue as Float,
                    )
                    val currentX = startX + (width.toFloat() - startX) * eased
                    drawerHostView.translationX = currentX
                    drawerScrimView.alpha = startAlpha * (1f - eased)
                    notifyTabletDrawerProgress(1f - currentX / width.toFloat())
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

        val width = resolveContainerWidthPx()
        if (!animated || !ValueAnimator.areAnimatorsEnabled() || frontView == null || width <= 0) {
            finalize()
            return true
        }

        exitingEntry = topEntry
        if (isTabletDrawerMode) drawerHostView.setExitInputBlocked(true)
        pendingFinishAction = finalize
        activeFrontView = frontView
        activeBackView = backView
        activeSpec = spec

        val usesScrim = spec.resolveScrimAlpha(1f, isPush = false) > 0.001f ||
            spec.resolveScrimAlpha(0f, isPush = false) > 0.001f
        if (usesScrim) {
            attachScrimBelow(frontView, spec.resolveScrimAlpha(1f, isPush = false))
        }
        applyInnerTransitionFrame(spec, frontView, backView, progress = 1f, isPush = false, containerWidthPx = width)
        if (!isTabletDrawerMode) {
            val initialEndHide = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
            if (toRoot || startHide != initialEndHide) {
                val initialEased = spec.resolveChromeProgress(1f, isPush = false)
                onChromeStateChanged(
                    if (toRoot) initialEased else 1f,
                    initialEndHide + (startHide - initialEndHide) * initialEased,
                    rootSuppress,
                )
            }
        }

        val animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = spec.exitDurationMs.coerceAtLeast(1L)
            if (spec.useLinearTime) {
                interpolator = LinearInterpolator()
            }
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                applyInnerTransitionFrame(spec, frontView, backView, p, isPush = false, containerWidthPx = width)
                if (usesScrim) updateScrimAlpha(spec.resolveScrimAlpha(p, isPush = false))
                if (!isTabletDrawerMode) {
                    val currentEndHide = if (backEntry?.miniPlayerSuppressed == true) 1f else 0f
                    if (toRoot || startHide != currentEndHide) {
                        val eased = spec.resolveChromeProgress(p, isPush = false)
                        val pageProgress = if (toRoot) eased else 1f
                        val hideProgress = currentEndHide + (startHide - currentEndHide) * eased
                        onChromeStateChanged(pageProgress, hideProgress, rootSuppress)
                    }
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

    private fun animateTabletDrawerSettleBack() {
        if (!isTabletDrawerMode || !hasPages) return
        finishActiveAnimationImmediately()
        val startX = drawerHostView.translationX
        val startAlpha = drawerScrimView.alpha
        if (startX == 0f && startAlpha == TABLET_DRAWER_MAX_SCRIM_ALPHA) return
        val finalize: () -> Unit = {
            drawerHostView.translationX = 0f
            drawerScrimView.alpha = TABLET_DRAWER_MAX_SCRIM_ALPHA
            notifyTabletDrawerProgress(1f)
            onFrameChanged()
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finalize()
            return
        }
        val widthF = resolveDrawerWidthPx().coerceAtLeast(1).toFloat()
        pendingFinishAction = finalize
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = TABLET_DRAWER_SETTLE_DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val eased = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(
                    anim.animatedValue as Float,
                )
                val currentX = startX * (1f - eased)
                drawerHostView.translationX = currentX
                drawerScrimView.alpha = startAlpha + (TABLET_DRAWER_MAX_SCRIM_ALPHA - startAlpha) * eased
                notifyTabletDrawerProgress(1f - currentX / widthF)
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

    private fun applyInnerTransitionFrame(
        spec: PmFragmentTransitionSpec,
        frontView: View,
        backView: View?,
        progress: Float,
        isPush: Boolean,
        containerWidthPx: Int,
    ) {
        if (isTabletDrawerMode && spec === HyperOsSpringSlideTransitionSpec) {
            HyperOsSpringSlideTransitionSpec.applyFrameWithoutRoundedCorners(
                frontView = frontView,
                backView = backView,
                progress = progress,
                isPush = isPush,
                containerWidthPx = containerWidthPx,
            )
        } else {
            spec.applyFrame(frontView, backView, progress, isPush, containerWidthPx)
        }
    }

    private fun setDrawerExitInteractive(interactive: Boolean) {
        drawerScrimView.isClickable = interactive
        drawerScrimView.isFocusable = interactive
        drawerHostView.setExitInputBlocked(!interactive && isDismissingToRoot)
    }

    private fun hideOverlayAndContainer() {
        isDismissingToRoot = false
        drawerHostView.translationX = 0f
        drawerScrimView.alpha = 0f
        setDrawerExitInteractive(false)
        drawerScrimView.visibility = View.GONE
        container.visibility = View.GONE
        overlayContainer.visibility = View.GONE
        notifyTabletDrawerProgress(0f)
    }

    private fun notifyTabletDrawerProgress(openProgress: Float) {
        if (isTabletDrawerMode) {
            onTabletDrawerProgressChanged?.invoke(openProgress.coerceIn(0f, 1f))
        }
    }

    private fun resolveDrawerWidthPx(): Int =
        drawerHostView.resolveDrawerWidthPx(
            overlayContainer.width.takeIf { it > 0 }
                ?: (overlayContainer.parent as? View)?.width?.takeIf { it > 0 }
                ?: activity.resources.displayMetrics.widthPixels,
        )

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
        const val TABLET_DRAWER_MAX_SCRIM_ALPHA = 0.24f
        const val TABLET_DRAWER_SETTLE_DURATION_MS = 320L

        internal fun shouldReanchorFirstEnterFrame(
            rawProgress: Float,
            alreadyReanchored: Boolean,
        ): Boolean = !alreadyReanchored && rawProgress > FIRST_FRAME_REANCHOR_THRESHOLD
    }
}
