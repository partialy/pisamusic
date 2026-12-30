package cn.partialy.pm.ui.discover.nativeui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.databinding.FragmentDiscoverNativeBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.discover.qa.DiscoverFaqSubFragment
import cn.partialy.pm.ui.discover.qa.DiscoverFaqViewModel
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.home.TabletTopChromeHost
import cn.partialy.pm.ui.home.bindTabletLeadingTabs
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 原生「发现」主宿主：
 * - 手机端：顶栏三 Tab（发现 | 签到 | FAQ）+ PmAnimatedTextTabs 连续渐变指示器
 * - 平板横屏（w720dp-h500dp-land）：完全镜像平板首页 56dp 顶栏与 36dp 边距，左侧「发现」+ PmGlassSegmentedTabs
 *   液态玻璃分段器（含签到红点联动），右侧 248dp 搜索胶囊 + 站内通知 + 侧栏菜单
 * - 范式一悬浮清透磨砂 + 底部羽化，双向同步当前可见子页滚动偏移
 */
@AndroidEntryPoint
class DiscoverNativeFragment : Fragment(), DiscoverTabHost {

    private var _binding: FragmentDiscoverNativeBinding? = null
    private val binding get() = _binding!!
    private val isTabletLayout: Boolean
        get() = _binding?.discoverTabletSegmentedTabs != null

    private val viewModel: DiscoverNativeViewModel by viewModels()
    private val faqViewModel: DiscoverFaqViewModel by viewModels()

    @Inject lateinit var sidebarMenuRepository: SidebarMenuRepository
    @Inject lateinit var configManager: ConfigManager

    private var animatedTabs: PmAnimatedTextTabs? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var offscreenWarmupIdleHandler: android.os.MessageQueue.IdleHandler? = null

    private var statusBarTopPx: Int = 0
    private var topChromeHeightPx: Int = 0
    private var currentTabIndex: Int = TAB_FEED
    private var pendingTabIndex: Int? = null
    private var pagerUserDragging: Boolean = false
    private var isHostForeground: Boolean = false
    private var lastForegroundRefreshAtMs: Long = 0L
    private val tabScrollOffsets = IntArray(3)

    private val _topChromeInsetFlow = MutableStateFlow(0)
    override val topChromeInsetFlow: StateFlow<Int> = _topChromeInsetFlow.asStateFlow()

    private val _bottomChromeInsetFlow = MutableStateFlow(0)
    override val bottomChromeInsetFlow: StateFlow<Int> = _bottomChromeInsetFlow.asStateFlow()

    private val _horizontalSafeInsetFlow = MutableStateFlow(0 to 0)
    override val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>> = _horizontalSafeInsetFlow.asStateFlow()

    private val accountChangedListener: () -> Unit = {
        lastForegroundRefreshAtMs = 0L
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.onAccountChanged()
            faqViewModel.onAccountChanged()
            renderNotificationEntry()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverNativeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        currentTabIndex = pendingTabIndex ?: savedInstanceState?.getInt(STATE_TAB_INDEX, TAB_FEED)?.coerceIn(0, 2) ?: TAB_FEED
        pendingTabIndex = null
        topChromeHeightPx = if (isTabletLayout) {
            dp(56)
        } else {
            resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        }
        _topChromeInsetFlow.value = topChromeHeightPx

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsets(view)
        setupHeaderActions()
        setupTabsAndPager()
        observeCheckinRedDot()
        observeBottomInset()
        observeSidebarRedDot()
        observeNotificationBadge()
        renderNotificationEntry()

        AccountSessionStore.onLibraryAccountChanged(accountChangedListener)
    }

    override fun onResume() {
        super.onResume()
        _binding?.discoverTabletSegmentedTabs?.setHostActive(true)
        applyAppearanceSettings()
        if (isHostForeground) {
            refreshForegroundIfStale()
        }
    }

    override fun onPause() {
        _binding?.discoverTabletSegmentedTabs?.setHostActive(false)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB_INDEX, currentTabIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        offscreenWarmupIdleHandler?.let { android.os.Looper.myQueue().removeIdleHandler(it) }
        offscreenWarmupIdleHandler = null
        AccountSessionStore.removeLibraryAccountChangedListener(accountChangedListener)
        pageChangeCallback?.let { _binding?.discoverViewPager?.unregisterOnPageChangeCallback(it) }
        pageChangeCallback = null
        animatedTabs?.dispose()
        animatedTabs = null
        _binding?.discoverTabletSegmentedTabs?.release()
        _binding?.headerGlassView?.bindBackdropSource(null)
        _binding?.discoverViewPager?.adapter = null
        _binding?.let { ViewCompat.setOnApplyWindowInsetsListener(it.root, null) }
        _binding = null
        super.onDestroyView()
    }

