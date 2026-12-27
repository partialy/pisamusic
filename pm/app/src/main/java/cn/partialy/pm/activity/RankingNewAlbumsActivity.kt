package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityRankingNewAlbumsBinding
import cn.partialy.pm.databinding.ItemRankingAlbumGridCardBinding
import cn.partialy.pm.model.ArtistAlbum
import cn.partialy.pm.model.ArtistAlbumKey
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_ALL
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_EU
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_JA
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_KO
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_ZH
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Period
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.pmPageFailureKind
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * WY 新碟上架「查看全部」二级页（范式二 + 大屏 430dp 抽屉）。
 * 支持本周/本月双批切换、语种筛选、本地搜索专辑名/歌手，点击跳专辑详情。
 */
@AndroidEntryPoint
class RankingNewAlbumsActivity : BaseActivity() {

    private lateinit var binding: ActivityRankingNewAlbumsBinding
    private val viewModel: RankingNewAlbumsViewModel by viewModels()
    private lateinit var adapter: AlbumGridAdapter
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var spacingDecoration: GridSpacingDecoration
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var searchExpandController: PmSearchExpandController? = null

    private var searchOpen: Boolean = false
    private var spanCount: Int = 3

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRankingNewAlbumsBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        setupInsets()
        setupHeaderAndSearch()
        setupFilters()
        setupRecyclerView()
        setupMiniPlayer()
        setupBackBehavior()
        observeViewModel()

