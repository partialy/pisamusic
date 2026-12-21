package cn.partialy.pm.activity

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.cookie.model.toSongInfoOrNull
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 网易云歌单详情：布局与交互同 [PlaylistDetailActivity]，曲目来自网关
 * [WyCookieRepository.getPlaylistTrackAll]（`/playlist/track/all`）。
 */
@AndroidEntryPoint
class WyPlaylistDetailActivity : BaseDownloadActivity() {
    private val conversionViewModel: OnlinePlaylistToLocalViewModel by viewModels()
    private lateinit var conversionCoordinator: OnlinePlaylistToLocalCoordinator

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    @Inject
    lateinit var wyCookieRepository: WyCookieRepository

    private lateinit var binding: ActivityPlaylistDetailBinding
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private var pagingPlaylistId: String = ""
    /** 收藏列表带来的曲目数提示，用于「共 n 首」 */
    private var playlistTrackTotalHint: Int = 0
    private lateinit var storageType: CollectedPlaylistType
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
                OnlinePlaylistBatchActivity.start(this, SongType.WY, pagingPlaylistId, headerController.state.title,
                    contentAdapter.currentSongs, playlistTrackTotalHint, cn.partialy.pm.ui.mine.playlistSongKey(song),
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

        if (!parseIntentArgs()) return

        setupSystemBars()
        setupHeaderBar()
        contentAdapter = createContentAdapter()
        observeSongListPlaybackState(musicController, contentAdapter)
        setupListView()
        setupPlayAllButtons()
        setupMiniPlayer()
        observeCollectionState()

        val cachedSongs = if (musicController.isPlayListSource(pagingPlaylistId)) {
            musicController.playList.value
        } else {
            emptyList()
        }
        if (cachedSongs.isNotEmpty()) {
            contentAdapter.setStaticSongs(cachedSongs, R.string.no_data)
            searchOverlay.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
            headerController.updateHeader(
                trackCountText = getString(R.string.playlist_track_count_compact, cachedSongs.size),
            )
        }

        initialLoadJob = lifecycleScope.launch { loadPlaylistInitial(pagingPlaylistId) }
    }

    /** 解析 Intent 参数，无效时关闭页面并返回 false */
    private fun parseIntentArgs(): Boolean {
        pagingPlaylistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty()
        if (pagingPlaylistId.isBlank()) {
            finish()
            return false
        }
        storageType = parseStorageType(intent.getStringExtra(EXTRA_STORAGE_TYPE))
        playlistTrackTotalHint = intent.getIntExtra(EXTRA_TRACK_COUNT, 0).coerceAtLeast(0)
        return true
    }