    override fun onTabScrolled(tabIndex: Int, scrollYPx: Int) {
        if (tabIndex !in tabScrollOffsets.indices) return
        tabScrollOffsets[tabIndex] = scrollYPx.coerceAtLeast(0)
        if (tabIndex == currentTabIndex) {
            syncHeaderGlass(notifyBackdrop = true)
        }
    }

    override fun selectTab(position: Int, smoothScroll: Boolean) {
        val target = position.coerceIn(0, 2)
        val b = _binding
        if (b == null) {
            pendingTabIndex = target
            return
        }
        pendingTabIndex = null
        val pager = b.discoverViewPager
        pager.setCurrentItem(target, smoothScroll && pager.isLaidOut)
    }

    override fun openFaqDetail(faqId: String) {
        val clean = faqId.trim()
        if (clean.isEmpty()) {
            selectTab(TAB_FAQ, true)
            return
        }
        faqViewModel.requestOpenFaqDetail(clean)
        selectTab(TAB_FAQ, true)
    }

    override fun openFaqSheet(sheet: cn.partialy.pm.activity.MainFaqSheetTarget) {
        faqViewModel.requestOpenFaqSheet(sheet)
        selectTab(TAB_FAQ, true)
    }

    fun onDiscoverForegroundChanged(active: Boolean) {
        isHostForeground = active
        if (!active || _binding == null || !isResumed) return
        refreshForegroundIfStale()
        syncHeaderGlass(notifyBackdrop = true)
    }

