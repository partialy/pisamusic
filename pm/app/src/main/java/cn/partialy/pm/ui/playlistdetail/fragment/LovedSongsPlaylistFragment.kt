package cn.partialy.pm.ui.playlistdetail.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.LovedSongsManagementActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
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
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * “我的收藏”歌单详情 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class LovedSongsPlaylistFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var musicController: MusicController

    private var sorting: LibrarySortController? = null
    private var _binding: ActivityPlaylistDetailBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var headerController: PlaylistDetailHeaderController? = null
    private var contentAdapter: PlaylistDetailContentAdapter? = null
    private var interactionController: PlaylistDetailInteractionController? = null
    private var searchOverlay: HostSearchOverlayController? = null
    private var searchSession: PlaylistSongSearchSession? = null
    private var searchSessionToken: String? = null
    private val batchLongPressGuard = BatchLongPressGuard()
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val hostedInMain: Boolean
        get() = arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, false) == true

    private val secondaryHost: PmSecondaryPageHost?
        get() = context?.findSecondaryPageHost()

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
        val hostActivity = requireActivity() as BaseActivity
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        val sortController = LibrarySortController(hostActivity).also { sorting = it }
        val header = PlaylistDetailHeaderController(binding.playlistHeader).also { headerController = it }

        binding.backButton.setOnClickListener { closePage() }
        binding.shareButton.setOnClickListener {
            ShareBottomSheet.showPlaylist(hostActivity, buildLovedSongsCanonical())
        }
        binding.moreButton.setOnClickListener {
            PlaylistActionBottomSheet.show(
                activity = hostActivity,
                playlist = buildLovedSongsCanonical(),
            )
        }

        val adapter = PlaylistDetailContentAdapter(
            onSongClick = ::playFromSong,
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { loveManager.toggleLikeStatus(it) },
            onMoreClick = ::openSongMoreMenu,
            onSongLongClick = { song ->
                val act = activity ?: return@PlaylistDetailContentAdapter
                if (!act.isFinishing && !act.isDestroyed && batchLongPressGuard.acquire()) {
                    LovedSongsManagementActivity.start(act, initialSelectedKey = playlistSongKey(song))
                }
            },
        ).also { contentAdapter = it }
        viewLifecycleOwner.observeSongListPlaybackState(musicController, adapter)

        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            this.adapter = adapter
            itemAnimator = null
        }
        header.updateHeader(
            title = getString(R.string.my_favorites),
            description = getString(R.string.my_favorites_playlist_intro),
            artwork = PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach),
            trackCountText = getString(R.string.playlist_zero_tracks),
        )
        header.setSearchEnabled(false)
        header.updateCollectionState(
            visible = true,
            enabled = false,
            collected = true,
        )
        adapter.setStaticSongs(emptyList(), R.string.loved_songs_empty_hint)

        val playAll: () -> Unit = {
            contentAdapter?.currentSongs?.takeIf { it.isNotEmpty() }?.let(musicController::setPlayList)
        }
        val overlay = if (!useSharedMiniPlayer) {
            HostSearchOverlayController.forSongs(
                activity = hostActivity,
                binding = binding.searchOverlay,
                musicController = musicController,
                underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
                isSongLiked = { loveManager.isSongInLoveList(it) },
                onSongClick = ::playFromSong,
                onPlayAll = { playAll() },
                onLoveClick = { loveManager.toggleLikeStatus(it) },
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
            activity = hostActivity,
            binding = binding,
            headerController = header,
            contentAdapter = adapter,
            onPlayAll = playAll,
            onToggleCollect = {},
            onSearchRequested = {
                val host = secondaryHost
                if (useSharedMiniPlayer && host != null && !hostActivity.isEmbeddedPlayerOpen()) {
                    val activeSession = searchSession ?: PlaylistSongSearchSession(
                        hint = getString(R.string.loved_songs_search_hint),
                        initialSongs = adapter.currentSongs,
                        initialEmptyMessageRes = R.string.loved_songs_empty_hint,
                        isSongLiked = { loveManager.isSongInLoveList(it) },
                        onSongClick = ::playFromSong,
                        onPlayAll = { playAll() },
                        onLoveClick = { loveManager.toggleLikeStatus(it) },
                        onMoreClick = ::openSongMoreMenu,
                    ).also {
                        searchSession = it
                        searchSessionToken = PlaylistSongSearchSessionStore.put(it)
                    }
                    activeSession.hint = getString(R.string.loved_songs_search_hint)
                    activeSession.updateSongs(adapter.currentSongs, R.string.loved_songs_empty_hint)
                    val token = searchSessionToken ?: PlaylistSongSearchSessionStore.put(activeSession).also {
                        searchSessionToken = it
                    }
                    host.pushSecondaryPage(
                        PlaylistSongSearchFragment.newInstance(token),
                        PlaylistSongSearchFragment.ROUTE_TAG,
                    )
                } else {
                    overlay?.open(
                        hint = getString(R.string.loved_songs_search_hint),
                        songs = adapter.currentSongs,
                        emptyMessageRes = R.string.loved_songs_empty_hint,
                    )
                }
            },
            onBatchRequested = { LovedSongsManagementActivity.start(hostActivity) },
            searchOverlay = overlay,
            useSharedHostMiniPlayer = useSharedMiniPlayer,
        ).also { interactionController = it }

        binding.stickyPlayAllBar.sortPlaylistButton.setOnClickListener { anchor ->
            val scope = sortController.current?.scope ?: return@setOnClickListener
            sortController.show(anchor) { contentAdapter?.currentSongs?.map(scope::songKey).orEmpty() }
        }

        if (useSharedMiniPlayer) {
            val host = secondaryHost!!
            interaction.updateExternalBottomContentInset(host.secondaryBottomContentInsetFlow.value)
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    host.secondaryBottomContentInsetFlow.collect { inset ->
                        interactionController?.updateExternalBottomContentInset(inset)
                    }
                }
            }
        } else {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sortController.store.watch(loveManager.loveListFlow).collect { (original, sort) ->
                    val songs = withContext(Dispatchers.Default) { sort.songs(original) }
                    if (_binding == null) return@collect
                    enterTransitionDeferrer.runOrDeferLatest(
                        key = "songs",
                        fragment = this@LovedSongsPlaylistFragment,
                        host = secondaryHost,
                        markReady = true,
                    ) {
                        if (_binding == null) return@runOrDeferLatest
                        sortController.current = sort
                        sortController.syncButton(binding.stickyPlayAllBar.sortPlaylistButton)
                        val newestCover = original.firstOrNull()
                            ?.let { cn.partialy.pm.utils.SongCoverUrl.getSongCover(it, cn.partialy.pm.utils.SongCoverUrl.SIZE_LARGE) }
                            .orEmpty()
                        val artwork = if (newestCover.isBlank()) {
                            PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach)
                        } else {
                            PlaylistHeaderArtwork.Remote(
                                newestCover,
                                R.drawable.my_favorites_cover_peach,
                            )
                        }
                        header.updateHeader(
                            artwork = artwork,
                            trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                        )
                        adapter.setStaticSongs(songs, R.string.loved_songs_empty_hint)
                        overlay?.updateSongs(songs, R.string.loved_songs_empty_hint)
                        searchSession?.updateSongs(songs, R.string.loved_songs_empty_hint)
                    }
                }
            }
        }
    }

    override fun onSecondaryBackPressed(): Boolean =
        interactionController?.closeSearchIfOpen() == true

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        interactionController?.setForegroundActive(isForeground)
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        sorting?.dismiss()
        sorting = null
        searchOverlay?.dispose()
        searchOverlay = null
        PlaylistSongSearchSessionStore.remove(searchSessionToken)
        searchSessionToken = null
        searchSession = null
        interactionController?.dispose()
        interactionController = null
        headerController?.dispose()
        headerController = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        contentAdapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun closePage() {
        val host = secondaryHost
        if (hostedInMain && host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun buildLovedSongsCanonical(): CanonicalPlaylist = CanonicalPlaylist(
        id = "favorite_songs",
        source = "local",
        name = getString(R.string.my_favorites),
        desc = getString(R.string.my_favorites_playlist_intro),
        cover = contentAdapter?.currentSongs?.firstOrNull()?.coverUrl?.trim().orEmpty(),
        song_count = contentAdapter?.currentSongs?.size ?: 0,
    )

    private fun openSongMoreMenu(song: SongInfo) {
        val act = activity ?: return
        SongMoreMenu.show(
            act,
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = { (act as? BaseDownloadActivity)?.startSongDownloadFlow(it) },
            ),
        )
    }

    private fun playFromSong(song: SongInfo) {
        val songs = contentAdapter?.currentSongs ?: return
        val index = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (index < 0) return
        musicController.setPlayListLazy(songs, startIndex = index, origin = QueueOriginMetadata("loved_songs", "我的收藏"))
    }

    companion object {
        const val ROUTE_TAG = "loved_songs_playlist"

        fun newInstance(hostedInMain: Boolean = false): LovedSongsPlaylistFragment =
            LovedSongsPlaylistFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
                }
            }
    }
}
