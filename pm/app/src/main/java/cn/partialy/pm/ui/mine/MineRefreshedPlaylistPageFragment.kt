package cn.partialy.pm.ui.mine

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.LocalPlaylistManagementActivity
import cn.partialy.pm.activity.PlaylistManagementActivity
import cn.partialy.pm.databinding.FragmentMineRefreshedPlaylistPageBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.toCanonicalPlaylist
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.LocalPlaylistCreateDialog
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 供「我的」焕新版两个独立歌单页消费的父级筛选与吸顶高度契约。
 */
internal interface MineRefreshedPlaylistFilterHost {
    val searchQueryFlow: StateFlow<String>
    val collectedSourceFlow: StateFlow<String>
    val stickyTopPaddingFlow: StateFlow<Int>
    val bottomChromeInsetFlow: StateFlow<Int>
    val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>>
    val isTabletGalleryHost: Boolean
    val isGridViewModeFlow: StateFlow<Boolean>
    fun onChildRecyclerScrolled()
}

@AndroidEntryPoint
class MineRefreshedPlaylistPageFragment : Fragment() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private var _binding: FragmentMineRefreshedPlaylistPageBinding? = null
    private val binding get() = _binding!!

    private val isLocalPage: Boolean
        get() = arguments?.getBoolean(ARG_IS_LOCAL, true) ?: true

    private val longPressGuard = BatchLongPressGuard()
    private var filterJob: Job? = null
    private var lastAppliedTopPadding = -1
    private var scrollListener: RecyclerView.OnScrollListener? = null

    private lateinit var adapter: MineRefreshedPlaylistsAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentMineRefreshedPlaylistPageBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val local = isLocalPage
        val host = parentFragment as? MineRefreshedPlaylistFilterHost
        val tabletHost = host?.isTabletGalleryHost == true
        var isGridMode = tabletHost && host.isGridViewModeFlow.value
        adapter = MineRefreshedPlaylistsAdapter(
            showSourceBadge = !local,
            onMoreClick = { playlist ->
                PlaylistActionBottomSheet.show(
                    activity = requireActivity(),
                    playlist = playlist.toCanonicalPlaylist(),
                    deleteTarget = playlist,
                    manager = playlistCollectionManager,
                )
            },
            onLongClick = if (local) {
                { playlist ->
                    if (longPressGuard.acquire()) {
                        LocalPlaylistManagementActivity.start(
                            requireActivity(),
                            playlist.id,
                        )
                    }
                }
            } else {
                { playlist ->
                    if (longPressGuard.acquire()) {
                        PlaylistManagementActivity.start(
                            requireActivity(),
                            playlist.type.toCanonicalSource(),
                            playlist.id,
                        )
                    }
                }
            },
            onCreateLocalClick = if (local) {
                { LocalPlaylistCreateDialog.show(requireActivity(), playlistCollectionManager) }
            } else {
                null
            },
            initialGridMode = isGridMode,
        )

        scrollListener = object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                host?.onChildRecyclerScrolled()
            }
        }
        val dm = resources.displayMetrics
        val initialSpan = if (tabletHost) {
            if (isGridMode) {
                PmAdaptiveMetrics.computeMineTabletGallerySpanCount(
                    containerWidthPx = (dm.widthPixels - (58f * dm.density).toInt()).coerceAtLeast(1),
                    density = dm.density,
                )
            } else {
                2
            }
        } else {
            PmAdaptiveMetrics.computeMinePlaylistSpanCount(
                containerWidthPx = dm.widthPixels,
                isLandscape = PmAdaptiveMetrics.isLandscape(requireContext()),
                density = dm.density,
            )
        }
        val gridLm = GridLayoutManager(requireContext(), initialSpan)
        binding.playlistsRecyclerView.apply {
            layoutManager = gridLm
            adapter = this@MineRefreshedPlaylistPageFragment.adapter
            itemAnimator = null
            isNestedScrollingEnabled = true
            scrollListener?.let(::addOnScrollListener)
        }

        var safeLeft = 0
        var safeRight = 0
        fun syncGridAndHorizontalPadding() {
            val b = _binding ?: return
            val ctx = context ?: return
            val rv = b.playlistsRecyclerView
            val density = resources.displayMetrics.density
            val rvW = rv.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels

            val extraSide: Int
            val span: Int
            val targetGridMode: Boolean
            if (tabletHost) {
                targetGridMode = isGridMode
                // 对齐平板 layout-w720dp-h500dp-land 的 36dp 视觉边界：
                // 画廊卡片自带 paddingHorizontal=7dp；紧凑列表行自带 marginHorizontal(6dp)+paddingHorizontal(10dp)=16dp
                extraSide = if (targetGridMode) (29f * density).toInt() else (20f * density).toInt()
                val padLeft = safeLeft + extraSide
                val padRight = safeRight + extraSide
                val usableW = (rvW - padLeft - padRight).coerceAtLeast(1)
                span = if (targetGridMode) {
                    PmAdaptiveMetrics.computeMineTabletGallerySpanCount(usableW, density)
                } else {
                    2
                }
                if (rv.paddingLeft != padLeft || rv.paddingRight != padRight) {
                    rv.updatePadding(left = padLeft, right = padRight)
                }
            } else {
                targetGridMode = false
                val usableW = (rvW - safeLeft - safeRight).coerceAtLeast(1)
                span = PmAdaptiveMetrics.computeMinePlaylistSpanCount(
                    containerWidthPx = usableW,
                    isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
                    density = density,
                )
                extraSide = if (span > 1) (6f * density).toInt() else 0
                val padLeft = safeLeft + extraSide
                val padRight = safeRight + extraSide
                if (rv.paddingLeft != padLeft || rv.paddingRight != padRight) {
                    rv.updatePadding(left = padLeft, right = padRight)
                }
            }

            if (gridLm.spanCount != span || adapter.gridMode != targetGridMode) {
                gridLm.spanCount = span
                adapter.gridMode = targetGridMode
                rv.recycledViewPool.clear()
                rv.requestLayout()
            }
        }

        binding.playlistsRecyclerView.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (_binding != null && (r - l != oldR - oldL)) {
                syncGridAndHorizontalPadding()
            }
        }
        syncGridAndHorizontalPadding()

        if (host != null) {
            val fallbackBottomPx = (96f * resources.displayMetrics.density).toInt()
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        host.stickyTopPaddingFlow.collect(::applyTopPadding)
                    }
                    launch {
                        host.bottomChromeInsetFlow.collect { inset ->
                            binding.playlistsRecyclerView.updatePadding(
                                bottom = if (inset > 0) inset else fallbackBottomPx,
                            )
                        }
                    }
                    launch {
                        host.horizontalSafeInsetFlow.collect { (left, right) ->
                            if (safeLeft != left || safeRight != right) {
                                safeLeft = left
                                safeRight = right
                                syncGridAndHorizontalPadding()
                            }
                        }
                    }
                    if (tabletHost) {
                        launch {
                            host.isGridViewModeFlow.collect { grid ->
                                if (isGridMode != grid) {
                                    isGridMode = grid
                                    syncGridAndHorizontalPadding()
                                }
                            }
                        }
                    }
                    launch {
                        combine(
                            playlistCollectionManager.playlistsFlow,
                            host.searchQueryFlow,
                            host.collectedSourceFlow,
                        ) { all, query, source ->
                            Triple(all, query, source)
                        }.collect { (all, query, source) ->
                            scheduleRender(all, query, source)
                        }
                    }
                }
            }
        }
        playlistCollectionManager.preloadIndexFromDiskAsync()
    }

    private fun applyTopPadding(topPaddingPx: Int) {
        val b = _binding ?: return
        val safeTop = topPaddingPx.coerceAtLeast(0)
        if (safeTop == lastAppliedTopPadding) return
        val prevTop = lastAppliedTopPadding
        val wasAtTop = !b.playlistsRecyclerView.canScrollVertically(-1)
        lastAppliedTopPadding = safeTop
        b.playlistsRecyclerView.updatePadding(top = safeTop)
        b.emptyStateView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = safeTop + (40f * resources.displayMetrics.density).toInt()
        }
        if (prevTop >= 0 && wasAtTop) {
            b.playlistsRecyclerView.scrollToPosition(0)
        }
    }

    private fun scheduleRender(
        allPlaylists: List<CollectedPlaylist>,
        query: String,
        selectedSource: String,
    ) {
        filterJob?.cancel()
        val local = isLocalPage
        val trimmedQuery = query.trim()
        filterJob = viewLifecycleOwner.lifecycleScope.launch {
            if (trimmedQuery.isNotEmpty()) delay(100)
            val filtered = withContext(Dispatchers.Default) {
                if (local) {
                    val onlyLocal = allPlaylists.filter { it.type == CollectedPlaylistType.LOCAL }
                    filter(onlyLocal, trimmedQuery)
                } else {
                    val onlyOnline = allPlaylists.filter { it.type != CollectedPlaylistType.LOCAL }
                    MineRefreshedPlaylistRules.filterCollectedPlaylists(
                        source = onlyOnline,
                        selectedSource = selectedSource,
                        query = trimmedQuery,
                    )
                }
            }
            val b = _binding ?: return@launch
            val rows = buildList {
                filtered.forEach { add(MineRefreshedPlaylistRow.Playlist(it)) }
                if (local && trimmedQuery.isEmpty()) {
                    add(MineRefreshedPlaylistRow.CreateLocal)
                }
            }
            adapter.submitAuthoritativeRows(rows)

            val showEmpty = if (local) {
                trimmedQuery.isNotEmpty() && filtered.isEmpty()
            } else {
                filtered.isEmpty()
            }
            b.emptyStateView.isVisible = showEmpty
            if (showEmpty) {
                val isSearchOrFilter = trimmedQuery.isNotEmpty() ||
                    (!local && selectedSource != MineRefreshedPlaylistRules.SOURCE_ALL)
                b.emptyStateView.stateKind = if (isSearchOrFilter) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY
                b.emptyStateView.setText(
                    if (isSearchOrFilter) R.string.third_party_import_empty_search else R.string.mine_playlists_empty,
                )
            }
        }
    }

    fun scrollToTopSmoothly() {
        _binding?.playlistsRecyclerView?.smoothScrollToPosition(0)
    }

    override fun onDestroyView() {
        filterJob?.cancel()
        filterJob = null
        scrollListener?.let { _binding?.playlistsRecyclerView?.removeOnScrollListener(it) }
        scrollListener = null
        _binding?.playlistsRecyclerView?.adapter = null
        lastAppliedTopPadding = -1
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_IS_LOCAL = "is_local"

        fun newInstance(isLocal: Boolean): MineRefreshedPlaylistPageFragment =
            MineRefreshedPlaylistPageFragment().apply {
                arguments = Bundle().apply { putBoolean(ARG_IS_LOCAL, isLocal) }
            }
    }
}