    private fun refreshForegroundIfStale() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastForegroundRefreshAtMs != 0L &&
            now - lastForegroundRefreshAtMs < FOREGROUND_REFRESH_MIN_INTERVAL_MS
        ) {
            return
        }
        lastForegroundRefreshAtMs = now
        viewModel.recomputeBadges()
        viewModel.refreshAll(initial = true)
    }

    fun warmUpOffscreenTabsIfNeeded() {
        val pager = _binding?.discoverViewPager ?: return
        if (pager.offscreenPageLimit >= 1 || offscreenWarmupIdleHandler != null) return
        val handler = android.os.MessageQueue.IdleHandler {
            offscreenWarmupIdleHandler = null
            val livePager = _binding?.discoverViewPager
            if (isAdded && livePager != null && livePager.offscreenPageLimit < 1) {
                livePager.offscreenPageLimit = 1
            }
            false
        }
        offscreenWarmupIdleHandler = handler
        android.os.Looper.myQueue().addIdleHandler(handler)
    }

    fun applyAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        b.discoverTabletSegmentedTabs?.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderGlass(notifyBackdrop = true)
        renderNotificationEntry()
    }

    fun transitionHeaderViews(): List<View> =
        _binding?.let { listOf(it.topChrome, it.headerGlassView) }.orEmpty()

    private fun setupInsets(root: View) {
        val baseHeaderHeightPx = if (isTabletLayout) {
            dp(56)
        } else {
            resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        }
        var tabletRowOffsetPx = 0
        fun updateHeaderHeight() {
            topChromeHeightPx = statusBarTopPx + baseHeaderHeightPx + tabletRowOffsetPx
            _topChromeInsetFlow.value = topChromeHeightPx
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = true)
        }
        binding.discoverTabletSegmentedTabs?.let { tabs ->
            (activity as? TabletTopChromeHost)?.bindTabletLeadingTabs(viewLifecycleOwner, binding.headerBar, tabs) {
                tabletRowOffsetPx = it
                updateHeaderHeight()
            }
        }
        if (!isTabletLayout) {
            root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                    applyPhoneHeaderHorizontalPadding()
                }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            statusBarTopPx = maxOf(bars.top, cutout.top)
            systemSafeLeftPx = maxOf(bars.left, cutout.left)
            systemSafeRightPx = maxOf(bars.right, cutout.right)
            _binding?.let { b ->
                if (b.statusBarSpacer.layoutParams.height != statusBarTopPx) {
                    b.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                }
                applyHorizontalSafeInsets()
                updateHeaderHeight()
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private var systemSafeLeftPx = 0
    private var systemSafeRightPx = 0
    private var leftRailInsetPx = 0

    private fun applyHorizontalSafeInsets() {
        val b = _binding ?: return
        val effectiveLeft = systemSafeLeftPx + leftRailInsetPx
        _horizontalSafeInsetFlow.value = effectiveLeft to systemSafeRightPx
        if (isTabletLayout) {
            val baseSide = dp(20)
            b.headerBar.updatePadding(
                left = baseSide + effectiveLeft,
                right = baseSide + systemSafeRightPx,
            )
        } else {
            applyPhoneHeaderHorizontalPadding()
        }
    }

    private fun applyPhoneHeaderHorizontalPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
            density = density,
        )
        val (safeLeft, safeRight) = _horizontalSafeInsetFlow.value
        val leftPad = if (useTabletWidePad) dp(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP) else dp(18)
        val rightPad = if (useTabletWidePad) dp(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP - 8) else dp(10)
        b.headerBar.updatePadding(
            left = leftPad + safeLeft,
            right = rightPad + safeRight,
        )
    }

    private fun setupHeaderActions() {
        val openSearch = {
            val main = activity as? MainActivity
            if (main != null) main.openSearchFromHome() else SearchActivity.start(requireContext())
        }
        binding.searchButton?.setOnClickListener { openSearch() }
        binding.discoverTabletSearchPill?.setOnClickListener { openSearch() }
        binding.discoverNotificationButton?.setOnClickListener { openNotificationEntry() }
        binding.menuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer(binding.menuButton)
        }
    }

    private fun setupTabsAndPager() {
        val ctx = requireContext()
        val tabletSegment = binding.discoverTabletSegmentedTabs
        if (tabletSegment != null) {
            tabletSegment.setTabs(
                titles = listOf(
                    getString(R.string.home_note),
                    "签到",
                    "FAQ",
                ),
                selectedIndex = currentTabIndex,
            )
            tabletSegment.bindBackdropSource(binding.backdropContainer)
            tabletSegment.applyAppearanceFromPrefs()
            tabletSegment.onTabSelected = { idx ->
                selectTab(idx, true)
            }
            tabletSegment.onLongPressOpenStyleSettings = {
                (activity as? cn.partialy.pm.ui.home.TabletTopChromeHost)?.openBottomNavStyleSettingsFromTopBar()
            }
        } else {
            val strip = binding.discoverTabStrip ?: return
            val tabDiscover = binding.tabDiscoverContainer ?: return
            val tabCheckin = binding.tabCheckinContainer ?: return
            val tabFaq = binding.tabFaqContainer ?: return
            val labelDiscover = binding.tabDiscoverLabel ?: return
            val labelCheckin = binding.tabCheckinLabel ?: return
            val labelFaq = binding.tabFaqLabel ?: return

            val indicator = (ContextCompat.getDrawable(ctx, R.drawable.bg_search_tab_indicator)?.mutate()
                as? GradientDrawable) ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
            }
            animatedTabs = PmAnimatedTextTabs(
                strip = strip,
                items = listOf(tabDiscover, tabCheckin, tabFaq),
                labels = listOf(labelDiscover, labelCheckin, labelFaq),
                selectedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary),
                normalColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary),
                normalScale = 16f / 20f,
                indicatorWidth = dp(20),
                indicatorHeight = dp(3),
                indicatorBottom = dp(5),
                indicator = indicator,
                updateWeight = true,
            )
            tabDiscover.setOnClickListener { selectTab(TAB_FEED, true) }
            tabCheckin.setOnClickListener { selectTab(TAB_CHECKIN, true) }
            tabFaq.setOnClickListener { selectTab(TAB_FAQ, true) }
        }

        binding.discoverViewPager.adapter = DiscoverPagerAdapter(this)
        binding.discoverViewPager.setCurrentItem(currentTabIndex, false)
        animatedTabs?.setProgress(currentTabIndex.toFloat())

        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                when (state) {
                    ViewPager2.SCROLL_STATE_DRAGGING -> {
                        pagerUserDragging = true
                        _binding?.discoverTabletSegmentedTabs?.setPagerScrollActive(true)
                    }
                    ViewPager2.SCROLL_STATE_IDLE -> {
                        if (pagerUserDragging) {
                            pagerUserDragging = false
                            _binding?.discoverTabletSegmentedTabs?.finishPagerScroll(currentTabIndex)
                        }
                    }
                }
            }

            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int,
            ) {
                animatedTabs?.setProgress(position + positionOffset)
                if (pagerUserDragging) {
                    _binding?.discoverTabletSegmentedTabs?.setPagerScrollProgress(position + positionOffset)
                }
            }

            override fun onPageSelected(position: Int) {
                if (currentTabIndex == TAB_FAQ && position != TAB_FAQ) {
                    activity?.let { PmImeActions.hide(it, clearFocus = true) }
                }
                currentTabIndex = position
                animatedTabs?.animateTo(position)
                if (!pagerUserDragging) {
                    _binding?.discoverTabletSegmentedTabs?.setSelectedIndex(position, animate = true)
                }
                syncHeaderGlass(notifyBackdrop = true)
            }
        }.also(binding.discoverViewPager::registerOnPageChangeCallback)

        syncHeaderGlass(notifyBackdrop = false)
    }

    private fun observeCheckinRedDot() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    val enabled = state.checkinStatus?.enabled != false
                    val signedToday = state.loggedIn && state.checkinStatus?.checkedInToday == true
                    val showDot = enabled && !signedToday
                    _binding?.checkinTabRedDot?.isVisible = showDot
                    _binding?.discoverTabletSegmentedTabs?.setTabBadgeVisible(TAB_CHECKIN, showDot)
                }
            }
        }
    }

    private fun observeNotificationBadge() {
        if (!isTabletLayout) return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    NotificationUnreadStore.unreadCount.collect {
                        renderNotificationEntry()
                    }
                }
                launch {
                    sidebarMenuRepository.state.collect {
                        renderNotificationEntry()
                    }
                }
            }
        }
    }

    private fun openNotificationEntry() {
        val hostActivity = activity ?: return
        if (configManager.isLocalMode() || sidebarMenuRepository.state.value.isLocalMode) return
        if (AccountSessionStore.read(hostActivity).loggedIn) {
            NotificationCenterActivity.start(hostActivity)
        } else {
            LoginActivity.start(hostActivity)
        }
    }

    private fun renderNotificationEntry() {
        val b = _binding ?: return
        val container = b.discoverNotificationContainer ?: return
        val badge = b.discoverNotificationBadge ?: return
        val localMode = configManager.isLocalMode() || sidebarMenuRepository.state.value.isLocalMode
        container.isVisible = !localMode
        if (localMode) {
            badge.isVisible = false
            return
        }
        val loggedIn = AccountSessionStore.read(requireContext()).loggedIn
        val badgeText = if (loggedIn) {
            ImFormatters.formatBadgeCount(NotificationUnreadStore.count)
        } else {
            ""
        }
        badge.text = badgeText
        badge.isVisible = badgeText.isNotEmpty()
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

    private fun observeSidebarRedDot() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sidebarMenuRepository.state.collectLatest { state ->
                    cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder.bind(
                        state = state,
                        redDot = _binding?.menuRedDot,
                        badgeView = _binding?.menuUnreadBadge,
                    )
                }
            }
        }
    }

    private fun updateGlassBounds() {
        val b = _binding ?: return
        if (topChromeHeightPx <= 0) return
        val featherPx = ceil(b.headerGlassView.effectiveFeatherHeightPx).toInt()
        val totalHeight = (topChromeHeightPx + featherPx).coerceAtLeast(1)
        if (b.headerGlassView.layoutParams.height != totalHeight) {
            b.headerGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass(notifyBackdrop: Boolean) {
        val b = _binding ?: return
        if (topChromeHeightPx <= 0) {
            b.headerGlassView.glassProgress = 0f
            return
        }
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = tabScrollOffsets[currentTabIndex].toFloat(),
            density = resources.displayMetrics.density,
        )
        b.headerGlassView.activeSolidHeightPx = topChromeHeightPx.toFloat()
        b.headerGlassView.glassProgress = state.glassProgress
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            b.headerGlassView.notifyBackdropChanged()
        }
        if (notifyBackdrop) {
            b.discoverTabletSegmentedTabs?.notifyBackdropChanged()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private class DiscoverPagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = 3
        override fun createFragment(position: Int): Fragment = when (position) {
            TAB_CHECKIN -> DiscoverCheckinSubFragment()
            TAB_FAQ -> DiscoverFaqSubFragment()
            else -> DiscoverFeedSubFragment()
        }
    }

    companion object {
        const val TAB_FEED = 0
        const val TAB_CHECKIN = 1
        const val TAB_FAQ = 2
        private const val STATE_TAB_INDEX = "discover.native.tab_index"
        private const val FOREGROUND_REFRESH_MIN_INTERVAL_MS = 60_000L
    }
}
