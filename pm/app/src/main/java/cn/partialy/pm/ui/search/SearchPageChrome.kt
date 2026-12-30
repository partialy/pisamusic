package cn.partialy.pm.ui.search

import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivitySearchBinding
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class SearchScreenMode { INITIAL, SUGGESTIONS, RESULTS }

internal class SearchPageChrome(
    private val binding: ActivitySearchBinding,
    private val useSharedMiniPlayer: Boolean,
    private val screenMode: () -> SearchScreenMode,
    private val onBottomInsetChanged: (Int) -> Unit,
) {
    private val resources get() = binding.root.resources
    private var statusBarTopPx = 0
    private var headerBarHeightPx = (52 * resources.displayMetrics.density).roundToInt()
    private var resultsTabBarHeightPx = (46 * resources.displayMetrics.density).roundToInt()
    private var systemBottomInsetPx = 0
    private var sharedBottomInsetPx = 0
    private var steadyExtraImePx = 0
    private var isSearchFieldScrolledStyle = false
    private var imeBinding: PmImeBindingHandle? = null
    private val miniPlayerLift = if (!useSharedMiniPlayer) {
        MiniPlayerImeLiftApplier(binding.homeMiniPlayer.root, binding.homeMiniPlayer.miniPlayerGlassView)
    } else {
        null
    }

    val isImeVisible get() = imeBinding?.currentState?.imeVisible == true

    var listBottomPaddingPx = 0
        private set

    fun bind() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)
        binding.searchResultsRecyclerView.applyAppearanceFromPrefs()
        binding.searchPlaylistRecyclerView.applyAppearanceFromPrefs()

        binding.searchHeaderBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != headerBarHeightPx) {
                headerBarHeightPx = h
                updateChromeMetrics()
            }
        }
        binding.searchResultsTabBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != resultsTabBarHeightPx) {
                resultsTabBarHeightPx = h
                updateChromeMetrics()
            }
        }
        binding.searchContentScrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            syncHeaderChrome(notifyBackdrop = true)
        }
        updateInsets()
        updateChromeMetrics()
    }

    fun applyAppearance() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.searchResultsRecyclerView.applyAppearanceFromPrefs()
        binding.searchPlaylistRecyclerView.applyAppearanceFromPrefs()
        updateChromeMetrics()
    }

    private fun updateChromeMetrics() {
        val headerOnlyHeightPx = (statusBarTopPx + headerBarHeightPx).coerceAtLeast(0)
        val resultsTopOffsetPx = (headerOnlyHeightPx + resultsTabBarHeightPx).coerceAtLeast(0)

        if (binding.searchContentScrollView.paddingTop != headerOnlyHeightPx ||
            binding.searchContentScrollView.paddingBottom != listBottomPaddingPx
        ) {
            binding.searchContentScrollView.updatePadding(
                top = headerOnlyHeightPx,
                bottom = listBottomPaddingPx,
            )
        }
        if (binding.suggestionsRecyclerView.paddingTop != headerOnlyHeightPx ||
            binding.suggestionsRecyclerView.paddingBottom != listBottomPaddingPx
        ) {
            binding.suggestionsRecyclerView.updatePadding(
                top = headerOnlyHeightPx,
                bottom = listBottomPaddingPx,
            )
        }
        binding.searchResultsFrame.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            if (topMargin != resultsTopOffsetPx) {
                topMargin = resultsTopOffsetPx
            }
        }

        val maxGlassHeight = headerOnlyHeightPx + ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.headerGlassView.layoutParams.height != maxGlassHeight) {
            binding.headerGlassView.updateLayoutParams { height = maxGlassHeight }
        }

        syncHeaderChrome(notifyBackdrop = true)
    }

    fun syncHeaderChrome(notifyBackdrop: Boolean) {
        val searchScreenMode = screenMode()
        if (searchScreenMode == SearchScreenMode.RESULTS) {
            // 范式二：搜索框 + Tab/音源行固定透明不磨砂，由下方列表独立滚动并启用顶部羽化
            binding.headerGlassView.isVisible = false
            binding.headerGlassView.glassProgress = 0f
            applySearchFieldStyle(scrolled = false)
            return
        }

        // 范式一：发现态 / 联想态启用清透磨砂 + 底部羽化
        binding.headerGlassView.isVisible = true
        val scrollYPx = when (searchScreenMode) {
            SearchScreenMode.INITIAL -> binding.searchContentScrollView.scrollY.toFloat()
            SearchScreenMode.SUGGESTIONS -> binding.suggestionsRecyclerView.computeVerticalScrollOffset().toFloat()
            SearchScreenMode.RESULTS -> 0f
        }
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = scrollYPx,
            density = resources.displayMetrics.density,
        )
        val headerOnlyHeightPx = (statusBarTopPx + headerBarHeightPx).coerceAtLeast(0)
        binding.headerGlassView.activeSolidHeightPx = headerOnlyHeightPx.toFloat()
        binding.headerGlassView.glassProgress = state.glassProgress
        applySearchFieldStyle(scrolled = state.useScrolledFieldStyle)
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun applySearchFieldStyle(scrolled: Boolean) {
        if (isSearchFieldScrolledStyle == scrolled) return
        isSearchFieldScrolledStyle = scrolled
        val padStart = binding.searchLayout.paddingStart
        val padTop = binding.searchLayout.paddingTop
        val padEnd = binding.searchLayout.paddingEnd
        val padBottom = binding.searchLayout.paddingBottom
        binding.searchLayout.setBackgroundResource(
            if (scrolled) R.drawable.bg_search_pill_scrolled else R.drawable.bg_search_pill,
        )
        binding.searchLayout.setPaddingRelative(padStart, padTop, padEnd, padBottom)
    }

    fun setSharedBottomInset(inset: Int) {
        sharedBottomInsetPx = inset
        applyBottomInset()
    }

    private fun updateInsets() {
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val overlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        imeBinding = binding.searchRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                statusBarTopPx = insets.top
                systemBottomInsetPx = insets.bottom
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                if (!useSharedMiniPlayer) {
                    binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                        bottomMargin = miniBottomBase + overlapPx + insets.bottom
                    }
                }
                applyBottomInset()
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyBottomInset()
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )
    }

    private fun applyBottomInset() {
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        listBottomPaddingPx = if (useSharedMiniPlayer) {
            binding.root.context.resolveSecondaryListBottomPadding(
                sharedBottomInsetPx,
                systemBottomInsetPx + miniHeightPx + miniBottomBase,
            )
        } else {
            systemBottomInsetPx + miniHeightPx + miniBottomBase + steadyExtraImePx
        }
        binding.searchResultsRecyclerView.updatePadding(bottom = listBottomPaddingPx)
        binding.searchPlaylistRecyclerView.updatePadding(bottom = listBottomPaddingPx)
        onBottomInsetChanged(listBottomPaddingPx)
        updateChromeMetrics()
    }

    fun dispose() {
        miniPlayerLift?.reset()
        imeBinding?.dispose()
        imeBinding = null
        binding.headerGlassView.bindBackdropSource(null)
        binding.searchContentScrollView.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
    }
}
