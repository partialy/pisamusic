package cn.partialy.pm.ui.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Outline
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityMainBinding
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.insets.PmImeState
import cn.partialy.pm.ui.navigation.isTabletSecondaryDrawerMode
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 管理主界面底部导航栏（经典 / 单岛 / 双岛）的磨砂透视、迷你播放器联动展开与 5 秒线性自动收起、
 * 内容穿透约束及子页底部安全留白。
 */
internal class MainBottomChromeController(
    private val binding: ActivityMainBinding,
    private val baseBottomNavPadding: Int,
    private val isPageTransitionActive: () -> Boolean = { false },
    private val onStructureChanged: () -> Unit = {},
) {
    private val resources = binding.root.resources
    private val density = resources.displayMetrics.density
    private val classicMiniOverlapPx = resources.getDimension(R.dimen.home_mini_player_overlap)
    private var latestNavBarInsetBottomPx = 0
    private var latestSafeLeftPx = 0

    private var activeStyle: SettingsPrefs.BottomNavStyle = SettingsPrefs.BottomNavStyle.SingleIsland
    private var activeLeftRailMode: Boolean = false
    private var activeTabletTopNavMode: Boolean = false
    private var activeCoverPosition: SettingsPrefs.BottomNavCoverPosition = SettingsPrefs.BottomNavCoverPosition.Right
    private var activePersistent: Boolean = false
    private var activeOpenPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode =
        SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
    private var initializedStyle: Boolean = false

    private var miniPlayerExpanded: Boolean = false
    private var expandProgress: Float = 0f
    private var expandMotionPulse: Float = 0f
    private var expandMotionExpanding: Boolean = true
    private var expandAnimator: ValueAnimator? = null
    private var roamMorphProgress: Float = 0f
    private var secondaryPageProgress: Float = 0f
    private var secondaryMiniPlayerHideProgress: Float = 0f
    private var secondaryRootTransitionSuppressesMini: Boolean = false
    private var secondaryMiniHideAnimator: ValueAnimator? = null
    private var secondaryImeLiftPx: Float = 0f
    private var secondaryImeSteadyExtraPx: Int = 0
    private var savedMiniExpandedBeforeSecondary: Boolean? = null
    private var tabletDrawerProgress: Float = 0f
    private var tabletChromeStageWidthPx = 0
    private var tabletDrawerWidthPx = 0
    private var tabletChromeMinShiftX = 0f
    private var tabletDrawerFullShiftX = 0f
    private var tabletSidebarMorphProgress: Float = 0f
    private var tabletSidebarMorphOccupiedWidthPx: Int = 0

    var onRoamBackClick: (() -> Unit)? = null
    var onTopBackdropInvalidated: ((View) -> Unit)? = null
    val isRoamActive: Boolean get() = roamMorphProgress > 0.001f
    val isSecondaryPageActive: Boolean get() = secondaryPageProgress > 0.001f

    private val _bottomContentInsetFlow = MutableStateFlow(0)
    val bottomContentInsetFlow: StateFlow<Int> = _bottomContentInsetFlow.asStateFlow()

    private val _secondaryBottomContentInsetFlow = MutableStateFlow(0)
    val secondaryBottomContentInsetFlow: StateFlow<Int> = _secondaryBottomContentInsetFlow.asStateFlow()

    private val _leftContentInsetFlow = MutableStateFlow(0)
    val leftContentInsetFlow: StateFlow<Int> = _leftContentInsetFlow.asStateFlow()

    fun isLeftRailModeActive(): Boolean = activeLeftRailMode

    private val stageLayoutListener = View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if ((right - left) != (oldRight - oldLeft)) {
            if (activeLeftRailMode) {
                updateLeftRailMiniPlayerMaxWidth()
            }
            refreshTabletDrawerChromeGeometry()
            publishBottomContentInset()
        }
    }

    private val miniCardLayoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        val widthChanged = (right - left) != (oldRight - oldLeft)
        if (activeLeftRailMode && (widthChanged || (bottom - top) != (oldBottom - oldTop))) {
            applyLeftRailExpandProgress(expandProgress, pulse = 0f, skipCardTransform = false)
        }
        if (widthChanged || left != oldLeft) {
            refreshTabletDrawerChromeGeometry()
            publishBottomContentInset()
        }
    }

    private val navLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            updateBottomNavGlassBounds()
            publishBottomContentInset()
        }
    }

    private val floatingNavLayoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || right != oldRight || (bottom - top) != (oldBottom - oldTop)) {
            refreshTabletDrawerChromeGeometry()
            publishBottomContentInset()
        }
    }

    fun attach() {
        binding.bottomNavGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.TOP
        binding.navigationBar.addOnLayoutChangeListener(navLayoutListener)
        binding.floatingNavView.addOnLayoutChangeListener(floatingNavLayoutListener)
        binding.mainDrawerPage.addOnLayoutChangeListener(stageLayoutListener)
        binding.homeMiniPlayer.miniPlayerCard.addOnLayoutChangeListener(miniCardLayoutListener)
        setupClassicRoamBackOrb()
        binding.mainContentBackdrop.onBackdropContentInvalidated = { target ->
            val navGlass = binding.bottomNavGlassView
            val miniGlass = binding.homeMiniPlayer.miniPlayerGlassView
            val floatingNav = binding.floatingNavView
            val leftRail = binding.leftNavRailView
            val navActive = navGlass.visibility == View.VISIBLE && navGlass.frostedGlassEnabled
            val miniActive = isMiniPlayerBackdropVisible()
            val floatingActive = floatingNav.visibility == View.VISIBLE
            val leftRailActive = leftRail.visibility == View.VISIBLE
            val imeExtra = secondaryImeLiftPx.roundToInt().coerceAtLeast(0)
            if (leftRailActive) {
                val leftRegionWidth = latestSafeLeftPx + dp(96)
                val bottomRegionHeight = dp(96) + latestNavBarInsetBottomPx + imeExtra
                val hitLeft = binding.mainContentBackdrop.isDescendantIntersectingLeftRegion(target, leftRegionWidth)
                val hitBottom = miniActive && binding.mainContentBackdrop.isDescendantIntersectingBottomRegion(target, bottomRegionHeight)
                if (hitLeft) {
                    leftRail.notifyBackdropChanged()
                }
                if (miniActive && (hitLeft || hitBottom)) {
                    miniGlass.notifyBackdropChanged()
                }
            } else if (navActive || miniActive || floatingActive) {
                val regionHeight = maxOf(navGlass.height, floatingNav.height + dp(24)) + dp(96) + imeExtra
                if (binding.mainContentBackdrop.isDescendantIntersectingBottomRegion(target, regionHeight)) {
                    if (navActive) navGlass.notifyBackdropChanged()
                    if (miniActive) miniGlass.notifyBackdropChanged()
                    if (floatingActive) floatingNav.notifyBackdropChanged()
                }
            }
            if (activeTabletTopNavMode) {
                onTopBackdropInvalidated?.invoke(target)
            }
        }
    }

    fun updateSystemNavBarInsetBottom(insetBottomPx: Int) {
        latestNavBarInsetBottomPx = insetBottomPx.coerceAtLeast(0)
    }

    fun updateSystemSafeInsets(leftPx: Int, bottomPx: Int) {
        latestSafeLeftPx = leftPx.coerceAtLeast(0)
        latestNavBarInsetBottomPx = bottomPx.coerceAtLeast(0)
        refreshTabletDrawerChromeGeometry()
        publishBottomContentInset()
    }

    /** 驱动大屏右侧 Fragment 抽屉展开/收回/跟手拖拽时底部悬浮栏与居中迷你播放器同步左移避让。 */
    fun setTabletDrawerProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (kotlin.math.abs(clamped - tabletDrawerProgress) < 0.0001f) return
        tabletDrawerProgress = clamped
        applyTabletDrawerChromeShift(refreshBackdrop = false)
    }

    /** 驱动大屏右上角形变侧栏展开/收回时底部悬浮栏与居中迷你播放器同步左移避让。 */
    fun setTabletSidebarMorphProgress(progress: Float, occupiedRightWidthPx: Int) {
        val clamped = progress.coerceIn(0f, 1f)
        val safeOccupied = occupiedRightWidthPx.coerceAtLeast(0)
        if (kotlin.math.abs(clamped - tabletSidebarMorphProgress) < 0.0001f &&
            safeOccupied == tabletSidebarMorphOccupiedWidthPx
        ) {
            return
        }
        tabletSidebarMorphProgress = clamped
        tabletSidebarMorphOccupiedWidthPx = safeOccupied
        applyTabletDrawerChromeShift()
    }

    private fun refreshTabletDrawerChromeGeometry() {
        tabletChromeStageWidthPx = if (binding.root.context.isTabletSecondaryDrawerMode()) {
            binding.mainDrawerPage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        } else {
            0
        }
        val stageW = tabletChromeStageWidthPx
        tabletDrawerWidthPx = if (stageW > 0) PmAdaptiveMetrics.computeActivityDrawerWidthPx(stageW, density) else 0
        if (stageW <= 0 || activeLeftRailMode || activeTabletTopNavMode) {
            tabletChromeMinShiftX = 0f
            tabletDrawerFullShiftX = 0f
        } else {
            val maxChromeW = minOf(stageW, resources.getDimensionPixelSize(R.dimen.pm_bottom_chrome_max_width))
            val mini = binding.homeMiniPlayer.root
            val miniLeft = if (mini.width > 0) mini.left else (stageW - maxChromeW) / 2
            val nav = binding.floatingNavView
            val navLeft = if (activeStyle.isFloating && nav.width > 0) nav.left + dp(14) else miniLeft
            tabletChromeMinShiftX = (latestSafeLeftPx + dp(12) - minOf(miniLeft, navLeft)).toFloat().coerceAtMost(0f)
            tabletDrawerFullShiftX = computeRightPanelChromeShiftXPx(tabletDrawerWidthPx)
        }
        applyTabletDrawerChromeShift()
    }

    private fun computeRightPanelChromeShiftXPx(occupiedRightWidthPx: Int): Float {
        if (tabletChromeStageWidthPx <= 0 || occupiedRightWidthPx <= 0 || activeLeftRailMode || activeTabletTopNavMode) return 0f
        val leftSafe = latestSafeLeftPx + dp(12)
        val rightBound = tabletChromeStageWidthPx - occupiedRightWidthPx - dp(12)
        val idealShiftX = (leftSafe + rightBound - tabletChromeStageWidthPx) * 0.5f
        return idealShiftX.coerceIn(tabletChromeMinShiftX, 0f)
    }

    private fun applyTabletDrawerChromeShift(refreshBackdrop: Boolean = true) {
        val secondaryShiftX = tabletDrawerFullShiftX * tabletDrawerProgress
        val sidebarShiftX = if (tabletSidebarMorphProgress > 0f) {
            computeRightPanelChromeShiftXPx(tabletSidebarMorphOccupiedWidthPx) * tabletSidebarMorphProgress
        } else {
            0f
        }
        val shiftX = minOf(secondaryShiftX, sidebarShiftX)
        val floatingTargetX = if (activeStyle.isFloating && !activeLeftRailMode) shiftX else 0f
        val miniTargetX = if (!activeLeftRailMode) shiftX else 0f
        val nav = binding.floatingNavView
        val mini = binding.homeMiniPlayer.miniPlayerCard
        if (nav.translationX == floatingTargetX && mini.translationX == miniTargetX) return
        nav.translationX = floatingTargetX
        mini.translationX = miniTargetX
        // 二级抽屉的转场帧随后会统一刷新磨砂。
        if (refreshBackdrop) notifyBottomChromeBackdropChanged()
    }

    fun sync(isDiscoverActive: Boolean, force: Boolean = true) {
        if (!force && initializedStyle && roamMorphProgress <= 0.001f) {
            return
        }
        val context = binding.root.context
        SettingsPrefs.ensureBottomNavConfigMigrated(context)
        val style = SettingsPrefs.getBottomNavStyle(context)
        val landscapeNavPos = SettingsPrefs.getLandscapeNavPosition(context)
        val tabletTopNavMode = PmAdaptiveMetrics.isTabletTopNavMode(context)
        val leftRailMode = !tabletTopNavMode &&
            PmAdaptiveMetrics.isLandscape(context) &&
            landscapeNavPos == SettingsPrefs.LandscapeNavPosition.Left
        val coverPos = SettingsPrefs.getBottomNavCoverPosition(context)
        val persistent = when {
            tabletTopNavMode -> true
            leftRailMode -> false
            else -> SettingsPrefs.isFloatingNavMiniPlayerPersistent(context)
        }
        val openPlayerMode = SettingsPrefs.getBottomNavCoverOpenPlayerMode(context)
        val tapHaptic = SettingsPrefs.isBottomNavTapHapticEnabled(context)
        val longPressHaptic = SettingsPrefs.isBottomNavLongPressHapticEnabled(context)
        val dragHaptic = SettingsPrefs.isBottomNavDragHapticEnabled(context)

        val modeChanged = !initializedStyle || activeLeftRailMode != leftRailMode || activeTabletTopNavMode != tabletTopNavMode
        val styleChanged = !initializedStyle || activeStyle != style || modeChanged
        val persistentChanged = !initializedStyle || activePersistent != persistent
        activeStyle = style
        activeTabletTopNavMode = tabletTopNavMode
        activeLeftRailMode = leftRailMode
        activeCoverPosition = coverPos
        activePersistent = persistent
        activeOpenPlayerMode = openPlayerMode
        initializedStyle = true

        if ((styleChanged || persistentChanged) && isPageTransitionActive()) {
            onStructureChanged()
        }

        updateBottomConstraintIfChanged(binding.mainContentBackdrop, true)

        if (tabletTopNavMode) {
            applyTabletTopNavBottomChrome(styleChanged)
        } else if (leftRailMode) {
            applyLeftRailChrome(
                tapHaptic = tapHaptic,
                longPressHaptic = longPressHaptic,
                dragHaptic = dragHaptic,
                modeChanged = modeChanged,
            )
        } else {
            resetLeftRailChromeIfNeeded()
            if (style.isFloating) {
                applyFloatingChrome(
                    style = style,
                    coverPos = coverPos,
                    persistent = persistent,
                    openPlayerMode = openPlayerMode,
                    tapHaptic = tapHaptic,
                    longPressHaptic = longPressHaptic,
                    dragHaptic = dragHaptic,
                    styleChanged = styleChanged,
                    persistentChanged = persistentChanged,
                )
            } else {
                applyClassicChrome(styleChanged)
            }
        }

        refreshTabletDrawerChromeGeometry()
        publishBottomContentInset()
        if (roamMorphProgress > 0.001f) {
            setRoamMorphProgress(roamMorphProgress)
        }
        if (secondaryPageProgress > 0.001f) {
            setSecondaryPageProgress(secondaryPageProgress)
        }
    }

    fun setSecondaryChromeState(
        pageProgress: Float,
        miniHideProgress: Float,
        rootTransitionSuppressesMini: Boolean = false,
    ) {
        cancelSecondaryMiniHideAnimation()
        secondaryMiniPlayerHideProgress = miniHideProgress.coerceIn(0f, 1f)
        secondaryRootTransitionSuppressesMini = rootTransitionSuppressesMini
        setSecondaryPageProgress(pageProgress, refreshMiniBackdrop = false)
    }

    fun beginSecondaryMiniPlayerTransition(): Float {
        cancelSecondaryMiniHideAnimation()
        return secondaryMiniPlayerHideProgress
    }

    private fun cancelSecondaryMiniHideAnimation() {
        val animator = secondaryMiniHideAnimator
        // 取消会同步回调 onAnimationEnd，先释放归属以保留当前进度。
        secondaryMiniHideAnimator = null
        animator?.cancel()
    }

    fun setSecondaryMiniPlayerSuppressed(suppressed: Boolean, animate: Boolean = true) {
        val target = if (suppressed) 1f else 0f
        cancelSecondaryMiniHideAnimation()
        val start = secondaryMiniPlayerHideProgress
        if (kotlin.math.abs(target - start) < 0.001f) {
            secondaryMiniPlayerHideProgress = target
            if (isSecondaryPageActive) setSecondaryPageProgress(secondaryPageProgress)
            return
        }
        if (!animate || !isSecondaryPageActive || !ValueAnimator.areAnimatorsEnabled()) {
            secondaryMiniPlayerHideProgress = target
            if (isSecondaryPageActive) setSecondaryPageProgress(secondaryPageProgress)
            return
        }
        val animator = ValueAnimator.ofFloat(start, target).apply {
            duration = SECONDARY_MINI_HIDE_DURATION_MS
            interpolator = SECONDARY_MINI_HIDE_INTERPOLATOR
            addUpdateListener { anim ->
                secondaryMiniPlayerHideProgress = (anim.animatedValue as Float).coerceIn(0f, 1f)
                if (isSecondaryPageActive) {
                    setSecondaryPageProgress(secondaryPageProgress)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (secondaryMiniHideAnimator === animation) {
                        secondaryMiniHideAnimator = null
                        if (secondaryMiniPlayerHideProgress != target) {
                            secondaryMiniPlayerHideProgress = target
                            if (isSecondaryPageActive) setSecondaryPageProgress(secondaryPageProgress)
                        }
                    }
                }
            })
        }
        secondaryMiniHideAnimator = animator
        animator.start()
    }

    fun onHostImeStateChanged(state: PmImeState) {
        val nextLift = state.currentExtraImePx.toFloat()
        val liftChanged = nextLift != secondaryImeLiftPx
        secondaryImeLiftPx = nextLift
        if (!state.animating && secondaryImeSteadyExtraPx != state.targetExtraImePx) {
            secondaryImeSteadyExtraPx = state.targetExtraImePx
            publishBottomContentInset()
        }
        // 大屏顶栏模式下的顶层平铺搜索页：迷你播放器原地不动，直接由软键盘压在上方。
        if (liftChanged && isSecondaryPageActive && !isPageTransitionActive()) {
            setSecondaryPageProgress(secondaryPageProgress)
        }
    }

    private fun computeSecondaryCardBaseTranslationY(p: Float): Float {
        val targetBottomPx = latestNavBarInsetBottomPx + dp(16)
        return when {
            activeTabletTopNavMode -> 0f
            activeLeftRailMode -> -(dp(2) * p)
            activeStyle.isFloating -> {
                val floatingH = binding.floatingNavView.height.takeIf { it > 0 } ?: dp(78)
                val floatingBottomMargin =
                    (binding.floatingNavView.layoutParams as? ConstraintLayout.LayoutParams)?.bottomMargin ?: 0
                val deltaY = (floatingH + floatingBottomMargin - targetBottomPx).toFloat().coerceAtLeast(0f)
                if (activePersistent || savedMiniExpandedBeforeSecondary == true) {
                    deltaY * p
                } else {
                    deltaY + dp(16) * (1f - p)
                }
            }
            else -> {
                val navH = (binding.navigationBar.height.takeIf { it > 0 } ?: dp(96)).toFloat()
                val deltaY = (navH - classicMiniOverlapPx - targetBottomPx).coerceAtLeast(0f)
                classicMiniOverlapPx + deltaY * p
            }
        }
    }

    /** 驱动二级 Fragment 页入退场时的底栏隐藏与共享 Mini 播放器 16dp 吸底及下收/提回联动（兼容全部 4 种底栏形态）。 */
    private fun setSecondaryPageProgress(progress: Float, refreshMiniBackdrop: Boolean = true) {
        val p = progress.coerceIn(0f, 1f)
        val h = secondaryMiniPlayerHideProgress.coerceIn(0f, 1f)
        secondaryPageProgress = p
        val card = binding.homeMiniPlayer.miniPlayerCard
        val miniGlass = binding.homeMiniPlayer.miniPlayerGlassView
        val cardH = card.height.takeIf { it > 0 }
            ?: resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val hideDistancePx = (cardH + latestNavBarInsetBottomPx + dp(28)).toFloat()
        val hideAlpha = (1f - h * 1.35f).coerceIn(0f, 1f)
        val hideScale = 1f - 0.04f * h
        val imeLift = secondaryImeLiftPx * p * (1f - h)

        if (p > 0.001f) {
            if (savedMiniExpandedBeforeSecondary == null) {
                savedMiniExpandedBeforeSecondary = miniPlayerExpanded
            }
            cancelAutoCollapseCountdown()
            expandAnimator?.cancel()
            expandAnimator = null
        } else {
            secondaryMiniPlayerHideProgress = 0f
            secondaryRootTransitionSuppressesMini = false
        }

        when {
            activeTabletTopNavMode -> {
                binding.navigationBar.visibility = View.GONE
                binding.bottomNavGlassView.visibility = View.GONE
                binding.floatingNavView.visibility = View.GONE
                binding.leftNavRailView.visibility = View.GONE
                if (p > 0.001f) {
                    card.visibility = if (hideAlpha <= MINI_BACKDROP_ALPHA_THRESHOLD) View.INVISIBLE else View.VISIBLE
                    card.alpha = hideAlpha
                    card.scaleX = hideScale
                    card.scaleY = hideScale
                    card.translationY = hideDistancePx * h
                } else {
                    savedMiniExpandedBeforeSecondary = null
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.translationY = 0f
                    card.visibility = View.VISIBLE
                }
                miniGlass.samplingTranslationYOffset = 0f
            }
            activeLeftRailMode -> {
                val railW = (binding.leftNavRailView.width.takeIf { it > 0 } ?: dp(84)).toFloat()
                val railSlideX = -(railW + latestSafeLeftPx + dp(24))
                if (p > 0.001f) {
                    val railAlpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                    binding.leftNavRailView.visibility = if (railAlpha > 0f) View.VISIBLE else View.INVISIBLE
                    binding.leftNavRailView.translationX = railSlideX * p
                    binding.leftNavRailView.alpha = railAlpha

                    card.visibility = if (hideAlpha <= MINI_BACKDROP_ALPHA_THRESHOLD) View.INVISIBLE else View.VISIBLE
                    card.alpha = hideAlpha
                    card.scaleX = hideScale
                    card.scaleY = hideScale
                    card.translationY = computeSecondaryCardBaseTranslationY(p) - imeLift + hideDistancePx * h

                    val cardW = card.width.takeIf { it > 0 } ?: cardH
                    val startP = if (savedMiniExpandedBeforeSecondary == true) 1f else expandProgress
                    val revealP = if (secondaryRootTransitionSuppressesMini) {
                        startP
                    } else {
                        startP + (1f - startP) * p
                    }
                    card.horizontalRevealWidthPx = if (revealP >= 0.999f) -1f else cardH + (cardW - cardH) * revealP
                    val contentAlpha = ((revealP - 0.14f) / 0.56f).coerceIn(0f, 1f)
                    binding.homeMiniPlayer.miniPlayerSongTitle.alpha = contentAlpha
                    binding.homeMiniPlayer.miniPlayerPlayHost.alpha = contentAlpha
                    binding.homeMiniPlayer.miniPlayerQueueHost.alpha = contentAlpha
                    binding.homeMiniPlayer.miniPlayerCoverProgressRing.visibility = View.VISIBLE
                    binding.homeMiniPlayer.miniPlayerCoverProgressRing.alpha = (1f - revealP * 1.45f).coerceIn(0f, 1f)
                    binding.homeMiniPlayer.miniPlayerCoverCountdownRing.visibility = View.GONE
                    binding.homeMiniPlayer.miniPlayerCoverCountdownRing.cancelCountdown()
                    miniGlass.samplingTranslationYOffset = 0f
                } else {
                    binding.leftNavRailView.translationX = 0f
                    binding.leftNavRailView.alpha = 1f
                    binding.leftNavRailView.visibility = View.VISIBLE
                    val restored = savedMiniExpandedBeforeSecondary
                    savedMiniExpandedBeforeSecondary = null
                    if (restored != null) miniPlayerExpanded = restored
                    applyLeftRailExpandProgress(if (miniPlayerExpanded) 1f else 0f, pulse = 0f, skipCardTransform = false)
                }
            }
            activeStyle.isFloating -> {
                val floatingH = binding.floatingNavView.height.takeIf { it > 0 } ?: dp(78)
                val floatingBottomMargin =
                    (binding.floatingNavView.layoutParams as? ConstraintLayout.LayoutParams)?.bottomMargin ?: 0
                val floatingSlideY = (floatingH + floatingBottomMargin + dp(12)).toFloat()

                if (p > 0.001f) {
                    val navAlpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                    binding.floatingNavView.visibility = if (navAlpha > 0f) View.VISIBLE else View.INVISIBLE
                    binding.floatingNavView.translationY = floatingSlideY * p
                    binding.floatingNavView.alpha = navAlpha
                    binding.homeMiniPlayer.miniPlayerCollapseHost.visibility = View.GONE

                    val hiddenOnRoot = !activePersistent && savedMiniExpandedBeforeSecondary != true
                    if (hiddenOnRoot && secondaryRootTransitionSuppressesMini) {
                        card.visibility = View.INVISIBLE
                        card.alpha = 0f
                    } else {
                        val baseAlpha = if (hiddenOnRoot) p else 1f
                        val baseScale = if (hiddenOnRoot) (0.92f + 0.08f * p) else 1f
                        val finalAlpha = baseAlpha * hideAlpha
                        val finalScale = baseScale * hideScale
                        card.alpha = finalAlpha
                        card.scaleX = finalScale
                        card.scaleY = finalScale
                        card.translationY = computeSecondaryCardBaseTranslationY(p) - imeLift + hideDistancePx * h
                        card.visibility = if (finalAlpha <= MINI_BACKDROP_ALPHA_THRESHOLD) View.INVISIBLE else View.VISIBLE
                    }
                    miniGlass.samplingTranslationYOffset = 0f
                } else {
                    binding.floatingNavView.translationY = 0f
                    binding.floatingNavView.alpha = 1f
                    binding.floatingNavView.visibility = View.VISIBLE
                    binding.homeMiniPlayer.miniPlayerCollapseHost.visibility =
                        if (activePersistent) View.GONE else View.VISIBLE
                    val restored = savedMiniExpandedBeforeSecondary
                    savedMiniExpandedBeforeSecondary = null
                    if (restored != null) miniPlayerExpanded = restored
                    applyExpandProgress(if (activePersistent || miniPlayerExpanded) 1f else 0f, skipCardTransform = false)
                }
            }
            else -> {
                val navH = (binding.navigationBar.height.takeIf { it > 0 } ?: dp(96)).toFloat()
                if (p > 0.001f) {
                    val navAlpha = (1f - p * 1.35f).coerceIn(0f, 1f)
                    val navVis = if (navAlpha > 0f) View.VISIBLE else View.INVISIBLE
                    binding.navigationBar.visibility = navVis
                    binding.navigationBar.translationY = navH * p
                    binding.navigationBar.alpha = navAlpha
                    binding.bottomNavGlassView.visibility = navVis
                    binding.bottomNavGlassView.translationY = navH * p
                    binding.bottomNavGlassView.alpha = navAlpha

                    card.visibility = if (hideAlpha <= MINI_BACKDROP_ALPHA_THRESHOLD) View.INVISIBLE else View.VISIBLE
                    card.alpha = hideAlpha
                    card.scaleX = hideScale
                    card.scaleY = hideScale
                    card.translationY = computeSecondaryCardBaseTranslationY(p) - imeLift + hideDistancePx * h
                    miniGlass.samplingTranslationYOffset = 0f
                } else {
                    binding.navigationBar.translationY = 0f
                    binding.navigationBar.alpha = 1f
                    binding.navigationBar.visibility = View.VISIBLE
                    binding.bottomNavGlassView.translationY = 0f
                    binding.bottomNavGlassView.alpha = 1f
                    binding.bottomNavGlassView.visibility = View.VISIBLE
                    savedMiniExpandedBeforeSecondary = null
                    card.translationY = classicMiniOverlapPx
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.visibility = View.VISIBLE
                    miniGlass.samplingTranslationYOffset = 0f
                    binding.bottomNavGlassView.notifyBackdropChanged()
                }
            }
        }
        if (refreshMiniBackdrop && isMiniPlayerBackdropVisible()) {
            miniGlass.notifyBackdropChanged()
        }
    }

    /** 统一驱动随听态下的 MiniPlayer 隐藏与四形态底栏收拢。 */
    fun setRoamMorphProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        roamMorphProgress = p
        if (p > 0.001f) {
            cancelAutoCollapseCountdown()
            expandAnimator?.cancel()
            expandAnimator = null
        }

        val card = binding.homeMiniPlayer.miniPlayerCard
        val classicOrb = binding.classicRoamBackOrb
        when {
            activeTabletTopNavMode -> {
                if (p > 0.001f) {
                    card.translationY = dp(22) * p
                    card.alpha = (1f - p * 1.7f).coerceIn(0f, 1f)
                    val s = 1f - 0.08f * p
                    card.scaleX = s
                    card.scaleY = s
                    if (p >= 0.55f) card.visibility = View.INVISIBLE

                    val marginStart = latestSafeLeftPx + dp(14)
                    val marginBottom = latestNavBarInsetBottomPx + dp(14)
                    val margins = classicOrb.layoutParams as ConstraintLayout.LayoutParams
                    if (margins.marginStart != marginStart || margins.bottomMargin != marginBottom) {
                        classicOrb.updateLayoutParams<ConstraintLayout.LayoutParams> {
                            this.marginStart = marginStart
                            this.bottomMargin = marginBottom
                        }
                    }
                    val orbP = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    if (classicOrb.visibility != View.VISIBLE) {
                        classicOrb.visibility = View.VISIBLE
                    }
                    classicOrb.alpha = orbP
                    val orbScale = 0.72f + 0.28f * orbP
                    classicOrb.scaleX = orbScale
                    classicOrb.scaleY = orbScale
                    binding.classicRoamBackOrbGlass.bindBackdropSource(binding.mainDrawerPage, classicOrb)
                    binding.classicRoamBackOrbGlass.notifyBackdropChanged()
                } else {
                    card.translationY = 0f
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.visibility = View.VISIBLE
                    classicOrb.visibility = View.GONE
                    classicOrb.alpha = 0f
                    classicOrb.scaleX = 1f
                    classicOrb.scaleY = 1f
                    binding.classicRoamBackOrbGlass.bindBackdropSource(null, null)
                }
            }
            activeLeftRailMode -> {
                classicOrb.visibility = View.GONE
                classicOrb.alpha = 0f
                binding.classicRoamBackOrbGlass.bindBackdropSource(null, null)
                binding.leftNavRailView.setRoamMorphProgress(p)
                binding.leftNavRailView.translationY = dp(62) * p
                if (p > 0.001f) {
                    card.alpha = (1f - p * 1.6f).coerceIn(0f, 1f)
                    val s = 1f - 0.08f * p
                    card.scaleX = s
                    card.scaleY = s
                    card.translationY = dp(18) * p
                    if (p >= 0.5f) card.visibility = View.INVISIBLE
                } else {
                    applyLeftRailExpandProgress(expandProgress, pulse = 0f, skipCardTransform = false)
                }
            }
            activeStyle.isFloating -> {
                classicOrb.visibility = View.GONE
                classicOrb.alpha = 0f
                binding.classicRoamBackOrbGlass.bindBackdropSource(null, null)
                binding.floatingNavView.setRoamMorphProgress(p)
                if (p > 0.001f) {
                    val baseAlpha = FloatingBottomNavMotionSpec.miniPlayerAlpha(expandProgress)
                    val baseTy = FloatingBottomNavMotionSpec.miniPlayerTranslationY(expandProgress, dp(26).toFloat())
                    val baseSx = FloatingBottomNavMotionSpec.miniPlayerScaleX(expandProgress)
                    val baseSy = FloatingBottomNavMotionSpec.miniPlayerScaleY(expandProgress)
                    val fade = (1f - p * 1.7f).coerceIn(0f, 1f)
                    card.alpha = baseAlpha * fade
                    card.translationY = baseTy + dp(22) * p
                    val scaleMul = 1f - 0.08f * p
                    card.scaleX = baseSx * scaleMul
                    card.scaleY = baseSy * scaleMul
                    if (p >= 0.55f || card.alpha <= 0.01f) {
                        card.visibility = View.INVISIBLE
                    }
                } else {
                    applyExpandProgress(expandProgress, skipCardTransform = false)
                }
            }
            else -> {
                // 经典通栏：整条底栏与磨砂滑出淡隐，左下角独立浮现 58dp 液态玻璃返回圆岛。
                val slideOutY = (binding.navigationBar.height.takeIf { it > 0 } ?: dp(96)).toFloat() * p
                val barAlpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                binding.navigationBar.translationY = slideOutY
                binding.navigationBar.alpha = barAlpha
                binding.bottomNavGlassView.translationY = slideOutY
                binding.bottomNavGlassView.alpha = barAlpha

                if (p > 0.001f) {
                    card.translationY = classicMiniOverlapPx + dp(22) * p
                    card.alpha = (1f - p * 1.7f).coerceIn(0f, 1f)
                    val s = 1f - 0.08f * p
                    card.scaleX = s
                    card.scaleY = s
                    if (p >= 0.55f) card.visibility = View.INVISIBLE

                    val marginStart = latestSafeLeftPx + dp(14)
                    val marginBottom = latestNavBarInsetBottomPx + dp(14)
                    classicOrb.updateLayoutParams<ConstraintLayout.LayoutParams> {
                        this.marginStart = marginStart
                        this.bottomMargin = marginBottom
                    }
                    val orbP = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    if (classicOrb.visibility != View.VISIBLE) {
                        classicOrb.visibility = View.VISIBLE
                    }
                    classicOrb.alpha = orbP
                    val orbScale = 0.72f + 0.28f * orbP
                    classicOrb.scaleX = orbScale
                    classicOrb.scaleY = orbScale
                    binding.classicRoamBackOrbGlass.bindBackdropSource(binding.mainDrawerPage, classicOrb)
                    binding.classicRoamBackOrbGlass.notifyBackdropChanged()
                } else {
                    card.translationY = classicMiniOverlapPx
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.visibility = View.VISIBLE
                    classicOrb.visibility = View.GONE
                    classicOrb.alpha = 0f
                    classicOrb.scaleX = 1f
                    classicOrb.scaleY = 1f
                    binding.classicRoamBackOrbGlass.bindBackdropSource(null, null)
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupClassicRoamBackOrb() {
        val orb = binding.classicRoamBackOrb
        orb.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        orb.clipToOutline = true
        binding.classicRoamBackOrbGlass.apply {
            useBottomNavLiquidMaterial = true
            liquidGlassEnabled = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
            frostedGlassEnabled = true
            forceDarkSurface = true
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            edgeFeatherEnabled = false
            glassProgress = 1f
            setSurfaceColors(
                PmFloatingBottomNavView.ROAM_DARK_GLASS_TINT,
                PmFloatingBottomNavView.ROAM_DARK_FALLBACK_BG,
            )
        }
        val slop = android.view.ViewConfiguration.get(orb.context).scaledTouchSlop.toFloat()
        orb.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(0.91f)
                            .scaleY(0.91f)
                            .setDuration(140L)
                            .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                            .start()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(260L)
                            .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                            .start()
                    }
                    val inside = event.x >= -slop && event.x <= v.width + slop &&
                        event.y >= -slop && event.y <= v.height + slop
                    if (inside) {
                        if (SettingsPrefs.isBottomNavTapHapticEnabled(v.context)) {
                            v.performHapticFeedback(
                                HapticFeedbackConstants.CLOCK_TICK,
                                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                            )
                        }
                        onRoamBackClick?.invoke()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(220L)
                            .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun setSelectedTab(tab: PmFloatingBottomNavView.Tab, animate: Boolean = true) {
        binding.floatingNavView.setSelectedTab(tab, animate)
        binding.leftNavRailView.setSelectedTab(tab, animate)
    }

    /** 顶层页面（首页 / 发现 / 我的）横向滑动期间逐帧触发底部/左侧悬浮岛液态玻璃与磨砂重采。 */
    fun notifyBottomChromeBackdropChanged() {
        if (binding.leftNavRailView.visibility == View.VISIBLE && binding.leftNavRailView.alpha > 0f) {
            binding.leftNavRailView.notifyBackdropChanged()
        }
        if (binding.floatingNavView.visibility == View.VISIBLE && binding.floatingNavView.alpha > 0f) {
            binding.floatingNavView.notifyBackdropChanged()
        }
        val navGlass = binding.bottomNavGlassView
        if (navGlass.visibility == View.VISIBLE && navGlass.alpha > 0f && navGlass.frostedGlassEnabled) {
            navGlass.notifyBackdropChanged()
        }
        if (binding.classicRoamBackOrb.visibility == View.VISIBLE) {
            binding.classicRoamBackOrbGlass.notifyBackdropChanged()
        }
        if (isMiniPlayerBackdropVisible()) {
            binding.homeMiniPlayer.miniPlayerGlassView.notifyBackdropChanged()
        }
    }

    fun toggleMiniPlayer() {
        if (!activeLeftRailMode && (!activeStyle.isFloating || activePersistent)) return
        if (miniPlayerExpanded) {
            collapseMiniPlayer(animated = true)
        } else {
            expandMiniPlayer(animated = true)
        }
    }

    fun expandMiniPlayer(animated: Boolean = true) {
        if (!activeLeftRailMode && !activeStyle.isFloating) return
        miniPlayerExpanded = true
        expandMotionExpanding = true
        if (animated && ValueAnimator.areAnimatorsEnabled()) {
            val durationMs = if (activeLeftRailMode) {
                LEFT_RAIL_EXPAND_DURATION_MS
            } else {
                FloatingBottomNavMotionSpec.EXPAND_DURATION_MS
            }
            animateExpandProgress(target = 1f, durationMs = durationMs)
        } else {
            expandAnimator?.cancel()
            expandAnimator = null
            applyExpandProgress(1f)
        }
        if (activeLeftRailMode || !activePersistent) {
            startAutoCollapseCountdown()
        }
    }

    fun collapseMiniPlayer(animated: Boolean = true) {
        if (isSecondaryPageActive) return
        if (!activeLeftRailMode && (!activeStyle.isFloating || activePersistent)) return
        cancelAutoCollapseCountdown()
        miniPlayerExpanded = false
        expandMotionExpanding = false
        if (animated && ValueAnimator.areAnimatorsEnabled()) {
            val durationMs = if (activeLeftRailMode) {
                LEFT_RAIL_COLLAPSE_DURATION_MS
            } else {
                FloatingBottomNavMotionSpec.COLLAPSE_DURATION_MS
            }
            animateExpandProgress(target = 0f, durationMs = durationMs)
        } else {
            expandAnimator?.cancel()
            expandAnimator = null
            applyExpandProgress(0f)
        }
    }

    fun onMiniPlayerUserInteraction() {
        if (isSecondaryPageActive) return
        if ((activeLeftRailMode || (activeStyle.isFloating && !activePersistent)) && miniPlayerExpanded) {
            startAutoCollapseCountdown()
        }
    }

    fun onHostPause() {
        cancelAutoCollapseCountdown()
    }

    fun onHostResume() {
        if (isSecondaryPageActive) return
        if ((activeLeftRailMode || (activeStyle.isFloating && !activePersistent)) && miniPlayerExpanded) {
            startAutoCollapseCountdown()
        }
    }

    private fun isMiniPlayerBackdropVisible(): Boolean {
        val mini = binding.homeMiniPlayer
        return mini.miniPlayerGlassView.isShown && mini.miniPlayerGlassView.frostedGlassEnabled &&
            mini.miniPlayerCard.alpha > MINI_BACKDROP_ALPHA_THRESHOLD
    }

    fun isMiniPlayerRestingVisible(): Boolean =
        (isSecondaryPageActive && secondaryMiniPlayerHideProgress < 0.5f) ||
            (!isRoamActive && (activeTabletTopNavMode || activeLeftRailMode || !activeStyle.isFloating || activePersistent || miniPlayerExpanded))

    fun miniPlayerRestingTranslationY(): Float =
        when {
            isSecondaryPageActive -> {
                val h = secondaryMiniPlayerHideProgress.coerceIn(0f, 1f)
                val cardH = binding.homeMiniPlayer.miniPlayerCard.height.takeIf { it > 0 }
                    ?: resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
                val hideDistancePx = (cardH + latestNavBarInsetBottomPx + dp(28)).toFloat()
                val imeLift = secondaryImeLiftPx * secondaryPageProgress * (1f - h)
                computeSecondaryCardBaseTranslationY(secondaryPageProgress) - imeLift + hideDistancePx * h
            }
            activeTabletTopNavMode || activeLeftRailMode || activeStyle.isFloating -> 0f
            else -> classicMiniOverlapPx
        }

    fun collectBottomTransitionCompanions(): List<MiniPlayerPageTransition.CompanionTarget> {
        val list = mutableListOf<MiniPlayerPageTransition.CompanionTarget>()
        if (activeLeftRailMode) {
            if (binding.leftNavRailView.visibility != View.GONE) {
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        binding.leftNavRailView,
                        MiniPlayerPageTransition.CompanionTarget.Direction.DOWN,
                    ),
                )
            }
        } else if (activeStyle.isFloating) {
            if (binding.floatingNavView.visibility != View.GONE) {
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        binding.floatingNavView,
                        MiniPlayerPageTransition.CompanionTarget.Direction.DOWN,
                    ),
                )
            }
        } else {
            list.add(
                MiniPlayerPageTransition.CompanionTarget(
                    binding.navigationBar,
                    MiniPlayerPageTransition.CompanionTarget.Direction.DOWN,
                ),
            )
            if (binding.bottomNavGlassView.visibility != View.GONE) {
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        binding.bottomNavGlassView,
                        MiniPlayerPageTransition.CompanionTarget.Direction.DOWN,
                    ),
                )
            }
        }
        return list
    }

    fun isTouchingBottomChrome(screenX: Float, screenY: Float): Boolean {
        if (isSecondaryPageActive) {
            return secondaryMiniPlayerHideProgress < 0.5f &&
                binding.homeMiniPlayer.root.isVisible &&
                binding.homeMiniPlayer.root.drawerSwipeContains(screenX, screenY)
        }
        if (activeLeftRailMode) {
            val railHit = binding.leftNavRailView.isTouchingIsland(screenX, screenY)
            val card = binding.homeMiniPlayer.miniPlayerCard
            val miniHit = if (card.isVisible && card.width > 0 && card.height > 0) {
                val loc = IntArray(2)
                card.getLocationOnScreen(loc)
                val visibleW = card.visibleWidthPx()
                screenX >= loc[0] && screenX <= loc[0] + visibleW &&
                    screenY >= loc[1] && screenY <= loc[1] + card.height
            } else {
                false
            }
            return railHit || miniHit
        }
        val navHit = if (activeStyle.isFloating) {
            binding.floatingNavView.isTouchingIsland(screenX, screenY)
        } else {
            binding.navigationBar.isVisible && binding.navigationBar.drawerSwipeContains(screenX, screenY)
        }
        val miniHit = binding.homeMiniPlayer.root.isVisible &&
            binding.homeMiniPlayer.root.drawerSwipeContains(screenX, screenY)
        return navHit || miniHit
    }

    fun release() {
        cancelSecondaryMiniHideAnimation()
        expandAnimator?.cancel()
        expandAnimator = null
        cancelAutoCollapseCountdown()
        binding.navigationBar.removeOnLayoutChangeListener(navLayoutListener)
        binding.floatingNavView.removeOnLayoutChangeListener(floatingNavLayoutListener)
        binding.mainDrawerPage.removeOnLayoutChangeListener(stageLayoutListener)
        binding.homeMiniPlayer.miniPlayerCard.removeOnLayoutChangeListener(miniCardLayoutListener)
        binding.bottomNavGlassView.bindBackdropSource(null)
        binding.floatingNavView.bindBackdropSource(null, null)
        binding.leftNavRailView.bindBackdropSource(null, null)
        binding.classicRoamBackOrbGlass.bindBackdropSource(null, null)
        binding.mainContentBackdrop.onBackdropContentInvalidated = null
    }

    private fun updateBottomConstraintIfChanged(target: View, attachToParentBottom: Boolean) {
        val lp = target.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val desiredBottomToBottom = if (attachToParentBottom) {
            ConstraintLayout.LayoutParams.PARENT_ID
        } else {
            ConstraintLayout.LayoutParams.UNSET
        }
        val desiredBottomToTop = if (attachToParentBottom) {
            ConstraintLayout.LayoutParams.UNSET
        } else {
            R.id.navigationBar
        }
        if (lp.bottomToBottom != desiredBottomToBottom || lp.bottomToTop != desiredBottomToTop) {
            target.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = desiredBottomToBottom
                bottomToTop = desiredBottomToTop
            }
        }
    }

    private fun applyTabletTopNavBottomChrome(styleChanged: Boolean) {
        expandAnimator?.cancel()
        expandAnimator = null
        cancelAutoCollapseCountdown()
        miniPlayerExpanded = true
        expandProgress = 1f

        resetLeftRailChromeIfNeeded()
        binding.navigationBar.visibility = View.GONE
        binding.bottomNavGlassView.visibility = View.GONE
        binding.bottomNavGlassView.bindBackdropSource(null, null)
        binding.floatingNavView.visibility = View.GONE
        binding.floatingNavView.bindBackdropSource(null, null)
        binding.classicRoamBackOrb.visibility = View.GONE

        binding.homeMiniPlayer.miniPlayerCollapseHost.visibility = View.GONE
        updateTabletMiniPlayerAnchor()
        val miniCard = binding.homeMiniPlayer.miniPlayerCard
        miniCard.horizontalRevealWidthPx = -1f
        if (!styleChanged || !isPageTransitionActive()) {
            miniCard.alpha = 1f
            miniCard.scaleX = 1f
            miniCard.scaleY = 1f
            miniCard.translationY = 0f
            miniCard.visibility = View.VISIBLE
            binding.homeMiniPlayer.miniPlayerGlassView.samplingTranslationYOffset = 0f
        }
    }

    fun updateTabletMiniPlayerAnchor() {
        if (!activeTabletTopNavMode) return
        val navPillWidth = binding.tabletTopNavBar.pillWidthPx
        val maxWidth = if (navPillWidth > 0) (navPillWidth * TABLET_MINI_PLAYER_WIDTH_RATIO).roundToInt() else dp(500)
        updateMiniPlayerAnchorIfChanged(
            bottomToTopId = ConstraintLayout.LayoutParams.UNSET,
            bottomMarginPx = latestNavBarInsetBottomPx + dp(16),
            horizontalMarginPx = dp(28),
            bottomToBottomId = ConstraintLayout.LayoutParams.PARENT_ID,
            maxWidthPx = maxWidth,
        )
    }

    private fun applyClassicChrome(styleChanged: Boolean) {
        expandAnimator?.cancel()
        expandAnimator = null
        cancelAutoCollapseCountdown()
        miniPlayerExpanded = false
        expandProgress = 0f

        binding.floatingNavView.visibility = View.GONE
        binding.floatingNavView.bindBackdropSource(null, null)
        if (binding.navigationBar.visibility == View.GONE) {
            binding.navigationBar.visibility = View.VISIBLE
        }

        binding.homeMiniPlayer.miniPlayerCollapseHost.visibility = View.GONE
        updateMiniPlayerAnchorIfChanged(
            bottomToTopId = R.id.navigationBar,
            bottomMarginPx = 0,
            horizontalMarginPx = dp(16),
        )

        val transitionActive = !styleChanged && isPageTransitionActive()
        if (!transitionActive) {
            val miniCard = binding.homeMiniPlayer.miniPlayerCard
            miniCard.alpha = 1f
            miniCard.scaleX = 1f
            miniCard.scaleY = 1f
            miniCard.translationY = classicMiniOverlapPx
            if (miniCard.visibility == View.GONE || miniCard.visibility == View.INVISIBLE) {
                miniCard.visibility = View.VISIBLE
            }
            binding.homeMiniPlayer.miniPlayerGlassView.samplingTranslationYOffset = 0f
        }

        binding.navigationBar.setBackgroundColor(Color.TRANSPARENT)
        binding.bottomNavGlassView.applyBottomNavAppearanceFromPrefs()
        binding.bottomNavGlassView.glassProgress = 1f
        binding.bottomNavGlassView.bindBackdropSource(binding.mainContentBackdrop)
        if (binding.bottomNavGlassView.visibility == View.GONE) {
            binding.bottomNavGlassView.visibility = View.VISIBLE
        }
        updateBottomNavGlassBounds()
        if (!transitionActive) {
            binding.bottomNavGlassView.notifyBackdropChanged()
        }
    }

    private fun applyFloatingChrome(
        style: SettingsPrefs.BottomNavStyle,
        coverPos: SettingsPrefs.BottomNavCoverPosition,
        persistent: Boolean,
        openPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode,
        tapHaptic: Boolean,
        longPressHaptic: Boolean,
        dragHaptic: Boolean,
        styleChanged: Boolean,
        persistentChanged: Boolean,
    ) {
        binding.navigationBar.visibility = View.GONE
        binding.bottomNavGlassView.visibility = View.GONE
        binding.bottomNavGlassView.glassProgress = 0f
        binding.bottomNavGlassView.bindBackdropSource(null)

        val desiredFloatingBottomMargin = (latestNavBarInsetBottomPx - dp(4)).coerceAtLeast(0)
        val floatingLp = binding.floatingNavView.layoutParams as? ConstraintLayout.LayoutParams
        if (floatingLp != null && floatingLp.bottomMargin != desiredFloatingBottomMargin) {
            binding.floatingNavView.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomMargin = desiredFloatingBottomMargin
            }
        }
        if (binding.floatingNavView.visibility == View.GONE) {
            binding.floatingNavView.visibility = View.VISIBLE
        }
        binding.floatingNavView.bindBackdropSource(binding.mainDrawerPage, binding.floatingNavView)
        binding.floatingNavView.configure(
            style = style,
            coverPosition = coverPos,
            persistentMiniPlayer = persistent,
            coverOpenPlayerMode = openPlayerMode,
            tapHapticEnabled = tapHaptic,
            longPressHapticEnabled = longPressHaptic,
            dragHapticEnabled = dragHaptic,
        )

        val desiredCollapseVisibility = if (persistent) View.GONE else View.VISIBLE
        if (binding.homeMiniPlayer.miniPlayerCollapseHost.visibility != desiredCollapseVisibility) {
            binding.homeMiniPlayer.miniPlayerCollapseHost.visibility = desiredCollapseVisibility
        }
        updateMiniPlayerAnchorIfChanged(
            bottomToTopId = R.id.floatingNavView,
            // floatingNavView 顶部自带 8dp 阴影留白，故此处 bottomMargin=0 即可精准保持 8dp 视觉间距
            bottomMarginPx = 0,
            horizontalMarginPx = dp(14),
        )

        val transitionActive = !styleChanged && !persistentChanged && isPageTransitionActive()
        if (persistent) {
            expandAnimator?.cancel()
            expandAnimator = null
            cancelAutoCollapseCountdown()
            miniPlayerExpanded = true
            // 跨页入场动画期间绝不覆写 miniPlayerCard 的 visibility / translationY / alpha，避免闪现与卡顿
            applyExpandProgress(1f, skipCardTransform = transitionActive)
        } else if (styleChanged || persistentChanged) {
            expandAnimator?.cancel()
            expandAnimator = null
            cancelAutoCollapseCountdown()
            miniPlayerExpanded = false
            applyExpandProgress(0f, skipCardTransform = false)
        } else if (!transitionActive) {
            applyExpandProgress(if (miniPlayerExpanded) 1f else 0f, skipCardTransform = false)
        }
    }

    private fun applyLeftRailChrome(
        tapHaptic: Boolean,
        longPressHaptic: Boolean,
        dragHaptic: Boolean,
        modeChanged: Boolean,
    ) {
        binding.navigationBar.visibility = View.GONE
        binding.bottomNavGlassView.visibility = View.GONE
        binding.bottomNavGlassView.glassProgress = 0f
        binding.bottomNavGlassView.bindBackdropSource(null)
        binding.floatingNavView.visibility = View.GONE
        binding.floatingNavView.bindBackdropSource(null, null)

        val leftDockMarginPx = latestSafeLeftPx + dp(12)
        val railStartMargin = (leftDockMarginPx - binding.leftNavRailView.shadowHorizontalPaddingPx()).coerceAtLeast(0)
        val railBottomMargin = (dp(10) - binding.leftNavRailView.shadowVerticalPaddingPx()).coerceAtLeast(0)
        val railLp = binding.leftNavRailView.layoutParams as? ConstraintLayout.LayoutParams
        if (railLp != null && (railLp.marginStart != railStartMargin || railLp.bottomMargin != railBottomMargin)) {
            binding.leftNavRailView.updateLayoutParams<ConstraintLayout.LayoutParams> {
                marginStart = railStartMargin
                bottomMargin = railBottomMargin
            }
        }
        if (binding.leftNavRailView.visibility == View.GONE) {
            binding.leftNavRailView.visibility = View.VISIBLE
        }
        binding.leftNavRailView.bindBackdropSource(binding.mainDrawerPage, binding.leftNavRailView)
        binding.leftNavRailView.configure(
            tapHapticEnabled = tapHaptic,
            longPressHapticEnabled = longPressHaptic,
            dragHapticEnabled = dragHaptic,
        )

        if (binding.mainContentBackdrop.paddingLeft != 0) {
            binding.mainContentBackdrop.updatePadding(left = 0)
        }

        binding.homeMiniPlayer.miniPlayerCollapseHost.visibility = View.GONE
        binding.homeMiniPlayer.miniPlayerVinylHost.isClickable = true
        binding.homeMiniPlayer.miniPlayerVinylHost.isFocusable = true

        val miniLp = binding.homeMiniPlayer.root.layoutParams as? ConstraintLayout.LayoutParams
        val desiredMiniBottomMargin = latestNavBarInsetBottomPx + dp(14)
        val desiredMiniEndMargin = dp(16)
        val desiredMaxWidthPx = computeLeftRailMiniPlayerMaxWidthPx()
        if (miniLp != null && (
                miniLp.bottomToBottom != ConstraintLayout.LayoutParams.PARENT_ID ||
                    miniLp.bottomToTop != ConstraintLayout.LayoutParams.UNSET ||
                    miniLp.horizontalBias != 0f ||
                    miniLp.bottomMargin != desiredMiniBottomMargin ||
                    miniLp.marginStart != leftDockMarginPx ||
                    miniLp.marginEnd != desiredMiniEndMargin ||
                    miniLp.matchConstraintMaxWidth != desiredMaxWidthPx
                )
        ) {
            binding.homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToTop = ConstraintLayout.LayoutParams.UNSET
                horizontalBias = 0f
                bottomMargin = desiredMiniBottomMargin
                marginStart = leftDockMarginPx
                marginEnd = desiredMiniEndMargin
                matchConstraintMaxWidth = desiredMaxWidthPx
            }
        }

        val transitionActive = !modeChanged && isPageTransitionActive()
        if (modeChanged) {
            expandAnimator?.cancel()
            expandAnimator = null
            cancelAutoCollapseCountdown()
            miniPlayerExpanded = false
            applyLeftRailExpandProgress(0f, pulse = 0f, skipCardTransform = false)
        } else if (!transitionActive) {
            applyLeftRailExpandProgress(if (miniPlayerExpanded) 1f else 0f, pulse = 0f, skipCardTransform = false)
        }
    }

    private fun resetLeftRailChromeIfNeeded() {
        if (binding.leftNavRailView.visibility != View.GONE) {
            binding.leftNavRailView.visibility = View.GONE
            binding.leftNavRailView.bindBackdropSource(null, null)
        }
        if (binding.mainContentBackdrop.paddingLeft != 0) {
            binding.mainContentBackdrop.updatePadding(left = 0)
        }
        binding.homeMiniPlayer.miniPlayerCard.horizontalRevealWidthPx = -1f
        binding.homeMiniPlayer.miniPlayerCoverProgressRing.visibility = View.GONE
        binding.homeMiniPlayer.miniPlayerCoverCountdownRing.visibility = View.GONE
        binding.homeMiniPlayer.miniPlayerCoverCountdownRing.cancelCountdown()
        binding.homeMiniPlayer.miniPlayerVinylHost.isClickable = false
        binding.homeMiniPlayer.miniPlayerVinylHost.isFocusable = false
        binding.homeMiniPlayer.miniPlayerSongTitle.alpha = 1f
        binding.homeMiniPlayer.miniPlayerPlayHost.alpha = 1f
        binding.homeMiniPlayer.miniPlayerQueueHost.alpha = 1f

        val defaultMaxWidthPx = resources.getDimensionPixelSize(R.dimen.pm_bottom_chrome_max_width)
        val miniLp = binding.homeMiniPlayer.root.layoutParams as? ConstraintLayout.LayoutParams
        if (miniLp != null && (
                miniLp.bottomToBottom != ConstraintLayout.LayoutParams.UNSET ||
                    miniLp.horizontalBias != 0.5f ||
                    miniLp.matchConstraintMaxWidth != defaultMaxWidthPx
                )
        ) {
            binding.homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = ConstraintLayout.LayoutParams.UNSET
                horizontalBias = 0.5f
                matchConstraintMaxWidth = defaultMaxWidthPx
            }
        }
    }

    private fun computeLeftRailMiniPlayerMaxWidthPx(): Int {
        val stageW = binding.mainDrawerPage.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val minW = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        return (stageW * LEFT_RAIL_MINI_PLAYER_MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(minW)
    }

    private fun updateLeftRailMiniPlayerMaxWidth() {
        val desiredMaxWidthPx = computeLeftRailMiniPlayerMaxWidthPx()
        val miniLp = binding.homeMiniPlayer.root.layoutParams as? ConstraintLayout.LayoutParams ?: return
        if (miniLp.matchConstraintMaxWidth != desiredMaxWidthPx) {
            binding.homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                matchConstraintMaxWidth = desiredMaxWidthPx
            }
        }
    }

    private fun updateMiniPlayerAnchorIfChanged(
        bottomToTopId: Int,
        bottomMarginPx: Int,
        horizontalMarginPx: Int,
        bottomToBottomId: Int = ConstraintLayout.LayoutParams.UNSET,
        maxWidthPx: Int = resources.getDimensionPixelSize(R.dimen.pm_bottom_chrome_max_width),
    ) {
        val lp = binding.homeMiniPlayer.root.layoutParams as? ConstraintLayout.LayoutParams ?: return
        if (lp.bottomToTop != bottomToTopId ||
            lp.bottomToBottom != bottomToBottomId ||
            lp.horizontalBias != 0.5f ||
            lp.bottomMargin != bottomMarginPx ||
            lp.marginStart != horizontalMarginPx ||
            lp.marginEnd != horizontalMarginPx ||
            lp.matchConstraintMaxWidth != maxWidthPx
        ) {
            binding.homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToTop = bottomToTopId
                bottomToBottom = bottomToBottomId
                horizontalBias = 0.5f
                bottomMargin = bottomMarginPx
                marginStart = horizontalMarginPx
                marginEnd = horizontalMarginPx
                matchConstraintMaxWidth = maxWidthPx
            }
        }
    }

    private fun animateExpandProgress(target: Float, durationMs: Long) {
        expandAnimator?.cancel()
        val start = expandProgress
        if (kotlin.math.abs(target - start) < 0.001f) {
            applyExpandProgress(target, pulse = 0f)
            return
        }
        if (target > 0f && binding.homeMiniPlayer.miniPlayerCard.visibility != View.VISIBLE) {
            binding.homeMiniPlayer.miniPlayerCard.visibility = View.VISIBLE
        }
        val remainingDistance = kotlin.math.abs(target - start).coerceIn(0.25f, 1f)
        val effectiveDuration = (durationMs * remainingDistance).roundToLong().coerceAtLeast(180L)
        expandAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = effectiveDuration
            interpolator = when {
                activeLeftRailMode && target >= start -> LEFT_RAIL_EXPAND_BEZIER
                activeLeftRailMode -> LEFT_RAIL_COLLAPSE_BEZIER
                else -> PmFloatingBottomNavView.MAC_DOCK_EASE
            }
            addUpdateListener { anim ->
                val rawT = anim.animatedFraction.coerceIn(0f, 1f)
                val pulse = sin(rawT.toDouble().pow(0.75) * PI).toFloat()
                applyExpandProgress(anim.animatedValue as Float, pulse = pulse)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (expandAnimator === animation) {
                        expandAnimator = null
                    }
                    applyExpandProgress(target, pulse = 0f)
                }
            })
            start()
        }
    }

    private fun applyExpandProgress(
        rawProgress: Float,
        skipCardTransform: Boolean = false,
        pulse: Float = 0f,
    ) {
        if (activeLeftRailMode) {
            applyLeftRailExpandProgress(rawProgress, pulse = pulse, skipCardTransform = skipCardTransform)
            return
        }
        val p = rawProgress.coerceIn(0f, 1f)
        val progressChanged = kotlin.math.abs(p - expandProgress) > 0.0005f
        expandProgress = p

        if (!skipCardTransform) {
            val card = binding.homeMiniPlayer.miniPlayerCard
            val riseDistancePx = dp(26).toFloat()

            if (card.width > 0 && card.height > 0) {
                card.pivotX = when {
                    activeStyle == SettingsPrefs.BottomNavStyle.SingleIsland -> card.width * 0.5f
                    activeCoverPosition == SettingsPrefs.BottomNavCoverPosition.Left -> dp(29).toFloat()
                    else -> (card.width - dp(29)).toFloat().coerceAtLeast(0f)
                }
                card.pivotY = card.height.toFloat()
            }

            val ty = FloatingBottomNavMotionSpec.miniPlayerTranslationY(p, riseDistancePx)
            val targetAlpha = FloatingBottomNavMotionSpec.miniPlayerAlpha(p)
            val targetScaleX = FloatingBottomNavMotionSpec.miniPlayerScaleX(p)
            val targetScaleY = FloatingBottomNavMotionSpec.miniPlayerScaleY(p)

            val visualChanged = progressChanged ||
                card.translationY != ty ||
                card.alpha != targetAlpha ||
                card.scaleX != targetScaleX ||
                card.scaleY != targetScaleY

            card.alpha = targetAlpha
            card.translationY = ty
            card.scaleX = targetScaleX
            card.scaleY = targetScaleY

            if (p <= 0.001f && !activePersistent) {
                card.visibility = View.INVISIBLE
                binding.homeMiniPlayer.miniPlayerGlassView.samplingTranslationYOffset = 0f
            } else {
                val becameVisible = card.visibility != View.VISIBLE
                if (becameVisible) {
                    card.visibility = View.VISIBLE
                }
                binding.homeMiniPlayer.miniPlayerGlassView.samplingTranslationYOffset = ty
                if (visualChanged || becameVisible) {
                    binding.homeMiniPlayer.miniPlayerGlassView.notifyBackdropChanged()
                }
            }
        }

        binding.floatingNavView.setMiniPlayerExpandProgress(p)
    }

    private fun applyLeftRailExpandProgress(
        rawProgress: Float,
        pulse: Float,
        skipCardTransform: Boolean,
    ) {
        val p = rawProgress.coerceIn(0f, 1f)
        expandProgress = p
        expandMotionPulse = pulse

        val card = binding.homeMiniPlayer.miniPlayerCard
        if (!skipCardTransform) {
            if (card.visibility != View.VISIBLE) {
                card.visibility = View.VISIBLE
            }
            card.alpha = 1f
            card.translationY = 0f

            val cardH = card.height.takeIf { it > 0 } ?: resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
            val cardW = card.width.takeIf { it > 0 } ?: cardH
            val collapsedW = cardH.toFloat()
            val fullW = cardW.toFloat().coerceAtLeast(collapsedW)
            val revealW = collapsedW + (fullW - collapsedW) * p
            card.horizontalRevealWidthPx = if (p >= 0.999f) -1f else revealW

            // 以左下角封面正圆中心为锚点，展开时轻微胀大、收起时轻微内收，回落至 1.0，增强灵动感
            card.pivotX = collapsedW * 0.5f
            card.pivotY = cardH * 0.5f
            val scaleDelta = if (expandMotionExpanding) 0.032f * pulse else -0.032f * pulse
            val scale = 1f + scaleDelta
            card.scaleX = scale
            card.scaleY = scale

            val contentAlpha = ((p - 0.14f) / 0.56f).coerceIn(0f, 1f)
            binding.homeMiniPlayer.miniPlayerSongTitle.alpha = contentAlpha
            binding.homeMiniPlayer.miniPlayerPlayHost.alpha = contentAlpha
            binding.homeMiniPlayer.miniPlayerQueueHost.alpha = contentAlpha

            binding.homeMiniPlayer.miniPlayerCoverProgressRing.visibility = View.VISIBLE
            binding.homeMiniPlayer.miniPlayerCoverCountdownRing.visibility = View.VISIBLE
            binding.homeMiniPlayer.miniPlayerCoverProgressRing.alpha = (1f - p * 1.45f).coerceIn(0f, 1f)
            binding.homeMiniPlayer.miniPlayerCoverCountdownRing.alpha = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)

            binding.homeMiniPlayer.miniPlayerGlassView.samplingTranslationYOffset = 0f
            binding.homeMiniPlayer.miniPlayerGlassView.notifyBackdropChanged()
        }
    }

    private fun startAutoCollapseCountdown() {
        cancelAutoCollapseCountdown()
        if (activeLeftRailMode) {
            if (!miniPlayerExpanded) return
            binding.homeMiniPlayer.miniPlayerCoverCountdownRing.startCountdown(
                durationMs = FloatingBottomNavMotionSpec.AUTO_COLLAPSE_DURATION_MS,
                onFinished = {
                    if (activeLeftRailMode && miniPlayerExpanded) {
                        collapseMiniPlayer(animated = true)
                    }
                },
            )
            return
        }
        if (!activeStyle.isFloating || activePersistent || !miniPlayerExpanded) return
        binding.homeMiniPlayer.miniPlayerCollapseRing.startCountdown(
            durationMs = FloatingBottomNavMotionSpec.AUTO_COLLAPSE_DURATION_MS,
            onFinished = {
                if (activeStyle.isFloating && !activePersistent && miniPlayerExpanded) {
                    collapseMiniPlayer(animated = true)
                }
            },
        )
        if (activeStyle == SettingsPrefs.BottomNavStyle.DualIsland) {
            binding.floatingNavView.startOrbCollapseCountdown(
                durationMs = FloatingBottomNavMotionSpec.AUTO_COLLAPSE_DURATION_MS,
            )
        }
    }

    private fun cancelAutoCollapseCountdown() {
        binding.homeMiniPlayer.miniPlayerCollapseRing.cancelCountdown()
        binding.homeMiniPlayer.miniPlayerCoverCountdownRing.cancelCountdown()
        binding.floatingNavView.cancelOrbCollapseCountdown()
    }

    private fun publishBottomContentInset() {
        val miniHeight = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        _leftContentInsetFlow.value = if (activeLeftRailMode) {
            binding.leftNavRailView.visualIslandWidthPx() + dp(12)
        } else {
            0
        }
        val bottomInset = when {
            activeTabletTopNavMode -> miniHeight + dp(28) + latestNavBarInsetBottomPx
            activeLeftRailMode -> latestNavBarInsetBottomPx + dp(24)
            activeStyle.isFloating -> {
                val floatingHeight = binding.floatingNavView.visualIslandHeightPx()
                val baseHeight = floatingHeight + dp(10) + latestNavBarInsetBottomPx
                val extra = if (activePersistent) {
                    dp(8) + miniHeight + dp(12)
                } else {
                    dp(16)
                }
                baseHeight + extra
            }
            else -> {
                val navHeight = binding.navigationBar.height.takeIf { it > 0 }
                    ?: (dp(28) + resources.getDimensionPixelSize(R.dimen.home_bottom_nav_height) +
                        baseBottomNavPadding + latestNavBarInsetBottomPx)
                navHeight + dp(44)
            }
        }
        _bottomContentInsetFlow.value = bottomInset
        if (tabletChromeStageWidthPx > 0) {
            val overlap = if (activeTabletTopNavMode) 0 else resolveTabletDrawerChromeOverlap(bottomInset, miniHeight)
            binding.secondaryDrawerHost.setBottomChromeOverlap(overlap)
            _secondaryBottomContentInsetFlow.value = latestNavBarInsetBottomPx + secondaryImeSteadyExtraPx + dp(24)
        } else {
            binding.secondaryDrawerHost.setBottomChromeOverlap(0)
            _secondaryBottomContentInsetFlow.value = miniHeight + dp(16) + latestNavBarInsetBottomPx +
                secondaryImeSteadyExtraPx + dp(12)
        }
    }

    private fun resolveTabletDrawerChromeOverlap(bottomInset: Int, miniHeight: Int): Int {
        val stageW = tabletChromeStageWidthPx
        val drawerLeft = stageW - tabletDrawerWidthPx
        val mini = binding.homeMiniPlayer.root
        val maxChromeW = minOf(stageW, resources.getDimensionPixelSize(R.dimen.pm_bottom_chrome_max_width))
        val miniRight = if (mini.width > 0) {
            mini.right
        } else if (activeLeftRailMode) {
            latestSafeLeftPx + dp(24) + computeLeftRailMiniPlayerMaxWidthPx()
        } else {
            (stageW + maxChromeW) / 2
        }
        val navRight: Float
        val navHeight: Int
        val miniTopFromBottom: Int
        var reservedBottom = latestNavBarInsetBottomPx
        when {
            activeLeftRailMode -> {
                navRight = 0f
                navHeight = 0
                miniTopFromBottom = latestNavBarInsetBottomPx + dp(14) + miniHeight
            }
            activeStyle.isFloating -> {
                val nav = binding.floatingNavView
                navRight = (if (nav.width > 0) nav.right - dp(14) else (stageW + maxChromeW) / 2) +
                    tabletDrawerFullShiftX
                val bottomMargin = (latestNavBarInsetBottomPx - dp(4)).coerceAtLeast(0)
                navHeight = bottomMargin + maxOf(nav.height, nav.visualIslandHeightPx() + dp(24))
                miniTopFromBottom = navHeight + miniHeight
            }
            else -> {
                navRight = stageW.toFloat()
                val barHeight = binding.navigationBar.height.takeIf { it > 0 } ?: (bottomInset - dp(44))
                // 经典底栏已经把抽屉所在的内容容器推到它上方。
                reservedBottom += barHeight
                navHeight = barHeight + ceil(binding.bottomNavGlassView.effectiveFeatherHeightPx).toInt()
                miniTopFromBottom = barHeight + miniHeight - classicMiniOverlapPx.roundToInt()
            }
        }
        val gapPx = dp(6)
        return maxOf(
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(
                drawerLeft, navRight, navHeight, reservedBottom, gapPx,
            ),
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(
                drawerLeft, miniRight + tabletDrawerFullShiftX, miniTopFromBottom, reservedBottom, gapPx,
            ),
        )
    }

    private fun updateBottomNavGlassBounds() {
        val glass = binding.bottomNavGlassView
        if (glass.visibility == View.GONE) return
        val navHeight = binding.navigationBar.height.takeIf { it > 0 } ?: return
        val featherPx = ceil(glass.effectiveFeatherHeightPx).toInt()
        val totalHeight = (navHeight + featherPx).coerceAtLeast(1)
        if (glass.layoutParams.height != totalHeight) {
            glass.updateLayoutParams { height = totalHeight }
        }
        glass.activeSolidHeightPx = navHeight.toFloat()
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    companion object {
        private const val TABLET_MINI_PLAYER_WIDTH_RATIO = 1.68f
        private const val LEFT_RAIL_MINI_PLAYER_MAX_WIDTH_FRACTION = 0.40f
        private const val LEFT_RAIL_EXPAND_DURATION_MS = 680L
        private const val LEFT_RAIL_COLLAPSE_DURATION_MS = 560L
        private const val MINI_BACKDROP_ALPHA_THRESHOLD = 0.01f
        private const val SECONDARY_MINI_HIDE_DURATION_MS = 280L
        private val SECONDARY_MINI_HIDE_INTERPOLATOR = PathInterpolator(0.22f, 1f, 0.36f, 1f)

        // 苹果式长尾阻尼缓出贝塞尔曲线：起步柔和、中段顺滑、末尾长减速轻柔落位
        private val LEFT_RAIL_EXPAND_BEZIER = PathInterpolator(0.22f, 0.92f, 0.16f, 1.0f)
        private val LEFT_RAIL_COLLAPSE_BEZIER = PathInterpolator(0.25f, 0.90f, 0.20f, 1.0f)
    }
}
