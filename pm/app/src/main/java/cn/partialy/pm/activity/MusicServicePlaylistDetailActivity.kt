package cn.partialy.pm.activity

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.playlistdetail.*
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Unified music-service playlist snapshot. Native KG/WY details retain their own pagination. */
@AndroidEntryPoint
class MusicServicePlaylistDetailActivity : BaseDownloadActivity() {
    @Inject lateinit var repository: MusicServiceRepository
    @Inject lateinit var manager: PlaylistCollectionManager
    private val conversionModel: OnlinePlaylistToLocalViewModel by viewModels()
    private lateinit var conversion: OnlinePlaylistToLocalCoordinator
    private lateinit var binding: ActivityPlaylistDetailBinding
    private lateinit var header: PlaylistDetailHeaderController
    private lateinit var adapter: PlaylistDetailContentAdapter
    private lateinit var interaction: PlaylistDetailInteractionController
    private lateinit var searchOverlay: HostSearchOverlayController
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private lateinit var source: MusicServiceSource
    private lateinit var playlist: CollectedPlaylist
    private val libraryGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
    private var loaded = false
    private var complete = false
    private val sourceId get() = "${source.platform}:${playlist.id}"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistDetailBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        source = MusicServiceSource.entries.firstOrNull { it.platform == intent.getStringExtra("source") }
            ?: run { finish(); return }
        val id = intent.getStringExtra("id").orEmpty()
        if (id.isBlank()) { finish(); return }
        val storageType = CollectedPlaylistType.valueOf(source.songType.name)
        playlist = manager.getCollectedPlaylist(storageType, id) ?: CollectedPlaylist(
            storageType, id, intent.getStringExtra("name").orEmpty().ifBlank { id },
            intent.getStringExtra("desc").orEmpty(), intent.getStringExtra("cover").orEmpty(),
            intent.getIntExtra("count", 0).coerceAtLeast(0),
        )
        conversion = OnlinePlaylistToLocalCoordinator(this, conversionModel)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)
        header = PlaylistDetailHeaderController(binding.playlistHeader)
        header.updateHeader(title = playlist.name, description = playlist.intro,
            artwork = PlaylistHeaderArtwork.Remote(playlist.cover, source = source.songType))
        adapter = PlaylistDetailContentAdapter(
            onSongClick = { play(it) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                adapter.notifySongChanged(song)
                if (::searchOverlay.isInitialized) searchOverlay.notifySongChanged(song)
            },
            onMoreClick = { song -> SongMoreMenu.show(this, song, SongMoreMenuDependencies(
                musicController = musicController, loveManager = loveManager,
                playlistCollectionManager = manager, onDownloadClick = { startSongDownloadFlow(it) })) },
            onSongLongClick = { openBatch(playlistSongKey(it)) },
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
        binding.recyclerView.itemAnimator = null
        observeSongListPlaybackState(musicController, adapter)
        searchOverlay = HostSearchOverlayController.forSongs(
            activity = this,
            binding = binding.searchOverlay,
            musicController = musicController,
            underlyingViews = listOf(binding.playlistAppBar, binding.recyclerView, binding.headerBar),
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onSongClick = { play(it) },
            onPlayAll = { play(null) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                adapter.notifySongChanged(song)
                searchOverlay.notifySongChanged(song)
            },
            onMoreClick = { song -> SongMoreMenu.show(this, song, SongMoreMenuDependencies(
                musicController = musicController, loveManager = loveManager,
                playlistCollectionManager = manager, onDownloadClick = { startSongDownloadFlow(it) })) },
            onVisibilityChanged = { visible ->
                if (::interaction.isInitialized) {
                    interaction.setSearchOverlayVisible(visible)
                }
            },
        )
        interaction = PlaylistDetailInteractionController.attach(this, binding, header, adapter,
            onPlayAll = { play(null) }, onToggleCollect = ::toggleCollect,
            onSearchRequested = {
                val playlistTitle = header.state.title
                val hint = if (playlistTitle.isNotBlank()) {
                    getString(R.string.playlist_search_hint_with_title, playlistTitle)
                } else {
                    getString(R.string.loved_songs_search_hint)
                }
                searchOverlay.open(hint, adapter.currentSongs, R.string.playlist_detail_search_empty)
            },
            onBatchRequested = { openBatch() },
            searchOverlay = searchOverlay)
        binding.backButton.setOnClickListener { finish() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!interaction.closeSearchIfOpen()) finish() }
        })
        binding.shareButton.isVisible = MusicSourceRuntime.can(source.songType, MusicCapability.SHARE)
        binding.shareButton.setOnClickListener { ShareBottomSheet.showPlaylist(this, playlist.toCanonicalPlaylist()) }
        binding.moreButton.setOnClickListener {
            if (libraryGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { finish(); return@setOnClickListener }
            PlaylistActionBottomSheet.show(this, playlist.toCanonicalPlaylist(),
                deleteTarget = manager.getCollectedPlaylist(playlist.type, playlist.id),
                manager = manager, onDeleted = { finish() },
                onConvertToLocal = if (complete && MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST)) {
                    { conversion.request(playlist.toCanonicalPlaylist(), adapter.currentSongs, snapshotComplete = true) }
                } else null)
        }
        miniPlayer = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks(); startObserving(this@MusicServicePlaylistDetailActivity)
        }
        lifecycleScope.launch {
            loveManager.loveListFlow.collect {
                adapter.notifyDataSetChanged()
                searchOverlay.notifyDataSetChanged()
            }
        }
        lifecycleScope.launch { manager.playlistsFlow.collect { syncCollection() } }
        syncCollection()
        adapter.showInitialLoading()
        lifecycleScope.launch {
            try {
                val snapshot = if (source != MusicServiceSource.QQ || intent.getStringExtra("qqSessionKey") == repository.qqPlaylistSessionKey()) {
                    OnlinePlaylistBatchSessionStore.getComplete(intent.getStringExtra("snapshotToken"), source.songType, playlist.id)
                } else null
                val songs = snapshot ?: repository.playlistTracks(source, playlist.id).map { it.toSongInfo() }
                complete = true
                playlist = playlist.copy(count = songs.size)
                loaded = true
                adapter.setStaticSongs(songs, R.string.no_data)
                searchOverlay.updateSongs(songs, R.string.playlist_detail_search_empty)
                header.updateHeader(trackCountText = getString(R.string.playlist_track_count_compact, songs.size),
                    description = playlist.intro)
                syncCollection()
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                adapter.setFirstPageFailed(error)
                if (source == MusicServiceSource.QQ) {
                    cn.partialy.pm.ui.message.PmMessage.warning(this@MusicServicePlaylistDetailActivity, R.string.playlist_account_load_failed)
                }
            }
        }
    }

    private fun play(song: SongInfo?) {
        if (!loaded) return
        val songs = adapter.currentSongs
        val index = if (song == null) 0 else songs.indexOfFirst { it.type == song.type && it.id == song.id }
        if (index in songs.indices) musicController.setPlayListLazy(songs, startIndex = index, sourceId = sourceId, origin = QueueOriginMetadata(sourceId, playlist.name, playlist.cover))
    }

    private fun openBatch(selected: String? = null) {
        if (libraryGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { finish(); return }
        if (!loaded || adapter.currentSongs.isEmpty()) return
        OnlinePlaylistBatchActivity.start(this, source.songType, playlist.id, playlist.name,
            adapter.currentSongs, adapter.currentSongs.size, selected, snapshotComplete = complete)
    }

    private fun syncCollection() {
        val collected = manager.isCollected(playlist.type, playlist.id)
        val canCollect = MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST_TRACKS)
        header.updateCollectionState(collected || canCollect, collected || canCollect, collected)
    }

    private fun toggleCollect() {
        if (libraryGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { finish(); return }
        if (manager.isCollected(playlist.type, playlist.id)) manager.removePlaylist(playlist.type, playlist.id)
        else if (MusicSourceRuntime.can(source.songType, MusicCapability.PLAYLIST_TRACKS)) manager.addNetworkPlaylist(playlist)
        syncCollection()
    }

    override fun onDestroy() {
        miniPlayer?.onDestroy()
        if (::searchOverlay.isInitialized) searchOverlay.dispose()
        if (::interaction.isInitialized) interaction.dispose()
        if (::header.isInitialized) header.dispose()
        super.onDestroy()
    }

    companion object {
        fun start(
            context: Context, source: String, id: String, name: String, cover: String, desc: String, count: Int,
            snapshotToken: String? = null, qqSessionKey: String? = null,
        ) {
            if (MusicServiceSource.entries.none { it.platform == source } || id.isBlank()) return
            val intent = Intent(context, MusicServicePlaylistDetailActivity::class.java).apply {
                putExtra("source", source); putExtra("id", id); putExtra("name", name)
                putExtra("cover", cover); putExtra("desc", desc); putExtra("count", count); putExtra("snapshotToken", snapshotToken)
                putExtra("qqSessionKey", qqSessionKey)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
