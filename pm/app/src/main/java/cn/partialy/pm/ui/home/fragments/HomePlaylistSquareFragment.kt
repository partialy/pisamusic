package cn.partialy.pm.ui.home.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.R
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.databinding.FragmentHomePlaylistSquareBinding
import cn.partialy.pm.ui.home.adapters.HomePlaylistGridAdapter
import cn.partialy.pm.ui.home.viewModels.HomePlaylistSquareViewModel
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import dagger.hilt.android.AndroidEntryPoint
import cn.partialy.pm.ui.widget.pmPageFailureKind
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HomePlaylistSquareFragment : Fragment() {

    private var _binding: FragmentHomePlaylistSquareBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomePlaylistSquareViewModel by viewModels()
    private lateinit var adapter: HomePlaylistGridAdapter
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var categoryPopup: PmAnchoredPopupHandle? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomePlaylistSquareBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerView()
        setupRefresh()
        setupSourcePicker()
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        viewModel.ensureInitialLoaded()
    }

    private fun setupRefresh() {
        binding.swipeRefreshLayout.setOnRefreshListener {
            (activity as? MainActivity)?.refreshStartupFromHome()
            viewModel.refresh()
        }
    }

    private fun setupRecyclerView() {
        adapter = HomePlaylistGridAdapter { item ->
            if (item.sourceType == CollectedPlaylistType.WY) {
                WyPlaylistDetailActivity.start(requireActivity(), item.id, item.name, item.coverUrl, item.playCountLabel, item.trackCount, CollectedPlaylistType.WY)
                return@HomePlaylistGridAdapter
            }
            if (item.sourceType != CollectedPlaylistType.KG) {
                MusicServicePlaylistDetailActivity.start(requireActivity(), item.sourceType.name.lowercase(), item.id, item.name, item.coverUrl, "", item.trackCount)
                return@HomePlaylistGridAdapter
            }
            PlaylistDetailActivity.start(
                requireActivity(),
                playlistId = item.id,
                title = item.name,
                coverUrl = item.coverUrl,
                playCountLabel = item.playCountLabel,
            )
        }
        binding.playlistRecyclerView.apply {
            layoutManager = GridLayoutManager(context, 3)
            adapter = this@HomePlaylistSquareFragment.adapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    if (dy <= 0) return
                    val lm = recyclerView.layoutManager as? GridLayoutManager ?: return
                    val total = lm.itemCount
                    val lastVisible = lm.findLastVisibleItemPosition()
                    if (lastVisible >= total - 6) {
                        viewModel.loadMoreIfNeeded()
                    }
                }
            })
        }
    }

    private fun setupSourcePicker() {
        binding.playlistSourceButton.setOnClickListener { anchor ->
            categoryPopup?.dismissImmediate()
            val sources = viewModel.supportedSources()
            if (sources.isEmpty()) return@setOnClickListener
            val options = sources.map { source ->
                PmAnchoredSelectOption(value = source, label = source.name)
            }
            sourcePopup = PmAnchoredSelect.show(
                anchor = anchor,
                options = options,
                selectedValue = viewModel.source.value,
                arrowView = binding.playlistSourceArrow,
                minWidthDp = 104,
                maxWidthDp = 180,
                horizontalAlign = PmAnchoredHorizontalAlign.START,
                topOffsetDp = 40,
                onSelected = viewModel::selectSource,
            )
        }
        binding.playlistCategoryButton.setOnClickListener { anchor ->
            sourcePopup?.dismissImmediate()
            val current = viewModel.source.value
            val rows = viewModel.categories.value
            val options = buildList {
                if (viewModel.recommendedAllowed(current)) {
                    add(
                        PmAnchoredSelectOption(
                            value = "",
                            label = getString(R.string.music_service_playlist_recommended),
                        ),
                    )
                }
                rows.forEach { row ->
                    add(
                        PmAnchoredSelectOption(
                            value = row.id,
                            label = row.name.ifBlank { row.id },
                        ),
                    )
                }
            }
            if (options.isEmpty()) return@setOnClickListener
            categoryPopup = PmAnchoredSelect.show(
                anchor = anchor,
                options = options,
                selectedValue = viewModel.selectedCategory.value.orEmpty(),
                arrowView = binding.playlistCategoryArrow,
                minWidthDp = 124,
                maxWidthDp = 210,
                horizontalAlign = PmAnchoredHorizontalAlign.START,
                topOffsetDp = 40,
                maxHeightDp = 320,
                onSelected = { id -> viewModel.selectCategory(id.ifEmpty { null }) },
            )
        }
        fun updatePicker() {
            val current = viewModel.source.value
            binding.playlistSourceLabel.text = current.name
            binding.playlistCategoryButton.isVisible = viewModel.categoriesAllowed(current)
            binding.playlistCategoryLabel.text = viewModel.categories.value.firstOrNull { it.id == viewModel.selectedCategory.value }?.name
                ?: getString(R.string.music_service_playlist_recommended)
        }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.source.collectLatest { updatePicker() } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.categories.collectLatest { updatePicker() } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.selectedCategory.collectLatest { updatePicker() } }
    }

    private fun observeViewModel() {
        binding.errorView.setActions(onRetry = { viewModel.refresh() })
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.playlists.collectLatest { adapter.submitList(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.playlists, viewModel.isLoading, viewModel.isRefreshing, viewModel.loadError) {
                list, loading, refreshing, error -> Triple(list.isEmpty(), loading || refreshing, error)
            }.collectLatest { (empty, busy, error) ->
                binding.progressBar.isVisible = viewModel.isLoading.value
                binding.emptyTextView.isVisible = empty && !busy && error == null
                if (empty && !busy && error != null) {
                    binding.errorView.showFailure(pmPageFailureKind(requireContext(), error))
                } else {
                    binding.errorView.isVisible = false
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.loadError.collectLatest {
                if (it != null && viewModel.playlists.value.isNotEmpty()) {
                    cn.partialy.pm.ui.message.PmMessage.warning(this@HomePlaylistSquareFragment, R.string.music_service_playlist_discovery_failed)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoadingMore.collectLatest { loading ->
                binding.loadMoreProgressBar.visibility = if (loading) View.VISIBLE else View.GONE
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isRefreshing.collectLatest { refreshing ->
                binding.swipeRefreshLayout.isRefreshing = refreshing
            }
        }
    }

    override fun onDestroyView() {
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        categoryPopup?.dismissImmediate()
        categoryPopup = null
        super.onDestroyView()
        _binding = null
    }
}
