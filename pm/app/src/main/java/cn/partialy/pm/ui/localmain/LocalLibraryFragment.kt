package cn.partialy.pm.ui.localmain

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LocalMusicEditActivity
import cn.partialy.pm.activity.LocalMusicScanActivity
import cn.partialy.pm.databinding.FragmentLocalLibraryBinding
import cn.partialy.pm.databinding.ItemLocalLibraryPageBinding
import cn.partialy.pm.download.AudioMetadataRepairer
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.download.DownloadManagementViewModel
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.adapters.LocalGroupRow
import cn.partialy.pm.ui.local.adapters.LocalMusicAdapter
import cn.partialy.pm.ui.local.adapters.LocalMusicGroupAdapter
import cn.partialy.pm.ui.local.adapters.LocalSongRow
import cn.partialy.pm.ui.local.viewModels.LocalMusicGroup
import cn.partialy.pm.ui.local.viewModels.LocalMusicLibrary
import cn.partialy.pm.ui.local.viewModels.LocalMusicTab
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.LocalMusicTreeAccess
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 纯本地模式第一屏「曲库」：
 * - 严格范式二顶栏（淡蓝白氛围 + 固定透明不磨砂 + 下方列表 16dp 顶部羽化）；
 * - 一级双 Tab：「本地」/「已下载」；
 * - 「本地」复用 [LocalMusicViewModel] 与现有适配器，支持全部/歌手/专辑/文件夹与同页右推详情层；
 * - 「已下载」由 [LocalDownloadedController] 承接，仅展示本地文件可用的已完成项。
 */
@AndroidEntryPoint
class LocalLibraryFragment : Fragment() {

    @Inject lateinit var songStore: LocalSongStore
    @Inject lateinit var playlists: PlaylistCollectionManager
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var downloadRepository: DownloadTaskRepository
    @Inject lateinit var metadataRepairer: AudioMetadataRepairer
    @Inject lateinit var deleteDownloadTasksUseCase: DeleteDownloadTasksUseCase
    @Inject lateinit var listenTogetherManager: ListenTogetherManager

    private val model: LocalMusicViewModel by activityViewModels()
    private val downloadViewModel: DownloadManagementViewModel by activityViewModels()

    private var _binding: FragmentLocalLibraryBinding? = null
    private val binding get() = checkNotNull(_binding)

    private val host: LocalMainHost
        get() = requireActivity() as LocalMainHost

    private val sorting by lazy { LibrarySortController(requireActivity()) }
    private lateinit var covers: LocalCoverLoader
    private lateinit var allSongsAdapter: LocalMusicAdapter
    private lateinit var detailSongsAdapter: LocalMusicAdapter
    private lateinit var detailLayout: LinearLayoutManager
    private lateinit var localPager: ViewPager2
    private lateinit var localPages: List<ItemLocalLibraryPageBinding>
    private lateinit var groupAdapters: Map<LocalMusicTab, LocalMusicGroupAdapter>
    private lateinit var mainSearchMotion: PmSearchExpandController
    private lateinit var detailSearchMotion: PmSearchExpandController
    private lateinit var downloadedController: LocalDownloadedController

    private var primaryMotion: PmAnimatedTextTabs? = null
    private var subMotion: PmAnimatedTextTabs? = null
    private var subSignature: List<Any?>? = null
    private var showingDownloaded: Boolean = false
    private var downloadedSearchOpen: Boolean = false
    private var downloadedSearchQuery: String = ""
    private var syncingPager: Boolean = false
    private var renderingSearch: Boolean = false

    private var lastAllRows: List<LocalSongRow>? = null
    private var lastGroupLibrary: LocalMusicLibrary? = null
    private var lastRefreshing: Set<String> = emptySet()
    private val refreshing = mutableSetOf<String>()
    private val listPositions = mutableMapOf<String, Parcelable>()
    private var pendingPositionPage: String? = null
    private var reauthorizeKey: String? = null
    private var checkingPlayback: Job? = null
    private var groupCoverJob: Job? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var detailAnimator: ValueAnimator? = null
    private var detailLayerShown = false
    private var closingDetail = false
    private val batchGuard = BatchLongPressGuard()
    private val subpageInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val isDetailActive: Boolean
        get() = !showingDownloaded && model.groupKey != null

