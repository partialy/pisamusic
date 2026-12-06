package cn.partialy.pm.ui.home

import android.graphics.Color
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityMainBinding
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 管理主界面底部导航栏的焕新清透磨砂、顶部羽化、内容穿透约束及子页底部安全留白。
 */
internal class MainBottomChromeController(
    private val binding: ActivityMainBinding,
    private val baseBottomNavPadding: Int,
) {
    private val resources = binding.root.resources
    private val density = resources.displayMetrics.density
    private var latestNavBarInsetBottomPx = 0

    private val _bottomContentInsetFlow = MutableStateFlow(0)
    val bottomContentInsetFlow: StateFlow<Int> = _bottomContentInsetFlow.asStateFlow()

    private val navLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            updateBottomNavGlassBounds()
            publishBottomContentInset()
        }
    }

    fun attach() {
        binding.bottomNavGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.TOP
        binding.navigationBar.addOnLayoutChangeListener(navLayoutListener)
        binding.mainContentBackdrop.onBackdropContentInvalidated = { target ->
            val navGlass = binding.bottomNavGlassView
            val miniGlass = binding.homeMiniPlayer.miniPlayerGlassView
            val navActive = navGlass.visibility == View.VISIBLE && navGlass.frostedGlassEnabled
            val miniActive = miniGlass.visibility == View.VISIBLE && miniGlass.frostedGlassEnabled
            if (navActive || miniActive) {
                val regionHeight = navGlass.height + dp(80)
                if (binding.mainContentBackdrop.isDescendantIntersectingBottomRegion(target, regionHeight)) {
                    if (navActive) navGlass.notifyBackdropChanged()
                    if (miniActive) miniGlass.notifyBackdropChanged()
                }
            }
        }
    }

    fun updateSystemNavBarInsetBottom(insetBottomPx: Int) {
        latestNavBarInsetBottomPx = insetBottomPx.coerceAtLeast(0)
    }

    fun sync(isDiscoverActive: Boolean) {
        val context = binding.root.context
        val isRefreshed = SettingsPrefs.getLayoutMode(context) == SettingsPrefs.LayoutMode.Refreshed

        binding.mainContentBackdrop.updateLayoutParams<ConstraintLayout.LayoutParams> {
            if (isRefreshed) {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToTop = ConstraintLayout.LayoutParams.UNSET
            } else {
                bottomToBottom = ConstraintLayout.LayoutParams.UNSET
                bottomToTop = R.id.navigationBar
            }
        }

        publishBottomContentInset(isRefreshed)

        val useBottomGlass = isRefreshed && !isDiscoverActive
        if (useBottomGlass) {
            binding.navigationBar.setBackgroundColor(Color.TRANSPARENT)
            binding.bottomNavGlassView.applyBottomNavAppearanceFromPrefs()
            binding.bottomNavGlassView.glassProgress = 1f
            binding.bottomNavGlassView.bindBackdropSource(binding.mainContentBackdrop)
            // 仅在 GONE 时设为 VISIBLE；若为 INVISIBLE 说明正在等待转场弹入，禁止提前显露。
            if (binding.bottomNavGlassView.visibility == View.GONE) {
                binding.bottomNavGlassView.visibility = View.VISIBLE
            }
            updateBottomNavGlassBounds()
            binding.bottomNavGlassView.notifyBackdropChanged()
        } else {
            binding.navigationBar.setBackgroundResource(R.color.home_header_bg)
            binding.bottomNavGlassView.visibility = View.GONE
            binding.bottomNavGlassView.glassProgress = 0f
            binding.bottomNavGlassView.bindBackdropSource(null)
        }
    }

    fun release() {
        binding.navigationBar.removeOnLayoutChangeListener(navLayoutListener)
        binding.bottomNavGlassView.bindBackdropSource(null)
        binding.mainContentBackdrop.onBackdropContentInvalidated = null
    }

    private fun publishBottomContentInset(
        isRefreshed: Boolean = SettingsPrefs.getLayoutMode(binding.root.context) == SettingsPrefs.LayoutMode.Refreshed,
    ) {
        if (!isRefreshed) {
            _bottomContentInsetFlow.value = 0
            return
        }
        val navHeight = binding.navigationBar.height.takeIf { it > 0 }
            ?: (dp(28) + resources.getDimensionPixelSize(R.dimen.home_bottom_nav_height) +
                baseBottomNavPadding + latestNavBarInsetBottomPx)
        _bottomContentInsetFlow.value = navHeight + dp(40)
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
