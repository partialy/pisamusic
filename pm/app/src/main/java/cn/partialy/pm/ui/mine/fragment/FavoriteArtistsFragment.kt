package cn.partialy.pm.ui.mine.fragment

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.databinding.ActivityFavoriteArtistsBinding
import cn.partialy.pm.model.ArtistSummary
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.artist.ArtistRowAdapter
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.artist.FavoriteArtistManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 歌手收藏 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class FavoriteArtistsFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var favorites: FavoriteArtistManager
    @Inject lateinit var musicController: MusicController

    private var _binding: ActivityFavoriteArtistsBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var adapter: ArtistRowAdapter? = null
    private var searchExpand: PmSearchExpandController? = null
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBindingHandle: PmImeBindingHandle? = null

    private var searchOpen = false
    private var query = ""
    private var latestSystemBottomPx = 0
    private var externalBottomInsetPx = 0
    private var steadyExtraImePx = 0
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val hostedInMain: Boolean
        get() = arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, false) == true

    private val secondaryHost: PmSecondaryPageHost?
        get() = context?.findSecondaryPageHost()

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityFavoriteArtistsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        val hostActivity = requireActivity()

        if (useSharedMiniPlayer) {
            binding.homeMiniPlayer.root.isVisible = false
        } else {
            miniPlayerLift = MiniPlayerImeLiftApplier(binding.homeMiniPlayer.root, binding.homeMiniPlayer.miniPlayerGlassView)
        }

        imeBindingHandle = binding.favoriteArtistsRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                latestSystemBottomPx = insets.bottom
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                if (!useSharedMiniPlayer) {
                    val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
                    val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
                    binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                        bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
                    }
                }
                applyListBottomPadding(useSharedMiniPlayer)
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyListBottomPadding(useSharedMiniPlayer = false)
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )

        val rowAdapter = ArtistRowAdapter(
            click = { ref -> activity?.let { ArtistProfileActivity.start(it, ref) } },
            remove = { ref ->
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        favorites.remove(ref.key)
                        activity?.let { PmMessage.success(it, "已取消收藏") }
                    } catch (_: Exception) {
                        activity?.let { PmMessage.error(it, "取消收藏失败") }
                    }
                }
            },
        )
        adapter = rowAdapter
        binding.favoriteRecycler.apply {
            layoutManager = LinearLayoutManager(hostActivity)
            adapter = rowAdapter
            itemAnimator = null
            applyAppearanceFromPrefs()
        }

        binding.backButton.setOnClickListener { if (!closeSearch()) closePage() }
        binding.favoriteRefresh.setOnRefreshListener {
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    favorites.refresh()
                } finally {
                    _binding?.favoriteRefresh?.isRefreshing = false
                    render()
                }
            }
        }

        searchExpand = PmSearchExpandController(binding.inlineSearchWrap)
        binding.btnInlineSearch.setOnClickListener { if (searchOpen) closeSearch() else openSearch() }
        binding.inlineSearchCollapse.setOnClickListener { closeSearch() }
        binding.inlineSearchClear.setOnClickListener { binding.inlineSearchInput.text.clear() }
        binding.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            binding.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (query != next) {
                query = next
                render()
            }
        }
        binding.inlineSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }

        if (!useSharedMiniPlayer) {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity as BaseActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    favorites.favorites.collect {
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "artists",
                            fragment = this@FavoriteArtistsFragment,
                            host = secondaryHost,
                            markReady = true,
                        ) {
                            if (_binding != null) render()
                        }
                    }
                }
                if (useSharedMiniPlayer) {
                    val host = secondaryHost ?: return@repeatOnLifecycle
                    launch {
                        host.secondaryBottomContentInsetFlow.collectLatest { inset ->
                            externalBottomInsetPx = inset
                            applyListBottomPadding(useSharedMiniPlayer = true)
                        }
                    }
                }
            }
        }

        if (hostedInMain) {
            applySystemBarAppearance()
        }
    }

    override fun onResume() {
        super.onResume()
        _binding?.favoriteRecycler?.applyAppearanceFromPrefs()
    }

    override fun onSecondaryBackPressed(): Boolean = closeSearch()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            hideKeyboard()
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val b = _binding ?: return
        val hostActivity = activity ?: return
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, b.root).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private fun closePage() {
        hideKeyboard()
        if (hostedInMain) {
            val host = secondaryHost
            if (host != null) {
                host.closeSecondaryPage(this)
                return
            }
        }
        activity?.finish()
    }

    private fun applyListBottomPadding(useSharedMiniPlayer: Boolean) {
        val b = _binding ?: return
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val fallbackBottom = latestSystemBottomPx + miniHeightPx + miniBottomBase + dp(20)
        val resolvedBottom = if (useSharedMiniPlayer) {
            requireContext().resolveSecondaryListBottomPadding(externalBottomInsetPx, fallbackBottom)
        } else {
            fallbackBottom + steadyExtraImePx
        }
        b.favoriteRecycler.updatePadding(bottom = resolvedBottom)
    }

    private fun render() {
        val b = _binding ?: return
        val all = favorites.favorites.value
        b.artistCountText.text = "${all.size} 位"
        val filtered = all
            .filter { query.isBlank() || it.ref.name.contains(query, ignoreCase = true) }
            .map { ArtistSummary(it.ref) }
        adapter?.submitList(filtered)
        b.favoriteState.isVisible = filtered.isEmpty()
        b.favoriteState.stateKind = if (query.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY
        b.favoriteState.text = if (query.isNotEmpty()) "没有匹配的收藏歌手" else "暂无收藏歌手"
    }

    private fun openSearch() {
        val b = _binding ?: return
        val ctx = context ?: return
        searchOpen = true
        b.btnInlineSearch.setColorFilter(ContextCompat.getColor(ctx, R.color.search_brand))
        searchExpand?.show(true, true)
        PmImeActions.showPost(b.inlineSearchInput)
    }

    private fun closeSearch(): Boolean {
        val b = _binding ?: return false
        if (!searchOpen) return false
        val ctx = context ?: return false
        searchOpen = false
        b.btnInlineSearch.setColorFilter(ContextCompat.getColor(ctx, R.color.search_text_secondary))
        b.inlineSearchInput.text.clear()
        b.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand?.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        val b = _binding ?: return
        PmImeActions.hide(b.inlineSearchInput)
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBindingHandle?.dispose()
        imeBindingHandle = null
        searchExpand?.dispose()
        searchExpand = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        _binding?.favoriteRecycler?.adapter = null
        adapter = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val ROUTE_TAG = "favorite_artists"

        fun newInstance(hostedInMain: Boolean = false) = FavoriteArtistsFragment().apply {
            arguments = Bundle().apply {
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
