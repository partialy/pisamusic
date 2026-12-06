package cn.partialy.pm.ui.local.cloud

import android.content.res.ColorStateList
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLocalCloudPageBinding
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.ui.playlistdetail.PlaylistSortOrder
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import kotlin.math.roundToInt

internal class LocalCloudPageController(
    private val activity: FragmentActivity,
    private val platform: PersonalCloudPlatform,
    private val binding: ItemLocalCloudPageBinding,
    private val onLoginClick: (PersonalCloudPlatform) -> Unit,
    private val onRefresh: (PersonalCloudPlatform) -> Unit,
    private val onLoadMore: (PersonalCloudPlatform) -> Unit,
    private val onPlayAll: (PersonalCloudPlatform, List<PersonalCloudTrack>) -> Unit,
    private val onPlayTrack: (PersonalCloudPlatform, List<PersonalCloudTrack>, PersonalCloudTrack) -> Unit,
    private val onTrackMore: (View, PersonalCloudTrack) -> Unit,
    private val onSearchToggle: (PersonalCloudPlatform, Boolean) -> Unit,
    private val onSearchQueryChange: (PersonalCloudPlatform, String) -> Unit,
    private val onSortSelected: (PersonalCloudPlatform, PlaylistSortOrder) -> Unit,
    private val onBatchManageClick: (PersonalCloudPlatform, List<PersonalCloudTrack>, String?) -> Unit,
    private val onUploadFromLocalClick: (PersonalCloudPlatform) -> Unit,
    private val onUploadFromFilesClick: (PersonalCloudPlatform) -> Unit,
) {
    private val layoutManager = LinearLayoutManager(activity)
    private val searchMotion = PmSearchExpandController(binding.cloudSearchBarLayout)
    private var popup: PmAnchoredPopupHandle? = null
    private var suppressingSearchCallback = false
    private var currentState: PersonalCloudPlatformUiState = PersonalCloudPlatformUiState(platform)
    private var measuredHeaderHeightPx: Int = 0
    private var measuredToolbarHeightPx: Int = dp(48)

    val adapter: LocalCloudSongAdapter = LocalCloudSongAdapter(
        onUploadClick = { anchor -> showUploadMenu(anchor) },
        onSongClick = { track -> onPlayTrack(platform, currentState.visibleTracks, track) },
        onSongMoreClick = { anchor, track -> onTrackMore(anchor, track) },
        onSongLongClick = { track -> onBatchManageClick(platform, currentState.visibleTracks, track.stableKey) },
        onRetryClick = { onRefresh(platform) },
    )

    val playbackTarget: SongListPlaybackStateTarget get() = adapter

    init {
        setupUnauthAppearance()
        setupAuthViews()
    }

    private fun setupUnauthAppearance() = with(binding) {
        cloudUnauthIllustration.stateKind = if (platform == PersonalCloudPlatform.KG) {
            PmStateKind.CLOUD_KG_UNAUTH
        } else {
            PmStateKind.CLOUD_WY_UNAUTH
        }
        cloudLoginButton.setBackgroundResource(
            if (platform == PersonalCloudPlatform.KG) R.drawable.bg_cloud_login_pill_kg
            else R.drawable.bg_cloud_login_pill_wy,
        )
        AnchoredPressHelper.attach(cloudLoginButton, pressedScale = 0.94f, pressedAlpha = 0.86f)
        cloudLoginButton.setOnClickListener { onLoginClick(platform) }
    }

    private fun setupAuthViews() = with(binding) {
        cloudSwipeRefresh.setColorSchemeResources(R.color.blue_selected)
        cloudSwipeRefresh.setOnChildScrollUpCallback { _, _ ->
            cloudRecyclerView.canScrollVertically(-1)
        }
        cloudSwipeRefresh.setOnRefreshListener { onRefresh(platform) }

        cloudRecyclerView.layoutManager = layoutManager
        cloudRecyclerView.adapter = adapter
        cloudRecyclerView.itemAnimator = null

        cloudStickyGlass.bindBackdropSource(cloudRecyclerView)
        cloudStickyGlass.applyAppearanceFromPrefs()

        cloudRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                syncStickyToolbarPosition()
                if (dy > 0) {
                    val last = layoutManager.findLastVisibleItemPosition()
                    if (SongListPaging.shouldLoadMore(last, adapter.itemCount)) {
                        onLoadMore(platform)
                    }
                }
            }
        })

        cloudStickyToolbarHost.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val newHeight = (bottom - top).coerceAtLeast(dp(48))
            if (newHeight != measuredToolbarHeightPx) {
                measuredToolbarHeightPx = newHeight
                syncGlassHeight()
                submitRows()
            }
        }

        AnchoredPressHelper.attach(cloudPlayAllArea, pressedScale = 0.96f, pressedAlpha = 0.82f) {
            if (cloudPlayAllArea.isEnabled) 1f else 0.45f
        }
        listOf(cloudSearchBtn, cloudSortBtn, cloudBatchBtn).forEach { btn ->
            AnchoredPressHelper.attach(btn, pressedScale = 0.90f, pressedAlpha = 0.78f) {
                if (btn.isEnabled) 1f else 0.42f
            }
        }
        AnchoredPressHelper.attach(cloudSearchCancelText, pressedScale = 0.94f, pressedAlpha = 0.78f)

        cloudPlayAllArea.setOnClickListener {
            if (currentState.visibleTracks.isNotEmpty()) {
                onPlayAll(platform, currentState.visibleTracks)
            }
        }
        cloudSearchBtn.setOnClickListener {
            val nextOpen = !currentState.searchOpen
            onSearchToggle(platform, nextOpen)
            if (nextOpen) {
                cloudSearchInput.requestFocus()
                cloudSearchInput.post {
                    activity.getSystemService<InputMethodManager>()
                        ?.showSoftInput(cloudSearchInput, InputMethodManager.SHOW_IMPLICIT)
                }
            } else {
                hideKeyboard()
            }
        }
        cloudSearchCancelText.setOnClickListener {
            onSearchToggle(platform, false)
            hideKeyboard()
        }
        cloudSearchInput.hint = activity.getString(
            R.string.personal_cloud_search_hint,
            platform.name,
        )
        cloudSearchInput.doAfterTextChanged { editable ->
            if (!suppressingSearchCallback) {
                onSearchQueryChange(platform, editable?.toString().orEmpty())
            }
        }
        cloudSortBtn.setOnClickListener { showSortMenu(it) }
        cloudBatchBtn.setOnClickListener {
            onBatchManageClick(platform, currentState.visibleTracks, null)
        }
    }

    fun render(state: PersonalCloudPlatformUiState, animateSearch: Boolean = false) = with(binding) {
        val searchToggled = currentState.searchOpen != state.searchOpen
        currentState = state

        cloudUnauthContainer.isVisible = !state.loggedIn
        cloudSwipeRefresh.isVisible = state.loggedIn
        if (!state.loggedIn) {
            cloudSwipeRefresh.isRefreshing = false
            popup?.dismissImmediate()
            return@with
        }

        cloudSwipeRefresh.isRefreshing = state.refreshing
        cloudInitialLoading.isVisible = state.initialLoading

        val hasVisibleTracks = state.visibleTracks.isNotEmpty()
        val hasAnyTracks = state.tracks.isNotEmpty()
        cloudPlayAllArea.isEnabled = hasVisibleTracks
        cloudPlayAllArea.alpha = if (hasVisibleTracks) 1f else 0.45f
        cloudSearchBtn.isEnabled = hasAnyTracks
        cloudSortBtn.isEnabled = hasAnyTracks
        cloudBatchBtn.isEnabled = hasAnyTracks
        listOf(cloudSearchBtn, cloudSortBtn, cloudBatchBtn).forEach {
            it.alpha = if (it.isEnabled) 1f else 0.42f
        }

        cloudSearchBtn.isSelected = state.searchOpen
        cloudSortBtn.isSelected = state.sortOrder != PlaylistSortOrder.DEFAULT
        cloudSearchBtn.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                activity,
                if (cloudSearchBtn.isSelected) R.color.blue_selected else R.color.text_secondary,
            ),
        )
        cloudSortBtn.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                activity,
                if (cloudSortBtn.isSelected) R.color.blue_selected else R.color.text_secondary,
            ),
        )

        searchMotion.show(state.searchOpen, animateSearch || searchToggled)
        if (cloudSearchInput.text?.toString() != state.searchQuery) {
            suppressingSearchCallback = true
            cloudSearchInput.setText(state.searchQuery)
            cloudSearchInput.setSelection(state.searchQuery.length)
            suppressingSearchCallback = false
        }

        val showToolbar = !state.initialLoading
        cloudStickyToolbarHost.visibility = if (showToolbar) View.VISIBLE else View.INVISIBLE
        if (!showToolbar) {
            cloudStickyGlass.visibility = View.INVISIBLE
        }

        submitRows()
        cloudRecyclerView.post { syncStickyToolbarPosition() }
    }

    fun applyBottomPadding(bottomPx: Int) {
        binding.cloudRecyclerView.updatePadding(bottom = bottomPx)
    }

    fun applyAppearanceFromPrefs() {
        binding.cloudStickyGlass.applyAppearanceFromPrefs()
        syncGlassHeight()
        syncStickyToolbarPosition()
    }

    fun hideKeyboard() {
        activity.getSystemService<InputMethodManager>()
            ?.hideSoftInputFromWindow(binding.cloudSearchInput.windowToken, 0)
        binding.cloudSearchInput.clearFocus()
    }

    fun dismissPopup() {
        popup?.dismissImmediate()
        popup = null
    }

    fun dispose() {
        dismissPopup()
        searchMotion.dispose()
        binding.cloudRecyclerView.adapter = null
    }

    private fun submitRows() {
        val state = currentState
        if (!state.loggedIn) return
        val rows = buildList {
            add(LocalCloudRow.CapacityHeader(state.capacity, uploadEnabled = !state.initialLoading))
            add(LocalCloudRow.ToolbarSpacer(measuredToolbarHeightPx))
            when {
                state.initialLoading -> Unit
                state.tracks.isEmpty() && !state.errorMessage.isNullOrBlank() -> {
                    add(
                        LocalCloudRow.StateMessage(
                            kind = if (state.isNetworkError) PmStateKind.NETWORK else PmStateKind.ERROR,
                            title = state.errorMessage,
                            hint = activity.getString(R.string.pm_state_error_hint),
                            showRetry = true,
                        ),
                    )
                }
                state.tracks.isEmpty() -> {
                    add(
                        LocalCloudRow.StateMessage(
                            kind = PmStateKind.LIST_EMPTY,
                            title = activity.getString(R.string.personal_cloud_empty_list),
                            hint = activity.getString(R.string.personal_cloud_empty_hint),
                            showRetry = false,
                        ),
                    )
                }
                state.visibleTracks.isEmpty() -> {
                    add(
                        LocalCloudRow.StateMessage(
                            kind = PmStateKind.SEARCH_EMPTY,
                            title = activity.getString(R.string.local_music_no_matches),
                            hint = null,
                            showRetry = false,
                        ),
                    )
                }
                else -> {
                    state.visibleTracks.forEach { add(LocalCloudRow.SongItem(it)) }
                    when {
                        state.loadingMore -> add(
                            LocalCloudRow.Footer(
                                loadingMore = true,
                                text = activity.getString(R.string.personal_cloud_load_more_loading),
                            ),
                        )
                        !state.hasMore && state.searchQuery.isBlank() -> add(
                            LocalCloudRow.Footer(
                                loadingMore = false,
                                text = activity.getString(R.string.personal_cloud_load_more_end),
                            ),
                        )
                    }
                }
            }
        }
        adapter.submitList(rows) {
            syncStickyToolbarPosition()
        }
    }

    private fun syncGlassHeight() {
        val solidH = measuredToolbarHeightPx.coerceAtLeast(dp(48))
        val featherPx = binding.cloudStickyGlass.effectiveFeatherHeightPx.roundToInt()
        binding.cloudStickyGlass.activeSolidHeightPx = solidH.toFloat()
        binding.cloudStickyGlass.updateLayoutParams {
            height = solidH + featherPx
        }
    }

    private fun syncStickyToolbarPosition() = with(binding) {
        if (!currentState.loggedIn || currentState.initialLoading) {
            cloudStickyGlass.visibility = View.INVISIBLE
            return@with
        }
        val spacerHolder = cloudRecyclerView.findViewHolderForAdapterPosition(1)
        val headerHolder = cloudRecyclerView.findViewHolderForAdapterPosition(0)
        if (headerHolder != null && headerHolder.itemView.height > 0) {
            measuredHeaderHeightPx = headerHolder.itemView.height
        }
        val stickyTop = when {
            spacerHolder != null -> spacerHolder.itemView.top.coerceAtLeast(0)
            layoutManager.findFirstVisibleItemPosition() > 1 -> 0
            else -> measuredHeaderHeightPx.takeIf { it > 0 } ?: dp(68)
        }
        cloudStickyToolbarHost.translationY = stickyTop.toFloat()

        val pinned = stickyTop == 0 && (
            layoutManager.findFirstVisibleItemPosition() > 1 ||
                (spacerHolder != null && spacerHolder.itemView.top <= 0)
            )
        if (pinned) {
            val scrollBeyond = if (layoutManager.findFirstVisibleItemPosition() > 1) {
                dp(16).toFloat()
            } else {
                (-(spacerHolder?.itemView?.top ?: 0)).toFloat().coerceAtLeast(0f)
            }
            val progress = (scrollBeyond / dp(10).toFloat()).coerceIn(0f, 1f)
            cloudStickyGlass.visibility = if (progress > 0.01f) View.VISIBLE else View.INVISIBLE
            cloudStickyGlass.glassProgress = progress
            if (progress > 0.01f) cloudStickyGlass.notifyBackdropChanged()
        } else {
            cloudStickyGlass.glassProgress = 0f
            cloudStickyGlass.visibility = View.INVISIBLE
        }
    }

    private fun showUploadMenu(anchor: View) {
        popup = PmAnchoredMenu.show(
            anchor = anchor,
            items = listOf(
                PmAnchoredMenuItem(
                    title = activity.getString(R.string.personal_cloud_upload_from_local),
                    iconRes = R.drawable.ic_list_check_24,
                ) { onUploadFromLocalClick(platform) },
                PmAnchoredMenuItem(
                    title = activity.getString(R.string.personal_cloud_upload_from_files),
                    iconRes = R.drawable.ic_local_music_folder,
                ) { onUploadFromFilesClick(platform) },
            ),
            horizontalAlign = PmAnchoredHorizontalAlign.END,
        )
    }

    private fun showSortMenu(anchor: View) {
        val options = listOf(
            R.string.playlist_sort_default,
            R.string.playlist_sort_title_asc,
            R.string.playlist_sort_artist_asc,
        ).mapIndexed { index, textRes ->
            PmAnchoredSelectOption(PlaylistSortOrder.entries[index], activity.getString(textRes))
        }
        popup = PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = currentState.sortOrder,
            minWidthDp = 124,
            maxWidthDp = 188,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            onSelected = { onSortSelected(platform, it) },
        )
    }

    private fun dp(value: Int): Int = (activity.resources.displayMetrics.density * value + 0.5f).toInt()
}
