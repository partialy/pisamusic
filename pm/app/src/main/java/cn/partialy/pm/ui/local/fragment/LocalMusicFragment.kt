package cn.partialy.pm.ui.local.fragment

import android.app.Activity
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
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LocalMediaMatchActivity
import cn.partialy.pm.activity.LocalMusicActivity
import cn.partialy.pm.activity.LocalMusicEditActivity
import cn.partialy.pm.activity.LocalMusicScanActivity
import cn.partialy.pm.activity.PlaylistImportActivity
import cn.partialy.pm.activity.PlaylistLoginNavTransitions
import cn.partialy.pm.activity.WyWebPlaylistLoginActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.databinding.ItemLocalCloudPageBinding
import cn.partialy.pm.databinding.ItemLocalMusicPageBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.localSongRemoveAction
import cn.partialy.pm.ui.local.showLocalFolderCover
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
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
import cn.partialy.pm.ui.local.viewModels.LocalMusicLibrary
import cn.partialy.pm.ui.local.viewModels.LocalMusicTab
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.localmedia.LocalMediaMatchOptionsSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.playlistdetail.BatchLongPressGuard
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMusicTreeAccess
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 我的音乐（本地音乐 + 个人云盘）Fragment（支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class LocalMusicFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var songStore: LocalSongStore
    @Inject lateinit var localLibrary: LocalMusicLibrarySource
    @Inject lateinit var mediaMatchScheduler: LocalMediaMatchScheduler
    @Inject lateinit var mediaMatchTasks: LocalMediaMatchTaskStore
    @Inject lateinit var playlists: PlaylistCollectionManager
    @Inject lateinit var cloudUploadManager: PersonalCloudUploadManager
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var loveManager: LoveManager

    private val model: LocalMusicViewModel by viewModels()
    private val cloudModel: PersonalCloudViewModel by viewModels()

    private var _binding: ActivityLocalMusicBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var sorting: LibrarySortController? = null
    private var layerAnimator: LocalMusicLayerAnimator? = null
    private var covers: LocalCoverLoader? = null
    private var songs: LocalMusicAdapter? = null
    private var allSongs: LocalMusicAdapter? = null
    private var detailLayout: LinearLayoutManager? = null
    private var localPager: ViewPager2? = null
    private var cloudPager: ViewPager2? = null
    private var localPages: List<ItemLocalMusicPageBinding> = emptyList()
    private var cloudPages: List<ItemLocalCloudPageBinding> = emptyList()
    private var cloudControllers: List<LocalCloudPageController> = emptyList()
    private var uploadQueueController: LocalCloudUploadQueueController? = null
    private var cloudBatchController: LocalCloudBatchController? = null
    private var groupAdapters: Map<LocalMusicTab, LocalMusicGroupAdapter> = emptyMap()
    private var mainSearchMotion: PmSearchExpandController? = null
    private var detailSearchMotion: PmSearchExpandController? = null
    private var primaryMotion: PmAnimatedTextTabs? = null
    private var subMotion: PmAnimatedTextTabs? = null
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBindingHandle: PmImeBindingHandle? = null
    private var cloudBatchImeHandle: PmImeBindingHandle? = null
    private var popup: PmAnchoredPopupHandle? = null

    private var primarySelection: Int? = null
    private var subSignature: List<Any?>? = null
    private var syncingPager = false
    private var lastAllRows: List<LocalSongRow>? = null
    private var lastGroupLibrary: LocalMusicLibrary? = null
    private var lastRefreshing: Set<String> = emptySet()
    private var statusBarTop = 0
    private var navigationBarBottom = 0
    private var externalBottomInsetPx = 0
    private var steadyExtraImePx = 0
    private var activeOverlay: OverlayPage = OverlayPage.NONE
    private var pendingUploadPlatform: PersonalCloudPlatform = PersonalCloudPlatform.KG
    private var songMenuJob: Job? = null
    private var groupCoverJob: Job? = null
    private var checkingPlayback: Job? = null
    private var renderingSearch = false
    private var displayedCount = 0
    private val refreshing = mutableSetOf<String>()
    private val listPositions = mutableMapOf<String, Parcelable>()
    private var pendingPositionPage: String? = null
    private val batchGuard = BatchLongPressGuard()
    private var reauthorizeKey: String? = null
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()
    private var hasFinishedInitialEnter: Boolean = false
    private var pendingDownloadsRefresh: Boolean = false
    private var cloudPagerMounted: Boolean = false
    private var cloudPlaybackObserved: Boolean = false
    private var isSecondaryForeground: Boolean = false
    private var cloudStateJob: Job? = null

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private enum class OverlayPage { NONE, UPLOAD_QUEUE, CLOUD_BATCH }

    private val hostedInMain: Boolean
        get() = arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, false) == true

    private val secondaryHost: PmSecondaryPageHost?
        get() = context?.findSecondaryPageHost()

    private val useSharedMiniPlayer: Boolean
        get() = hostedInMain && secondaryHost != null

    private val isDetailActive: Boolean
        get() = !model.cloud && model.groupKey != null && activeOverlay == OverlayPage.NONE

    private val listLayout: LinearLayoutManager?
        get() = when {
            isDetailActive -> detailLayout
            model.cloud -> cloudPages.getOrNull(model.cloudPlatform)?.cloudRecyclerView?.layoutManager as? LinearLayoutManager
            else -> localPages.getOrNull(model.localTab.ordinal)?.localSongs?.layoutManager as? LinearLayoutManager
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

    private val songFileDeleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        model.onFileDeleteConfirmed(it.resultCode == Activity.RESULT_OK)
    }

    private val editLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) reload()
    }
    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        reload()
        val host = activity ?: return@registerForActivityResult
        val imported = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_IMPORTED, 0) ?: 0
        val skipped = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_SKIPPED, 0) ?: 0
        val unavailable = it.data?.getIntExtra(LocalMusicScanActivity.EXTRA_UNAVAILABLE, 0) ?: 0
        if (unavailable > 0) PmMessage.warning(host, getString(R.string.local_music_import_partial, imported, skipped, unavailable))
        else PmMessage.success(host, getString(R.string.local_music_import_done, imported, skipped))
    }
    private val cloudLoginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (model.cloud) cloudModel.ensureLoaded(currentCloudPlatform())
    }
    private val cloudFilePickerLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD || uris.isNullOrEmpty()) return@registerForActivityResult
        val platform = pendingUploadPlatform
        viewLifecycleOwner.lifecycleScope.launch {
            val count = cloudUploadManager.enqueueDocumentUris(platform, uris)
            val host = activity ?: return@launch
            if (count > 0) {
                openUploadQueueOverlay(preferActiveTab = true)
                PmMessage.success(host, getString(R.string.personal_cloud_upload_enqueued, count, platform.name))
            } else {
                PmMessage.warning(host, R.string.local_music_tree_unavailable)
            }
        }
    }
    private val treeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val wanted = reauthorizeKey
        reauthorizeKey = null
        val data = result.data
        val host = activity ?: return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK || data == null) return@registerForActivityResult
        val tree = try {
            LocalMusicTreeAccess.persistRead(host, data)
        } catch (_: Exception) {
            PmMessage.warning(host, R.string.local_music_tree_permission_failed)
            return@registerForActivityResult
        }
        val previous = model.library.value.folders.firstOrNull { it.key == wanted }
        if (previous != null && previous.folders.any { it.treeUri == tree }) refreshFolder(previous)
        else {
            reload()
            launchScan(tree.toString())
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityLocalMusicBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val hostActivity = requireActivity()
        if (savedInstanceState == null) {
            val initialTab = arguments?.getInt(ARG_INITIAL_TAB, LocalMusicActivity.TAB_LOCAL)
                ?: LocalMusicActivity.TAB_LOCAL
            model.cloud = initialTab == LocalMusicActivity.TAB_CLOUD
        }
        reauthorizeKey = savedInstanceState?.getString(STATE_REAUTHORIZE)
        primarySelection = null
        subSignature = null
        lastAllRows = null
        lastGroupLibrary = null
        lastRefreshing = emptySet()
        hasFinishedInitialEnter = !hostedInMain || savedInstanceState != null
        pendingDownloadsRefresh = false
        cloudPagerMounted = false
        cloudPlaybackObserved = false
        isSecondaryForeground = false
        cloudStateJob = null

        val sharedMini = useSharedMiniPlayer
        sorting = LibrarySortController(hostActivity)
        if (savedInstanceState == null) model.usePreparedFirstPage()
        layerAnimator = LocalMusicLayerAnimator(
            context = hostActivity,
            bindingProvider = { _binding },
            localPagerProvider = { localPager },
            cloudPagerProvider = { cloudPager },
        )
        val coverLoader = LocalCoverLoader(hostActivity.applicationContext, viewLifecycleOwner.lifecycleScope).also {
            covers = it
        }
        songs = LocalMusicAdapter(coverLoader, ::playSong, ::showSongMenu) { openEditLocalMusic(it) }
        allSongs = LocalMusicAdapter(coverLoader, ::playSong, ::showSongMenu) { openEditLocalMusic(it) }
        val dm = LinearLayoutManager(hostActivity).also { detailLayout = it }
        binding.localSongs.layoutManager = dm
        binding.localSongs.adapter = songs

        setupLibraryPagers()
        setupCloudOverlays(coverLoader)
        mainSearchMotion = PmSearchExpandController(binding.localSearchBarLayout)
        detailSearchMotion = PmSearchExpandController(binding.detailSearchBarLayout)
        viewLifecycleOwner.observeSongListPlaybackState(musicController, songs!!)
        viewLifecycleOwner.observeSongListPlaybackState(musicController, allSongs!!)

        if (sharedMini) {
            binding.miniPlayerHost.isVisible = false
        } else {
            miniPlayer = HomeMiniPlayerBinder(hostActivity as BaseActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
            miniPlayerLift = MiniPlayerImeLiftApplier(
                miniCard = binding.homeMiniPlayer.root,
                miniGlass = binding.homeMiniPlayer.miniPlayerGlassView,
                isEnabled = { activeOverlay != OverlayPage.CLOUD_BATCH },
            )
        }

        imeBindingHandle = binding.localMusicRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (sharedMini) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                val b = _binding ?: return@bindImeInsets
                b.localMusicStatusBarSpacer.updateLayoutParams { height = insets.top }
                b.detailStatusBarSpacer.updateLayoutParams { height = insets.top }
                statusBarTop = insets.top
                cloudBatchController?.applyInsets(insets.top, insets.bottom)
                navigationBarBottom = insets.bottom
                applyMiniPlayerInsets()
            },
            onInsetsApplied = { _, ime ->
                if (!sharedMini) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyMiniPlayerInsets()
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!sharedMini) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )
        cloudBatchImeHandle = binding.cloudBatchLayer.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.cloudBatchLayer.bottomActionSurface)),
        )

        installControls()
        renderPage()
        if (hostedInMain && !model.cloud && model.localTab == LocalMusicTab.ALL && model.hasFirstPageReady) {
            enterTransitionDeferrer.markContentReady(this, secondaryHost)
        }
        if (isDetailActive) {
            layerAnimator?.transitionDetailLayer(show = true, animate = false)
        }
        if (hostedInMain) {
            applySystemBarAppearance()
        }
        observeStateStreams(sharedMini)
    }

    private fun observeStateStreams(sharedMini: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.library.collect {
                        if (model.groupKey != null && model.groupsReady && currentGroup() == null && layerAnimator?.closingDetail != true) {
                            model.groupKey = null
                            layerAnimator?.transitionDetailLayer(show = false, animate = false)
                        }
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "library",
                            fragment = this@LocalMusicFragment,
                            host = secondaryHost,
                            markReady = model.groupsReady,
                        ) {
                            if (_binding != null) renderPage()
                        }
                    }
                }
                launch {
                    model.activeGroup.collectLatest { group ->
                        val sortCtrl = sorting ?: return@collectLatest
                        sortCtrl.current = null
                        sortCtrl.store.observe(SortScope.library(group)).collect { sort ->
                            if (group != model.groupKey) return@collect
                            sortCtrl.current = sort
                            if (model.sort != sort) {
                                model.sort = sort
                                enterTransitionDeferrer.runOrDeferLatest(
                                    key = "sort",
                                    fragment = this@LocalMusicFragment,
                                    host = secondaryHost,
                                    markReady = false,
                                ) {
                                    if (_binding != null) renderPage()
                                }
                            }
                        }
                    }
                }
                launch {
                    model.badges.collect {
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "badges",
                            fragment = this@LocalMusicFragment,
                            host = secondaryHost,
                            markReady = false,
                        ) {
                            if (_binding != null) showList()
                        }
                    }
                }
                launch {
                    model.allPage.collect { page ->
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "allPage",
                            fragment = this@LocalMusicFragment,
                            host = secondaryHost,
                            markReady = !page.loading && !model.cloud && model.localTab == LocalMusicTab.ALL,
                        ) {
                            if (_binding != null) showList()
                        }
                    }
                }
                launch {
                    model.total.collect {
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "total",
                            fragment = this@LocalMusicFragment,
                            host = secondaryHost,
                            markReady = false,
                        ) {
                            if (_binding != null) {
                                renderTabs()
                                updateEmptyAndLoading()
                            }
                        }
                    }
                }
                launch {
                    model.loading.collect {
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "loading",
                            fragment = this@LocalMusicFragment,
                            host = secondaryHost,
                            markReady = false,
                        ) {
                            if (_binding != null) updateEmptyAndLoading()
                        }
                    }
                }
                launch {
                    model.loadFailed.collect { failed ->
                        if (failed) {
                            activity?.let { PmMessage.warning(it, R.string.local_music_library_failed) }
                            model.acknowledgeLoadFailure()
                        }
                    }
                }
                launch { cloudModel.uploadTasks.collect { uploadQueueController?.updateTasks(it) } }
                launch { cloudModel.uploadActiveCount.collect { renderUploadQueueBadge(it) } }
                if (sharedMini) {
                    val host = secondaryHost ?: return@repeatOnLifecycle
                    launch {
                        host.secondaryBottomContentInsetFlow.collectLatest { inset ->
                            externalBottomInsetPx = inset
                            applyMiniPlayerInsets()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_REAUTHORIZE, reauthorizeKey)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (hostedInMain && isSecondaryForeground) {
            applySystemBarAppearance()
        }
        if ((hostedInMain && !hasFinishedInitialEnter) || enterTransitionDeferrer.isAnimating) {
            pendingDownloadsRefresh = true
        } else {
            model.refreshDownloads()
        }
        _binding?.localSongs?.applyAppearanceFromPrefs()
        localPages.forEach { it.localSongs.applyAppearanceFromPrefs() }
        uploadQueueController?.applyAppearanceFromPrefs()
        cloudBatchController?.applyAppearanceFromPrefs()
    }

    override fun onSecondaryBackPressed(): Boolean = handleBackInternal()

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
        if (!isAnimating) {
            hasFinishedInitialEnter = true
            if (pendingDownloadsRefresh && _binding != null) {
                pendingDownloadsRefresh = false
                model.refreshDownloads()
            }
        }
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            popup?.dismissImmediate()
            cloudControllers.forEach { it.dismissPopup() }
            hideKeyboard()
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        if (_binding == null) return
        val hostActivity = activity ?: return
        if ((hostActivity as? BaseActivity)?.isEmbeddedPlayerOpen() == true) return
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(hostActivity.window, hostActivity.window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }
    }

    private fun closePage() {
        hideKeyboard()
        popup?.dismissImmediate()
        if (useSharedMiniPlayer) {
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, false)
            secondaryHost?.closeSecondaryPage(this)
            return
        }
        activity?.finish()
    }

    private fun setupLibraryPagers() {
        val hostActivity = requireActivity()
        fun page() = ItemLocalMusicPageBinding.inflate(layoutInflater).apply {
            root.isSaveFromParentEnabled = false
            localSongs.layoutManager = LinearLayoutManager(hostActivity)
        }
        localPages = LocalMusicTab.entries.map { page() }
        localPages[0].localSongs.apply {
            adapter = allSongs
            (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0 || model.cloud || model.localTab != LocalMusicTab.ALL || isDetailActive) return
                    val last = (layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                    if (SongListPaging.shouldLoadMore(last, allSongs?.itemCount ?: 0)) model.loadMore()
                }
            })
        }
        groupAdapters = LocalMusicTab.entries.drop(1).associateWith { tab ->
            LocalMusicGroupAdapter(covers!!, { group ->
                if (!model.cloud && model.localTab == tab) openGroup(group)
            }, ::showFolderMenu).also { localPages[tab.ordinal].localSongs.adapter = it }
        }
        localPager = ViewPager2(hostActivity).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(localPages.map { it.root })
            binding.localContent.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
            setCurrentItem(model.localTab.ordinal, false)
            registerOnPageChangeCallback(localPageCallback)
        }
        if (model.cloud) {
            ensureCloudPagerMounted()
        }
    }

    private fun ensureCloudPagerMounted() {
        if (cloudPagerMounted || _binding == null) return
        val hostActivity = activity ?: return
        cloudPagerMounted = true
        fun cloudPage(platform: PersonalCloudPlatform): Pair<ItemLocalCloudPageBinding, LocalCloudPageController> {
            val pageBinding = ItemLocalCloudPageBinding.inflate(layoutInflater).apply {
                root.isSaveFromParentEnabled = false
            }
            val controller = LocalCloudPageController(
                activity = hostActivity,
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
        val builtCloud = listOf(cloudPage(PersonalCloudPlatform.KG), cloudPage(PersonalCloudPlatform.WY))
        cloudPages = builtCloud.map { it.first }
        cloudControllers = builtCloud.map { it.second }
        cloudPager = ViewPager2(hostActivity).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(cloudPages.map { it.root })
            offscreenPageLimit = 1
            binding.localContent.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
            setCurrentItem(model.cloudPlatform, false)
            registerOnPageChangeCallback(cloudPageCallback)
        }
        if (!cloudPlaybackObserved) {
            cloudPlaybackObserved = true
            cloudControllers.forEach {
                viewLifecycleOwner.observeSongListPlaybackState(musicController, it.playbackTarget)
            }
        }
        cloudStateJob?.cancel()
        cloudStateJob = viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { cloudModel.stateFlow(PersonalCloudPlatform.KG).collect { cloudControllers.getOrNull(0)?.render(it) } }
                launch { cloudModel.stateFlow(PersonalCloudPlatform.WY).collect { cloudControllers.getOrNull(1)?.render(it) } }
            }
        }
        applyMiniPlayerInsets()
    }

    private fun setupCloudOverlays(coverLoader: LocalCoverLoader) {
        val hostActivity = requireActivity()
        uploadQueueController = LocalCloudUploadQueueController(
            activity = hostActivity,
            binding = binding.uploadQueueLayer,
            uploadManager = cloudUploadManager,
            coverLoader = coverLoader,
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
            activity = hostActivity,
            scope = viewLifecycleOwner.lifecycleScope,
            binding = binding.cloudBatchLayer,
            coverLoader = coverLoader,
            musicController = musicController,
            playlistCollectionManager = playlists,
            onBack = { closeOverlayLayer() },
            onConfirmUploadLocal = { platform, picked ->
                val count = cloudUploadManager.enqueueLocalTracks(platform, picked)
                if (count > 0) {
                    openUploadQueueOverlay(preferActiveTab = true)
                    activity?.let { PmMessage.success(it, getString(R.string.personal_cloud_upload_enqueued, count, platform.name)) }
                }
            },
            onConfirmDeleteCloud = { platform, picked ->
                val result = cloudModel.deleteTracks(platform, picked)
                val host = activity
                result.onSuccess { del ->
                    if (host != null) {
                        if (del.failedCount > 0) {
                            PmMessage.warning(host, getString(R.string.personal_cloud_delete_partial, del.succeededKeys.size, del.failedCount))
                        } else {
                            PmMessage.success(host, getString(R.string.personal_cloud_delete_done, del.succeededKeys.size))
                        }
                    }
                    closeOverlayLayer()
                }.onFailure { err ->
                    host?.let { PmMessage.error(it, err.message ?: getString(R.string.personal_cloud_delete_failed)) }
                }
            },
        )
    }

    private fun installControls() = with(binding) {
        listOf(localBackButton, uploadQueueButton, localMoreButton, detailBackButton).forEach {
            AnchoredPressHelper.attach(it, pressedScale = 0.90f, pressedAlpha = 0.78f)
        }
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

        localBackButton.setOnClickListener { if (!handleBackInternal()) closePage() }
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
                listLayout?.scrollToPosition(0)
                showList()
            }
        }
        localSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }

        detailBackButton.setOnClickListener { if (!handleBackInternal()) closePage() }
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
                detailLayout?.scrollToPosition(0)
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

    private fun renderPage(animateSearch: Boolean = false) {
        val b = _binding ?: return
        val ctx = context ?: return
        val group = if (model.cloud) null else currentGroup()
        val detail = group != null
        val closing = layerAnimator?.closingDetail == true
        if (model.cloud) {
            ensureCloudPagerMounted()
        }

        val primaryChanged = primarySelection != null && primarySelection != if (model.cloud) 1 else 0
        if (!primaryChanged && layerAnimator?.isPrimarySwitching != true) {
            localPager?.isVisible = !model.cloud
            cloudPager?.isVisible = model.cloud
        }
        cloudModel.onPlatformVisible(if (model.cloud) currentCloudPlatform() else null)
        syncingPager = true
        try {
            if (localPager?.currentItem != model.localTab.ordinal) localPager?.setCurrentItem(model.localTab.ordinal, false)
            if (cloudPager?.currentItem != model.cloudPlatform) cloudPager?.setCurrentItem(model.cloudPlatform, false)
        } finally {
            syncingPager = false
        }
        renderTabs()
        b.localTools.isVisible = !model.cloud && model.localTab == LocalMusicTab.ALL
        if (primaryChanged && !detail) {
            layerAnimator?.animatePrimaryTabSwitch(model.cloud)
        }
        b.search.isEnabled = !model.cloud
        b.localSort.isEnabled = !model.cloud
        listOf(b.search, b.localSort, b.localBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }

        val mainSearchOpen = !model.cloud && !detail && b.localTools.isVisible && model.searchOpen
        b.search.isSelected = mainSearchOpen
        b.localSort.isSelected = !model.cloud && !detail && model.sort.mode != LibrarySortMode.DEFAULT
        b.search.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, if (b.search.isSelected) R.color.search_brand else R.color.search_text_secondary))
        b.localSort.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, if (b.localSort.isSelected) R.color.search_brand else R.color.search_text_secondary))
        mainSearchMotion?.show(mainSearchOpen, animateSearch && !detail)
        if (mainSearchOpen && b.localSearchInput.text.toString() != model.search) {
            renderingSearch = true
            b.localSearchInput.setText(model.search)
            b.localSearchInput.setSelection(b.localSearchInput.length())
            renderingSearch = false
        }
        b.localSearchClearButton.isVisible = mainSearchOpen && model.search.isNotEmpty()

        if (detail && !closing) {
            b.detailTitle.text = groupTitle(group)
            b.groupInfo.isVisible = true
            renderGroupInfo(group)
            b.detailTools.isVisible = true
            b.detailSearch.isEnabled = true
            b.detailSort.isEnabled = true
            b.detailBatch.isEnabled = group.tracks.isNotEmpty()
            listOf(b.detailSearch, b.detailSort, b.detailBatch).forEach { it.alpha = if (it.isEnabled) 1f else 0.42f }
            val detailSearchOpen = model.searchOpen
            b.detailSearch.isSelected = detailSearchOpen
            b.detailSort.isSelected = model.sort.mode != LibrarySortMode.DEFAULT
            b.detailSearch.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, if (b.detailSearch.isSelected) R.color.search_brand else R.color.search_text_secondary))
            b.detailSort.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, if (b.detailSort.isSelected) R.color.search_brand else R.color.search_text_secondary))
            detailSearchMotion?.show(detailSearchOpen, animateSearch)
            if (detailSearchOpen && b.detailSearchInput.text.toString() != model.search) {
                renderingSearch = true
                b.detailSearchInput.setText(model.search)
                b.detailSearchInput.setSelection(b.detailSearchInput.length())
                renderingSearch = false
            }
            b.detailSearchClearButton.isVisible = detailSearchOpen && model.search.isNotEmpty()
        }

        syncMiniPlayerVisibility()
        showList()
    }

    private fun syncMiniPlayerVisibility() {
        val b = _binding ?: return
        val showMiniPlayer = activeOverlay != OverlayPage.CLOUD_BATCH
        if (useSharedMiniPlayer) {
            b.miniPlayerHost.isVisible = false
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, !showMiniPlayer)
            applyMiniPlayerInsets()
        } else if (b.miniPlayerHost.isVisible != showMiniPlayer) {
            b.miniPlayerHost.isVisible = showMiniPlayer
            applyMiniPlayerInsets()
        }
    }

    private fun applyMiniPlayerInsets() {
        val b = _binding ?: return
        val showMiniPlayer = activeOverlay != OverlayPage.CLOUD_BATCH
        val safeBottom = navigationBarBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        if (!useSharedMiniPlayer) {
            b.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
            }
        }
        val fallbackListBottom = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val listBottom = if (useSharedMiniPlayer) {
            requireContext().resolveSecondaryListBottomPadding(externalBottomInsetPx, fallbackListBottom)
        } else {
            fallbackListBottom + steadyExtraImePx
        }
        b.localSongs.updatePadding(bottom = if (showMiniPlayer) listBottom else navigationBarBottom + dp(12))
        localPages.forEach { it.localSongs.updatePadding(bottom = listBottom) }
        cloudControllers.forEach { it.applyBottomPadding(listBottom) }
        uploadQueueController?.applyInsets(statusBarTop, listBottom)
    }

    private fun renderTabs() {
        val b = _binding ?: return
        val primary = if (model.cloud) 1 else 0
        if (primaryMotion == null) {
            b.primaryTabs.removeAllViews()
            val labels = listOf(
                addTab(b.primaryTabs, getString(R.string.local_music_tab_local), primary = true) {
                    if (model.cloud) navigate { model.cloud = false }
                },
                addTab(b.primaryTabs, getString(R.string.local_music_tab_cloud), primary = true) {
                    if (!model.cloud) navigate { model.cloud = true }
                },
            )
            primaryMotion = createTabMotion(b.primaryTabs, labels, true).also { it.setProgress(primary.toFloat()) }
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
            b.subTabs.removeAllViews()
            val labels = if (model.cloud) {
                listOf(R.string.local_music_cloud_kg to R.color.pm_local_source_kg, R.string.local_music_cloud_wy to R.color.pm_local_source_wy)
                    .mapIndexed { index, (label, color) ->
                        addTab(b.subTabs, getString(label), dot = color) {
                            cloudPager?.setCurrentItem(index, true)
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
                    addTab(b.subTabs, getString(titles[index]), count = counts[index]) {
                        localPager?.setCurrentItem(index, true)
                    }
                }
            }
            subMotion = createTabMotion(b.subTabs, labels, false).also { it.setProgress(selected.toFloat()) }
            subSignature = signature
        } else if ((if (model.cloud) cloudPager else localPager)?.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
            subMotion?.setProgress(selected.toFloat())
        }
    }

    private fun createTabMotion(parent: LinearLayout, labels: List<TextView>, primary: Boolean): PmAnimatedTextTabs {
        val ctx = requireContext()
        return PmAnimatedTextTabs(
            parent,
            labels.map { it.parent as View },
            labels,
            ContextCompat.getColor(ctx, R.color.search_text_primary),
            ContextCompat.getColor(ctx, R.color.search_text_secondary),
            if (primary) 16.5f / 20f else 14f / 15f,
            dp(if (primary) 20 else 16),
            dp(3),
            dp(3),
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff38bdf8.toInt(), ContextCompat.getColor(ctx, R.color.blue_selected)),
            ).apply { cornerRadius = dp(2).toFloat() },
            updateWeight = true,
        )
    }

    private fun addTab(
        parent: LinearLayout,
        title: String,
        primary: Boolean = false,
        count: Int? = null,
        dot: Int? = null,
        onSelect: () -> Unit,
    ): TextView {
        val ctx = requireContext()
        val container = FrameLayout(ctx).apply {
            minimumWidth = dp(if (primary) 52 else 48)
            isFocusable = true
            isClickable = true
            background = null
            setOnClickListener { onSelect() }
            AnchoredPressHelper.attach(this, pressedScale = 0.95f, pressedAlpha = 0.80f)
        }
        val label = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = if (primary) 20f else 15f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.search_text_primary))
            setPadding(dp(if (primary) 5 else 9), 0, dp(if (primary) 5 else 9), dp(4))
            text = if (count == null) title else SpannableString(title + getString(R.string.local_music_count, count)).apply {
                setSpan(RelativeSizeSpan(0.73f), title.length, length, 0)
                setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.search_text_secondary)), title.length, length, 0)
            }
            if (dot != null) {
                val marker = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(ctx, dot))
                    setBounds(0, 0, dp(6), dp(6))
                }
                compoundDrawablePadding = dp(5)
                setCompoundDrawablesRelative(marker, null, null, null)
            }
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        label.minWidth = label.measuredWidth
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        parent.addView(container, LinearLayout.LayoutParams(-2, -1).apply { if (primary) marginEnd = dp(6) })
        return label
    }

    private fun showList() {
        if (_binding == null) return
        model.ensureAllPage()
        model.ensureGroups()
        val group = if (model.cloud) null else currentGroup()
        val detail = isDetailActive
        val library = model.library.value
        val allRows = model.allPage.value.rows
        if (lastAllRows !== allRows) {
            lastAllRows = allRows
            allSongs?.submitList(allRows)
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
        if (group != null && layerAnimator?.closingDetail != true) {
            val page = pageKey()
            val badges = model.badges.value
            val rows = model.visibleTracks(group).map { LocalSongRow(it, badges[it.song.id]) }
            displayedCount = rows.size
            songs?.submitList(rows) {
                if (_binding != null && page == pageKey() && pendingPositionPage == page) {
                    pendingPositionPage = null
                    val position = listPositions[page]
                    if (position == null) detailLayout?.scrollToPosition(0) else detailLayout?.onRestoreInstanceState(position)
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

    private fun updateEmptyAndLoading() {
        val b = _binding ?: return
        val detail = isDetailActive
        val loading = !model.cloud && model.loading.value && !model.groupsReady
        b.localBatch.isEnabled = !model.cloud && model.allLibraryAvailable

        if (detail && layerAnimator?.closingDetail != true) {
            val count = displayedCount
            val empty = count == 0 && !loading
            b.libraryLoading.isVisible = loading
            b.localEmpty.isVisible = empty
            b.localSongs.isVisible = count > 0
            b.emptyTitle.text = if (model.searchOpen && model.search.isNotBlank()) {
                getString(R.string.local_music_no_matches)
            } else {
                getString(R.string.local_music_group_empty)
            }
            b.emptyHint.isVisible = false
            b.detailPlayAllArea.isEnabled = !model.cloud && count > 0
            b.detailPlayAllArea.alpha = if (b.detailPlayAllArea.isEnabled) 1f else 0.45f
        }

        localPages.forEachIndexed { index, page ->
            val tab = LocalMusicTab.entries[index]
            val all = tab == LocalMusicTab.ALL
            val n = if (all) model.allPage.value.rows.size else model.library.value.groups(tab).size
            val pageLoading = n == 0 && if (all) model.allPage.value.loading else loading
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
        b.playAllArea.isEnabled = !model.cloud && mainPlayableCount > 0
        b.playAllArea.alpha = if (b.playAllArea.isEnabled) 1f else 0.45f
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
            groupCover.showLocalFolderCover()
        } else {
            groupCover.background = null
            groupCover.scaleType = ImageView.ScaleType.CENTER_CROP
            groupCoverJob = covers?.bind(groupCover, group.tracks.first().reference)
        }
    }

    private fun openGroup(group: LocalMusicGroup) {
        hideKeyboard()
        popup?.dismissImmediate()
        model.groupKey = group.key
        model.search = ""
        model.searchOpen = false
        pendingPositionPage = pageKey()
        renderPage()
        layerAnimator?.transitionDetailLayer(show = true, animate = true)
    }

    private fun navigate(change: () -> Unit) {
        if (model.groupKey != null) detailLayout?.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
        hideKeyboard()
        popup?.dismissImmediate()
        change()
        pendingPositionPage = pageKey().takeIf { !model.cloud && model.groupKey != null }
        renderPage()
    }

    private fun pageKey(): String = if (model.cloud) "cloud:${model.cloudPlatform}" else model.groupKey ?: model.localTab.name

    private fun handleBackInternal(): Boolean {
        val b = _binding ?: return false
        if (layerAnimator?.closingDetail == true) return true
        return when {
            activeOverlay != OverlayPage.NONE -> {
                closeOverlayLayer()
                true
            }
            !model.cloud && model.groupKey != null && model.searchOpen && b.detailSearchBarLayout.isVisible -> {
                toggleSearch(false)
                true
            }
            !model.cloud && model.groupKey != null -> {
                detailLayout?.onSaveInstanceState()?.let { listPositions[pageKey()] = it }
                hideKeyboard()
                popup?.dismissImmediate()
                layerAnimator?.transitionDetailLayer(show = false, animate = true) {
                    model.groupKey = null
                    renderPage()
                }
                true
            }
            !model.cloud && model.searchOpen && b.localSearchBarLayout.isVisible -> {
                toggleSearch(false)
                true
            }
            else -> false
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
            val b = _binding ?: return
            val input = if (isDetailActive) b.detailSearchInput else b.localSearchInput
            PmImeActions.showPost(input)
        }
    }

    private fun hideKeyboard() {
        val b = _binding ?: return
        val target = activity?.currentFocus ?: if (isDetailActive) b.detailSearchInput else b.localSearchInput
        PmImeActions.hide(target, clearFocus = true)
    }

    private fun showPageMenu() {
        val b = _binding ?: return
        val host = activity ?: return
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
            PmAnchoredMenuItem(getString(R.string.local_media_match_title), iconRes = R.drawable.ic_history_recent_24) { LocalMediaMatchActivity.open(host) },
        ) else emptyList()
        popup = PmAnchoredMenu.show(b.localMoreButton, items)
    }

    private fun showMediaMatchMenu(anchor: View) {
        val host = activity ?: return
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH || model.cloud) return
        popup = PmAnchoredMenu.show(anchor, listOf(
            PmAnchoredMenuItem("批量词图", iconRes = R.drawable.ic_lyric_setting) { openMediaMatch() },
            PmAnchoredMenuItem(getString(R.string.local_media_match_title), iconRes = R.drawable.ic_history_recent_24) { LocalMediaMatchActivity.open(host) },
        ))
    }

    private fun openMediaMatch() {
        val host = activity ?: return
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH || model.cloud || host.isFinishing || host.isDestroyed) return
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
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (full, current) = withContext(Dispatchers.IO) {
                    val tracks = localLibrary.queryTracks()
                    tracks to tracks.filter {
                        (groupIds == null || it.recordId in groupIds) &&
                            (!isSearch || it.song.name.contains(query, true) || it.song.artist.contains(query, true) ||
                                it.displayName.contains(query, true))
                    }
                }
                val liveHost = activity ?: return@launch
                LocalMediaMatchOptionsSheet.open(liveHost, mediaMatchScheduler, mediaMatchTasks, type, label, current, full)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity?.let { PmMessage.warning(it, R.string.local_music_library_failed) }
            }
        }
    }

    private fun showSort(anchor: View) {
        val group = currentGroup()
        sorting?.show(anchor) { model.fullOrder(group) }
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
        val host = activity ?: return
        val folder = group.folders.firstOrNull { LocalMusicTreeAccess.hasRead(host, it.treeUri) }
        if (folder == null) {
            val root = group.folders.firstOrNull()?.path?.substringBefore('/').orEmpty()
            PmMinimalDialog.Builder(host).setTitle(getString(R.string.local_music_folder_refresh))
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
                reload()
                activity?.let { PmMessage.success(it, getString(R.string.local_music_folder_refreshed, result.importedCount)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity?.let { PmMessage.warning(it, R.string.local_music_tree_unavailable) }
            } finally {
                refreshing.remove(group.key)
                if (_binding != null) renderPage()
            }
        }
    }

    private fun confirmRemove(group: LocalMusicGroup) {
        val host = activity ?: return
        val folder = group.folders.firstOrNull() ?: return
        PmMinimalDialog.Builder(host).setTitle(getString(R.string.local_music_folder_remove))
            .setMessage(getString(R.string.local_music_folder_remove_message, groupTitle(group)))
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.local_music_folder_remove), ContextCompat.getColor(host, R.color.red)) {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { songStore.removeFolder(folder) }
                        reload()
                        activity?.let { PmMessage.success(it, R.string.local_music_folder_removed) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        activity?.let { PmMessage.error(it, R.string.local_music_library_failed) }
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
            activity?.let { PmMessage.warning(it, R.string.local_music_tree_picker_missing) }
        }
    }

    private fun launchScan(tree: String? = null) {
        val host = activity ?: return
        AppActivityTransitions.launchDrawerPage(
            host,
            scanLauncher,
            Intent(host, LocalMusicScanActivity::class.java).apply {
                if (tree != null) putExtra(LocalMusicScanActivity.EXTRA_TREE, tree)
            },
        )
    }

    private fun openEditLocalMusic(initialSong: SongInfo? = null) {
        val host = activity ?: return
        if (model.cloud || host.isFinishing || host.isDestroyed) return
        if (initialSong != null && !batchGuard.acquire()) return
        AppActivityTransitions.launchDrawerPage(
            host,
            editLauncher,
            Intent(host, LocalMusicEditActivity::class.java).apply {
                putExtra(LocalMusicEditActivity.EXTRA_INITIAL_SONG_ID, initialSong?.id)
                putExtra(LocalMusicEditActivity.EXTRA_GROUP_KEY, currentGroup()?.key)
            },
        )
    }

    private fun showSongMenu(anchor: View, track: LocalLibraryTrack, isStillBound: () -> Boolean) {
        val host = activity as? BaseDownloadActivity ?: return
        val song = track.song
        val page = pageKey()
        songMenuJob?.cancel()
        popup?.dismissImmediate()
        songMenuJob = viewLifecycleOwner.lifecycleScope.launch {
            val original = host.resolveOnlineSong(song)
            if (!isStillBound() || page != pageKey() || !viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@launch
            }
            val comments = if (SongOnlineAction.COMMENTS.isAvailable(original)) {
                listOf(ActionMenuItem(R.drawable.ic_sider_feedback_24, getString(R.string.view_song_comments)) {
                    host.runOnlineSongAction(song, SongOnlineAction.COMMENTS, original)
                })
            } else emptyList()
            val matchMedia = if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH && !model.cloud) {
                listOf(ActionMenuItem(R.drawable.ic_lyric_setting, getString(R.string.local_music_song_match_media)) {
                    LocalMediaMatchOptionsSheet.open(
                        activity = host,
                        scheduler = mediaMatchScheduler,
                        store = mediaMatchTasks,
                        scopeType = "single",
                        scopeLabel = song.name.ifBlank { getString(R.string.local_song_detail_match_scope) },
                        tracks = listOf(track),
                    )
                })
            } else emptyList()
            popup = SongMoreMenu.showAnchored(
                anchor = anchor,
                activity = host,
                song = song,
                deps = SongMoreMenuDependencies(
                    musicController = musicController,
                    loveManager = loveManager,
                    playlistCollectionManager = playlists,
                    onDownloadClick = { host.runOnlineSongAction(song, SongOnlineAction.DOWNLOAD, it) },
                    showDownload = original != null,
                    showShare = original != null,
                    onShareClick = { host.runOnlineSongAction(song, SongOnlineAction.SHARE, it) },
                    extraItems = comments + matchMedia + localSongRemoveAction(track, model, songFileDeleteLauncher),
                    onlineSong = original,
                ),
            )
        }
    }

    private fun playSong(song: SongInfo?) {
        val host = activity ?: return
        val page = pageKey()
        val group = currentGroup()
        val requested = song?.id
        checkingPlayback?.cancel()
        checkingPlayback = viewLifecycleOwner.lifecycleScope.launch {
            val tracks = try {
                model.playbackTracks(group)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity?.let { PmMessage.warning(it, R.string.local_music_library_failed) }
                return@launch
            }
            val index = withContext(Dispatchers.IO) {
                tracks.indexOfFirst { track ->
                    (requested == null || requested == track.song.id) &&
                        runCatching { DownloadReadAccess.openInput(host, track.reference).close() }.isSuccess
                }
            }
            if (page != pageKey()) return@launch
            if (index < 0) {
                activity?.let { PmMessage.warning(it, R.string.local_music_track_unavailable) }
                model.refreshDownloads()
                return@launch
            }
            val queue = tracks.map { it.song }
            if (page != pageKey()) return@launch
            musicController.setPlayListLazy(queue, startIndex = index, sourceId = "local_music")
        }
    }

    private fun reload() {
        covers?.clear()
        model.reload()
    }

    private fun currentCloudPlatform(): PersonalCloudPlatform =
        if (model.cloudPlatform == 1) PersonalCloudPlatform.WY else PersonalCloudPlatform.KG

    private fun launchCloudLogin(platform: PersonalCloudPlatform) {
        val host = activity ?: return
        val intent = when (platform) {
            PersonalCloudPlatform.KG -> PlaylistImportActivity.kugouLoginIntent(host)
            PersonalCloudPlatform.WY -> WyWebPlaylistLoginActivity.loginIntent(host)
        }
        if (AppActivityTransitions.canOpenDrawer(host)) {
            AppActivityTransitions.launchDrawerPage(host, cloudLoginLauncher, intent)
        } else {
            cloudLoginLauncher.launch(intent)
            PlaylistLoginNavTransitions.applyOpenFromCaller(host)
        }
    }

    private fun openUploadLocalPicker(platform: PersonalCloudPlatform) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        viewLifecycleOwner.lifecycleScope.launch {
            val localTracks = withContext(Dispatchers.IO) { localLibrary.queryTracks() }
            if (_binding == null) return@launch
            if (localTracks.isEmpty()) {
                activity?.let { PmMessage.warning(it, R.string.personal_cloud_upload_local_empty) }
                return@launch
            }
            cloudBatchController?.openPickLocalForUpload(platform, localTracks)
            showOverlayLayer(OverlayPage.CLOUD_BATCH, binding.cloudBatchLayer.root)
        }
    }

    private fun openUploadFilePicker(platform: PersonalCloudPlatform) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        pendingUploadPlatform = platform
        try {
            cloudFilePickerLauncher.launch(arrayOf("audio/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            activity?.let { PmMessage.warning(it, R.string.local_music_tree_picker_missing) }
        }
    }

    private fun openUploadQueueOverlay(preferActiveTab: Boolean?) {
        val b = _binding ?: return
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        when (preferActiveTab) {
            true -> uploadQueueController?.selectTab(0)
            false -> uploadQueueController?.selectTab(1)
            null -> uploadQueueController?.selectDefaultTabForOpen()
        }
        showOverlayLayer(OverlayPage.UPLOAD_QUEUE, b.uploadQueueLayer.root)
    }

    private fun openCloudBatchOverlay(
        platform: PersonalCloudPlatform,
        tracks: List<PersonalCloudTrack>,
        initialStableKey: String? = null,
    ) {
        val host = activity ?: return
        val b = _binding ?: return
        if (!cloudModel.stateFlow(platform).value.loggedIn) {
            PmMessage.warning(host, R.string.personal_cloud_unauth_hint)
            return
        }
        if (tracks.isEmpty()) {
            PmMessage.warning(host, R.string.personal_cloud_empty_list)
            return
        }
        cloudBatchController?.openCloudManage(platform, tracks, initialStableKey)
        showOverlayLayer(OverlayPage.CLOUD_BATCH, b.cloudBatchLayer.root)
    }

    private fun showOverlayLayer(page: OverlayPage, target: View) {
        val b = _binding ?: return
        if (layerAnimator?.closingDetail == true) return
        hideKeyboard()
        cloudControllers.forEach {
            it.hideKeyboard()
            it.dismissPopup()
        }
        popup?.dismissImmediate()
        val prev = activeOverlay
        if (prev == page && target.isVisible) return
        if (prev == OverlayPage.UPLOAD_QUEUE && page != OverlayPage.UPLOAD_QUEUE) {
            b.uploadQueueLayer.root.visibility = View.GONE
            b.uploadQueueLayer.root.translationX = 0f
        }
        if (prev == OverlayPage.CLOUD_BATCH && page != OverlayPage.CLOUD_BATCH) {
            b.cloudBatchLayer.root.visibility = View.GONE
            b.cloudBatchLayer.root.translationX = 0f
        }
        activeOverlay = page
        syncMiniPlayerVisibility()
        layerAnimator?.animateOverlayTransition(target, show = true)
    }

    private fun closeOverlayLayer(onClosed: (() -> Unit)? = null) {
        val b = _binding ?: return
        val current = activeOverlay
        if (current == OverlayPage.NONE) {
            onClosed?.invoke()
            return
        }
        val target = when (current) {
            OverlayPage.UPLOAD_QUEUE -> {
                uploadQueueController?.hideKeyboard()
                b.uploadQueueLayer.root
            }
            OverlayPage.CLOUD_BATCH -> {
                cloudBatchController?.hideKeyboard()
                b.cloudBatchLayer.root
            }
            OverlayPage.NONE -> return
        }
        layerAnimator?.animateOverlayTransition(target, show = false) {
            activeOverlay = OverlayPage.NONE
            syncMiniPlayerVisibility()
            onClosed?.invoke()
        }
    }

    private fun renderUploadQueueBadge(activeCount: Int) {
        val b = _binding ?: return
        b.uploadQueueBadge.isVisible = activeCount > 0
        b.uploadQueueBadge.text = if (activeCount > 99) "99+" else activeCount.toString()
        b.uploadQueueButton.contentDescription = if (activeCount > 0) {
            getString(R.string.personal_cloud_upload_queue_entry_desc, activeCount)
        } else {
            getString(R.string.personal_cloud_upload_queue_title)
        }
    }

    private fun playCloudTracks(tracks: List<PersonalCloudTrack>, startIndex: Int) {
        val playable = tracks.filter { it.song.playable }
        if (playable.isEmpty()) {
            activity?.let { PmMessage.warning(it, R.string.local_music_track_unavailable) }
            return
        }
        val targetTrack = tracks.getOrNull(startIndex)
        val idx = if (targetTrack != null) {
            playable.indexOfFirst { it.stableKey == targetTrack.stableKey }.coerceAtLeast(0)
        } else 0
        musicController.setPlayListLazy(playable.map { it.song }, startIndex = idx, sourceId = "personal_cloud_${currentCloudPlatform().sourceKey}")
    }

    private fun showCloudTrackMenu(anchor: View, track: PersonalCloudTrack) {
        val host = activity as? BaseDownloadActivity ?: return
        val deleteAction = ActionMenuItem(
            iconRes = R.drawable.ic_delete_24,
            text = getString(R.string.delete),
            colorRes = R.color.pm_dialog_danger,
        ) { confirmDeleteSingleCloudTrack(track) }
        popup = SongMoreMenu.showAnchored(
            anchor = anchor,
            activity = host,
            song = track.song,
            deps = SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlists,
                onDownloadClick = { host.startSongDownloadFlow(it) },
                showDownload = true,
                showShare = true,
                extraItems = listOf(deleteAction),
            ),
        )
    }

    private fun confirmDeleteSingleCloudTrack(track: PersonalCloudTrack) {
        val host = activity ?: return
        PmMinimalDialog.Builder(host)
            .setTitle(getString(R.string.personal_cloud_delete_title))
            .setMessage(getString(R.string.personal_cloud_delete_single_msg, track.platform.name, track.song.name))
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.delete), ContextCompat.getColor(host, R.color.pm_dialog_danger)) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = cloudModel.deleteTracks(track.platform, listOf(track))
                    val liveHost = activity ?: return@launch
                    result.onSuccess { del ->
                        if (del.succeededKeys.isNotEmpty()) {
                            PmMessage.success(liveHost, getString(R.string.personal_cloud_delete_done, del.succeededKeys.size))
                        } else {
                            PmMessage.error(liveHost, R.string.personal_cloud_delete_failed)
                        }
                    }.onFailure { err ->
                        PmMessage.error(liveHost, err.message ?: getString(R.string.personal_cloud_delete_failed))
                    }
                }
            }
            .show()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()

    override fun onDestroyView() {
        if (useSharedMiniPlayer) {
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, false)
        }
        miniPlayerLift?.reset()
        miniPlayerLift = null
        cloudBatchImeHandle?.dispose()
        cloudBatchImeHandle = null
        enterTransitionDeferrer.reset()
        pendingDownloadsRefresh = false
        cloudStateJob?.cancel()
        cloudStateJob = null
        cloudPagerMounted = false
        cloudPlaybackObserved = false
        imeBindingHandle?.dispose()
        imeBindingHandle = null
        sorting?.dismiss()
        sorting = null
        layerAnimator?.cancelAll()
        layerAnimator = null
        songMenuJob?.cancel()
        groupCoverJob?.cancel()
        checkingPlayback?.cancel()
        popup?.dismissImmediate()
        popup = null
        miniPlayer?.onDestroy()
        miniPlayer = null
        cloudControllers.forEach { it.dispose() }
        cloudControllers = emptyList()
        uploadQueueController?.dispose()
        uploadQueueController = null
        cloudBatchController?.dispose()
        cloudBatchController = null
        localPager?.unregisterOnPageChangeCallback(localPageCallback)
        cloudPager?.unregisterOnPageChangeCallback(cloudPageCallback)
        primaryMotion?.dispose()
        primaryMotion = null
        subMotion?.dispose()
        subMotion = null
        mainSearchMotion?.dispose()
        mainSearchMotion = null
        detailSearchMotion?.dispose()
        detailSearchMotion = null
        localPager?.adapter = null
        cloudPager?.adapter = null
        localPages.forEach { it.localSongs.adapter = null }
        localPages = emptyList()
        cloudPages = emptyList()
        _binding?.localSongs?.adapter = null
        localPager = null
        cloudPager = null
        covers = null
        songs = null
        allSongs = null
        detailLayout = null
        groupAdapters = emptyMap()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val ROUTE_TAG = "local_music"
        private const val ARG_INITIAL_TAB = "cn.partialy.pm.arg.LOCAL_MUSIC_TAB"
        private const val STATE_REAUTHORIZE = "reauthorize"

        fun newInstance(
            initialTab: Int = LocalMusicActivity.TAB_LOCAL,
            hostedInMain: Boolean = false,
        ) = LocalMusicFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_INITIAL_TAB, initialTab)
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
