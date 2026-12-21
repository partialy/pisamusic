package cn.partialy.pm.ui.home.fragments

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.R
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.databinding.FragmentHomePlaylistSquareBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.adapters.HomePlaylistGridAdapter
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedAppearanceObserver
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedTabHost
import cn.partialy.pm.ui.home.viewModels.HomePlaylistSquareViewModel
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import dagger.hilt.android.AndroidEntryPoint
import cn.partialy.pm.ui.widget.pmPageFailureKind
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HomePlaylistSquareFragment : Fragment(), HomeRefreshedAppearanceObserver {

    private var _binding: FragmentHomePlaylistSquareBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomePlaylistSquareViewModel by viewModels()
    private lateinit var adapter: HomePlaylistGridAdapter
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var categoryPopup: PmAnchoredPopupHandle? = null
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0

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
        setupRefreshedHostIfNeeded()
        setupRecyclerView()
        setupRefresh()
        setupSourcePicker()
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        binding.playlistRecyclerView.applyAppearanceFromPrefs()
        renderRefreshedSourcePills()
        viewModel.ensureInitialLoaded()
    }

    override fun onHostAppearanceSettingsChanged() {
        if (_binding == null) return
        binding.playlistRecyclerView.applyAppearanceFromPrefs()
    }

    private fun setupRefreshedHostIfNeeded() {
        val host = parentFragment as? HomeRefreshedTabHost
        if (host == null) {
            binding.playlistSourceBar.isVisible = true
            binding.refreshedFilterBar.isVisible = false
            binding.playlistRecyclerView.isVerticalFadingEdgeEnabled = false
            return
        }
        binding.playlistSourceBar.isVisible = false
        binding.refreshedFilterBar.isVisible = true
        val density = resources.displayMetrics.density
        val baseTopPx = (6f * density).roundToInt()
        val fallbackBottomPadPx = (128f * density).roundToInt()
        binding.root.setBackgroundColor(Color.TRANSPARENT)
        binding.playlistRecyclerView.updatePadding(bottom = fallbackBottomPadPx)
        binding.playlistRecyclerView.applyAppearanceFromPrefs()
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyRefreshedHorizontalPadding()
            }
        }
        applyRefreshedHorizontalPadding()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { inset ->
                        binding.refreshedFilterBar.updatePadding(top = inset + baseTopPx)
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { inset ->
                        binding.playlistRecyclerView.updatePadding(
                            bottom = if (inset > 0) inset else fallbackBottomPadPx,
                        )
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        applyRefreshedHorizontalPadding()
                    }
                }
            }
        }
    }

    private fun applyRefreshedHorizontalPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
        if (parentFragment !is HomeRefreshedTabHost) return
        val dm = resources.displayMetrics
        val density = dm.density
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
            density = density,
        )
        val dpInt = { v: Int -> (v * density).roundToInt() }
        val baseListHPx = resources.getDimensionPixelSize(R.dimen.pm_page_content_start)
        val (safeLeft, safeRight) = horizontalSafeInsets
        val filterPad = if (useTabletWidePad) dpInt(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP) else dpInt(16)
        b.refreshedFilterBar.updatePadding(
            left = filterPad + safeLeft,
            right = filterPad + safeRight,
        )
        // 卡片自带 paddingEnd=8dp，平板横屏右侧收紧为 28dp 即可与顶部 36dp 视觉对齐。
        val listLeft = (if (useTabletWidePad) dpInt(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP) else baseListHPx) + safeLeft
        val listRight = (if (useTabletWidePad) dpInt(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP - 8) else baseListHPx) + safeRight
        if (b.playlistRecyclerView.paddingLeft != listLeft ||
            b.playlistRecyclerView.paddingRight != listRight
        ) {
            b.playlistRecyclerView.updatePadding(
                left = listLeft,
                right = listRight,
            )
            b.playlistRecyclerView.recycledViewPool.clear()
            if (::adapter.isInitialized && adapter.itemCount > 0) {
                adapter.notifyDataSetChanged()
            }
        }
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
                WyPlaylistDetailActivity.start(requireActivity(), item.id, item.name, item.coverUrl, item.playCountLabel, item.trackCount, CollectedPlaylistType.WY, publicOnly = true)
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
                publicOnly = true,
            )
        }
        binding.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(context, 3)
            layoutManager = gridLm
            adapter = this@HomePlaylistSquareFragment.adapter
            cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
                recyclerView = this,
                layoutManager = gridLm,
                portraitSpan = 3,
                minCardWidthDp = 152,
            )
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
            showCategoryPicker(anchor, binding.playlistCategoryArrow, PmAnchoredHorizontalAlign.START)
        }
        binding.refreshedCategoryButton.setOnClickListener { anchor ->
            showCategoryPicker(anchor, binding.refreshedCategoryArrow, PmAnchoredHorizontalAlign.END)
        }

        binding.refreshedSourceStrip.onItemClick = { item ->
            viewModel.supportedSources().firstOrNull { it.name == item.id }?.let(viewModel::selectSource)
        }
        renderRefreshedSourcePills()

        fun updatePicker() {
            val current = viewModel.source.value
            val categoriesVisible = viewModel.categoriesAllowed(current)
            val categoryLabel = viewModel.categories.value
                .firstOrNull { it.id == viewModel.selectedCategory.value }?.name
                ?: getString(R.string.music_service_playlist_recommended)

            binding.playlistSourceLabel.text = current.name
            binding.playlistCategoryButton.isVisible = categoriesVisible
            binding.playlistCategoryLabel.text = categoryLabel

            renderRefreshedSourcePills()
            binding.refreshedCategoryButton.isVisible = categoriesVisible
            binding.refreshedCategoryLabel.text = categoryLabel
        }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.source.collectLatest { updatePicker() } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.categories.collectLatest { updatePicker() } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.selectedCategory.collectLatest { updatePicker() } }
    }

    private fun showCategoryPicker(
        anchor: View,
        arrowView: ImageView,
        align: PmAnchoredHorizontalAlign,
    ) {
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
        if (options.isEmpty()) return
        categoryPopup = PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = viewModel.selectedCategory.value.orEmpty(),
            arrowView = arrowView,
            minWidthDp = 124,
            maxWidthDp = 210,
            horizontalAlign = align,
            topOffsetDp = 40,
            maxHeightDp = 320,
            onSelected = { id -> viewModel.selectCategory(id.ifEmpty { null }) },
        )
    }

    private fun renderRefreshedSourcePills() {
        val b = _binding ?: return
        val ctx = requireContext()
        val sources = viewModel.supportedSources()
        val activeSource = viewModel.source.value
        val items = sources.map { source ->
            PmCapsuleItem(
                id = source.name,
                label = source.name,
                dotColor = SongSourceTagBinder.dotColor(ctx, source),
            )
        }
        b.refreshedSourceStrip.submitItems(
            items = items,
            selectedId = activeSource.name,
            scrollToSelected = true,
            animateScroll = true,
        )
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
        horizontalSafeInsets = 0 to 0
        super.onDestroyView()
        _binding = null
    }
}
