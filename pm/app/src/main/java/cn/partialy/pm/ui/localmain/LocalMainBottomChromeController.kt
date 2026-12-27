package cn.partialy.pm.ui.localmain

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityLocalMainBinding
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * 纯本地模式底部导航（「曲库 / 工具」）与悬浮迷你播放器协调器：
 * 联动 [SettingsPrefs] 的底栏风格（悬浮单岛 / 经典通栏）与底栏材质（磨砂 / 液态玻璃 / 经典）。
 */
internal class LocalMainBottomChromeController(
    private val binding: ActivityLocalMainBinding,
) {
    private val resources = binding.root.resources
    private val density = resources.displayMetrics.density
    private val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
    private fun dp(value: Int): Int = (value * density).roundToInt()

    private var navBarInsetBottomPx: Int = 0
    private var selectedTabIndex: Int = 0
    private var chromeVisible: Boolean = true
    private var indicatorAnimator: ValueAnimator? = null
    private var isFloatingStyle: Boolean = true

    private val _bottomContentInsetFlow = MutableStateFlow(0)
    val bottomContentInsetFlow: StateFlow<Int> = _bottomContentInsetFlow.asStateFlow()

    private val pillOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private val navLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            updateClassicGlassBounds()
            publishBottomContentInset()
        }
    }

    fun attach() = with(binding) {
        localFloatingNavCard.outlineProvider = pillOutlineProvider
        localFloatingNavCard.clipToOutline = true
        localBottomNavGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.TOP
        localClassicNavBar.addOnLayoutChangeListener(navLayoutListener)
        localFloatingNavHost.addOnLayoutChangeListener(navLayoutListener)

        localContentBackdrop.onBackdropContentInvalidated = { target ->
            val floatingActive = localFloatingNavHost.isVisible && localFloatingNavGlass.frostedGlassEnabled
            val classicActive = localBottomNavGlassView.isVisible && localBottomNavGlassView.frostedGlassEnabled
            val miniActive = homeMiniPlayer.root.isVisible && homeMiniPlayer.miniPlayerGlassView.frostedGlassEnabled
            if (floatingActive || classicActive || miniActive) {
                val regionHeight = maxOf(
                    localBottomNavGlassView.height,
                    localFloatingNavHost.height + dp(24),
                ) + dp(96)
                if (localContentBackdrop.isDescendantIntersectingBottomRegion(target, regionHeight)) {
                    if (floatingActive) localFloatingNavGlass.notifyBackdropChanged()
                    if (classicActive) localBottomNavGlassView.notifyBackdropChanged()
                    if (miniActive) homeMiniPlayer.miniPlayerGlassView.notifyBackdropChanged()
                }
            }
        }
        syncFromPrefs()
    }

    fun updateSystemNavBarInsetBottom(insetBottomPx: Int) {
        navBarInsetBottomPx = insetBottomPx.coerceAtLeast(0)
        applyInsets()
    }

    fun syncFromPrefs() = with(binding) {
        val context = root.context
        val style = SettingsPrefs.getBottomNavStyle(context)
        val effect = SettingsPrefs.getBottomNavEffect(context)
        isFloatingStyle = style.isFloating

        localFloatingNavHost.isVisible = chromeVisible && isFloatingStyle
        localClassicNavBar.isVisible = chromeVisible && !isFloatingStyle

        if (isFloatingStyle) {
            localBottomNavGlassView.visibility = View.GONE
            localBottomNavGlassView.bindBackdropSource(null)

            val useLiquid = effect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            localFloatingNavGlass.apply {
                featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                edgeFeatherEnabled = false
                useBottomNavLiquidMaterial = true
                frostedGlassEnabled = effect != SettingsPrefs.BottomNavEffect.Classic
                liquidGlassEnabled = useLiquid
                glassProgress = 1f
                if (effect == SettingsPrefs.BottomNavEffect.Classic) {
                    setSurfaceColors(
                        ContextCompat.getColor(context, R.color.home_header_bg),
                        ContextCompat.getColor(context, R.color.home_header_bg),
                    )
                } else {
                    setSurfaceColors(
                        ContextCompat.getColor(context, R.color.floating_nav_glass_surface),
                        ContextCompat.getColor(context, R.color.floating_nav_solid_surface),
                    )
                }
                bindBackdropSource(localContentBackdrop, localFloatingNavCard)
                notifyBackdropChanged()
            }
            homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToTop = R.id.localFloatingNavHost
                bottomMargin = dp(10) + miniOverlapPx
            }
        } else {
            localFloatingNavGlass.bindBackdropSource(null)
            localClassicNavBar.setBackgroundColor(
                if (effect == SettingsPrefs.BottomNavEffect.Classic) {
                    ContextCompat.getColor(context, R.color.home_header_bg)
                } else {
                    Color.TRANSPARENT
                },
            )
            localBottomNavGlassView.apply {
                visibility = if (chromeVisible) View.VISIBLE else View.GONE
                applyBottomNavAppearanceFromPrefs()
                glassProgress = 1f
                bindBackdropSource(localContentBackdrop)
                notifyBackdropChanged()
            }
            homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToTop = R.id.localClassicNavBar
                bottomMargin = dp(8) + miniOverlapPx
            }
        }

        homeMiniPlayer.root.isVisible = chromeVisible
        homeMiniPlayer.miniPlayerGlassView.apply {
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            if (chromeVisible) {
                bindBackdropSource(localContentBackdrop, homeMiniPlayer.miniPlayerCard)
                notifyBackdropChanged()
            } else {
                bindBackdropSource(null)
            }
        }

        applyInsets()
        setSelectedTab(selectedTabIndex, animate = false)
    }

    fun setBottomChromeVisible(visible: Boolean) {
        if (chromeVisible == visible) return
        chromeVisible = visible
        syncFromPrefs()
    }

    fun setSelectedTab(index: Int, animate: Boolean = true) = with(binding) {
        val coerced = index.coerceIn(0, 1)
        selectedTabIndex = coerced

        val activeColor = ContextCompat.getColor(root.context, R.color.floating_nav_tab_active)
        val inactiveColor = ContextCompat.getColor(root.context, R.color.floating_nav_tab_inactive)

        val libColor = if (coerced == 0) activeColor else inactiveColor
        val toolsColor = if (coerced == 1) activeColor else inactiveColor

        localIslandLibraryIcon.setColorFilter(libColor)
        localIslandLibraryLabel.setTextColor(libColor)
        localIslandToolsIcon.setColorFilter(toolsColor)
        localIslandToolsLabel.setTextColor(toolsColor)

        localClassicLibraryIcon.setColorFilter(libColor)
        localClassicLibraryLabel.setTextColor(libColor)
        localClassicLibraryLabel.setTypeface(null, if (coerced == 0) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        localClassicToolsIcon.setColorFilter(toolsColor)
        localClassicToolsLabel.setTextColor(toolsColor)
        localClassicToolsLabel.setTypeface(null, if (coerced == 1) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

        val targetX = if (coerced == 0) 0f else dp(108).toFloat()
        indicatorAnimator?.cancel()
        if (animate && ValueAnimator.areAnimatorsEnabled() && localFloatingNavIndicator.isLaidOut) {
            val startX = localFloatingNavIndicator.translationX
            indicatorAnimator = ValueAnimator.ofFloat(startX, targetX).apply {
                duration = 280L
                interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
                addUpdateListener { va ->
                    localFloatingNavIndicator.translationX = va.animatedValue as Float
                }
                start()
            }
        } else {
            localFloatingNavIndicator.translationX = targetX
        }
    }

    fun notifyBackdropChanged() = with(binding) {
        if (localFloatingNavHost.isVisible && localFloatingNavGlass.frostedGlassEnabled) {
            localFloatingNavGlass.notifyBackdropChanged()
        }
        if (localBottomNavGlassView.isVisible && localBottomNavGlassView.frostedGlassEnabled) {
            localBottomNavGlassView.notifyBackdropChanged()
        }
        if (homeMiniPlayer.root.isVisible && homeMiniPlayer.miniPlayerGlassView.frostedGlassEnabled) {
            homeMiniPlayer.miniPlayerGlassView.notifyBackdropChanged()
        }
    }

    private fun applyInsets() = with(binding) {
        localFloatingNavHost.updateLayoutParams<ConstraintLayout.LayoutParams> {
            bottomMargin = navBarInsetBottomPx + dp(14)
        }
        localClassicNavBar.updatePadding(bottom = navBarInsetBottomPx)
        updateClassicGlassBounds()
        publishBottomContentInset()
    }

    private fun updateClassicGlassBounds() {
        with(binding) {
            if (isFloatingStyle || !chromeVisible) return@with
            val barHeight = localClassicNavBar.height.takeIf { it > 0 } ?: (dp(56) + navBarInsetBottomPx)
            val featherPx = if (localBottomNavGlassView.edgeFeatherEnabled) {
                SettingsPrefs.getHeaderFeatherHeightDp(root.context) * density
            } else {
                0f
            }
            val targetHeight = (barHeight + featherPx).roundToInt()
            if (localBottomNavGlassView.layoutParams.height != targetHeight) {
                localBottomNavGlassView.updateLayoutParams { height = targetHeight }
            }
            localBottomNavGlassView.activeSolidHeightPx = barHeight.toFloat()
        }
    }

    private fun publishBottomContentInset() {
        with(binding) {
            if (!chromeVisible) {
                _bottomContentInsetFlow.value = navBarInsetBottomPx + dp(12)
                return@with
            }
            val miniH = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
            val navH = if (isFloatingStyle) {
                dp(54) + dp(14) + dp(10)
            } else {
                dp(56) + dp(8)
            }
            _bottomContentInsetFlow.value = navBarInsetBottomPx + navH + miniH + dp(16)
        }
    }

    fun release() {
        indicatorAnimator?.cancel()
        indicatorAnimator = null
        binding.localClassicNavBar.removeOnLayoutChangeListener(navLayoutListener)
        binding.localFloatingNavHost.removeOnLayoutChangeListener(navLayoutListener)
        binding.localContentBackdrop.onBackdropContentInvalidated = null
    }
}
