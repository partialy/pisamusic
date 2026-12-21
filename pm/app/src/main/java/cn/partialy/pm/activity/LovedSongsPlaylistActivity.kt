package cn.partialy.pm.activity

import cn.partialy.pm.librarysort.LibrarySortController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.partialy.pm.player.history.QueueOriginMetadata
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
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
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
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** “我的收藏”详情：复用统一歌单详情 Header、歌曲列表和播放交互。 */
@AndroidEntryPoint
class LovedSongsPlaylistActivity : BaseDownloadActivity() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private val sorting by lazy { LibrarySortController(this) }
    private lateinit var binding: ActivityPlaylistDetailBinding
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private lateinit var headerController: PlaylistDetailHeaderController
    private lateinit var contentAdapter: PlaylistDetailContentAdapter
    private val batchLongPressGuard = cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard()
    private lateinit var interactionController: PlaylistDetailInteractionController
    private lateinit var searchOverlay: HostSearchOverlayController

    private fun createContentAdapter() = PlaylistDetailContentAdapter(
        onSongClick = ::playFromSong,
        isSongLiked = { loveManager.isSongInLoveList(it) },
        onLoveClick = { loveManager.toggleLikeStatus(it) },
        onMoreClick = ::openSongMoreMenu,
        onSongLongClick = { song ->
            if (!isFinishing && !isDestroyed && batchLongPressGuard.acquire()) {
                LovedSongsManagementActivity.start(this, initialSelectedKey = cn.partialy.pm.ui.mine.playlistSongKey(song))
            }
        },
    )

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistDetailBinding.inflate(layoutInflater)
        headerController = PlaylistDetailHeaderController(binding.playlistHeader)
        setDrawerContentView(binding.root, savedInstanceState)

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
            ShareBottomSheet.showPlaylist(this, buildLovedSongsCanonical())
        }
        binding.moreButton.setOnClickListener {
            PlaylistActionBottomSheet.show(
                activity = this,
                playlist = buildLovedSongsCanonical(),
            )
        }

        contentAdapter = createContentAdapter()
        observeSongListPlaybackState(musicController, contentAdapter)
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@LovedSongsPlaylistActivity)
            adapter = contentAdapter
            itemAnimator = null
        }
        headerController.updateHeader(
            title = getString(R.string.my_favorites),
            description = getString(R.string.my_favorites_playlist_intro),
            artwork = PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach),
            trackCountText = getString(R.string.playlist_zero_tracks),
        )
        headerController.setSearchEnabled(false)
        headerController.updateCollectionState(
            visible = true,
            enabled = false,
            collected = true,
        )
        contentAdapter.setStaticSongs(emptyList(), R.string.loved_songs_empty_hint)

        val playAll: () -> Unit = {
            contentAdapter.currentSongs.takeIf { it.isNotEmpty() }?.let(musicController::setPlayList)
        }
        searchOverlay = HostSearchOverlayController.forSongs(
            activity = this,
            binding = binding.searchOverlay,
            musicController = musicController,
            underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onSongClick = ::playFromSong,
            onPlayAll = { playAll() },
            onLoveClick = { loveManager.toggleLikeStatus(it) },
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
                searchOverlay.open(
                    hint = getString(R.string.loved_songs_search_hint),
                    songs = contentAdapter.currentSongs,
                    emptyMessageRes = R.string.loved_songs_empty_hint,
                )
            },
            onBatchRequested = { LovedSongsManagementActivity.start(this) },
            searchOverlay = searchOverlay,
        )

        binding.stickyPlayAllBar.sortPlaylistButton.setOnClickListener { anchor ->
            val scope = sorting.current?.scope ?: return@setOnClickListener
            sorting.show(anchor) { contentAdapter.currentSongs.map(scope::songKey) }
        }
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LovedSongsPlaylistActivity)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sorting.store.watch(loveManager.loveListFlow).collect { (original, sort) ->
                    val songs = withContext(Dispatchers.Default) { sort.songs(original) }
                    sorting.current = sort
                    sorting.syncButton(binding.stickyPlayAllBar.sortPlaylistButton)
                    val newestCover = original.firstOrNull()?.coverUrl?.trim().orEmpty()
                    val artwork = if (newestCover.isBlank()) {
                        PlaylistHeaderArtwork.DrawableRes(R.drawable.my_favorites_cover_peach)
                    } else {
                        PlaylistHeaderArtwork.Remote(
                            newestCover,
                            R.drawable.my_favorites_cover_peach,
                        )
                    }
                    headerController.updateHeader(
                        artwork = artwork,
                        trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                    )
                    contentAdapter.setStaticSongs(songs, R.string.loved_songs_empty_hint)
                    searchOverlay.updateSongs(songs, R.string.loved_songs_empty_hint)
                }
            }
        }
    }

    private fun buildLovedSongsCanonical(): CanonicalPlaylist = CanonicalPlaylist(
        id = "favorite_songs",
        source = "local",
        name = getString(R.string.my_favorites),
        desc = getString(R.string.my_favorites_playlist_intro),
        cover = contentAdapter.currentSongs.firstOrNull()?.coverUrl?.trim().orEmpty(),
        song_count = contentAdapter.currentSongs.size,
    )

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
        musicController.setPlayListLazy(songs, startIndex = index, origin = QueueOriginMetadata("loved_songs", "我的收藏"))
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
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, LovedSongsPlaylistActivity::class.java),
                useMiniPlayerTransition = true,
            )
        }
    }
}
