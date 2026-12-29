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
import android.view.inputmethod.EditorInfo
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
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.databinding.ItemLocalCloudPageBinding
import cn.partialy.pm.databinding.ItemLocalMusicPageBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.adapters.LocalGroupRow
import cn.partialy.pm.ui.local.adapters.LocalMusicAdapter
import cn.partialy.pm.ui.local.adapters.LocalMusicGroupAdapter
import cn.partialy.pm.ui.local.adapters.LocalSongRow
import cn.partialy.pm.ui.local.cloud.LocalCloudBatchController
import cn.partialy.pm.ui.local.cloud.LocalCloudPageController
import cn.partialy.pm.ui.local.cloud.LocalCloudUploadQueueController
import cn.partialy.pm.ui.local.cloud.PersonalCloudUploadManager
import cn.partialy.pm.ui.local.cloud.PersonalCloudViewModel
import cn.partialy.pm.ui.local.viewModels.LocalMusicGroup
import cn.partialy.pm.ui.local.viewModels.LocalMusicTab
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.SortScope
import kotlinx.coroutines.flow.collectLatest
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
class LocalMusicActivity : BaseDownloadActivity() {
    @Inject lateinit var songStore: LocalSongStore
    @Inject lateinit var localLibrary: LocalMusicLibrarySource
    @Inject lateinit var mediaMatchScheduler: cn.partialy.pm.localmedia.LocalMediaMatchScheduler
    @Inject lateinit var mediaMatchTasks: cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
    @Inject lateinit var playlists: PlaylistCollectionManager
    @Inject lateinit var cloudUploadManager: PersonalCloudUploadManager

    private lateinit var binding: ActivityLocalMusicBinding
    private val sorting by lazy { LibrarySortController(this) }
    private val model: LocalMusicViewModel by viewModels()
    private val cloudModel: PersonalCloudViewModel by viewModels()
    private lateinit var covers: LocalCoverLoader
    private lateinit var songs: LocalMusicAdapter
    private lateinit var allSongs: LocalMusicAdapter
    private lateinit var detailLayout: LinearLayoutManager
    private lateinit var localPager: ViewPager2
    private lateinit var cloudPager: ViewPager2
    private lateinit var localPages: List<ItemLocalMusicPageBinding>
    private lateinit var cloudPages: List<ItemLocalCloudPageBinding>
    private lateinit var cloudControllers: List<LocalCloudPageController>
    private lateinit var uploadQueueController: LocalCloudUploadQueueController
    private lateinit var cloudBatchController: LocalCloudBatchController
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
    private var statusBarTop = 0
    private var navigationBarBottom = 0

    // 二级子页滑入/滑出状态（同 Activity 内双层过渡）
    private var detailAnimator: ValueAnimator? = null
    private var primarySwitchAnimator: ValueAnimator? = null
    private var detailLayerShown = false
    private var closingDetail = false
    private var activeOverlay: OverlayPage = OverlayPage.NONE
    private var pendingUploadPlatform: PersonalCloudPlatform = PersonalCloudPlatform.KG
    private val subpageInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private enum class OverlayPage { NONE, UPLOAD_QUEUE, CLOUD_BATCH }

    private val isDetailActive: Boolean
        get() = !model.cloud && model.groupKey != null && activeOverlay == OverlayPage.NONE