        viewModel.ensureLoaded()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.wyNewAlbumsRecyclerView.applyAppearanceFromPrefs()
        }
    }

    override fun onDestroy() {
        searchExpandController?.dispose()
        searchExpandController = null
        super.onDestroy()
    }

    private fun setupInsets() {
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        binding.root.applySystemBarsInsets { insets ->
            binding.wyNewAlbumsStatusBarSpacer.updateLayoutParams { height = insets.top }
            val safeBottom = insets.bottom + miniBottomBase
            binding.wyNewAlbumsRecyclerView.updatePadding(bottom = safeBottom + miniHeightPx + dp(16))
            binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottom + miniOverlapPx
            }
        }
    }

    private fun setupHeaderAndSearch() {
        searchExpandController = PmSearchExpandController(binding.wyNewAlbumsSearchDrawer)
        binding.wyNewAlbumsBackBtn.setOnClickListener { finish() }
        binding.wyNewAlbumsSearchBtn.setOnClickListener { setSearchOpen(!searchOpen) }
        binding.wyNewAlbumsCancelSearchBtn.setOnClickListener { setSearchOpen(false) }
        binding.wyNewAlbumsClearSearchBtn.setOnClickListener {
            binding.wyNewAlbumsSearchInput.setText("")
            showKeyboard()
        }
        binding.wyNewAlbumsSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.wyNewAlbumsSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.wyNewAlbumsClearSearchBtn.isVisible = q.isNotEmpty()
                viewModel.updateQuery(q)
            }
        })
    }

    private fun setSearchOpen(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        searchExpandController?.show(open, animate = true)
        if (open) {
            binding.wyNewAlbumsSearchInput.requestFocus()
            showKeyboard()
        } else {
            binding.wyNewAlbumsSearchInput.setText("")
            viewModel.updateQuery("")
            hideKeyboard()
        }
    }

    private fun setupFilters() {
        binding.wyNewAlbumsPeriodSegment.setStyle(
            PmSegmentStyle.Standard.copy(
                heightDp = 34f,
                labelPaddingDp = 12f,
                textSizeSp = 12.5f,
                equalWidth = true,
            ),
        )
        renderPeriodSegment(viewModel.period.value, 0, 0)
        binding.wyNewAlbumsPeriodSegment.onItemSelected = { item ->
            val target = if (item.id == Period.MONTH.name) Period.MONTH else Period.WEEK
            viewModel.selectPeriod(target)
        }

        renderAreaStrip(viewModel.areaId.value)
        binding.wyNewAlbumsAreaStrip.onItemClick = { item ->
            val targetArea = item.id.toIntOrNull() ?: AREA_ALL
            viewModel.selectArea(targetArea)
        }
    }

    private fun renderPeriodSegment(active: Period, weekCount: Int, monthCount: Int) {
        val items = listOf(
            PmSegmentItem(
                id = Period.WEEK.name,
                label = getString(R.string.ranking_wy_new_albums_week_tab, weekCount),
            ),
            PmSegmentItem(
                id = Period.MONTH.name,
                label = getString(R.string.ranking_wy_new_albums_month_tab, monthCount),
            ),
        )
        binding.wyNewAlbumsPeriodSegment.submitItems(
            value = items,
            selectedId = active.name,
            animate = false,
        )
    }

    private fun renderAreaStrip(activeAreaId: Int) {
        val items = listOf(
            PmCapsuleItem(AREA_ALL.toString(), getString(R.string.ranking_lang_all)),
            PmCapsuleItem(AREA_ZH.toString(), getString(R.string.ranking_lang_zh)),
            PmCapsuleItem(AREA_EU.toString(), getString(R.string.ranking_lang_en)),
            PmCapsuleItem(AREA_JA.toString(), getString(R.string.ranking_lang_ja)),
            PmCapsuleItem(AREA_KO.toString(), getString(R.string.ranking_lang_ko)),
        )
        binding.wyNewAlbumsAreaStrip.submitItems(
            items = items,
            selectedId = activeAreaId.toString(),
            scrollToSelected = false,
            animateScroll = false,
        )
    }

    private fun setupRecyclerView() {
        adapter = AlbumGridAdapter(::openAlbumDetail)
        spanCount = resolveSpanCount(resources.displayMetrics.widthPixels)
        gridLayoutManager = GridLayoutManager(this, spanCount)
        spacingDecoration = GridSpacingDecoration(spanCount, dp(10))

        binding.wyNewAlbumsSwipeRefresh.setOnRefreshListener {
            viewModel.refresh()
        }
        binding.wyNewAlbumsRecyclerView.apply {
            layoutManager = gridLayoutManager
            adapter = this@RankingNewAlbumsActivity.adapter
            addItemDecoration(spacingDecoration)
            applyAppearanceFromPrefs()
            addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                val width = r - l
                if (width > 0 && width != oldR - oldL) {
                    val target = resolveSpanCount(width)
                    if (target != spanCount) {
                        spanCount = target
                        gridLayoutManager.spanCount = target
                        spacingDecoration.spanCount = target
                        invalidateItemDecorations()
                    }
                }
            }
        }
    }

    private fun resolveSpanCount(containerWidthPx: Int): Int {
        val widthDp = containerWidthPx / resources.displayMetrics.density
        return if (widthDp >= PmAdaptiveMetrics.CLOUD_TWO_COLUMN_MIN_WIDTH_DP) 4 else 3
    }

    @OptIn(UnstableApi::class)
    private fun setupMiniPlayer() {
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@RankingNewAlbumsActivity)
        }
    }

    private fun setupBackBehavior() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (searchOpen) {
                    setSearchOpen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun observeViewModel() {
        binding.wyNewAlbumsErrorView.setActions(onRetry = { viewModel.retry() })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.period,
                        viewModel.weekCount,
                        viewModel.monthCount,
                    ) { period, week, month -> Triple(period, week, month) }
                        .collectLatest { (period, week, month) ->
                            renderPeriodSegment(period, week, month)
                        }
                }
                launch {
                    viewModel.areaId.collectLatest { area ->
                        binding.wyNewAlbumsAreaStrip.setSelectedId(
                            area.toString(),
                            scrollToSelected = true,
                            animateScroll = true,
                        )
                    }
                }
                launch {
                    combine(
                        viewModel.filteredAlbums,
                        viewModel.catalog,
                        viewModel.isLoading,
                        viewModel.isRefreshing,
                        viewModel.loadError,
                    ) { filtered, catalog, loading, refreshing, error ->
                        AlbumUiState(filtered, catalog.totalCount, loading, refreshing, error)
                    }.collectLatest { state ->
                        binding.wyNewAlbumsSwipeRefresh.isRefreshing = state.refreshing
                        adapter.submit(state.albums)
                        val catalogEmpty = state.totalCount == 0
                        binding.wyNewAlbumsLoadingView.isVisible = state.loading && catalogEmpty
                        if (state.error != null && catalogEmpty && !state.loading && !state.refreshing) {
                            binding.wyNewAlbumsErrorView.showFailure(pmPageFailureKind(this@RankingNewAlbumsActivity, state.error))
                        } else {
                            binding.wyNewAlbumsErrorView.isVisible = false
                        }
                        val showEmpty = state.albums.isEmpty() && !state.loading && !state.refreshing &&
                            !(state.error != null && catalogEmpty)
                        binding.wyNewAlbumsEmptyView.isVisible = showEmpty
                        if (showEmpty) {
                            binding.wyNewAlbumsEmptyView.text = if (catalogEmpty) {
                                getString(R.string.ranking_wy_new_albums_empty)
                            } else {
                                getString(R.string.ranking_wy_new_albums_filter_empty)
                            }
                        }
                    }
                }
            }
        }
    }

    private data class AlbumUiState(
        val albums: List<RankingNewAlbumItem>,
        val totalCount: Int,
        val loading: Boolean,
        val refreshing: Boolean,
        val error: Throwable?,
    )

    private fun openAlbumDetail(album: RankingNewAlbumItem) {
        val albumId = album.id.trim().takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) && it != "0" } ?: return
        ArtistAlbumDetailActivity.start(
            this,
            ArtistAlbum(
                key = ArtistAlbumKey(SongType.WY, albumId),
                title = album.name,
                coverUrl = album.coverUrl.ifBlank { null },
            ),
        )
    }

    private fun showKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        binding.wyNewAlbumsSearchInput.post {
            imm.showSoftInput(binding.wyNewAlbumsSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(binding.wyNewAlbumsSearchInput.windowToken, 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private class AlbumGridAdapter(
        private val onClick: (RankingNewAlbumItem) -> Unit,
    ) : RecyclerView.Adapter<AlbumGridAdapter.VH>() {

        private var items: List<RankingNewAlbumItem> = emptyList()
        private val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }

        fun submit(next: List<RankingNewAlbumItem>) {
            items = next
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemRankingAlbumGridCardBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position])
        }

        inner class VH(
            private val binding: ItemRankingAlbumGridCardBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(album: RankingNewAlbumItem) = with(binding) {
                albumGridName.text = album.name
                albumGridArtist.text = album.artist
                albumGridArtist.isVisible = album.artist.isNotBlank()
                val dateText = if (album.publishTime > 0L) dateFormatter.format(Date(album.publishTime)) else ""
                albumGridDate.text = dateText
                albumGridDate.isVisible = dateText.isNotBlank()
                albumGridCover.load(album.coverUrl) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                root.setOnClickListener { onClick(album) }
            }
        }
    }

    private class GridSpacingDecoration(
        var spanCount: Int,
        private val spacingPx: Int,
    ) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            val cols = spanCount.coerceAtLeast(1)
            val col = pos % cols
            outRect.left = col * spacingPx / cols
            outRect.right = spacingPx - (col + 1) * spacingPx / cols
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RankingNewAlbumsActivity::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
