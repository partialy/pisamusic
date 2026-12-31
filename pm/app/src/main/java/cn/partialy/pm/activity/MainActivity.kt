package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionDispatcher
import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityMainBinding
import cn.partialy.pm.databinding.MainDrawerContentBinding
import cn.partialy.pm.ui.drawer.DrawerDynamicMenusController
import cn.partialy.pm.ui.drawer.DrawerQuickActions
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainStartupCoordinator
import cn.partialy.pm.ui.home.FeedbackReplyCoordinator
import cn.partialy.pm.feedback.FeedbackUnreadStore
import cn.partialy.pm.announcement.AnnouncementDetailBottomSheet
import cn.partialy.pm.directmessage.DirectMessageCheckSource
import cn.partialy.pm.directmessage.DirectMessageCoordinator
import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.SleepTimerRules
import cn.partialy.pm.player.SleepTimerState
import cn.partialy.pm.listen.ListenTogetherScanLink
import cn.partialy.pm.listening.ListeningManager
import cn.partialy.pm.share.ShareLink
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.StartupSnapshotStore
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.sync.SyncManager
import cn.partialy.pm.ui.dialog.PlaylistLinkImportDialog
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeFragment
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.navigation.MainSecondaryPageNavigator
import cn.partialy.pm.ui.navigation.PmFragmentTransitionSpec
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.isTabletSecondaryDrawerMode
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.home.MainBottomChromeController
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.home.MiniPlayerPageTransition
import cn.partialy.pm.ui.home.TabletTopChromeHost
import cn.partialy.pm.ui.home.TabletTopChromeSlot
import cn.partialy.pm.ui.widget.PmTabletTopNavBarView
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.search.SearchFragment
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedFragment
import cn.partialy.pm.ui.mine.MinePageHost
import cn.partialy.pm.ui.mine.MineRefreshedFragment
import cn.partialy.pm.ui.home.drawerSwipeContains
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.AndroidEntryPoint
import coil.load
import coil.transform.CircleCropTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt


@AndroidEntryPoint
class MainActivity : BaseDownloadActivity(), MainBottomChromeHost, PmSecondaryPageHost, TabletTopChromeHost {
    protected override val defaultActivityTransitionEnabled: Boolean = false

    private lateinit var binding: ActivityMainBinding
    private lateinit var bottomChromeController: MainBottomChromeController
    private lateinit var topLevelPageTransition: cn.partialy.pm.ui.home.TopLevelPageTransitionController
    private lateinit var secondaryPageNavigator: MainSecondaryPageNavigator

    override val bottomContentInsetFlow: StateFlow<Int>
        get() = bottomChromeController.bottomContentInsetFlow

    override val secondaryBottomContentInsetFlow: StateFlow<Int>
        get() = bottomChromeController.secondaryBottomContentInsetFlow

    override val hasSecondaryPages: Boolean
        get() = ::secondaryPageNavigator.isInitialized && secondaryPageNavigator.hasPages

    override val leftContentInsetFlow: StateFlow<Int>
        get() = bottomChromeController.leftContentInsetFlow

    override val isTabletTopNavMode: Boolean
        get() = PmAdaptiveMetrics.isTabletTopNavMode(this)

    private val _tabletTopChromeReservedHeightFlow = MutableStateFlow(0)
    override val tabletTopChromeReservedHeightFlow: StateFlow<Int>
        get() = _tabletTopChromeReservedHeightFlow.asStateFlow()
    private val _tabletTopChromeSlotFlow = MutableStateFlow<TabletTopChromeSlot?>(null)
    override val tabletTopChromeSlotFlow: StateFlow<TabletTopChromeSlot?> = _tabletTopChromeSlotFlow.asStateFlow()

    private var tabletTopChromeCollapsedForSearch = false
    private var tabletTopChromeHiddenForRoam = false
    private var tabletTopChromeSampleBottomPx = 0
    private var tabletTopBackdropFramePending = false
    private val tabletTopBackdropFrame = Runnable {
        tabletTopBackdropFramePending = false
        notifyTabletTopChromeBackdropChanged()
    }
    private var pendingNarrowSearchArgs: Bundle? = null
    private var latestSafeTopPx = 0
    private lateinit var topLevelSearchBackCallback: OnBackPressedCallback

    @Inject
    lateinit var systemRepository: SystemRepository

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var startupSnapshotStore: StartupSnapshotStore

    @Inject lateinit var wyCookieRepository: WyCookieRepository
    @Inject lateinit var musicServicePlaylistRepository: cn.partialy.pm.network.musicservice.MusicServiceRepository

    @Inject
    lateinit var thirdPartyAccountsRepository: ThirdPartyAccountsRepository

    @Inject
    lateinit var syncManager: SyncManager

    @Inject
    lateinit var listeningManager: ListeningManager

    @Inject
    lateinit var directMessageCoordinator: DirectMessageCoordinator

    @Inject
    lateinit var feedbackReplyCoordinator: FeedbackReplyCoordinator

    @Inject
    lateinit var sleepTimerManager: SleepTimerManager

    @Inject
    lateinit var sidebarMenuRepository: SidebarMenuRepository

    @Inject
    lateinit var imSessionCoordinator: cn.partialy.pm.im.ImSessionCoordinator

    private val baseBottomNavPadding by lazy { (resources.displayMetrics.density * 8).toInt() }
    private var homeMiniPlayerBinder: HomeMiniPlayerBinder? = null
    private var startupCoordinator: MainStartupCoordinator? = null
    private val permissionGuide = cn.partialy.pm.permission.FirstLaunchPermissionCoordinator(
        activity = this,
        onGuideIdle = { tryShowBottomNavGuideIfReady() },
    )
    private var startupNoticesFinished = false
    private var skipFeatureGuideForLaunchAction = false
    private var isDrawerActive = false

    private lateinit var roamBackCallback: OnBackPressedCallback
    private lateinit var secondaryPageBackCallback: OnBackPressedCallback
    private lateinit var drawerBackCallback: OnBackPressedCallback

    private var drawerContentBinding: MainDrawerContentBinding? = null
    private var drawerQuickActions: DrawerQuickActions? = null
    private var drawerDynamicMenusController: DrawerDynamicMenusController? = null
    private var feedbackUnreadJob: Job? = null
    private var notificationUnreadJob: Job? = null
    private var imeBinding: PmImeBindingHandle? = null

    @javax.inject.Inject lateinit var nfcCoordinator: cn.partialy.pm.nfc.NfcActionCoordinator

    private var localModeReason: String? = null
    private var switchingToLocalMode = false
    private var currentTopLevelDestination = MainTopLevelDestination.HOME
    private var lastNonRoamDestination = MainTopLevelDestination.HOME
    private var topLevelPrewarmScheduled = false
    private var topLevelPrewarmRunnable: Runnable? = null
    private var topLevelPrewarmIdleHandler: android.os.MessageQueue.IdleHandler? = null
    private val pendingPrewarmDestinations = ArrayDeque<MainTopLevelDestination>()

