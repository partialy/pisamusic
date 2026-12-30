package cn.partialy.pm.ui.playlistdetail.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.OnlinePlaylistBatchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.ShareBottomSheet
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
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistBatchSessionStore
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalCoordinator
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalViewModel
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 聚合音源歌单详情 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class MusicServicePlaylistDetailFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var repository: MusicServiceRepository
    @Inject lateinit var manager: PlaylistCollectionManager
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var musicController: MusicController

    private val conversionModel: OnlinePlaylistToLocalViewModel by viewModels()
    private var conversion: OnlinePlaylistToLocalCoordinator? = null

    private var _binding: ActivityPlaylistDetailBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var header: PlaylistDetailHeaderController? = null
    private var adapter: PlaylistDetailContentAdapter? = null
    private var interaction: PlaylistDetailInteractionController? = null
    private var searchOverlay: HostSearchOverlayController? = null
    private var searchSession: PlaylistSongSearchSession? = null
    private var searchSessionToken: String? = null
    private var miniPlayer: HomeMiniPlayerBinder? = null

    private lateinit var source: MusicServiceSource
    private lateinit var playlist: CollectedPlaylist
    private val libraryGeneration = AccountSessionStore.libraryGeneration
    private var loaded = false
    private var complete = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady
    private val sourceId get() = "${source.platform}:${playlist.id}"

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

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = arguments ?: Bundle()
        source = MusicServiceSource.entries.firstOrNull { it.platform == args.getString(ARG_SOURCE) }
            ?: run { closePage(); return }
        val id = args.getString(ARG_ID).orEmpty()
        if (id.isBlank()) { closePage(); return }

        val hostActivity = requireActivity() as BaseActivity
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        val storageType = CollectedPlaylistType.valueOf(source.songType.name)
        playlist = manager.getCollectedPlaylist(storageType, id) ?: CollectedPlaylist(
            storageType,
            id,
            args.getString(ARG_NAME).orEmpty().ifBlank { id },
            args.getString(ARG_DESC).orEmpty(),
            args.getString(ARG_COVER).orEmpty(),
            args.getInt(ARG_COUNT, 0).coerceAtLeast(0),
        )
        conversion = OnlinePlaylistToLocalCoordinator(hostActivity, conversionModel, viewLifecycleOwner)

        val headerController = PlaylistDetailHeaderController(binding.playlistHeader).also { header = it }
        headerController.updateHeader(
            title = playlist.name,
            description = playlist.intro,
            artwork = PlaylistHeaderArtwork.Remote(playlist.cover, source = source.songType),
        )
        val contentAdapter = PlaylistDetailContentAdapter(
            onSongClick = { play(it) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                adapter?.notifySongChanged(song)
                searchOverlay?.notifySongChanged(song)
                searchSession?.notifySongChanged(song)
            },
            onMoreClick = { song ->
                val act = activity ?: return@PlaylistDetailContentAdapter
                SongMoreMenu.show(
                    act,
                    song,
                    SongMoreMenuDependencies(
                        musicController = musicController,
                        loveManager = loveManager,
                        playlistCollectionManager = manager,
                        onDownloadClick = { (act as? BaseDownloadActivity)?.startSongDownloadFlow(it) },
                    ),
                )
            },
            onSongLongClick = { openBatch(playlistSongKey(it)) },
        ).also { adapter = it }

        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerView.adapter = contentAdapter
        binding.recyclerView.itemAnimator = null
        viewLifecycleOwner.observeSongListPlaybackState(musicController, contentAdapter)

        val overlay = if (!useSharedMiniPlayer) {
            HostSearchOverlayController.forSongs(
                activity = hostActivity,
                binding = binding.searchOverlay,
                musicController = musicController,
                underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
                isSongLiked = { loveManager.isSongInLoveList(it) },
                onSongClick = { play(it) },
                onPlayAll = { play(null) },
                onLoveClick = { song ->
                    loveManager.toggleLikeStatus(song)
                    adapter?.notifySongChanged(song)
                    searchOverlay?.notifySongChanged(song)
                    searchSession?.notifySongChanged(song)
                },
                onMoreClick = { song ->
                    val act = activity ?: return@forSongs
                    SongMoreMenu.show(
                        act,
                        song,
                        SongMoreMenuDependencies(
                            musicController = musicController,
                            loveManager = loveManager,
                            playlistCollectionManager = manager,
                            onDownloadClick = { (act as? BaseDownloadActivity)?.startSongDownloadFlow(it) },
                        ),
                    )
                },
                onVisibilityChanged = { visible ->
                    interaction?.setSearchOverlayVisible(visible)
                },
                lifecycleOwner = viewLifecycleOwner,
            ).also { searchOverlay = it }
        } else {
            null
        }

        val interactionController = PlaylistDetailInteractionController.attach(
            activity = hostActivity,
            binding = binding,
            headerController = headerController,
            contentAdapter = contentAdapter,
            onPlayAll = { play(null) },
            onToggleCollect = ::toggleCollect,
            onSearchRequested = {
                val playlistTitle = headerController.state.title
                val hint = if (playlistTitle.isNotBlank()) {
                    getString(R.string.playlist_search_hint_with_title, playlistTitle)
                } else {
                    getString(R.string.loved_songs_search_hint)
                }
                val host = secondaryHost
                if (useSharedMiniPlayer && host != null && !hostActivity.isEmbeddedPlayerOpen()) {
                    val activeSession = searchSession ?: PlaylistSongSearchSession(
                        hint = hint,
                        initialSongs = contentAdapter.currentSongs,
                        initialEmptyMessageRes = R.string.playlist_detail_search_empty,
                        isSongLiked = { loveManager.isSongInLoveList(it) },
                        onSongClick = { play(it) },
                        onPlayAll = { play(null) },
                        onLoveClick = { song ->
                            loveManager.toggleLikeStatus(song)
                            adapter?.notifySongChanged(song)
                            searchOverlay?.notifySongChanged(song)
                        },
                        onMoreClick = { song ->
                            val act = activity ?: return@PlaylistSongSearchSession
                            SongMoreMenu.show(
                                act,
                                song,
                                SongMoreMenuDependencies(
                                    musicController = musicController,
                                    loveManager = loveManager,
                                    playlistCollectionManager = manager,
                                    onDownloadClick = { (act as? BaseDownloadActivity)?.startSongDownloadFlow(it) },
                                ),
                            )
                        },
                    ).also {
                        searchSession = it
                        searchSessionToken = PlaylistSongSearchSessionStore.put(it)
                    }
                    activeSession.hint = hint
                    activeSession.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
                    val token = searchSessionToken ?: PlaylistSongSearchSessionStore.put(activeSession).also {
                        searchSessionToken = it
                    }
                    host.pushSecondaryPage(
                        PlaylistSongSearchFragment.newInstance(token),
                        PlaylistSongSearchFragment.ROUTE_TAG,
                    )
                } else {
                    overlay?.open(hint, contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
                }
            },
            onBatchRequested = { openBatch() },
            searchOverlay = overlay,
            useSharedHostMiniPlayer = useSharedMiniPlayer,
        ).also { interaction = it }

        binding.backButton.setOnClickListener { closePage() }
        binding.shareButton.isVisible = MusicSourceRuntime.can(source.songType, MusicCapability.SHARE)
        binding.shareButton.setOnClickListener {
            ShareBottomSheet.showPlaylist(hostActivity, playlist.toCanonicalPlaylist())
        }
        binding.moreButton.setOnClickListener {
            if (libraryGeneration != AccountSessionStore.libraryGeneration) {
                closePage()
                return@setOnClickListener
            }
            PlaylistActionBottomSheet.show(
                hostActivity,
                playlist.toCanonicalPlaylist(),
                deleteTarget = manager.getCollectedPlaylist(playlist.type, playlist.id),
                manager = manager,
                onDeleted = { closePage() },
                onConvertToLocal = if (complete && MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST)) {
                    { conversion?.request(playlist.toCanonicalPlaylist(), adapter?.currentSongs.orEmpty(), snapshotComplete = true) }
                } else {
                    null
                },
            )
        }

        if (useSharedMiniPlayer) {
            val host = secondaryHost!!
            interactionController.updateExternalBottomContentInset(host.secondaryBottomContentInsetFlow.value)
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    host.secondaryBottomContentInsetFlow.collect { inset ->
                        interaction?.updateExternalBottomContentInset(inset)
                    }
                }
            }
        } else {
            miniPlayer = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                loveManager.loveListFlow.collect {
                    adapter?.notifyDataSetChanged()
                    searchOverlay?.notifyDataSetChanged()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                manager.playlistsFlow.collect { syncCollection() }
            }
        }

        syncCollection()
        contentAdapter.showInitialLoading()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snapshot = if (source != MusicServiceSource.QQ || args.getString(ARG_QQ_SESSION_KEY) == repository.qqPlaylistSessionKey()) {
                    OnlinePlaylistBatchSessionStore.getComplete(args.getString(ARG_SNAPSHOT_TOKEN), source.songType, playlist.id)
                } else {
                    null
                }
                val songs = snapshot ?: repository.playlistTracks(source, playlist.id).map { it.toSongInfo() }
                if (_binding == null) return@launch
                complete = true
                playlist = playlist.copy(count = songs.size)
                loaded = true
                enterTransitionDeferrer.runOrDefer(this@MusicServicePlaylistDetailFragment, secondaryHost) {
                    if (_binding == null) return@runOrDefer
                    contentAdapter.setStaticSongs(songs, R.string.no_data)
                    overlay?.updateSongs(songs, R.string.playlist_detail_search_empty)
                    searchSession?.updateSongs(songs, R.string.playlist_detail_search_empty)
                    headerController.updateHeader(
                        trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                        description = playlist.intro,
                    )
                    syncCollection()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (_binding == null) return@launch
                enterTransitionDeferrer.runOrDefer(this@MusicServicePlaylistDetailFragment, secondaryHost) {
                    if (_binding == null) return@runOrDefer
                    contentAdapter.setFirstPageFailed(error)
                    if (source == MusicServiceSource.QQ) {
                        PmMessage.warning(this@MusicServicePlaylistDetailFragment, R.string.playlist_account_load_failed)
                    }
                }
            }
        }
    }

    override fun onSecondaryBackPressed(): Boolean =
        interaction?.closeSearchIfOpen() == true

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        interaction?.setForegroundActive(isForeground)
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        miniPlayer?.onDestroy()
        miniPlayer = null
        searchOverlay?.dispose()
        searchOverlay = null
        PlaylistSongSearchSessionStore.remove(searchSessionToken)
        searchSessionToken = null
        searchSession = null
        interaction?.dispose()
        interaction = null
        header?.dispose()
        header = null
        adapter = null
        conversion = null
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

    private fun play(song: SongInfo?) {
        if (!loaded) return
        val songs = adapter?.currentSongs ?: return
        val index = if (song == null) 0 else songs.indexOfFirst { it.type == song.type && it.id == song.id }
        if (index in songs.indices) {
            musicController.setPlayListLazy(
                songs,
                startIndex = index,
                sourceId = sourceId,
                origin = QueueOriginMetadata(sourceId, playlist.name, playlist.cover),
            )
        }
    }

    private fun openBatch(selected: String? = null) {
        if (libraryGeneration != AccountSessionStore.libraryGeneration) {
            closePage()
            return
        }
        val songs = adapter?.currentSongs ?: return
        if (!loaded || songs.isEmpty()) return
        val act = activity ?: return
        OnlinePlaylistBatchActivity.start(
            act,
            source.songType,
            playlist.id,
            playlist.name,
            songs,
            songs.size,
            selected,
            snapshotComplete = complete,
        )
    }

    private fun syncCollection() {
        val collected = manager.isCollected(playlist.type, playlist.id)
        val canCollect = MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST_TRACKS)
        header?.updateCollectionState(collected || canCollect, collected || canCollect, collected)
    }

    private fun toggleCollect() {
        if (libraryGeneration != AccountSessionStore.libraryGeneration) {
            closePage()
            return
        }
        if (manager.isCollected(playlist.type, playlist.id)) {
            manager.removePlaylist(playlist.type, playlist.id)
        } else if (MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST_TRACKS)) {
            manager.addNetworkPlaylist(playlist)
        }
        syncCollection()
    }

    companion object {
        const val ROUTE_TAG = "ms_playlist_detail"

        const val ARG_SOURCE = "source"
        const val ARG_ID = "id"
        const val ARG_NAME = "name"
        const val ARG_COVER = "cover"
        const val ARG_DESC = "desc"
        const val ARG_COUNT = "count"
        const val ARG_SNAPSHOT_TOKEN = "snapshotToken"
        const val ARG_QQ_SESSION_KEY = "qqSessionKey"

        fun newInstance(
            source: String,
            id: String,
            name: String,
            cover: String,
            desc: String,
            count: Int,
            snapshotToken: String? = null,
            qqSessionKey: String? = null,
            hostedInMain: Boolean = false,
        ): MusicServicePlaylistDetailFragment = MusicServicePlaylistDetailFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_SOURCE, source)
                putString(ARG_ID, id)
                putString(ARG_NAME, name)
                putString(ARG_COVER, cover)
                putString(ARG_DESC, desc)
                putInt(ARG_COUNT, count)
                putString(ARG_SNAPSHOT_TOKEN, snapshotToken)
                putString(ARG_QQ_SESSION_KEY, qqSessionKey)
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
