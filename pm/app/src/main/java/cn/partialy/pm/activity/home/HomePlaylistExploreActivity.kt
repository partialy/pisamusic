package cn.partialy.pm.activity.home

import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.PmStateKind
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityHomePlaylistExploreBinding
import cn.partialy.pm.databinding.ItemPlaylistCategoryAnchorBinding
import cn.partialy.pm.ui.home.PlaylistCategoryExplorePolicy
import cn.partialy.pm.ui.home.PlaylistCategoryTone
import cn.partialy.pm.ui.home.viewModels.HomePlaylistExploreViewModel
import cn.partialy.pm.ui.home.viewModels.PlaylistChildTagUi
import cn.partialy.pm.ui.home.viewModels.PlaylistParentTagUi
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@AndroidEntryPoint
class HomePlaylistExploreActivity : BaseActivity() {

    private lateinit var binding: ActivityHomePlaylistExploreBinding
    private val viewModel: HomePlaylistExploreViewModel by viewModels()

    private var allSections: List<PlaylistParentTagUi> = emptyList()
    private var currentQuery: String = ""
    private var searchOpen: Boolean = false
    private var searchDrawerAnimator: ValueAnimator? = null

    private val anchorBindings = linkedMapOf<Int, ItemPlaylistCategoryAnchorBinding>()
    private val sectionViews = linkedMapOf<Int, View>()
    private var activeAnchorId: Int? = null
    private var lockedAnchorId: Int? = null
    private var lockedScrollTargetY: Int = 0
    private val unlockAnchorRunnable = Runnable { lockedAnchorId = null }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityHomePlaylistExploreBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        setupInsets()
        setupHeaderAndSearch()
        setupScrollSync()
        setupBackBehavior()
        observeViewModel()
        viewModel.loadInitial()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.categoryScrollView.applyAppearanceFromPrefs()
        }
    }

    override fun onDestroy() {
        searchDrawerAnimator?.cancel()
        searchDrawerAnimator = null
        if (::binding.isInitialized) {
            binding.categoryScrollView.removeCallbacks(unlockAnchorRunnable)
        }
        super.onDestroy()
    }

    private fun setupInsets() {
        binding.root.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.categoryScrollView.updatePadding(bottom = insets.bottom + dp(28))
        }
    }

    private fun setupHeaderAndSearch() {
        binding.backButton.setOnClickListener { finish() }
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

    private fun setupBackBehavior() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (searchOpen) {
                    setSearchDrawerOpen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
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
        lifecycleScope.launch {
            viewModel.parentTags.collectLatest { list ->
                allSections = list.filter { it.children.isNotEmpty() }
                updateTotalCountBadge()
                renderAnchors()
                renderSections()
            }
        }
        lifecycleScope.launch {
            viewModel.isLoading.collectLatest { loading ->
                binding.progressBar.isVisible = loading
                renderSections()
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
        binding.anchorContainer.removeAllViews()
        anchorBindings.clear()
        val hasAnchors = allSections.isNotEmpty() && currentQuery.isBlank()
        binding.anchorScrollView.isVisible = hasAnchors
        if (allSections.isEmpty()) {
            activeAnchorId = null
            return
        }

        val currentValid = activeAnchorId?.takeIf { id -> allSections.any { it.id == id } }
        val resolvedActive = currentValid ?: allSections.first().id

        allSections.forEachIndexed { index, parent ->
            val tone = PlaylistCategoryExplorePolicy.resolveTone(parent.name, index)
            val itemBinding = ItemPlaylistCategoryAnchorBinding.inflate(
                layoutInflater,
                binding.anchorContainer,
                false,
            )
            itemBinding.anchorLabelTextView.text = parent.name
            itemBinding.anchorDotView.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, tone.dotColorRes()),
            )
            itemBinding.root.setOnClickListener {
                scrollToSection(parent.id)
            }
            anchorBindings[parent.id] = itemBinding
            binding.anchorContainer.addView(itemBinding.root)
        }

        activeAnchorId = null
        setActiveAnchor(resolvedActive, scrollStrip = false)
    }

    private fun setActiveAnchor(sectionId: Int, scrollStrip: Boolean) {
        if (activeAnchorId == sectionId) return
        activeAnchorId = sectionId

        val activeTextColor = ContextCompat.getColor(this, R.color.playlist_cat_anchor_active_text)
        val inactiveTextColor = ContextCompat.getColor(this, R.color.playlist_cat_anchor_inactive_text)

        anchorBindings.forEach { (id, itemBinding) ->
            val active = id == sectionId
            val padStart = itemBinding.root.paddingStart
            val padTop = itemBinding.root.paddingTop
            val padEnd = itemBinding.root.paddingEnd
            val padBottom = itemBinding.root.paddingBottom
            itemBinding.root.setBackgroundResource(
                if (active) R.drawable.bg_playlist_cat_anchor_active
                else R.drawable.bg_playlist_cat_anchor_inactive,
            )
            itemBinding.root.setPaddingRelative(padStart, padTop, padEnd, padBottom)
            itemBinding.anchorLabelTextView.setTextColor(if (active) activeTextColor else inactiveTextColor)
        }

        if (scrollStrip) {
            val targetView = anchorBindings[sectionId]?.root ?: return
            binding.anchorScrollView.post {
                val targetX = (targetView.left + targetView.width / 2 - binding.anchorScrollView.width / 2)
                    .coerceAtLeast(0)
                binding.anchorScrollView.smoothScrollTo(targetX, 0)
            }
        }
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
            binding.errorView.showFailure(pmPageFailureKind(this, error))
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
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = if (isLast) dp(6) else dp(20)
            }
        }

        // 分组标题行：左 3.5×15dp 语义色竖标 + 16sp Bold 标题（无右侧「n 个标签」计数）
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val barView = View(this).apply {
            setBackgroundResource(tone.barDrawableRes())
            layoutParams = LinearLayout.LayoutParams(dpFloat(3.5f), dp(15))
        }
        val titleView = TextView(this).apply {
            text = parent.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(ContextCompat.getColor(this@HomePlaylistExploreActivity, R.color.playlist_cat_text_primary))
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
        val grid = GridLayout(this).apply {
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
        val textColor = ContextCompat.getColor(this, R.color.playlist_cat_text_primary)
        return TextView(this).apply {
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
                    context = this@HomePlaylistExploreActivity,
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

        val drawer = binding.searchDrawerContainer
        val box = binding.searchBox
        val targetHeight = dp(48)
        searchDrawerAnimator?.cancel()

        val startHeight = if (drawer.isVisible) drawer.layoutParams.height.coerceAtLeast(0) else 0
        val endHeight = if (open) targetHeight else 0
        val slideOffset = -dp(10).toFloat()

        if (open) {
            drawer.isVisible = true
            drawer.alpha = 0f
            box.translationY = slideOffset
        } else {
            hideKeyboard()
            binding.categorySearchInput.clearFocus()
            if (currentQuery.isNotEmpty()) {
                binding.categorySearchInput.setText("")
            }
        }

        val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
        searchDrawerAnimator = ValueAnimator.ofInt(startHeight, endHeight).apply {
            duration = SEARCH_DRAWER_ANIM_MS
            this.interpolator = interpolator
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                drawer.updateLayoutParams { height = h }
                val progress = if (targetHeight > 0) (h.toFloat() / targetHeight).coerceIn(0f, 1f) else 0f
                drawer.alpha = progress
                box.translationY = slideOffset * (1f - progress)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!open) {
                        drawer.isVisible = false
                        drawer.alpha = 0f
                        drawer.updateLayoutParams { height = 0 }
                    } else {
                        drawer.alpha = 1f
                        box.translationY = 0f
                        showKeyboardForSearch()
                    }
                }
            })
            start()
        }
    }

    private fun updateSearchToggleButtonStyle(active: Boolean) {
        val tintColor = ContextCompat.getColor(
            this,
            if (active) R.color.playlist_cat_brand else R.color.playlist_cat_text_primary,
        )
        binding.toggleSearchButton.imageTintList = ColorStateList.valueOf(tintColor)
        if (active) {
            binding.toggleSearchButton.setBackgroundResource(R.drawable.bg_playlist_cat_search_btn_active)
        } else {
            val outValue = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
            binding.toggleSearchButton.setBackgroundResource(outValue.resourceId)
        }
    }

    private fun showKeyboardForSearch() {
        binding.categorySearchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(binding.categorySearchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.categorySearchInput.windowToken, 0)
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

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dpFloat(value: Float): Int = (value * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    companion object {
        private const val GRID_COLUMN_COUNT = 3
        private const val SEARCH_DRAWER_ANIM_MS = 260L
        private const val ANCHOR_LOCK_TIMEOUT_MS = 450L

        fun start(context: Context) {
            val intent = Intent(context, HomePlaylistExploreActivity::class.java)
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }
}
