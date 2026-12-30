package cn.partialy.pm.ui.mine

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.insets.PmImeActions
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.AccountProfileActivity
import cn.partialy.pm.activity.DownloadManagementActivity
import cn.partialy.pm.activity.FavoritePlaylistsActivity
import cn.partialy.pm.activity.LocalMusicActivity
import cn.partialy.pm.activity.LocalPlaylistManagementActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.LovedSongsPlaylistActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlaylistManagementActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.ThirdPartyAccountsActivity
import cn.partialy.pm.activity.ThirdPartyPlaylistImportActivity
import cn.partialy.pm.ui.home.TabletTopChromeHost
import cn.partialy.pm.ui.mine.fragment.ThirdPartyFavoritesFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSource
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSummary
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoritesRepository
import cn.partialy.pm.databinding.FragmentMineRefreshedBinding
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmCapsuleStyle
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.listening.ListeningManager
import cn.partialy.pm.listening.formatListeningDuration
import cn.partialy.pm.listening.orEmpty
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.collapsing.CollapsingHeaderPolicy
import cn.partialy.pm.ui.dialog.LocalPlaylistCreateDialog
import cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.home.DrawerSwipeHitPolicy
import cn.partialy.pm.ui.home.drawerSwipeContains
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MineRefreshedFragment : Fragment(), MinePageHost, MineRefreshedPlaylistFilterHost {

    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var listeningManager: ListeningManager
    @Inject lateinit var sidebarMenuRepository: SidebarMenuRepository
    @Inject lateinit var thirdPartyAccountsRepository: ThirdPartyAccountsRepository
    @Inject lateinit var wyCookieRepository: WyCookieRepository
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var favoriteArtistManager: cn.partialy.pm.utils.artist.FavoriteArtistManager
    @Inject lateinit var localSongStore: LocalSongStore
    @Inject lateinit var localMusicLibrary: LocalMusicLibrarySource
    @Inject lateinit var downloadTaskRepository: DownloadTaskRepository
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var thirdPartyFavoritesRepository: ThirdPartyFavoritesRepository

    private var _binding: FragmentMineRefreshedBinding? = null
    private val binding get() = _binding!!

    private var backgroundController: MineHeaderBackgroundController? = null
    private var appBarOffsetListener: AppBarLayout.OnOffsetChangedListener? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var animatedTabs: PmAnimatedTextTabs? = null
    private var searchExpandController: PmSearchExpandController? = null

    private var statusBarTopPx = 0
    private var safeLeftPx = 0
    private var safeRightPx = 0
    private var topChromeHeightPx = 0
    private var stickyBarHeightPx = 0
    private var currentVerticalOffset = 0
    private var currentTabIndex = 0
    private var pendingTabIndex: Int? = null
    private var hasPhotoBackground = true
    private var usePhotoWhiteIcons = true
    private var miniTitleShown = false
    private var stickyMerged = false
    private var searchOpen = false
    private var dynamicSources: List<String> = emptyList()
    private var lastResponsiveKey: String? = null
    private var tabletLocalMusicCount = 0
    private var tabletCompletedDownloadCount = 0

    private val isTabletLayout: Boolean
        get() = _binding?.mineTabletHeaderContent != null

    override val isTabletGalleryHost: Boolean
        get() = isTabletLayout

    private val _isGridViewModeFlow = MutableStateFlow(true)
    override val isGridViewModeFlow: StateFlow<Boolean> = _isGridViewModeFlow.asStateFlow()

    private val _searchQueryFlow = MutableStateFlow("")
    override val searchQueryFlow: StateFlow<String> = _searchQueryFlow.asStateFlow()

    private val _collectedSourceFlow = MutableStateFlow(MineRefreshedPlaylistRules.SOURCE_ALL)
    override val collectedSourceFlow: StateFlow<String> = _collectedSourceFlow.asStateFlow()

    private val _stickyTopPaddingFlow = MutableStateFlow(0)
    override val stickyTopPaddingFlow: StateFlow<Int> = _stickyTopPaddingFlow.asStateFlow()

    private val _bottomChromeInsetFlow = MutableStateFlow(0)
    override val bottomChromeInsetFlow: StateFlow<Int> = _bottomChromeInsetFlow.asStateFlow()

    private val _horizontalSafeInsetFlow = MutableStateFlow(0 to 0)
    override val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>> = _horizontalSafeInsetFlow.asStateFlow()

    private val backgroundPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { backgroundController?.importImage(it) }
    }

    override fun selectTab(tabKey: String, smoothScroll: Boolean) {
        val target = when (tabKey) {
            "custom_playlists" -> 0
            "favorite_playlists", "playlist" -> 1
            else -> return
        }
        val b = _binding
        if (b == null) {
            pendingTabIndex = target
            return
        }
        pendingTabIndex = null
        if (b.mineTabViewPager.currentItem != target) {
            b.mineTabViewPager.setCurrentItem(target, smoothScroll)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentMineRefreshedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        savedInstanceState?.let {
            currentTabIndex = it.getInt(STATE_TAB_INDEX, 0).coerceIn(0, 1)
            searchOpen = it.getBoolean(STATE_SEARCH_OPEN, false)
            _searchQueryFlow.value = it.getString(STATE_SEARCH_QUERY).orEmpty()
            _collectedSourceFlow.value = it.getString(STATE_SELECTED_SOURCE)
                ?: MineRefreshedPlaylistRules.SOURCE_ALL
        }
        pendingTabIndex?.let {
            currentTabIndex = it.coerceIn(0, 1)
            pendingTabIndex = null
        }

        topChromeHeightPx = if (isTabletLayout) {
            dp(56)
        } else {
            resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        }
        if (isTabletLayout) {
            _isGridViewModeFlow.value = SettingsPrefs.isMineTabletPlaylistGridMode(requireContext())
        }
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)
        binding.sourceFilterScroll.setStyle(PmCapsuleStyle.MINE_NORMAL)
        binding.sourceFilterScroll.onItemClick = { item ->
            if (_collectedSourceFlow.value != item.id) {
                _collectedSourceFlow.value = item.id
                binding.sourceFilterScroll.setSelectedId(item.id, scrollToSelected = true)
            }
        }

        setupInsets(view)
        setupHeaderActions()
        setupBackgroundController()
        setupAssetCards()
        setupStickyPlaylistBar()
        setupAppBarAndPager()
        observeDataStreams()
        observeBottomInset()
        view.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (_binding != null && (r - l != oldR - oldL)) {
                syncResponsiveLayout(force = false)
            }
        }
        syncResponsiveLayout(force = true)

        refreshAccountHeader()
    }

    fun warmUpOffscreenTabsIfNeeded() {
        val pager = _binding?.mineTabViewPager ?: return
        if (pager.offscreenPageLimit >= 1 || offscreenWarmupIdleHandler != null) return
        val handler = android.os.MessageQueue.IdleHandler {
            offscreenWarmupIdleHandler = null
            val livePager = _binding?.mineTabViewPager
            if (isAdded && livePager != null && livePager.offscreenPageLimit < 1) {
                livePager.offscreenPageLimit = 1
            }
            false
        }
        offscreenWarmupIdleHandler = handler
        android.os.Looper.myQueue().addIdleHandler(handler)
    }

    fun onMineForegroundChanged(active: Boolean) {
        isHostForeground = active
        if (!active || _binding == null || !isResumed) return
        refreshDeferredContent()
    }

    private fun refreshDeferredContent() {
        refreshLocalMusicCount()
        preloadLocalMusic()
        viewLifecycleOwner.lifecycleScope.launch {
            thirdPartyFavoritesRepository.refreshSummariesFromDisk()
        }
    }

    private var isHostForeground = false
    private var localMusicPreload: Job? = null
    private var offscreenWarmupIdleHandler: android.os.MessageQueue.IdleHandler? = null
    private var systemSafeLeftPx = 0
    private var leftRailInsetPx = 0
    private var tabletTopLeadingWidthPx: Int? = null

    private fun applyHorizontalSafeInsets() {
        if (_binding == null) return
        safeLeftPx = systemSafeLeftPx + leftRailInsetPx
        _horizontalSafeInsetFlow.value = safeLeftPx to safeRightPx
        if (isTabletLayout) {
            updateHorizontalPaddingIfChanged(binding.headerBar, dp(36) + safeLeftPx, dp(36) + safeRightPx)
            updateTabletAccountNameWidth()
            updateHorizontalPaddingIfChanged(binding.stickyPlaylistShell, safeLeftPx, safeRightPx)
            updateHorizontalPaddingIfChanged(binding.profileHeroStage, dp(36) + safeLeftPx, dp(36) + safeRightPx)
            updateHorizontalPaddingIfChanged(binding.mineSheetBody, dp(36) + safeLeftPx, dp(36) + safeRightPx)
        } else {
            updateHorizontalPaddingIfChanged(binding.headerBar, safeLeftPx, safeRightPx)
            updateHorizontalPaddingIfChanged(binding.stickyPlaylistShell, safeLeftPx, safeRightPx)
            updateHorizontalPaddingIfChanged(binding.mineSheetBody, dp(16) + safeLeftPx, dp(16) + safeRightPx)
        }
        syncResponsiveLayout(force = false)
    }

    private fun updateTabletAccountNameWidth() {
        val availableWidth = tabletTopLeadingWidthPx ?: return
        val b = _binding ?: return
        val accountEntry = b.mineHeaderAccountEntry
        val name = b.mineHeaderAccountName
        val nameMargin = (name.layoutParams as ViewGroup.MarginLayoutParams).marginStart
        val fixedWidth = accountEntry.paddingStart + accountEntry.paddingEnd +
            b.mineHeaderAccountAvatar.layoutParams.width + nameMargin
        val maxNameWidth = (availableWidth - b.headerBar.paddingStart - fixedWidth - dp(4)).coerceAtLeast(0)
        if (name.maxWidth != maxNameWidth) name.maxWidth = maxNameWidth
    }

    private fun updateHorizontalPaddingIfChanged(target: View, left: Int, right: Int) {
        if (target.paddingLeft != left || target.paddingRight != right) {
            target.updatePadding(left = left, right = right)
        }
    }

    private fun observeBottomInset() {
        val host = activity as? MainBottomChromeHost ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.bottomContentInsetFlow.collectLatest { inset ->
                        _bottomChromeInsetFlow.value = inset
                    }
                }
                launch {
                    host.leftContentInsetFlow.collectLatest { inset ->
                        if (leftRailInsetPx != inset) {
                            leftRailInsetPx = inset
                            applyHorizontalSafeInsets()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyHeaderAppearanceSettings()
        refreshProfileBackground()
        refreshAccountHeader()
        if (isHostForeground) {
            refreshDeferredContent()
        }
        val mainHost = activity as? MainActivity
        if (mainHost != null && mainHost.isMineContentActive() && !mainHost.hasSecondaryPages) {
            restoreSystemBarStyleForCurrentHeader()
        }
    }

    override fun onPause() {
        hideKeyboard()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB_INDEX, currentTabIndex)
        outState.putBoolean(STATE_SEARCH_OPEN, searchOpen)
        outState.putString(STATE_SEARCH_QUERY, _searchQueryFlow.value)
        outState.putString(STATE_SELECTED_SOURCE, _collectedSourceFlow.value)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        offscreenWarmupIdleHandler?.let { android.os.Looper.myQueue().removeIdleHandler(it) }
        offscreenWarmupIdleHandler = null
        backgroundController?.close()
        backgroundController = null
        appBarOffsetListener?.let { binding.mineAppBar.removeOnOffsetChangedListener(it) }
        appBarOffsetListener = null
        pageChangeCallback?.let(binding.mineTabViewPager::unregisterOnPageChangeCallback)
        pageChangeCallback = null
        animatedTabs?.dispose()
        animatedTabs = null
        searchExpandController?.dispose()
        searchExpandController = null
        binding.headerGlassView.bindBackdropSource(null)
        binding.mineTabViewPager.adapter = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, null)
        lastResponsiveKey = null
        super.onDestroyView()
        _binding = null
    }

    override fun canSwipeOpenDrawerAt(screenX: Float, screenY: Float): Boolean {
        val b = _binding ?: return false
        // AppBar 折叠及 parallax 改变真实可见范围；吸顶工具条覆盖处仍交给歌单交互。
        return DrawerSwipeHitPolicy.acceptsMineRegion(
            insideAppBar = b.mineAppBar.drawerSwipeContains(screenX, screenY),
            insideHero = b.profileHeroStage.drawerSwipeContains(screenX, screenY),
            insideCards = b.mineSheetBody.drawerSwipeContains(screenX, screenY),
            insideTopChrome = b.topChrome.drawerSwipeContains(screenX, screenY),
            insideStickyPlaylist = b.stickyPlaylistShell.drawerSwipeContains(screenX, screenY),
        )
    }

    override fun refreshProfileBackground() {
        backgroundController?.refresh()
    }

    override fun refreshAccountHeader() {
        val b = _binding ?: return
        val session = AccountSessionStore.read(requireContext())
        val username = session.user.displayName.ifBlank { getString(R.string.account_default_user) }
        if (session.loggedIn) {
            b.nicknameTextView.text = username
        } else {
            b.nicknameTextView.setText(R.string.account_login_or_register)
        }
        val headerName = if (session.loggedIn) username else getString(R.string.app_name)
        b.mineHeaderAccountName.text = headerName
        b.mineHeaderAccountEntry.contentDescription = getString(
            if (session.loggedIn) R.string.mine_header_open_profile else R.string.mine_header_open_login,
            headerName,
        )

        val avatarUrl = if (session.loggedIn) resolveAccountAvatarUrl(session.user) else null
        listOf(b.avatarImageView, b.mineHeaderAccountAvatar).forEach { avatarView ->
            avatarView.load(avatarUrl ?: R.drawable.ic_pm_icon) {
                lifecycle(viewLifecycleOwner.lifecycle)
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
                if (avatarUrl != null) transformations(CircleCropTransformation())
            }
        }

        val vipExpiresAt = session.user.vipExpiresAt
        if (session.vipActive && vipExpiresAt != null) {
            val expiryText = SimpleDateFormat(getString(R.string.mine_vip_expiry_date_pattern), Locale.CHINA)
                .format(Date(vipExpiresAt))
            b.vipExpiryTextView.text = expiryText
            b.vipExpiryTextView.contentDescription = getString(R.string.mine_vip_expiry_cd, expiryText)
            b.vipExpiryTextView.isVisible = true
        } else {
            b.vipExpiryTextView.text = ""
            b.vipExpiryTextView.contentDescription = null
            b.vipExpiryTextView.isVisible = false
        }
        cn.partialy.pm.ui.credentialcontribution.bindContributorBadge(
            b.contributorBadge,
            session.user,
            session.loggedIn,
            onPhoto = !isTabletLayout && hasPhotoBackground,
        )
        applyListeningSummary()
        renderNotificationEntry()
    }

    override fun restoreSystemBarStyleForCurrentHeader() {
        if (_binding == null || view == null) return
        applyStatusBarIconStyle(usePhotoWhiteIcons)
    }

    override fun onChildRecyclerScrolled() {
        val b = _binding ?: return
        if (b.headerGlassView.glassProgress > 0.001f) {
            b.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun setupInsets(root: View) {
        val baseHeaderHeightPx = if (isTabletLayout) {
            dp(56)
        } else {
            resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        }
        val tabletHost = activity as? TabletTopChromeHost
        if (isTabletLayout && tabletHost?.isTabletTopNavMode == true) {
            viewLifecycleOwner.lifecycleScope.launch {
                tabletHost.tabletTopChromeSlotFlow.collect { slot ->
                    tabletTopLeadingWidthPx = slot?.leadingWidthPx
                    updateTabletAccountNameWidth()
                }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safeHoriz = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            statusBarTopPx = maxOf(
                insets.getInsets(WindowInsetsCompat.Type.statusBars()).top,
                insets.getInsets(WindowInsetsCompat.Type.displayCutout()).top,
            )
            systemSafeLeftPx = safeHoriz.left
            safeRightPx = safeHoriz.right

            val metrics = CollapsingHeaderPolicy.resolveLayout(
                baseHeaderHeightPx = baseHeaderHeightPx,
                statusBarTopPx = statusBarTopPx,
            )
            if (binding.statusBarSpacer.layoutParams.height != statusBarTopPx) {
                binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            }
            if (isTabletLayout) {
                binding.mineTabletHeaderContent?.updatePadding(top = metrics.overlayHeightPx + dp(2))
            }
            binding.mineCollapsingHeader.minimumHeight = metrics.collapsingMinimumHeightPx
            topChromeHeightPx = metrics.overlayHeightPx
            applyHorizontalSafeInsets()
            updateGlassBounds()
            syncHeaderChrome(notifyBackdrop = true)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun setupHeaderActions() {
        binding.mineMenuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer(binding.mineMenuButton)
        }
        binding.mineNotificationButton.setOnClickListener {
            openNotificationEntry()
        }
        binding.mineTabletGlobalSearchPill?.setOnClickListener {
            SearchActivity.start(requireActivity())
        }
        binding.profileIdentityContainer.setOnClickListener { openAccountEntry() }
        binding.mineHeaderAccountEntry.setOnClickListener { openAccountEntry() }
        if (isTabletLayout) {
            binding.mineTabletHeadingText?.alpha = 0f
            binding.mineTabletHeadingText?.isVisible = false
            binding.mineHeaderAccountEntry.alpha = 0f
            binding.mineHeaderAccountEntry.translationY = dp(8).toFloat()
            refreshTabletHeaderAppearance()
        }
    }

    internal fun refreshTabletHeaderAppearance() {
        if (!isTabletLayout) return
        val b = _binding ?: return
        val ctx = context ?: return
        val effect = SettingsPrefs.getBottomNavEffect(ctx)
        val fillColor = when (effect) {
            SettingsPrefs.BottomNavEffect.Classic -> ContextCompat.getColor(ctx, R.color.floating_nav_solid_surface)
            else -> ContextCompat.getColor(ctx, R.color.floating_nav_glass_surface)
        }
        val strokeColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        b.mineHeaderAccountEntry.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 999f * resources.displayMetrics.density
            setColor(fillColor)
            setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    private fun setupBackgroundController() {
        if (isTabletLayout) {
            hasPhotoBackground = false
            usePhotoWhiteIcons = false
            binding.mineAmbientBackdrop.isVisible = true
            binding.mineSheetBody.background = null
            binding.profileHeroStage.setOnClickListener(null)
            return
        }
        val bgImageView = binding.profileBgImageView ?: return
        val controller = MineHeaderBackgroundController(
            activity = requireActivity(),
            owner = viewLifecycleOwner,
            imageView = bgImageView,
            accounts = thirdPartyAccountsRepository,
            wyRepository = wyCookieRepository,
            allowAmbientDefault = true,
            onPhotoModeChanged = ::applyPhotoMode,
        )
        backgroundController = controller
        binding.profileHeroStage.setOnClickListener {
            controller.showOptions { backgroundPicker.launch("image/*") }
        }
        applyPhotoMode(controller.hasPhotoBackground)
        controller.refresh()
    }

    private fun setupAssetCards() {
        binding.cardFavoriteSongsShell.clipToOutline = true
        binding.cardFavoriteSongs.setOnClickListener {
            LovedSongsPlaylistActivity.start(requireActivity())
        }
        binding.favQuickPlayButton.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val songs = loveManager.playbackSongs()
                if (songs.isEmpty()) {
                    PmMessage.info(requireActivity(), R.string.loved_songs_empty_hint)
                } else {
                    musicController.setPlayListLazy(songs, origin = QueueOriginMetadata("loved_songs", "我的收藏"))
                }
            }
        }
        binding.cardFavoritePlaylists.setOnClickListener {
            FavoritePlaylistsActivity.start(requireActivity())
        }
        viewLifecycleOwner.lifecycleScope.launch {
            favoriteArtistManager.favorites.collect { artists ->
                _binding?.favoriteArtistsCount?.text = artists.size.toString() + " 位"
            }
        }
        binding.cardFavoriteArtists.setOnClickListener {
            cn.partialy.pm.activity.FavoriteArtistsActivity.start(requireActivity())
        }
        binding.cardLocalMusic.setOnClickListener {
            LocalMusicActivity.start(requireActivity())
        }
        binding.cardDownloads.setOnClickListener {
            DownloadManagementActivity.start(requireActivity())
        }
        bindThirdPartyFavoriteCard(binding.cardKgFavorites, ThirdPartyFavoriteSource.KG)
        bindThirdPartyFavoriteCard(binding.cardWyFavorites, ThirdPartyFavoriteSource.WY)
        bindThirdPartyFavoriteCard(binding.cardQqFavorites, ThirdPartyFavoriteSource.QQ)
    }

    private fun bindThirdPartyFavoriteCard(card: View, source: ThirdPartyFavoriteSource) {
        card.setOnClickListener {
            if (!thirdPartyFavoritesRepository.isLoggedIn(source)) {
                PmMessage.info(
                    requireActivity(),
                    getString(R.string.mine_third_party_fav_login_required, source.badgeText),
                )
                ThirdPartyAccountsActivity.start(requireActivity(), source.songType)
                return@setOnClickListener
            }
            val page = ThirdPartyFavoritesFragment().apply {
                arguments = ThirdPartyFavoritesFragment.newArguments(source)
            }
            requireActivity().findSecondaryPageHost()?.pushSecondaryPage(
                page,
                ThirdPartyFavoritesFragment.ROUTE_TAG,
            )
        }
    }

    private fun setupStickyPlaylistBar() {
        val ctx = requireContext()
        val indicator = (ContextCompat.getDrawable(ctx, R.drawable.bg_search_tab_indicator)?.mutate()
            as? GradientDrawable) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
        }
        animatedTabs = PmAnimatedTextTabs(
            strip = binding.playlistTabStrip,
            items = listOf(binding.tabLocalContainer, binding.tabCollectedContainer),
            labels = listOf(binding.tabLocalLabel, binding.tabCollectedLabel),
            selectedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary),
            normalColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary),
            normalScale = 15.5f / 17f,
            indicatorWidth = dp(20),
            indicatorHeight = dp(3),
            indicatorBottom = 0,
            indicator = indicator,
            updateWeight = true,
        )

        binding.tabLocalContainer.setOnClickListener {
            binding.mineTabViewPager.setCurrentItem(0, true)
        }
        binding.tabCollectedContainer.setOnClickListener {
            binding.mineTabViewPager.setCurrentItem(1, true)
        }

        binding.playlistSearchWrap?.let { searchExpandController = PmSearchExpandController(it) }
        binding.playlistSearchInput.setText(_searchQueryFlow.value)
        binding.playlistSearchClearButton.isVisible = _searchQueryFlow.value.isNotEmpty()
        binding.playlistSearchInput.doAfterTextChanged { editable ->
            val q = editable?.toString().orEmpty()
            _searchQueryFlow.value = q
            binding.playlistSearchClearButton.isVisible = q.isNotEmpty()
        }
        binding.playlistSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }
        binding.playlistSearchClearButton.setOnClickListener {
            binding.playlistSearchInput.text?.clear()
        }
        binding.playlistSearchCancelButton?.setOnClickListener {
            setSearchOpen(false, animate = true)
        }
        binding.plSearchToggleButton?.setOnClickListener {
            setSearchOpen(!searchOpen, animate = true)
        }
        binding.mineTabletViewModeSegment?.apply {
            setStyle(
                PmSegmentStyle(
                    heightDp = 34f,
                    insetDp = 3f,
                    spacingDp = 2f,
                    labelPaddingDp = 8f,
                    iconSizeDp = 16f,
                    selectedTextColorRes = R.color.mine_refreshed_brand,
                    normalTextColorRes = R.color.mine_refreshed_text_tertiary,
                ),
            )
            submitItems(
                listOf(
                    PmSegmentItem(
                        id = VIEW_MODE_GRID,
                        iconRes = R.drawable.ic_view_grid_24,
                        contentDescription = getString(R.string.mine_tablet_view_grid_cd),
                    ),
                    PmSegmentItem(
                        id = VIEW_MODE_LIST,
                        iconRes = R.drawable.ic_view_list_24,
                        contentDescription = getString(R.string.mine_tablet_view_list_cd),
                    ),
                ),
                selectedId = if (_isGridViewModeFlow.value) VIEW_MODE_GRID else VIEW_MODE_LIST,
                animate = false,
            )
            onItemSelected = { item ->
                updateTabletGridMode(item.id == VIEW_MODE_GRID)
            }
        }
        binding.plManageButton.setOnClickListener {
            if (currentTabIndex == 0) {
                LocalPlaylistManagementActivity.start(requireActivity())
            } else {
                PlaylistManagementActivity.start(requireActivity())
            }
        }
        binding.plPrimaryActionButton.setOnClickListener {
            if (currentTabIndex == 0) {
                LocalPlaylistCreateDialog.show(requireActivity(), playlistCollectionManager)
            } else {
                ThirdPartyPlaylistImportActivity.start(requireActivity())
            }
        }

        binding.stickyPlaylistShell.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = (bottom - top).coerceAtLeast(0)
            if (h != stickyBarHeightPx) {
                stickyBarHeightPx = h
                _stickyTopPaddingFlow.value = h
                updateGlassBounds()
                syncHeaderChrome(notifyBackdrop = true)
            }
        }

        if (!isTabletLayout) {
            setSearchOpen(searchOpen, animate = false)
        }
    }

    private fun updateTabletGridMode(isGrid: Boolean) {
        if (_isGridViewModeFlow.value == isGrid) return
        _isGridViewModeFlow.value = isGrid
        context?.let { SettingsPrefs.setMineTabletPlaylistGridMode(it, isGrid) }
        _binding?.mineTabletViewModeSegment?.setSelectedId(
            if (isGrid) VIEW_MODE_GRID else VIEW_MODE_LIST,
            animate = true,
        )
    }

    private fun setupAppBarAndPager() {
        binding.profileHeroStage.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val heroH = (bottom - top).coerceAtLeast(0)
            if (heroH > 0 && heroH != (oldBottom - oldTop)) {
                syncSheetBodyOverlap(heroH)
            }
        }
        binding.mineAppBar.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (l != oldL || t != oldT || r != oldR || b != oldB) {
                syncHeaderChrome(notifyBackdrop = true)
            }
        }

        appBarOffsetListener = AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            currentVerticalOffset = verticalOffset
            syncHeaderChrome(notifyBackdrop = true)
        }
        appBarOffsetListener?.let(binding.mineAppBar::addOnOffsetChangedListener)

        binding.mineTabViewPager.adapter = MineRefreshedTabPagerAdapter(this)
        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                animatedTabs?.setProgress(position + positionOffset)
            }

            override fun onPageSelected(position: Int) {
                currentTabIndex = position
                applyTabActionUi(position)
            }
        }
        pageChangeCallback?.let(binding.mineTabViewPager::registerOnPageChangeCallback)
        binding.mineTabViewPager.setCurrentItem(currentTabIndex, false)
        animatedTabs?.setProgress(currentTabIndex.toFloat())
        applyTabActionUi(currentTabIndex)
    }

    private fun observeDataStreams() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    listeningManager.summary.collect { applyListeningSummary() }
                }
                launch {
                    sidebarMenuRepository.state.collect { state ->
                        SidebarMenuBadgeBinder.bind(
                            state = state,
                            redDot = _binding?.mineMenuRedDot,
                            badgeView = _binding?.mineMenuUnreadBadge,
                        )
                        renderNotificationEntry()
                    }
                }
                launch {
                    NotificationUnreadStore.unreadCount.collect {
                        renderNotificationEntry()
                    }
                }
                launch {
                    loveManager.loveListFlow.collect { songs ->
                        val b = _binding ?: return@collect
                        b.favSongsCountText.text = getString(R.string.mine_refreshed_count_songs, songs.size)
                        b.mineTabletStatFavoritesValue?.text = songs.size.toString()
                        val latest = songs.firstOrNull()
                        b.favSongsSubText.text = if (latest == null) {
                            getString(R.string.mine_refreshed_fav_empty_sub)
                        } else {
                            val title = latest.name.trim()
                            val artist = latest.artist.trim()
                            val summary = if (artist.isNotEmpty()) "$title - $artist" else title
                            getString(R.string.mine_refreshed_fav_recent, summary)
                        }
                    }
                }
                launch {
                    playlistCollectionManager.playlistsFlow.collect { all ->
                        val b = _binding ?: return@collect
                        val localList = all.filter { it.type == CollectedPlaylistType.LOCAL }
                        val onlineList = all.filter { it.type != CollectedPlaylistType.LOCAL }
                        b.tabLocalCount.text = localList.size.toString()
                        b.tabCollectedCount.text = onlineList.size.toString()
                        b.mineTabletStatPlaylistsValue?.text = all.size.toString()
                        b.favPlaylistsCountText.text = getString(R.string.mine_refreshed_count_playlists, onlineList.size)

                        val nextSources = MineRefreshedPlaylistRules.extractDynamicSources(onlineList)
                        val coerced = MineRefreshedPlaylistRules.coerceSelectedSource(_collectedSourceFlow.value, nextSources)
                        if (coerced != _collectedSourceFlow.value) {
                            _collectedSourceFlow.value = coerced
                        }
                        if (nextSources != dynamicSources) {
                            dynamicSources = nextSources
                            rebuildSourceFilterPills()
                        }
                        updateSourceFilterVisibility()
                    }
                }
                launch {
                    downloadTaskRepository.tasks.collect { tasks ->
                        val completed = tasks.count { it.status == DownloadTaskStatus.COMPLETED }
                        tabletCompletedDownloadCount = completed
                        _binding?.downloadsCountText?.text = getString(R.string.mine_refreshed_count_songs, completed)
                        updateTabletLocalDownloadStat()
                    }
                }
                launch {
                    thirdPartyFavoritesRepository.summariesFlow.collect { summaries ->
                        val b = _binding ?: return@collect
                        applyThirdPartySummary(b.kgFavoritesSubText, summaries[ThirdPartyFavoriteSource.KG])
                        applyThirdPartySummary(b.wyFavoritesSubText, summaries[ThirdPartyFavoriteSource.WY])
                        applyThirdPartySummary(b.qqFavoritesSubText, summaries[ThirdPartyFavoriteSource.QQ])
                    }
                }
            }
        }
        loveManager.preloadFromDiskAsync()
        playlistCollectionManager.preloadIndexFromDiskAsync()
    }

    private fun applyThirdPartySummary(target: TextView, summary: ThirdPartyFavoriteSummary?) {
        val synced = summary != null && summary.loggedIn && summary.hasSynced
        target.text = when {
            summary == null || !summary.loggedIn -> getString(R.string.mine_third_party_fav_not_logged_in)
            summary.hasSynced -> getString(R.string.mine_refreshed_count_songs, summary.songCount)
            else -> getString(R.string.mine_third_party_fav_tap_to_sync)
        }
        target.setTextColor(
            ContextCompat.getColor(
                target.context,
                if (synced) R.color.mine_refreshed_text_primary else R.color.mine_refreshed_text_secondary,
            ),
        )
        target.setTypeface(null, if (synced) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun refreshLocalMusicCount() {
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching { localSongStore.countActiveSongs() }.getOrDefault(0)
            }
            tabletLocalMusicCount = count
            _binding?.localMusicCountText?.text = getString(R.string.mine_refreshed_count_songs, count)
            updateTabletLocalDownloadStat()
        }
    }

    private fun preloadLocalMusic() {
        if (localMusicPreload?.isActive == true) return
        val context = requireContext()
        localMusicPreload = viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    localMusicLibrary.prepareFirstPage()
                    val page = localMusicLibrary.preparedFirstPage() ?: return@withContext
                    LocalCoverLoader.preloadFirstScreen(context, page.tracks.items.map { it.reference })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 预读失败时由详情页按需加载。
            }
        }
    }

    private fun updateTabletLocalDownloadStat() {
        _binding?.mineTabletStatLocalDownloadsValue?.text =
            (tabletLocalMusicCount + tabletCompletedDownloadCount).toString()
    }

    private fun applyHeaderAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderChrome(notifyBackdrop = true)
    }

    private fun applyPhotoMode(hasPhoto: Boolean) {
        if (isTabletLayout) return
        val b = _binding ?: return
        hasPhotoBackground = hasPhoto
        b.profileBgImageView?.isVisible = hasPhoto
        b.profileBgScrim?.isVisible = hasPhoto
        b.mineAmbientBackdrop.isVisible = !hasPhoto
        b.avatarRingView.setBackgroundResource(
            if (hasPhoto) R.drawable.bg_mine_refreshed_avatar_ring_photo
            else R.drawable.bg_mine_refreshed_avatar_ring_ambient,
        )

        val ctx = requireContext()
        if (hasPhoto) {
            b.nicknameTextView.setTextColor(Color.WHITE)
            b.subtitleTextView.setTextColor(0xDBFFFFFF.toInt())
            b.vipExpiryTextView.setBackgroundResource(R.drawable.bg_mine_refreshed_vip_photo)
            b.vipExpiryTextView.setTextColor(0xFFFFE07D.toInt())
            b.mineSheetBody.setBackgroundResource(R.drawable.bg_mine_refreshed_sheet_top)
            b.mineSheetBody.updatePadding(top = dp(16))
        } else {
            b.nicknameTextView.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
            b.subtitleTextView.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
            b.vipExpiryTextView.setBackgroundResource(R.drawable.bg_mine_refreshed_vip_ambient)
            b.vipExpiryTextView.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_vip_ambient_text))
            b.mineSheetBody.background = null
            b.mineSheetBody.updatePadding(top = dp(2))
        }
        syncResponsiveLayout(force = true)
        if (b.profileHeroStage.height > 0) {
            syncSheetBodyOverlap(b.profileHeroStage.height)
        }
        syncHeaderChrome(notifyBackdrop = true)
    }

    /**
     * 「我的」焕新版响应式布局同步（兼容手机横屏、平板横屏与 P1 平行双栏窄左栏动态切换）：
     * - 顶部个人名片：横屏宽容器（>= 600dp）切换为左头像 + 右文字的紧凑横向条幅，节省约 130dp 垂直高度
     * - 资产磁贴区：横屏宽容器（>= 680dp）切为单行 Bento（左「我的收藏」大卡 + 右 2×2 副磁贴）；
     *   竖屏或 P1 平行分栏窄左栏（< 680dp）平滑回退原 1 + 2×2 竖向堆叠
     */
    private fun syncResponsiveLayout(force: Boolean) {
        if (isTabletLayout) return
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val isLandscape = PmAdaptiveMetrics.isLandscape(ctx)
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val usableW = (rootW - safeLeftPx - safeRightPx).coerceAtLeast(1)

        val useWideHero = PmAdaptiveMetrics.shouldUseMineWideHero(usableW, isLandscape, density)
        val useBentoCards = PmAdaptiveMetrics.shouldUseMineBentoCards(usableW, isLandscape, density)
        val key = "$useWideHero|$useBentoCards|$hasPhotoBackground|$statusBarTopPx|$safeLeftPx|$safeRightPx"
        if (!force && lastResponsiveKey == key) return
        lastResponsiveKey = key

        // 1. 顶部个人名片（紧凑横排 vs 经典居中竖排）
        if (useWideHero) {
            b.profileIdentityContainer.orientation = LinearLayout.HORIZONTAL
            b.profileIdentityContainer.gravity = Gravity.CENTER_VERTICAL
            b.profileIdentityTextColumn?.gravity = Gravity.START
            val avatarSize = dp(68)
            if (b.avatarRingView.layoutParams.width != avatarSize) {
                b.avatarRingView.updateLayoutParams {
                    width = avatarSize
                    height = avatarSize
                }
            }
            b.profileIdentityTextColumn?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginStart = dp(16)
                topMargin = 0
            }
            b.nicknameTextView.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = 0 }
            b.subtitleTextView.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(4) }
            b.profileBadgesRow?.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(6) }
            val topPad = statusBarTopPx + if (hasPhotoBackground) dp(40) else dp(44)
            val bottomPad = if (hasPhotoBackground) dp(34) else dp(12)
            b.profileIdentityContainer.updatePadding(
                left = dp(24) + safeLeftPx,
                top = topPad,
                right = dp(24) + safeRightPx,
                bottom = bottomPad,
            )
        } else {
            b.profileIdentityContainer.orientation = LinearLayout.VERTICAL
            b.profileIdentityContainer.gravity = Gravity.CENTER_HORIZONTAL
            b.profileIdentityTextColumn?.gravity = Gravity.CENTER_HORIZONTAL
            val avatarSize = dp(82)
            if (b.avatarRingView.layoutParams.width != avatarSize) {
                b.avatarRingView.updateLayoutParams {
                    width = avatarSize
                    height = avatarSize
                }
            }
            b.profileIdentityTextColumn?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginStart = 0
                topMargin = 0
            }
            b.nicknameTextView.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(12) }
            b.subtitleTextView.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(6) }
            b.profileBadgesRow?.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(8) }
            updateProfileHeroPadding()
        }

        // 2. 资产磁贴 Bento 排布（单行左融合大卡 + 右 2×2 vs 竖向 1 + 2×2）
        if (useBentoCards) {
            val bentoHeight = dp(128)
            b.mineAssetBentoRow.orientation = LinearLayout.HORIZONTAL
            b.cardFavoriteSongsShell.layoutParams = LinearLayout.LayoutParams(0, bentoHeight, 1.18f)
            b.cardFavoriteSongs.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            b.mineSubTilesContainer?.layoutParams = LinearLayout.LayoutParams(0, bentoHeight, 1.82f).apply {
                marginStart = dp(10)
                topMargin = 0
            }
            b.mineSubTilesRowTop?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            b.mineSubTilesRowBottom?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                topMargin = dp(8)
            }
        } else {
            b.mineAssetBentoRow.orientation = LinearLayout.VERTICAL
            b.cardFavoriteSongsShell.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            b.cardFavoriteSongs.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(78),
            )
            b.mineSubTilesContainer?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 0
                topMargin = dp(8)
            }
            b.mineSubTilesRowTop?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(64),
            )
            b.mineSubTilesRowBottom?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(64),
            ).apply {
                topMargin = dp(8)
            }
        }
    }

    private fun updateProfileHeroPadding() {
        val b = _binding ?: return
        val topPad = statusBarTopPx + if (hasPhotoBackground) dp(56) else dp(52)
        val bottomPad = if (hasPhotoBackground) dp(44) else dp(18)
        b.profileIdentityContainer.updatePadding(
            left = dp(24) + safeLeftPx,
            top = topPad,
            right = dp(24) + safeRightPx,
            bottom = bottomPad,
        )
    }

    private fun syncSheetBodyOverlap(heroHeightPx: Int) {
        if (isTabletLayout) return
        val b = _binding ?: return
        val overlap = if (hasPhotoBackground) dp(20) else 0
        val targetTopMargin = (heroHeightPx - overlap).coerceAtLeast(0)
        val lp = b.mineSheetBody.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.topMargin != targetTopMargin) {
            lp.topMargin = targetTopMargin
            b.mineSheetBody.layoutParams = lp
        }
    }

    private fun updateGlassBounds() {
        val b = _binding ?: return
        val maxH = topChromeHeightPx + stickyBarHeightPx +
            ceil(b.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (b.headerGlassView.layoutParams.height != maxH) {
            b.headerGlassView.updateLayoutParams { height = maxH }
        }
    }

    private fun syncHeaderChrome(notifyBackdrop: Boolean) {
        val b = _binding ?: return
        val effectiveHasPhoto = !isTabletLayout && hasPhotoBackground
        val heroHeight: Int
        val overlap: Int
        val triggerPx: Int
        if (isTabletLayout) {
            heroHeight = b.profileHeroStage.height.takeIf { it > 0 } ?: dp(96)
            overlap = 0
            triggerPx = heroHeight.coerceAtLeast(dp(64))
        } else {
            heroHeight = b.profileHeroStage.height.takeIf { it > 0 } ?: dp(260)
            overlap = if (effectiveHasPhoto) dp(20) else 0
            triggerPx = (heroHeight - topChromeHeightPx - overlap).coerceAtLeast(dp(88))
        }
        val appBarBottom = b.mineAppBar.height + currentVerticalOffset

        val state = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = currentVerticalOffset,
            totalScrollRangePx = b.mineAppBar.totalScrollRange,
            appBarBottomPx = appBarBottom,
            topChromeHeightPx = topChromeHeightPx,
            stickyBarHeightPx = stickyBarHeightPx,
            heroCollapseTriggerPx = triggerPx,
            hasPhoto = effectiveHasPhoto,
            density = resources.displayMetrics.density,
        )

        b.stickyPlaylistShell.translationY = state.stickyTranslationYPx
        b.headerGlassView.activeSolidHeightPx = state.glassSolidHeightPx
        b.headerGlassView.glassProgress = state.glassProgress
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            b.headerGlassView.notifyBackdropChanged()
        }

        usePhotoWhiteIcons = state.usePhotoWhiteIcons
        if (!isTabletLayout) {
            val iconColor = if (state.usePhotoWhiteIcons) {
                Color.WHITE
            } else {
                ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_primary)
            }
            b.mineNotificationButton.setColorFilter(iconColor)
            b.mineMenuButton.setColorFilter(iconColor)
        }
        applyStatusBarIconStyle(state.usePhotoWhiteIcons)

        if (miniTitleShown != state.showMiniTitle) {
            miniTitleShown = state.showMiniTitle
            b.mineHeaderAccountEntry.isClickable = state.showMiniTitle
            b.mineHeaderAccountEntry.isFocusable = state.showMiniTitle
            b.mineHeaderAccountEntry.animate().cancel()
            b.mineHeaderAccountEntry.animate()
                .alpha(if (state.showMiniTitle) 1f else 0f)
                .translationY(if (state.showMiniTitle) 0f else dp(8).toFloat())
                .setDuration(200L)
                .start()
            b.mineTabletHeadingText?.let { heading ->
                heading.animate().cancel()
                heading.animate()
                    .alpha(if (state.showMiniTitle) 0f else 1f)
                    .translationY(if (state.showMiniTitle) -dp(6).toFloat() else 0f)
                    .setDuration(200L)
                    .start()
            }
        }

        if (stickyMerged != state.stickyMerged) {
            stickyMerged = state.stickyMerged
            applyStickySurfaceStyle()
        }
    }

    private fun applyStickySurfaceStyle() {
        val b = _binding ?: return
        if (!isTabletLayout) {
            b.playlistSearchBox.setBackgroundResource(
                if (stickyMerged) R.drawable.bg_pm_search_inline_stuck
                else R.drawable.bg_pm_search_inline,
            )
        }
        updateSourcePillStyles()
    }

    private fun applyTabActionUi(position: Int) {
        val b = _binding ?: return
        val isLocal = position == 0
        val ctx = requireContext()
        val selectedSecondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        b.tabLocalCount.setTextColor(if (isLocal) selectedSecondary else tertiary)
        b.tabCollectedCount.setTextColor(if (!isLocal) selectedSecondary else tertiary)

        b.plManageButton.contentDescription = getString(
            if (isLocal) R.string.local_playlist_management_title else R.string.playlist_management_title,
        )
        b.plPrimaryActionButton.contentDescription = getString(
            if (isLocal) R.string.mine_new_local_playlist_entry else R.string.third_party_import_title,
        )
        b.plPrimaryActionLabel?.setText(
            if (isLocal) R.string.mine_tablet_action_create else R.string.mine_tablet_action_import,
        )
        if (!isTabletLayout) {
            b.playlistSearchInput.setHint(
                if (isLocal) R.string.mine_refreshed_search_local_hint else R.string.mine_refreshed_search_collected_hint,
            )
        }
        updateSourceFilterVisibility()
    }

    private fun setSearchOpen(open: Boolean, animate: Boolean) {
        if (isTabletLayout) return
        val b = _binding ?: return
        searchOpen = open
        val ctx = requireContext()
        b.plSearchToggleButton?.isSelected = open
        b.plSearchToggleButton?.setColorFilter(
            ContextCompat.getColor(
                ctx,
                if (open) R.color.search_brand else R.color.search_text_secondary,
            ),
        )
        if (!open) {
            hideKeyboard()
            if (b.playlistSearchInput.text?.isNotEmpty() == true) {
                b.playlistSearchInput.text?.clear()
            }
        }
        searchExpandController?.show(open, animate = animate)
        if (open) {
            b.playlistSearchInput.postDelayed({
                val input = _binding?.playlistSearchInput ?: return@postDelayed
                PmImeActions.show(input, requestFocus = true)
            }, 140L)
        }
    }

    private fun updateSourceFilterVisibility() {
        val b = _binding ?: return
        b.sourceFilterScroll.isVisible = currentTabIndex == 1 && dynamicSources.isNotEmpty()
    }

    private fun rebuildSourceFilterPills() {
        val b = _binding ?: return
        if (dynamicSources.isEmpty()) {
            b.sourceFilterScroll.submitItems(emptyList(), selectedId = null)
            return
        }
        val keys = listOf(MineRefreshedPlaylistRules.SOURCE_ALL) + dynamicSources
        val items = keys.map { key ->
            PmCapsuleItem(
                id = key,
                label = sourceFilterLabel(key),
                dotColor = sourceDotColor(key),
            )
        }
        b.sourceFilterScroll.setStyle(if (stickyMerged) PmCapsuleStyle.MINE_STUCK else PmCapsuleStyle.MINE_NORMAL)
        b.sourceFilterScroll.submitItems(
            items = items,
            selectedId = _collectedSourceFlow.value,
            scrollToSelected = false,
        )
    }

    private fun updateSourcePillStyles() {
        val b = _binding ?: return
        b.sourceFilterScroll.setStyle(if (stickyMerged) PmCapsuleStyle.MINE_STUCK else PmCapsuleStyle.MINE_NORMAL)
        b.sourceFilterScroll.setSelectedId(_collectedSourceFlow.value, scrollToSelected = false)
    }

    private fun sourceFilterLabel(key: String): String = getString(
        when (key) {
            MineRefreshedPlaylistRules.SOURCE_ALL -> R.string.mine_refreshed_source_all
            "kg" -> R.string.mine_refreshed_source_kg
            "wy" -> R.string.mine_refreshed_source_wy
            "qq" -> R.string.mine_refreshed_source_qq
            "kw" -> R.string.mine_refreshed_source_kw
            "soda" -> R.string.mine_refreshed_source_soda
            "migu" -> R.string.mine_refreshed_source_migu
            "qianqian" -> R.string.mine_refreshed_source_qianqian
            "fivesing" -> R.string.mine_refreshed_source_fivesing
            "bilibili" -> R.string.mine_refreshed_source_bilibili
            "apple" -> R.string.mine_refreshed_source_apple
            "jamendo" -> R.string.mine_refreshed_source_jamendo
            "joox" -> R.string.mine_refreshed_source_joox
            else -> R.string.mine_refreshed_source_all
        },
    )

    private fun sourceDotColor(key: String): Int? {
        val colorRes = when (key) {
            "kg" -> R.color.song_tag_kg_border
            "wy" -> R.color.song_tag_wy_border
            "qq" -> R.color.song_tag_qq_border
            "kw" -> R.color.song_tag_kw_border
            "soda" -> R.color.song_tag_soda_border
            "migu" -> R.color.song_tag_migu_border
            "qianqian" -> R.color.song_tag_qianqian_border
            "fivesing" -> R.color.song_tag_fivesing_border
            "bilibili" -> R.color.song_tag_bilibili_border
            "apple" -> R.color.song_tag_apple_border
            "jamendo" -> R.color.song_tag_jamendo_border
            "joox" -> R.color.song_tag_joox_border
            else -> return null
        }
        return ContextCompat.getColor(requireContext(), colorRes)
    }

    private fun applyStatusBarIconStyle(whiteIcons: Boolean) {
        val host = activity as? MainActivity ?: return
        if (!host.isMineContentActive() || host.isMainDrawerActive() || host.hasSecondaryPages) return
        val isDarkMode =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(requireActivity().window, requireView())
        controller.isAppearanceLightStatusBars = !isDarkMode && !whiteIcons
    }

    private fun openAccountEntry() {
        val session = AccountSessionStore.read(requireContext())
        val hostActivity = requireActivity()
        if (session.loggedIn) {
            AccountProfileActivity.start(hostActivity)
        } else {
            LoginActivity.start(hostActivity)
        }
    }

    private fun openNotificationEntry() {
        val hostActivity = requireActivity()
        if (configManager.isLocalMode() || sidebarMenuRepository.state.value.isLocalMode) return
        if (AccountSessionStore.read(hostActivity).loggedIn) {
            NotificationCenterActivity.start(hostActivity)
        } else {
            LoginActivity.start(hostActivity)
        }
    }

    private fun renderNotificationEntry() {
        val b = _binding ?: return
        val localMode = configManager.isLocalMode() || sidebarMenuRepository.state.value.isLocalMode
        b.mineNotificationContainer.isVisible = !localMode
        if (localMode) {
            b.mineNotificationBadge.isVisible = false
            return
        }
        val loggedIn = AccountSessionStore.read(requireContext()).loggedIn
        val badgeText = if (loggedIn) {
            ImFormatters.formatBadgeCount(NotificationUnreadStore.count)
        } else {
            ""
        }
        b.mineNotificationBadge.text = badgeText
        b.mineNotificationBadge.isVisible = badgeText.isNotEmpty()
    }

    private fun applyListeningSummary() {
        val b = _binding ?: return
        val session = AccountSessionStore.read(requireContext())
        if (!session.loggedIn) {
            b.subtitleTextView.setText(R.string.account_login_sync_hint)
            b.subtitleTextView.contentDescription = null
            return
        }
        val value = listeningManager.summary.value.orEmpty()
        b.subtitleTextView.text = getString(
            R.string.mine_listening_level,
            value.level.level,
            formatListeningDuration(value.totalMinutes),
        )
        b.subtitleTextView.contentDescription = b.subtitleTextView.text
    }

    private fun resolveAccountAvatarUrl(user: AccountUser): String? {
        val raw = user.avatarUrl.ifBlank { user.avatar }.trim()
        return configManager.resolveSystemUrl(raw)
    }

    private fun hideKeyboard() {
        val input = _binding?.playlistSearchInput ?: return
        if (!input.hasFocus()) return
        PmImeActions.hide(input, clearFocus = true)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val STATE_TAB_INDEX = "mine_refreshed.tab_index"
        private const val STATE_SEARCH_OPEN = "mine_refreshed.search_open"
        private const val STATE_SEARCH_QUERY = "mine_refreshed.search_query"
        private const val STATE_SELECTED_SOURCE = "mine_refreshed.selected_source"
        private const val VIEW_MODE_GRID = "grid"
        private const val VIEW_MODE_LIST = "list"
    }
}