    private val localPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            if (!showingDownloaded) subMotion?.setProgress(position + positionOffset)
        }

        override fun onPageSelected(position: Int) {
            if (!syncingPager && !showingDownloaded && model.groupKey == null && model.localTab.ordinal != position) {
                model.localTab = LocalMusicTab.entries[position]
                renderPage()
            }
        }
    }

    private val editLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) reloadLocalLibrary()
    }

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        reloadLocalLibrary()
        val imported = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_IMPORTED, 0) ?: 0
        val skipped = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_SKIPPED, 0) ?: 0
        val unavailable = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_UNAVAILABLE, 0) ?: 0
        if (unavailable > 0) {
            PmMessage.warning(this, getString(R.string.local_music_import_partial, imported, skipped, unavailable))
        } else {
            PmMessage.success(this, getString(R.string.local_music_import_done, imported, skipped))
        }
    }

    private val treeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val wanted = reauthorizeKey
        reauthorizeKey = null
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) return@registerForActivityResult
        val tree = try {
            LocalMusicTreeAccess.persistRead(requireContext(), data)
        } catch (_: Exception) {
            PmMessage.warning(this, R.string.local_music_tree_permission_failed)
            return@registerForActivityResult
        }
        val previous = model.library.value.folders.firstOrNull { it.key == wanted }
        if (previous != null && previous.folders.any { it.treeUri == tree }) {
            refreshFolder(previous)
        } else {
            reloadLocalLibrary()
            launchScan(tree.toString())
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentLocalLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        showingDownloaded = savedInstanceState?.getBoolean(STATE_SHOWING_DOWNLOADED) == true
        reauthorizeKey = savedInstanceState?.getString(STATE_REAUTHORIZE)
        model.cloud = false

        covers = LocalCoverLoader(requireContext().applicationContext, viewLifecycleOwner.lifecycleScope)
        allSongsAdapter = LocalMusicAdapter(covers, ::playLocalSong, ::showSongMenu) { openEditLocalMusic(it) }
        detailSongsAdapter = LocalMusicAdapter(covers, ::playLocalSong, ::showSongMenu) { openEditLocalMusic(it) }
        detailLayout = LinearLayoutManager(requireContext())
        binding.detailRecycler.layoutManager = detailLayout
        binding.detailRecycler.adapter = detailSongsAdapter

        setupLocalPager()
        mainSearchMotion = PmSearchExpandController(binding.searchBarLayout)
        detailSearchMotion = PmSearchExpandController(binding.detailSearchBarLayout)

        downloadedController = LocalDownloadedController(
            fragment = this,
            binding = binding,
            viewModel = downloadViewModel,
            repository = downloadRepository,
            repairer = metadataRepairer,
            deletion = deleteDownloadTasksUseCase,
            musicController = musicController,
            listenTogether = listenTogetherManager,
            host = host,
            onStateChanged = { if (showingDownloaded && _binding != null) renderToolbarAndSearch(animateSearch = false) },
        ).apply { setup() }

        observeSongListPlaybackState(musicController, allSongsAdapter)
        observeSongListPlaybackState(musicController, detailSongsAdapter)

        binding.libraryRoot.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.detailStatusBarSpacer.updateLayoutParams { height = insets.top }
        }

        setupPrimaryTabs()
        installControls()
        downloadedController.setActive(showingDownloaded)
        renderPage()
        if (isDetailActive) {
            transitionDetailLayer(show = true, animate = false)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.bottomContentInsetFlow.collect { bottomInset ->
                        applyBottomInset(bottomInset)
                    }
                }
                launch {
                    model.library.collect {
                        if (model.groupKey != null && model.groupsReady && currentGroup() == null && !closingDetail) {
                            model.groupKey = null
                            transitionDetailLayer(show = false, animate = false)
                        }
                        renderPage()
                    }
                }
                launch {
                    model.activeGroup.collectLatest { group ->
                        sorting.current = null
                        sorting.store.observe(SortScope.library(group)).collect { sort ->
                            if (group != model.groupKey) return@collect
                            sorting.current = sort
                            if (model.sort != sort) {
                                model.sort = sort
                                renderPage()
                            }
                        }
                    }
                }
                launch { model.badges.collect { showLocalList() } }
                launch { model.allPage.collect { showLocalList() } }
                launch { model.total.collect { renderSubTabs(); updateLocalEmptyAndLoading() } }
                launch { model.loading.collect { updateLocalEmptyAndLoading() } }
                launch {
                    model.loadFailed.collect { failed ->
                        if (failed) {
                            PmMessage.warning(this@LocalLibraryFragment, R.string.local_music_library_failed)
                            model.acknowledgeLoadFailure()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SHOWING_DOWNLOADED, showingDownloaded)
        outState.putString(STATE_REAUTHORIZE, reauthorizeKey)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        _binding?.detailRecycler?.applyAppearanceFromPrefs()
        if (::localPages.isInitialized) localPages.forEach { it.pageRecycler.applyAppearanceFromPrefs() }
        if (::downloadedController.isInitialized) downloadedController.onResume()
    }

    override fun onPause() {
        dismissPopups()
        if (::downloadedController.isInitialized) downloadedController.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        sorting.dismiss()
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        groupCoverJob?.cancel()
        checkingPlayback?.cancel()
        dismissPopups()
        if (::downloadedController.isInitialized) downloadedController.dispose()
        if (::localPager.isInitialized) {
            localPager.unregisterOnPageChangeCallback(localPageCallback)
            localPager.adapter = null
        }
        if (::localPages.isInitialized) {
            localPages.forEach { it.pageRecycler.adapter = null }
        }
        _binding?.detailRecycler?.adapter = null
        primaryMotion?.dispose()
        subMotion?.dispose()
        if (::mainSearchMotion.isInitialized) mainSearchMotion.dispose()
        if (::detailSearchMotion.isInitialized) detailSearchMotion.dispose()
        _binding = null
        super.onDestroyView()
    }

    fun reloadLocalLibrary() {
        if (::covers.isInitialized) covers.clear()
        model.reload()
    }

    fun dismissPopups() {
        popup?.dismissImmediate()
        popup = null
        if (::downloadedController.isInitialized) downloadedController.dismissPopup()
    }

    fun handleBackPressed(): Boolean {
        if (_binding == null) return false
        if (popup?.isShowing == true || downloadedController.isPopupShowing) {
            dismissPopups()
            return true
        }
        if (showingDownloaded && downloadedController.editing) {
            downloadedController.exitEditing()
            return true
        }
        if (isDetailActive) {
            if (model.searchOpen && binding.detailSearchBarLayout.isVisible) {
                toggleSearch(false)
            } else {
                detailLayout.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
                hideKeyboard()
                dismissPopups()
                transitionDetailLayer(show = false, animate = true) {
                    model.groupKey = null
                    if (_binding != null) renderPage()
                }
            }
            return true
        }
        if (showingDownloaded && downloadedSearchOpen) {
            toggleSearch(false)
            return true
        }
        if (!showingDownloaded && model.searchOpen) {
            toggleSearch(false)
            return true
        }
        return false
    }

    private fun setupLocalPager() {
        localPages = LocalMusicTab.entries.map {
            ItemLocalLibraryPageBinding.inflate(layoutInflater).apply {
                root.isSaveFromParentEnabled = false
                pageRecycler.layoutManager = LinearLayoutManager(requireContext())
                pageRecycler.applyAppearanceFromPrefs()
                pageEmptyPrimaryBtn.setText(R.string.local_music_scan_songs)
                pageEmptyPrimaryBtn.setOnClickListener { launchScan() }
                pageEmptySecondaryBtn.isVisible = true
                pageEmptySecondaryBtn.setText(R.string.local_music_folder_import)
                pageEmptySecondaryBtn.setOnClickListener { chooseFolder() }
            }
        }
        localPages[0].pageRecycler.apply {
            adapter = allSongsAdapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0 || showingDownloaded || model.localTab != LocalMusicTab.ALL || isDetailActive) return
                    val last = (layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                    if (SongListPaging.shouldLoadMore(last, allSongsAdapter.itemCount)) model.loadMore()
                }
            })
        }
        groupAdapters = LocalMusicTab.entries.drop(1).associateWith { tab ->
            LocalMusicGroupAdapter(covers, { group ->
                if (!showingDownloaded && model.localTab == tab) openGroup(group)
            }, ::showFolderMenu).also { localPages[tab.ordinal].pageRecycler.adapter = it }
        }
        localPager = ViewPager2(requireContext()).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(localPages.map { it.root })
            offscreenPageLimit = 1
            binding.contentHost.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
        }
        localPager.setCurrentItem(model.localTab.ordinal, false)
        localPager.registerOnPageChangeCallback(localPageCallback)
    }

    private fun setupPrimaryTabs() = with(binding) {
        primaryTabs.removeAllViews()
        val localLabel = addTab(primaryTabs, getString(R.string.local_main_tab_local), primary = true) {
            if (showingDownloaded) switchPrimaryTab(toDownloaded = false)
        }
        val downloadedLabel = addTab(primaryTabs, getString(R.string.local_main_tab_downloaded), primary = true) {
            if (!showingDownloaded) switchPrimaryTab(toDownloaded = true)
        }
        primaryMotion = createTabMotion(primaryTabs, listOf(localLabel, downloadedLabel), primary = true).also {
            it.setProgress(if (showingDownloaded) 1f else 0f)
        }
    }

    private fun switchPrimaryTab(toDownloaded: Boolean) {
        hideKeyboard()
        dismissPopups()
        showingDownloaded = toDownloaded
        primaryMotion?.animateTo(if (toDownloaded) 1 else 0)
        if (toDownloaded && isDetailActive) {
            model.groupKey = null
            transitionDetailLayer(show = false, animate = false)
        }
        downloadedController.setActive(toDownloaded)
        localPager.isVisible = !toDownloaded
        renderPage()
    }

    private fun installControls() = with(binding) {
        AnchoredPressHelper.attach(reconnectPill, pressedScale = 0.94f, pressedAlpha = 0.80f)
        AnchoredPressHelper.attach(moreButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(detailBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(playAllArea, pressedScale = 0.96f, pressedAlpha = 0.82f)
        AnchoredPressHelper.attach(detailPlayAllArea, pressedScale = 0.96f, pressedAlpha = 0.82f)
        listOf(searchToggleButton, sortButton, batchButton, detailSearchButton, detailSortButton, detailBatchButton).forEach { btn ->
            AnchoredPressHelper.attach(btn, pressedScale = 0.90f, pressedAlpha = 0.78f)
        }

        reconnectPill.setOnClickListener { host.requestReconnect() }
        moreButton.setOnClickListener { showPageMenu() }
        playAllArea.setOnClickListener {
            if (showingDownloaded) downloadedController.playAll() else playLocalSong(null)
        }
        sortButton.setOnClickListener { anchor ->
            if (showingDownloaded) downloadedController.showSortPicker(anchor)
            else sorting.show(anchor) { model.fullOrder(currentGroup()) }
        }
        batchButton.setOnClickListener {
            if (showingDownloaded) downloadedController.enterEditing()
            else openEditLocalMusic()
        }
        searchToggleButton.setOnClickListener {
            val open = if (showingDownloaded) !downloadedSearchOpen else !model.searchOpen
            toggleSearch(open)
        }
        searchCancelText.setOnClickListener { toggleSearch(false) }
        searchClearButton.setOnClickListener {
            searchInput.text?.clear()
            searchInput.requestFocus()
        }
        searchInput.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            searchClearButton.isVisible = text.isNotEmpty()
            if (renderingSearch) return@doAfterTextChanged
            if (showingDownloaded) {
                downloadedSearchQuery = text
                downloadedController.setSearchQuery(text)
            } else if (!isDetailActive) {
                model.search = text
                (localPages[model.localTab.ordinal].pageRecycler.layoutManager as LinearLayoutManager).scrollToPosition(0)
                showLocalList()
            }
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) hideKeyboard()
            actionId == EditorInfo.IME_ACTION_SEARCH
        }

        detailBackButton.setOnClickListener { handleBackPressed() }
        detailPlayAllArea.setOnClickListener { playLocalSong(null) }
        detailSortButton.setOnClickListener { sorting.show(it) { model.fullOrder(currentGroup()) } }
        detailBatchButton.setOnClickListener { openEditLocalMusic() }
        detailSearchButton.setOnClickListener { toggleSearch(!model.searchOpen) }
        detailSearchCancelText.setOnClickListener { toggleSearch(false) }
        detailSearchClearButton.setOnClickListener {
            detailSearchInput.text?.clear()
            detailSearchInput.requestFocus()
        }
        detailSearchInput.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            detailSearchClearButton.isVisible = text.isNotEmpty()
            if (!renderingSearch && isDetailActive) {
                model.search = text
                detailLayout.scrollToPosition(0)
                showLocalList()
            }
        }
        detailSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) hideKeyboard()
            actionId == EditorInfo.IME_ACTION_SEARCH
        }
        detailGroupRefresh.setOnClickListener { currentGroup()?.let(::refreshFolder) }
    }

    private fun renderPage(animateSearch: Boolean = false) = with(binding) {
        val group = if (showingDownloaded) null else currentGroup()
        val detail = group != null
        localPager.isVisible = !showingDownloaded
        localSubTabsScroll.isVisible = !showingDownloaded
        if (!showingDownloaded) {
            syncingPager = true
            try {
                if (localPager.currentItem != model.localTab.ordinal) {
                    localPager.setCurrentItem(model.localTab.ordinal, false)
                }
            } finally {
                syncingPager = false
            }
            renderSubTabs()
            showLocalList()
        }
        renderToolbarAndSearch(animateSearch)

        if (detail && !closingDetail) {
            detailTitle.text = groupTitle(group)
            detailGroupInfo.isVisible = true
            renderGroupInfo(group)
            detailTools.isVisible = true
            detailBatchButton.isEnabled = group.tracks.isNotEmpty()
            detailBatchButton.alpha = if (detailBatchButton.isEnabled) 1f else 0.42f
            val detailSearchOpen = model.searchOpen
            detailSearchButton.imageTintList = ColorStateList.valueOf(
                requireContext().getColor(if (detailSearchOpen) R.color.search_brand else R.color.search_text_secondary),
            )
            detailSortButton.imageTintList = ColorStateList.valueOf(
                requireContext().getColor(if (model.sort.mode != LibrarySortMode.DEFAULT) R.color.search_brand else R.color.search_text_secondary),
            )
            detailSearchMotion.show(detailSearchOpen, animateSearch)
            if (detailSearchOpen && detailSearchInput.text.toString() != model.search) {
                renderingSearch = true
                detailSearchInput.setText(model.search)
                detailSearchInput.setSelection(detailSearchInput.length())
                renderingSearch = false
            }
            detailSearchClearButton.isVisible = detailSearchOpen && model.search.isNotEmpty()
        }
    }

    private fun renderToolbarAndSearch(animateSearch: Boolean) = with(binding) {
        val showToolbar = showingDownloaded || model.localTab == LocalMusicTab.ALL
        listToolbar.isVisible = showToolbar && !(showingDownloaded && downloadedController.editing)

        val count = if (showingDownloaded) downloadedController.visibleCount else model.allPage.value.rows.size
        toolbarCount.text = getString(R.string.local_music_count, count)
        playAllArea.isEnabled = count > 0
        playAllArea.alpha = if (count > 0) 1f else 0.45f

        val batchEnabled = if (showingDownloaded) downloadedController.totalAvailableCount > 0 else model.allLibraryAvailable
        batchButton.isEnabled = batchEnabled
        batchButton.alpha = if (batchEnabled) 1f else 0.42f

        val searchOpen = if (showingDownloaded) downloadedSearchOpen else (!isDetailActive && showToolbar && model.searchOpen)
        val searchQuery = if (showingDownloaded) downloadedSearchQuery else model.search
        searchInput.setHint(
            if (showingDownloaded) R.string.local_main_downloaded_search_hint else R.string.local_music_search_hint,
        )
        searchToggleButton.imageTintList = ColorStateList.valueOf(
            requireContext().getColor(if (searchOpen) R.color.search_brand else R.color.search_text_secondary),
        )
        val sortActive = if (showingDownloaded) {
            downloadedController.sortMode != LocalDownloadedSortMode.DEFAULT
        } else {
            model.sort.mode != LibrarySortMode.DEFAULT
        }
        sortButton.imageTintList = ColorStateList.valueOf(
            requireContext().getColor(if (sortActive) R.color.search_brand else R.color.search_text_secondary),
        )

        val showInlineSearch = showToolbar && searchOpen && !(showingDownloaded && downloadedController.editing)
        mainSearchMotion.show(showInlineSearch, animateSearch && !isDetailActive)
        if (showInlineSearch && searchInput.text.toString() != searchQuery) {
            renderingSearch = true
            searchInput.setText(searchQuery)
            searchInput.setSelection(searchInput.length())
            renderingSearch = false
        }
        searchClearButton.isVisible = showInlineSearch && searchQuery.isNotEmpty()
    }

    private fun renderSubTabs() = with(binding) {
        if (showingDownloaded) return
        val counts = LocalMusicTab.entries.map { tab ->
            if (tab == LocalMusicTab.ALL) model.total.value
            else model.library.value.groups(tab).size.takeIf { model.groupsReady }
        }
        val signature: List<Any?> = counts
        if (signature != subSignature) {
            subMotion?.dispose()
            localSubTabs.removeAllViews()
            val titles = listOf(
                R.string.local_music_tab_all,
                R.string.local_music_tab_artists,
                R.string.local_music_tab_albums,
                R.string.local_music_tab_folders,
            )
            val labels = LocalMusicTab.entries.mapIndexed { index, _ ->
                addTab(localSubTabs, getString(titles[index]), primary = false, count = counts[index]) {
                    localPager.setCurrentItem(index, true)
                }
            }
            subMotion = createTabMotion(localSubTabs, labels, primary = false).also {
                it.setProgress(model.localTab.ordinal.toFloat())
            }
            subSignature = signature
        } else if (localPager.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
            subMotion?.setProgress(model.localTab.ordinal.toFloat())
        }
    }

    private fun showLocalList() {
        if (_binding == null || showingDownloaded) return
        model.ensureAllPage()
        model.ensureGroups()
        val library = model.library.value
        val allRows = model.allPage.value.rows
        if (lastAllRows !== allRows) {
            lastAllRows = allRows
            allSongsAdapter.submitList(allRows)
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
        val group = currentGroup()
        if (group != null && !closingDetail) {
            val page = pageKey()
            val badges = model.badges.value
            val rows = model.visibleTracks(group).map { LocalSongRow(it, badges[it.song.id]) }
            detailSongsAdapter.submitList(rows) {
                if (_binding != null && page == pageKey() && pendingPositionPage == page) {
                    pendingPositionPage = null
                    val pos = listPositions[page]
                    if (pos == null) detailLayout.scrollToPosition(0) else detailLayout.onRestoreInstanceState(pos)
                }
            }
            binding.detailEmpty.isVisible = rows.isEmpty() && !(model.loading.value && !model.groupsReady)
            binding.detailEmpty.stateKind = if (model.searchOpen && model.search.isNotBlank()) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
            binding.detailEmpty.text = getString(
                if (model.searchOpen && model.search.isNotBlank()) R.string.local_music_no_matches else R.string.local_music_group_empty,
            )
            binding.detailRecycler.isVisible = rows.isNotEmpty()
            binding.detailLoading.isVisible = model.loading.value && !model.groupsReady
            binding.detailPlayAllArea.isEnabled = rows.isNotEmpty()
            binding.detailPlayAllArea.alpha = if (rows.isNotEmpty()) 1f else 0.45f
        }
        updateLocalEmptyAndLoading()
    }

    private fun updateLocalEmptyAndLoading() {
        if (_binding == null || showingDownloaded) return
        val loading = model.loading.value && !model.groupsReady
        localPages.forEachIndexed { index, page ->
            val tab = LocalMusicTab.entries[index]
            val all = tab == LocalMusicTab.ALL
            val count = if (all) model.allPage.value.rows.size else model.library.value.groups(tab).size
            val pageLoading = if (all) model.allPage.value.loading else loading
            page.pageRecycler.isVisible = count > 0
            page.pageLoading.isVisible = pageLoading
            page.pageEmpty.isVisible = count == 0 && !pageLoading
            val isSearch = all && !isDetailActive && model.searchOpen && model.search.isNotBlank()
            page.pageEmptyIllustration.stateKind = if (isSearch) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
            page.pageEmptyTitle.setText(if (isSearch) R.string.local_music_no_matches else R.string.local_music_empty)
            val emptyLibrary = model.total.value == 0 && !isSearch
            page.pageEmptyHint.isVisible = emptyLibrary
            page.pageEmptyHint.setText(R.string.local_main_local_empty_hint)
            page.pageEmptyActions.isVisible = emptyLibrary
        }
        renderToolbarAndSearch(animateSearch = false)
    }

    private fun openGroup(group: LocalMusicGroup) {
        hideKeyboard()
        dismissPopups()
        closingDetail = false
        model.groupKey = group.key
        model.search = ""
        model.searchOpen = false
        pendingPositionPage = pageKey()
        renderPage()
        transitionDetailLayer(show = true, animate = true)
    }

    private fun renderGroupInfo(group: LocalMusicGroup) = with(binding) {
        detailGroupPath.text = group.subtitle
        detailGroupPath.isVisible = !group.subtitle.isNullOrBlank()
        val running = group.key in refreshing
        detailGroupCount.text = if (running) {
            getString(R.string.local_music_folder_refreshing)
        } else {
            getString(R.string.local_music_group_summary, group.tracks.size)
        }
        detailGroupRefresh.isVisible = group.folders.isNotEmpty()
        detailGroupRefresh.isEnabled = !running
        detailGroupRefresh.alpha = if (running) 0.42f else 1f
        groupCoverJob?.cancel()
        if (model.localTab == LocalMusicTab.FOLDERS) {
            detailGroupCover.setBackgroundResource(R.drawable.bg_pm_local_music_gradient_pill)
            detailGroupCover.scaleType = android.widget.ImageView.ScaleType.CENTER
            detailGroupCover.setImageResource(R.drawable.ic_local_music_folder)
        } else {
            detailGroupCover.background = null
            detailGroupCover.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            groupCoverJob = covers.bind(detailGroupCover, group.tracks.first().reference)
        }
    }

    private fun transitionDetailLayer(show: Boolean, animate: Boolean, onClosed: (() -> Unit)? = null) {
        with(binding) {
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        val reduceMotion = !animate || AnchoredMenuMotion.isReduceMotionEnabled(requireContext())
        if (show) {
            closingDetail = false
            val wasVisible = detailLayerShown && detailLayer.isVisible
            detailLayerShown = true
            detailLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                detailLayer.translationX = 0f
                mainLayer.visibility = View.INVISIBLE
                return@with
            }
            mainLayer.visibility = View.VISIBLE
            val startAnim: () -> Unit = {
                val width = libraryRoot.width.coerceAtLeast(1).toFloat()
                val startX = if (wasVisible) detailLayer.translationX else width
                detailLayer.translationX = startX
                detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 280L
                    interpolator = subpageInterpolator
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        detailLayer.translationX = startX * (1f - f)
                        mainLayer.translationX = -width * 0.22f * f
                        mainLayer.alpha = 1f - 0.08f * f
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: Animator) { cancelled = true }
                        override fun onAnimationEnd(animation: Animator) {
                            detailAnimator = null
                            if (!cancelled && _binding != null && detailLayerShown && !closingDetail) {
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
            if (libraryRoot.width > 0) startAnim() else detailLayer.doOnPreDraw { startAnim() }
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
            val width = libraryRoot.width.coerceAtLeast(1).toFloat()
            val startX = detailLayer.translationX
            val startMainX = if (mainLayer.translationX == 0f) -width * 0.22f else mainLayer.translationX
            detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240L
                interpolator = subpageInterpolator
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    detailLayer.translationX = startX + (width - startX) * f
                    mainLayer.translationX = startMainX * (1f - f)
                    mainLayer.alpha = 0.92f + 0.08f * f
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        detailAnimator = null
                        if (!cancelled && _binding != null) finishCloseDetail(onClosed)
                    }
                })
                start()
            }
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

    private fun toggleSearch(open: Boolean) {
        if (showingDownloaded) {
            downloadedSearchOpen = open
            if (!open) {
                downloadedSearchQuery = ""
                downloadedController.setSearchQuery("")
                hideKeyboard()
            }
            renderToolbarAndSearch(animateSearch = true)
            if (open) PmImeActions.showPost(binding.searchInput)
        } else {
            model.searchOpen = open
            if (!open) {
                model.search = ""
                hideKeyboard()
            }
            renderPage(animateSearch = true)
            if (open) {
                PmImeActions.showPost(if (isDetailActive) binding.detailSearchInput else binding.searchInput)
            }
        }
    }

    private fun showPageMenu() {
        val items = listOf(
            PmAnchoredMenuItem(getString(R.string.local_music_folder_import), iconRes = R.drawable.ic_local_music_folder) {
                chooseFolder()
            },
            PmAnchoredMenuItem(getString(R.string.local_music_scan_songs), iconRes = R.drawable.ic_scan_qrcode_24) {
                launchScan()
            },
            PmAnchoredMenuItem(getString(R.string.local_music_edit_list), iconRes = R.drawable.ic_edit_24) {
                if (showingDownloaded) downloadedController.enterEditing() else openEditLocalMusic()
            },
        )
        popup = PmAnchoredMenu.show(binding.moreButton, items)
    }

    private fun showFolderMenu(anchor: View, group: LocalMusicGroup) {
        popup = PmAnchoredMenu.show(
            anchor,
            listOf(
                PmAnchoredMenuItem(getString(R.string.local_music_folder_refresh), iconRes = R.drawable.ic_restart_24) {
                    refreshFolder(group)
                },
                PmAnchoredMenuItem(getString(R.string.local_music_folder_remove), iconRes = R.drawable.ic_delete_24, danger = true) {
                    confirmRemove(group)
                },
            ),
        )
    }

    private fun refreshFolder(group: LocalMusicGroup) {
        val folder = group.folders.firstOrNull { LocalMusicTreeAccess.hasRead(requireContext(), it.treeUri) }
        if (folder == null) {
            val root = group.folders.firstOrNull()?.path?.substringBefore('/').orEmpty()
            PmMinimalDialog.Builder(requireContext())
                .setTitle(getString(R.string.local_music_folder_refresh))
                .setMessage(getString(R.string.local_music_tree_reauthorize, root))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.local_music_folder_import)) { chooseFolder(group.key) }
                .show()
            return
        }
        if (!refreshing.add(group.key)) return
        renderPage()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { songStore.refreshFolder(folder) }
                reloadLocalLibrary()
                if (isAdded) PmMessage.success(this@LocalLibraryFragment, getString(R.string.local_music_folder_refreshed, result.importedCount))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isAdded) PmMessage.warning(this@LocalLibraryFragment, R.string.local_music_tree_unavailable)
            } finally {
                refreshing.remove(group.key)
                if (_binding != null) renderPage()
            }
        }
    }

    private fun confirmRemove(group: LocalMusicGroup) {
        val folder = group.folders.firstOrNull() ?: return
        PmMinimalDialog.Builder(requireContext())
            .setTitle(getString(R.string.local_music_folder_remove))
            .setMessage(getString(R.string.local_music_folder_remove_message, groupTitle(group)))
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.local_music_folder_remove), requireContext().getColor(R.color.red)) {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { songStore.removeFolder(folder) }
                        reloadLocalLibrary()
                        if (isAdded) PmMessage.success(this@LocalLibraryFragment, R.string.local_music_folder_removed)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (isAdded) PmMessage.error(this@LocalLibraryFragment, R.string.local_music_library_failed)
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
        AppActivityTransitions.launchDrawerPage(
            requireActivity(),
            scanLauncher,
            Intent(requireContext(), LocalMusicScanActivity::class.java).apply {
                if (tree != null) putExtra(LocalMusicScanActivity.EXTRA_TREE, tree)
            },
        )
    }

    private fun openEditLocalMusic(initialSong: SongInfo? = null) {
        if (!isAdded) return
        if (initialSong != null && !batchGuard.acquire()) return
        AppActivityTransitions.launchDrawerPage(
            requireActivity(),
            editLauncher,
            Intent(requireContext(), LocalMusicEditActivity::class.java).apply {
                putExtra(LocalMusicEditActivity.EXTRA_INITIAL_SONG_ID, initialSong?.id)
                putExtra(LocalMusicEditActivity.EXTRA_GROUP_KEY, currentGroup()?.key)
            },
        )
    }

    private fun showSongMenu(anchor: View, song: SongInfo) {
        popup = SongMoreMenu.showAnchored(
            anchor = anchor,
            activity = requireActivity(),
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

    private fun playLocalSong(song: SongInfo?) {
        val page = pageKey()
        val group = currentGroup()
        val requested = song?.id
        checkingPlayback?.cancel()
        checkingPlayback = viewLifecycleOwner.lifecycleScope.launch {
            val appCtx = requireContext().applicationContext
            val tracks = try {
                model.playbackTracks(group)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isAdded) PmMessage.warning(this@LocalLibraryFragment, R.string.local_music_library_failed)
                return@launch
            }
            val index = withContext(Dispatchers.IO) {
                tracks.indexOfFirst { track ->
                    (requested == null || requested == track.song.id) &&
                        runCatching { DownloadReadAccess.openInput(appCtx, track.reference).close() }.isSuccess
                }
            }
            if (!isAdded || page != pageKey()) return@launch
            if (index < 0) {
                PmMessage.warning(this@LocalLibraryFragment, R.string.local_music_track_unavailable)
                return@launch
            }
            val selected = tracks[index]
            val art = covers.cover(selected.reference)
            val queue = withContext(Dispatchers.Default) {
                tracks.map { if (it === selected) it.song.copy(embeddedCoverArt = art) else it.song }
            }
            if (!isAdded || page != pageKey()) return@launch
            musicController.setPlayListLazy(queue, startIndex = index, sourceId = "local_music")
        }
    }

    private fun applyBottomInset(bottomInsetPx: Int) {
        if (_binding == null) return
        binding.detailRecycler.updatePadding(bottom = bottomInsetPx)
        if (::localPages.isInitialized) localPages.forEach { it.pageRecycler.updatePadding(bottom = bottomInsetPx) }
        if (::downloadedController.isInitialized) downloadedController.applyBottomPadding(bottomInsetPx)
    }

    private fun currentGroup(): LocalMusicGroup? =
        model.library.value.groups(model.localTab).firstOrNull { it.key == model.groupKey }

    private fun groupTitle(group: LocalMusicGroup): String = groupTitleFor(model.localTab, group)

    private fun groupTitleFor(tab: LocalMusicTab, group: LocalMusicGroup): String = group.title.ifBlank {
        getString(
            when (tab) {
                LocalMusicTab.ARTISTS -> R.string.local_music_scan_unknown_artist
                LocalMusicTab.ALBUMS -> R.string.local_music_unknown_album
                else -> R.string.local_music_unknown_folder
            },
        )
    }

    private fun pageKey(): String = model.groupKey ?: model.localTab.name

    private fun hideKeyboard() {
        val target = activity?.currentFocus ?: if (isDetailActive) _binding?.detailSearchInput else _binding?.searchInput
        if (target != null) PmImeActions.hide(target, clearFocus = true)
    }

    private fun createTabMotion(parent: LinearLayout, labels: List<TextView>, primary: Boolean) =
        PmAnimatedTextTabs(
            parent,
            labels.map { it.parent as View },
            labels,
            requireContext().getColor(R.color.search_text_primary),
            requireContext().getColor(R.color.search_text_secondary),
            if (primary) 16.5f / 20f else 14f / 15f,
            dp(if (primary) 20 else 16),
            dp(3),
            dp(3),
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF38BDF8.toInt(), requireContext().getColor(R.color.blue_selected)),
            ).apply { cornerRadius = dp(2).toFloat() },
            updateWeight = true,
        )

    private fun addTab(
        parent: LinearLayout,
        title: String,
        primary: Boolean,
        count: Int? = null,
        onSelect: () -> Unit,
    ): TextView {
        val container = FrameLayout(requireContext()).apply {
            minimumWidth = dp(if (primary) 52 else 48)
            isFocusable = true
            isClickable = true
            setOnClickListener { onSelect() }
            AnchoredPressHelper.attach(this, pressedScale = 0.95f, pressedAlpha = 0.80f)
        }
        val label = TextView(requireContext()).apply {
            gravity = Gravity.CENTER
            textSize = if (primary) 20f else 15f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(requireContext().getColor(R.color.search_text_primary))
            setPadding(dp(if (primary) 5 else 9), 0, dp(if (primary) 5 else 9), dp(4))
            text = if (count == null) title else SpannableString(title + getString(R.string.local_music_count, count)).apply {
                setSpan(RelativeSizeSpan(0.73f), title.length, length, 0)
                setSpan(ForegroundColorSpan(requireContext().getColor(R.color.search_text_secondary)), title.length, length, 0)
            }
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        label.minWidth = label.measuredWidth
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        parent.addView(container, LinearLayout.LayoutParams(-2, -1).apply { if (primary) marginEnd = dp(8) })
        return label
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value + 0.5f).toInt()

    private companion object {
        const val STATE_SHOWING_DOWNLOADED = "local_lib_showing_downloaded"
        const val STATE_REAUTHORIZE = "local_lib_reauthorize"
    }
}
