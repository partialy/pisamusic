package cn.partialy.pm.ui.artist.fragment

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.message.MessageType
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.PlaylistBatchActionCoordinator
import cn.partialy.pm.ui.mine.filterPlaylistSongs
import cn.partialy.pm.ui.mine.invertPlaylistSongs
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.mine.resolveSelectedPlaylistSongs
import cn.partialy.pm.ui.mine.selectAllPlaylistSongs
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistBatchSessionStore
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchPageFragment
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 歌手主页 / 专辑详情歌曲批量操作 Fragment，复用全站统一多选骨架与二级栈联动。 */
@AndroidEntryPoint
internal class ArtistSongBatchFragment : PmBatchPageFragment() {

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val loveManager get() = hostActivity.loveManager

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var adapter: PmBatchSongAdapter

    private var sourceSongs: List<SongInfo> = emptyList()
    private var filteredSongs: List<SongInfo> = emptyList()
    private val selectedKeys = linkedSetOf<String>()
    private var pendingInitialScrollKey: String? = null
    private val libraryGeneration = AccountSessionStore.libraryGeneration
    private var busy = false
    private var renderedCount = PAGE_SIZE
    private var filterJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val token = savedInstanceState?.getString(TOKEN) ?: arguments?.getString(TOKEN)
        sourceSongs = OnlinePlaylistBatchSessionStore.get(token)
        if (sourceSongs.isEmpty()) {
            view.post { if (this.view === view) closePage() }
            return
        }

        selectedKeys.addAll(
            savedInstanceState?.getStringArrayList(SELECTED)
                ?: listOfNotNull(arguments?.getString(INITIAL_SELECTED)),
        )
        pendingInitialScrollKey = if (savedInstanceState != null) {
            savedInstanceState.getString(PENDING_SCROLL)
        } else {
            arguments?.getString(INITIAL_SELECTED)
        }

        val title = arguments?.getString(TITLE).orEmpty().ifBlank { getString(R.string.online_batch_title) }
        bindBatchController(
            PmBatchSelectionConfig(
                title = title,
                searchHint = getString(R.string.local_playlist_song_management_search_hint),
                thirdActionMode = PmBatchThirdActionMode.OperationsMenu,
            ),
        )
        batchController.setSearchTextSilently(savedInstanceState?.getString(QUERY).orEmpty())