    private val drawerScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            PmMessage.info(this, R.string.drawer_scan_cancelled)
        } else {
            handleScanContent(contents)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsPrefs.ensureBottomNavConfigMigrated(this)
        startupNoticesFinished = savedInstanceState?.getBoolean(STATE_STARTUP_NOTICES_FINISHED) == true
        currentTopLevelDestination = MainTopLevelDestination.restore(
            savedInstanceState?.getString(STATE_TOP_LEVEL_DESTINATION),
        )
        lastNonRoamDestination = MainTopLevelDestination.restoreNonRoam(
            savedInstanceState?.getString(STATE_LAST_NON_ROAM_DESTINATION),
        )
        val restoreNarrowSearch = !isTabletTopNavMode && currentTopLevelDestination == MainTopLevelDestination.SEARCH
        if (restoreNarrowSearch) currentTopLevelDestination = MainTopLevelDestination.HOME
        if (!isTabletTopNavMode && lastNonRoamDestination == MainTopLevelDestination.SEARCH) {
            lastNonRoamDestination = MainTopLevelDestination.HOME
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        val tabletDrawersAboveChrome = isTabletTopNavMode && isTabletSecondaryDrawerMode()
        if (tabletDrawersAboveChrome) placeTabletDrawersAboveChrome()
        setContentView(binding.root)
        bottomChromeController = MainBottomChromeController(
            binding = binding,
            baseBottomNavPadding = baseBottomNavPadding,
            isPageTransitionActive = { miniPlayerPage?.isTransitionActive == true },
            onStructureChanged = { miniPlayerPage?.prepareNavigation() },
        ).apply {
            onRoamBackClick = { exitRoamContent(animate = true) }
            onTopBackdropInvalidated = { target -> scheduleTabletTopBackdropRefresh(target) }
            attach()
        }
        topLevelPageTransition = cn.partialy.pm.ui.home.TopLevelPageTransitionController(
            containers = mapOf(
                MainTopLevelDestination.HOME to binding.homeRefreshedContainer,
                MainTopLevelDestination.FM to binding.fmContainer,
                MainTopLevelDestination.ROAM to binding.roamContainer,
                MainTopLevelDestination.DISCOVER to binding.discoverContainer,
                MainTopLevelDestination.MINE to binding.mineContainer,
                MainTopLevelDestination.SEARCH to binding.searchContainer,
            ),
            hostContainer = binding.mainContentBackdrop,
            onFrameChanged = {
                bottomChromeController.notifyBottomChromeBackdropChanged()
                notifyTabletTopChromeBackdropChanged()
            },
            onRoamMorphChanged = { progress -> bottomChromeController.setRoamMorphProgress(progress) },
            onRoamForegroundChanged = { active ->
                (supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment)
                    ?.onRoamForegroundChanged(active)
            },
            roamTransitionLayersProvider = {
                (supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment)
                    ?.transitionLayers()
            },
            onTransitionSettled = { destination ->
                if (destination == currentTopLevelDestination &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    when (destination) {
                        MainTopLevelDestination.FM -> {
                            (supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment)
                                ?.onFmForegroundChanged(true)
                        }
                        MainTopLevelDestination.DISCOVER -> {
                            (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
                                ?.onDiscoverForegroundChanged(true)
                        }
                        MainTopLevelDestination.MINE -> {
                            (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
                                ?.onMineForegroundChanged(true)
                        }
                        MainTopLevelDestination.SEARCH -> {
                            (supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment)
                                ?.onTopLevelForegroundChanged(true)
                        }
                        else -> Unit
                    }
                }
                warmUpOffscreenTabsFor(destination)
            },
        )
        applyTopLevelContainerVisibility(currentTopLevelDestination, animate = false)
        secondaryPageNavigator = MainSecondaryPageNavigator(
            activity = this,
            fragmentManager = supportFragmentManager,
            overlayContainer = binding.secondaryPageOverlay,
            drawerScrimView = binding.secondaryDrawerScrim,
            drawerHostView = binding.secondaryDrawerHost,
            container = binding.secondaryPageContainer,
            isTabletDrawerMode = isTabletSecondaryDrawerMode(),
            rootContentProvider = { currentTopLevelContainerView() },
            onChromeStateChanged = { pageProgress, miniHideProgress, rootSuppressesMini ->
                if (!tabletDrawersAboveChrome) {
                    bottomChromeController.setSecondaryChromeState(
                        pageProgress = pageProgress,
                        miniHideProgress = miniHideProgress,
                        rootTransitionSuppressesMini = rootSuppressesMini,
                    )
                }
            },
            onStackStateChanged = { hasPages ->
                if (::secondaryPageBackCallback.isInitialized) {
                    secondaryPageBackCallback.isEnabled = hasPages
                }
            },
            onFrameChanged = {
                if (!tabletDrawersAboveChrome) bottomChromeController.notifyBottomChromeBackdropChanged()
            },
            onReturnedToRoot = { handleReturnedFromSecondaryStack() },
            onMiniPlayerSuppressedAnimated = { suppressed ->
                bottomChromeController.setSecondaryMiniPlayerSuppressed(suppressed, animate = true)
            },
            onBeginMiniPlayerTransition = bottomChromeController::beginSecondaryMiniPlayerTransition,
            onTabletDrawerProgressChanged = if (tabletDrawersAboveChrome) null else bottomChromeController::setTabletDrawerProgress,
        )
        super.onCreate(savedInstanceState)
        pendingNarrowSearchArgs = savedInstanceState?.getBundle(STATE_PENDING_NARROW_SEARCH)
        if (!isTabletTopNavMode) {
            val oldSearch = supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
            if (restoreNarrowSearch) {
                pendingNarrowSearchArgs = SearchFragment.argumentsForNarrowWindow(
                    oldSearch?.arguments,
                    savedInstanceState?.getBundle(STATE_TOP_LEVEL_SEARCH),
                )
            }
            if (oldSearch != null) {
                supportFragmentManager.beginTransaction().remove(oldSearch).commitNow()
            }
        }
        setupDrawerBackCallbackIfNeeded()

        // Hilt 字段注入（如 nfcCoordinator）在 super.onCreate 中完成，须在其后读取
        skipFeatureGuideForLaunchAction = intent.getStringExtra(EXTRA_SETTINGS_ACTION) == ACTION_SETTINGS_ANNOUNCEMENTS ||
            intent.getBooleanExtra(EXTRA_OPEN_DISCOVER, false) ||
            PlayerLaunchRequest.isPending(intent) ||
            MainNavigationRequest.hasPending(intent) ||
            nfcCoordinator.hasPending() ||
            !intent.getStringExtra(EXTRA_SCAN_LINK).isNullOrBlank()

        applyLocalModeFromIntent(intent)
        if (PlayerLaunchRequest.isPending(intent) && SettingsPrefs.isLocalModePriorityEnabled(this) &&
            !configManager.hasFreshBootstrapInProcess()
        ) {
            configManager.enterLocalMode()
        }
        if (isLocalMode()) configManager.enterLocalMode()

        enableEdgeToEdgeSystemBars(lightStatusBarIcons = true, lightNavigationBarIcons = true)

        ensureHomeMountedForCurrentLayoutMode()
        setupTabletTopChrome()
        setupBottomNavigationBar()
        setupMiniPlayer()
        setupMainDrawer()
        observeSleepTimer()
        observeThirdPartyAccounts()
        observeSidebarMenu()
        applyInsets()
        secondaryPageNavigator.restoreInstanceState(savedInstanceState)

        refreshMineProfile()

        startupCoordinator = MainStartupCoordinator(
            activity = this,
            configManager = configManager,
            startupSnapshotStore = startupSnapshotStore,
            directMessageCoordinator = directMessageCoordinator,
            feedbackReplyCoordinator = feedbackReplyCoordinator,
            imSessionCoordinator = imSessionCoordinator,
            isLocalMode = ::isLocalMode,
            showUnreadAnnouncements = { preloaded -> showUnreadAnnouncementsIfAny(preloaded) },
            onStartupReady = {
                nfcCoordinator.markInitialized()
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) nfcCoordinator.consume(this)
            },
            onStartupFinished = {
                startupNoticesFinished = true
                permissionGuide.markReady()
                tryShowBottomNavGuideIfReady()
            },
        ).also { coordinator ->
            coordinator.startIfNeeded(
                savedInstanceState = savedInstanceState,
                skipStartupNotices = intent.getStringExtra(EXTRA_SETTINGS_ACTION) == ACTION_SETTINGS_ANNOUNCEMENTS ||
                    intent.getBooleanExtra(EXTRA_OPEN_DISCOVER, false) ||
                    PlayerLaunchRequest.isPending(intent) ||
                    MainNavigationRequest.hasPending(intent) ||
                    nfcCoordinator.hasPending() ||
                    savedInstanceState != null,
                needsStartupReady = nfcCoordinator.hasPending() || (savedInstanceState != null && !startupNoticesFinished),
            )
        }

        if (startupNoticesFinished) permissionGuide.markReady()

        loveManager.preloadFromDiskAsync()
        playlistCollectionManager.preloadIndexFromDiskAsync()
        if (!isLocalMode() && syncManager.state().loggedIn) {
            cn.partialy.pm.sync.SyncWorkRunner.requestImmediate(applicationContext)
        }
        listeningManager.onAppStarted()

        if (!cn.partialy.pm.download.storage.DownloadStorageRollout.enabled) {
            DownloadPathManager.createDownloadDirectory(DownloadPathManager.getDownloadPath(this))
        }

        musicController.ensurePlaybackService()

        handlePendingDiscover(intent)
        handlePendingNavigation(intent)
        handlePendingSettingsAction(intent)
        handlePendingScanLink(intent)
        showLocalModeNoticeIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyLocalModeFromIntent(intent)
        if (isLocalMode() && !configManager.isLocalMode()) configManager.enterLocalMode()
        updateDrawerSwitchLocalButton()
        handlePendingDiscover(intent)
        handlePendingNavigation(intent)
        handlePendingSettingsAction(intent)
        handlePendingScanLink(intent)
        showLocalModeNoticeIfNeeded()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_TOP_LEVEL_DESTINATION, currentTopLevelDestination.savedValue)
        outState.putString(STATE_LAST_NON_ROAM_DESTINATION, lastNonRoamDestination.savedValue)
        pendingNarrowSearchArgs?.let { outState.putBundle(STATE_PENDING_NARROW_SEARCH, it) }
        if (currentTopLevelDestination == MainTopLevelDestination.SEARCH) {
            val search = supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
            search?.let { outState.putBundle(STATE_TOP_LEVEL_SEARCH, it.snapshotSearchState()) }
        }
        outState.putBoolean(STATE_STARTUP_NOTICES_FINISHED, startupNoticesFinished)
        if (::secondaryPageNavigator.isInitialized) {
            secondaryPageNavigator.saveInstanceState(outState)
        }
        super.onSaveInstanceState(outState)
    }

    private fun applyLocalModeFromIntent(intent: Intent?) {
        val reason = intent?.getStringExtra(EXTRA_LOCAL_MODE_REASON)?.trim().orEmpty()
        if (reason.isNotEmpty()) localModeReason = reason
    }

    private fun isLocalMode(): Boolean = configManager.isLocalMode() || !localModeReason.isNullOrBlank()

    private fun updateDrawerSwitchLocalButton() {
        val drawer = drawerContentBinding ?: return
        drawer.drawerSwitchLocalButton.isVisible = true
        drawer.drawerSwitchLocalButton.isEnabled = !switchingToLocalMode
        updateDrawerFooterWidths(drawer)
    }

    private fun updateDrawerFooterWidths(drawer: MainDrawerContentBinding) {
        val bar = drawer.drawerBottomBar
        val available = bar.width - bar.paddingLeft - bar.paddingRight
        if (available <= 0) return
        val actions = listOf(
            drawer.drawerSettingsButton,
            drawer.drawerScanButton,
            drawer.drawerFeedbackButton,
            drawer.drawerSwitchLocalButton,
        )
        val preferredWidth = resources.getDimensionPixelSize(R.dimen.main_drawer_footer_action_width)
        val actionWidth = preferredWidth.coerceAtMost(available / actions.count { it.isVisible })
        actions.forEach { action ->
            if (action.layoutParams.width != actionWidth) {
                action.updateLayoutParams<LinearLayout.LayoutParams> { width = actionWidth }
            }
        }
    }

    private fun switchToLocalMode() {
        if (switchingToLocalMode || isFinishing || isDestroyed) return
        switchingToLocalMode = true
        drawerContentBinding?.drawerSwitchLocalButton?.isEnabled = false
        configManager.enterLocalMode()
        LocalMainActivity.start(this, localModeReason = null)
        finish()
    }

    private fun showLocalModeNoticeIfNeeded() {
        localModeReason?.takeIf { it.isNotBlank() } ?: return
        binding.root.post {
            PmMessage.warning(this, R.string.main_local_mode_entered)
        }
    }

    private var lastConsumedNavigationRequestId: String? = null

    private fun handlePendingDiscover(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_DISCOVER, false)) return
        intent.removeExtra(EXTRA_OPEN_DISCOVER)
        runAfterClosingSecondaryPages {
            if (isMainDrawerActive()) closeMainDrawer()
            if (isEmbeddedPlayerOpen()) dismissEmbeddedPlayer(immediate = true)
            showDiscoverContent()
        }
    }

    private fun handlePendingNavigation(intent: Intent) {
        val request = MainNavigationRequest.fromIntent(intent) ?: return
        MainNavigationRequest.clearFromIntent(intent)
        applyNavigationRequest(request)
    }

    internal fun applyNavigationRequest(request: MainNavigationRequest) {
        if (request.requestId == lastConsumedNavigationRequestId) return
        lastConsumedNavigationRequestId = request.requestId
        runAfterClosingSecondaryPages {
            if (isMainDrawerActive()) closeMainDrawer()
            if (isEmbeddedPlayerOpen()) dismissEmbeddedPlayer(immediate = true)
            when (request.destination) {
                MainTopLevelDestination.HOME -> {
                    showHomeContent()
                    request.homeTab?.let { selectHomeTab(it, true) }
                }
                MainTopLevelDestination.FM -> {
                    showFmContent(animate = true, tab = request.fmTab)
                }
                MainTopLevelDestination.ROAM -> {
                    showRoamContent(animate = true, tab = request.roamTab)
                }
                MainTopLevelDestination.DISCOVER -> {
                    val tab = if (!request.faqId.isNullOrBlank() || request.faqSheet != null) {
                        DiscoverNativeFragment.TAB_FAQ
                    } else {
                        request.discoverTab
                    }
                    val discover = showDiscoverContent(tab = tab)
                    if (discover != null) {
                        when {
                            !request.faqId.isNullOrBlank() -> discover.openFaqDetail(request.faqId)
                            request.faqSheet != null -> discover.openFaqSheet(request.faqSheet)
                        }
                    }
                }
                MainTopLevelDestination.MINE -> {
                    val mineHost = showMineContent()
                    request.mineTabKey?.let { mineHost?.selectTab(it, true) }
                }
                MainTopLevelDestination.SEARCH -> {
                    openSearchFromHome()
                }
            }
        }
    }

    private fun handlePendingSettingsAction(intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_SETTINGS_ACTION) ?: return
        intent.removeExtra(EXTRA_SETTINGS_ACTION)
        binding.root.post {
            when (action) {
                ACTION_SETTINGS_ANNOUNCEMENTS -> showPublicInformationDialog()
                ACTION_SETTINGS_CHECK_UPDATE -> showCheckUpdateDialog()
                ACTION_SETTINGS_ABOUT -> showAboutDialog()
            }
        }
    }

    override fun pushSecondaryPage(
        fragment: androidx.fragment.app.Fragment,
        routeTag: String,
        transitionSpec: PmFragmentTransitionSpec?,
    ): Boolean {
        if (!::secondaryPageNavigator.isInitialized) return false
        if (isMainDrawerActive()) closeMainDrawer()
        if (::topLevelPageTransition.isInitialized && topLevelPageTransition.isTransitionRunning) {
            topLevelPageTransition.snapTo(currentTopLevelDestination)
        }
        return secondaryPageNavigator.push(fragment, routeTag, transitionSpec)
    }

    override fun popSecondaryPage(animated: Boolean): Boolean =
        ::secondaryPageNavigator.isInitialized && secondaryPageNavigator.pop(animated)

    override fun closeSecondaryPage(fragment: androidx.fragment.app.Fragment, animated: Boolean) {
        if (::secondaryPageNavigator.isInitialized) {
            secondaryPageNavigator.close(fragment, animated)
        }
    }

    override fun setSecondaryMiniPlayerSuppressed(
        fragment: androidx.fragment.app.Fragment,
        suppressed: Boolean,
    ) {
        if (::secondaryPageNavigator.isInitialized) {
            secondaryPageNavigator.setMiniPlayerSuppressed(fragment, suppressed)
        }
    }

    override fun onEmbeddedPlayerOcclusionChanged(occluded: Boolean) {
        if (!::binding.isInitialized) return
        binding.bottomNavGlassView.setBackdropRecordingPaused(occluded)
        binding.floatingNavView.setBackdropRecordingPaused(occluded)
        binding.leftNavRailView.setBackdropRecordingPaused(occluded)
        binding.tabletTopNavBar.setBackdropRecordingPaused(occluded)
        binding.tabletTopNotificationOrb.setBackdropRecordingPaused(occluded)
        binding.tabletTopMenuOrb.setBackdropRecordingPaused(occluded)
    }

    override fun notifySecondaryEnterContentReady(fragment: androidx.fragment.app.Fragment) {
        if (::secondaryPageNavigator.isInitialized) {
            secondaryPageNavigator.notifyEnterContentReady(fragment)
        }
    }

    private fun handleReturnedFromSecondaryStack() {
        restoreTopLevelSystemBarAppearance()
        if (currentTopLevelDestination == MainTopLevelDestination.MINE) {
            (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
                ?.onMineForegroundChanged(true)
        }
        if (pendingNarrowSearchArgs != null) binding.root.post { restoreNarrowSearchWhenReady() }
    }

    private fun restoreNarrowSearchWhenReady() {
        val args = pendingNarrowSearchArgs ?: return
        if (secondaryPageNavigator.hasPages || supportFragmentManager.isStateSaved) return
        val page = SearchFragment().apply { arguments = args }
        if (pushSecondaryPage(page, SearchFragment.ROUTE_TAG)) pendingNarrowSearchArgs = null
    }

    private fun currentTopLevelContainerView(): View = when (currentTopLevelDestination) {
        MainTopLevelDestination.FM -> binding.fmContainer
        MainTopLevelDestination.ROAM -> binding.roamContainer
        MainTopLevelDestination.DISCOVER -> binding.discoverContainer
        MainTopLevelDestination.MINE -> binding.mineContainer
        MainTopLevelDestination.SEARCH -> binding.searchContainer
        MainTopLevelDestination.HOME -> binding.homeRefreshedContainer
    }

    private fun restoreTopLevelSystemBarAppearance() {
        when (currentTopLevelDestination) {
            MainTopLevelDestination.ROAM -> applyRoamSystemBarAppearance()
            MainTopLevelDestination.MINE -> {
                val mine = supportFragmentManager.findFragmentById(R.id.mineContainer) as? MinePageHost
                mine?.restoreSystemBarStyleForCurrentHeader() ?: applyHomeTabSystemBarAppearance()
            }
            else -> applyHomeTabSystemBarAppearance()
        }
    }

    private fun setupDrawerBackCallbackIfNeeded() {
        if (!::roamBackCallback.isInitialized) {
            roamBackCallback = object : OnBackPressedCallback(currentTopLevelDestination == MainTopLevelDestination.ROAM) {
                override fun handleOnBackPressed() {
                    val handled = (supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment)
                        ?.handleBackPressed() == true
                    if (!handled) exitRoamContent(animate = true)
                }
            }
            onBackPressedDispatcher.addCallback(this, roamBackCallback)
        }
        if (!::secondaryPageBackCallback.isInitialized) {
            secondaryPageBackCallback = object : OnBackPressedCallback(
                ::secondaryPageNavigator.isInitialized && secondaryPageNavigator.hasPages,
            ) {
                override fun handleOnBackPressed() {
                    secondaryPageNavigator.handleBackPressed()
                }
            }
            onBackPressedDispatcher.addCallback(this, secondaryPageBackCallback)
        }
        if (!::topLevelSearchBackCallback.isInitialized) {
            topLevelSearchBackCallback = object : OnBackPressedCallback(
                currentTopLevelDestination == MainTopLevelDestination.SEARCH,
            ) {
                override fun handleOnBackPressed() {
                    val search = supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
                    if (search?.onSecondaryBackPressed() != true) {
                        showHomeContent(animate = true)
                    }
                }
            }
            onBackPressedDispatcher.addCallback(this, topLevelSearchBackCallback)
        }
        if (::drawerBackCallback.isInitialized) return
        drawerBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                closeMainDrawer()
            }
        }
        onBackPressedDispatcher.addCallback(this, drawerBackCallback)
    }

    override fun resolveDefaultEmbeddedPlayerAnchor(): View? {
        if (!::binding.isInitialized) return super.resolveDefaultEmbeddedPlayerAnchor()
        if (::bottomChromeController.isInitialized &&
            bottomChromeController.isMiniPlayerRestingVisible() &&
            binding.homeMiniPlayer.miniPlayerCard.isShown
        ) {
            return binding.homeMiniPlayer.miniPlayerCard
        }
        if (binding.floatingNavView.isShown) {
            binding.floatingNavView.resolvePlayerAnchorView()?.let { return it }
        }
        return binding.homeMiniPlayer.miniPlayerCard.takeIf { it.isShown }
    }

    internal fun openSearchFromHome() {
        if (isTabletTopNavMode) {
            runAfterClosingSecondaryPages { openTopLevelSearch() }
        } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            SearchActivity.start(this)
        } else {
            pendingNarrowSearchArgs = SearchFragment.newArguments(null, null, false)
        }
    }

    internal fun openTopLevelSearch(
        keyword: String? = null,
        source: String? = null,
        preferPlaylist: Boolean = false,
        animate: Boolean = true,
    ): SearchFragment? {
        if (!isTabletTopNavMode) return null
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.SEARCH
        if (changed && !keyword.isNullOrBlank()) {
            cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        }
        currentTopLevelDestination = MainTopLevelDestination.SEARCH
        lastNonRoamDestination = MainTopLevelDestination.SEARCH
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
        if (::topLevelSearchBackCallback.isInitialized) topLevelSearchBackCallback.isEnabled = true
        setTabletTopChromeCollapsedForSearch(false, animate = true)
        syncTabletTopChromeHiddenForRoam(false)
        binding.tabletTopNavBar.setSelectedTab(PmTabletTopNavBarView.Tab.SEARCH, animate = animate)

        var searchFragment = supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
        if (searchFragment == null) {
            val args = SearchFragment.newArguments(keyword, source, preferPlaylist).apply {
                putBoolean(SearchFragment.ARG_TABLET_TOP_LEVEL, true)
            }
            val fragment = SearchFragment().apply { arguments = args }
            supportFragmentManager.beginTransaction()
                .replace(R.id.searchContainer, fragment)
                .commitNowAllowingStateLoss()
            searchFragment = supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
        } else {
            promoteTopLevelFragmentToResumed(searchFragment)
            if (!keyword.isNullOrBlank() || !source.isNullOrBlank()) {
                searchFragment.applyExternalSearch(keyword, source, preferPlaylist)
            }
        }
        applyHomeTabSystemBarAppearance()
        applyTopLevelContainerVisibility(MainTopLevelDestination.SEARCH, animate = animate)
        return searchFragment
    }

    private fun setupTabletTopChrome() {
        val enabled = isTabletTopNavMode
        binding.tabletTopChromeOverlay.isVisible = enabled
        if (!enabled) {
            _tabletTopChromeReservedHeightFlow.value = 0
            return
        }
        binding.tabletTopNotificationOrb.setIcon(R.drawable.ic_notifications_24)
        binding.tabletTopMenuOrb.setIcon(R.drawable.ic_menu_24)
        binding.tabletTopNavBar.bindBackdropSource(binding.mainContentBackdrop, binding.tabletTopChromeOverlay)
        binding.tabletTopNotificationOrb.bindBackdropSource(binding.mainContentBackdrop, binding.tabletTopChromeOverlay)
        binding.tabletTopMenuOrb.bindBackdropSource(binding.mainContentBackdrop, binding.tabletTopChromeOverlay)
        binding.tabletTopNavBar.applyAppearanceFromPrefs()
        binding.tabletTopNotificationOrb.applyAppearanceFromPrefs()
        binding.tabletTopMenuOrb.applyAppearanceFromPrefs()

        binding.tabletTopNavBar.onLeadingPlaceholderClick = {
            PmMessage.info(this, "功能预留中")
        }
        binding.tabletTopNavBar.onTabSelected = { tab ->
            if (miniPlayerPage?.prepareNavigation() != false) {
                runAfterClosingSecondaryPages {
                    when (tab) {
                        PmTabletTopNavBarView.Tab.HOME -> {
                            val alreadyHome = currentTopLevelDestination == MainTopLevelDestination.HOME
                            showHomeContent()
                            selectHomeTab(0, smoothScroll = alreadyHome)
                        }
                        PmTabletTopNavBarView.Tab.FM -> showFmContent()
                        PmTabletTopNavBarView.Tab.DISCOVER -> showDiscoverContent(tab = DiscoverNativeFragment.TAB_FEED)
                        PmTabletTopNavBarView.Tab.MINE -> showMineContent()
                        PmTabletTopNavBarView.Tab.SEARCH -> openTopLevelSearch()
                    }
                }
            }
        }
        binding.tabletTopNavBar.onLongPressOpenStyleSettings = { openBottomNavStyleSettings() }
        binding.tabletTopNotificationOrb.setOnClickListener {
            if (configManager.isLocalMode() || sidebarMenuRepository.state.value.isLocalMode) return@setOnClickListener
            if (AccountSessionStore.read(this).loggedIn) {
                NotificationCenterActivity.start(this)
            } else {
                LoginActivity.start(this)
            }
        }
        binding.tabletTopMenuOrb.setOnClickListener {
            openMainDrawer(binding.tabletTopMenuOrb.morphAnchorView)
        }
        renderTabletTopChromeBadges()
        binding.tabletTopChromeOverlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncTabletTopChromeReservedHeight()
        }
        binding.tabletTopNavBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncTabletTopChromeReservedHeight()
            bottomChromeController.updateTabletMiniPlayerAnchor()
        }
        syncTabletTopChromeReservedHeight()
    }

    private fun placeTabletDrawersAboveChrome() {
        val stage = binding.mainDrawerStage
        val secondaryOverlay = binding.secondaryPageOverlay
        val secondaryScrim = binding.secondaryDrawerScrim
        // 遮罩留在页面内，卡片范围以外的悬浮控件继续接收点击。
        secondaryOverlay.removeView(secondaryScrim)
        secondaryScrim.translationZ = secondaryOverlay.translationZ
        binding.mainContentBackdrop.addView(
            secondaryScrim,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // 与内容页同级，覆盖迷你播放器绘制在内容页 overlay 中的外阴影。
        secondaryOverlay.translationZ = 0f
        listOf(secondaryOverlay, binding.tabletMorphDrawerOverlay)
            .forEach { layer ->
                (layer.parent as ViewGroup).removeView(layer)
                stage.addView(
                    layer,
                    stage.indexOfChild(binding.mainDrawerCloseArea),
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
    }

    private fun syncTabletTopChromeReservedHeight() {
        if (!isTabletTopNavMode) {
            _tabletTopChromeReservedHeightFlow.value = 0
            return
        }
        val overlay = binding.tabletTopChromeOverlay
        val nav = binding.tabletTopNavBar
        val rowHeight = nav.height.takeIf { it > 0 }
            ?: resources.getDimensionPixelSize(R.dimen.pm_tablet_top_chrome_height)
        val reservedHeight = latestSafeTopPx + rowHeight
        val heightChanged = _tabletTopChromeReservedHeightFlow.value != reservedHeight
        _tabletTopChromeReservedHeightFlow.value = reservedHeight
        // 包含玻璃底边外的模糊采样范围。
        tabletTopChromeSampleBottomPx = reservedHeight + (16f * resources.displayMetrics.density).roundToInt()
        if (nav.width > 0 && overlay.width > 0) {
            val leadingWidth = if (overlay.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                overlay.width - nav.right
            } else {
                nav.left
            }
            val slot = TabletTopChromeSlot(leadingWidth, rowHeight)
            val slotChanged = _tabletTopChromeSlotFlow.value != slot
            _tabletTopChromeSlotFlow.value = slot
            if (heightChanged || slotChanged) {
                notifyTabletTopChromeBackdropChanged()
            }
        }
    }

    override fun setTabletTopChromeCollapsedForSearch(collapsed: Boolean, animate: Boolean) {
        if (!isTabletTopNavMode) return
        if (tabletTopChromeCollapsedForSearch == collapsed && animate) return
        tabletTopChromeCollapsedForSearch = collapsed
        applyTabletTopChromeVisibilityTransform(animate = animate)
    }

    private fun syncTabletTopChromeHiddenForRoam(hidden: Boolean, animate: Boolean = true) {
        if (!isTabletTopNavMode) return
        if (tabletTopChromeHiddenForRoam == hidden) return
        tabletTopChromeHiddenForRoam = hidden
        applyTabletTopChromeVisibilityTransform(animate = animate)
    }

    private fun applyTabletTopChromeVisibilityTransform(animate: Boolean) {
        val overlay = binding.tabletTopChromeOverlay
        if (!isTabletTopNavMode) return
        val shouldHide = tabletTopChromeCollapsedForSearch || tabletTopChromeHiddenForRoam
        val targetY = if (shouldHide) -(overlay.height.takeIf { it > 0 } ?: (84f * resources.displayMetrics.density).toInt()).toFloat() else 0f
        val targetAlpha = if (shouldHide) 0f else 1f
        overlay.animate().cancel()
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            overlay.translationY = targetY
            overlay.alpha = targetAlpha
            overlay.isEnabled = !shouldHide
            overlay.isVisible = !shouldHide
            if (!shouldHide) notifyTabletTopChromeBackdropChanged()
            return
        }
        if (!shouldHide) {
            overlay.isEnabled = true
            overlay.isVisible = true
            notifyTabletTopChromeBackdropChanged()
        } else {
            overlay.isEnabled = false
        }
        overlay.animate()
            .translationY(targetY)
            .alpha(targetAlpha)
            .setDuration(280L)
            .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
            .withEndAction {
                if (tabletTopChromeCollapsedForSearch || tabletTopChromeHiddenForRoam) {
                    overlay.isVisible = false
                    overlay.isEnabled = false
                } else {
                    overlay.translationY = 0f
                    overlay.isEnabled = true
                    notifyTabletTopChromeBackdropChanged()
                }
            }
            .start()
    }

    override fun openBottomNavStyleSettingsFromTopBar() {
        openBottomNavStyleSettings()
    }

    private fun scheduleTabletTopBackdropRefresh(target: View) {
        val overlay = binding.tabletTopChromeOverlay
        if (tabletTopBackdropFramePending || !overlay.isAttachedToWindow || !overlay.isShown) return
        if (!binding.mainContentBackdrop.isDescendantIntersectingTopRegion(target, tabletTopChromeSampleBottomPx)) return
        tabletTopBackdropFramePending = true
        overlay.postOnAnimation(tabletTopBackdropFrame)
    }

    private fun notifyTabletTopChromeBackdropChanged() {
        if (!isTabletTopNavMode || !::binding.isInitialized) return
        if (tabletTopBackdropFramePending) {
            binding.tabletTopChromeOverlay.removeCallbacks(tabletTopBackdropFrame)
            tabletTopBackdropFramePending = false
        }
        if (binding.tabletTopChromeOverlay.visibility != View.VISIBLE) return
        binding.tabletTopNavBar.notifyBackdropChanged()
        binding.tabletTopNotificationOrb.notifyBackdropChanged()
        binding.tabletTopMenuOrb.notifyBackdropChanged()
    }

    private fun renderTabletTopChromeBadges(state: cn.partialy.pm.ui.drawer.SidebarMenuUiState = sidebarMenuRepository.state.value) {
        if (!isTabletTopNavMode || !::binding.isInitialized) return
        val localMode = configManager.isLocalMode() || state.isLocalMode
        binding.tabletTopNotificationOrb.isVisible = !localMode
        if (!localMode) {
            val loggedIn = AccountSessionStore.read(this).loggedIn
            binding.tabletTopNotificationOrb.setBadgeCount(
                if (loggedIn) NotificationUnreadStore.count else 0,
            )
        }
        when (val display = SidebarMenuBadgeBinder.resolve(state)) {
            is SidebarMenuBadgeBinder.Display.Number -> {
                binding.tabletTopMenuOrb.setRedDotVisible(false)
                binding.tabletTopMenuOrb.setBadgeText(display.text)
            }
            SidebarMenuBadgeBinder.Display.RedDot -> {
                binding.tabletTopMenuOrb.setBadgeText(null)
                binding.tabletTopMenuOrb.setRedDotVisible(true)
            }
            SidebarMenuBadgeBinder.Display.None -> {
                binding.tabletTopMenuOrb.setBadgeText(null)
                binding.tabletTopMenuOrb.setRedDotVisible(false)
            }
        }
    }

    private fun refreshTabletTopChromeAppearance() {
        if (!isTabletTopNavMode || !::binding.isInitialized) return
        binding.tabletTopNavBar.applyAppearanceFromPrefs()
        binding.tabletTopNotificationOrb.applyAppearanceFromPrefs()
        binding.tabletTopMenuOrb.applyAppearanceFromPrefs()
        (supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer) as? HomeRefreshedFragment)
            ?.applyHeaderAppearanceSettings()
        (supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment)
            ?.applyHeaderAppearanceSettings()
        (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
            ?.applyAppearanceSettings()
        (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
            ?.refreshTabletHeaderAppearance()
    }

    private fun ensureHomeMountedForCurrentLayoutMode() {
        setupDrawerBackCallbackIfNeeded()
        val existing = supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer)
        if (existing !is HomeRefreshedFragment) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.homeRefreshedContainer, HomeRefreshedFragment())
                .commitNowAllowingStateLoss()
        }
        topLevelPageTransition.syncIfIdle(currentTopLevelDestination)
    }

    private fun syncHomeLayoutModeIfNeeded() {
        ensureHomeMountedForCurrentLayoutMode()
        val refreshed = supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer) as? HomeRefreshedFragment
        refreshed?.applyHeaderAppearanceSettings()
    }

    private fun selectHomeTab(position: Int, smoothScroll: Boolean = true) {
        ensureHomeMountedForCurrentLayoutMode()
        val refreshed = supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer) as? HomeRefreshedFragment
        refreshed?.selectTab(position, smoothScroll)
    }

    private fun setupBottomNavigationBar() {
        val tabSelected: (PmFloatingBottomNavView.Tab) -> Unit = { tab ->
            if (miniPlayerPage?.prepareNavigation() != false) {
                runAfterClosingSecondaryPages {
                    when (tab) {
                        PmFloatingBottomNavView.Tab.HOME -> {
                            val alreadyHome = currentTopLevelDestination == MainTopLevelDestination.HOME
                            showHomeContent()
                            selectHomeTab(0, smoothScroll = alreadyHome)
                        }
                        PmFloatingBottomNavView.Tab.FM -> showFmContent()
                        PmFloatingBottomNavView.Tab.DISCOVER -> showDiscoverContent(tab = DiscoverNativeFragment.TAB_FEED)
                        PmFloatingBottomNavView.Tab.MINE -> showMineContent()
                    }
                }
            }
        }
        attachClassicBottomNavTab(binding.navHomeContainer) { tabSelected(PmFloatingBottomNavView.Tab.HOME) }
        attachClassicBottomNavTab(binding.navSearchContainer) { tabSelected(PmFloatingBottomNavView.Tab.FM) }
        attachClassicBottomNavTab(binding.navNoteContainer) { tabSelected(PmFloatingBottomNavView.Tab.DISCOVER) }
        attachClassicBottomNavTab(binding.navMineContainer) { tabSelected(PmFloatingBottomNavView.Tab.MINE) }
        binding.floatingNavView.onTabSelected = tabSelected
        binding.leftNavRailView.onTabSelected = tabSelected
        binding.floatingNavView.onRoamBackClick = { exitRoamContent(animate = true) }
        binding.leftNavRailView.onRoamBackClick = { exitRoamContent(animate = true) }
        binding.floatingNavView.onToggleMiniPlayer = {
            if (miniPlayerPage?.prepareNavigation() != false) {
                bottomChromeController.toggleMiniPlayer()
            }
        }
        binding.floatingNavView.onCollapseRequested = {
            bottomChromeController.collapseMiniPlayer(animated = true)
        }
        binding.floatingNavView.onOpenPlayer = {
            if (miniPlayerPage?.prepareNavigation() != false) {
                openEmbeddedPlayer(sourceAnchor = resolveDefaultEmbeddedPlayerAnchor())
            }
        }
        binding.floatingNavView.onLongPressOpenStyleSettings = {
            openBottomNavStyleSettings()
        }
        binding.leftNavRailView.onLongPressOpenStyleSettings = {
            openBottomNavStyleSettings()
        }
        when (currentTopLevelDestination) {
            MainTopLevelDestination.HOME -> showHomeContent(animate = false)
            MainTopLevelDestination.FM -> showFmContent(animate = false)
            MainTopLevelDestination.ROAM -> showRoamContent(animate = false)
            MainTopLevelDestination.DISCOVER -> showDiscoverContent(animate = false)
            MainTopLevelDestination.MINE -> showMineContent(animate = false)
            MainTopLevelDestination.SEARCH -> openTopLevelSearch(animate = false)
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun attachClassicBottomNavTab(target: View, onTap: () -> Unit) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var longPressTriggered = false
        var active = false

        val longPressRunnable = Runnable {
            if (!active || longPressTriggered) return@Runnable
            longPressTriggered = true
            if (SettingsPrefs.isBottomNavLongPressHapticEnabled(this)) {
                target.performHapticFeedback(
                    android.view.HapticFeedbackConstants.LONG_PRESS,
                    android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
            openBottomNavStyleSettings()
        }

        target.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    longPressTriggered = false
                    active = true
                    v.removeCallbacks(longPressRunnable)
                    v.postDelayed(
                        longPressRunnable,
                        cn.partialy.pm.ui.widget.PmFloatingBottomNavView.TAB_LONG_PRESS_DURATION_MS,
                    )
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!active) return@setOnTouchListener false
                    if (kotlin.math.abs(event.x - downX) > slop || kotlin.math.abs(event.y - downY) > slop) {
                        v.removeCallbacks(longPressRunnable)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPressRunnable)
                    val wasLongPressed = longPressTriggered
                    val wasActive = active
                    active = false
                    longPressTriggered = false
                    if (wasActive && !wasLongPressed) {
                        val inside = event.x >= -slop && event.x <= v.width + slop &&
                            event.y >= -slop && event.y <= v.height + slop
                        if (inside) {
                            if (SettingsPrefs.isBottomNavTapHapticEnabled(this)) {
                                v.performHapticFeedback(
                                    android.view.HapticFeedbackConstants.CLOCK_TICK,
                                    android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                            onTap()
                        }
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    active = false
                    longPressTriggered = false
                    true
                }
                else -> false
            }
        }
    }

    private fun openBottomNavStyleSettings() {
        cn.partialy.pm.ui.home.BottomNavFeatureGuide.complete(this)
        cn.partialy.pm.ui.dialog.BottomNavStyleSettingsBottomSheet.show(
            activity = this,
            currentSong = musicController.currentSong.value,
        ) {
            bottomChromeController.sync(isDiscoverActive = isDiscoverContentActive())
            homeMiniPlayerBinder?.refreshAppearance()
            refreshTabletTopChromeAppearance()
            ViewCompat.requestApplyInsets(binding.root)
        }
    }

    private fun tryShowBottomNavGuideIfReady() {
        if (currentTopLevelDestination == MainTopLevelDestination.ROAM) return
        cn.partialy.pm.ui.home.BottomNavFeatureGuide.tryShow(
            activity = this,
            floatingNavView = binding.floatingNavView,
            canShowNow = {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                    hasWindowFocus() &&
                    cn.partialy.pm.ui.home.BottomNavFeatureGuide.isEligible(
                        completed = cn.partialy.pm.ui.home.BottomNavFeatureGuide.isCompleted(this),
                        style = SettingsPrefs.getBottomNavStyle(this),
                        startupNoticesFinished = startupNoticesFinished,
                        hasBlockingLaunchAction = skipFeatureGuideForLaunchAction || nfcCoordinator.hasPending(),
                        permissionGuideBusy = permissionGuide.isRequestingPermissions(),
                        drawerOpen = isDrawerActive,
                    )
            },
        )
    }

    private fun runAfterClosingSecondaryPages(animate: Boolean = true, action: () -> Unit) {
        if (!::secondaryPageNavigator.isInitialized || !secondaryPageNavigator.hasPages ||
            secondaryPageNavigator.clearAll(
                animated = animate && isTabletSecondaryDrawerMode(),
                onDeferredApproval = action,
            )
        ) {
            action()
        } else {
            val selected = when (currentTopLevelDestination) {
                MainTopLevelDestination.FM -> R.id.navSearchContainer
                MainTopLevelDestination.DISCOVER -> R.id.navNoteContainer
                MainTopLevelDestination.MINE -> R.id.navMineContainer
                MainTopLevelDestination.SEARCH -> {
                    if (isTabletTopNavMode) {
                        binding.tabletTopNavBar.setSelectedTab(PmTabletTopNavBarView.Tab.SEARCH, animate = true)
                    }
                    return
                }
                MainTopLevelDestination.HOME, MainTopLevelDestination.ROAM -> R.id.navHomeContainer
            }
            if (currentTopLevelDestination != MainTopLevelDestination.ROAM) selectBottomNavigation(selected)
        }
    }

    private fun showFmContent(
        animate: Boolean = true,
        tab: Int? = null,
    ): cn.partialy.pm.ui.home.fm.FmHostFragment? {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.FM
        if (changed) cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        currentTopLevelDestination = MainTopLevelDestination.FM
        lastNonRoamDestination = MainTopLevelDestination.FM
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
        selectBottomNavigation(R.id.navSearchContainer)

        var fmFragment =
            supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment
        if (fmFragment == null) {
            val fragment = cn.partialy.pm.ui.home.fm.FmHostFragment()
            tab?.let { fragment.selectTab(it, smoothScroll = false) }
            supportFragmentManager.beginTransaction()
                .replace(R.id.fmContainer, fragment)
                .commitNowAllowingStateLoss()
            fmFragment =
                supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment
        } else {
            promoteTopLevelFragmentToResumed(fmFragment)
            if (tab != null) {
                fmFragment.selectTab(tab, smoothScroll = false)
            }
        }
        applyHomeTabSystemBarAppearance()
        applyTopLevelContainerVisibility(MainTopLevelDestination.FM, animate = animate)
        fmFragment?.applyHeaderAppearanceSettings()
        return fmFragment
    }

    private fun showRoamContent(
        animate: Boolean = true,
        tab: Int? = null,
    ): cn.partialy.pm.ui.roam.RoamHostFragment? {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.ROAM
        if (changed) {
            lastNonRoamDestination = MainTopLevelDestination.nextLastNonRoam(
                current = currentTopLevelDestination,
                previousLastNonRoam = lastNonRoamDestination,
            )
            cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        }
        currentTopLevelDestination = MainTopLevelDestination.ROAM

        var roamFragment =
            supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment
        if (roamFragment == null) {
            val fragment = cn.partialy.pm.ui.roam.RoamHostFragment()
            tab?.let { fragment.selectTab(it, smoothScroll = false) }
            supportFragmentManager.beginTransaction()
                .replace(R.id.roamContainer, fragment)
                .commitNowAllowingStateLoss()
            roamFragment =
                supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment
        } else if (tab != null) {
            roamFragment.selectTab(tab, smoothScroll = false)
        }

        applyRoamSystemBarAppearance()
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = true
        applyTopLevelContainerVisibility(MainTopLevelDestination.ROAM, animate = animate)
        return roamFragment
    }

    internal fun exitRoamContent(animate: Boolean = true) {
        if (currentTopLevelDestination != MainTopLevelDestination.ROAM) return
        runAfterClosingSecondaryPages(animate) {
            if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
            when (lastNonRoamDestination) {
                MainTopLevelDestination.FM -> showFmContent(animate = animate)
                MainTopLevelDestination.DISCOVER -> showDiscoverContent(animate = animate)
                MainTopLevelDestination.MINE -> showMineContent(animate = animate)
                else -> showHomeContent(animate = animate)
            }
        }
    }

    private fun applyRoamSystemBarAppearance() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    private fun showHomeContent(animate: Boolean = true) {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.HOME
        if (changed) cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        currentTopLevelDestination = MainTopLevelDestination.HOME
        lastNonRoamDestination = MainTopLevelDestination.HOME
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
        selectBottomNavigation(R.id.navHomeContainer)
        applyHomeTabSystemBarAppearance()
        applyTopLevelContainerVisibility(currentTopLevelDestination, animate = animate)
    }

    internal fun closeDiscoverContent() {
        if (isDiscoverContentActive()) runAfterClosingSecondaryPages { showHomeContent() }
    }

    /**
     * 首页顶栏为浅色背景（或深色模式下为深底）：与 [MineRefreshedFragment] 内根据滚动切换的状态栏样式区分开，
     * 从「我的」返回时必须按当前主题恢复，否则浅色主题下会残留白色状态栏图标。
     */
    private fun applyHomeTabSystemBarAppearance() {
        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
    }

    private fun showMineContent(animate: Boolean = true): MinePageHost? {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.MINE
        if (changed) cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        currentTopLevelDestination = MainTopLevelDestination.MINE
        lastNonRoamDestination = MainTopLevelDestination.MINE
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
        selectBottomNavigation(R.id.navMineContainer)

        val (mineHost, justResumed) = ensureMineFragmentForCurrentLayoutMode()
        applyTopLevelContainerVisibility(currentTopLevelDestination, animate = animate)
        if (!justResumed) {
            mineHost?.refreshProfileBackground()
            mineHost?.refreshAccountHeader()
            mineHost?.restoreSystemBarStyleForCurrentHeader()
        }
        return mineHost
    }

    private fun ensureMineFragmentForCurrentLayoutMode(): Pair<MinePageHost?, Boolean> {
        val existing = supportFragmentManager.findFragmentById(R.id.mineContainer)
        if (existing is MineRefreshedFragment) {
            val promoted = promoteTopLevelFragmentToResumed(existing)
            return existing to promoted
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.mineContainer, MineRefreshedFragment())
            .commitNowAllowingStateLoss()
        return (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MinePageHost) to true
    }

    private fun showDiscoverContent(
        animate: Boolean = true,
        tab: Int? = null,
    ): DiscoverNativeFragment? {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) binding.tabletMorphDrawerOverlay.close()
        val changed = currentTopLevelDestination != MainTopLevelDestination.DISCOVER
        if (changed) cn.partialy.pm.ui.insets.PmImeActions.hide(this, clearFocus = true)
        currentTopLevelDestination = MainTopLevelDestination.DISCOVER
        lastNonRoamDestination = MainTopLevelDestination.DISCOVER
        if (::roamBackCallback.isInitialized) roamBackCallback.isEnabled = false
        selectBottomNavigation(R.id.navNoteContainer)

        var discoverFragment =
            supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment
        val justResumed: Boolean
        if (discoverFragment == null) {
            val fragment = DiscoverNativeFragment()
            tab?.let { fragment.selectTab(it, smoothScroll = false) }
            supportFragmentManager.beginTransaction()
                .replace(R.id.discoverContainer, fragment)
                .commitNowAllowingStateLoss()
            discoverFragment =
                supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment
            justResumed = true
        } else {
            justResumed = promoteTopLevelFragmentToResumed(discoverFragment)
            if (tab != null) {
                discoverFragment.selectTab(tab, smoothScroll = false)
            }
        }
        applyTopLevelContainerVisibility(currentTopLevelDestination, animate = animate)
        if (!justResumed) {
            discoverFragment?.applyAppearanceSettings()
        }
        return discoverFragment
    }

    private fun promoteTopLevelFragmentToResumed(fragment: androidx.fragment.app.Fragment): Boolean {
        if (fragment.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        supportFragmentManager.beginTransaction()
            .setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
            .commitNowAllowingStateLoss()
        return true
    }

    private fun warmUpOffscreenTabsFor(destination: MainTopLevelDestination) {
        when (destination) {
            MainTopLevelDestination.HOME -> {
                (supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer) as? HomeRefreshedFragment)
                    ?.warmUpOffscreenTabsIfNeeded()
            }
            MainTopLevelDestination.FM -> {
                (supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment)
                    ?.warmUpOffscreenTabsIfNeeded()
            }
            MainTopLevelDestination.DISCOVER -> {
                (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
                    ?.warmUpOffscreenTabsIfNeeded()
            }
            MainTopLevelDestination.MINE -> {
                (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
                    ?.warmUpOffscreenTabsIfNeeded()
            }
            else -> Unit
        }
    }

    private fun scheduleTopLevelPrewarmIfNeeded() {
        if (topLevelPrewarmScheduled || isFinishing || isDestroyed) return
        topLevelPrewarmScheduled = true
        pendingPrewarmDestinations.clear()
        listOf(
            MainTopLevelDestination.FM,
            MainTopLevelDestination.DISCOVER,
            MainTopLevelDestination.MINE,
        ).forEach { dest ->
            if (dest != currentTopLevelDestination) {
                pendingPrewarmDestinations.addLast(dest)
            }
        }
        if (pendingPrewarmDestinations.isEmpty()) return
        scheduleNextTopLevelPrewarmStep(delayMs = TOP_LEVEL_PREWARM_INITIAL_DELAY_MS)
    }

    private fun scheduleNextTopLevelPrewarmStep(delayMs: Long) {
        cancelPendingTopLevelPrewarmCallbacks()
        if (pendingPrewarmDestinations.isEmpty() || isFinishing || isDestroyed) return
        val runnable = Runnable {
            topLevelPrewarmRunnable = null
            if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@Runnable
            val idleHandler = android.os.MessageQueue.IdleHandler {
                topLevelPrewarmIdleHandler = null
                performOneTopLevelPrewarmStep()
                false
            }
            topLevelPrewarmIdleHandler = idleHandler
            android.os.Looper.myQueue().addIdleHandler(idleHandler)
        }
        topLevelPrewarmRunnable = runnable
        binding.root.postDelayed(runnable, delayMs)
    }

    private fun performOneTopLevelPrewarmStep() {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (topLevelPageTransition.isTransitionRunning) {
            scheduleNextTopLevelPrewarmStep(delayMs = TOP_LEVEL_PREWARM_STEP_DELAY_MS)
            return
        }
        val next = pendingPrewarmDestinations.removeFirstOrNull() ?: return
        when (next) {
            MainTopLevelDestination.FM -> {
                if (supportFragmentManager.findFragmentById(R.id.fmContainer) == null) {
                    val fragment = cn.partialy.pm.ui.home.fm.FmHostFragment()
                    supportFragmentManager.beginTransaction()
                        .add(R.id.fmContainer, fragment)
                        .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                        .commitNowAllowingStateLoss()
                }
            }
            MainTopLevelDestination.DISCOVER -> {
                if (supportFragmentManager.findFragmentById(R.id.discoverContainer) == null) {
                    val fragment = DiscoverNativeFragment()
                    supportFragmentManager.beginTransaction()
                        .add(R.id.discoverContainer, fragment)
                        .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                        .commitNowAllowingStateLoss()
                }
            }
            MainTopLevelDestination.MINE -> {
                if (supportFragmentManager.findFragmentById(R.id.mineContainer) == null) {
                    val fragment = MineRefreshedFragment()
                    supportFragmentManager.beginTransaction()
                        .add(R.id.mineContainer, fragment)
                        .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                        .commitNowAllowingStateLoss()
                }
            }
            else -> Unit
        }
        if (pendingPrewarmDestinations.isNotEmpty()) {
            scheduleNextTopLevelPrewarmStep(delayMs = TOP_LEVEL_PREWARM_STEP_DELAY_MS)
        } else if (currentTopLevelDestination == MainTopLevelDestination.HOME) {
            warmUpOffscreenTabsFor(MainTopLevelDestination.HOME)
        }
    }

    private fun cancelPendingTopLevelPrewarmCallbacks() {
        topLevelPrewarmRunnable?.let { binding.root.removeCallbacks(it) }
        topLevelPrewarmRunnable = null
        topLevelPrewarmIdleHandler?.let { android.os.Looper.myQueue().removeIdleHandler(it) }
        topLevelPrewarmIdleHandler = null
    }

    private fun applyTopLevelContainerVisibility(
        destination: MainTopLevelDestination,
        animate: Boolean = false,
    ) {
        val fmFragment =
            supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment
        val discoverFragment =
            supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment
        val mineFragment =
            supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment
        val searchFragment =
            supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment
        if (destination != MainTopLevelDestination.FM) {
            fmFragment?.onFmForegroundChanged(false)
        }
        if (destination != MainTopLevelDestination.DISCOVER) {
            discoverFragment?.onDiscoverForegroundChanged(false)
        }
        if (destination != MainTopLevelDestination.MINE) {
            mineFragment?.onMineForegroundChanged(false)
        }
        if (destination != MainTopLevelDestination.SEARCH) {
            searchFragment?.onTopLevelForegroundChanged(false)
            setTabletTopChromeCollapsedForSearch(false, animate = animate)
        }
        if (::topLevelSearchBackCallback.isInitialized) {
            topLevelSearchBackCallback.isEnabled = destination == MainTopLevelDestination.SEARCH
        }
        syncTabletTopChromeHiddenForRoam(destination == MainTopLevelDestination.ROAM, animate = animate)
        topLevelPageTransition.show(destination, animate = animate)
        if (!topLevelPageTransition.isTransitionRunning) {
            when (destination) {
                MainTopLevelDestination.FM -> fmFragment?.onFmForegroundChanged(true)
                MainTopLevelDestination.DISCOVER -> discoverFragment?.onDiscoverForegroundChanged(true)
                MainTopLevelDestination.MINE -> mineFragment?.onMineForegroundChanged(true)
                MainTopLevelDestination.SEARCH -> searchFragment?.onTopLevelForegroundChanged(true)
                else -> Unit
            }
        }
        bottomChromeController.sync(
            isDiscoverActive = destination == MainTopLevelDestination.DISCOVER,
            force = false,
        )
    }

    fun isMineContentActive(): Boolean =
        currentTopLevelDestination == MainTopLevelDestination.MINE

    fun isDiscoverContentActive(): Boolean =
        currentTopLevelDestination == MainTopLevelDestination.DISCOVER

    private fun setupMiniPlayer() {
        homeMiniPlayerBinder = HomeMiniPlayerBinder(
            activity = this,
            mini = binding.homeMiniPlayer,
            musicController = musicController,
            transitionCompanionsProvider = ::collectMiniPlayerTransitionCompanions,
            bounceOnEnter = false,
            restingTranslationYProvider = bottomChromeController::miniPlayerRestingTranslationY,
            cardVisibleProvider = bottomChromeController::isMiniPlayerRestingVisible,
            floatingNavView = binding.floatingNavView,
            leftNavRailView = binding.leftNavRailView,
            isLeftRailDockModeProvider = bottomChromeController::isLeftRailModeActive,
            onCoverDockToggleClick = {
                if (miniPlayerPage?.prepareNavigation() != false) {
                    bottomChromeController.toggleMiniPlayer()
                }
            },
            onUserInteraction = bottomChromeController::onMiniPlayerUserInteraction,
            onCollapseClick = { bottomChromeController.collapseMiniPlayer(animated = true) },
            loveManager = loveManager,
            onMoreSongClick = { song ->
                SongMoreMenu.show(
                    activity = this@MainActivity,
                    song = song,
                    deps = SongMoreMenuDependencies(
                        musicController = musicController,
                        loveManager = loveManager,
                        playlistCollectionManager = playlistCollectionManager,
                        onDownloadClick = ::startSongDownloadFlow,
                    ),
                )
            },
        ).apply {
            setupClicks()
            startObserving(this@MainActivity)
        }
    }

    private fun collectMiniPlayerTransitionCompanions(): List<MiniPlayerPageTransition.CompanionTarget> {
        val list = bottomChromeController.collectBottomTransitionCompanions().toMutableList()
        if (isTabletTopNavMode && binding.tabletTopChromeOverlay.isVisible) {
            list.add(
                MiniPlayerPageTransition.CompanionTarget(
                    binding.tabletTopChromeOverlay,
                    MiniPlayerPageTransition.CompanionTarget.Direction.UP,
                ),
            )
        }
        if (currentTopLevelDestination == MainTopLevelDestination.HOME) {
            val refreshed = supportFragmentManager.findFragmentById(R.id.homeRefreshedContainer) as? HomeRefreshedFragment
            refreshed?.transitionHeaderViews()?.forEach { view ->
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        view,
                        MiniPlayerPageTransition.CompanionTarget.Direction.UP,
                    ),
                )
            }
        } else if (currentTopLevelDestination == MainTopLevelDestination.FM) {
            val fm =
                supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment
            fm?.transitionHeaderViews()?.forEach { view ->
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        view,
                        MiniPlayerPageTransition.CompanionTarget.Direction.UP,
                    ),
                )
            }
        } else if (currentTopLevelDestination == MainTopLevelDestination.DISCOVER) {
            val discover =
                supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment
            discover?.transitionHeaderViews()?.forEach { view ->
                list.add(
                    MiniPlayerPageTransition.CompanionTarget(
                        view,
                        MiniPlayerPageTransition.CompanionTarget.Direction.UP,
                    ),
                )
            }
        }
        return list
    }

    internal fun refreshStartupFromHome() {
        startupCoordinator?.refreshFromHome()
    }

    override fun onResume() {
        super.onResume()
        musicController.ensurePlaybackService()
        if (nfcCoordinator.initialized) nfcCoordinator.consume(this)
        startupCoordinator?.onResume()
        drawerQuickActions?.refresh()
        bindDrawerThirdPartyUi()
        updateDrawerSwitchLocalButton()
        // 回前台立即按当前时间重算侧栏红点规则（跨小时/天/周/月边界）并同步未读数字角标
        sidebarMenuRepository.recomputeForNow()
        syncImSidebarRedDot(sidebarMenuRepository.state.value, imSessionCoordinator.unreadState.value)
        syncNotificationSidebarUnread()
        renderNotificationsEntry()
        syncHomeLayoutModeIfNeeded()
        (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
            ?.applyAppearanceSettings()
        bottomChromeController.sync(isDiscoverActive = isDiscoverContentActive())
        bottomChromeController.onHostResume()
        if (isTabletTopNavMode) {
            binding.tabletTopNavBar.setHostActive(true)
            binding.tabletTopNotificationOrb.setHostActive(true)
            binding.tabletTopMenuOrb.setHostActive(true)
            refreshTabletTopChromeAppearance()
            renderTabletTopChromeBadges()
        }
        if (currentTopLevelDestination == MainTopLevelDestination.FM) {
            applyHomeTabSystemBarAppearance()
            (supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment)?.let {
                it.applyHeaderAppearanceSettings()
                it.onFmForegroundChanged(true)
            }
        }
        if (currentTopLevelDestination == MainTopLevelDestination.DISCOVER) {
            (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
                ?.onDiscoverForegroundChanged(true)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.MINE) {
            (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
                ?.onMineForegroundChanged(true)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.SEARCH) {
            (supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment)
                ?.onTopLevelForegroundChanged(true)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.ROAM) {
            applyRoamSystemBarAppearance()
            (supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment)
                ?.onRoamForegroundChanged(true)
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (PlayerLaunchRequest.isPending(intent) && isLocalMode() && !isFinishing) {
            startActivity(PlayerLaunchRequest.createIntent(this, PlayerLaunchRequest.roomId(intent), localMode = true))
            consumePlayerLaunchIntent()
            finish()
            return
        }
        restoreNarrowSearchWhenReady()
        openPlayerFromLaunchIntent()
        window.decorView.post {
            permissionGuide.refresh()
            tryShowBottomNavGuideIfReady()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            permissionGuide.refresh()
            tryShowBottomNavGuideIfReady()
            scheduleTopLevelPrewarmIfNeeded()
        } else {
            permissionGuide.pause()
        }
    }

    override fun onPause() {
        if (currentTopLevelDestination == MainTopLevelDestination.FM) {
            (supportFragmentManager.findFragmentById(R.id.fmContainer) as? cn.partialy.pm.ui.home.fm.FmHostFragment)
                ?.onFmForegroundChanged(false)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.DISCOVER) {
            (supportFragmentManager.findFragmentById(R.id.discoverContainer) as? DiscoverNativeFragment)
                ?.onDiscoverForegroundChanged(false)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.MINE) {
            (supportFragmentManager.findFragmentById(R.id.mineContainer) as? MineRefreshedFragment)
                ?.onMineForegroundChanged(false)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.SEARCH) {
            (supportFragmentManager.findFragmentById(R.id.searchContainer) as? SearchFragment)
                ?.onTopLevelForegroundChanged(false)
        }
        if (currentTopLevelDestination == MainTopLevelDestination.ROAM) {
            (supportFragmentManager.findFragmentById(R.id.roamContainer) as? cn.partialy.pm.ui.roam.RoamHostFragment)
                ?.onRoamForegroundChanged(false)
        }
        bottomChromeController.onHostPause()
        binding.tabletTopNavBar.setHostActive(false)
        binding.tabletTopNotificationOrb.setHostActive(false)
        binding.tabletTopMenuOrb.setHostActive(false)
        permissionGuide.pause()
        super.onPause()
    }

    override fun onDestroy() {
        imeBinding?.dispose()
        imeBinding = null
        cancelPendingTopLevelPrewarmCallbacks()
        pendingPrewarmDestinations.clear()
        permissionGuide.release()
        if (::secondaryPageNavigator.isInitialized) secondaryPageNavigator.release()
        topLevelPageTransition.release()
        bottomChromeController.release()
        binding.tabletTopNavBar.release()
        binding.tabletTopChromeOverlay.removeCallbacks(tabletTopBackdropFrame)
        binding.tabletTopNotificationOrb.release()
        binding.tabletTopMenuOrb.release()
        binding.tabletMorphDrawerOverlay.release()
        drawerDynamicMenusController?.destroy()
        drawerDynamicMenusController = null
        drawerQuickActions?.destroy()
        drawerQuickActions = null
        startupCoordinator?.onDestroy()
        startupCoordinator = null
        homeMiniPlayerBinder?.onDestroy()
        homeMiniPlayerBinder = null
        super.onDestroy()
    }

    private fun setupMainDrawer() {
        val handleDrawerActiveChanged: (Boolean) -> Unit = { active ->
            isDrawerActive = active
            drawerBackCallback.isEnabled = active
            if (active) {
                applyHomeTabSystemBarAppearance()
                maybeRefreshDrawerProfilesAfterOpen()
            } else if (isMineContentActive()) {
                val mine = supportFragmentManager.findFragmentById(R.id.mineContainer) as? MinePageHost
                mine?.restoreSystemBarStyleForCurrentHeader()
            }
        }
        binding.root.canSwipeOpen = {
            !isTabletSecondaryDrawerMode() &&
                !hasSecondaryPages &&
                (currentTopLevelDestination == MainTopLevelDestination.HOME || isMineContentActive())
        }
        binding.root.canSwipeOpenFromContent = { x, y ->
            if (isTabletSecondaryDrawerMode() || hasSecondaryPages || !isMineContentActive() ||
                bottomChromeController.isTouchingBottomChrome(x, y)
            ) false
            else {
                val mine = supportFragmentManager.findFragmentById(R.id.mineContainer) as? MinePageHost
                mine?.canSwipeOpenDrawerAt(x, y) == true
            }
        }
        binding.root.onDrawerActiveChanged = handleDrawerActiveChanged
        binding.tabletMorphDrawerOverlay.apply {
            bindBackdropSource(binding.mainContentBackdrop)
            bindScrimView(binding.tabletMorphDrawerScrim)
            onDrawerActiveChanged = handleDrawerActiveChanged
            onProgressChanged = if (isTabletTopNavMode) null else bottomChromeController::setTabletSidebarMorphProgress
        }
        ensureDrawerContentInflated()
    }

    private fun ensureDrawerContentInflated(): MainDrawerContentBinding {
        drawerContentBinding?.let { return it }
        val inflated = MainDrawerContentBinding.inflate(layoutInflater, binding.mainDrawerPanel, true)
        inflated.drawerAccountRow.setOnClickListener {
            runDrawerAction {
                if (AccountSessionStore.read(this).loggedIn) {
                    AccountProfileActivity.start(this)
                } else {
                    LoginActivity.start(this, preferDrawer = true)
                }
            }
        }
        inflated.drawerSettingsButton.setOnClickListener {
            runDrawerAction { SettingsActivity.start(this, preferDrawer = true) }
        }
        inflated.drawerHeaderScanButton.setOnClickListener { startDrawerQrScan() }
        inflated.drawerScanButton.setOnClickListener { startDrawerQrScan() }
        inflated.drawerFeedbackButton.setOnClickListener {
            runDrawerAction {
                if (cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(this, "feedback")) {
                    FeedbackActivity.start(this)
                }
            }
        }
        inflated.drawerSwitchLocalButton.setOnClickListener { runDrawerAction(::switchToLocalMode) }
        inflated.drawerBottomBar.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateDrawerFooterWidths(inflated)
        }
        bindFeedbackUnreadDot(inflated)
        inflated.drawerSongRecognitionRow.setOnClickListener {
            runDrawerAction { cn.partialy.pm.recognition.SongRecognitionActivity.start(this) }
        }
        inflated.drawerImportPlaylistsRow.setOnClickListener {
            runDrawerAction { ThirdPartyAccountsActivity.start(this) }
        }
        inflated.drawerContributionRow.setOnClickListener {
            runDrawerAction { CredentialContributionLoginActivity.start(this) }
        }
        inflated.drawerContactAuthorRow.setOnClickListener {
            runDrawerAction { ImConversationListActivity.start(this, preferDrawer = true) }
        }
        inflated.drawerNotificationsRow.setOnClickListener {
            runDrawerAction { cn.partialy.pm.notification.NotificationCenterActivity.start(this) }
        }
        bindNotificationsEntry(inflated)
        inflated.drawerLinkImportRow.setOnClickListener {
            runDrawerAction {
                PlaylistLinkImportDialog.show(this, wyCookieRepository, kgRepository, musicServicePlaylistRepository)
            }
        }
        inflated.drawerSleepTimerRow.setOnClickListener {
            runDrawerAction { SleepTimerBottomSheet.show(this, sleepTimerManager) }
        }
        inflated.drawerLanLinkRow.setOnClickListener {
            runDrawerAction { LanLinkActivity.start(this) }
        }
        drawerQuickActions = DrawerQuickActions(this, ::closeMainDrawerImmediately).apply {
            bind(inflated)
        }
        drawerDynamicMenusController = DrawerDynamicMenusController(
            activity = this,
            binding = inflated,
            repository = sidebarMenuRepository,
            closeDrawerImmediately = ::closeMainDrawerImmediately,
            openScan = ::startDrawerQrScan,
            openDiscover = { runAfterClosingSecondaryPages { showDiscoverContent() } },
        ).apply {
            render(sidebarMenuRepository.state.value)
            renderImEntry(
                imState = imSessionCoordinator.unreadState.value,
                loggedIn = AccountSessionStore.read(this@MainActivity).loggedIn,
            )
        }
        drawerContentBinding = inflated
        updateDrawerSwitchLocalButton()
        bindDrawerAccountUi()
        bindDrawerThirdPartyUi()
        bindDrawerSleepTimer(sleepTimerManager.state.value)
        return inflated
    }

    /**
     * 固定抽屉反馈入口的账号级未读红点；动态菜单入口红点只依据后台定时规则，不共用此状态。
     */
    private fun bindFeedbackUnreadDot(binding: MainDrawerContentBinding) {
        fun renderDot() {
            binding.drawerFeedbackDot.isVisible =
                FeedbackUnreadStore.count > 0 && AccountSessionStore.read(this).loggedIn
        }
        renderDot()
        feedbackUnreadJob?.cancel()
        feedbackUnreadJob = lifecycleScope.launch {
            FeedbackUnreadStore.total.collect { renderDot() }
        }
    }

    private fun bindNotificationsEntry(binding: MainDrawerContentBinding) {
        renderNotificationsEntry(binding)
        notificationUnreadJob?.cancel()
        notificationUnreadJob = lifecycleScope.launch {
            cn.partialy.pm.notification.NotificationUnreadStore.unreadCount.collect {
                renderNotificationsEntry(binding)
            }
        }
    }

    private fun renderNotificationsEntry(binding: MainDrawerContentBinding? = drawerContentBinding) {
        val b = binding ?: return
        val loggedIn = AccountSessionStore.read(this).loggedIn
        val showRow = loggedIn && !isLocalMode()
        b.drawerNotificationsRow.isVisible = showRow
        val badgeText = if (showRow) {
            cn.partialy.pm.ui.im.ImFormatters.formatBadgeCount(
                cn.partialy.pm.notification.NotificationUnreadStore.count,
            )
        } else {
            ""
        }
        b.drawerNotificationsBadge.isVisible = badgeText.isNotEmpty()
        b.drawerNotificationsBadge.text = badgeText
    }

    internal fun startDrawerQrScan() {
        runDrawerAction {
            val options = ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt(getString(R.string.drawer_scan_prompt))
                setBeepEnabled(false)
                setOrientationLocked(true)
                setCaptureActivity(PortraitCaptureActivity::class.java)
            }
            drawerScanLauncher.launch(options)
            AppActivityTransitions.applyForward(this)
        }
    }

    private fun handlePendingScanLink(intent: Intent?) {
        val raw = intent?.getStringExtra(EXTRA_SCAN_LINK)?.trim().orEmpty()
        if (raw.isEmpty()) return
        intent?.removeExtra(EXTRA_SCAN_LINK)
        handleScanContent(raw)
    }

    private fun handleScanContent(raw: String) {
        if (cn.partialy.pm.lanlink.LanLinkScanLink.parse(raw) != null) {
            LanLinkActivity.start(this, qrUri = raw)
            return
        }
        val room = ListenTogetherScanLink.parse(raw)
        if (room is ListenTogetherScanLink.Action.JoinRoom &&
            !cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(this, "listen_together")
        ) {
            return
        }
        val share = if (room == null) ShareLink.parse(raw) else null
        val uri = when {
            room is ListenTogetherScanLink.Action.JoinRoom -> PmActionProtocol.build("join_room", mapOf("room_id" to room.roomId))
            share != null -> PmActionProtocol.build("open_share", mapOf("uuid" to share.uuid))
            else -> null
        }
        if (uri == null) {
            PmMessage.warning(this, R.string.listen_together_scan_invalid)
            return
        }
        val result = PmActionDispatcher.execute(uri, PmActionDispatcher.Context(this))
        if (!result.success) PmMessage.error(this, R.string.common_operation_failed)
    }

    private fun bindDrawerAccountUi() {
        val b = drawerContentBinding ?: return
        val session = AccountSessionStore.read(this)
        if (!session.loggedIn) {
            b.drawerAccountTitle.setText(R.string.drawer_account_login_now)
            b.drawerAccountAvatar.setImageResource(R.drawable.ic_pm_icon)
            return
        }

        b.drawerAccountTitle.text = session.user.displayName
            .ifBlank { session.user.email }
            .ifBlank { getString(R.string.account_default_user) }
        val rawAvatar = session.user.avatarUrl.ifBlank { session.user.avatar }
        val avatarUrl = configManager.resolveSystemUrl(rawAvatar)
        if (avatarUrl == null) {
            b.drawerAccountAvatar.setImageResource(R.drawable.ic_pm_icon)
        } else {
            b.drawerAccountAvatar.load(avatarUrl) {
                transformations(CircleCropTransformation())
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
            }
        }
    }

    private fun bindDrawerThirdPartyUi() {
        val b = drawerContentBinding ?: return
        val accounts = thirdPartyAccountsRepository.states.value
        // Local saved session is a login indicator, not a real-time upstream validation.
        fun signedIn(source: String) = accounts.any { it.source == source && it.loggedIn && it.validity != ThirdPartyLoginValidity.EXPIRED }
        fun bindTag(view: android.widget.TextView, type: SongType, active: Boolean) {
            SongSourceTagBinder.bind(view, type, active = active, accountStatus = true)
            view.contentDescription = view.text.toString() + if (active) " 已登录" else " 未登录"
        }
        bindTag(b.drawerKgSourceTag, SongType.KG, signedIn(MusicCookieManager.SOURCE_KG))
        bindTag(b.drawerWySourceTag, SongType.WY, signedIn(MusicCookieManager.SOURCE_WY))
        bindTag(b.drawerKlSourceTag, SongType.KGL, signedIn(cn.partialy.pm.network.cookie.KlPersonalAccountRepository.SOURCE_KL))
        bindTag(b.drawerQqSourceTag, SongType.QQ, signedIn("qq"))
    }

    private fun observeThirdPartyAccounts() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                thirdPartyAccountsRepository.states.collect {
                    bindDrawerThirdPartyUi()
                    refreshMineProfile()
                }
            }
        }
    }

    private fun observeSleepTimer() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sleepTimerManager.state.collect(::bindDrawerSleepTimer)
            }
        }
    }

    private fun observeSidebarMenu() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    sidebarMenuRepository.state.collect { state ->
                        renderBottomNavMineBadge(state.messageBadgeCount)
                        renderTabletTopChromeBadges(state)
                        drawerDynamicMenusController?.render(state)
                        syncImSidebarRedDot(state, imSessionCoordinator.unreadState.value)
                        syncNotificationSidebarUnread()
                        updateDrawerSwitchLocalButton()
                    }
                }
                launch {
                    imSessionCoordinator.unreadState.collect { imState ->
                        val loggedIn = AccountSessionStore.read(this@MainActivity).loggedIn
                        drawerDynamicMenusController?.renderImEntry(imState, loggedIn)
                        syncImSidebarRedDot(sidebarMenuRepository.state.value, imState)
                    }
                }
                launch {
                    cn.partialy.pm.notification.NotificationUnreadStore.unreadCount.collect {
                        syncNotificationSidebarUnread()
                        renderNotificationsEntry()
                        renderTabletTopChromeBadges()
                    }
                }
            }
        }
    }

    private fun syncImSidebarRedDot(
        menuState: cn.partialy.pm.ui.drawer.SidebarMenuUiState,
        imState: cn.partialy.pm.im.ImUnreadSnapshot,
    ) {
        val loggedIn = AccountSessionStore.read(this).loggedIn
        val builtin = menuState.findBuiltin(cn.partialy.pm.ui.drawer.SidebarBuiltinKeys.CONTACT_AUTHOR)
        val builtinEnabled = builtin.enabled
            ?: cn.partialy.pm.ui.drawer.SidebarBuiltinKeys.defaultEnabled(builtin.key)
        val entryVisible = !menuState.isLocalMode &&
            imState.isEffectiveEntryVisible(loggedIn = loggedIn, sidebarBuiltinEnabled = builtinEnabled)
        val showBubble = entryVisible && imState.showEntryBubble
        sidebarMenuRepository.setImEntryUnread(
            showBubble = showBubble,
            unreadCount = if (showBubble) imState.unreadCount else 0,
        )
    }

    private fun syncNotificationSidebarUnread() {
        val loggedIn = AccountSessionStore.read(this).loggedIn
        val effectiveCount = if (loggedIn && !isLocalMode()) {
            cn.partialy.pm.notification.NotificationUnreadStore.count
        } else {
            0
        }
        sidebarMenuRepository.setNotificationUnreadCount(effectiveCount)
    }

    private fun renderBottomNavMineBadge(count: Int) {
        val badgeText = cn.partialy.pm.ui.im.ImFormatters.formatBadgeCount(count)
        binding.navMineBadge.text = badgeText
        binding.navMineBadge.isVisible = badgeText.isNotEmpty()
        binding.floatingNavView.setMineBadgeCount(count)
        binding.leftNavRailView.setMineBadgeCount(count)
        if (isTabletTopNavMode) {
            binding.tabletTopNavBar.setMineUnreadBadge(count)
        }
    }

    private fun bindDrawerSleepTimer(state: SleepTimerState) {
        val remainingView = drawerContentBinding?.drawerSleepTimerRemaining ?: return
        remainingView.visibility = if (state.active) View.VISIBLE else View.GONE
        if (state.waitingForSongEnd) {
            remainingView.setText(R.string.sleep_timer_drawer_waiting)
        } else if (state.enabled) {
            remainingView.text = SleepTimerRules.formatRemaining(state.remainingSeconds)
        }
    }

    private fun maybeRefreshDrawerProfilesAfterOpen() {
        drawerQuickActions?.refresh()
        bindDrawerAccountUi()
        bindDrawerThirdPartyUi()
        bindDrawerSleepTimer(sleepTimerManager.state.value)
        val loggedIn = AccountSessionStore.read(this).loggedIn
        drawerDynamicMenusController?.renderImEntry(imSessionCoordinator.unreadState.value, loggedIn)
        syncImSidebarRedDot(sidebarMenuRepository.state.value, imSessionCoordinator.unreadState.value)
        renderNotificationsEntry()
        refreshMineProfile()
    }

    private fun refreshMineProfile() {
        val frag = supportFragmentManager.findFragmentById(R.id.mineContainer) as? MinePageHost
        frag?.refreshProfileBackground()
        frag?.refreshAccountHeader()
    }

    fun openMainDrawer(anchorView: View? = null) {
        if (isTabletSecondaryDrawerMode()) {
            runAfterClosingSecondaryPages {
                binding.tabletMorphDrawerOverlay.open(anchorView, ensureDrawerContentInflated())
            }
        } else {
            val drawerBinding = ensureDrawerContentInflated()
            binding.tabletMorphDrawerOverlay.detachDrawerContentTo(binding.mainDrawerPanel, drawerBinding)
            binding.root.open()
        }
    }

    private fun closeMainDrawer() {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) {
            binding.tabletMorphDrawerOverlay.close()
        }
        if (binding.root.isDrawerActive) {
            binding.root.close()
        }
    }

    private fun closeMainDrawerImmediately() {
        if (binding.tabletMorphDrawerOverlay.isDrawerActive) {
            binding.tabletMorphDrawerOverlay.closeImmediately()
        }
        if (binding.root.isDrawerActive) {
            binding.root.closeImmediately()
        }
    }

    internal fun isMainDrawerActive(): Boolean =
        binding.tabletMorphDrawerOverlay.isDrawerActive || binding.root.isDrawerActive

    private fun runDrawerAction(action: () -> Unit) {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        closeMainDrawerImmediately()
        action()
    }

    private fun applyInsets() {
        imeBinding?.dispose()
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                val cutout = ViewCompat.getRootWindowInsets(binding.root)
                    ?.getInsets(WindowInsetsCompat.Type.displayCutout())
                val safeTop = maxOf(insets.top, cutout?.top ?: 0)
                val safeLeft = maxOf(insets.left, cutout?.left ?: 0)
                val safeRight = maxOf(insets.right, cutout?.right ?: 0)
                latestSafeTopPx = safeTop
                binding.root.statusBarInsetTop = safeTop
                binding.navigationBar.updatePadding(bottom = baseBottomNavPadding + insets.bottom)
                if (isTabletTopNavMode) {
                    binding.tabletTopChromeOverlay.updatePadding(
                        left = safeLeft,
                        top = safeTop,
                        right = safeRight,
                    )
                    syncTabletTopChromeReservedHeight()
                }
                bottomChromeController.updateSystemSafeInsets(safeLeft, insets.bottom)
                bottomChromeController.sync(isDiscoverActive = isDiscoverContentActive())
                binding.mainDrawerPanel.updatePadding(
                    top = safeTop,
                    right = safeRight,
                    bottom = insets.bottom,
                )
                binding.tabletMorphDrawerOverlay.updateSystemSafeInsets(
                    left = safeLeft,
                    top = safeTop,
                    right = safeRight,
                    bottom = insets.bottom,
                )
            },
            onInsetsApplied = { _, ime -> bottomChromeController.onHostImeStateChanged(ime) },
            onFrameUpdate = { ime -> bottomChromeController.onHostImeStateChanged(ime) },
        )
    }

    private fun selectBottomNavigation(selectedContainerId: Int) {
        val selectedColor = ContextCompat.getColor(this, R.color.home_tab_selected)
        val unselectedColor = ContextCompat.getColor(this, R.color.home_tab_unselected)

        val navItems = listOf(
            Pair(binding.navHomeContainer.id, binding.navHomeLabel),
            Pair(binding.navSearchContainer.id, binding.navSearchLabel),
            Pair(binding.navNoteContainer.id, binding.navNoteLabel),
            Pair(binding.navMineContainer.id, binding.navMineLabel),
        )
        navItems.forEach { (containerId, label) ->
            val isSelected = containerId == selectedContainerId
            val color = if (isSelected) selectedColor else unselectedColor
            label.setTextColor(color)
            label.paint.isFakeBoldText = isSelected
        }
        val floatingTab = when (selectedContainerId) {
            R.id.navSearchContainer -> cn.partialy.pm.ui.widget.PmFloatingBottomNavView.Tab.FM
            R.id.navNoteContainer -> cn.partialy.pm.ui.widget.PmFloatingBottomNavView.Tab.DISCOVER
            R.id.navMineContainer -> cn.partialy.pm.ui.widget.PmFloatingBottomNavView.Tab.MINE
            else -> cn.partialy.pm.ui.widget.PmFloatingBottomNavView.Tab.HOME
        }
        bottomChromeController.setSelectedTab(floatingTab, animate = true)
        if (isTabletTopNavMode) {
            val topTab = when (selectedContainerId) {
                R.id.navSearchContainer -> PmTabletTopNavBarView.Tab.FM
                R.id.navNoteContainer -> PmTabletTopNavBarView.Tab.DISCOVER
                R.id.navMineContainer -> PmTabletTopNavBarView.Tab.MINE
                else -> PmTabletTopNavBarView.Tab.HOME
            }
            binding.tabletTopNavBar.setSelectedTab(topTab, animate = true)
        }
    }

    fun downloadSong(songInfo: SongInfo) {
        onDownloadClick(songInfo)
    }

    /** 「我的」通知 / 原菜单「查看公告」 -> 打开最新公告弹窗 */
    fun showPublicInformationDialog() {
        lifecycleScope.launch {
            val response = systemRepository.getAnnouncements().getOrElse {
                PmMessage.error(this@MainActivity, R.string.page_announcement_load_failed)
                return@launch
            }
            if (!response.success || response.code != 0) {
                PmMessage.error(this@MainActivity, response.msg.ifBlank { getString(R.string.page_announcement_load_failed) })
                return@launch
            }
            val announcements = response.data
            if (announcements.isEmpty()) {
                PmMessage.info(this@MainActivity, R.string.announcement_empty)
                return@launch
            }
            val latest = announcements.first()
            showPublicInformationDialog(latest)
        }
    }

    private suspend fun showUnreadAnnouncementsIfAny(preloaded: List<AnnouncementItem>? = null) {
        val all = preloaded ?: run {
            val response = systemRepository.getAnnouncements().getOrElse { return }
            if (!response.success || response.code != 0) return
            response.data
        }
        val readIds = systemRepository.confirmedAnnouncementIds()
        val latest = all.firstOrNull { it.showEveryTime || it.id !in readIds } ?: return
        showPublicInformationDialog(latest, automatic = true)
    }

    private suspend fun showPublicInformationDialog(
        item: AnnouncementItem,
        automatic: Boolean = false,
    ): Unit = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val sheet = AnnouncementDetailBottomSheet.show(
            activity = this,
            item = item,
            automatic = automatic,
            onConfirmed = {
                systemRepository.confirmAnnouncement(item, rememberLocally = automatic)
                if (cont.isActive) cont.resume(Unit, onCancellation = null)
            },
            onCancelled = { if (cont.isActive) cont.resume(Unit, onCancellation = null) },
        )
        cont.invokeOnCancellation { sheet.dismiss() }
    }

    /** 「我的」升级 / 原菜单「检查更新」 */
    fun showCheckUpdateDialog() {

    }

    /** 「我的」关于 / 原菜单「关于」 */
    fun showAboutDialog() {

    }

    /** 从首页「随听空间」卡片进入随听空间。 */
    internal fun openRoamFromHome() {
        if (currentTopLevelDestination == MainTopLevelDestination.ROAM) return
        if (miniPlayerPage?.prepareNavigation() == false) return
        runAfterClosingSecondaryPages { showRoamContent() }
    }

    /** 从首页功能卡进入共享音乐空间。 */
    fun openHomeCloudTab() {
        runAfterClosingSecondaryPages {
            showHomeContent()
            selectHomeTab(HomeRefreshedFragment.TAB_CLOUD, true)
        }
    }

    companion object {
        private const val TOP_LEVEL_PREWARM_INITIAL_DELAY_MS = 450L
        private const val TOP_LEVEL_PREWARM_STEP_DELAY_MS = 140L
        private const val STATE_TOP_LEVEL_DESTINATION = "main.top_level_destination"
        private const val STATE_TOP_LEVEL_SEARCH = "main.top_level_search"
        private const val STATE_PENDING_NARROW_SEARCH = "main.pending_narrow_search"
        private const val STATE_LAST_NON_ROAM_DESTINATION = "main.last_non_roam_destination"
        private const val STATE_STARTUP_NOTICES_FINISHED = "main.startup_notices_finished"
        const val EXTRA_SETTINGS_ACTION = "cn.partialy.pm.extra.SETTINGS_ACTION"
        private const val EXTRA_LOCAL_MODE_REASON = "cn.partialy.pm.extra.LOCAL_MODE_REASON"
        private const val EXTRA_SCAN_LINK = "cn.partialy.pm.extra.SCAN_LINK"
        const val ACTION_SETTINGS_ANNOUNCEMENTS = "announcements"
        const val ACTION_SETTINGS_CHECK_UPDATE = "check_update"
        const val ACTION_SETTINGS_ABOUT = "about"

        private const val EXTRA_OPEN_DISCOVER = "cn.partialy.pm.extra.OPEN_DISCOVER"

        fun openDiscover(activity: Activity) {
            if (activity is MainActivity) {
                if (activity.isMainDrawerActive()) activity.closeMainDrawer()
                if (activity.isEmbeddedPlayerOpen()) activity.dismissEmbeddedPlayer(immediate = true)
                activity.runAfterClosingSecondaryPages { activity.showDiscoverContent() }
                return
            }
            activity.startActivity(Intent(activity, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_DISCOVER, true)
            })
        }

        internal fun openNavigation(activity: Activity, request: MainNavigationRequest) {
            if (activity is MainActivity) {
                activity.applyNavigationRequest(request)
                return
            }
            activity.startActivity(Intent(activity, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                request.writeToIntent(this)
            })
        }

        fun start(
            context: Context,
            localModeReason: String? = null,
            scanLink: String? = null,
        ) {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!localModeReason.isNullOrBlank()) {
                    putExtra(EXTRA_LOCAL_MODE_REASON, localModeReason)
                }
                if (!scanLink.isNullOrBlank()) {
                    putExtra(EXTRA_SCAN_LINK, scanLink)
                }
            }
            context.startActivity(intent)
            (context as? Activity)?.overridePendingTransition(
                R.anim.from_scale_to_in,
                R.anim.scale_and_dim,
            )
        }
    }

}
