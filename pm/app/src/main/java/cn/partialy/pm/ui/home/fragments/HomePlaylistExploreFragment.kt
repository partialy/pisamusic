package cn.partialy.pm.ui.home.fragments

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.home.HomePlaylistListActivity
import cn.partialy.pm.databinding.ActivityHomePlaylistExploreBinding
import cn.partialy.pm.ui.home.PlaylistCategoryExplorePolicy
import cn.partialy.pm.ui.home.PlaylistCategoryTone
import cn.partialy.pm.ui.home.viewModels.HomePlaylistExploreViewModel
import cn.partialy.pm.ui.home.viewModels.PlaylistChildTagUi
import cn.partialy.pm.ui.home.viewModels.PlaylistParentTagUi
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HomePlaylistExploreFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: ActivityHomePlaylistExploreBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val viewModel: HomePlaylistExploreViewModel by viewModels()

    private var allSections: List<PlaylistParentTagUi> = emptyList()
    private var currentQuery: String = ""
    private var searchOpen: Boolean = false
    private var searchExpandController: PmSearchExpandController? = null

    private val sectionViews = linkedMapOf<Int, View>()
    private var activeAnchorId: Int? = null
    private var lockedAnchorId: Int? = null
    private var lockedScrollTargetY: Int = 0
    private val unlockAnchorRunnable = Runnable { lockedAnchorId = null }
    private val showSearchKeyboard = Runnable {
        if (searchOpen && _binding != null) showKeyboardForSearch()
    }

    private var imeBinding: PmImeBindingHandle? = null
    private var sharedBottomInsetPx = 0
    private var systemBottomInsetPx = 0
    private var isSecondaryForeground = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityHomePlaylistExploreBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.anchorScrollView.onItemClick = { item ->
            item.id.toIntOrNull()?.let(::scrollToSection)
        }
        setupInsets()
        setupHeaderAndSearch()
        setupScrollSync()
        if (savedInstanceState?.getBoolean(STATE_SEARCH_OPEN) == true) {
            searchOpen = true
            updateSearchToggleButtonStyle(active = true)
            searchExpandController?.show(true, animate = false)
            binding.categorySearchInput.setText(savedInstanceState.getString(STATE_SEARCH_QUERY).orEmpty())
        }
        observeViewModel()
        viewModel.loadInitial()
        observeSharedBottomInset()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.categoryScrollView.applyAppearanceFromPrefs()
            if (isSecondaryForeground) applySystemBarAppearance()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SEARCH_OPEN, searchOpen)
        outState.putString(STATE_SEARCH_QUERY, currentQuery)
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        searchExpandController?.dispose()
        searchExpandController = null
        imeBinding?.dispose()
        imeBinding = null
        binding.categorySearchInput.removeCallbacks(showSearchKeyboard)
        binding.categoryScrollView.removeCallbacks(unlockAnchorRunnable)
        binding.categoryScrollView.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
        binding.categoryScrollView.setOnTouchListener(null)
        binding.anchorScrollView.onItemClick = null
        sectionViews.clear()
        allSections = emptyList()
        currentQuery = ""
        searchOpen = false
        activeAnchorId = null
        lockedAnchorId = null
        _binding = null
        super.onDestroyView()
    }

    private fun setupInsets() {
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.NONE,
            onSystemBarsChanged = { insets ->
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                systemBottomInsetPx = insets.bottom
                applyBottomInset()
            },
        )
    }

    private fun applyBottomInset() {
        binding.categoryScrollView.updatePadding(bottom = maxOf(systemBottomInsetPx + dp(28), sharedBottomInsetPx))
    }

    private fun setupHeaderAndSearch() {
        searchExpandController = PmSearchExpandController(binding.searchDrawerContainer)
        updateSearchToggleButtonStyle(active = false)
        binding.backButton.setOnClickListener { if (!onSecondaryBackPressed()) closePage() }
        binding.toggleSearchButton.setOnClickListener {
            setSearchDrawerOpen(!searchOpen)
        }
        binding.collapseSearchButton.setOnClickListener {
            setSearchDrawerOpen(false)
        }
        binding.clearSearchButton.setOnClickListener {
            binding.categorySearchInput.setText("")
            showKeyboardForSearch()
        }
        binding.categorySearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.categorySearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                binding.clearSearchButton.isVisible = query.isNotEmpty()
                if (query != currentQuery) {
                    currentQuery = query
                    renderSections()
                }
            }
        })
    }

    override fun onSecondaryBackPressed(): Boolean {
        if (_binding == null || !searchOpen) return false
        setSearchDrawerOpen(false)
        return true
    }

    private fun setupScrollSync() {
        binding.categoryScrollView.applyAppearanceFromPrefs()
        binding.categoryScrollView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                lockedAnchorId = null
                binding.categoryScrollView.removeCallbacks(unlockAnchorRunnable)
            }
            false
        }
        binding.categoryScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { scrollView, _, scrollY, _, _ ->
                if (currentQuery.isNotBlank() || sectionViews.isEmpty()) return@OnScrollChangeListener
                val locked = lockedAnchorId
                if (locked != null) {
                    if (abs(scrollY - lockedScrollTargetY) <= dp(4)) {
                        lockedAnchorId = null
                        binding.categoryScrollView.removeCallbacks(unlockAnchorRunnable)
                    }
                    return@OnScrollChangeListener
                }

                val contentChild = scrollView.getChildAt(0)
                val maxScroll = if (contentChild != null) {
                    (contentChild.height + scrollView.paddingTop + scrollView.paddingBottom - scrollView.height)
                        .coerceAtLeast(0)
                } else {
                    0
                }
                val reachedBottom = maxScroll > 0 && scrollY >= maxScroll - dp(2)
                val tops = sectionViews.entries.map { (id, sectionView) -> id to sectionView.top }
                val resolved = PlaylistCategoryExplorePolicy.resolveActiveSectionId(
                    sectionTops = tops,
                    scrollY = scrollY,
                    reachedBottom = reachedBottom,
                    triggerOffsetPx = dp(24),
                )
                if (resolved != null && resolved != activeAnchorId) {
                    setActiveAnchor(resolved, scrollStrip = true)
                }
            },
        )
    }

    private fun observeViewModel() {
        binding.errorView.setActions(onRetry = viewModel::loadInitial)
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.parentTags.collectLatest { list ->
                allSections = list.filter { it.children.isNotEmpty() }
                val ready = allSections.isNotEmpty() || (!viewModel.isLoading.value && viewModel.loadError != null)
                enterTransitionDeferrer.runOrDeferLatest(
                    key = "sections",
                    fragment = this@HomePlaylistExploreFragment,
                    host = secondaryHost,
                    markReady = ready,
                ) {
                    if (_binding == null) return@runOrDeferLatest
                    updateTotalCountBadge()
                    renderAnchors()
                    renderSections()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoading.collectLatest { loading ->
                val ready = !loading && (allSections.isNotEmpty() || viewModel.loadError != null)
                enterTransitionDeferrer.runOrDeferLatest(
                    key = "loading",
                    fragment = this@HomePlaylistExploreFragment,
                    host = secondaryHost,
                    markReady = ready,
                ) {
                    if (_binding == null) return@runOrDeferLatest
                    binding.progressBar.isVisible = loading
                    renderSections()
                }
            }
        }
    }

    private fun updateTotalCountBadge() {
        val total = PlaylistCategoryExplorePolicy.totalCategoryCount(allSections)
        binding.totalCountBadge.isVisible = total > 0
        if (total > 0) {
            binding.totalCountBadge.text = getString(R.string.playlist_categories_count_badge, total)
        }
    }

    private fun renderAnchors() {
        val hasAnchors = allSections.isNotEmpty() && currentQuery.isBlank()
        binding.anchorScrollView.isVisible = hasAnchors
        if (allSections.isEmpty()) {
            activeAnchorId = null
            binding.anchorScrollView.submitItems(emptyList(), selectedId = null)
            return
        }

        val currentValid = activeAnchorId?.takeIf { id -> allSections.any { it.id == id } }
        val resolvedActive = currentValid ?: allSections.first().id

        val items = allSections.mapIndexed { index, parent ->
            val tone = PlaylistCategoryExplorePolicy.resolveTone(parent.name, index)
            PmCapsuleItem(
                id = parent.id.toString(),
                label = parent.name,
                dotColor = ContextCompat.getColor(requireContext(), tone.dotColorRes()),
            )
        }
        activeAnchorId = resolvedActive
        binding.anchorScrollView.submitItems(
            items = items,
            selectedId = resolvedActive.toString(),
            scrollToSelected = false,
        )
    }

    private fun setActiveAnchor(sectionId: Int, scrollStrip: Boolean) {
        if (activeAnchorId == sectionId) return
        activeAnchorId = sectionId
        binding.anchorScrollView.setSelectedId(
            id = sectionId.toString(),
            scrollToSelected = scrollStrip,
            animateScroll = true,
        )
    }

    private fun scrollToSection(sectionId: Int) {
        val targetView = sectionViews[sectionId] ?: return
        setActiveAnchor(sectionId, scrollStrip = true)
        val targetY = (targetView.top - dp(6)).coerceAtLeast(0)
        lockedAnchorId = sectionId
        lockedScrollTargetY = targetY
        binding.categoryScrollView.removeCallbacks(unlockAnchorRunnable)
        binding.categoryScrollView.smoothScrollTo(0, targetY)
        binding.categoryScrollView.postDelayed(unlockAnchorRunnable, ANCHOR_LOCK_TIMEOUT_MS)
    }

    private fun renderSections() {
        val isFiltering = currentQuery.isNotBlank()
        binding.anchorScrollView.isVisible = allSections.isNotEmpty() && !isFiltering

        val filtered = PlaylistCategoryExplorePolicy.filterSections(allSections, currentQuery)
        binding.categorySectionContainer.removeAllViews()
        sectionViews.clear()

        val error = viewModel.loadError.takeIf { allSections.isEmpty() && !viewModel.isLoading.value }
        if (error != null) {
            binding.errorView.showFailure(pmPageFailureKind(requireContext(), error))
        } else {
            binding.errorView.isVisible = false
        }
        if (filtered.isEmpty()) {
            val loading = viewModel.isLoading.value
            binding.emptyStateTextView.isVisible = !loading && error == null
            if (!loading && error == null) {
                binding.emptyStateTextView.stateKind = if (isFiltering) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
                binding.emptyStateTextView.text = if (isFiltering) {
                    getString(R.string.playlist_categories_search_empty, currentQuery.trim())
                } else {
                    getString(R.string.playlist_categories_empty)
                }
            }
            return
        }
        binding.emptyStateTextView.isVisible = false

        val indexById = allSections.mapIndexed { idx, item -> item.id to idx }.toMap()
        filtered.forEachIndexed { displayIdx, parent ->
            val originalIndex = indexById[parent.id] ?: displayIdx
            val tone = PlaylistCategoryExplorePolicy.resolveTone(parent.name, originalIndex)
            val sectionView = buildSectionView(parent, tone, isLast = displayIdx == filtered.lastIndex)
            sectionViews[parent.id] = sectionView
            binding.categorySectionContainer.addView(sectionView)
        }

        if (!isFiltering && filtered.isNotEmpty()) {
            val active = activeAnchorId?.takeIf { id -> filtered.any { it.id == id } } ?: filtered.first().id
            setActiveAnchor(active, scrollStrip = false)
        }
    }

    private fun buildSectionView(
        parent: PlaylistParentTagUi,
        tone: PlaylistCategoryTone,
        isLast: Boolean,
    ): LinearLayout {
        val section = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = if (isLast) dp(6) else dp(20)
            }
        }

        // 分组标题行：左 3.5×15dp 语义色竖标 + 16sp Bold 标题（无右侧「n 个标签」计数）
        val headerRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val barView = View(requireContext()).apply {
            setBackgroundResource(tone.barDrawableRes())
            layoutParams = LinearLayout.LayoutParams(dpFloat(3.5f), dp(15))
        }
        val titleView = TextView(requireContext()).apply {
            text = parent.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.playlist_cat_text_primary))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(8)
            }
        }
        headerRow.addView(barView)
        headerRow.addView(titleView)
        section.addView(headerRow)

        // 3 列 999dp 全圆角左→右柔和渐变胶囊网格（无外层卡片嵌套、无「热」角标）
        val grid = GridLayout(requireContext()).apply {
            columnCount = GRID_COLUMN_COUNT
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val gapPx = dp(9)
        val totalItems = parent.children.size
        parent.children.forEachIndexed { idx, child ->
            val col = idx % GRID_COLUMN_COUNT
            val row = idx / GRID_COLUMN_COUNT
            val isLastRow = row == (totalItems - 1) / GRID_COLUMN_COUNT
            grid.addView(
                buildCategoryPillView(
                    item = child,
                    tone = tone,
                    col = col,
                    gapPx = gapPx,
                    isLastRow = isLastRow,
                ),
            )
        }
        section.addView(grid)
        return section
    }

    private fun buildCategoryPillView(
        item: PlaylistChildTagUi,
        tone: PlaylistCategoryTone,
        col: Int,
        gapPx: Int,
        isLastRow: Boolean,
    ): TextView {
        val textColor = ContextCompat.getColor(requireContext(), R.color.playlist_cat_text_primary)
        return TextView(requireContext()).apply {
            text = item.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(textColor)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), 0, dp(10), 0)
            setBackgroundResource(tone.pillDrawableRes())
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HomePlaylistListActivity.start(
                    context = requireActivity(),
                    categoryId = item.id,
                    categoryName = item.name,
                )
            }
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = dp(44)
                rowSpec = GridLayout.spec(GridLayout.UNDEFINED)
                columnSpec = GridLayout.spec(col, 1, 1f)
                marginEnd = if (col == GRID_COLUMN_COUNT - 1) 0 else gapPx
                bottomMargin = if (isLastRow) 0 else gapPx
            }
        }
    }

    private fun setSearchDrawerOpen(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        updateSearchToggleButtonStyle(open)
        if (!open) {
            hideKeyboard()
            binding.categorySearchInput.clearFocus()
            if (currentQuery.isNotEmpty()) {
                binding.categorySearchInput.setText("")
            }
        }
        searchExpandController?.show(open, animate = true)
        if (open) {
            binding.categorySearchInput.removeCallbacks(showSearchKeyboard)
            binding.categorySearchInput.postDelayed(showSearchKeyboard, 140L)
        }
    }

    private fun updateSearchToggleButtonStyle(active: Boolean) {
        val tintColor = ContextCompat.getColor(
            requireContext(),
            if (active) R.color.search_brand else R.color.search_text_secondary,
        )
        binding.toggleSearchButton.isSelected = active
        binding.toggleSearchButton.imageTintList = ColorStateList.valueOf(tintColor)
    }

    private fun showKeyboardForSearch() {
        PmImeActions.show(binding.categorySearchInput, requestFocus = true)
    }

    private fun hideKeyboard() {
        binding.categorySearchInput.removeCallbacks(showSearchKeyboard)
        PmImeActions.hide(binding.categorySearchInput)
    }

    @DrawableRes
    private fun PlaylistCategoryTone.pillDrawableRes(): Int = when (this) {
        PlaylistCategoryTone.SKY -> R.drawable.bg_playlist_cat_pill_sky
        PlaylistCategoryTone.VIOLET -> R.drawable.bg_playlist_cat_pill_violet
        PlaylistCategoryTone.EMERALD -> R.drawable.bg_playlist_cat_pill_emerald
        PlaylistCategoryTone.ROSE -> R.drawable.bg_playlist_cat_pill_rose
        PlaylistCategoryTone.AMBER -> R.drawable.bg_playlist_cat_pill_amber
    }

    @DrawableRes
    private fun PlaylistCategoryTone.barDrawableRes(): Int = when (this) {
        PlaylistCategoryTone.SKY -> R.drawable.bg_search_section_bar_sky
        PlaylistCategoryTone.VIOLET -> R.drawable.bg_search_section_bar_violet
        PlaylistCategoryTone.EMERALD -> R.drawable.bg_playlist_cat_bar_emerald
        PlaylistCategoryTone.ROSE -> R.drawable.bg_search_section_bar_rose
        PlaylistCategoryTone.AMBER -> R.drawable.bg_playlist_cat_bar_amber
    }

    @ColorRes
    private fun PlaylistCategoryTone.dotColorRes(): Int = when (this) {
        PlaylistCategoryTone.SKY -> R.color.playlist_cat_dot_sky
        PlaylistCategoryTone.VIOLET -> R.color.playlist_cat_dot_violet
        PlaylistCategoryTone.EMERALD -> R.color.playlist_cat_dot_emerald
        PlaylistCategoryTone.ROSE -> R.color.playlist_cat_dot_rose
        PlaylistCategoryTone.AMBER -> R.color.playlist_cat_dot_amber
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dpFloat(value: Float): Int = (value * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (_binding == null) return
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            val input = binding.categorySearchInput
            input.removeCallbacks(showSearchKeyboard)
            if (input.hasFocus()) PmImeActions.hide(input, clearFocus = true)
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val view = _binding?.root ?: return
        val host = activity as? BaseActivity ?: return
        if (host.isEmbeddedPlayerOpen()) return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(host.window, view).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun observeSharedBottomInset() {
        val host = secondaryHost ?: return
        sharedBottomInsetPx = host.secondaryBottomContentInsetFlow.value
        applyBottomInset()
        viewLifecycleOwner.lifecycleScope.launch {
            host.secondaryBottomContentInsetFlow.collect { inset ->
                sharedBottomInsetPx = inset
                applyBottomInset()
            }
        }
    }

    companion object {
        private const val GRID_COLUMN_COUNT = 3
        private const val ANCHOR_LOCK_TIMEOUT_MS = 450L

        const val ROUTE_TAG = "home_playlist_explore"
        private const val STATE_SEARCH_OPEN = "category_search_open"
        private const val STATE_SEARCH_QUERY = "category_search_query"
    }
}
