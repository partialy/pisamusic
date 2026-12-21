package cn.partialy.pm.activity

import cn.partialy.pm.librarysort.LibrarySortController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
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
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailHeaderController
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailInteractionController
import cn.partialy.pm.ui.playlistdetail.PlaylistHeaderArtwork
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 自建本地歌单详情：复用统一歌单详情 Header、搜索和交互模块。 */
@AndroidEntryPoint
class LocalPlaylistDetailActivity : BaseDownloadActivity() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private val sorting by lazy { LibrarySortController(this) }
    private lateinit var binding: ActivityPlaylistDetailBinding
    private lateinit var playlistId: String
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private lateinit var headerController: PlaylistDetailHeaderController
    private lateinit var contentAdapter: PlaylistDetailContentAdapter
    private val batchLongPressGuard = cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard()
    private lateinit var interactionController: PlaylistDetailInteractionController
    private lateinit var searchOverlay: HostSearchOverlayController

    private fun createContentAdapter() = PlaylistDetailContentAdapter(
        onSongClick = ::playFromSong,
        isSongLiked = { loveManager.isSongInLoveList(it) },
        onLoveClick = { song ->
            loveManager.toggleLikeStatus(song)
            contentAdapter.notifySongChanged(song)
            if (::searchOverlay.isInitialized) searchOverlay.notifySongChanged(song)
        },
        onMoreClick = ::openSongMoreMenu,
        onSongLongClick = { song ->
            if (!isFinishing && !isDestroyed && batchLongPressGuard.acquire()) {
                LocalPlaylistSongManagementActivity.start(this, playlistId, headerController.state.title, initialSelectedKey = cn.partialy.pm.ui.mine.playlistSongKey(song))
            }
        },
    )

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistDetailBinding.inflate(layoutInflater)
        headerController = PlaylistDetailHeaderController(binding.playlistHeader)
        setDrawerContentView(binding.root, savedInstanceState)

        playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty()
        if (playlistId.isBlank()) {
            finish()
            return
        }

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
        // 本地自建歌单不提供分享，避免顶部入口与更多菜单行为不一致。
        binding.shareButton.visibility = android.view.View.GONE
        binding.moreButton.setOnClickListener {
            val playlist = currentLocalPlaylist()
            if (playlist == null) {
                PmMessage.error(this, R.string.mine_playlist_delete_failed)
                return@setOnClickListener
            }
            PlaylistActionBottomSheet.show(
                activity = this,
                playlist = playlist.toCanonicalPlaylist(),
                deleteTarget = playlist,
                manager = playlistCollectionManager,
                onDeleted = { finish() },
            )
        }

        contentAdapter = createContentAdapter()
        observeSongListPlaybackState(musicController, contentAdapter)
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@LocalPlaylistDetailActivity)
            adapter = contentAdapter
            itemAnimator = null
        }
        headerController.updateHeader(
            title = getString(R.string.mine_tab_playlists),
            artwork = PlaylistHeaderArtwork.LocalPlaylist(""),
            trackCountText = getString(R.string.playlist_zero_tracks),
        )
        headerController.updateCollectionState(
            visible = true,
            enabled = false,
            collected = true,
        )
        contentAdapter.setStaticSongs(emptyList(), R.string.local_playlist_empty_hint)

        val playAll: () -> Unit = {
            contentAdapter.currentSongs.takeIf { it.isNotEmpty() }?.let { musicController.setPlayListLazy(it, origin = QueueOriginMetadata("local_playlist:$playlistId", headerController.state.title)) }
        }
        searchOverlay = HostSearchOverlayController.forSongs(
            activity = this,
            binding = binding.searchOverlay,
            musicController = musicController,
            underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onSongClick = ::playFromSong,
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
            onToggleCollect = {},
            onSearchRequested = {
                val playlistTitle = headerController.state.title
                val hint = if (playlistTitle.isNotBlank()) {
                    getString(R.string.playlist_search_hint_with_title, playlistTitle)
                } else {
                    getString(R.string.loved_songs_search_hint)
                }
                searchOverlay.open(hint, contentAdapter.currentSongs, R.string.playlist_detail_search_empty)
            },
            onBatchRequested = {
                LocalPlaylistSongManagementActivity.start(
                    context = this,
                    playlistId = playlistId,
                    title = headerController.state.title,
                )
            },
            searchOverlay = searchOverlay,
        )

        binding.stickyPlayAllBar.sortPlaylistButton.setOnClickListener { anchor ->
            val scope = sorting.current?.scope ?: return@setOnClickListener
            sorting.show(anchor) { contentAdapter.currentSongs.map(scope::songKey) }
        }
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalPlaylistDetailActivity)
        }

        playlistCollectionManager.getAllPlaylists()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sorting.store.watch(playlistCollectionManager.playlistsFlow, playlistId).collect { (playlists, sort) ->
                    val meta = playlists.find {
                        it.type == CollectedPlaylistType.LOCAL && it.id == playlistId
                    }
                    if (meta == null) {
                        finish()
                        return@collect
                    }
                    val songs = withContext(Dispatchers.IO) {
                        sort.songs(playlistCollectionManager.getLocalPlaylistSongs(playlistId))
                    }
                    sorting.current = sort
                    sorting.syncButton(binding.stickyPlayAllBar.sortPlaylistButton)
                    headerController.updateHeader(
                        title = meta.name,
                        description = meta.intro,
                        artwork = PlaylistHeaderArtwork.LocalPlaylist(meta.cover),
                        trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                    )
                    contentAdapter.setStaticSongs(songs, R.string.local_playlist_empty_hint)
                    searchOverlay.updateSongs(songs, R.string.local_playlist_empty_hint)
                }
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

    private fun currentLocalPlaylist() =
        playlistCollectionManager.getCollectedPlaylist(CollectedPlaylistType.LOCAL, playlistId)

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

    private fun playFromSong(song: SongInfo) {
        val songs = contentAdapter.currentSongs
        val index = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (index < 0) return
        songs.subList(index, songs.size).takeIf { it.isNotEmpty() }?.let { musicController.setPlayListLazy(it, origin = QueueOriginMetadata("local_playlist:$playlistId", headerController.state.title)) }
    }

    override fun onDestroy() {
        sorting.dismiss()
        if (::searchOverlay.isInitialized) searchOverlay.dispose()
        if (::interactionController.isInitialized) interactionController.dispose()
        if (::headerController.isInitialized) headerController.dispose()
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PLAYLIST_ID = "local_playlist_id"

        fun start(context: Context, playlistId: String) {
            if (playlistId.isBlank()) return
            val intent = Intent(context, LocalPlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