    /** 全屏沉浸、Insets、返回键 */
    private fun setupSystemBars() {
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::interactionController.isInitialized && interactionController.closeSearchIfOpen()) return
                finish()
            }
        })
    }

    /** 顶栏按钮点击 */
    private fun setupHeaderBar() {
        binding.backButton.setOnClickListener { finish() }
        binding.shareButton.setOnClickListener {
            ShareBottomSheet.showPlaylist(
                this,
                buildWyCollectedPlaylistForStorage().toCanonicalPlaylist(),
            )
        }
        binding.moreButton.setOnClickListener {
            val playlist = buildWyCollectedPlaylistForStorage()
            val deleteTarget = playlistCollectionManager.findWyLikeCollected(pagingPlaylistId)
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
                        initialLoadJob = lifecycleScope.launch { loadPlaylistInitial(pagingPlaylistId, true) }
                    }
                },
                onConvertToLocal = {
                    conversionCoordinator.request(buildWyCollectedPlaylistForStorage().toCanonicalPlaylist(),
                        contentAdapter.currentSongs, publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false))
                },
            )
        }
    }

    /** RecyclerView + Adapter + 用 Intent 数据填充初始 Header */
    private fun setupListView() {
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@WyPlaylistDetailActivity)
            adapter = contentAdapter
            itemAnimator = null
        }

        headerController.updateHeader(
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { getString(R.string.playlist_default_title) },
            description = intent.getStringExtra(EXTRA_PLAY_COUNT_LABEL).orEmpty()
                .ifBlank { getString(R.string.playlist_default_description) },
            artwork = PlaylistHeaderArtwork.Remote(intent.getStringExtra(EXTRA_COVER_URL).orEmpty(), source = SongType.WY),
            trackCountText = if (playlistTrackTotalHint > 0) {
                getString(R.string.playlist_track_count_compact, playlistTrackTotalHint)
            } else {
                ""
            },
        )
        contentAdapter.showInitialLoading()
    }

    /** 绑定唯一的“播放全部”吸顶工具条。 */
    private fun setupPlayAllButtons() {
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
                OnlinePlaylistBatchActivity.start(this, SongType.WY, pagingPlaylistId,
                    headerController.state.title, contentAdapter.currentSongs, playlistTrackTotalHint,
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
        syncPlaylistCollectButton()
    }

    /** 底部迷你播放条 */
    private fun setupMiniPlayer() {
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@WyPlaylistDetailActivity)
        }
    }

    /** 收藏状态变化监听 */
    private fun observeCollectionState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                playlistCollectionManager.playlistsFlow.collect { syncPlaylistCollectButton() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                loveManager.loveListFlow.collect {
                    contentAdapter.notifyDataSetChanged()
                    searchOverlay.notifyDataSetChanged()
                }
            }
        }
    }

    private fun parseStorageType(name: String?): CollectedPlaylistType {
        val t = runCatching { CollectedPlaylistType.valueOf(name.orEmpty()) }.getOrNull()
        return when (t) {
            CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> t
            else -> CollectedPlaylistType.WY
        }
    }

    private fun isWyPlaylistCollected(): Boolean =
        playlistCollectionManager.isCollected(CollectedPlaylistType.WY, pagingPlaylistId) ||
            playlistCollectionManager.isCollected(CollectedPlaylistType.IMPORT_WY, pagingPlaylistId)

    private fun syncPlaylistCollectButton() {
        val supported = pagingPlaylistId.isNotBlank()
        headerController.updateCollectionState(
            visible = true,
            enabled = supported,
            collected = supported && isWyPlaylistCollected(),
        )
    }

    private fun buildWyCollectedPlaylistForStorage(): CollectedPlaylist {
        val count = when {
            playlistTrackTotalHint > 0 -> playlistTrackTotalHint
            else -> contentAdapter.currentSongs.size
        }
        return CollectedPlaylist(
            type = storageType,
            id = pagingPlaylistId,
            name = headerController.state.title,
            intro = headerController.state.description,
            cover = (headerController.state.artwork as? PlaylistHeaderArtwork.Remote)?.url.orEmpty(),
            count = count.coerceAtLeast(0),
        )
    }

    private fun togglePlaylistCollect() {
        if (pagingPlaylistId.isBlank()) return
        when {
            playlistCollectionManager.isCollected(CollectedPlaylistType.WY, pagingPlaylistId) ->
                playlistCollectionManager.removePlaylist(CollectedPlaylistType.WY, pagingPlaylistId)
            playlistCollectionManager.isCollected(CollectedPlaylistType.IMPORT_WY, pagingPlaylistId) ->
                playlistCollectionManager.removePlaylist(CollectedPlaylistType.IMPORT_WY, pagingPlaylistId)
            else ->
                playlistCollectionManager.addNetworkPlaylist(buildWyCollectedPlaylistForStorage())
        }
        syncPlaylistCollectButton()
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

    private suspend fun loadPlaylistInitial(playlistId: String, forceRefresh: Boolean = false) {
        val sessionKey = wyCookieRepository.playlistSessionKey()
        val firstResult = withContext(Dispatchers.IO) {
            wyCookieRepository.getPlaylistTrackAll(
                id = playlistId,
                limit = FIRST_PAGE_SIZE,
                offset = 0,
                forceRefresh = forceRefresh,
                expectedSessionKey = sessionKey,
            )
        }
        val first = firstResult.getOrNull()
        withContext(Dispatchers.Main) {
            if (first == null || first.songs == null || (first.code != null && first.code != 200)) {
                if (contentAdapter.visibleSongCount == 0) {
                    contentAdapter.setFirstPageFailed(firstResult.exceptionOrNull())
                }
                cn.partialy.pm.ui.message.PmMessage.warning(this@WyPlaylistDetailActivity, R.string.playlist_account_load_failed)
                return@withContext
            }
            val mapped = first.songs.orEmpty().mapNotNull { it.toSongInfoOrNull() }
            val apiTotal = playlistTrackTotalHint
            val label = when {
                apiTotal > 0 -> getString(R.string.playlist_track_count_compact, apiTotal)
                mapped.isNotEmpty() -> getString(R.string.playlist_track_count_compact, mapped.size)
                else -> ""
            }
            headerController.updateHeader(trackCountText = label)
            syncPlaylistCollectButton()

            val raw = first.songs.orEmpty()
            contentAdapter.setFirstPageSuccess(
                rows = mapped,
                apiTotal = apiTotal,
                apiPage = 1,
                apiPageSize = FIRST_PAGE_SIZE,
            )
            searchOverlay.updateSongs(contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
            if (raw.size >= FIRST_PAGE_SIZE) {
                loadAllRemainingTracks(playlistId, raw.size, apiTotal, raw.map { it.id }, sessionKey, forceRefresh)
            } else {
                contentAdapter.finishPagination()
                playlistTrackTotalHint = mapped.size
                headerController.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, mapped.size))
            }
        }
    }

    /** 分批流式加载歌单全部剩余歌曲（offset-based） */
    private fun loadAllRemainingTracks(playlistId: String, loadedCount: Int, totalCount: Int, firstIds: List<Long?>, sessionKey: String, forceRefresh: Boolean) {
        allTracksLoadJob?.cancel()
        contentAdapter.setLoadingRemaining(true)
        allTracksLoadJob = lifecycleScope.launch {
            var failed = false
            try {
                val pageSize = resolveDynamicBatchSize(totalCount)
                var offset = loadedCount
                var page = 2
                val seen = hashSetOf<List<Long?>>(firstIds)
                while (isActive && page <= 10000) {
                    val data = withContext(Dispatchers.IO) {
                        wyCookieRepository.getPlaylistTrackAll(
                            id = playlistId, limit = pageSize, offset = offset, forceRefresh = forceRefresh,
                            expectedSessionKey = sessionKey,
                        ).getOrNull()
                    }
                    if (data == null || (data.code != null && data.code != 200)) { failed = true; break }
                    val raw = data.songs
                    if (raw == null || raw.size > pageSize) { failed = true; break }
                    if (raw.isEmpty()) break
                    if (!seen.add(raw.map { it.id })) { failed = true; break }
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
                    playlistTrackTotalHint = contentAdapter.currentSongs.size
                    headerController.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, contentAdapter.currentSongs.size))
                    if (failed) cn.partialy.pm.ui.message.PmMessage.warning(this@WyPlaylistDetailActivity, R.string.playlist_account_load_failed)
                }
            }
        }
    }

    override fun onDestroy() {
        if (::searchOverlay.isInitialized) searchOverlay.dispose()
        if (::interactionController.isInitialized) {
            interactionController.dispose()
        }
        if (::headerController.isInitialized) headerController.dispose()
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        allTracksLoadJob?.cancel()
        super.onDestroy()
    }

    companion object {
        /** 首屏快速显示的歌曲数 */
        private const val FIRST_PAGE_SIZE = 30

        private const val EXTRA_PLAYLIST_ID = "playlist_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COVER_URL = "cover_url"
        private const val EXTRA_PLAY_COUNT_LABEL = "play_count_label"
        private const val EXTRA_TRACK_COUNT = "track_count"
        private const val EXTRA_STORAGE_TYPE = "storage_type"
        private const val EXTRA_PUBLIC_ONLY = "public_only"

        fun start(
            context: Context,
            playlistId: String,
            title: String,
            coverUrl: String,
            playCountLabel: String,
            trackCount: Int,
            storageType: CollectedPlaylistType,
            publicOnly: Boolean = false,
        ) {
            val i = Intent(context, WyPlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_COVER_URL, coverUrl)
                putExtra(EXTRA_PLAY_COUNT_LABEL, playCountLabel)
                putExtra(EXTRA_TRACK_COUNT, trackCount)
                putExtra(EXTRA_STORAGE_TYPE, storageType.name)
                putExtra(EXTRA_PUBLIC_ONLY, publicOnly)
            }
            AppActivityTransitions.startDrawerPage(context, i, useMiniPlayerTransition = true)
        }
    }
}
