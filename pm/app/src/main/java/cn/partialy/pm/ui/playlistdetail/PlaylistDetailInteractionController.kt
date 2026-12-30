package cn.partialy.pm.ui.playlistdetail

import android.content.res.Configuration
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import cn.partialy.pm.ui.insets.PmImeActions
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlaylistDetailBinding
import cn.partialy.pm.ui.collapsing.CollapsingHeaderPolicy
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.isTabletSecondaryDrawerMode
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.search.HostSearchOverlayController
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import com.google.android.material.appbar.AppBarLayout

class PlaylistDetailInteractionController private constructor(
    private val activity: FragmentActivity,
    private val binding: ActivityPlaylistDetailBinding,
    private val headerController: PlaylistDetailHeaderController,
    private val contentAdapter: PlaylistDetailContentAdapter,
    private val onPlayAll: () -> Unit,
    private val onToggleCollect: () -> Unit,
    private val onSearchRequested: (() -> Unit)? = null,
    private val onBatchRequested: (() -> Unit)? = null,
    private val searchOverlay: HostSearchOverlayController? = null,
    private val useSharedHostMiniPlayer: Boolean = false,
) {
    private var currentQuery: String = headerController.state.searchQuery
    private var sortPopup: PmAnchoredPopupHandle? = null
    private var isPlayAllBarPinned = false
    private var lastVerticalOffset = 0
    private var searchOverlayVisible = false
    private var foregroundActive = true
    private val canSetSystemBars: Boolean
        get() = foregroundActive && !(useSharedHostMiniPlayer && activity.isTabletSecondaryDrawerMode())

    private var latestSystemTopPx = 0
    private var latestSystemBottomPx = 0
    private var externalBottomInsetPx = 0
    private var steadyExtraImePx = 0
    private var imeBinding: PmImeBindingHandle? = null
    private val miniPlayerLift = if (!useSharedHostMiniPlayer) {
        MiniPlayerImeLiftApplier(binding.homeMiniPlayer.root, binding.homeMiniPlayer.miniPlayerGlassView)
    } else {
        null
    }
    private val baseHeaderHeightPx = activity.resources.getDimensionPixelSize(
        R.dimen.playlist_detail_header_bar_height,
    )
    private val miniBottomBase = activity.resources.getDimensionPixelSize(
        R.dimen.home_mini_player_bottom_margin,
    )
    private val overlapPx = activity.resources.getDimensionPixelSize(
        R.dimen.home_mini_player_overlap,
    )
    private val miniHeightPx = activity.resources.getDimensionPixelSize(
        R.dimen.home_mini_player_height,
    )
    private val insetsController = WindowInsetsControllerCompat(activity.window, binding.root)
    private val isDarkMode =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val triggerPx =
        (200f * activity.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    private val surfaceIconColor = ContextCompat.getColor(activity, R.color.colorOnBgNormal)
    private val expandedIconColor = ContextCompat.getColor(activity, android.R.color.white)
    private val searchActiveIconColor = ContextCompat.getColor(activity, R.color.search_brand)
    private var currentIconColor = expandedIconColor
    private val appBarOffsetListener = AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
        applyChromeState(verticalOffset)
    }

    private val headerGestureDetector = GestureDetector(
        activity,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(event: MotionEvent): Boolean = true

            override fun onDoubleTap(event: MotionEvent): Boolean {
                scrollToTop()
                return true
            }
        },
    )

    init {
        headerController.setActions(
            PlaylistDetailHeaderActions(
                onPlayAll = onPlayAll,
                onToggleCollect = onToggleCollect,
                onSearchQueryChanged = { query ->
                    currentQuery = query
                    headerController.rememberSearchQuery(query)
                    contentAdapter.setSearchQuery(query)
                },
                onSearchCancelled = { closeSearchIfOpen() },
            ),
        )
        headerController.onStateChanged = ::syncHeaderState
        syncHeaderState(headerController.state)

        binding.headerBar.setOnClickListener { }
        binding.headerBarContent.setOnTouchListener { _, event ->
            headerGestureDetector.onTouchEvent(event)
            true
        }
        binding.searchButton.setOnClickListener {
            if (onSearchRequested != null) {
                onSearchRequested.invoke()
            } else if (headerController.state.searchExpanded) {
                closeSearchIfOpen()
            } else {
                openSearch()
            }
        }
        binding.stickyPlayAllBar.stickyPlayAllRow.setOnClickListener { }
        binding.stickyPlayAllBar.btnPlayAllSticky.setOnClickListener { onPlayAll() }
        binding.stickyPlayAllBar.sortPlaylistButton.setOnClickListener { showSortOptionsDialog() }
        if (onBatchRequested != null) {
            binding.stickyPlayAllBar.batchPlaylistButton.isEnabled = true
            binding.stickyPlayAllBar.batchPlaylistButton.setOnClickListener { onBatchRequested.invoke() }
        } else {
            binding.stickyPlayAllBar.batchPlaylistButton.isEnabled = false
            binding.stickyPlayAllBar.batchPlaylistButton.setOnClickListener(null)
        }
        binding.stickyPlayAllBar.root.isVisible = true
        if (useSharedHostMiniPlayer) {
            binding.miniPlayerHost.isVisible = false
        }
        setupInsets()
        applyChromeState(verticalOffset = 0)
        binding.playlistAppBar.addOnOffsetChangedListener(appBarOffsetListener)
    }

    fun setForegroundActive(active: Boolean) {
        foregroundActive = active
        if (active) {
            if (searchOverlayVisible) {
                if (canSetSystemBars) insetsController.isAppearanceLightStatusBars = !isDarkMode
            } else {
                applyChromeState(lastVerticalOffset)
            }
        }
    }

    fun updateExternalBottomContentInset(bottomInsetPx: Int) {
        externalBottomInsetPx = bottomInsetPx.coerceAtLeast(0)
        applyResolvedBottomPadding()
    }

    fun setSearchOverlayVisible(visible: Boolean) {
        searchOverlayVisible = visible
        if (!foregroundActive) return
        if (visible) {
            if (canSetSystemBars) insetsController.isAppearanceLightStatusBars = !isDarkMode
        } else {
            applyChromeState(lastVerticalOffset)
        }
    }

    fun closeSearchIfOpen(): Boolean {
        if (searchOverlay?.close() == true) return true
        if (!headerController.state.searchExpanded) return false
        currentQuery = ""
        contentAdapter.setSearchQuery("")
        headerController.setSearchState(expanded = false, query = "")
        activity.currentFocus?.let { focused ->
            PmImeActions.hide(focused, clearFocus = true)
        }
        return true
    }

    fun dispose() {
        miniPlayerLift?.reset()
        imeBinding?.dispose()
        imeBinding = null
        sortPopup?.dismissImmediate()
        sortPopup = null
        binding.playlistAppBar.removeOnOffsetChangedListener(appBarOffsetListener)
        headerController.onStateChanged = null
        headerController.setActions(PlaylistDetailHeaderActions())
        binding.headerBar.setOnClickListener(null)
        binding.headerBarContent.setOnTouchListener(null)
        binding.searchButton.setOnClickListener(null)
        binding.stickyPlayAllBar.stickyPlayAllRow.setOnClickListener(null)
        binding.stickyPlayAllBar.btnPlayAllSticky.setOnClickListener(null)
        binding.stickyPlayAllBar.sortPlaylistButton.setOnClickListener(null)
    }

    private fun openSearch() {
        scrollToTop()
        headerController.setSearchState(
            expanded = true,
            query = currentQuery,
            requestFocus = true,
        )
    }

    private fun scrollToTop() {
        binding.playlistAppBar.setExpanded(true, true)
        (binding.recyclerView.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(0, 0)
    }

    private fun syncHeaderState(state: PlaylistDetailHeaderState) {
        binding.playlistTitleHeaderTextView.text = state.title
        binding.stickyPlayAllBar.trackCountTextViewSticky.text = state.trackCountText
        binding.searchButton.isVisible = state.searchEnabled || onSearchRequested != null
        applySearchButtonTint()
    }

    private fun setupInsets() {
        // 统一监听根 CoordinatorLayout，避免旧系统（API < 30）下被 CollapsingToolbarLayout 消费截断。
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedHostMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                latestSystemTopPx = insets.top
                latestSystemBottomPx = insets.bottom
                val metrics = CollapsingHeaderPolicy.resolveLayout(
                    baseHeaderHeightPx = baseHeaderHeightPx,
                    statusBarTopPx = insets.top,
                )
                binding.headerBar.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = metrics.overlayHeightPx
                }
                binding.headerBarContent.updatePadding(top = metrics.contentPaddingTopPx)
                binding.playlistCollapsingHeader.minimumHeight = metrics.collapsingMinimumHeightPx

                if (!useSharedHostMiniPlayer) {
                    binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                        bottomMargin = miniBottomBase + overlapPx + insets.bottom
                    }
                }
                applyResolvedBottomPadding()
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedHostMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyResolvedBottomPadding()
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!useSharedHostMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )
    }

    private fun applyResolvedBottomPadding() {
        val fallbackBottom = miniHeightPx + miniBottomBase + latestSystemBottomPx
        val resolvedBottom = if (useSharedHostMiniPlayer) {
            activity.resolveSecondaryListBottomPadding(externalBottomInsetPx, fallbackBottom)
        } else {
            fallbackBottom + steadyExtraImePx
        }
        binding.recyclerView.updatePadding(bottom = resolvedBottom)
        searchOverlay?.applyInsets(
            topPx = latestSystemTopPx,
            bottomPaddingPx = resolvedBottom,
        )
    }

    private fun applyChromeState(verticalOffset: Int) {
        lastVerticalOffset = verticalOffset
        val chrome = CollapsingHeaderPolicy.resolveChrome(
            verticalOffset = verticalOffset,
            triggerPx = triggerPx,
        )
        binding.headerBg.alpha = chrome.progress
        binding.playlistTitleHeaderTextView.isVisible = chrome.showTitle
        updatePlayAllBarBackground(verticalOffset)

        val iconColor = if (chrome.useSurfaceIcons) surfaceIconColor else expandedIconColor
        currentIconColor = iconColor
        binding.backButton.setColorFilter(iconColor)
        applySearchButtonTint()
        binding.shareButton.setColorFilter(iconColor)
        binding.moreButton.setColorFilter(iconColor)
        if (canSetSystemBars && !searchOverlayVisible) {
            insetsController.isAppearanceLightStatusBars = !isDarkMode && chrome.useSurfaceIcons
        }
    }

    private fun applySearchButtonTint() {
        val active = onSearchRequested == null && headerController.state.searchExpanded
        binding.searchButton.isSelected = active
        binding.searchButton.setColorFilter(if (active) searchActiveIconColor else currentIconColor)
    }

    private fun updatePlayAllBarBackground(verticalOffset: Int) {
        val scrollRange = binding.playlistAppBar.totalScrollRange
        val pinned = scrollRange > 0 && verticalOffset <= -scrollRange
        if (isPlayAllBarPinned == pinned) return

        isPlayAllBarPinned = pinned
        val toolbar = binding.stickyPlayAllBar.stickyPlayAllRow
        if (pinned) {
            toolbar.setBackgroundColor(ContextCompat.getColor(activity, R.color.home_page_bg))
        } else {
            toolbar.setBackgroundResource(R.drawable.bg_mine_playlist_sheet)
        }
    }

    private fun showSortOptionsDialog() {
        val currentOrder = contentAdapter.sortOrder
        val options = listOf(
            PmAnchoredSelectOption(
                value = PlaylistSortOrder.DEFAULT,
                label = activity.getString(R.string.playlist_sort_default),
            ),
            PmAnchoredSelectOption(
                value = PlaylistSortOrder.TITLE_ASC,
                label = activity.getString(R.string.playlist_sort_title_asc),
            ),
            PmAnchoredSelectOption(
                value = PlaylistSortOrder.ARTIST_ASC,
                label = activity.getString(R.string.playlist_sort_artist_asc),
            ),
        )
        sortPopup = PmAnchoredSelect.show(
            anchor = binding.stickyPlayAllBar.sortPlaylistButton,
            options = options,
            selectedValue = currentOrder,
            minWidthDp = 124,
            maxWidthDp = 188,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 40,
            onSelected = { newOrder -> contentAdapter.setSortOrder(newOrder) },
        )
    }

    companion object {
        fun attach(
            activity: FragmentActivity,
            binding: ActivityPlaylistDetailBinding,
            headerController: PlaylistDetailHeaderController,
            contentAdapter: PlaylistDetailContentAdapter,
            onPlayAll: () -> Unit,
            onToggleCollect: () -> Unit,
            onSearchRequested: (() -> Unit)? = null,
            onBatchRequested: (() -> Unit)? = null,
            searchOverlay: HostSearchOverlayController? = null,
            useSharedHostMiniPlayer: Boolean = false,
        ): PlaylistDetailInteractionController = PlaylistDetailInteractionController(
            activity = activity,
            binding = binding,
            headerController = headerController,
            contentAdapter = contentAdapter,
            onPlayAll = onPlayAll,
            onToggleCollect = onToggleCollect,
            onSearchRequested = onSearchRequested,
            onBatchRequested = onBatchRequested,
            searchOverlay = searchOverlay,
            useSharedHostMiniPlayer = useSharedHostMiniPlayer,
        )
    }
}
