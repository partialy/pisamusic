package cn.partialy.pm.ui.mine.fragment

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.OnlinePlaylistBatchActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteAuthException
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteRefreshResult
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSnapshot
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSource
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoritesRepository
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.message.MessageHandle
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailHeaderController
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailInteractionController
import cn.partialy.pm.ui.playlistdetail.PlaylistHeaderArtwork
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.search.PlaylistSongSearchFragment
import cn.partialy.pm.ui.search.PlaylistSongSearchSession
import cn.partialy.pm.ui.search.PlaylistSongSearchSessionStore
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** KG / WY / QQ 三方红心收藏详情页（远端只读镜像，红心操作仍写入本 App「我的收藏」）。 */
@AndroidEntryPoint
class ThirdPartyFavoritesFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var thirdPartyFavoritesRepository: ThirdPartyFavoritesRepository
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var source: ThirdPartyFavoriteSource
    private var _binding: ActivityPlaylistDetailBinding? = null
    private val binding get() = checkNotNull(_binding)
    private var pageHeader: PlaylistDetailHeaderController? = null
    private var contentAdapter: PlaylistDetailContentAdapter? = null
    private var interactionController: PlaylistDetailInteractionController? = null
    private var searchOverlay: HostSearchOverlayController? = null
    private var searchSession: PlaylistSongSearchSession? = null
    private var searchSessionToken: String? = null
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private val batchLongPressGuard = BatchLongPressGuard()

    private var latestSnapshot: ThirdPartyFavoriteSnapshot? = null
    private var refreshing = false
    private var manualLoadingHandle: MessageHandle? = null
    private var isSecondaryForeground = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val loveManager get() = hostActivity.loveManager
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private fun createContentAdapter() = PlaylistDetailContentAdapter(
        onSongClick = ::playFromSong,
        isSongLiked = { loveManager.isSongInLoveList(it) },
        onLoveClick = { song ->
            loveManager.toggleLikeStatus(song)
            contentAdapter?.notifySongChanged(song)
            searchOverlay?.notifySongChanged(song)
            searchSession?.notifySongChanged(song)
        },
        onMoreClick = ::openSongMoreMenu,
        onSongLongClick = { song ->
            openBatchSelection(initialSelectedKey = playlistSongKey(song))
        },
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityPlaylistDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    @OptIn(UnstableApi::class)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        source = ThirdPartyFavoriteSource.fromWire(arguments?.getString(EXTRA_SOURCE)) ?: run {
            view.post { if (_binding?.root === view) closePage() }
            return
        }

        val act = hostActivity
        val sharedHost = secondaryHost
        val headerController = PlaylistDetailHeaderController(binding.playlistHeader).also { pageHeader = it }
        val contentAdapter = createContentAdapter().also { this.contentAdapter = it }
        val title = getString(source.titleRes)
        binding.backButton.setOnClickListener { if (!onSecondaryBackPressed()) closePage() }
        binding.shareButton.isVisible = false
        binding.moreButton.setOnClickListener {
            PlaylistActionBottomSheet.show(
                activity = act,
                playlist = buildCanonicalPlaylist(contentAdapter.currentSongs),
                onRefresh = ::triggerManualRefresh,
                allowCollectAndShare = false,
                refreshLabelRes = R.string.third_party_fav_refresh_action,
            )
        }

        viewLifecycleOwner.observeSongListPlaybackState(musicController, contentAdapter)
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(act)
            adapter = contentAdapter
            itemAnimator = null
        }

        headerController.updateHeader(
            title = title,
            description = getString(source.introRes),
            artwork = PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach),
            trackCountText = getString(R.string.playlist_zero_tracks),
        )
        headerController.setSearchEnabled(true)
        headerController.updateCollectionState(
            visible = true,
            enabled = false,
            collected = true,
        )

        val playAll: () -> Unit = {
            contentAdapter.currentSongs.takeIf { it.isNotEmpty() }?.let { songs ->
                musicController.setPlayListLazy(
                    songs,
                    startIndex = 0,
                    origin = QueueOriginMetadata("third_party_fav_${source.wire}", title),
                )
            }
        }
        val overlay = if (sharedHost == null) {
            HostSearchOverlayController.forSongs(
                activity = act,
                binding = binding.searchOverlay,
                musicController = musicController,
                underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
                isSongLiked = { loveManager.isSongInLoveList(it) },
                onSongClick = ::playFromSong,
                onPlayAll = { playAll() },
                onLoveClick = { song ->
                    loveManager.toggleLikeStatus(song)
                    contentAdapter.notifySongChanged(song)
                    searchOverlay?.notifySongChanged(song)
                    searchSession?.notifySongChanged(song)
                },
                onMoreClick = ::openSongMoreMenu,
                onVisibilityChanged = { visible ->
                    interactionController?.setSearchOverlayVisible(visible)
                },
                lifecycleOwner = viewLifecycleOwner,
            ).also { searchOverlay = it }
        } else {
            null
        }
        val interaction = PlaylistDetailInteractionController.attach(
            activity = act,
            binding = binding,
            headerController = headerController,
            contentAdapter = contentAdapter,
            onPlayAll = playAll,
            onToggleCollect = {},
            onSearchRequested = {
                val hint = getString(R.string.playlist_search_hint_with_title, title)
                if (sharedHost != null && !act.isEmbeddedPlayerOpen()) {
                    val activeSession = searchSession ?: PlaylistSongSearchSession(
                        hint = hint,
                        initialSongs = contentAdapter.currentSongs,
                        initialEmptyMessageRes = R.string.loved_songs_empty_hint,
                        isSongLiked = { loveManager.isSongInLoveList(it) },
                        onSongClick = ::playFromSong,
                        onPlayAll = { playAll() },
                        onLoveClick = { song ->
                            loveManager.toggleLikeStatus(song)
                            contentAdapter.notifySongChanged(song)
                            searchOverlay?.notifySongChanged(song)
                        },
                        onMoreClick = ::openSongMoreMenu,
                    ).also {
                        searchSession = it
                        searchSessionToken = PlaylistSongSearchSessionStore.put(it)
                    }
                    activeSession.hint = hint
                    activeSession.updateSongs(contentAdapter.currentSongs, R.string.loved_songs_empty_hint)
                    val token = searchSessionToken ?: PlaylistSongSearchSessionStore.put(activeSession).also {
                        searchSessionToken = it
                    }
                    sharedHost.pushSecondaryPage(
                        PlaylistSongSearchFragment.newInstance(token),
                        PlaylistSongSearchFragment.ROUTE_TAG,
                    )
                } else {
                    overlay?.open(
                        hint = hint,
                        songs = contentAdapter.currentSongs,
                        emptyMessageRes = R.string.loved_songs_empty_hint,
                    )
                }
            },
            onBatchRequested = { openBatchSelection(initialSelectedKey = null) },
            searchOverlay = overlay,
            useSharedHostMiniPlayer = sharedHost != null,
        ).also { interactionController = it }

        if (sharedHost != null) {
            interaction.setForegroundActive(isSecondaryForeground)
            interaction.updateExternalBottomContentInset(sharedHost.secondaryBottomContentInsetFlow.value)
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect(interaction::updateExternalBottomContentInset)
            }
        } else {
            miniPlayerBinder = HomeMiniPlayerBinder(act, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        observeData()
        checkAndAutoRefresh()
    }

    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    thirdPartyFavoritesRepository.observeSource(source).collect { snapshot ->
                        latestSnapshot = snapshot
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "snapshot",
                            fragment = this@ThirdPartyFavoritesFragment,
                            host = secondaryHost,
                            markReady = snapshot.hasSynced,
                        ) {
                            if (_binding != null) renderSnapshot(snapshot)
                        }
                    }
                }
                launch {
                    loveManager.loveListFlow.collect {
                        contentAdapter?.notifyDataSetChanged()
                        searchOverlay?.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun renderSnapshot(snapshot: ThirdPartyFavoriteSnapshot) {
        val adapter = contentAdapter ?: return
        val newestCover = snapshot.songs.firstOrNull()?.coverUrl?.trim().orEmpty()
        val artwork = if (newestCover.isBlank()) {
            PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach)
        } else {
            PlaylistHeaderArtwork.Remote(
                newestCover,
                R.drawable.my_favorites_cover_peach,
                source = source.songType,
            )
        }
        pageHeader?.updateHeader(
            artwork = artwork,
            trackCountText = getString(R.string.playlist_track_count_compact, snapshot.songs.size),
        )
        if (!snapshot.hasSynced && refreshing) {
            adapter.showInitialLoading()
        } else if (snapshot.hasSynced) {
            adapter.setStaticSongs(snapshot.songs, R.string.loved_songs_empty_hint)
            searchOverlay?.updateSongs(snapshot.songs, R.string.loved_songs_empty_hint)
            searchSession?.updateSongs(snapshot.songs, R.string.loved_songs_empty_hint)
        }
    }

    private fun checkAndAutoRefresh() {
        if (refreshing) return
        if (!thirdPartyFavoritesRepository.isLoggedIn(source)) {
            PmMessage.info(this, getString(R.string.mine_third_party_fav_login_required, source.badgeText))
            return
        }
        refreshing = true
        if (latestSnapshot?.hasSynced != true) {
            contentAdapter?.showInitialLoading()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = try {
                thirdPartyFavoritesRepository.refreshIfDue(source)
            } finally {
                refreshing = false
            }
            if (_binding == null || hostActivity.isFinishing) return@launch
            if (outcome == null) {
                latestSnapshot?.let(::renderSnapshot)
                return@launch
            }
            outcome.fold(
                onSuccess = { diff ->
                    if (diff.changed) {
                        PmMessage.success(this@ThirdPartyFavoritesFragment, formatDiffMessage(diff))
                    }
                },
                onFailure = { error ->
                    val msg = resolveErrorMessage(error)
                    if (latestSnapshot?.hasSynced == true) {
                        PmMessage.warning(this@ThirdPartyFavoritesFragment, msg)
                    } else {
                        contentAdapter?.setFirstPageFailed(error)
                        PmMessage.warning(this@ThirdPartyFavoritesFragment, msg)
                    }
                },
            )
        }
    }

    private fun triggerManualRefresh() {
        if (refreshing) {
            PmMessage.info(this, R.string.third_party_fav_refreshing)
            return
        }
        refreshing = true
        manualLoadingHandle?.dismiss()
        manualLoadingHandle = PmMessage.loading(hostActivity, getString(R.string.third_party_fav_refreshing))
        viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                thirdPartyFavoritesRepository.refreshNow(source)
            } finally {
                refreshing = false
                manualLoadingHandle?.dismiss()
                manualLoadingHandle = null
            }
            if (_binding == null || hostActivity.isFinishing) return@launch
            result.fold(
                onSuccess = { diff ->
                    if (!diff.changed) {
                        PmMessage.info(this@ThirdPartyFavoritesFragment, R.string.third_party_fav_up_to_date)
                    } else {
                        PmMessage.success(this@ThirdPartyFavoritesFragment, formatDiffMessage(diff))
                    }
                },
                onFailure = { error ->
                    val msg = resolveErrorMessage(error)
                    if (latestSnapshot?.hasSynced != true) {
                        contentAdapter?.setFirstPageFailed(error)
                    }
                    PmMessage.warning(this@ThirdPartyFavoritesFragment, msg)
                },
            )
        }
    }

    private fun formatDiffMessage(diff: ThirdPartyFavoriteRefreshResult): String {
        val parts = buildList {
            if (diff.addedCount > 0) add(getString(R.string.third_party_fav_diff_added, diff.addedCount))
            if (diff.removedCount > 0) add(getString(R.string.third_party_fav_diff_removed, diff.removedCount))
            if (diff.updatedCount > 0) add(getString(R.string.third_party_fav_diff_updated, diff.updatedCount))
        }
        val detail = if (parts.isEmpty()) getString(R.string.third_party_fav_up_to_date) else parts.joinToString("、")
        return getString(R.string.third_party_fav_synced_summary, detail)
    }

    private fun resolveErrorMessage(error: Throwable): String = when (error) {
        is ThirdPartyFavoriteAuthException -> error.message ?: getString(R.string.mine_third_party_fav_login_required, source.badgeText)
        else -> error.message?.takeIf { it.isNotBlank() } ?: getString(R.string.third_party_fav_refresh_failed)
    }

    private fun buildCanonicalPlaylist(songs: List<SongInfo>): CanonicalPlaylist = CanonicalPlaylist(
        id = source.batchPlaylistId(),
        source = source.wire,
        name = getString(source.titleRes),
        desc = getString(source.introRes),
        cover = songs.firstOrNull()?.coverUrl?.trim().orEmpty(),
        song_count = songs.size,
    )

    private fun openBatchSelection(initialSelectedKey: String?) {
        val act = activity ?: return
        if (act.isFinishing || act.isDestroyed || !batchLongPressGuard.acquire()) return
        val songs = contentAdapter?.currentSongs ?: return
        OnlinePlaylistBatchActivity.start(
            context = act,
            source = source.songType,
            playlistId = source.batchPlaylistId(),
            title = getString(source.titleRes),
            songs = songs,
            total = songs.size,
            initialSelectedKey = initialSelectedKey,
            snapshotComplete = true,
        )
    }

    private fun openSongMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            hostActivity,
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = hostActivity::startSongDownloadFlow,
            ),
        )
    }

    private fun playFromSong(song: SongInfo) {
        val songs = contentAdapter?.currentSongs ?: return
        val index = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (index < 0) return
        musicController.setPlayListLazy(
            songs,
            startIndex = index,
            origin = QueueOriginMetadata("third_party_fav_${source.wire}", getString(source.titleRes)),
        )
    }

    override fun onSecondaryBackPressed(): Boolean = interactionController?.closeSearchIfOpen() == true

    override fun onResume() {
        super.onResume()
        if (isSecondaryForeground && !hostActivity.isEmbeddedPlayerOpen()) {
            onSecondaryPageForegroundChanged(true)
        }
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        interactionController?.setForegroundActive(isForeground)
        val page = _binding ?: return
        if (isForeground) {
            if (!shouldApplySecondarySystemBarAppearance(secondaryHost) || hostActivity.isEmbeddedPlayerOpen()) return
            val window = activity?.window ?: return
            val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            WindowInsetsControllerCompat(window, page.root).isAppearanceLightNavigationBars = !night
        } else if (page.searchOverlay.searchInput.hasFocus()) {
            PmImeActions.hide(page.searchOverlay.searchInput, clearFocus = true)
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun closePage() {
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        manualLoadingHandle?.dismiss()
        manualLoadingHandle = null
        searchOverlay?.dispose()
        searchOverlay = null
        PlaylistSongSearchSessionStore.remove(searchSessionToken)
        searchSessionToken = null
        searchSession = null
        interactionController?.dispose()
        interactionController = null
        pageHeader?.dispose()
        pageHeader = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        binding.recyclerView.adapter = null
        contentAdapter = null
        latestSnapshot = null
        refreshing = false
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "third_party_favorites"
        private const val EXTRA_SOURCE = "third_party_fav_source"

        fun newArguments(source: ThirdPartyFavoriteSource): Bundle = Bundle().apply {
            putString(EXTRA_SOURCE, source.wire)
        }
    }
}
