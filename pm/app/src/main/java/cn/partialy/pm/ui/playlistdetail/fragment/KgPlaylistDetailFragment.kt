package cn.partialy.pm.ui.playlistdetail.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.OnlinePlaylistBatchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.activity.toSongInfoOrNull
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.network.repository.KgRepository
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
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalCoordinator
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalViewModel
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailHeaderController
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailInteractionController
import cn.partialy.pm.ui.playlistdetail.PlaylistHeaderArtwork
import cn.partialy.pm.ui.playlistdetail.missingPlayableSongs
import cn.partialy.pm.ui.playlistdetail.resolveDynamicBatchSize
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 酷狗歌单详情 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class KgPlaylistDetailFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var kgRepository: KgRepository

    private val conversionViewModel: OnlinePlaylistToLocalViewModel by viewModels()
    private var conversionCoordinator: OnlinePlaylistToLocalCoordinator? = null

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
    private var pagingPlaylistId: String = ""
    private var playlistApiTotalCount: Int = 0
    private var allTracksLoadJob: Job? = null
    private var initialLoadJob: Job? = null
    private var enterContentReady: Boolean = false
    private var enterTransitionAnimating: Boolean = false
    private val pendingEnterApplyActions = mutableListOf<() -> Unit>()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = if (hostedInMain) ENTER_TRANSITION_POSTPONE_TIMEOUT_MS else 0L

    override val isSecondaryEnterContentReady: Boolean
        get() = enterContentReady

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
        val args = arguments ?: Bundle()
        val hostActivity = requireActivity() as BaseActivity
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        val publicOnly = args.getBoolean(ARG_PUBLIC_ONLY, false)
        val coverUrl = args.getString(ARG_COVER_URL).orEmpty()
        val title = args.getString(ARG_TITLE).orEmpty().ifBlank { getString(R.string.playlist_default_title) }
        val desc = args.getString(ARG_PLAY_COUNT_LABEL).orEmpty()
            .ifBlank { getString(R.string.playlist_default_description) }
        val trackCount = args.getInt(ARG_TRACK_COUNT, 0)
        val playlistId = args.getString(ARG_PLAYLIST_ID).orEmpty()

        val header = PlaylistDetailHeaderController(binding.playlistHeader).also { headerController = it }
        conversionCoordinator = OnlinePlaylistToLocalCoordinator(hostActivity, conversionViewModel, viewLifecycleOwner)

        binding.backButton.setOnClickListener { closePage() }
        binding.shareButton.setOnClickListener {
            ShareBottomSheet.showPlaylist(
                hostActivity,
                buildKgCollectedPlaylistForStorage().toCanonicalPlaylist(),
            )
        }
        binding.moreButton.setOnClickListener {
            val playlist = buildKgCollectedPlaylistForStorage()
            val deleteTarget = playlistCollectionManager.findKgLikeCollected(pagingPlaylistId)
            PlaylistActionBottomSheet.show(
                activity = hostActivity,
                playlist = playlist.toCanonicalPlaylist(),
                deleteTarget = deleteTarget,
                manager = playlistCollectionManager,
                onDeleted = { closePage() },
                onRefresh = {
                    if (initialLoadJob?.isActive != true) {
                        allTracksLoadJob?.cancel()
                        contentAdapter?.setLoadingRemaining(false)
                        initialLoadJob = viewLifecycleOwner.lifecycleScope.launch {
                            loadPlaylistInitial(pagingPlaylistId, coverUrl, forceRefresh = true)
                        }
                    }
                },
                onConvertToLocal = {
                    conversionCoordinator?.request(
                        buildKgCollectedPlaylistForStorage().toCanonicalPlaylist(),
                        contentAdapter?.currentSongs.orEmpty(),
                        publicOnly = publicOnly,
                    )
                },
            )
        }

        val adapter = PlaylistDetailContentAdapter(
            onSongClick = ::playPlaylistFromSong,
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
                    OnlinePlaylistBatchActivity.start(
                        act,
                        SongType.KG,
                        pagingPlaylistId,
                        header.state.title,
                        contentAdapter?.currentSongs.orEmpty(),
                        playlistApiTotalCount,
                        playlistSongKey(song),
                        publicOnly = publicOnly,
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
            title = title,
            description = desc,
            artwork = PlaylistHeaderArtwork.Remote(coverUrl, source = SongType.KG),
            trackCountText = if (trackCount > 0) getString(R.string.playlist_track_count_compact, trackCount) else "",
        )
        adapter.showInitialLoading()

        val playAll: () -> Unit = {
            val list = contentAdapter?.currentSongs.orEmpty()
            if (list.isNotEmpty()) {
                musicController.setPlayListLazy(
                    list,
                    startIndex = 0,
                    sourceId = pagingPlaylistId,
                    origin = QueueOriginMetadata(
                        pagingPlaylistId,
                        header.state.title,
                        (header.state.artwork as? PlaylistHeaderArtwork.Remote)?.url,
                    ),
                )
                enrichCurrentPlaylistQueueIfActive()
            }
        }
        val overlay = if (!useSharedMiniPlayer) {
            HostSearchOverlayController.forSongs(
                activity = hostActivity,
                binding = binding.searchOverlay,
                musicController = musicController,
                underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
                isSongLiked = { loveManager.isSongInLoveList(it) },
                onSongClick = ::playPlaylistFromSong,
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
            onToggleCollect = ::togglePlaylistCollect,
            onBatchRequested = {
                OnlinePlaylistBatchActivity.start(
                    hostActivity,
                    SongType.KG,
                    pagingPlaylistId,
                    header.state.title,
                    contentAdapter?.currentSongs.orEmpty(),
                    playlistApiTotalCount,
                    publicOnly = publicOnly,
                )
            },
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
                        onSongClick = ::playPlaylistFromSong,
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
            searchOverlay = overlay,
            useSharedHostMiniPlayer = useSharedMiniPlayer,
        ).also { interactionController = it }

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
                loveManager.loveListFlow.collect {
                    contentAdapter?.notifyDataSetChanged()
                    searchOverlay?.notifyDataSetChanged()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                playlistCollectionManager.playlistsFlow.collect {
                    syncPlaylistCollectButton()
                }
            }
        }

        if (playlistId.startsWith("collection_")) {
            pagingPlaylistId = playlistId
            syncPlaylistCollectButton()
            val cachedSongs = if (musicController.isPlayListSource(pagingPlaylistId)) {
                musicController.playList.value
            } else {
                emptyList()
            }
            if (cachedSongs.isNotEmpty()) {
                adapter.setStaticSongs(cachedSongs, R.string.no_data)
                overlay?.updateSongs(adapter.currentSongs, R.string.playlist_detail_search_empty)
                searchSession?.updateSongs(adapter.currentSongs, R.string.playlist_detail_search_empty)
                playlistApiTotalCount = cachedSongs.size
                header.updateHeader(
                    trackCountText = getString(R.string.playlist_track_count_compact, cachedSongs.size),
                )
                enterContentReady = true
            } else {
                enterContentReady = false
            }
            initialLoadJob = viewLifecycleOwner.lifecycleScope.launch {
                loadPlaylistInitial(playlistId = playlistId, fallbackCoverUrl = coverUrl)
            }
        } else {
            syncPlaylistCollectButton()
            adapter.setFirstPageFailed()
            enterContentReady = true
        }
    }

    override fun onSecondaryBackPressed(): Boolean =
        interactionController?.closeSearchIfOpen() == true

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        interactionController?.setForegroundActive(isForeground)
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionAnimating = isAnimating
        if (!isAnimating && _binding != null && pendingEnterApplyActions.isNotEmpty()) {
            val actions = pendingEnterApplyActions.toList()
            pendingEnterApplyActions.clear()
            actions.forEach { it() }
        }
    }

    override fun onDestroyView() {
        pendingEnterApplyActions.clear()
        enterTransitionAnimating = false
        enterContentReady = false
        initialLoadJob?.cancel()
        initialLoadJob = null
        allTracksLoadJob?.cancel()
        allTracksLoadJob = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        searchOverlay?.dispose()
        searchOverlay = null
        PlaylistSongSearchSessionStore.remove(searchSessionToken)
        searchSessionToken = null
        searchSession = null
        interactionController?.dispose()
        interactionController = null
        headerController?.dispose()
        headerController = null
        contentAdapter = null
        conversionCoordinator = null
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

    private fun isKgPlaylistCollected(): Boolean =
        playlistCollectionManager.isCollected(CollectedPlaylistType.KG, pagingPlaylistId) ||
            playlistCollectionManager.isCollected(CollectedPlaylistType.IMPORT_KG, pagingPlaylistId)

    private fun syncPlaylistCollectButton() {
        val supported = pagingPlaylistId.startsWith("collection_")
        headerController?.updateCollectionState(
            visible = true,
            enabled = supported,
            collected = supported && isKgPlaylistCollected(),
        )
    }

    private fun buildKgCollectedPlaylistForStorage(): CollectedPlaylist {
        val header = headerController
        val count = when {
            playlistApiTotalCount > 0 -> playlistApiTotalCount
            else -> contentAdapter?.currentSongs?.size ?: 0
        }
        return CollectedPlaylist(
            type = CollectedPlaylistType.KG,
            id = pagingPlaylistId,
            name = header?.state?.title.orEmpty(),
            intro = header?.state?.description.orEmpty(),
            cover = (header?.state?.artwork as? PlaylistHeaderArtwork.Remote)?.url.orEmpty(),
            count = count.coerceAtLeast(0),
        )
    }

    private fun togglePlaylistCollect() {
        if (!pagingPlaylistId.startsWith("collection_")) return
        when {
            playlistCollectionManager.isCollected(CollectedPlaylistType.KG, pagingPlaylistId) ->
                playlistCollectionManager.removePlaylist(CollectedPlaylistType.KG, pagingPlaylistId)
            playlistCollectionManager.isCollected(CollectedPlaylistType.IMPORT_KG, pagingPlaylistId) ->
                playlistCollectionManager.removePlaylist(CollectedPlaylistType.IMPORT_KG, pagingPlaylistId)
            else ->
                playlistCollectionManager.addNetworkPlaylist(buildKgCollectedPlaylistForStorage())
        }
        syncPlaylistCollectButton()
    }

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

    private fun playPlaylistFromSong(song: SongInfo) {
        val songs = contentAdapter?.currentSongs ?: return
        val idx = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (idx < 0) return
        val header = headerController
        musicController.setPlayListLazy(
            songs,
            startIndex = idx,
            sourceId = pagingPlaylistId,
            origin = QueueOriginMetadata(
                pagingPlaylistId,
                header?.state?.title.orEmpty(),
                (header?.state?.artwork as? PlaylistHeaderArtwork.Remote)?.url,
            ),
        )
        enrichCurrentPlaylistQueueIfActive()
    }

    private fun enrichCurrentPlaylistQueueIfActive() {
        if (!musicController.isPlayListSource(pagingPlaylistId)) return
        val missing = missingPlayableSongs(
            loaded = contentAdapter?.currentSongs.orEmpty(),
            queued = musicController.playList.value,
        )
        if (missing.isNotEmpty()) musicController.appendSongsLazy(missing)
    }

    private suspend fun loadPlaylistInitial(
        playlistId: String,
        fallbackCoverUrl: String,
        forceRefresh: Boolean = false,
    ) = coroutineScope {
        val publicOnly = arguments?.getBoolean(ARG_PUBLIC_ONLY, false) == true
        val detailDeferred = async(Dispatchers.IO) {
            kgRepository.getPlaylistDetail(listOf(playlistId), forceRefresh, publicOnly = publicOnly)
        }
        val firstDeferred = async(Dispatchers.IO) {
            kgRepository.getPlaylistTrackAll(
                id = playlistId,
                page = 1,
                pagesize = FIRST_PAGE_SIZE,
                forceRefresh = forceRefresh,
                publicOnly = publicOnly,
            )
        }
        val detailItem = detailDeferred.await().getOrNull()?.data?.firstOrNull()
        val firstResult = firstDeferred.await()
        val first = firstResult.getOrNull()?.data
        val raw = first?.tracks
        withContext(Dispatchers.Main) {
            if (_binding == null) return@withContext
            val applyInitialResult: () -> Unit = {
                if (_binding != null) {
                    val adapter = contentAdapter
                    val header = headerController
                    val overlay = searchOverlay
                    if (adapter != null && header != null) {
                        if (detailItem != null) {
                            val t = detailItem.name.ifBlank { "" }
                            val d = detailItem.intro.ifBlank { detailItem.tags }.ifBlank { "" }
                            val cover = detailItem.pic.ifBlank { fallbackCoverUrl }
                            header.updateHeader(
                                title = t,
                                description = d,
                                artwork = PlaylistHeaderArtwork.Remote(cover, source = SongType.KG),
                            )
                        }
                        if (first == null || raw == null) {
                            if (adapter.visibleSongCount == 0) {
                                adapter.setFirstPageFailed(firstResult.exceptionOrNull())
                            } else {
                                PmMessage.warning(this@KgPlaylistDetailFragment, R.string.playlist_partial_load_warning)
                            }
                        } else {
                            val mapped = raw.mapNotNull { it.toSongInfoOrNull() }
                            val total = first.count
                            playlistApiTotalCount = total
                            val label = getString(
                                R.string.playlist_track_count_compact,
                                if (total > 0) total else mapped.size,
                            )
                            header.updateHeader(trackCountText = label)
                            syncPlaylistCollectButton()

                            adapter.setFirstPageSuccess(
                                rows = mapped,
                                apiTotal = total,
                                apiPage = 1,
                                apiPageSize = FIRST_PAGE_SIZE,
                            )
                            overlay?.updateSongs(adapter.currentSongs, R.string.playlist_detail_search_empty)
                            searchSession?.updateSongs(adapter.currentSongs, R.string.playlist_detail_search_empty)
                            if (raw.size >= FIRST_PAGE_SIZE) {
                                loadAllRemainingTracks(playlistId, raw.size, total, raw.map { it.pageKey() }, forceRefresh)
                            } else {
                                adapter.finishPagination()
                                playlistApiTotalCount = mapped.size
                                header.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, mapped.size))
                            }
                        }
                    }
                }
            }

            if (enterTransitionAnimating) {
                pendingEnterApplyActions.add(applyInitialResult)
            } else {
                applyInitialResult()
                enterContentReady = true
                secondaryHost?.notifySecondaryEnterContentReady(this@KgPlaylistDetailFragment)
            }
        }
    }

    private fun loadAllRemainingTracks(
        playlistId: String,
        loadedCount: Int,
        totalCount: Int,
        firstIds: List<String>,
        forceRefresh: Boolean = false,
    ) {
        allTracksLoadJob?.cancel()
        contentAdapter?.setLoadingRemaining(true)
        val owner = viewLifecycleOwner
        allTracksLoadJob = owner.lifecycleScope.launch {
            var failed = false
            try {
                val publicOnly = arguments?.getBoolean(ARG_PUBLIC_ONLY, false) == true
                val useOffsetPaging = kgRepository.supportsPlaylistOffsetPaging(publicOnly)
                val pageSize = if (useOffsetPaging) resolveDynamicBatchSize(totalCount) else FIRST_PAGE_SIZE
                var offset = loadedCount
                var page = 2
                val seen = hashSetOf<List<String>>(firstIds)
                while (isActive && page <= 10000) {
                    val data = withContext(Dispatchers.IO) {
                        kgRepository.getPlaylistTrackAll(
                            id = playlistId,
                            page = page,
                            pagesize = pageSize,
                            forceRefresh = forceRefresh,
                            publicOnly = publicOnly,
                            offsetOverride = if (useOffsetPaging) offset.toLong() else null,
                        ).getOrNull()?.data
                    }
                    if (data == null) { failed = true; break }
                    val raw = data.tracks
                    if (raw == null || raw.size > pageSize) { failed = true; break }
                    if (raw.isEmpty()) break
                    if (!seen.add(raw.map { it.pageKey() })) { failed = true; break }
                    val songs = raw.mapNotNull { it.toSongInfoOrNull() }
                    contentAdapter?.appendFromApi(songs, totalCount, page, pageSize)
                    searchOverlay?.updateSongs(contentAdapter?.currentSongs.orEmpty(), R.string.playlist_detail_search_empty)
                    searchSession?.updateSongs(contentAdapter?.currentSongs.orEmpty(), R.string.playlist_detail_search_empty)
                    enrichCurrentPlaylistQueueIfActive()
                    offset += raw.size
                    if (raw.size < pageSize) break
                    page++
                }
                if (page > 10000) failed = true
            } finally {
                if (isActive && _binding != null) {
                    contentAdapter?.finishPagination()
                    playlistApiTotalCount = contentAdapter?.currentSongs?.size ?: 0
                    headerController?.updateHeader(
                        trackCountText = getString(R.string.playlist_track_count_compact, playlistApiTotalCount),
                    )
                    if (failed) {
                        PmMessage.warning(this@KgPlaylistDetailFragment, getString(R.string.playlist_partial_load_warning))
                    }
                }
            }
        }
    }

    companion object {
        const val ROUTE_TAG = "kg_playlist_detail"
        private const val FIRST_PAGE_SIZE = 50
        private const val ENTER_TRANSITION_POSTPONE_TIMEOUT_MS = 80L

        const val ARG_PLAYLIST_ID = "playlist_id"
        const val ARG_TITLE = "title"
        const val ARG_COVER_URL = "cover_url"
        const val ARG_PLAY_COUNT_LABEL = "play_count_label"
        const val ARG_TRACK_COUNT = "track_count"
        const val ARG_PUBLIC_ONLY = "public_only"

        fun newInstance(
            playlistId: String,
            title: String,
            coverUrl: String,
            playCountLabel: String,
            trackCount: Int = 0,
            publicOnly: Boolean = false,
            hostedInMain: Boolean = false,
        ): KgPlaylistDetailFragment = KgPlaylistDetailFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_PLAYLIST_ID, playlistId)
                putString(ARG_TITLE, title)
                putString(ARG_COVER_URL, coverUrl)
                putString(ARG_PLAY_COUNT_LABEL, playCountLabel)
                putInt(ARG_TRACK_COUNT, trackCount)
                putBoolean(ARG_PUBLIC_ONLY, publicOnly)
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
