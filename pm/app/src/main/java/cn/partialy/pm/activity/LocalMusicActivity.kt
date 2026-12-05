package cn.partialy.pm.activity

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.getSystemService
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.databinding.ItemLocalMusicPageBinding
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
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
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
    private lateinit var allSongs: LocalMusicAdapter
    private lateinit var detailLayout: LinearLayoutManager
    private lateinit var localPager: ViewPager2
    private lateinit var cloudPager: ViewPager2
    private lateinit var localPages: List<ItemLocalMusicPageBinding>
    private lateinit var cloudPages: List<ItemLocalMusicPageBinding>
    private lateinit var groupAdapters: Map<LocalMusicTab, LocalMusicGroupAdapter>
    private lateinit var mainSearchMotion: PmSearchExpandController
    private lateinit var detailSearchMotion: PmSearchExpandController
    private var primaryMotion: PmAnimatedTextTabs? = null
    private var subMotion: PmAnimatedTextTabs? = null
    private var primarySelection: Int? = null
    private var subSignature: List<Any?>? = null
    private var syncingPager = false
    private var lastAllRows: List<LocalSongRow>? = null
    private var lastGroupLibrary: cn.partialy.pm.ui.local.viewModels.LocalMusicLibrary? = null
    private var lastRefreshing: Set<String> = emptySet()
    private var navigationBarBottom = 0

    // 二级子页滑入/滑出状态（同 Activity 内双层过渡）
    private var detailAnimator: ValueAnimator? = null
    private var detailLayerShown = false
    private var closingDetail = false
    private val subpageInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val isDetailActive: Boolean
        get() = (!model.cloud && model.groupKey != null) || (model.cloud && model.cloudEditing)

    private val listLayout: LinearLayoutManager
        get() = if (isDetailActive) detailLayout
        else (if (model.cloud) cloudPages[model.cloudPlatform] else localPages[model.localTab.ordinal])
            .localSongs.layoutManager as LinearLayoutManager

    private val localPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            if (!model.cloud) subMotion?.setProgress(position + positionOffset)
        }
        override fun onPageSelected(position: Int) {
            if (!syncingPager && !model.cloud && model.groupKey == null && model.localTab.ordinal != position) {
                navigate { model.localTab = LocalMusicTab.entries[position] }
            }
        }
    }
    private val cloudPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            if (model.cloud) subMotion?.setProgress(position + positionOffset)
        }
        override fun onPageSelected(position: Int) {
            if (!syncingPager && model.cloud && !model.cloudEditing && model.cloudPlatform != position) {
                navigate { model.cloudPlatform = position }
            }
        }
    }
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var groupCoverJob: Job? = null
    private var renderingSearch = false
    private var checkingPlayback: Job? = null
    private var displayedCount = 0
    private val refreshing = mutableSetOf<String>()
    private val listPositions = mutableMapOf<String, Parcelable>()
    private var pendingPositionPage: String? = null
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
        allSongs = LocalMusicAdapter(covers, ::playSong, ::showSongMenu) { openEditLocalMusic(it) }
        detailLayout = LinearLayoutManager(this)
        binding.localSongs.layoutManager = detailLayout
        binding.localSongs.adapter = songs
        setupLibraryPagers()
        mainSearchMotion = PmSearchExpandController(binding.localSearchBarLayout)
        detailSearchMotion = PmSearchExpandController(binding.detailSearchBarLayout)
        observeSongListPlaybackState(musicController, songs)
        observeSongListPlaybackState(musicController, allSongs)
        miniPlayer = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalMusicActivity)
        }
        binding.localMusicRoot.applySystemBarsInsets(protectIme = true) { insets ->
            binding.localMusicStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.detailStatusBarSpacer.updateLayoutParams { height = insets.top }
            navigationBarBottom = insets.bottom
            applyMiniPlayerInsets()
        }
        installControls()
        onBackPressedDispatcher.addCallback(this) { goBack() }
        renderPage()
        if (isDetailActive) {
            transitionDetailLayer(show = true, animate = false)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.library.collect {
                        if (model.groupKey != null && model.groupsReady && currentGroup() == null && !closingDetail) {
                            model.groupKey = null
                            transitionDetailLayer(show = false, animate = false)
                        }
                        renderPage()
                    }
                }
                launch { model.badges.collect { showList() } }
                launch { model.allPage.collect { showList() } }
                launch { model.total.collect { renderTabs(); updateEmptyAndLoading() } }
                launch { model.loading.collect { updateEmptyAndLoading() } }
                launch {
                    model.loadFailed.collect {
                        if (it) {
                            PmMessage.warning(this@LocalMusicActivity, R.string.local_music_library_failed)
                            model.acknowledgeLoadFailure()
                        }
                    }
                }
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
        (localPages + cloudPages).forEach { it.localSongs.applyAppearanceFromPrefs() }
    }

    private fun setupLibraryPagers() {
        fun page() = ItemLocalMusicPageBinding.inflate(layoutInflater).apply {
            root.isSaveFromParentEnabled = false
            localSongs.layoutManager = LinearLayoutManager(this@LocalMusicActivity)
        }
        localPages = LocalMusicTab.entries.map { page() }
        cloudPages = List(2) { page() }
        localPages[0].localSongs.apply {
            adapter = allSongs
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0 || model.cloud || model.localTab != LocalMusicTab.ALL || isDetailActive) return
                    val last = (layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                    if (SongListPaging.shouldLoadMore(last, allSongs.itemCount)) model.loadMore()
                }
            })
        }
        groupAdapters = LocalMusicTab.entries.drop(1).associateWith { tab ->
            LocalMusicGroupAdapter(covers, { group ->
                if (!model.cloud && model.localTab == tab) openGroup(group)
            }, ::showFolderMenu).also { localPages[tab.ordinal].localSongs.adapter = it }
        }
        fun pager(pages: List<ItemLocalMusicPageBinding>) = ViewPager2(this).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(pages.map { it.root })
            offscreenPageLimit = 1
            binding.localContent.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
        }
        localPager = pager(localPages)
        cloudPager = pager(cloudPages)
        localPager.setCurrentItem(model.localTab.ordinal, false)
        cloudPager.setCurrentItem(model.cloudPlatform, false)
        localPager.registerOnPageChangeCallback(localPageCallback)
        cloudPager.registerOnPageChangeCallback(cloudPageCallback)
    }

    private fun installControls() = with(binding) {
        // 统一去涟漪 + 极轻弹簧按压反馈（2A）
        AnchoredPressHelper.attach(localBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(localMoreButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(detailBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(groupRefresh, pressedScale = 0.90f, pressedAlpha = 0.78f) {
            if (groupRefresh.isEnabled) 1f else 0.42f
        }
        AnchoredPressHelper.attach(playAllArea, pressedScale = 0.96f, pressedAlpha = 0.82f) {
            if (playAllArea.isEnabled) 1f else 0.45f
        }
        AnchoredPressHelper.attach(detailPlayAllArea, pressedScale = 0.96f, pressedAlpha = 0.82f) {
            if (detailPlayAllArea.isEnabled) 1f else 0.45f
        }
        listOf(search, localSort, localBatch, detailSearch, detailSort, detailBatch).forEach { btn ->
            AnchoredPressHelper.attach(btn, pressedScale = 0.90f, pressedAlpha = 0.78f) {
                if (btn.isEnabled) 1f else 0.42f
            }
        }
        AnchoredPressHelper.attach(localSearchCancelText, pressedScale = 0.94f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(detailSearchCancelText, pressedScale = 0.94f, pressedAlpha = 0.78f)

        // 主层事件
        localBackButton.setOnClickListener { goBack() }
        localMoreButton.setOnClickListener { showPageMenu() }
        playAllArea.setOnClickListener { playSong(null) }
        localSort.setOnClickListener { showSort(it) }
        localBatch.setOnClickListener { openEditLocalMusic() }
        search.setOnClickListener { toggleSearch(!model.searchOpen) }
        localSearchCancelText.setOnClickListener { toggleSearch(false) }
        localSearchInput.doAfterTextChanged {
            if (!renderingSearch && !isDetailActive) {
                model.search = it?.toString().orEmpty()
                listLayout.scrollToPosition(0)
                showList()
            }
        }

        // 详情子页事件
        detailBackButton.setOnClickListener { goBack() }
        detailPlayAllArea.setOnClickListener { playSong(null) }
        detailSort.setOnClickListener { showSort(it) }
        detailBatch.setOnClickListener { openEditLocalMusic() }
        detailSearch.setOnClickListener { toggleSearch(!model.searchOpen) }
        detailSearchCancelText.setOnClickListener { toggleSearch(false) }
        detailSearchInput.doAfterTextChanged {
            if (!renderingSearch && isDetailActive) {
                model.search = it?.toString().orEmpty()
                detailLayout.scrollToPosition(0)
                showList()
            }
        }
        groupRefresh.setOnClickListener { currentGroup()?.let(::refreshFolder) }
    }

    private fun renderPage(animateSearch: Boolean = false) = with(binding) {
        val group = if (model.cloud) null else currentGroup()
        val editingCloud = model.cloud && model.cloudEditing
        val detail = group != null || editingCloud

        // 主层状态（始终保持渲染完整，供子页滑出时无缝透出）
        val primaryChanged = primarySelection != null && primarySelection != if (model.cloud) 1 else 0
        localPager.isVisible = !model.cloud
        cloudPager.isVisible = model.cloud
        if (primaryChanged && !detail) {
            val incoming = if (model.cloud) cloudPager else localPager
            incoming.animate().cancel()
            incoming.alpha = 0.65f
            incoming.translationX = dp(if (model.cloud) 12 else -12).toFloat()
            incoming.animate().alpha(1f).translationX(0f).setDuration(200L).start()
        }
        syncingPager = true
        try {
            if (localPager.currentItem != model.localTab.ordinal) localPager.setCurrentItem(model.localTab.ordinal, false)
            if (cloudPager.currentItem != model.cloudPlatform) cloudPager.setCurrentItem(model.cloudPlatform, false)
        } finally {
            syncingPager = false
        }
        renderTabs()
        cloudStatus.isVisible = model.cloud
        localTools.isVisible = model.cloud || model.localTab == LocalMusicTab.ALL
        search.isEnabled = !model.cloud
        localSort.isEnabled = !model.cloud
        listOf(search, localSort, localBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }

        val mainSearchOpen = !model.cloud && !detail && localTools.isVisible && model.searchOpen
        search.isSelected = mainSearchOpen
        localSort.isSelected = !model.cloud && !detail && model.sort != PlaylistSortOrder.DEFAULT
        search.imageTintList = ColorStateList.valueOf(getColor(if (search.isSelected) R.color.blue_selected else R.color.text_secondary))
        localSort.imageTintList = ColorStateList.valueOf(getColor(if (localSort.isSelected) R.color.blue_selected else R.color.text_secondary))
        mainSearchMotion.show(mainSearchOpen, animateSearch && !detail)
        if (mainSearchOpen && localSearchInput.text.toString() != model.search) {
            renderingSearch = true
            localSearchInput.setText(model.search)
            localSearchInput.setSelection(localSearchInput.length())
            renderingSearch = false
        }

        // 二级子页层状态（退场动画期间保留已有视图内容，不闪空）
        if (detail && !closingDetail) {
            detailTitle.text = if (editingCloud) getString(R.string.local_music_cloud_edit_title, platformLabel())
            else group?.let(::groupTitle).orEmpty()
            groupInfo.isVisible = group != null
            if (group != null) renderGroupInfo(group)
            detailTools.isVisible = group != null
            detailSearch.isEnabled = true
            detailSort.isEnabled = true
            detailBatch.isEnabled = group?.tracks?.isNotEmpty() == true
            listOf(detailSearch, detailSort, detailBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }
            val detailSearchOpen = group != null && model.searchOpen
            detailSearch.isSelected = detailSearchOpen
            detailSort.isSelected = group != null && model.sort != PlaylistSortOrder.DEFAULT
            detailSearch.imageTintList = ColorStateList.valueOf(getColor(if (detailSearch.isSelected) R.color.blue_selected else R.color.text_secondary))
            detailSort.imageTintList = ColorStateList.valueOf(getColor(if (detailSort.isSelected) R.color.blue_selected else R.color.text_secondary))
            detailSearchMotion.show(detailSearchOpen, animateSearch)
            if (detailSearchOpen && detailSearchInput.text.toString() != model.search) {
                renderingSearch = true
                detailSearchInput.setText(model.search)
                detailSearchInput.setSelection(detailSearchInput.length())
                renderingSearch = false
            }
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
        (localPages + cloudPages).forEach { it.localSongs.updatePadding(bottom = listBottom) }
    }

    private fun renderTabs() = with(binding) {
        val primary = if (model.cloud) 1 else 0
        if (primaryMotion == null) {
            primaryTabs.removeAllViews()
            val labels = listOf(
                addTab(primaryTabs, getString(R.string.local_music_tab_local), primary = true) {
                    if (model.cloud) navigate { model.cloud = false }
                },
                addTab(primaryTabs, getString(R.string.local_music_tab_cloud), primary = true) {
                    if (!model.cloud) navigate { model.cloud = true }
                },
            )
            primaryMotion = createTabMotion(primaryTabs, labels, true).also { it.setProgress(primary.toFloat()) }
        } else if (primarySelection != primary) {
            primaryMotion?.animateTo(primary)
        }
        primarySelection = primary
        val counts = LocalMusicTab.entries.map { tab ->
            if (tab == LocalMusicTab.ALL) model.total.value
            else model.library.value.groups(tab).size.takeIf { model.groupsReady }
        }
        val signature: List<Any?> = if (model.cloud) listOf(true) else listOf(false) + counts
        val selected = if (model.cloud) model.cloudPlatform else model.localTab.ordinal
        if (signature != subSignature) {
            subMotion?.dispose()
            subTabs.removeAllViews()
            val labels = if (model.cloud) {
                listOf(R.string.local_music_cloud_kg to R.color.pm_local_source_kg, R.string.local_music_cloud_wy to R.color.pm_local_source_wy)
                    .mapIndexed { index, (label, color) ->
                        addTab(subTabs, getString(label), dot = color) {
                            cloudPager.setCurrentItem(index, true)
                        }
                    }
            } else {
                val titles = listOf(
                    R.string.local_music_tab_all,
                    R.string.local_music_tab_artists,
                    R.string.local_music_tab_albums,
                    R.string.local_music_tab_folders,
                )
                LocalMusicTab.entries.mapIndexed { index, _ ->
                    addTab(subTabs, getString(titles[index]), count = counts[index]) {
                        localPager.setCurrentItem(index, true)
                    }
                }
            }
            subMotion = createTabMotion(subTabs, labels, false).also { it.setProgress(selected.toFloat()) }
            subSignature = signature
        } else if ((if (model.cloud) cloudPager else localPager).scrollState == ViewPager2.SCROLL_STATE_IDLE) {
            subMotion?.setProgress(selected.toFloat())
        }
    }

    private fun createTabMotion(parent: LinearLayout, labels: List<TextView>, primary: Boolean) =
        PmAnimatedTextTabs(
            parent,
            labels.map { it.parent as View },
            labels,
            getColor(R.color.search_text_primary),
            getColor(R.color.search_text_secondary),
            if (primary) 16.5f / 20f else 14f / 15f,
            dp(if (primary) 20 else 16),
            dp(3),
            dp(3),
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff38bdf8.toInt(), getColor(R.color.blue_selected)),
            ).apply {
                cornerRadius = dp(2).toFloat()
            },
            updateWeight = true,
        )

    private fun addTab(
        parent: LinearLayout,
        title: String,
        primary: Boolean = false,
        count: Int? = null,
        dot: Int? = null,
        onSelect: () -> Unit,
    ): TextView {
        val container = FrameLayout(this).apply {
            minimumWidth = dp(if (primary) 52 else 48)
            isFocusable = true
            isClickable = true
            background = null
            setOnClickListener { onSelect() }
            AnchoredPressHelper.attach(this, pressedScale = 0.95f, pressedAlpha = 0.80f)
        }
        val label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = if (primary) 20f else 15f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(getColor(R.color.search_text_primary))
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
        // Reserve the selected text's width so weight changes cannot move adjacent tabs.
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        label.minWidth = label.measuredWidth
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        parent.addView(container, LinearLayout.LayoutParams(-2, -1).apply { if (primary) marginEnd = dp(6) })
        return label
    }

    private fun showList() = with(binding) {
        model.ensureAllPage()
        model.ensureGroups()
        val group = if (model.cloud) null else currentGroup()
        val detail = isDetailActive
        val library = model.library.value
        val allRows = model.allPage.value.rows
        if (lastAllRows !== allRows) {
            lastAllRows = allRows
            allSongs.submitList(allRows)
        }
        if (lastGroupLibrary !== library || lastRefreshing != refreshing) {
            lastGroupLibrary = library
            lastRefreshing = refreshing.toSet()
            groupAdapters.forEach { (tab, adapter) ->
                adapter.submitList(
                    library.groups(tab).map {
                        LocalGroupRow(it, groupTitleFor(tab, it), tab == LocalMusicTab.FOLDERS, it.key in refreshing)
                    },
                )
            }
        }
        if (group != null && !closingDetail) {
            val page = pageKey()
            val badges = model.badges.value
            val rows = model.visibleTracks(group).map { LocalSongRow(it, badges[it.song.id]) }
            displayedCount = rows.size
            songs.submitList(rows) {
                if (page == pageKey() && pendingPositionPage == page) {
                    pendingPositionPage = null
                    val position = listPositions[page]
                    if (position == null) detailLayout.scrollToPosition(0) else detailLayout.onRestoreInstanceState(position)
                }
            }
        } else if (!detail) {
            displayedCount = if (model.cloud) 0 else if (model.localTab == LocalMusicTab.ALL) {
                model.allPage.value.rows.size
            } else {
                model.library.value.groups(model.localTab).size
            }
        }
        if (!detail) pendingPositionPage = null
        updateEmptyAndLoading()
    }

    private fun updateEmptyAndLoading() = with(binding) {
        val detail = isDetailActive
        val loading = !model.cloud && model.loading.value && !model.groupsReady
        localBatch.isEnabled = !model.cloud && model.allLibraryAvailable

        if (detail && !closingDetail) {
            val count = if (model.cloud && model.cloudEditing) 0 else displayedCount
            val empty = count == 0 && !loading
            libraryLoading.isVisible = loading
            localEmpty.isVisible = empty
            localSongs.isVisible = count > 0
            emptyTitle.text = when {
                model.cloud && model.cloudEditing -> getString(R.string.local_music_cloud_edit_empty)
                model.searchOpen && model.search.isNotBlank() -> getString(R.string.local_music_no_matches)
                else -> getString(R.string.local_music_group_empty)
            }
            emptyHint.isVisible = false
            detailPlayAllArea.isEnabled = !model.cloud && count > 0
            detailPlayAllArea.alpha = if (detailPlayAllArea.isEnabled) 1f else 0.45f
        }

        localPages.forEachIndexed { index, page ->
            val tab = LocalMusicTab.entries[index]
            val all = tab == LocalMusicTab.ALL
            val n = if (all) model.allPage.value.rows.size else model.library.value.groups(tab).size
            val pageLoading = if (all) model.allPage.value.loading else loading
            page.localSongs.isVisible = n > 0
            page.libraryLoading.isVisible = pageLoading
            page.localEmpty.isVisible = n == 0 && !pageLoading
            page.emptyTitle.text = if (tab == LocalMusicTab.ALL && !detail && model.searchOpen && model.search.isNotBlank()) {
                getString(R.string.local_music_no_matches)
            } else {
                getString(R.string.local_music_empty)
            }
            page.emptyHint.isVisible = model.total.value == 0
        }
        cloudPages.forEachIndexed { index, page ->
            page.localSongs.isVisible = false
            page.libraryLoading.isVisible = false
            page.localEmpty.isVisible = true
            page.emptyTitle.text = getString(
                R.string.local_music_cloud_empty,
                getString(if (index == 0) R.string.local_music_cloud_kg else R.string.local_music_cloud_wy),
            )
            page.emptyHint.isVisible = false
        }
        val mainPlayableCount = if (model.cloud) 0 else if (model.localTab == LocalMusicTab.ALL) model.allPage.value.rows.size else 0
        playAllArea.isEnabled = !model.cloud && mainPlayableCount > 0
        playAllArea.alpha = if (playAllArea.isEnabled) 1f else 0.45f
    }

    private fun platformLabel() = getString(if (model.cloudPlatform == 0) R.string.local_music_cloud_kg else R.string.local_music_cloud_wy)

    private fun currentGroup() = model.library.value.groups(model.localTab).firstOrNull { it.key == model.groupKey }

    private fun groupTitle(group: LocalMusicGroup) = groupTitleFor(model.localTab, group)

    private fun groupTitleFor(tab: LocalMusicTab, group: LocalMusicGroup) = group.title.ifBlank {
        getString(
            when (tab) {
                LocalMusicTab.ARTISTS -> R.string.local_music_scan_unknown_artist
                LocalMusicTab.ALBUMS -> R.string.local_music_unknown_album
                else -> R.string.local_music_unknown_folder
            },
        )
    }

    private fun renderGroupInfo(group: LocalMusicGroup) = with(binding) {
        groupPath.text = group.subtitle
        groupPath.isVisible = !group.subtitle.isNullOrBlank()
        val running = group.key in refreshing
        groupCount.text = if (running) getString(R.string.local_music_folder_refreshing)
        else getString(R.string.local_music_group_summary, group.tracks.size)
        groupRefresh.isVisible = group.folders.isNotEmpty()
        groupRefresh.isEnabled = !running
        groupRefresh.alpha = if (groupRefresh.isEnabled) 1f else 0.42f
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

    private fun openGroup(group: LocalMusicGroup) {
        hideKeyboard()
        popup?.dismissImmediate()
        closingDetail = false
        model.groupKey = group.key
        model.search = ""
        model.searchOpen = false
        model.sort = PlaylistSortOrder.DEFAULT
        pendingPositionPage = pageKey()
        renderPage()
        transitionDetailLayer(show = true, animate = true)
    }

    private fun navigate(change: () -> Unit) {
        if (model.groupKey != null) detailLayout.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
        hideKeyboard()
        popup?.dismissImmediate()
        change()
        pendingPositionPage = pageKey().takeIf { !model.cloud && model.groupKey != null }
        renderPage()
    }

    private fun transitionDetailLayer(
        show: Boolean,
        animate: Boolean,
        onClosed: (() -> Unit)? = null,
    ) = with(binding) {
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null

        val reduceMotion = !animate || AnchoredMenuMotion.isReduceMotionEnabled(this@LocalMusicActivity)
        if (show) {
            closingDetail = false
            val wasVisible = detailLayerShown && detailLayer.isVisible
            detailLayerShown = true
            detailLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                detailLayer.translationX = 0f
                mainLayer.translationX = 0f
                mainLayer.alpha = 1f
                mainLayer.visibility = View.INVISIBLE
                return@with
            }
            mainLayer.visibility = View.VISIBLE
            val startAnimation: () -> Unit = {
                val width = localMusicRoot.width.coerceAtLeast(1).toFloat()
                val startDetailX = if (wasVisible) detailLayer.translationX else width
                val startMainX = mainLayer.translationX
                val startMainAlpha = mainLayer.alpha
                detailLayer.translationX = startDetailX
                detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = DETAIL_ENTER_DURATION_MS
                    interpolator = subpageInterpolator
                    addUpdateListener { anim ->
                        val f = anim.animatedValue as Float
                        detailLayer.translationX = startDetailX + (0f - startDetailX) * f
                        mainLayer.translationX = startMainX + (-width * MAIN_PARALLAX_RATIO - startMainX) * f
                        mainLayer.alpha = startMainAlpha + (MAIN_DIM_ALPHA - startMainAlpha) * f
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            detailAnimator = null
                            if (!cancelled && detailLayerShown && !closingDetail) {
                                detailLayer.translationX = 0f
                                mainLayer.visibility = View.INVISIBLE
                                mainLayer.translationX = 0f
                                mainLayer.alpha = 1f
                            }
                        }
                    })
                    start()
                }
            }
            if (localMusicRoot.width > 0) {
                startAnimation()
            } else {
                detailLayer.doOnPreDraw { startAnimation() }
            }
        } else {
            if (!detailLayerShown && !detailLayer.isVisible) {
                closingDetail = false
                onClosed?.invoke()
                return@with
            }
            closingDetail = true
            mainLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                finishCloseDetail(onClosed)
                return@with
            }
            val width = localMusicRoot.width.coerceAtLeast(1).toFloat()
            val startDetailX = detailLayer.translationX
            val startMainX = if (mainLayer.translationX == 0f) -width * MAIN_PARALLAX_RATIO else mainLayer.translationX
            val startMainAlpha = if (mainLayer.alpha >= 0.99f) MAIN_DIM_ALPHA else mainLayer.alpha
            detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DETAIL_EXIT_DURATION_MS
                interpolator = subpageInterpolator
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    detailLayer.translationX = startDetailX + (width - startDetailX) * f
                    mainLayer.translationX = startMainX + (0f - startMainX) * f
                    mainLayer.alpha = startMainAlpha + (1f - startMainAlpha) * f
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        detailAnimator = null
                        if (!cancelled) {
                            finishCloseDetail(onClosed)
                        }
                    }
                })
                start()
            }
        }
    }

    private fun finishCloseDetail(onClosed: (() -> Unit)? = null) = with(binding) {
        closingDetail = false
        detailLayerShown = false
        detailLayer.visibility = View.GONE
        detailLayer.translationX = 0f
        mainLayer.visibility = View.VISIBLE
        mainLayer.translationX = 0f
        mainLayer.alpha = 1f
        onClosed?.invoke()
    }

    private fun pageKey(): String = if (model.cloud) "cloud:${model.cloudPlatform}" else model.groupKey ?: model.localTab.name

    private fun goBack() {
        if (closingDetail) return
        when {
            model.cloudEditing -> {
                hideKeyboard()
                popup?.dismissImmediate()
                transitionDetailLayer(show = false, animate = true) {
                    model.cloudEditing = false
                    renderPage()
                }
            }
            !model.cloud && model.groupKey != null && model.searchOpen && binding.detailSearchBarLayout.isVisible -> {
                toggleSearch(false)
            }
            !model.cloud && model.groupKey != null -> {
                detailLayout.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
                hideKeyboard()
                popup?.dismissImmediate()
                transitionDetailLayer(show = false, animate = true) {
                    model.groupKey = null
                    renderPage()
                }
            }
            !model.cloud && model.searchOpen && binding.localSearchBarLayout.isVisible -> {
                toggleSearch(false)
            }
            else -> finish()
        }
    }

    private fun toggleSearch(open: Boolean) {
        model.searchOpen = open
        if (!open) {
            model.search = ""
            hideKeyboard()
        }
        renderPage(animateSearch = true)
        if (open) {
            val input = if (isDetailActive) binding.detailSearchInput else binding.localSearchInput
            input.apply {
                requestFocus()
                post { getSystemService<InputMethodManager>()?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) }
            }
        }
    }

    private fun hideKeyboard() {
        val target = currentFocus ?: if (isDetailActive) binding.detailSearchInput else binding.localSearchInput
        getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(target.windowToken, 0)
        target.clearFocus()
    }

    private fun showPageMenu() {
        val edit = PmAnchoredMenuItem(getString(R.string.local_music_edit_list), iconRes = R.drawable.ic_edit_24) {
            if (model.cloud) {
                model.cloudEditing = true
                renderPage()
                transitionDetailLayer(show = true, animate = true)
            } else {
                openEditLocalMusic()
            }
        }
        val items = if (model.cloud) listOf(edit) else listOf(
            PmAnchoredMenuItem(getString(R.string.local_music_folder_import), iconRes = R.drawable.ic_local_music_folder) { chooseFolder() },
            PmAnchoredMenuItem(getString(R.string.local_music_scan_songs), iconRes = R.drawable.ic_scan_qrcode_24) { launchScan() },
            edit,
        )
        popup = PmAnchoredMenu.show(binding.localMoreButton, items)
    }

    private fun showSort(anchor: View) {
        val options = listOf(R.string.playlist_sort_default, R.string.playlist_sort_title_asc, R.string.playlist_sort_artist_asc)
            .mapIndexed { index, text -> PmAnchoredSelectOption(PlaylistSortOrder.entries[index], getString(text)) }
        popup = PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = model.sort,
            minWidthDp = 124,
            maxWidthDp = 188,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            onSelected = {
                model.sort = it
                listLayout.scrollToPosition(0)
                renderPage()
            },
        )
    }

    private fun showFolderMenu(anchor: View, group: LocalMusicGroup) {
        popup = PmAnchoredMenu.show(
            anchor,
            listOf(
                PmAnchoredMenuItem(getString(R.string.local_music_folder_refresh), iconRes = R.drawable.ic_refresh_24) { refreshFolder(group) },
                PmAnchoredMenuItem(getString(R.string.local_music_folder_remove), iconRes = R.drawable.ic_delete_24, danger = true) { confirmRemove(group) },
            ),
        )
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
        scanLauncher.launch(
            Intent(this, LocalMusicScanActivity::class.java).apply {
                if (tree != null) putExtra(LocalMusicScanActivity.EXTRA_TREE, tree)
            },
        )
        AppActivityTransitions.applyForward(this)
    }

    private fun openEditLocalMusic(initialSong: SongInfo? = null) {
        if (model.cloud || isFinishing || isDestroyed) return
        if (initialSong != null && !batchGuard.acquire()) return
        editLauncher.launch(
            Intent(this, LocalMusicEditActivity::class.java).apply {
                putExtra(LocalMusicEditActivity.EXTRA_INITIAL_SONG_ID, initialSong?.id)
                putExtra(LocalMusicEditActivity.EXTRA_GROUP_KEY, currentGroup()?.key)
            },
        )
        AppActivityTransitions.applyForward(this)
    }

    private fun showSongMenu(anchor: View, song: SongInfo) {
        popup = SongMoreMenu.showAnchored(
            anchor = anchor,
            activity = this,
            song = song,
            deps = SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlists,
                onDownloadClick = {},
                showDownload = false,
                showShare = false,
            ),
        )
    }

    private fun playSong(song: SongInfo?) {
        val page = pageKey()
        val group = currentGroup()
        val requested = song?.id
        checkingPlayback?.cancel()
        checkingPlayback = lifecycleScope.launch {
            val tracks = try {
                model.playbackTracks(group)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_library_failed)
                return@launch
            }
            val index = withContext(Dispatchers.IO) {
                tracks.indexOfFirst { track ->
                    (requested == null || requested == track.song.id) &&
                        runCatching { DownloadReadAccess.openInput(this@LocalMusicActivity, track.reference).close() }.isSuccess
                }
            }
            if (page != pageKey()) return@launch
            if (index < 0) {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_track_unavailable)
                return@launch
            }
            val selected = tracks[index]
            val art = covers.cover(selected.reference)
            val queue = withContext(Dispatchers.Default) {
                tracks.map { if (it === selected) it.song.copy(embeddedCoverArt = art) else it.song }
            }
            if (page != pageKey()) return@launch
            musicController.setPlayListLazy(queue, startIndex = index, sourceId = "local_music")
        }
    }

    private fun reload() {
        covers.clear()
        model.reload()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()

    override fun onDestroy() {
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        popup?.dismissImmediate()
        miniPlayer?.onDestroy()
        localPager.unregisterOnPageChangeCallback(localPageCallback)
        cloudPager.unregisterOnPageChangeCallback(cloudPageCallback)
        primaryMotion?.dispose()
        subMotion?.dispose()
        mainSearchMotion.dispose()
        detailSearchMotion.dispose()
        localPager.adapter = null
        cloudPager.adapter = null
        (localPages + cloudPages).forEach { it.localSongs.adapter = null }
        binding.localSongs.adapter = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "cn.partialy.pm.extra.LOCAL_MUSIC_TAB"
        const val TAB_LOCAL = 0
        const val TAB_CLOUD = 2
        private const val DETAIL_ENTER_DURATION_MS = 280L
        private const val DETAIL_EXIT_DURATION_MS = 240L
        private const val MAIN_PARALLAX_RATIO = 0.22f
        private const val MAIN_DIM_ALPHA = 0.92f

        fun start(context: Context, initialTab: Int = TAB_LOCAL) {
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, LocalMusicActivity::class.java).putExtra(EXTRA_INITIAL_TAB, initialTab))
        }
    }
}
