package cn.partialy.pm.activity

import cn.partialy.pm.librarysort.BatchSongDrag
import cn.partialy.pm.librarysort.LibrarySortController
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.addCallback
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.PlaylistBatchActionCoordinator
import cn.partialy.pm.ui.mine.filterPlaylistSongs
import cn.partialy.pm.ui.mine.invertPlaylistSongs
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.mine.resolveSelectedPlaylistSongs
import cn.partialy.pm.ui.mine.selectAllPlaylistSongs
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** 本地歌单歌曲的筛选、批量选择与删除页面；[playlistsFlow] 与本地快照是列表的权威来源。 */
@AndroidEntryPoint
class LocalPlaylistSongManagementActivity : BaseDownloadActivity() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private val sorting by lazy { LibrarySortController(this) }
    private lateinit var binding: LayoutPmBatchSelectionBinding
    private lateinit var batchController: PmBatchSelectionController
    private lateinit var coverLoader: LocalCoverLoader
    private lateinit var drag: BatchSongDrag
    private lateinit var adapter: PmBatchSongAdapter
    private lateinit var playlistId: String

    private val selectedKeys = linkedSetOf<String>()
    private var pendingInitialScrollKey: String? = null
    private var sourceSongs: List<SongInfo> = emptyList()
    private var filteredSongs: List<SongInfo> = emptyList()
    private var renderedCount = PAGE_SIZE
    private var filterJob: Job? = null
    private var hasLoaded = false
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutPmBatchSelectionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty()
        if (playlistId.isBlank()) {
            finish()
            return
        }

        val playlistTitle = intent.getStringExtra(EXTRA_PLAYLIST_TITLE).orEmpty()
        val resolvedTitle = playlistTitle.ifBlank {
            getString(R.string.local_playlist_song_management_title)
        }

        selectedKeys.addAll(
            savedInstanceState?.getStringArrayList(SAVED_SELECTION)
                ?: listOfNotNull(intent.getStringExtra(EXTRA_INITIAL_SELECTED)),
        )
        pendingInitialScrollKey = if (savedInstanceState != null) {
            savedInstanceState.getString(SAVED_SCROLL)
        } else {
            intent.getStringExtra(EXTRA_INITIAL_SELECTED)
        }

        batchController = PmBatchSelectionController(
            binding = binding,
            config = PmBatchSelectionConfig(
                title = resolvedTitle,
                searchHint = getString(R.string.local_playlist_song_management_search_hint),
                thirdActionMode = PmBatchThirdActionMode.OperationsMenu,
            ),
        )
        batchController.attachSystemBars(this)
        batchController.setBackListener { finish() }
        onBackPressedDispatcher.addCallback(this) { finish() }
        batchController.setSearchTextSilently(savedInstanceState?.getString(SAVED_QUERY).orEmpty())

        setupList()
        drag = BatchSongDrag(this, binding, adapter, sorting, keys = {
            val scope = sorting.current?.scope
            if (scope == null) emptyList() else sourceSongs.map(scope::songKey)
        }, render = ::render)
        setupInteractions()
        render()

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
                    updateSource(songs)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batchController.onResume()
    }

    override fun onDestroy() {
        if (::drag.isInitialized) drag.release()
        filterJob?.cancel()
        coverLoader.clear()
        batchController.dispose()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(SAVED_SELECTION, ArrayList(selectedKeys))
        outState.putString(SAVED_SCROLL, pendingInitialScrollKey)
        outState.putString(SAVED_QUERY, batchController.currentQuery())
        super.onSaveInstanceState(outState)
    }

    private fun setupList() {
        coverLoader = LocalCoverLoader(applicationContext, lifecycleScope)
        adapter = PmBatchSongAdapter(localCoverLoader = coverLoader) { item ->
            if (busy) return@PmBatchSongAdapter
            if (!selectedKeys.remove(item.stableKey)) {
                selectedKeys.add(item.stableKey)
            }
            render()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@LocalPlaylistSongManagementActivity)
            adapter = this@LocalPlaylistSongManagementActivity.adapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                    if (layoutManager.findLastVisibleItemPosition() >=
                        this@LocalPlaylistSongManagementActivity.adapter.itemCount - LOAD_MORE_THRESHOLD
                    ) {
                        recyclerView.post { if (!isDestroyed) appendNextWindow() }
                    }
                }
            })
        }
    }

    private fun setupInteractions() {
        batchController.bindSearch(scope = lifecycleScope, debounceMs = FILTER_DEBOUNCE_MS) {
            runFilter()
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                if (busy) return@setBottomActionListeners
                val allKeys = selectAllPlaylistSongs(filteredSongs, selectedKeys)
                selectedKeys.clear()
                selectedKeys.addAll(allKeys)
                render()
            },
            onInvert = {
                if (busy) return@setBottomActionListeners
                val nextSelected = invertPlaylistSongs(filteredSongs, selectedKeys)
                selectedKeys.clear()
                selectedKeys.addAll(nextSelected)
                render()
            },
            onThirdAction = { showOperations() },
        )
    }

    private fun showOperations() {
        if (busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        batchController.showOperationsMenu(
            listOf(
                PlaylistBatchActionCoordinator.createAnchoredBatchDownloadMenuItem(this) {
                    downloadSelected()
                },
                PmAnchoredMenuItem(
                    title = getString(R.string.online_batch_add),
                    iconRes = R.drawable.ic_add_to_playlist_24,
                    onClick = { addSelected() },
                ),
                PmAnchoredMenuItem(
                    title = getString(R.string.delete),
                    iconRes = R.drawable.ic_delete_24,
                    danger = true,
                    onClick = { confirmDeleteSelected() },
                ),
            ),
        )
    }

    private fun downloadSelected() {
        if (busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        busy = true
        render()
        startPlaylistBatchDownloadFlow(
            songs,
            onHandled = { keys ->
                selectedKeys.removeAll(keys)
                if (!isDestroyed) render()
            },
            onFinished = {
                busy = false
                if (!isDestroyed) render()
            },
        )
    }

    private fun addSelected() {
        if (busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        busy = true
        render()
        PlaylistBatchActionCoordinator.addSelected(
            this,
            songs,
            musicController,
            playlistCollectionManager,
            excludeLocalPlaylistId = playlistId,
            onHandled = { keys ->
                selectedKeys.removeAll(keys)
                if (!isDestroyed) render()
            },
            onFinished = {
                busy = false
                if (!isDestroyed) render()
            },
        )
    }

    private fun confirmDeleteSelected() {
        if (busy) return
        val songs = resolveSelectedPlaylistSongs(sourceSongs, selectedKeys)
        if (songs.isEmpty()) return
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.local_playlist_song_management_delete_confirm_title),
            message = getString(R.string.local_playlist_song_management_delete_confirm_message, songs.size),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
            onConfirm = {
                if (!busy) {
                    busy = true
                    render()
                    val keys = selectedKeys.toSet()
                    lifecycleScope.launch {
                        try {
                            val removedKeys = withContext(Dispatchers.IO) {
                                val targets = resolveSelectedPlaylistSongs(
                                    playlistCollectionManager.getLocalPlaylistSongs(playlistId),
                                    keys,
                                )
                                playlistCollectionManager.removeSongsFromLocalPlaylistByIdentity(playlistId, targets)
                                val remaining = playlistCollectionManager.getLocalPlaylistSongs(playlistId)
                                    .mapTo(hashSetOf(), ::playlistSongKey)
                                targets.mapTo(linkedSetOf(), ::playlistSongKey) - remaining
                            }
                            selectedKeys.removeAll(removedKeys)
                            if (removedKeys.isNotEmpty()) {
                                PmMessage.success(
                                    this@LocalPlaylistSongManagementActivity,
                                    getString(R.string.local_playlist_song_management_delete_success, removedKeys.size),
                                )
                            } else {
                                PmMessage.warning(this@LocalPlaylistSongManagementActivity, R.string.playlist_batch_remove_failed)
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            PmMessage.error(this@LocalPlaylistSongManagementActivity, R.string.playlist_batch_remove_failed)
                        } finally {
                            busy = false
                            if (!isDestroyed) render()
                        }
                    }
                }
            },
        )
    }

    private fun updateSource(songs: List<SongInfo>) {
        hasLoaded = true
        sourceSongs = songs
        selectedKeys.retainAll(sourceSongs.mapTo(mutableSetOf(), ::playlistSongKey))
        runFilter()
    }

    private fun runFilter() {
        filterJob?.cancel()
        val query = batchController.currentQuery().trim()
        val sourceSnapshot = sourceSongs
        filterJob = lifecycleScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                filterPlaylistSongs(sourceSnapshot, query)
            }
            filteredSongs = filtered
            // 拖动提交后的 Flow 刷新保留当前窗口，避免跨页操作回跳。
            if (query.isNotBlank()) renderedCount = PAGE_SIZE
            render()
        }
    }

    private fun appendNextWindow() {
        if (renderedCount >= filteredSongs.size) return
        renderedCount = (renderedCount + PAGE_SIZE).coerceAtMost(filteredSongs.size)
        render()
    }

    private fun render() {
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
            val useLocalCover = song.type == SongType.LOCAL && song.playable
            PmBatchSongItem(
                stableKey = key,
                title = song.name,
                artist = song.artist.ifBlank { unknownArtist },
                sourceType = song.type,
                sourcePlayable = song.playable,
                coverModel = if (useLocalCover) null else SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL),
                localCoverReference = if (useLocalCover) song.id else null,
                selected = key in selectedKeys,
                enabled = !busy,
            )
        }
        drag.submit(items, ready = !busy && hasLoaded && filteredSongs.size == sourceSongs.size) {
            if (initialIndex != null) {
                (binding.batchRecyclerView.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(initialIndex, 0)
            }
        }

        batchController.setSearchEnabled(!busy)
        val hasQuery = batchController.currentQuery().isNotBlank()
        batchController.renderEmpty(
            visible = hasLoaded && filteredSongs.isEmpty(),
            kind = if (hasQuery) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY,
            message = getString(
                if (hasQuery) R.string.pm_batch_search_empty else R.string.local_playlist_song_management_empty,
            ),
        )
        batchController.renderSelection(
            selectedCount = selectedKeys.size,
            totalSelectable = sourceSongs.size,
            unitText = getString(R.string.pm_batch_unit_song),
            hasVisibleSelectable = filteredSongs.isNotEmpty(),
            busy = busy,
        )
    }

    companion object {
        private const val EXTRA_INITIAL_SELECTED = "initial_selected_song_key"
        private const val SAVED_SELECTION = "selectedKeys"
        private const val SAVED_SCROLL = "pendingScroll"
        private const val SAVED_QUERY = "query"
        private const val PAGE_SIZE = 40
        private const val LOAD_MORE_THRESHOLD = 8
        private const val FILTER_DEBOUNCE_MS = 150L
        private const val EXTRA_PLAYLIST_ID = "playlist_id"
        private const val EXTRA_PLAYLIST_TITLE = "playlist_title"

        fun start(context: Context, playlistId: String, title: String, initialSelectedKey: String? = null) {
            val intent = Intent(context, LocalPlaylistSongManagementActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_PLAYLIST_TITLE, title)
                putExtra(EXTRA_INITIAL_SELECTED, initialSelectedKey)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }
}