    private val listLayout: LinearLayoutManager
        get() = when {
            isDetailActive -> detailLayout
            model.cloud -> cloudPages[model.cloudPlatform].cloudRecyclerView.layoutManager as LinearLayoutManager
            else -> localPages[model.localTab.ordinal].localSongs.layoutManager as LinearLayoutManager
        }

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
            if (!syncingPager && model.cloud && model.cloudPlatform != position) {
                navigate { model.cloudPlatform = position }
            }
        }
    }
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var songMenuJob: Job? = null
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
    private val cloudLoginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val platform = currentCloudPlatform()
        if (model.cloud) cloudModel.ensureLoaded(platform)
    }
    private val cloudFilePickerLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD || uris.isNullOrEmpty()) return@registerForActivityResult
        val platform = pendingUploadPlatform
        lifecycleScope.launch {
            val count = cloudUploadManager.enqueueDocumentUris(platform, uris)
            if (count > 0) {
                openUploadQueueOverlay(preferActiveTab = true)
                PmMessage.success(this@LocalMusicActivity, getString(R.string.personal_cloud_upload_enqueued, count, platform.name))
            } else {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_tree_unavailable)
            }
        }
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
        super.onCreate(savedInstanceState)
        binding = ActivityLocalMusicBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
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
        setupCloudOverlays()
        mainSearchMotion = PmSearchExpandController(binding.localSearchBarLayout)
        detailSearchMotion = PmSearchExpandController(binding.detailSearchBarLayout)
        observeSongListPlaybackState(musicController, songs)
        observeSongListPlaybackState(musicController, allSongs)
        cloudControllers.forEach { observeSongListPlaybackState(musicController, it.playbackTarget) }
        miniPlayer = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalMusicActivity)
        }
        binding.localMusicRoot.applySystemBarsInsets(protectIme = true) { insets ->
            binding.localMusicStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.detailStatusBarSpacer.updateLayoutParams { height = insets.top }
            statusBarTop = insets.top
            cloudBatchController.applyInsets(insets.top, insets.bottom)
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
                launch { cloudModel.stateFlow(PersonalCloudPlatform.KG).collect { cloudControllers[0].render(it) } }
                launch { cloudModel.stateFlow(PersonalCloudPlatform.WY).collect { cloudControllers[1].render(it) } }
                launch { cloudModel.uploadTasks.collect { uploadQueueController.updateTasks(it) } }
                launch { cloudModel.uploadActiveCount.collect { renderUploadQueueBadge(it) } }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("reauthorize", reauthorizeKey)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        model.refreshDownloads()
        binding.localSongs.applyAppearanceFromPrefs()
        localPages.forEach { it.localSongs.applyAppearanceFromPrefs() }
        uploadQueueController.applyAppearanceFromPrefs()
        cloudBatchController.applyAppearanceFromPrefs()
    }

    private fun setupLibraryPagers() {
        fun page() = ItemLocalMusicPageBinding.inflate(layoutInflater).apply {
            root.isSaveFromParentEnabled = false
            localSongs.layoutManager = LinearLayoutManager(this@LocalMusicActivity)
        }
        fun cloudPage(platform: PersonalCloudPlatform): Pair<ItemLocalCloudPageBinding, LocalCloudPageController> {
            val pageBinding = ItemLocalCloudPageBinding.inflate(layoutInflater).apply {
                root.isSaveFromParentEnabled = false
            }
            val controller = LocalCloudPageController(
                activity = this@LocalMusicActivity,
                platform = platform,
                binding = pageBinding,
                onLoginClick = ::launchCloudLogin,
                onRefresh = { p -> cloudModel.refresh(p) },
                onLoadMore = { p -> cloudModel.loadMore(p) },
                onPlayAll = { _, list -> playCloudTracks(list, 0) },
                onPlayTrack = { _, list, track ->
                    val idx = list.indexOfFirst { it.stableKey == track.stableKey }.coerceAtLeast(0)
                    playCloudTracks(list, idx)
                },
                onTrackMore = ::showCloudTrackMenu,
                onSearchToggle = { p, open -> cloudModel.toggleSearch(p, open) },
                onSearchQueryChange = { p, q -> cloudModel.setSearchQuery(p, q) },
                onSortSelected = { p, sort -> cloudModel.setSortOrder(p, sort) },
                onBatchManageClick = { p, list, initialKey -> openCloudBatchOverlay(p, list, initialKey) },
                onUploadFromLocalClick = ::openUploadLocalPicker,
                onUploadFromFilesClick = ::openUploadFilePicker,
            )
            return pageBinding to controller
        }
        localPages = LocalMusicTab.entries.map { page() }
        val builtCloud = listOf(cloudPage(PersonalCloudPlatform.KG), cloudPage(PersonalCloudPlatform.WY))
        cloudPages = builtCloud.map { it.first }
        cloudControllers = builtCloud.map { it.second }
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
        fun pager(roots: List<View>) = ViewPager2(this).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(roots)
            offscreenPageLimit = 1
            binding.localContent.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
        }
        localPager = pager(localPages.map { it.root })
        cloudPager = pager(cloudPages.map { it.root })
        localPager.setCurrentItem(model.localTab.ordinal, false)
        cloudPager.setCurrentItem(model.cloudPlatform, false)
        localPager.registerOnPageChangeCallback(localPageCallback)
        cloudPager.registerOnPageChangeCallback(cloudPageCallback)
    }

    private fun setupCloudOverlays() {
        uploadQueueController = LocalCloudUploadQueueController(
            activity = this,
            binding = binding.uploadQueueLayer,
            uploadManager = cloudUploadManager,
            coverLoader = covers,
            onBack = { closeOverlayLayer() },
            onViewInCloud = { platform ->
                closeOverlayLayer {
                    navigate {
                        model.cloud = true
                        model.cloudPlatform = platform.ordinal
                    }
                }
            },
        )
        cloudBatchController = LocalCloudBatchController(
            activity = this,
            scope = lifecycleScope,
            binding = binding.cloudBatchLayer,
            coverLoader = covers,
            musicController = musicController,
            playlistCollectionManager = playlists,
            onBack = { closeOverlayLayer() },
            onConfirmUploadLocal = { platform, picked ->
                val count = cloudUploadManager.enqueueLocalTracks(platform, picked)
                if (count > 0) {
                    openUploadQueueOverlay(preferActiveTab = true)
                    PmMessage.success(this, getString(R.string.personal_cloud_upload_enqueued, count, platform.name))
                }
            },
            onConfirmDeleteCloud = { platform, picked ->
                val result = cloudModel.deleteTracks(platform, picked)
                result.onSuccess { del ->
                    if (del.failedCount > 0) {
                        PmMessage.warning(this, getString(R.string.personal_cloud_delete_partial, del.succeededKeys.size, del.failedCount))
                    } else {
                        PmMessage.success(this, getString(R.string.personal_cloud_delete_done, del.succeededKeys.size))
                    }
                    closeOverlayLayer()
                }.onFailure { err ->
                    PmMessage.error(this, err.message ?: getString(R.string.personal_cloud_delete_failed))
                }
            },
        )
    }

    private fun installControls() = with(binding) {
        // 统一去涟漪 + 极轻弹簧按压反馈（2A）
        AnchoredPressHelper.attach(localBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(uploadQueueButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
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
        uploadQueueEntry.isVisible = ReleaseFeatures.PERSONAL_CLOUD_UPLOAD
        uploadQueueButton.setOnClickListener { openUploadQueueOverlay(preferActiveTab = null) }
        localMoreButton.setOnClickListener { showPageMenu() }
        playAllArea.setOnClickListener { playSong(null) }
        localSort.setOnClickListener { showSort(it) }
        localBatch.setOnClickListener { openEditLocalMusic() }
        search.setOnClickListener { toggleSearch(!model.searchOpen) }
        localSearchCancelText.setOnClickListener { toggleSearch(false) }
        localSearchClearButton.setOnClickListener {
            localSearchInput.text?.clear()
            localSearchInput.requestFocus()
        }
        localSearchInput.doAfterTextChanged {
            val text = it?.toString().orEmpty()
            localSearchClearButton.isVisible = text.isNotEmpty()
            if (!renderingSearch && !isDetailActive) {
                model.search = text
                listLayout.scrollToPosition(0)
                showList()
            }
        }
        localSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }

        // 详情子页事件
        detailBackButton.setOnClickListener { goBack() }
        detailMoreButton.isVisible = ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH
        detailMoreButton.setOnClickListener { showMediaMatchMenu(it) }
        detailPlayAllArea.setOnClickListener { playSong(null) }
        detailSort.setOnClickListener { showSort(it) }
        detailBatch.setOnClickListener { openEditLocalMusic() }
        detailSearch.setOnClickListener { toggleSearch(!model.searchOpen) }
        detailSearchCancelText.setOnClickListener { toggleSearch(false) }
        detailSearchClearButton.setOnClickListener {
            detailSearchInput.text?.clear()
            detailSearchInput.requestFocus()
        }
        detailSearchInput.doAfterTextChanged {
            val text = it?.toString().orEmpty()
            detailSearchClearButton.isVisible = text.isNotEmpty()
            if (!renderingSearch && isDetailActive) {
                model.search = text
                detailLayout.scrollToPosition(0)
                showList()
            }
        }
        detailSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }
        groupRefresh.setOnClickListener { currentGroup()?.let(::refreshFolder) }
    }

    private fun renderPage(animateSearch: Boolean = false) = with(binding) {
        val group = if (model.cloud) null else currentGroup()
        val detail = group != null

        // 主层状态（始终保持渲染完整，供子页滑出时无缝透出）
        val primaryChanged = primarySelection != null && primarySelection != if (model.cloud) 1 else 0
        if (!primaryChanged && primarySwitchAnimator == null) {
            localPager.isVisible = !model.cloud
            cloudPager.isVisible = model.cloud
        }
        cloudModel.onPlatformVisible(if (model.cloud) currentCloudPlatform() else null)
        syncingPager = true
        try {
            if (localPager.currentItem != model.localTab.ordinal) localPager.setCurrentItem(model.localTab.ordinal, false)
            if (cloudPager.currentItem != model.cloudPlatform) cloudPager.setCurrentItem(model.cloudPlatform, false)
        } finally {
            syncingPager = false
        }
        renderTabs()
        localTools.isVisible = !model.cloud && model.localTab == LocalMusicTab.ALL
        if (primaryChanged && !detail) {
            animatePrimaryTabSwitch(model.cloud)
        }
        search.isEnabled = !model.cloud
        localSort.isEnabled = !model.cloud
        listOf(search, localSort, localBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }

        val mainSearchOpen = !model.cloud && !detail && localTools.isVisible && model.searchOpen
        search.isSelected = mainSearchOpen
        localSort.isSelected = !model.cloud && !detail && model.sort.mode != LibrarySortMode.DEFAULT
        search.imageTintList = ColorStateList.valueOf(getColor(if (search.isSelected) R.color.search_brand else R.color.search_text_secondary))
        localSort.imageTintList = ColorStateList.valueOf(getColor(if (localSort.isSelected) R.color.search_brand else R.color.search_text_secondary))
        mainSearchMotion.show(mainSearchOpen, animateSearch && !detail)
        if (mainSearchOpen && localSearchInput.text.toString() != model.search) {
            renderingSearch = true
            localSearchInput.setText(model.search)
            localSearchInput.setSelection(localSearchInput.length())
            renderingSearch = false
        }
        localSearchClearButton.isVisible = mainSearchOpen && model.search.isNotEmpty()

        // 二级子页层状态（退场动画期间保留已有视图内容，不闪空）
        if (detail && !closingDetail) {
            detailTitle.text = group.let(::groupTitle)
            groupInfo.isVisible = true
            renderGroupInfo(group)
            detailTools.isVisible = true
            detailSearch.isEnabled = true
            detailSort.isEnabled = true
            detailBatch.isEnabled = group.tracks.isNotEmpty()
            listOf(detailSearch, detailSort, detailBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }
            val detailSearchOpen = model.searchOpen
            detailSearch.isSelected = detailSearchOpen
            detailSort.isSelected = model.sort.mode != LibrarySortMode.DEFAULT
            detailSearch.imageTintList = ColorStateList.valueOf(getColor(if (detailSearch.isSelected) R.color.search_brand else R.color.search_text_secondary))
            detailSort.imageTintList = ColorStateList.valueOf(getColor(if (detailSort.isSelected) R.color.search_brand else R.color.search_text_secondary))
            detailSearchMotion.show(detailSearchOpen, animateSearch)
            if (detailSearchOpen && detailSearchInput.text.toString() != model.search) {
                renderingSearch = true
                detailSearchInput.setText(model.search)
                detailSearchInput.setSelection(detailSearchInput.length())
                renderingSearch = false
            }
            detailSearchClearButton.isVisible = detailSearchOpen && model.search.isNotEmpty()
        }

        val showMiniPlayer = activeOverlay != OverlayPage.CLOUD_BATCH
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
        localPages.forEach { it.localSongs.updatePadding(bottom = listBottom) }
        cloudControllers.forEach { it.applyBottomPadding(listBottom) }
        uploadQueueController.applyInsets(statusBarTop, listBottom)
    }

    private fun animatePrimaryTabSwitch(toCloud: Boolean) = with(binding) {
        primarySwitchAnimator?.removeAllListeners()
        primarySwitchAnimator?.cancel()
        primarySwitchAnimator = null

        val incoming = if (toCloud) cloudPager else localPager
        val outgoing = if (toCloud) localPager else cloudPager
        subTabs.animate().cancel()
        localTools.animate().cancel()

        if (AnchoredMenuMotion.isReduceMotionEnabled(this@LocalMusicActivity)) {
            incoming.visibility = View.VISIBLE
            outgoing.visibility = View.GONE
            incoming.alpha = 1f
            incoming.translationX = 0f
            outgoing.alpha = 1f
            outgoing.translationX = 0f
            subTabs.alpha = 1f
            subTabs.translationX = 0f
            localTools.alpha = 1f
            localTools.translationX = 0f
            return@with
        }

        val dir = if (toCloud) 1f else -1f
        val inOffset = dp(26).toFloat() * dir
        val outOffset = -dp(20).toFloat() * dir

        incoming.visibility = View.VISIBLE
        outgoing.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = inOffset
        outgoing.alpha = 1f
        outgoing.translationX = 0f

        primarySwitchAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PRIMARY_SWITCH_DURATION_MS
            interpolator = subpageInterpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                outgoing.translationX = outOffset * f
                outgoing.alpha = (1f - f * 1.35f).coerceIn(0f, 1f)
                incoming.translationX = inOffset * (1f - f)
                incoming.alpha = ((f - 0.10f) / 0.90f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    primarySwitchAnimator = null
                    if (!cancelled) {
                        outgoing.visibility = View.GONE
                        outgoing.alpha = 1f
                        outgoing.translationX = 0f
                        incoming.alpha = 1f
                        incoming.translationX = 0f
                    }
                }
            })
            start()
        }

        subTabs.alpha = 0f
        subTabs.translationX = dp(12).toFloat() * dir
        subTabs.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(PRIMARY_SUBTAB_DURATION_MS)
            .setInterpolator(subpageInterpolator)
            .start()

        if (!toCloud && localTools.isVisible) {
            localTools.alpha = 0f
            localTools.translationX = -dp(10).toFloat()
            localTools.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(PRIMARY_SUBTAB_DURATION_MS)
                .setInterpolator(subpageInterpolator)
                .start()
        }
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
            val count = displayedCount
            val empty = count == 0 && !loading
            libraryLoading.isVisible = loading
            localEmpty.isVisible = empty
            localSongs.isVisible = count > 0
            emptyTitle.text = when {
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
        val mainPlayableCount = if (model.cloud) 0 else if (model.localTab == LocalMusicTab.ALL) model.allPage.value.rows.size else 0
        playAllArea.isEnabled = !model.cloud && mainPlayableCount > 0
        playAllArea.alpha = if (playAllArea.isEnabled) 1f else 0.45f
    }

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
            activeOverlay != OverlayPage.NONE -> {
                closeOverlayLayer()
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
            PmImeActions.showPost(input)
        }
    }

    private fun hideKeyboard() {
        val target = currentFocus ?: if (isDetailActive) binding.detailSearchInput else binding.localSearchInput
        PmImeActions.hide(target, clearFocus = true)
    }

    private fun showPageMenu() {
        val edit = PmAnchoredMenuItem(getString(R.string.local_music_edit_list), iconRes = R.drawable.ic_edit_24) {
            if (model.cloud) {
                val platform = currentCloudPlatform()
                openCloudBatchOverlay(platform, cloudModel.stateFlow(platform).value.visibleTracks)
            } else {
                openEditLocalMusic()
            }
        }
        val items = if (model.cloud) listOf(edit) else listOf(
            PmAnchoredMenuItem(getString(R.string.local_music_folder_import), iconRes = R.drawable.ic_local_music_folder) { chooseFolder() },
            PmAnchoredMenuItem(getString(R.string.local_music_scan_songs), iconRes = R.drawable.ic_scan_qrcode_24) { launchScan() },
            edit,
        ) + if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) listOf(
            PmAnchoredMenuItem("批量词图", iconRes = R.drawable.ic_lyric_setting) { openMediaMatch() },
            PmAnchoredMenuItem("词图任务", iconRes = R.drawable.ic_history_recent_24) { LocalMediaMatchActivity.open(this) },
        ) else emptyList()
        popup = PmAnchoredMenu.show(binding.localMoreButton, items)
    }

    private fun showMediaMatchMenu(anchor: View) {
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH || model.cloud) return
        popup = PmAnchoredMenu.show(anchor, listOf(
            PmAnchoredMenuItem("批量词图", iconRes = R.drawable.ic_lyric_setting) { openMediaMatch() },
            PmAnchoredMenuItem("词图任务", iconRes = R.drawable.ic_history_recent_24) { LocalMediaMatchActivity.open(this) },
        ))
    }

    private fun openMediaMatch() {
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH || model.cloud || isFinishing || isDestroyed) return
        val group = currentGroup()
        val query = model.search.trim()
        val isSearch = query.isNotEmpty() && (group != null || model.localTab == LocalMusicTab.ALL)
        val label = when {
            group != null -> groupTitle(group) + if (isSearch) " · 搜索结果" else ""
            isSearch -> "当前搜索结果"
            else -> "全部本地歌曲"
        }
        val type = when {
            group != null -> "group"
            isSearch -> "search"
            else -> "all"
        }
        val groupIds = group?.tracks?.mapTo(hashSetOf()) { it.recordId }
        lifecycleScope.launch {
            try {
                val (full, current) = withContext(Dispatchers.IO) {
                    val tracks = localLibrary.queryTracks()
                    tracks to tracks.filter {
                        (groupIds == null || it.recordId in groupIds) &&
                            (!isSearch || it.song.name.contains(query, true) || it.song.artist.contains(query, true) ||
                                it.displayName.contains(query, true))
                    }
                }
                cn.partialy.pm.ui.localmedia.LocalMediaMatchOptionsSheet.open(
                    this@LocalMusicActivity, mediaMatchScheduler, mediaMatchTasks, type, label, current, full)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMusicActivity, R.string.local_music_library_failed)
            }
        }
    }

    private fun showSort(anchor: View) {
        val group = currentGroup()
        sorting.show(anchor) { model.fullOrder(group) }
    }

    private fun showFolderMenu(anchor: View, group: LocalMusicGroup) {
        popup = PmAnchoredMenu.show(
            anchor,
            listOf(
                PmAnchoredMenuItem(getString(R.string.local_music_folder_refresh), iconRes = R.drawable.ic_restart_24) { refreshFolder(group) },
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
        AppActivityTransitions.launchDrawerPage(
            this,
            scanLauncher,
            Intent(this, LocalMusicScanActivity::class.java).apply {
                if (tree != null) putExtra(LocalMusicScanActivity.EXTRA_TREE, tree)
            },
        )
    }

    private fun openEditLocalMusic(initialSong: SongInfo? = null) {
        if (model.cloud || isFinishing || isDestroyed) return
        if (initialSong != null && !batchGuard.acquire()) return
        AppActivityTransitions.launchDrawerPage(
            this,
            editLauncher,
            Intent(this, LocalMusicEditActivity::class.java).apply {
                putExtra(LocalMusicEditActivity.EXTRA_INITIAL_SONG_ID, initialSong?.id)
                putExtra(LocalMusicEditActivity.EXTRA_GROUP_KEY, currentGroup()?.key)
            },
        )
    }

    private fun showSongMenu(anchor: View, song: SongInfo, isStillBound: () -> Boolean) {
        val page = pageKey()
        songMenuJob?.cancel()
        popup?.dismissImmediate()
        songMenuJob = lifecycleScope.launch {
            val original = resolveOnlineSong(song)
            if (!isStillBound() || page != pageKey() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@launch
            }
            val comments = if (SongOnlineAction.COMMENTS.isAvailable(original)) {
                listOf(ActionMenuItem(R.drawable.ic_sider_feedback_24, getString(R.string.view_song_comments)) {
                    runOnlineSongAction(song, SongOnlineAction.COMMENTS, original)
                })
            } else emptyList()
            popup = SongMoreMenu.showAnchored(
                anchor = anchor,
                activity = this@LocalMusicActivity,
                song = song,
                deps = SongMoreMenuDependencies(
                    musicController = musicController,
                    loveManager = loveManager,
                    playlistCollectionManager = playlists,
                    onDownloadClick = { runOnlineSongAction(song, SongOnlineAction.DOWNLOAD, it) },
                    showDownload = original != null,
                    showShare = original != null,
                    onShareClick = { runOnlineSongAction(song, SongOnlineAction.SHARE, it) },
                    extraItems = comments,
                    onlineSong = original,
                ),
            )
        }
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
                model.refreshDownloads()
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

    private fun currentCloudPlatform(): PersonalCloudPlatform =
        if (model.cloudPlatform == 1) PersonalCloudPlatform.WY else PersonalCloudPlatform.KG

    private fun launchCloudLogin(platform: PersonalCloudPlatform) {
        val intent = when (platform) {
            PersonalCloudPlatform.KG -> PlaylistImportActivity.kugouLoginIntent(this)
            PersonalCloudPlatform.WY -> WyWebPlaylistLoginActivity.loginIntent(this)
        }
        if (AppActivityTransitions.canOpenDrawer(this)) {
            AppActivityTransitions.launchDrawerPage(this, cloudLoginLauncher, intent)
        } else {
            cloudLoginLauncher.launch(intent)
            PlaylistLoginNavTransitions.applyOpenFromCaller(this)
        }
    }

    private fun openUploadLocalPicker(platform: PersonalCloudPlatform) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        lifecycleScope.launch {
            val localTracks = withContext(Dispatchers.IO) { localLibrary.queryTracks() }
            if (localTracks.isEmpty()) {
                PmMessage.warning(this@LocalMusicActivity, R.string.personal_cloud_upload_local_empty)
                return@launch
            }
            cloudBatchController.openPickLocalForUpload(platform, localTracks)
            showOverlayLayer(OverlayPage.CLOUD_BATCH, binding.cloudBatchLayer.root)
        }
    }

    private fun openUploadFilePicker(platform: PersonalCloudPlatform) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        pendingUploadPlatform = platform
        try {
            cloudFilePickerLauncher.launch(arrayOf("audio/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            PmMessage.warning(this, R.string.local_music_tree_picker_missing)
        }
    }

    private fun openUploadQueueOverlay(preferActiveTab: Boolean?) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        when (preferActiveTab) {
            true -> uploadQueueController.selectTab(0)
            false -> uploadQueueController.selectTab(1)
            null -> uploadQueueController.selectDefaultTabForOpen()
        }
        showOverlayLayer(OverlayPage.UPLOAD_QUEUE, binding.uploadQueueLayer.root)
    }

    private fun openCloudBatchOverlay(
        platform: PersonalCloudPlatform,
        tracks: List<PersonalCloudTrack>,
        initialStableKey: String? = null,
    ) {
        if (!cloudModel.stateFlow(platform).value.loggedIn) {
            PmMessage.warning(this, R.string.personal_cloud_unauth_hint)
            return
        }
        if (tracks.isEmpty()) {
            PmMessage.warning(this, R.string.personal_cloud_empty_list)
            return
        }
        cloudBatchController.openCloudManage(platform, tracks, initialStableKey)
        showOverlayLayer(OverlayPage.CLOUD_BATCH, binding.cloudBatchLayer.root)
    }

    private fun showOverlayLayer(page: OverlayPage, target: View) {
        if (closingDetail) return
        hideKeyboard()
        cloudControllers.forEach {
            it.hideKeyboard()
            it.dismissPopup()
        }
        popup?.dismissImmediate()
        val prev = activeOverlay
        if (prev == page && target.isVisible) return
        if (prev == OverlayPage.UPLOAD_QUEUE && page != OverlayPage.UPLOAD_QUEUE) {
            binding.uploadQueueLayer.root.visibility = View.GONE
            binding.uploadQueueLayer.root.translationX = 0f
        }
        if (prev == OverlayPage.CLOUD_BATCH && page != OverlayPage.CLOUD_BATCH) {
            binding.cloudBatchLayer.root.visibility = View.GONE
            binding.cloudBatchLayer.root.translationX = 0f
        }
        activeOverlay = page
        val showMiniPlayer = page != OverlayPage.CLOUD_BATCH
        if (binding.miniPlayerHost.isVisible != showMiniPlayer) {
            binding.miniPlayerHost.isVisible = showMiniPlayer
            applyMiniPlayerInsets()
        }
        animateOverlayTransition(target, show = true)
    }

    private fun closeOverlayLayer(onClosed: (() -> Unit)? = null) {
        val current = activeOverlay
        if (current == OverlayPage.NONE) {
            onClosed?.invoke()
            return
        }
        val target = when (current) {
            OverlayPage.UPLOAD_QUEUE -> {
                uploadQueueController.hideKeyboard()
                binding.uploadQueueLayer.root
            }
            OverlayPage.CLOUD_BATCH -> {
                cloudBatchController.hideKeyboard()
                binding.cloudBatchLayer.root
            }
            OverlayPage.NONE -> return
        }
        animateOverlayTransition(target, show = false) {
            activeOverlay = OverlayPage.NONE
            if (!binding.miniPlayerHost.isVisible) {
                binding.miniPlayerHost.isVisible = true
                applyMiniPlayerInsets()
            }
            onClosed?.invoke()
        }
    }

    private fun animateOverlayTransition(
        target: View,
        show: Boolean,
        onClosed: (() -> Unit)? = null,
    ) {
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        val reduceMotion = AnchoredMenuMotion.isReduceMotionEnabled(this)
        val mainLayer = binding.mainLayer
        if (show) {
            closingDetail = false
            target.visibility = View.VISIBLE
            if (reduceMotion) {
                target.translationX = 0f
                mainLayer.translationX = 0f
                mainLayer.alpha = 1f
                mainLayer.visibility = View.INVISIBLE
                return
            }
            mainLayer.visibility = View.VISIBLE
            val startAnim: () -> Unit = {
                val width = binding.localMusicRoot.width.coerceAtLeast(1).toFloat()
                target.translationX = width
                val startMainX = mainLayer.translationX
                val startMainAlpha = mainLayer.alpha
                detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = DETAIL_ENTER_DURATION_MS
                    interpolator = subpageInterpolator
                    addUpdateListener { anim ->
                        val f = anim.animatedValue as Float
                        target.translationX = width * (1f - f)
                        mainLayer.translationX = startMainX + (-width * MAIN_PARALLAX_RATIO - startMainX) * f
                        mainLayer.alpha = startMainAlpha + (MAIN_DIM_ALPHA - startMainAlpha) * f
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: Animator) { cancelled = true }
                        override fun onAnimationEnd(animation: Animator) {
                            detailAnimator = null
                            if (!cancelled) {
                                target.translationX = 0f
                                mainLayer.visibility = View.INVISIBLE
                                mainLayer.translationX = 0f
                                mainLayer.alpha = 1f
                            }
                        }
                    })
                    start()
                }
            }
            if (binding.localMusicRoot.width > 0) startAnim() else target.doOnPreDraw { startAnim() }
        } else {
            closingDetail = true
            mainLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                closingDetail = false
                target.visibility = View.GONE
                target.translationX = 0f
                mainLayer.translationX = 0f
                mainLayer.alpha = 1f
                onClosed?.invoke()
                return
            }
            val width = binding.localMusicRoot.width.coerceAtLeast(1).toFloat()
            val startX = target.translationX
            val startMainX = if (mainLayer.translationX == 0f) -width * MAIN_PARALLAX_RATIO else mainLayer.translationX
            val startMainAlpha = if (mainLayer.alpha >= 0.99f) MAIN_DIM_ALPHA else mainLayer.alpha
            detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DETAIL_EXIT_DURATION_MS
                interpolator = subpageInterpolator
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    target.translationX = startX + (width - startX) * f
                    mainLayer.translationX = startMainX + (0f - startMainX) * f
                    mainLayer.alpha = startMainAlpha + (1f - startMainAlpha) * f
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        detailAnimator = null
                        if (!cancelled) {
                            closingDetail = false
                            target.visibility = View.GONE
                            target.translationX = 0f
                            mainLayer.translationX = 0f
                            mainLayer.alpha = 1f
                            onClosed?.invoke()
                        }
                    }
                })
                start()
            }
        }
    }

    private fun renderUploadQueueBadge(activeCount: Int) = with(binding) {
        uploadQueueBadge.isVisible = activeCount > 0
        uploadQueueBadge.text = if (activeCount > 99) "99+" else activeCount.toString()
        uploadQueueButton.contentDescription = if (activeCount > 0) {
            getString(R.string.personal_cloud_upload_queue_entry_desc, activeCount)
        } else {
            getString(R.string.personal_cloud_upload_queue_title)
        }
    }

    private fun playCloudTracks(tracks: List<PersonalCloudTrack>, startIndex: Int) {
        val playable = tracks.filter { it.song.playable }
        if (playable.isEmpty()) {
            PmMessage.warning(this, R.string.local_music_track_unavailable)
            return
        }
        val targetTrack = tracks.getOrNull(startIndex)
        val idx = if (targetTrack != null) {
            playable.indexOfFirst { it.stableKey == targetTrack.stableKey }.coerceAtLeast(0)
        } else 0
        val songsQueue = playable.map { it.song }
        musicController.setPlayListLazy(songsQueue, startIndex = idx, sourceId = "personal_cloud_${currentCloudPlatform().sourceKey}")
    }

    private fun showCloudTrackMenu(anchor: View, track: PersonalCloudTrack) {
        val deleteAction = ActionMenuItem(
            iconRes = R.drawable.ic_delete_24,
            text = getString(R.string.delete),
            colorRes = R.color.pm_dialog_danger,
        ) { confirmDeleteSingleCloudTrack(track) }
        popup = SongMoreMenu.showAnchored(
            anchor = anchor,
            activity = this,
            song = track.song,
            deps = SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlists,
                onDownloadClick = { startSongDownloadFlow(it) },
                showDownload = true,
                showShare = true,
                extraItems = listOf(deleteAction),
            ),
        )
    }

    private fun confirmDeleteSingleCloudTrack(track: PersonalCloudTrack) {
        PmMinimalDialog.Builder(this)
            .setTitle(getString(R.string.personal_cloud_delete_title))
            .setMessage(getString(R.string.personal_cloud_delete_single_msg, track.platform.name, track.song.name))
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.delete), getColor(R.color.pm_dialog_danger)) {
                lifecycleScope.launch {
                    val result = cloudModel.deleteTracks(track.platform, listOf(track))
                    result.onSuccess { del ->
                        if (del.succeededKeys.isNotEmpty()) {
                            PmMessage.success(this@LocalMusicActivity, getString(R.string.personal_cloud_delete_done, del.succeededKeys.size))
                        } else {
                            PmMessage.error(this@LocalMusicActivity, R.string.personal_cloud_delete_failed)
                        }
                    }.onFailure { err ->
                        PmMessage.error(this@LocalMusicActivity, err.message ?: getString(R.string.personal_cloud_delete_failed))
                    }
                }
            }
            .show()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()

    override fun onDestroy() {
        sorting.dismiss()
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        primarySwitchAnimator?.removeAllListeners()
        primarySwitchAnimator?.cancel()
        primarySwitchAnimator = null
        binding.subTabs.animate().cancel()
        binding.localTools.animate().cancel()
        popup?.dismissImmediate()
        miniPlayer?.onDestroy()
        cloudControllers.forEach { it.dispose() }
        uploadQueueController.dispose()
        cloudBatchController.dispose()
        localPager.unregisterOnPageChangeCallback(localPageCallback)
        cloudPager.unregisterOnPageChangeCallback(cloudPageCallback)
        primaryMotion?.dispose()
        subMotion?.dispose()
        mainSearchMotion.dispose()
        detailSearchMotion.dispose()
        localPager.adapter = null
        cloudPager.adapter = null
        localPages.forEach { it.localSongs.adapter = null }
        binding.localSongs.adapter = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "cn.partialy.pm.extra.LOCAL_MUSIC_TAB"
        const val TAB_LOCAL = 0
        const val TAB_CLOUD = 2
        private const val DETAIL_ENTER_DURATION_MS = 280L
        private const val DETAIL_EXIT_DURATION_MS = 240L
        private const val PRIMARY_SWITCH_DURATION_MS = 300L
        private const val PRIMARY_SUBTAB_DURATION_MS = 260L
        private const val MAIN_PARALLAX_RATIO = 0.22f
        private const val MAIN_DIM_ALPHA = 0.92f

        fun start(context: Context, initialTab: Int = TAB_LOCAL) {
            val intent = Intent(context, LocalMusicActivity::class.java).putExtra(EXTRA_INITIAL_TAB, initialTab)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
