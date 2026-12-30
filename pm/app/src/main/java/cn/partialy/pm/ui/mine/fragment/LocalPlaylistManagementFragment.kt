package cn.partialy.pm.ui.mine.fragment

import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.ui.dialog.PlaylistDeleteConfirmation
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.batchselection.PmBatchDirectActionStyle
import cn.partialy.pm.ui.widget.batchselection.PmBatchPageFragment
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 本地歌单的筛选、批量选择与删除页面；[playlistsFlow] 是列表的唯一权威来源。 */
@AndroidEntryPoint
internal class LocalPlaylistManagementFragment : PmBatchPageFragment() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var adapter: PmBatchPlaylistAdapter

    private val selectedIds = linkedSetOf<String>()
    private var pendingInitialScrollId: String? = null
    private var sourcePlaylists: List<CollectedPlaylist> = emptyList()
    private var filteredPlaylists: List<CollectedPlaylist> = emptyList()
    private var renderedCount = PAGE_SIZE
    private var filterJob: Job? = null
    private var hasFlowSnapshot = false
    private var hasLoaded = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        bindBatchController(
            PmBatchSelectionConfig(
                title = getString(R.string.local_playlist_management_title),
                searchHint = getString(R.string.local_playlist_management_search_hint),
                thirdActionMode = PmBatchThirdActionMode.DirectAction(
                    iconRes = R.drawable.ic_delete_24,
                    baseLabel = getString(R.string.pm_batch_action_delete),
                    countLabelFormatRes = R.string.pm_batch_action_delete_count,
                    style = PmBatchDirectActionStyle.DANGER,
                ),
            ),
        )

        if (savedInstanceState != null) {
            savedInstanceState.getStringArrayList(STATE_SELECTED_IDS)?.let { selectedIds.addAll(it) }
            pendingInitialScrollId = savedInstanceState.getString(STATE_PENDING_SCROLL_ID)
        } else {
            val initialId = arguments?.getString(ARG_INITIAL_SELECTED_ID)?.takeIf { it.isNotBlank() }
            if (initialId != null) {
                selectedIds.add(initialId)
                pendingInitialScrollId = initialId
            }
        }
        batchController.setSearchTextSilently(savedInstanceState?.getString(STATE_QUERY).orEmpty())

        setupList()
        setupInteractions()
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            val initial = withContext(Dispatchers.IO) {
                playlistCollectionManager.getAllPlaylists()
                    .filter { it.type == CollectedPlaylistType.LOCAL }
            }
            if (!hasFlowSnapshot) updateSource(initial)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                playlistCollectionManager.playlistsFlow.collect { playlists ->
                    hasFlowSnapshot = true
                    updateSource(playlists.filter { it.type == CollectedPlaylistType.LOCAL })
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!hasBatchView) return
        outState.putStringArrayList(STATE_SELECTED_IDS, ArrayList(selectedIds))
        outState.putString(STATE_PENDING_SCROLL_ID, pendingInitialScrollId)
        outState.putString(STATE_QUERY, batchController.currentQuery())
    }

    override fun onDestroyView() {
        filterJob?.cancel()
        super.onDestroyView()
    }

    private fun setupList() {
        adapter = PmBatchPlaylistAdapter { item ->
            if (!selectedIds.remove(item.stableKey)) {
                selectedIds.add(item.stableKey)
            }
            render()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@LocalPlaylistManagementFragment.adapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                    if (layoutManager.findLastVisibleItemPosition() >=
                        this@LocalPlaylistManagementFragment.adapter.itemCount - LOAD_MORE_THRESHOLD
                    ) {
                        appendNextWindow()
                    }
                }
            })
        }
    }

    private fun setupInteractions() {
        batchController.bindSearch(scope = viewLifecycleOwner.lifecycleScope, debounceMs = FILTER_DEBOUNCE_MS) {
            runFilter()
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                selectedIds.addAll(filteredPlaylists.map(CollectedPlaylist::id))
                render()
            },
            onInvert = {
                filteredPlaylists.forEach { playlist ->
                    if (!selectedIds.add(playlist.id)) selectedIds.remove(playlist.id)
                }
                render()
            },
            onThirdAction = {
                val targets = selectedPlaylists()
                if (targets.isEmpty()) return@setBottomActionListeners
                PlaylistDeleteConfirmation.showLocalBatch(
                    requireActivity(),
                    targets,
                    playlistCollectionManager,
                ) { _, _ ->
                    // 不乐观移除行；等待 playlistsFlow 的权威快照更新。
                }
            },
        )
    }

    private fun updateSource(playlists: List<CollectedPlaylist>) {
        hasLoaded = true
        sourcePlaylists = playlists
        selectedIds.retainAll(sourcePlaylists.mapTo(mutableSetOf(), CollectedPlaylist::id))
        runFilter()
    }

    private fun runFilter() {
        filterJob?.cancel()
        val query = batchController.currentQuery().trim()
        val sourceSnapshot = sourcePlaylists
        filterJob = viewLifecycleOwner.lifecycleScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                if (query.isBlank()) {
                    sourceSnapshot
                } else {
                    sourceSnapshot.filter { playlist ->
                        playlist.name.contains(query, ignoreCase = true) ||
                            playlist.intro.contains(query, ignoreCase = true)
                    }
                }
            }
            filteredPlaylists = filtered
            renderedCount = PAGE_SIZE
            render()
        }
    }

    private fun appendNextWindow() {
        if (renderedCount >= filteredPlaylists.size) return
        renderedCount = (renderedCount + PAGE_SIZE).coerceAtMost(filteredPlaylists.size)
        render()
    }

    /** 删除始终从完整来源快照解析，不能只取当前渲染的 40 条。 */
    private fun selectedPlaylists(): List<CollectedPlaylist> =
        sourcePlaylists.filter { it.id in selectedIds }

    private fun render() {
        if (!hasBatchView) return
        val initialIndex = if (hasLoaded) {
            pendingInitialScrollId?.let { id ->
                filteredPlaylists.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            }
        } else {
            null
        }
        if (initialIndex != null) {
            renderedCount = maxOf(renderedCount, initialIndex + 1)
            pendingInitialScrollId = null
        }
        val rendered = filteredPlaylists.take(renderedCount)
        val fallbackCover = MinePlaylistCoverResolver.defaultLocalCoverRes()
        val items = rendered.map { playlist ->
            val countText = getString(R.string.mine_playlist_track_count, playlist.count.coerceAtLeast(0))
            val intro = playlist.intro.trim()
            val localRes = MinePlaylistCoverResolver.localTemplateRes(playlist.cover)
            val localFile = if (localRes == null) MinePlaylistCoverResolver.localFileForCover(playlist.cover) else null
            val remoteUrl = if (localRes == null && localFile == null) {
                SongCoverUrl.getRemoteCover("", playlist.cover, SongCoverUrl.SIZE_MEDIUM)
            } else {
                null
            }
            PmBatchPlaylistItem(
                stableKey = playlist.id,
                title = playlist.name,
                metaText = if (intro.isNotEmpty()) "$countText · $intro" else countText,
                sourceType = null,
                coverLocalRes = localRes,
                coverFile = localFile,
                coverUrl = remoteUrl,
                fallbackCoverRes = fallbackCover,
                selected = playlist.id in selectedIds,
                enabled = true,
            )
        }
        adapter.submitList(items) {
            if (initialIndex != null && hasBatchView) {
                (binding.batchRecyclerView.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(initialIndex, 0)
            }
        }

        val hasQuery = batchController.currentQuery().isNotBlank()
        batchController.renderEmpty(
            visible = hasLoaded && filteredPlaylists.isEmpty(),
            kind = if (hasQuery) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY,
            message = getString(
                if (hasQuery) R.string.third_party_import_empty_search else R.string.local_playlist_management_empty,
            ),
        )
        batchController.renderSelection(
            selectedCount = selectedIds.size,
            totalSelectable = sourcePlaylists.size,
            unitText = getString(R.string.pm_batch_unit_playlist),
            hasVisibleSelectable = filteredPlaylists.isNotEmpty(),
        )
    }

    companion object {
        private const val PAGE_SIZE = 40
        private const val LOAD_MORE_THRESHOLD = 8
        private const val FILTER_DEBOUNCE_MS = 150L
        private const val STATE_SELECTED_IDS = "local_playlist_selected_ids"
        private const val STATE_PENDING_SCROLL_ID = "local_playlist_pending_scroll_id"
        private const val STATE_QUERY = "local_playlist_query"
        private const val ARG_INITIAL_SELECTED_ID = "initial_selected_id"

        const val ROUTE_TAG = "local_playlist_management"

        fun newArguments(initialSelectedId: String? = null): Bundle = Bundle().apply {
            if (!initialSelectedId.isNullOrBlank()) {
                putString(ARG_INITIAL_SELECTED_ID, initialSelectedId)
            }
        }
    }
}
