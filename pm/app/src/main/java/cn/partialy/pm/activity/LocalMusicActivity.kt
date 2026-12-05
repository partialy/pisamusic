package cn.partialy.pm.activity

import cn.partialy.pm.ui.widget.PmStateKind
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.getSystemService
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.adapters.LocalGroupRow
import cn.partialy.pm.ui.local.adapters.LocalMusicAdapter
import cn.partialy.pm.ui.local.adapters.LocalMusicGroupAdapter
import cn.partialy.pm.ui.local.adapters.LocalSongRow
import cn.partialy.pm.ui.local.viewModels.LocalMusicGroup
import cn.partialy.pm.ui.local.viewModels.LocalMusicTab
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.playlistdetail.PlaylistSortOrder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.LocalMusicTreeAccess
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class LocalMusicActivity : BaseActivity() {
    @Inject lateinit var songStore: LocalSongStore
    @Inject lateinit var playlists: PlaylistCollectionManager

    private lateinit var binding: ActivityLocalMusicBinding
    private val model: LocalMusicViewModel by viewModels()
    private lateinit var covers: LocalCoverLoader
    private lateinit var songs: LocalMusicAdapter
    private lateinit var groups: LocalMusicGroupAdapter
    private lateinit var listLayout: LinearLayoutManager
    private var navigationBarBottom = 0
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var groupCoverJob: Job? = null
    private var renderingSearch = false
    private var checkingPlayback: Job? = null
    private var displayedCount = 0
    private val refreshing = mutableSetOf<String>()
    private val listPositions = mutableMapOf<String, Parcelable>()
    private var pendingPositionPage: String? = null
    private var horizontalStart: Pair<Float, Float>? = null
    private val batchGuard = BatchLongPressGuard()
    private var reauthorizeKey: String? = null

    private val editLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) reload()
    }
    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != RESULT_OK) return@registerForActivityResult
        reload()
        val imported = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_IMPORTED, 0) ?: 0
        val skipped = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_SKIPPED, 0) ?: 0
        val unavailable = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_UNAVAILABLE, 0) ?: 0
        if (unavailable > 0) PmMessage.warning(this, getString(R.string.local_music_import_partial, imported, skipped, unavailable))
        else PmMessage.success(this, getString(R.string.local_music_import_done, imported, skipped))
    }
    private val treeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val wanted = reauthorizeKey
        reauthorizeKey = null
        val data = result.data
        if (result.resultCode != RESULT_OK || data == null) return@registerForActivityResult
        val tree = try {
            LocalMusicTreeAccess.persistRead(this, data)
        } catch (_: Exception) {
            PmMessage.warning(this, R.string.local_music_tree_permission_failed)
            return@registerForActivityResult
        }
        val previous = model.library.value.folders.firstOrNull { it.key == wanted }
        if (previous != null && previous.folders.any { it.treeUri == tree }) refreshFolder(previous)
        else {
            reload()
            launchScan(tree.toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityLocalMusicBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            model.cloud = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_LOCAL) == TAB_CLOUD
        }
        reauthorizeKey = savedInstanceState?.getString("reauthorize")
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        covers = LocalCoverLoader(applicationContext, lifecycleScope)
        songs = LocalMusicAdapter(covers, ::playSong, ::showSongMenu) { openEditLocalMusic(it) }
        groups = LocalMusicGroupAdapter(covers, ::openGroup, ::showFolderMenu)
        listLayout = LinearLayoutManager(this)
        binding.localSongs.layoutManager = listLayout
        observeSongListPlaybackState(musicController, songs)
        miniPlayer = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalMusicActivity)
        }
        binding.localMusicRoot.applySystemBarsInsets(protectIme = true) { insets ->
            binding.localMusicStatusBarSpacer.updateLayoutParams { height = insets.top }
            navigationBarBottom = insets.bottom
            applyMiniPlayerInsets()
        }
        installControls()
        onBackPressedDispatcher.addCallback(this) { goBack() }
        if (model.library.value.tracks.isEmpty()) reload()
        renderPage()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.library.collect {
                    if (model.groupKey != null && currentGroup() == null && !model.loading.value) model.groupKey = null
                    renderPage()
                } }
                launch { model.badges.collect { if (binding.localSongs.adapter === songs) showList() } }
                launch { model.loading.collect { updateEmptyAndLoading() } }
                launch { model.loadFailed.collect {
                    if (it) {
                        PmMessage.warning(this@LocalMusicActivity, R.string.local_music_library_failed)
                        model.acknowledgeLoadFailure()
                    }
                } }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("reauthorize", reauthorizeKey)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        binding.localSongs.applyAppearanceFromPrefs()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::binding.isInitialized) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val bounds = android.graphics.Rect()
                    binding.localContent.getGlobalVisibleRect(bounds)
                    horizontalStart = if (model.groupKey == null && !model.cloudEditing &&
                        bounds.contains(event.rawX.toInt(), event.rawY.toInt())
                    ) event.rawX to event.rawY else null
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> horizontalStart = null
                MotionEvent.ACTION_UP -> {
                    val start = horizontalStart
                    horizontalStart = null
                    if (start != null) {
                        val dx = event.rawX - start.first
                        val dy = event.rawY - start.second
                        if (kotlin.math.abs(dx) >= dp(72) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.7f &&
                            ((dx < 0 && !model.cloud) || (dx > 0 && model.cloud))
                        ) {
                            val cancel = MotionEvent.obtain(event).also { it.action = MotionEvent.ACTION_CANCEL }
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            navigate { model.cloud = dx < 0 }
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun installControls() = with(binding) {
        localBackButton.setOnClickListener { goBack() }
        localMoreButton.setOnClickListener { showPageMenu() }
        playAllArea.setOnClickListener { playSong(null) }
        localSort.setOnClickListener { showSort() }
        localBatch.setOnClickListener { openEditLocalMusic() }
        search.setOnClickListener { toggleSearch(!model.searchOpen) }
        localSearchCancelText.setOnClickListener { toggleSearch(false) }
        localSearchInput.doAfterTextChanged {
            if (!renderingSearch) {
                model.search = it?.toString().orEmpty()
                listLayout.scrollToPosition(0)
                showList()
            }
        }
        groupRefresh.setOnClickListener { currentGroup()?.let(::refreshFolder) }
    }

    private fun renderPage() = with(binding) {
        val group = if (model.cloud) null else currentGroup()
        val editingCloud = model.cloud && model.cloudEditing
        val detail = group != null || editingCloud
        primaryTabs.isVisible = !detail
        subTabsScroll.isVisible = !detail
        detailTitle.isVisible = detail
        localMoreButton.isVisible = !detail
        detailTitle.text = if (editingCloud) getString(R.string.local_music_cloud_edit_title, platformLabel())
            else group?.let(::groupTitle).orEmpty()
        localMoreButton.contentDescription = getString(R.string.more)
        if (!detail) renderTabs()
        groupInfo.isVisible = group != null
        if (group != null) renderGroupInfo(group)
        cloudStatus.isVisible = model.cloud && !editingCloud
        localTools.isVisible = !editingCloud && (model.cloud || model.localTab == LocalMusicTab.ALL || group != null)
        search.isEnabled = !model.cloud
        localSort.isEnabled = !model.cloud
        localBatch.isEnabled = !model.cloud && (group?.tracks?.isNotEmpty() ?: model.library.value.tracks.isNotEmpty())
        listOf(search, localSort, localBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }
        search.isSelected = !model.cloud && model.searchOpen
        localSort.isSelected = !model.cloud && model.sort != PlaylistSortOrder.DEFAULT
        search.imageTintList = android.content.res.ColorStateList.valueOf(getColor(if (search.isSelected) R.color.blue_selected else R.color.text_secondary))
        localSort.imageTintList = android.content.res.ColorStateList.valueOf(getColor(if (localSort.isSelected) R.color.blue_selected else R.color.text_secondary))
        localSearchBarLayout.isVisible = !model.cloud && localTools.isVisible && model.searchOpen
        if (localSearchBarLayout.isVisible && localSearchInput.text.toString() != model.search) {
            renderingSearch = true
            localSearchInput.setText(model.search)
            localSearchInput.setSelection(localSearchInput.length())
            renderingSearch = false
        }
        val showMiniPlayer = !editingCloud
        if (miniPlayerHost.isVisible != showMiniPlayer) {
            miniPlayerHost.isVisible = showMiniPlayer
            applyMiniPlayerInsets()
        }
        showList()
    }

    private fun applyMiniPlayerInsets() = with(binding) {
        val safeBottom = navigationBarBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        }
        val listBottom = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        localSongs.updatePadding(bottom = if (miniPlayerHost.isVisible) listBottom else navigationBarBottom + dp(12))
    }

    private fun renderTabs() = with(binding) {
        primaryTabs.removeAllViews()
        addTab(primaryTabs, getString(R.string.local_music_tab_local), !model.cloud, primary = true) {
            if (model.cloud) navigate { model.cloud = false }
        }
        addTab(primaryTabs, getString(R.string.local_music_tab_cloud), model.cloud, primary = true) {
            if (!model.cloud) navigate { model.cloud = true }
        }
        subTabs.removeAllViews()
        if (model.cloud) {
            listOf(R.string.local_music_cloud_kg to R.color.pm_local_source_kg, R.string.local_music_cloud_wy to R.color.pm_local_source_wy)
                .forEachIndexed { index, (label, color) ->
                    addTab(subTabs, getString(label), model.cloudPlatform == index, dot = color) {
                        if (model.cloudPlatform != index) navigate { model.cloudPlatform = index }
                    }
                }
        } else {
            val labels = listOf(R.string.local_music_tab_all, R.string.local_music_tab_artists, R.string.local_music_tab_albums, R.string.local_music_tab_folders)
            LocalMusicTab.entries.forEachIndexed { index, tab ->
                val count = if (tab == LocalMusicTab.ALL) model.library.value.tracks.size else model.library.value.groups(tab).size
                addTab(subTabs, getString(labels[index]), model.localTab == tab, count = count) {
                    if (model.localTab != tab) navigate { model.localTab = tab }
                }
            }
        }
    }

    private fun addTab(
        parent: LinearLayout, title: String, selected: Boolean, primary: Boolean = false,
        count: Int? = null, dot: Int? = null, onSelect: () -> Unit,
    ) {
        val container = FrameLayout(this).apply {
            minimumWidth = dp(if (primary) 52 else 48)
            isSelected = selected
            isFocusable = true
            setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
            setOnClickListener { onSelect() }
        }
        val label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = if (primary) { if (selected) 20f else 16.5f } else { if (selected) 15f else 14f }
            setTypeface(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(getColor(if (selected) R.color.search_text_primary else R.color.search_text_secondary))
            setPadding(dp(if (primary) 5 else 9), 0, dp(if (primary) 5 else 9), dp(4))
            text = if (count == null) title else SpannableString(title + getString(R.string.local_music_count, count)).apply {
                setSpan(RelativeSizeSpan(0.73f), title.length, length, 0)
                setSpan(ForegroundColorSpan(getColor(R.color.search_text_secondary)), title.length, length, 0)
            }
            if (dot != null) {
                val marker = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(getColor(dot))
                    setBounds(0, 0, dp(6), dp(6))
                }
                compoundDrawablePadding = dp(5)
                setCompoundDrawablesRelative(marker, null, null, null)
            }
        }
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        if (selected) {
            val indicator = View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xff38bdf8.toInt(), getColor(R.color.blue_selected))).also { it.cornerRadius = dp(2).toFloat() }
            }
            container.addView(indicator, FrameLayout.LayoutParams(dp(if (primary) 20 else 16), dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dp(3) })
        }
        parent.addView(container, LinearLayout.LayoutParams(-2, -1).apply { if (primary) marginEnd = dp(6) })
    }

    private fun showList() = with(binding) {
        val group = currentGroup()
        val next = when {
            model.cloud -> null
            group != null || model.localTab == LocalMusicTab.ALL -> songs
            else -> groups
        }
        if (localSongs.adapter !== next) localSongs.adapter = next
        val page = pageKey()
        val restore = Runnable {
            if (page == pageKey() && pendingPositionPage == page) {
                pendingPositionPage = null
                val position = listPositions[page]
                if (position == null) listLayout.scrollToPosition(0) else listLayout.onRestoreInstanceState(position)
            }
        }
        displayedCount = if (next === songs) {
            val badges = model.badges.value
            val rows = model.visibleTracks(group).map { LocalSongRow(it, badges[it.song.id]) }
            songs.submitList(rows, restore)
            rows.size
        } else if (next === groups) {
            val rows = model.library.value.groups(model.localTab).map {
                LocalGroupRow(it, groupTitle(it), model.localTab == LocalMusicTab.FOLDERS, it.key in refreshing)
            }
            groups.submitList(rows, restore)
            rows.size
        } else 0
        updateEmptyAndLoading()
    }

    private fun updateEmptyAndLoading() = with(binding) {
        val group = currentGroup()
        val loading = !model.cloud && model.loading.value && model.library.value.tracks.isEmpty()
        val count = displayedCount
        val empty = count == 0 && !loading
        val searching = model.searchOpen && model.search.isNotBlank() && localSearchBarLayout.isVisible
        emptyIllustration.stateKind = if (searching) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
        libraryLoading.isVisible = loading
        localEmpty.isVisible = empty
        localSongs.isVisible = count > 0
        emptyTitle.text = when {
            model.cloud && model.cloudEditing -> getString(R.string.local_music_cloud_edit_empty)
            model.cloud -> getString(R.string.local_music_cloud_empty, platformLabel())
            searching -> getString(R.string.local_music_no_matches)
            group != null -> getString(R.string.local_music_group_empty)
            else -> getString(R.string.local_music_empty)
        }
        emptyHint.isVisible = !model.cloud && group == null && model.library.value.tracks.isEmpty()
        playAllArea.isEnabled = !model.cloud && count > 0
        playAllArea.alpha = if (playAllArea.isEnabled) 1f else 0.45f
    }

    private fun platformLabel() = getString(if (model.cloudPlatform == 0) R.string.local_music_cloud_kg else R.string.local_music_cloud_wy)

    private fun currentGroup() = model.library.value.groups(model.localTab).firstOrNull { it.key == model.groupKey }

    private fun groupTitle(group: LocalMusicGroup) = group.title.ifBlank { getString(
        when (model.localTab) {
            LocalMusicTab.ARTISTS -> R.string.local_music_scan_unknown_artist
            LocalMusicTab.ALBUMS -> R.string.local_music_unknown_album
            else -> R.string.local_music_unknown_folder
        },
    ) }

    private fun renderGroupInfo(group: LocalMusicGroup) = with(binding) {
        groupPath.text = group.subtitle
        groupPath.isVisible = !group.subtitle.isNullOrBlank()
        val running = group.key in refreshing
        groupCount.text = if (running) getString(R.string.local_music_folder_refreshing)
            else getString(R.string.local_music_group_summary, group.tracks.size)
        groupRefresh.isVisible = group.folders.isNotEmpty()
        groupRefresh.isEnabled = !running
        groupCoverJob?.cancel()
        if (model.localTab == LocalMusicTab.FOLDERS) {
            groupCover.setBackgroundResource(R.drawable.bg_pm_local_music_gradient_pill)
            groupCover.scaleType = android.widget.ImageView.ScaleType.CENTER
            groupCover.setImageResource(R.drawable.ic_local_music_folder)
        } else {
            groupCover.background = null
            groupCover.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            groupCoverJob = covers.bind(groupCover, group.tracks.first().reference)
        }
    }

    private fun openGroup(group: LocalMusicGroup) = navigate {
        model.groupKey = group.key
        model.search = ""
        model.searchOpen = false
        model.sort = PlaylistSortOrder.DEFAULT
    }

    private fun navigate(change: () -> Unit) {
        listLayout.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
        hideKeyboard()
        popup?.dismissImmediate()
        change()
        pendingPositionPage = pageKey().takeUnless { model.cloud }
        renderPage()
    }

    private fun pageKey(): String = if (model.cloud) "cloud:${model.cloudPlatform}" else model.groupKey ?: model.localTab.name

    private fun goBack() {
        when {
            model.cloudEditing -> navigate { model.cloudEditing = false }
            !model.cloud && model.searchOpen && binding.localSearchBarLayout.isVisible -> toggleSearch(false)
            model.groupKey != null && !model.cloud -> navigate { model.groupKey = null }
            else -> finish()
        }
    }

    private fun toggleSearch(open: Boolean) {
        model.searchOpen = open
        if (!open) {
            model.search = ""
            hideKeyboard()
        }
        renderPage()
        if (open) binding.localSearchInput.apply {
            requestFocus()
            post { getSystemService<InputMethodManager>()?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    private fun hideKeyboard() {
        val view = binding.localSearchInput
        getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(view.windowToken, 0)
        view.clearFocus()
    }

    private fun showPageMenu() {
        val edit = PmAnchoredMenuItem(getString(R.string.local_music_edit_list), iconRes = R.drawable.ic_edit_24) {
            if (model.cloud) navigate { model.cloudEditing = true } else openEditLocalMusic()
        }
        val items = if (model.cloud) listOf(edit) else listOf(
            PmAnchoredMenuItem(getString(R.string.local_music_folder_import), iconRes = R.drawable.ic_local_music_folder) { chooseFolder() },
            PmAnchoredMenuItem(getString(R.string.local_music_scan_songs), iconRes = R.drawable.ic_scan_qrcode_24) { launchScan() },
            edit,
        )
        popup = PmAnchoredMenu.show(binding.localMoreButton, items)
    }

    private fun showSort() {
        val options = listOf(R.string.playlist_sort_default, R.string.playlist_sort_title_asc, R.string.playlist_sort_artist_asc)
            .mapIndexed { index, text -> PmAnchoredSelectOption(PlaylistSortOrder.entries[index], getString(text)) }
        popup = PmAnchoredSelect.show(binding.localSort, options, model.sort, minWidthDp = 124, maxWidthDp = 188,
            horizontalAlign = PmAnchoredHorizontalAlign.END, onSelected = {
                model.sort = it
                listLayout.scrollToPosition(0)
                renderPage()
            })
    }

    private fun showFolderMenu(anchor: View, group: LocalMusicGroup) {
        popup = PmAnchoredMenu.show(anchor, listOf(
            PmAnchoredMenuItem(getString(R.string.local_music_folder_refresh), iconRes = R.drawable.ic_refresh_24) { refreshFolder(group) },
            PmAnchoredMenuItem(getString(R.string.local_music_folder_remove), iconRes = R.drawable.ic_delete_24) { confirmRemove(group) },
        ))
    }

    private fun refreshFolder(group: LocalMusicGroup) {
        val folder = group.folders.firstOrNull { LocalMusicTreeAccess.hasRead(this, it.treeUri) }
        if (folder == null) {
            val root = group.folders.firstOrNull()?.path?.substringBefore('/').orEmpty()
            PmMinimalDialog.Builder(this).setTitle(getString(R.string.local_music_folder_refresh))
                .setMessage(getString(R.string.local_music_tree_reauthorize, root))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.local_music_folder_import)) { chooseFolder(group.key) }
                .show()
            return
        }
        if (!refreshing.add(group.key)) return
        renderPage()
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { songStore.refreshFolder(folder) }
                reload()
                PmMessage.success(this@LocalMusicActivity, getString(R.string.local_music_folder_refreshed, result.importedCount))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_tree_unavailable)
            } finally {
                refreshing.remove(group.key)
                if (!isDestroyed) renderPage()
            }
        }
    }

    private fun confirmRemove(group: LocalMusicGroup) {
        val folder = group.folders.firstOrNull() ?: return
        PmMinimalDialog.Builder(this).setTitle(getString(R.string.local_music_folder_remove))
            .setMessage(getString(R.string.local_music_folder_remove_message, groupTitle(group)))
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.local_music_folder_remove), getColor(R.color.red)) {
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { songStore.removeFolder(folder) }
                        reload()
                        PmMessage.success(this@LocalMusicActivity, R.string.local_music_folder_removed)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        PmMessage.error(this@LocalMusicActivity, R.string.local_music_library_failed)
                    }
                }
            }.show()
    }

    private fun chooseFolder(reauthorize: String? = null) {
        reauthorizeKey = reauthorize
        try {
            treeLauncher.launch(LocalMusicTreeAccess.picker())
        } catch (_: android.content.ActivityNotFoundException) {
            reauthorizeKey = null
            PmMessage.warning(this, R.string.local_music_tree_picker_missing)
        }
    }

    private fun launchScan(tree: String? = null) {
        scanLauncher.launch(Intent(this, LocalMusicScanActivity::class.java).apply {
            if (tree != null) putExtra(LocalMusicScanActivity.EXTRA_TREE, tree)
        })
        AppActivityTransitions.applyForward(this)
    }

    private fun openEditLocalMusic(initialSong: SongInfo? = null) {
        if (model.cloud || isFinishing || isDestroyed) return
        if (initialSong != null && !batchGuard.acquire()) return
        editLauncher.launch(Intent(this, LocalMusicEditActivity::class.java).apply {
            putExtra(LocalMusicEditActivity.EXTRA_INITIAL_SONG_ID, initialSong?.id)
            putExtra(LocalMusicEditActivity.EXTRA_GROUP_KEY, currentGroup()?.key)
        })
        AppActivityTransitions.applyForward(this)
    }

    private fun showSongMenu(song: SongInfo) {
        SongMoreMenu.show(this, song, SongMoreMenuDependencies(
            musicController = musicController, loveManager = loveManager, playlistCollectionManager = playlists,
            onDownloadClick = {}, showDownload = false, showShare = false,
        ))
    }

    private fun playSong(song: SongInfo?) {
        val page = pageKey()
        val tracks = model.visibleTracks(currentGroup())
        val badgeState = model.badges.value
        val requested = song?.id
        checkingPlayback?.cancel()
        checkingPlayback = lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) {
                tracks.indexOfFirst { track ->
                    (requested == null || requested == track.song.id) &&
                        (requested != null || badgeState[track.song.id]?.readable != false) &&
                        runCatching { DownloadReadAccess.openInput(this@LocalMusicActivity, track.reference).close() }.isSuccess
                }
            }
            if (page != pageKey()) return@launch
            if (index < 0) {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_track_unavailable)
                return@launch
            }
            val selected = tracks[index]
            val queue = tracks.filter { it === selected || badgeState[it.song.id]?.readable != false }.map { track ->
                if (track === selected) track.song.copy(embeddedCoverArt = covers.cover(track.reference)) else track.song
            }
            musicController.setPlayListLazy(queue, startIndex = queue.indexOfFirst { it.id == selected.song.id }, sourceId = "local_music")
        }
    }

    private fun reload() {
        covers.clear()
        model.reload()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()

    override fun onDestroy() {
        popup?.dismissImmediate()
        miniPlayer?.onDestroy()
        binding.localSongs.adapter = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "cn.partialy.pm.extra.LOCAL_MUSIC_TAB"
        const val TAB_LOCAL = 0
        const val TAB_CLOUD = 2

        fun start(context: Context, initialTab: Int = TAB_LOCAL) {
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, LocalMusicActivity::class.java).putExtra(EXTRA_INITIAL_TAB, initialTab))
        }
    }
}
