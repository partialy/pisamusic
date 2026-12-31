package cn.partialy.pm.ui.home.refreshed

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.databinding.FragmentHomeRefreshedBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.home.TabletTopChromeHost
import cn.partialy.pm.ui.home.bindTabletLeadingTabs
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 焕新首页宿主：
 * - 顶部淡蓝白氛围渐变 + 悬浮清透磨砂（推荐 / 云盘走范式一；排行 / 歌单走范式二透明固定）
 * - 左侧「推荐 / 排行 / 云盘 / 歌单」渐变短线指示器 Tab + 右侧搜索与侧栏菜单
 */
@AndroidEntryPoint
class HomeRefreshedFragment : Fragment(), HomeRefreshedTabHost {

    @Inject
    lateinit var sidebarMenuRepository: SidebarMenuRepository

    @Inject
    lateinit var configManager: ConfigManager

    private var _binding: FragmentHomeRefreshedBinding? = null
    private val binding get() = _binding!!
    private val isTabletLayout: Boolean
        get() = _binding?.homeTabletSegmentedTabs != null

    private var animatedTabs: PmAnimatedTextTabs? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var offscreenWarmupRunnable: Runnable? = null

    private var statusBarTopPx = 0
    private var topChromeHeightPx = 0
    private var currentTabIndex = 0
    private var pendingTabIndex: Int? = null
    private var pagerUserDragging = false
    private val tabScrollOffsets = IntArray(4)

    private val _topChromeInsetFlow = MutableStateFlow(0)
    override val topChromeInsetFlow: StateFlow<Int> = _topChromeInsetFlow.asStateFlow()

    private val _bottomChromeInsetFlow = MutableStateFlow(0)
    override val bottomChromeInsetFlow: StateFlow<Int> = _bottomChromeInsetFlow.asStateFlow()

