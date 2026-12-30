package cn.partialy.pm.ui.artist.fragment

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.activity.ArtistSongBatchActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityArtistAlbumDetailBinding
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.artist.*
import cn.partialy.pm.ui.dialog.ArtistPickerBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

@AndroidEntryPoint
internal class ArtistAlbumDetailFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var repository: ArtistRepository
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager

    private val viewModel: ArtistAlbumDetailViewModel by viewModels()
    private var _binding: ActivityArtistAlbumDetailBinding? = null
    private val binding get() = checkNotNull(_binding)
    private lateinit var queue: ArtistQueueCoordinator
    private lateinit var songsAdapter: ArtistSongAdapter
    private lateinit var footerAdapter: ArtistListFooterAdapter
    private lateinit var searchExpand: PmSearchExpandController
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBinding: PmImeBindingHandle? = null
    private var systemBottomInsetPx = 0
    private var sharedBottomInsetPx: Int? = null
    private var steadyExtraImePx = 0
    private var isSecondaryForeground = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private var statusBarTopPx = 0
    private var topChromeHeightPx = 0
    private var stickyBarHeightPx = 0
    private var currentVerticalOffset = 0
    private var miniHeaderShown = false
    private var stickyMerged = false
    private var searchOpen = false
    private var query = ""
    private var lastLoadedCover: String? = null
    private var reportedError: Throwable? = null

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val loveManager get() = hostActivity.loveManager
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityArtistAlbumDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val album = readAlbum(arguments)
        if (album == null) {
            view.post { if (_binding?.root === view) closePage() }
            return
        }

        queue = ArtistQueueCoordinator(
            scope = viewLifecycleOwner.lifecycleScope,
            music = musicController,
            roomActive = { hostActivity.baseListenTogetherManager.state.value.enabled },
            onMessage = { PmMessage.info(this, it) },
        )

        val sharedHost = secondaryHost
        sharedBottomInsetPx = sharedHost?.secondaryBottomContentInsetFlow?.value
        binding.homeMiniPlayer.root.isVisible = sharedHost == null
        setupGlassAndInsets()
        setupListAndInteractions()

        if (sharedHost != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect { inset ->
                    sharedBottomInsetPx = inset
                    applyListBottomPadding()
                }
            }
        } else {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        viewModel.start(album)
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.collect { state ->
                val ready = state.songs.items.isNotEmpty() ||
                    state.songs.error != null ||
                    (!state.songs.loading && state.songs.initialized)
                enterTransitionDeferrer.runOrDeferLatest(
                    key = "render",
                    fragment = this@ArtistAlbumDetailFragment,
                    host = secondaryHost,
                    markReady = ready,
                ) {
                    if (_binding != null) render(state)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch { loveManager.loveListFlow.collect { songsAdapter.notifyDataSetChanged() } }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.headerGlassView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderChrome(notifyBackdrop = true)
            if (isSecondaryForeground && !hostActivity.isEmbeddedPlayerOpen()) {
                applySystemBarAppearance()
            }
        }
    }

    override fun onSecondaryBackPressed(): Boolean = _binding != null && closeSearch()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        val view = _binding ?: return
        if (isForeground) {
            applySystemBarAppearance()
        } else if (view.inlineSearchInput.hasFocus()) {
            PmImeActions.hide(view.inlineSearchInput, clearFocus = true)
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, binding.root).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun closePage() {
        hideKeyboard()
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        if (::queue.isInitialized) queue.cancel()
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBinding?.dispose()
        imeBinding = null
        if (::searchExpand.isInitialized) searchExpand.dispose()
        binding.headerGlassView.bindBackdropSource(null)
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        binding.albumRecycler.clearOnScrollListeners()
        binding.albumRecycler.adapter = null
        lastLoadedCover = null
        reportedError = null
        currentVerticalOffset = 0
        miniHeaderShown = false
        stickyMerged = false
        searchOpen = false
        query = ""
        _binding = null
        super.onDestroyView()
    }

    private fun setupGlassAndInsets() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        binding.albumAppBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            currentVerticalOffset = verticalOffset
            syncHeaderChrome(notifyBackdrop = true)
        })
        binding.albumAppBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncHeaderChrome(notifyBackdrop = true)
        }
        stickyBarHeightPx = dp(46)
        binding.albumLoading.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = stickyBarHeightPx + dp(48) }
        binding.albumState.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = stickyBarHeightPx + dp(48) }
        binding.albumRefresh.setProgressViewOffset(false, stickyBarHeightPx, stickyBarHeightPx + dp(56))

        binding.stickyToolbarShell.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = (bottom - top).coerceAtLeast(0)
            if (h > 0 && h != stickyBarHeightPx) {
                stickyBarHeightPx = h
                val wasAtTop = binding.albumRecycler.computeVerticalScrollOffset() <= 0 ||
                    !binding.albumRecycler.canScrollVertically(-1)
                binding.albumRecycler.updatePadding(top = h)
                binding.albumLoading.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = h + dp(48) }
                binding.albumState.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = h + dp(48) }
                binding.albumRefresh.setProgressViewOffset(false, h, h + dp(56))
                if (wasAtTop) {
                    val recycler = binding.albumRecycler
                    recycler.post {
                        (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
                    }
                }
                updateGlassBounds()
                syncHeaderChrome(notifyBackdrop = true)
            }
        }

        val useSharedMiniPlayer = secondaryHost != null
        if (!useSharedMiniPlayer) {
            miniPlayerLift = MiniPlayerImeLiftApplier(binding.homeMiniPlayer.root, binding.homeMiniPlayer.miniPlayerGlassView)
        }
        imeBinding = binding.albumDetailRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                statusBarTopPx = insets.top
                systemBottomInsetPx = insets.bottom
                topChromeHeightPx = statusBarTopPx + dp(52)
                binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                binding.albumCollapsingHeader.minimumHeight = topChromeHeightPx
                binding.albumHero.updatePadding(top = topChromeHeightPx + dp(8))
                if (sharedBottomInsetPx == null) {
                    val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
                    val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
                    binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                        bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
                    }
                }
                applyListBottomPadding()
                updateGlassBounds()
                syncHeaderChrome(notifyBackdrop = true)
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyListBottomPadding()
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

    private fun applyListBottomPadding() {
        val miniHeight = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniMargin = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val fallback = systemBottomInsetPx + miniHeight + miniMargin + dp(20)
        val bottom = if (secondaryHost != null) {
            requireContext().resolveSecondaryListBottomPadding(sharedBottomInsetPx ?: 0, fallback)
        } else {
            fallback + steadyExtraImePx
        }
        binding.albumRecycler.updatePadding(bottom = bottom)
    }

    private fun setupListAndInteractions() {
        songsAdapter = ArtistSongAdapter(
            onSongClick = { play(it) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                songsAdapter.notifySongChanged(song)
            },
            onMoreClick = { song ->
                SongMoreMenu.show(
                    hostActivity,
                    song,
                    SongMoreMenuDependencies(musicController, loveManager, playlistCollectionManager, hostActivity::startSongDownloadFlow),
                )
            },
            onSongLongClick = { openBatch(it) },
        )
        viewLifecycleOwner.observeSongListPlaybackState(musicController, songsAdapter)
        footerAdapter = ArtistListFooterAdapter { viewModel.next() }

        binding.albumRecycler.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = ConcatAdapter(songsAdapter, footerAdapter)
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (binding.headerGlassView.glassProgress > 0.001f) {
                        binding.headerGlassView.notifyBackdropChanged()
                    }
                    if (dy > 0 && query.isEmpty() && !recyclerView.canScrollVertically(1) && viewModel.state.value.songs.error == null) {
                        viewModel.next()
                    }
                }
            })
        }

        binding.albumRefresh.setOnRefreshListener { viewModel.refresh() }
        binding.albumRefresh.setOnChildScrollUpCallback { _, _ ->
            currentVerticalOffset < 0 || binding.albumRecycler.canScrollVertically(-1)
        }

        binding.backButton.setOnClickListener { if (!closeSearch()) closePage() }
        binding.navMiniAlbum.setOnClickListener {
            binding.albumAppBar.setExpanded(true, true)
            binding.albumRecycler.smoothScrollToPosition(0)
        }
        AnchoredPressHelper.attach(binding.heroPlayAlbum, pressedScale = 0.97f, pressedAlpha = 0.9f)
        binding.heroPlayAlbum.setOnClickListener { play(null) }
        AnchoredPressHelper.attach(binding.playAllArea, pressedScale = 0.97f, pressedAlpha = 0.88f)
        binding.playAllArea.setOnClickListener { play(null) }
        binding.btnBatchManage.setOnClickListener { openBatch(null) }
        binding.albumDescription.setOnClickListener {
            binding.albumDescription.maxLines = if (binding.albumDescription.maxLines == 2) Int.MAX_VALUE else 2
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
                render(viewModel.state.value)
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
    }

    private fun render(state: ArtistAlbumState) {
        val album = state.album ?: return
        val renderedBinding = binding
        binding.albumTitle.text = album.title
        binding.navMiniTitle.text = album.title
        SongSourceTagBinder.bind(binding.albumSourceTag, album.key.source)
        SongSourceTagBinder.bind(binding.navSourceTag, album.key.source)

        val artists = album.artists
        binding.albumArtists.isVisible = artists.isNotEmpty()
        if (artists.isNotEmpty()) {
            binding.albumArtists.text = artists.joinToString(" / ") { it.name } + " ›"
            binding.albumArtists.setOnClickListener {
                if (artists.size == 1) ArtistProfileActivity.start(hostActivity, artists.first())
                else ArtistPickerBottomSheet.show(hostActivity, "选择歌手", artists) { ArtistProfileActivity.start(hostActivity, it) }
            }
        }

        val trackTotal = album.trackCount ?: state.songs.total
        val meta = listOfNotNull(
            album.releaseDate?.takeIf(String::isNotBlank),
            trackTotal?.takeIf { it > 0 }?.let { "$it 首" },
        ).joinToString(" · ")
        binding.albumMeta.text = meta
        binding.albumMeta.isVisible = meta.isNotBlank()

        val desc = state.detail?.description?.trim().orEmpty()
        binding.albumDescription.text = desc
        binding.albumDescription.isVisible = desc.isNotBlank()

        val coverUrl = album.coverUrl?.replace("{size}", "480")
        if (lastLoadedCover != coverUrl) {
            lastLoadedCover = coverUrl
            binding.albumCover.load(coverUrl) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
            binding.navMiniCover.load(coverUrl) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
        }

        val canPlay = MusicSourceRuntime.can(album.key.source, MusicCapability.PLAY)
        val visible = filterSongs(state.songs.items)
        val hasSongs = state.songs.items.isNotEmpty()
        binding.heroPlayAlbum.isEnabled = canPlay && hasSongs
        binding.heroPlayAlbum.alpha = if (canPlay && hasSongs) 1f else 0.45f
        binding.playAllArea.isEnabled = canPlay && hasSongs
        binding.playAllArea.alpha = if (canPlay && hasSongs) 1f else 0.45f
        binding.btnBatchManage.isEnabled = visible.isNotEmpty()
        binding.btnBatchManage.alpha = if (visible.isNotEmpty()) 1f else 0.4f

        val countLabel = when {
            query.isNotEmpty() -> "(${visible.size} 首)"
            trackTotal != null && trackTotal > 0 -> "($trackTotal 首)"
            visible.isNotEmpty() -> "(${visible.size} 首)"
            else -> ""
        }
        binding.songsCountText.text = countLabel
        binding.songsCountText.isVisible = countLabel.isNotBlank()

        val wasEmpty = songsAdapter.currentList.isEmpty()
        val footerState = when {
            visible.isEmpty() || query.isNotEmpty() -> ArtistFooterState.HIDDEN
            state.songs.loading -> ArtistFooterState.LOADING
            state.songs.error != null -> ArtistFooterState.RETRY
            state.songs.initialized && state.songs.nextKey == null -> ArtistFooterState.END
            else -> ArtistFooterState.HIDDEN
        }
        songsAdapter.submitList(visible) {
            if (_binding !== renderedBinding) return@submitList
            footerAdapter.submit(footerState)
            if (wasEmpty && visible.isNotEmpty()) {
                (binding.albumRecycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
            }
        }

        val empty = visible.isEmpty()
        val error = state.songs.error
        val loading = state.songs.loading
        binding.albumLoading.isVisible = loading && empty
        binding.albumState.isVisible = empty && !loading
        val failureKind = error?.let { pmPageFailureKind(requireContext(), it) }
        binding.albumState.stateKind = when {
            failureKind != null -> failureKind
            query.isNotEmpty() -> PmStateKind.SEARCH_EMPTY
            else -> PmStateKind.LIST_EMPTY
        }
        binding.albumState.text = when {
            failureKind == PmStateKind.NETWORK -> "网络连接失败，点击重试"
            error != null -> "加载失败，点击重试"
            query.isNotEmpty() -> "没有匹配结果"
            else -> "暂无歌曲"
        }
        binding.albumState.setOnClickListener(if (error != null) View.OnClickListener { viewModel.refresh() } else null)
        if (!empty && error != null && reportedError !== error) {
            reportedError = error
            PmMessage.info(this, if (failureKind == PmStateKind.NETWORK) "网络连接失败" else "加载失败")
        } else if (error == null) {
            reportedError = null
        }
        if (!loading) binding.albumRefresh.isRefreshing = false
    }

    private fun play(selected: SongInfo?) {
        val state = viewModel.state.value
        val album = state.album ?: return
        queue.play(
            source = album.key.source,
            queueId = "album:${album.key.source}:${album.key.albumId}",
            title = album.title,
            loaded = state.songs.items,
            nextKey = state.songs.nextKey,
            initialized = state.songs.initialized,
            selected = selected,
        ) { cursor -> repository.albumTracks(album.key, cursor) }
    }

    private fun openBatch(selected: SongInfo?) {
        val album = viewModel.state.value.album ?: return
        val songs = filterSongs(viewModel.state.value.songs.items)
        if (songs.isEmpty()) return
        ArtistSongBatchActivity.start(
            context = requireContext(),
            title = album.title,
            songs = songs,
            initialSelectedKey = selected?.let(::playlistSongKey),
        )
    }

    private fun filterSongs(items: List<SongInfo>): List<SongInfo> =
        if (query.isBlank()) items
        else items.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.artist.contains(query, ignoreCase = true)
        }

    private fun openSearch() {
        searchOpen = true
        binding.btnInlineSearch.setColorFilter(resources.getColor(R.color.search_brand, requireContext().theme))
        searchExpand.show(true, true)
        PmImeActions.showPost(binding.inlineSearchInput)
    }

    private fun closeSearch(): Boolean {
        if (!searchOpen) return false
        searchOpen = false
        binding.btnInlineSearch.setColorFilter(resources.getColor(R.color.search_text_secondary, requireContext().theme))
        binding.inlineSearchInput.text.clear()
        binding.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        PmImeActions.hide(binding.inlineSearchInput)
    }

    private fun updateGlassBounds() {
        val maxH = topChromeHeightPx + stickyBarHeightPx + ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.headerGlassView.layoutParams.height != maxH) {
            binding.headerGlassView.updateLayoutParams { height = maxH }
        }
    }

    private fun syncHeaderChrome(notifyBackdrop: Boolean) {
        val scrolledPx = (-currentVerticalOffset).coerceAtLeast(0).toFloat()
        val glassProgress = ((scrolledPx - dp(4)) / dp(28).coerceAtLeast(1)).coerceIn(0f, 1f)
        val appBarBottom = binding.albumAppBar.height + currentVerticalOffset
        val clampedStickyY = appBarBottom.toFloat().coerceAtLeast(topChromeHeightPx.toFloat())
        val totalScrollRange = binding.albumAppBar.totalScrollRange
        val merged = totalScrollRange > 0 && (clampedStickyY - topChromeHeightPx) <= 2f && glassProgress >= 0.94f

        binding.stickyToolbarShell.translationY = clampedStickyY
        binding.headerGlassView.activeSolidHeightPx =
            if (merged) (topChromeHeightPx + stickyBarHeightPx).toFloat() else topChromeHeightPx.toFloat()
        binding.headerGlassView.glassProgress = glassProgress

        if (stickyMerged != merged) {
            stickyMerged = merged
            binding.inlineSearchBox.setBackgroundResource(
                if (merged) R.drawable.bg_pm_search_inline_stuck else R.drawable.bg_pm_search_inline,
            )
        }

        val heroTrigger = (binding.albumHero.height - topChromeHeightPx).coerceAtLeast(dp(72))
        val showMini = scrolledPx >= heroTrigger * 0.62f
        if (miniHeaderShown != showMini) {
            miniHeaderShown = showMini
            binding.navMiniAlbum.isClickable = showMini
            binding.navMiniAlbum.isFocusable = showMini
            binding.navMiniAlbum.animate().cancel()
            binding.navMiniAlbum.animate()
                .alpha(if (showMini) 1f else 0f)
                .translationY(if (showMini) 0f else dp(6).toFloat())
                .setDuration(180L)
                .start()
        }

        if (notifyBackdrop && glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    companion object {
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_ALBUM_ID = "albumId"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COVER = "cover"
        private const val EXTRA_RELEASE = "release"
        private const val EXTRA_COUNT = "count"

        const val ROUTE_TAG = "artist_album_detail"

        fun newArguments(album: ArtistAlbum): Bundle = Bundle().apply {
            putString(EXTRA_SOURCE, album.key.source.name)
            putString(EXTRA_ALBUM_ID, album.key.albumId)
            putString(EXTRA_TITLE, album.title)
            putString(EXTRA_COVER, album.coverUrl)
            putString(EXTRA_RELEASE, album.releaseDate)
            putLong(EXTRA_COUNT, album.trackCount ?: -1L)
        }

        private fun readAlbum(args: Bundle?): ArtistAlbum? = runCatching {
            ArtistAlbum(
                key = ArtistAlbumKey(
                    SongType.valueOf(args?.getString(EXTRA_SOURCE).orEmpty()),
                    args?.getString(EXTRA_ALBUM_ID).orEmpty(),
                ),
                title = args?.getString(EXTRA_TITLE).orEmpty(),
                coverUrl = args?.getString(EXTRA_COVER),
                releaseDate = args?.getString(EXTRA_RELEASE),
                trackCount = args?.getLong(EXTRA_COUNT, -1)?.takeIf { it >= 0 },
            )
        }.getOrNull()
    }
}
