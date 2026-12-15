package cn.partialy.pm.ui.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityMainBinding
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.ceil
import kotlin.math.roundToInt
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

    private var activeStyle: SettingsPrefs.BottomNavStyle = SettingsPrefs.BottomNavStyle.SingleIsland
    private var activeCoverPosition: SettingsPrefs.BottomNavCoverPosition = SettingsPrefs.BottomNavCoverPosition.Right
    private var activePersistent: Boolean = false
    private var activeOpenPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode =
        SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
    private var initializedStyle: Boolean = false

    private var miniPlayerExpanded: Boolean = false
    private var expandProgress: Float = 0f
    private var expandAnimator: ValueAnimator? = null

    private val _bottomContentInsetFlow = MutableStateFlow(0)
    val bottomContentInsetFlow: StateFlow<Int> = _bottomContentInsetFlow.asStateFlow()

    private val navLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            updateBottomNavGlassBounds()
            publishBottomContentInset()
        }
    }

    private val floatingNavLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            publishBottomContentInset()
        }
    }

    fun attach() {
        binding.bottomNavGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.TOP
        binding.navigationBar.addOnLayoutChangeListener(navLayoutListener)
        binding.floatingNavView.addOnLayoutChangeListener(floatingNavLayoutListener)
        binding.mainContentBackdrop.onBackdropContentInvalidated = { target ->
            val navGlass = binding.bottomNavGlassView
            val miniGlass = binding.homeMiniPlayer.miniPlayerGlassView
            val floatingNav = binding.floatingNavView
            val navActive = navGlass.visibility == View.VISIBLE && navGlass.frostedGlassEnabled
            val miniActive = miniGlass.visibility == View.VISIBLE && miniGlass.frostedGlassEnabled &&
                binding.homeMiniPlayer.root.visibility == View.VISIBLE
            val floatingActive = floatingNav.visibility == View.VISIBLE
            if (navActive || miniActive || floatingActive) {
                val regionHeight = maxOf(navGlass.height, floatingNav.height + dp(24)) + dp(96)
                if (binding.mainContentBackdrop.isDescendantIntersectingBottomRegion(target, regionHeight)) {
                    if (navActive) navGlass.notifyBackdropChanged()
                    if (miniActive) miniGlass.notifyBackdropChanged()
                    if (floatingActive) floatingNav.notifyBackdropChanged()
                }
            }
        }
    }

    fun updateSystemNavBarInsetBottom(insetBottomPx: Int) {
        latestNavBarInsetBottomPx = insetBottomPx.coerceAtLeast(0)
    }

    fun sync(isDiscoverActive: Boolean) {
        val context = binding.root.context
        SettingsPrefs.ensureBottomNavConfigMigrated(context)
        val isRefreshed = SettingsPrefs.getLayoutMode(context) == SettingsPrefs.LayoutMode.Refreshed
        val style = SettingsPrefs.getBottomNavStyle(context)
        val coverPos = SettingsPrefs.getBottomNavCoverPosition(context)
        val persistent = SettingsPrefs.isFloatingNavMiniPlayerPersistent(context)
        val openPlayerMode = SettingsPrefs.getBottomNavCoverOpenPlayerMode(context)
        val tapHaptic = SettingsPrefs.isBottomNavTapHapticEnabled(context)
        val longPressHaptic = SettingsPrefs.isBottomNavLongPressHapticEnabled(context)
        val dragHaptic = SettingsPrefs.isBottomNavDragHapticEnabled(context)

        val styleChanged = !initializedStyle || activeStyle != style
        val persistentChanged = !initializedStyle || activePersistent != persistent
        activeStyle = style
        activeCoverPosition = coverPos
        activePersistent = persistent
        activeOpenPlayerMode = openPlayerMode
        initializedStyle = true

        if ((styleChanged || persistentChanged) && isPageTransitionActive()) {
            onStructureChanged()
        }

        val contentUnderBottom = isRefreshed || style.isFloating
        updateBottomConstraintIfChanged(binding.mainContentBackdrop, contentUnderBottom)
        updateBottomConstraintIfChanged(binding.viewPager, style.isFloating)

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
            applyClassicChrome(isRefreshed, styleChanged)
        }

        publishBottomContentInset(isRefreshed)
    }

    fun setSelectedTab(tab: PmFloatingBottomNavView.Tab, animate: Boolean = true) {
        binding.floatingNavView.setSelectedTab(tab, animate)
    }

    fun toggleMiniPlayer() {
        if (!activeStyle.isFloating || activePersistent) return
        if (miniPlayerExpanded) {
            collapseMiniPlayer(animated = true)
        } else {
            expandMiniPlayer(animated = true)
        }
    }

    fun expandMiniPlayer(animated: Boolean = true) {
        if (!activeStyle.isFloating) return
        miniPlayerExpanded = true
        if (animated && ValueAnimator.areAnimatorsEnabled()) {
            animateExpandProgress(target = 1f, durationMs = FloatingBottomNavMotionSpec.EXPAND_DURATION_MS)
        } else {
            expandAnimator?.cancel()
            expandAnimator = null
            applyExpandProgress(1f)
        }
        if (!activePersistent) {
            startAutoCollapseCountdown()
        }
    }

    fun collapseMiniPlayer(animated: Boolean = true) {
        if (!activeStyle.isFloating || activePersistent) return
        cancelAutoCollapseCountdown()
        miniPlayerExpanded = false
        if (animated && ValueAnimator.areAnimatorsEnabled()) {
            animateExpandProgress(target = 0f, durationMs = FloatingBottomNavMotionSpec.COLLAPSE_DURATION_MS)
        } else {
            expandAnimator?.cancel()
            expandAnimator = null
            applyExpandProgress(0f)
        }
    }

    fun onMiniPlayerUserInteraction() {
        if (activeStyle.isFloating && !activePersistent && miniPlayerExpanded) {
            startAutoCollapseCountdown()
        }
    }

    fun onHostPause() {
        cancelAutoCollapseCountdown()
    }

    fun onHostResume() {
        if (activeStyle.isFloating && !activePersistent && miniPlayerExpanded) {
            startAutoCollapseCountdown()
        }
    }

    fun isMiniPlayerRestingVisible(): Boolean =
        !activeStyle.isFloating || activePersistent || miniPlayerExpanded

    fun miniPlayerRestingTranslationY(): Float =
        if (activeStyle.isFloating) 0f else classicMiniOverlapPx

    fun collectBottomTransitionCompanions(): List<MiniPlayerPageTransition.CompanionTarget> {
        val list = mutableListOf<MiniPlayerPageTransition.CompanionTarget>()
        if (activeStyle.isFloating) {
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
        expandAnimator?.cancel()
        expandAnimator = null
        cancelAutoCollapseCountdown()
        binding.navigationBar.removeOnLayoutChangeListener(navLayoutListener)
        binding.floatingNavView.removeOnLayoutChangeListener(floatingNavLayoutListener)
        binding.bottomNavGlassView.bindBackdropSource(null)
        binding.floatingNavView.bindBackdropSource(null, null)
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

    private fun applyClassicChrome(isRefreshed: Boolean, styleChanged: Boolean) {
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

        if (isRefreshed) {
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
        } else {
            binding.navigationBar.setBackgroundResource(R.color.home_header_bg)
            binding.bottomNavGlassView.visibility = View.GONE
            binding.bottomNavGlassView.glassProgress = 0f
            binding.bottomNavGlassView.bindBackdropSource(null)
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

    private fun updateMiniPlayerAnchorIfChanged(
        bottomToTopId: Int,
        bottomMarginPx: Int,
        horizontalMarginPx: Int,
    ) {
        val lp = binding.homeMiniPlayer.root.layoutParams as? ConstraintLayout.LayoutParams ?: return
        if (lp.bottomToTop != bottomToTopId ||
            lp.bottomMargin != bottomMarginPx ||
            lp.marginStart != horizontalMarginPx ||
            lp.marginEnd != horizontalMarginPx
        ) {
            binding.homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToTop = bottomToTopId
                bottomMargin = bottomMarginPx
                marginStart = horizontalMarginPx
                marginEnd = horizontalMarginPx
            }
        }
    }

    private fun animateExpandProgress(target: Float, durationMs: Long) {
        expandAnimator?.cancel()
        val start = expandProgress
        if (kotlin.math.abs(target - start) < 0.001f) {
            applyExpandProgress(target)
            return
        }
        if (target > 0f && binding.homeMiniPlayer.miniPlayerCard.visibility != View.VISIBLE) {
            binding.homeMiniPlayer.miniPlayerCard.visibility = View.VISIBLE
        }
        expandAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
            addUpdateListener { anim ->
                applyExpandProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (expandAnimator === animation) {
                        expandAnimator = null
                    }
                    applyExpandProgress(target)
                }
            })
            start()
        }
    }

    private fun applyExpandProgress(rawProgress: Float, skipCardTransform: Boolean = false) {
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
                if (card.visibility != View.INVISIBLE) {
                    card.visibility = View.INVISIBLE
                }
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

    private fun startAutoCollapseCountdown() {
        cancelAutoCollapseCountdown()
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
        binding.floatingNavView.cancelOrbCollapseCountdown()
    }

    private fun publishBottomContentInset(
        isRefreshed: Boolean = SettingsPrefs.getLayoutMode(binding.root.context) == SettingsPrefs.LayoutMode.Refreshed,
    ) {
        if (activeStyle.isFloating) {
            val floatingHeight = binding.floatingNavView.visualIslandHeightPx()
            val baseHeight = floatingHeight + dp(10) + latestNavBarInsetBottomPx
            val extra = if (activePersistent) {
                dp(8) + resources.getDimensionPixelSize(R.dimen.home_mini_player_height) + dp(12)
            } else {
                dp(16)
            }
            _bottomContentInsetFlow.value = baseHeight + extra
            return
        }
        if (!isRefreshed) {
            _bottomContentInsetFlow.value = 0
            return
        }
        val navHeight = binding.navigationBar.height.takeIf { it > 0 }
            ?: (dp(28) + resources.getDimensionPixelSize(R.dimen.home_bottom_nav_height) +
                baseBottomNavPadding + latestNavBarInsetBottomPx)
        _bottomContentInsetFlow.value = navHeight + dp(44)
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
}
