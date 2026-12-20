package cn.partialy.pm.activity

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.core.view.updatePadding
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailHeaderController
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailInteractionController
import cn.partialy.pm.ui.playlistdetail.PlaylistHeaderArtwork
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalCoordinator
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistToLocalViewModel
import cn.partialy.pm.ui.playlistdetail.missingPlayableSongs
import cn.partialy.pm.ui.playlistdetail.resolveDynamicBatchSize
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class PlaylistDetailActivity : BaseDownloadActivity() {
    private val conversionViewModel: OnlinePlaylistToLocalViewModel by viewModels()
    private lateinit var conversionCoordinator: OnlinePlaylistToLocalCoordinator

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityPlaylistDetailBinding

    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private var pagingPlaylistId: String = ""
    /** 酷狗歌单接口返回的曲目总数 */
    private var playlistApiTotalCount: Int = 0
    /** 后台全量加载协程 */
    private var allTracksLoadJob: Job? = null
    private var initialLoadJob: Job? = null

    private lateinit var headerController: PlaylistDetailHeaderController
    private lateinit var contentAdapter: PlaylistDetailContentAdapter
    private val batchLongPressGuard = cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard()
    private lateinit var interactionController: PlaylistDetailInteractionController
    private lateinit var searchOverlay: HostSearchOverlayController

    private fun createContentAdapter() = PlaylistDetailContentAdapter(
        onSongClick = ::playPlaylistFromSong,
        isSongLiked = { loveManager.isSongInLoveList(it) },
        onLoveClick = { song ->
            loveManager.toggleLikeStatus(song)
            contentAdapter.notifySongChanged(song)
            if (::searchOverlay.isInitialized) searchOverlay.notifySongChanged(song)
        },
        onMoreClick = ::openSongMoreMenu,
        onSongLongClick = { song ->
            if (!isFinishing && !isDestroyed && batchLongPressGuard.acquire()) {
                OnlinePlaylistBatchActivity.start(this, SongType.KG, pagingPlaylistId, headerController.state.title,
                    contentAdapter.currentSongs, playlistApiTotalCount, cn.partialy.pm.ui.mine.playlistSongKey(song),
                    publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false))
            }
        },
    )

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistDetailBinding.inflate(layoutInflater)
        headerController = PlaylistDetailHeaderController(binding.playlistHeader)
        setDrawerContentView(binding.root, savedInstanceState)
        conversionCoordinator = OnlinePlaylistToLocalCoordinator(this, conversionViewModel)

        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    if (::interactionController.isInitialized && interactionController.closeSearchIfOpen()) return
                    finish()
                }
            },
        )

        binding.backButton.setOnClickListener { finish() }
        binding.shareButton.setOnClickListener {
            ShareBottomSheet.showPlaylist(
                this,
                buildKgCollectedPlaylistForStorage().toCanonicalPlaylist(),
            )
        }
        binding.moreButton.setOnClickListener {
            val playlist = buildKgCollectedPlaylistForStorage()
            val deleteTarget = playlistCollectionManager.findKgLikeCollected(pagingPlaylistId)
            PlaylistActionBottomSheet.show(
                activity = this,
                playlist = playlist.toCanonicalPlaylist(),
                deleteTarget = deleteTarget,
                manager = playlistCollectionManager,
                onDeleted = { finish() },
                onRefresh = {
                    if (initialLoadJob?.isActive != true) {
                        allTracksLoadJob?.cancel()
                        contentAdapter.setLoadingRemaining(false)
                        initialLoadJob = lifecycleScope.launch { loadPlaylistInitial(pagingPlaylistId, intent.getStringExtra(EXTRA_COVER_URL).orEmpty(), true) }
                    }
                },
                onConvertToLocal = {
                    conversionCoordinator.request(buildKgCollectedPlaylistForStorage().toCanonicalPlaylist(),
                        contentAdapter.currentSongs, publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false))
                },
            )
        }

        val coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { getString(R.string.playlist_default_title) }
        val desc = intent.getStringExtra(EXTRA_PLAY_COUNT_LABEL).orEmpty()
            .ifBlank { getString(R.string.playlist_default_description) }
        val trackCount = intent.getIntExtra(EXTRA_TRACK_COUNT, 0)
        val playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty()

        contentAdapter = createContentAdapter()
        observeSongListPlaybackState(musicController, contentAdapter)
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@PlaylistDetailActivity)
            adapter = contentAdapter
            itemAnimator = null
        }
        // 先用 Intent 里的信息填充 Header，保证页面立刻可见
        headerController.updateHeader(
            title = title,
            description = desc,
            artwork = PlaylistHeaderArtwork.Remote(coverUrl, source = SongType.KG),
            trackCountText = if (trackCount > 0) getString(R.string.playlist_track_count_compact, trackCount) else "",
        )
        contentAdapter.showInitialLoading()

        val playAll: () -> Unit = {
            val list = contentAdapter.currentSongs
            if (list.isNotEmpty()) {
                musicController.setPlayListLazy(list, startIndex = 0, sourceId = pagingPlaylistId, origin = QueueOriginMetadata(pagingPlaylistId, headerController.state.title, (headerController.state.artwork as? PlaylistHeaderArtwork.Remote)?.url))
                enrichCurrentPlaylistQueueIfActive()
            }
        }
        searchOverlay = HostSearchOverlayController.forSongs(
            activity = this,
            binding = binding.searchOverlay,
            musicController = musicController,
            underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onSongClick = ::playPlaylistFromSong,
            onPlayAll = { playAll() },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                contentAdapter.notifySongChanged(song)
                searchOverlay.notifySongChanged(song)
            },
            onMoreClick = ::openSongMoreMenu,
            onVisibilityChanged = { visible ->
                if (::interactionController.isInitialized) {
                    interactionController.setSearchOverlayVisible(visible)
                }
            },
        )
        interactionController = PlaylistDetailInteractionController.attach(
            activity = this,
            binding = binding,
            headerController = headerController,
            contentAdapter = contentAdapter,
            onPlayAll = playAll,
            onToggleCollect = ::togglePlaylistCollect,
            onBatchRequested = {
                OnlinePlaylistBatchActivity.start(this, SongType.KG, pagingPlaylistId,
                    headerController.state.title, contentAdapter.currentSongs, playlistApiTotalCount,
                    publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false))
            },
            onSearchRequested = {
                val playlistTitle = headerController.state.title
                val hint = if (playlistTitle.isNotBlank()) {
                    getString(R.string.playlist_search_hint_with_title, playlistTitle)
                } else {
                    getString(R.string.loved_songs_search_hint)
                }
                searchOverlay.open(hint, contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
            },
            searchOverlay = searchOverlay,
        )

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@PlaylistDetailActivity)
        }

        lifecycleScope.launch {
            loveManager.loveListFlow.collect {
                contentAdapter.notifyDataSetChanged()
                searchOverlay.notifyDataSetChanged()
            }
        }
        lifecycleScope.launch {
            playlistCollectionManager.playlistsFlow.collect {
                syncPlaylistCollectButton()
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
                contentAdapter.setStaticSongs(cachedSongs, R.string.no_data)
                searchOverlay.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
                playlistApiTotalCount = cachedSongs.size
                headerController.updateHeader(
                    trackCountText = getString(R.string.playlist_track_count_compact, cachedSongs.size),
                )
            }
            initialLoadJob = lifecycleScope.launch {
                loadPlaylistInitial(playlistId = playlistId, fallbackCoverUrl = coverUrl)
            }
        } else {
            syncPlaylistCollectButton()
            contentAdapter.setFirstPageFailed()
        }
    }

    private fun isKgPlaylistCollected(): Boolean =
        playlistCollectionManager.isCollected(CollectedPlaylistType.KG, pagingPlaylistId) ||
            playlistCollectionManager.isCollected(CollectedPlaylistType.IMPORT_KG, pagingPlaylistId)

    private fun syncPlaylistCollectButton() {
        val supported = pagingPlaylistId.startsWith("collection_")
        headerController.updateCollectionState(
            visible = true,
            enabled = supported,
            collected = supported && isKgPlaylistCollected(),
        )
    }

    private fun buildKgCollectedPlaylistForStorage(): CollectedPlaylist {
        val count = when {
            playlistApiTotalCount > 0 -> playlistApiTotalCount
            else -> contentAdapter.currentSongs.size
        }
        return CollectedPlaylist(
            type = CollectedPlaylistType.KG,
            id = pagingPlaylistId,
            name = headerController.state.title,
            intro = headerController.state.description,
            cover = (headerController.state.artwork as? PlaylistHeaderArtwork.Remote)?.url.orEmpty(),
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

    override fun onDestroy() {
        allTracksLoadJob?.cancel()
        allTracksLoadJob = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        if (::searchOverlay.isInitialized) searchOverlay.dispose()
        if (::interactionController.isInitialized) interactionController.dispose()
        if (::headerController.isInitialized) headerController.dispose()
        super.onDestroy()
    }

    private fun openSongMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            this,
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = { startSongDownloadFlow(it) },
            ),
        )
    }

    /**
     * 清空队列并从所点歌曲起播：整批歌曲先在 IO 登记逻辑 URI，进入播放器前不预取 URL。
     */
    private fun playPlaylistFromSong(song: SongInfo) {
        val songs = contentAdapter.currentSongs
        val idx = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (idx < 0) return
        musicController.setPlayListLazy(songs, startIndex = idx, sourceId = pagingPlaylistId, origin = QueueOriginMetadata(pagingPlaylistId, headerController.state.title, (headerController.state.artwork as? PlaylistHeaderArtwork.Remote)?.url))
        enrichCurrentPlaylistQueueIfActive()
    }

    /** 当前歌单仍在播放时，按歌曲身份补齐异步加载的新曲目。 */
    private fun enrichCurrentPlaylistQueueIfActive() {
        if (!musicController.isPlayListSource(pagingPlaylistId)) return
        val missing = missingPlayableSongs(
            loaded = contentAdapter.currentSongs,
            queued = musicController.playList.value,
        )
        if (missing.isNotEmpty()) musicController.appendSongsLazy(missing)
    }

    private suspend fun loadPlaylistInitial(playlistId: String, fallbackCoverUrl: String, forceRefresh: Boolean = false) = coroutineScope {
        val publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false)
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
        detailDeferred.await().onSuccess { resp ->
            val item = resp.data.firstOrNull()
            if (item != null) {
                val t = item.name.ifBlank { "" }
                val d = item.intro.ifBlank { item.tags }.ifBlank { "" }
                val cover = item.pic.ifBlank { fallbackCoverUrl }
                withContext(Dispatchers.Main) {
                    headerController.updateHeader(
                        title = t,
                        description = d,
                        artwork = PlaylistHeaderArtwork.Remote(cover, source = SongType.KG),
                    )
                }
            }
        }

        val firstResult = firstDeferred.await()
        val first = firstResult.getOrNull()?.data
        val raw = first?.tracks
        withContext(Dispatchers.Main) {
            if (first == null || raw == null) {
                if (contentAdapter.visibleSongCount == 0) {
                    contentAdapter.setFirstPageFailed(firstResult.exceptionOrNull())
                } else {
                    cn.partialy.pm.ui.message.PmMessage.warning(this@PlaylistDetailActivity, R.string.playlist_partial_load_warning)
                }
                return@withContext
            }
            val mapped = raw.mapNotNull { it.toSongInfoOrNull() }
            val total = first.count
            playlistApiTotalCount = total
            val label = getString(
                R.string.playlist_track_count_compact,
                if (total > 0) total else mapped.size,
            )
            headerController.updateHeader(trackCountText = label)
            syncPlaylistCollectButton()

            contentAdapter.setFirstPageSuccess(
                rows = mapped,
                apiTotal = total,
                apiPage = 1,
                apiPageSize = FIRST_PAGE_SIZE,
            )
            searchOverlay.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
            if (raw.size >= FIRST_PAGE_SIZE) {
                loadAllRemainingTracks(playlistId, raw.size, total, raw.map { it.pageKey() }, forceRefresh)
            } else {
                contentAdapter.finishPagination()
                playlistApiTotalCount = mapped.size
                headerController.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, mapped.size))
            }
        }
    }

    /** 分批流式加载歌单全部剩余歌曲 */
    private fun loadAllRemainingTracks(playlistId: String, loadedCount: Int, totalCount: Int, firstIds: List<String>, forceRefresh: Boolean = false) {
        allTracksLoadJob?.cancel()
        contentAdapter.setLoadingRemaining(true)
        allTracksLoadJob = lifecycleScope.launch {
            var failed = false
            try {
                val publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false)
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
                    contentAdapter.appendFromApi(songs, totalCount, page, pageSize)
                    searchOverlay.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
                    enrichCurrentPlaylistQueueIfActive()
                    offset += raw.size
                    if (raw.size < pageSize) break
                    page++
                }
                if (page > 10000) failed = true
            } finally {
                if (isActive) {
                    contentAdapter.finishPagination()
                    playlistApiTotalCount = contentAdapter.currentSongs.size
                    headerController.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, contentAdapter.currentSongs.size))
                    if (failed) cn.partialy.pm.ui.message.PmMessage.warning(this@PlaylistDetailActivity, getString(R.string.playlist_partial_load_warning))
                }
            }
        }
    }

    companion object {
        /** 首屏快速显示的歌曲数 */
        private const val FIRST_PAGE_SIZE = 50

        private const val EXTRA_PLAYLIST_ID = "playlist_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COVER_URL = "cover_url"
        private const val EXTRA_PLAY_COUNT_LABEL = "play_count_label"
        private const val EXTRA_TRACK_COUNT = "track_count"
        private const val EXTRA_PUBLIC_ONLY = "public_only"

        fun start(
            context: Context,
            playlistId: String,
            title: String,
            coverUrl: String,
            playCountLabel: String,
            trackCount: Int = 0,
            publicOnly: Boolean = false,
        ) {
            val i = Intent(context, PlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_COVER_URL, coverUrl)
                putExtra(EXTRA_PLAY_COUNT_LABEL, playCountLabel)
                putExtra(EXTRA_TRACK_COUNT, trackCount)
                putExtra(EXTRA_PUBLIC_ONLY, publicOnly)
            }
            AppActivityTransitions.startDrawerPage(context, i, useMiniPlayerTransition = true)
        }
    }
}

internal fun cn.partialy.pm.model.KgPlaylistTrackRow.toSongInfoOrNull(): SongInfo? {
    val id = hash.trim()
    if (id.isEmpty()) return null

    val coverUrl = cover
    val (artist, title) = run {
        val fromSinger = singerinfo.map { it.name.trim() }.filter { it.isNotEmpty() }
        if (fromSinger.isNotEmpty()) {
            val rawTitle = name.substringAfter(" - ", missingDelimiterValue = name).trim()
            fromSinger.joinToString("、") to rawTitle.ifBlank { name }
        } else {
            val parts = name.split(" - ", limit = 2)
            if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to name
        }
    }
    return SongInfo(
        id = id,
        type = SongType.KG,
        name = title.ifBlank { name },
        artist = artist,
        album = albuminfo?.name,
        coverUrl = coverUrl,
        duration = (timelen / 1000).coerceAtLeast(0),
        kgMixSongId = mixSongId.takeIf { it > 0 }?.toString(),
        lyric = null,
    )
}