    private val _horizontalSafeInsetFlow = MutableStateFlow(0 to 0)
    override val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>> = _horizontalSafeInsetFlow.asStateFlow()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeRefreshedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        currentTabIndex = pendingTabIndex ?: savedInstanceState?.getInt(STATE_TAB_INDEX, 0)?.coerceIn(0, 3) ?: 0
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
        observeSidebarRedDot()
        observeNotificationBadge()
        observeBottomInset()
        renderNotificationEntry()
    }

    override fun onResume() {
        super.onResume()
        _binding?.homeTabletSegmentedTabs?.setHostActive(true)
        applyHeaderAppearanceSettings()
    }

    override fun onPause() {
        _binding?.homeTabletSegmentedTabs?.setHostActive(false)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB_INDEX, currentTabIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        offscreenWarmupRunnable?.let { binding.homeRefreshedViewPager.removeCallbacks(it) }
        offscreenWarmupRunnable = null
        pageChangeCallback?.let(binding.homeRefreshedViewPager::unregisterOnPageChangeCallback)
        pageChangeCallback = null
        animatedTabs?.dispose()
        animatedTabs = null
        binding.homeTabletSegmentedTabs?.release()
        binding.headerGlassView.bindBackdropSource(null)
        binding.homeRefreshedViewPager.adapter = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, null)
        super.onDestroyView()
        _binding = null
    }

    fun warmUpOffscreenTabsIfNeeded() {
        val pager = _binding?.homeRefreshedViewPager ?: return
        if (pager.offscreenPageLimit >= 1 || offscreenWarmupRunnable != null) return
        val task = Runnable {
            offscreenWarmupRunnable = null
            val livePager = _binding?.homeRefreshedViewPager
            if (isAdded && livePager != null && livePager.offscreenPageLimit < 1) {
                livePager.offscreenPageLimit = 1
            }
        }
        offscreenWarmupRunnable = task
        pager.postDelayed(task, HOME_OFFSCREEN_WARMUP_DELAY_MS)
    }

    override fun onTabScrolled(tabIndex: Int, scrollYPx: Int) {
        if (tabIndex !in tabScrollOffsets.indices) return
        tabScrollOffsets[tabIndex] = scrollYPx.coerceAtLeast(0)
        if (tabIndex == currentTabIndex) {
            syncHeaderGlass(notifyBackdrop = true)
        }
    }

    override fun selectTab(position: Int, smoothScroll: Boolean) {
        val target = position.coerceIn(0, 3)
        if (_binding == null) {
            pendingTabIndex = target
            return
        }
        pendingTabIndex = null
        if (binding.homeRefreshedViewPager.currentItem != target) {
            binding.homeRefreshedViewPager.setCurrentItem(target, smoothScroll)
        }
    }

    fun applyHeaderAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        b.homeTabletSegmentedTabs?.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderGlass(notifyBackdrop = true)
        renderNotificationEntry()
        childFragmentManager.fragments.forEach { child ->
            if (child is HomeRefreshedAppearanceObserver && child.isAdded) {
                child.onHostAppearanceSettingsChanged()
            }
        }
    }

    internal fun transitionHeaderViews(): List<View> =
        _binding?.let { listOf(it.topChrome, it.headerGlassView) }.orEmpty()

    private var systemSafeLeftPx = 0
    private var systemSafeRightPx = 0
    private var leftRailInsetPx = 0

    private fun applyHorizontalSafeInsets() {
        val b = _binding ?: return
        val baseHeaderStartPx = if (isTabletLayout) dp(20) else dp(18)
        val baseHeaderEndPx = if (isTabletLayout) dp(20) else dp(10)
        val effectiveLeft = systemSafeLeftPx + leftRailInsetPx
        val nextLeft = baseHeaderStartPx + effectiveLeft
        val nextRight = baseHeaderEndPx + systemSafeRightPx
        if (b.headerBar.paddingLeft != nextLeft || b.headerBar.paddingRight != nextRight) {
            b.headerBar.updatePadding(left = nextLeft, right = nextRight)
        }
        val nextSafe = effectiveLeft to systemSafeRightPx
        if (_horizontalSafeInsetFlow.value != nextSafe) {
            _horizontalSafeInsetFlow.value = nextSafe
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
        binding.homeTabletSegmentedTabs?.let { tabs ->
            (activity as? TabletTopChromeHost)?.bindTabletLeadingTabs(viewLifecycleOwner, binding.headerBar, tabs) {
                tabletRowOffsetPx = it
                updateHeaderHeight()
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            statusBarTopPx = maxOf(bars.top, cutout.top)
            systemSafeLeftPx = maxOf(bars.left, cutout.left)
            systemSafeRightPx = maxOf(bars.right, cutout.right)
            if (binding.statusBarSpacer.layoutParams.height != statusBarTopPx) {
                binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            }
            applyHorizontalSafeInsets()
            updateHeaderHeight()
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun setupHeaderActions() {
        binding.searchButton?.setOnClickListener {
            (activity as? MainActivity)?.openSearchFromHome()
        }
        binding.homeTabletSearchPill?.setOnClickListener {
            (activity as? MainActivity)?.openSearchFromHome()
        }
        binding.homeNotificationButton?.setOnClickListener {
            openNotificationEntry()
        }
        binding.menuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer(binding.menuButton)
        }
    }

    private fun setupTabsAndPager() {
        val ctx = requireContext()
        val tabletSegment = binding.homeTabletSegmentedTabs
        if (tabletSegment != null) {
            tabletSegment.setTabs(
                titles = listOf(
                    getString(R.string.home_tab_recommend),
                    getString(R.string.home_tab_ranking),
                    getString(R.string.home_tab_favorite),
                    getString(R.string.home_tab_playlist_square),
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
            val strip = binding.homeTabStrip ?: return
            val tabRec = binding.tabRecommendContainer ?: return
            val tabRank = binding.tabRankingContainer ?: return
            val tabCloud = binding.tabCloudContainer ?: return
            val tabSquare = binding.tabSquareContainer ?: return
            val labelRec = binding.tabRecommendLabel ?: return
            val labelRank = binding.tabRankingLabel ?: return
            val labelCloud = binding.tabCloudLabel ?: return
            val labelSquare = binding.tabSquareLabel ?: return

            val indicator = (ContextCompat.getDrawable(ctx, R.drawable.bg_search_tab_indicator)?.mutate()
                as? GradientDrawable) ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
            }
            animatedTabs = PmAnimatedTextTabs(
                strip = strip,
                items = listOf(tabRec, tabRank, tabCloud, tabSquare),
                labels = listOf(labelRec, labelRank, labelCloud, labelSquare),
                selectedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary),
                normalColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary),
                normalScale = 16f / 20f,
                indicatorWidth = dp(20),
                indicatorHeight = dp(3),
                indicatorBottom = dp(5),
                indicator = indicator,
                updateWeight = true,
            )
            tabRec.setOnClickListener { selectTab(TAB_RECOMMEND, true) }
            tabRank.setOnClickListener { selectTab(TAB_RANKING, true) }
            val cloudAllowed = cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("cloud_music")
            tabCloud.isVisible = cloudAllowed
            tabCloud.setOnClickListener {
                if (cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(requireActivity(), "cloud_music")) {
                    selectTab(TAB_CLOUD, true)
                }
            }
            tabSquare.setOnClickListener { selectTab(TAB_SQUARE, true) }
        }

        val pagerAdapter = HomeRefreshedFragmentStateAdapter(this)
        binding.homeRefreshedViewPager.adapter = pagerAdapter
        binding.homeRefreshedViewPager.setCurrentItem(currentTabIndex, false)
        animatedTabs?.setProgress(currentTabIndex.toFloat())

        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                when (state) {
                    ViewPager2.SCROLL_STATE_DRAGGING -> {
                        pagerUserDragging = true
                        _binding?.homeTabletSegmentedTabs?.setPagerScrollActive(true)
                    }
                    ViewPager2.SCROLL_STATE_IDLE -> {
                        if (pagerUserDragging) {
                            pagerUserDragging = false
                            _binding?.homeTabletSegmentedTabs?.finishPagerScroll(currentTabIndex)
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
                    _binding?.homeTabletSegmentedTabs?.setPagerScrollProgress(position + positionOffset)
                }
            }

            override fun onPageSelected(position: Int) {
                currentTabIndex = position
                animatedTabs?.animateTo(position)
                if (!pagerUserDragging) {
                    _binding?.homeTabletSegmentedTabs?.setSelectedIndex(position, animate = true)
                }
                syncHeaderGlass(notifyBackdrop = true)
            }
        }.also(binding.homeRefreshedViewPager::registerOnPageChangeCallback)

        syncHeaderGlass(notifyBackdrop = false)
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
        val container = b.homeNotificationContainer ?: return
        val badge = b.homeNotificationBadge ?: return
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

    private fun observeSidebarRedDot() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sidebarMenuRepository.state.collect { state ->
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
        val featherPx = ceil(b.headerGlassView.effectiveFeatherHeightPx).toInt()
        val totalHeight = (topChromeHeightPx + featherPx).coerceAtLeast(1)
        if (b.headerGlassView.layoutParams.height != totalHeight) {
            b.headerGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass(notifyBackdrop: Boolean) {
        val b = _binding ?: return
        if (currentTabIndex == TAB_RANKING || currentTabIndex == TAB_SQUARE) {
            // 范式二：排行与歌单页顶栏固定透明，永不触发磨砂
            b.headerGlassView.glassProgress = 0f
            b.homeTabletSegmentedTabs?.notifyBackdropChanged()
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
            b.homeTabletSegmentedTabs?.notifyBackdropChanged()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    internal companion object {
        private const val HOME_OFFSCREEN_WARMUP_DELAY_MS = 500L
        const val STATE_TAB_INDEX = "home.refreshed.tab_index"
        const val TAB_RECOMMEND = 0
        const val TAB_RANKING = 1
        const val TAB_CLOUD = 2
        const val TAB_SQUARE = 3
    }
}
