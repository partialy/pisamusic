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
import cn.partialy.pm.activity.LocalPlaylistSongManagementActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.message.PmMessage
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
 * 自建本地歌单详情 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class LocalPlaylistDetailFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var musicController: MusicController

    private var sorting: LibrarySortController? = null
    private var _binding: ActivityPlaylistDetailBinding? = null
    private val binding get() = checkNotNull(_binding)

    private lateinit var playlistId: String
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
        playlistId = arguments?.getString(ARG_PLAYLIST_ID).orEmpty()
        if (playlistId.isBlank()) {
            closePage()
            return
        }

        val hostActivity = requireActivity() as BaseActivity
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        val sortController = LibrarySortController(hostActivity).also { sorting = it }
        val header = PlaylistDetailHeaderController(binding.playlistHeader).also { headerController = it }

        binding.backButton.setOnClickListener { closePage() }
        // 本地自建歌单不提供分享，避免顶部入口与更多菜单行为不一致。
        binding.shareButton.visibility = View.GONE
        binding.moreButton.setOnClickListener {
            val playlist = currentLocalPlaylist()
            if (playlist == null) {
                PmMessage.error(this, R.string.mine_playlist_delete_failed)
                return@setOnClickListener
            }
            PlaylistActionBottomSheet.show(
                activity = hostActivity,
                playlist = playlist.toCanonicalPlaylist(),
                deleteTarget = playlist,
                manager = playlistCollectionManager,
                onDeleted = { closePage() },
            )
        }

        val adapter = PlaylistDetailContentAdapter(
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
                val act = activity ?: return@PlaylistDetailContentAdapter
                if (!act.isFinishing && !act.isDestroyed && batchLongPressGuard.acquire()) {
                    LocalPlaylistSongManagementActivity.start(
                        act,
                        playlistId,
                        header.state.title,
                        initialSelectedKey = playlistSongKey(song),
                    )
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
            title = getString(R.string.mine_tab_playlists),
            artwork = PlaylistHeaderArtwork.LocalPlaylist(""),
            trackCountText = getString(R.string.playlist_zero_tracks),
        )
        header.updateCollectionState(
            visible = true,
            enabled = false,
            collected = true,
        )
        adapter.setStaticSongs(emptyList(), R.string.local_playlist_empty_hint)

        val playAll: () -> Unit = {
            contentAdapter?.currentSongs?.takeIf { it.isNotEmpty() }?.let {
                musicController.setPlayListLazy(it, origin = QueueOriginMetadata("local_playlist:$playlistId", header.state.title))
            }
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
                onLoveClick = { song ->
                    loveManager.toggleLikeStatus(song)
                    contentAdapter?.notifySongChanged(song)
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
            activity = hostActivity,
            binding = binding,
            headerController = header,
            contentAdapter = adapter,
            onPlayAll = playAll,
            onToggleCollect = {},
            onSearchRequested = {
                val playlistTitle = header.state.title
                val hint = if (playlistTitle.isNotBlank()) {
                    getString(R.string.playlist_search_hint_with_title, playlistTitle)
                } else {
                    getString(R.string.loved_songs_search_hint)
                }
                val host = secondaryHost
                if (useSharedMiniPlayer && host != null && !hostActivity.isEmbeddedPlayerOpen()) {
                    val activeSession = searchSession ?: PlaylistSongSearchSession(
                        hint = hint,
                        initialSongs = adapter.currentSongs,
                        initialEmptyMessageRes = R.string.playlist_detail_search_empty,
                        isSongLiked = { loveManager.isSongInLoveList(it) },
                        onSongClick = ::playFromSong,
                        onPlayAll = { playAll() },
                        onLoveClick = { song ->
                            loveManager.toggleLikeStatus(song)
                            contentAdapter?.notifySongChanged(song)
                            searchOverlay?.notifySongChanged(song)
                        },
                        onMoreClick = ::openSongMoreMenu,
                    ).also {
                        searchSession = it
                        searchSessionToken = PlaylistSongSearchSessionStore.put(it)
                    }
                    activeSession.hint = hint
                    activeSession.updateSongs(adapter.currentSongs, R.string.playlist_detail_search_empty)
                    val token = searchSessionToken ?: PlaylistSongSearchSessionStore.put(activeSession).also {
                        searchSessionToken = it
                    }
                    host.pushSecondaryPage(
                        PlaylistSongSearchFragment.newInstance(token),
                        PlaylistSongSearchFragment.ROUTE_TAG,
                    )
                } else {
                    overlay?.open(hint, adapter.currentSongs, R.string.playlist_detail_search_empty)
                }
            },
            onBatchRequested = {
                LocalPlaylistSongManagementActivity.start(
                    context = hostActivity,
                    playlistId = playlistId,
                    title = header.state.title,
                )
            },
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

        playlistCollectionManager.getAllPlaylists()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sortController.store.watch(playlistCollectionManager.playlistsFlow, playlistId).collect { (playlists, sort) ->
                    val meta = playlists.find {
                        it.type == CollectedPlaylistType.LOCAL && it.id == playlistId
                    }
                    if (meta == null) {
                        closePage()
                        return@collect
                    }
                    val songs = withContext(Dispatchers.IO) {
                        sort.songs(playlistCollectionManager.getLocalPlaylistSongs(playlistId))
                    }
                    if (_binding == null) return@collect
                    enterTransitionDeferrer.runOrDeferLatest(
                        key = "songs",
                        fragment = this@LocalPlaylistDetailFragment,
                        host = secondaryHost,
                        markReady = true,
                    ) {
                        if (_binding == null) return@runOrDeferLatest
                        sortController.current = sort
                        sortController.syncButton(binding.stickyPlayAllBar.sortPlaylistButton)
                        header.updateHeader(
                            title = meta.name,
                            description = meta.intro,
                            artwork = PlaylistHeaderArtwork.LocalPlaylist(meta.cover),
                            trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                        )
                        adapter.setStaticSongs(songs, R.string.local_playlist_empty_hint)
                        overlay?.updateSongs(songs, R.string.playlist_detail_search_empty)
                        searchSession?.updateSongs(songs, R.string.playlist_detail_search_empty)
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                loveManager.loveListFlow.collect {
                    contentAdapter?.notifyDataSetChanged()
                    searchOverlay?.notifyDataSetChanged()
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

    private fun currentLocalPlaylist() =
        playlistCollectionManager.getCollectedPlaylist(CollectedPlaylistType.LOCAL, playlistId)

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
        songs.subList(index, songs.size).takeIf { it.isNotEmpty() }?.let {
            musicController.setPlayListLazy(
                it,
                origin = QueueOriginMetadata("local_playlist:$playlistId", headerController?.state?.title.orEmpty()),
            )
        }
    }

    companion object {
        const val ROUTE_TAG = "local_playlist_detail"
        const val ARG_PLAYLIST_ID = "local_playlist_id"

        fun newInstance(
            playlistId: String,
            hostedInMain: Boolean = false,
        ): LocalPlaylistDetailFragment = LocalPlaylistDetailFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_PLAYLIST_ID, playlistId)
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