        setupList()
        setupInteractions()
        runFilter(resetWindow = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!hasBatchView) return
        outState.putString(QUERY, batchController.currentQuery())
        outState.putStringArrayList(SELECTED, ArrayList(selectedKeys))
        outState.putString(PENDING_SCROLL, pendingInitialScrollKey)
        outState.putString(TOKEN, OnlinePlaylistBatchSessionStore.put(sourceSongs))
    }

    override fun onDestroyView() {
        filterJob?.cancel()
        filterJob = null
        super.onDestroyView()
    }

    private fun setupList() {
        adapter = PmBatchSongAdapter { item ->
            if (busy) return@PmBatchSongAdapter
            if (!selectedKeys.remove(item.stableKey)) {
                selectedKeys.add(item.stableKey)
            }
            render()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@ArtistSongBatchFragment.adapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                    if (layoutManager.findLastVisibleItemPosition() >=
                        this@ArtistSongBatchFragment.adapter.itemCount - LOAD_MORE_THRESHOLD &&
                        renderedCount < filteredSongs.size
                    ) {
                        renderedCount += PAGE_SIZE
                        render()
                    }
                }
            })
        }
    }

    private fun setupInteractions() {
        batchController.bindSearch(scope = viewLifecycleOwner.lifecycleScope, debounceMs = FILTER_DEBOUNCE_MS) {
            runFilter(resetWindow = true)
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                if (busy) return@setBottomActionListeners
                selectedKeys.addAll(selectAllPlaylistSongs(filteredSongs, selectedKeys))
                render()
            },
            onInvert = {
                if (busy) return@setBottomActionListeners
                val next = invertPlaylistSongs(filteredSongs, selectedKeys)
                selectedKeys.clear()
                selectedKeys.addAll(next)
                render()
            },
            onThirdAction = { showOperations() },
        )
    }

    private fun runFilter(resetWindow: Boolean) {
        filterJob?.cancel()
        val snapshot = sourceSongs
        val query = batchController.currentQuery()
        filterJob = viewLifecycleOwner.lifecycleScope.launch {
            filteredSongs = withContext(Dispatchers.Default) { filterPlaylistSongs(snapshot, query) }
            if (resetWindow) renderedCount = PAGE_SIZE
            render()
        }
    }

    private fun showOperations() {
        if (libraryGeneration != AccountSessionStore.libraryGeneration) {
            closePage()
            return
        }
        if (busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        val actions = buildList {
            if (songs.any { MusicSourceRuntime.can(it.type, MusicCapability.DOWNLOAD) }) {
                add(
                    PlaylistBatchActionCoordinator.createAnchoredBatchDownloadMenuItem(
                        requireActivity(),
                    ) { downloadSelected() },
                )
            }
            if (songs.any { MusicSourceRuntime.can(it.type, MusicCapability.FAVORITE) }) {
                add(
                    PmAnchoredMenuItem(
                        title = getString(R.string.online_batch_favorite),
                        iconRes = R.drawable.ic_love_24,
                        onClick = { favoriteSelected() },
                    ),
                )
            }
            if (songs.any { MusicSourceRuntime.can(it.type, MusicCapability.PLAYLIST) }) {
                add(
                    PmAnchoredMenuItem(
                        title = getString(R.string.online_batch_add),
                        iconRes = R.drawable.ic_add_to_playlist_24,
                        onClick = { addSelected() },
                    ),
                )
            }
        }
        if (actions.isNotEmpty()) {
            batchController.showOperationsMenu(actions)
        }
    }

    private fun addSelected() {
        if (libraryGeneration != AccountSessionStore.libraryGeneration || busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        busy = true
        render()
        PlaylistBatchActionCoordinator.addSelected(
            hostActivity,
            songs,
            musicController,
            playlistCollectionManager,
            onHandled = { keys ->
                selectedKeys.removeAll(keys)
                if (hasBatchView) render()
            },
            onFinished = {
                busy = false
                if (hasBatchView) render()
            },
        )
    }

    private fun downloadSelected() {
        if (libraryGeneration != AccountSessionStore.libraryGeneration || busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        busy = true
        render()
        hostActivity.startPlaylistBatchDownloadFlow(
            songs,
            onHandled = { keys ->
                selectedKeys.removeAll(keys)
                if (hasBatchView) render()
            },
            onFinished = {
                busy = false
                if (hasBatchView) render()
            },
        )
    }

    private fun favoriteSelected() {
        if (libraryGeneration != AccountSessionStore.libraryGeneration || busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        busy = true
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { loveManager.addSongsToLoveList(songs) }
                (result.added + result.existing).forEach { selectedKeys.remove(playlistSongKey(it)) }
                val act = activity ?: return@launch
                if (!act.isDestroyed) {
                    PmMessage.show(
                        act,
                        if (result.failed.isNotEmpty()) MessageType.WARNING else MessageType.SUCCESS,
                        getString(R.string.online_batch_favorite_result, result.added.size, result.existing.size, result.failed.size),
                        2000L,
                        null,
                    )
                }
            } finally {
                busy = false
                if (hasBatchView) render()
            }
        }
    }

    private fun render() {
        if (!hasBatchView) return
        val initialIndex = pendingInitialScrollKey?.let { key ->
            filteredSongs.indexOfFirst { playlistSongKey(it) == key }.takeIf { it >= 0 }
        }
        if (initialIndex != null) {
            renderedCount = maxOf(renderedCount, initialIndex + 1)
            pendingInitialScrollKey = null
        }

        val unknownArtist = getString(R.string.local_music_scan_unknown_artist)
        val items = filteredSongs.take(renderedCount).map { song ->
            val key = playlistSongKey(song)
            PmBatchSongItem(
                stableKey = key,
                title = song.name,
                artist = song.artist.ifBlank { unknownArtist },
                sourceType = song.type,
                sourcePlayable = song.playable,
                coverModel = SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL),
                selected = key in selectedKeys,
                enabled = !busy,
            )
        }
        adapter.submitList(items) {
            if (initialIndex != null && hasBatchView) {
                (binding.batchRecyclerView.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(initialIndex, 0)
            }
        }

        batchController.setSearchEnabled(!busy)
        batchController.renderStatusStrip(null)

        val hasQuery = batchController.currentQuery().isNotBlank()
        batchController.renderEmpty(
            visible = filteredSongs.isEmpty(),
            kind = if (hasQuery) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY,
            message = getString(
                if (hasQuery) R.string.pm_batch_search_empty else R.string.local_playlist_song_management_empty,
            ),
            loading = false,
        )

        val resolvedSelectedCount = sourceSongs.count { playlistSongKey(it) in selectedKeys }
        batchController.renderSelection(
            selectedCount = resolvedSelectedCount,
            totalSelectable = sourceSongs.size,
            unitText = getString(R.string.pm_batch_unit_song),
            hasVisibleSelectable = filteredSongs.isNotEmpty(),
            busy = busy,
            canBatchSelect = true,
        )
    }

    companion object {
        const val ROUTE_TAG = "artist_song_batch"
        private const val PAGE_SIZE = 40
        private const val LOAD_MORE_THRESHOLD = 8
        private const val FILTER_DEBOUNCE_MS = 150L
        private const val TITLE = "title"
        private const val TOKEN = "sessionToken"
        private const val QUERY = "query"
        private const val SELECTED = "selectedKeys"
        private const val INITIAL_SELECTED = "initial_selected_song_key"
        private const val PENDING_SCROLL = "pendingScroll"

        fun newArguments(
            title: String,
            token: String,
            initialSelectedKey: String? = null,
        ): Bundle = Bundle().apply {
            putString(TITLE, title)
            putString(TOKEN, token)
            putString(INITIAL_SELECTED, initialSelectedKey)
        }
    }
}
