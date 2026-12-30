package cn.partialy.pm.ui.home.fm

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
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.databinding.FragmentFmHostBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.home.TabletTopChromeHost
import cn.partialy.pm.ui.home.bindTabletLeadingTabs
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.message.PmMessage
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
 * 底部第二导航栏「FM」顶层宿主：
 * - 镜像首页/发现范式一悬浮清透磨砂顶栏（手机端 `KG / WY / QQ` + 平板端玻璃分段器）；
 * - 关联 `ViewPager2` 三个独立音源页，共享同一个 [HomeFmViewModel] 与播控事件弹窗；
 * - 离开页面或非当前页时通过 [activePageSourceFlow] 自动停帧，零后台空转。
 */
@AndroidEntryPoint
class FmHostFragment : Fragment(), FmTabHost {

    @Inject
    lateinit var sidebarMenuRepository: SidebarMenuRepository

    @Inject
    lateinit var configManager: ConfigManager

    private val viewModel: HomeFmViewModel by viewModels()

    private var _binding: FragmentFmHostBinding? = null
    private val binding get() = _binding!!
    private val isTabletLayout: Boolean
        get() = _binding?.fmTabletSegmentedTabs != null

    private var animatedTabs: PmAnimatedTextTabs? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var offscreenWarmupIdleHandler: android.os.MessageQueue.IdleHandler? = null

    private var statusBarTopPx = 0
    private var topChromeHeightPx = 0
    private var currentTabIndex = TAB_KG
    private var pendingTabIndex: Int? = null
    private var pagerUserDragging = false
    private var isHostForeground = false
    private val tabScrollOffsets = IntArray(3)

    private val _topChromeInsetFlow = MutableStateFlow(0)
    override val topChromeInsetFlow: StateFlow<Int> = _topChromeInsetFlow.asStateFlow()

    private val _bottomChromeInsetFlow = MutableStateFlow(0)
    override val bottomChromeInsetFlow: StateFlow<Int> = _bottomChromeInsetFlow.asStateFlow()

    private val _horizontalSafeInsetFlow = MutableStateFlow(0 to 0)
    override val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>> = _horizontalSafeInsetFlow.asStateFlow()

    private val _activePageSourceFlow = MutableStateFlow<FmSource?>(null)
    override val activePageSourceFlow: StateFlow<FmSource?> = _activePageSourceFlow.asStateFlow()

    private var systemSafeLeftPx = 0
    private var systemSafeRightPx = 0
    private var leftRailInsetPx = 0

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentFmHostBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        currentTabIndex = pendingTabIndex ?: savedInstanceState?.getInt(STATE_TAB_INDEX, TAB_KG)?.coerceIn(0, 2) ?: TAB_KG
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
        observeViewModelEvents()
        observeSidebarRedDot()
        observeNotificationBadge()
        observeBottomInset()
        renderNotificationEntry()

        val initialSource = tabIndexToSource(currentTabIndex)
        viewModel.selectSource(initialSource, autoLoad = isHostForeground)
        syncActivePageSource()
    }

    override fun onResume() {
        super.onResume()
        _binding?.fmTabletSegmentedTabs?.setHostActive(true)
        applyHeaderAppearanceSettings()
        syncActivePageSource()
    }

    override fun onPause() {
        _binding?.fmTabletSegmentedTabs?.setHostActive(false)
        _activePageSourceFlow.value = null
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB_INDEX, currentTabIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        offscreenWarmupIdleHandler?.let { android.os.Looper.myQueue().removeIdleHandler(it) }
        offscreenWarmupIdleHandler = null
        pageChangeCallback?.let(binding.fmViewPager::unregisterOnPageChangeCallback)
        pageChangeCallback = null
        animatedTabs?.dispose()
        animatedTabs = null
        binding.fmTabletSegmentedTabs?.release()
        binding.headerGlassView.bindBackdropSource(null)
        binding.fmViewPager.adapter = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, null)
        _activePageSourceFlow.value = null
        super.onDestroyView()
        _binding = null
    }

    override fun onTabScrolled(tabIndex: Int, scrollYPx: Int) {
        if (tabIndex !in tabScrollOffsets.indices) return
        tabScrollOffsets[tabIndex] = scrollYPx.coerceAtLeast(0)
        if (tabIndex == currentTabIndex) {
            syncHeaderGlass(notifyBackdrop = true)
        }
    }

    fun selectTab(position: Int, smoothScroll: Boolean = true) {
        val target = position.coerceIn(0, 2)
        if (_binding == null) {
            pendingTabIndex = target
            currentTabIndex = target
            return
        }
        pendingTabIndex = null
        if (binding.fmViewPager.currentItem != target) {
            binding.fmViewPager.setCurrentItem(target, smoothScroll)
        } else {
            val source = tabIndexToSource(target)
            viewModel.selectSource(source, autoLoad = isHostForeground)
            syncActivePageSource()
        }
    }

    fun onFmForegroundChanged(active: Boolean) {
        isHostForeground = active
        if (_binding == null) return
        syncActivePageSource()
        if (active) {
            val source = tabIndexToSource(currentTabIndex)
            viewModel.ensureSourceLoaded(source)
            syncHeaderGlass(notifyBackdrop = true)
        }
    }

    fun warmUpOffscreenTabsIfNeeded() {
        val pager = _binding?.fmViewPager ?: return
        if (pager.offscreenPageLimit >= 1 || offscreenWarmupIdleHandler != null) return
        val handler = android.os.MessageQueue.IdleHandler {
            offscreenWarmupIdleHandler = null
            val livePager = _binding?.fmViewPager
            if (isAdded && livePager != null && livePager.offscreenPageLimit < 1) {
                livePager.offscreenPageLimit = 1
            }
            false
        }
        offscreenWarmupIdleHandler = handler
        android.os.Looper.myQueue().addIdleHandler(handler)
    }

    fun applyHeaderAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        b.fmTabletSegmentedTabs?.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderGlass(notifyBackdrop = true)
        renderNotificationEntry()
    }

    internal fun transitionHeaderViews(): List<View> =
        _binding?.let { listOf(it.topChrome, it.headerGlassView) }.orEmpty()

    private fun syncActivePageSource() {
        _activePageSourceFlow.value = if (isHostForeground && isResumed) {
            tabIndexToSource(currentTabIndex)
        } else {
            null
        }
    }

    private fun applyHorizontalSafeInsets() {
        val b = _binding ?: return
        val baseHeaderStartPx = if (isTabletLayout) dp(20) else dp(18)
        val baseHeaderEndPx = if (isTabletLayout) dp(20) else dp(10)
        val effectiveLeft = systemSafeLeftPx + leftRailInsetPx
        b.headerBar.updatePadding(
            left = baseHeaderStartPx + effectiveLeft,
            right = baseHeaderEndPx + systemSafeRightPx,
        )
        _horizontalSafeInsetFlow.value = effectiveLeft to systemSafeRightPx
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

    private fun observeViewModelEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is HomeFmUiEvent.ConfirmExitListenTogether -> {
                            PmMinimalDialog.show(
                                context = requireContext(),
                                title = getString(R.string.fm_listen_together_confirm_title),
                                message = getString(R.string.fm_listen_together_confirm_message),
                                cancelText = getString(R.string.cancel),
                                confirmText = getString(R.string.fm_listen_together_confirm_action),
                                onConfirm = { viewModel.confirmExitListenTogether(event) },
                            )
                        }
                        is HomeFmUiEvent.ShowInfo -> PmMessage.info(this@FmHostFragment, event.message)
                        is HomeFmUiEvent.ShowError -> PmMessage.error(this@FmHostFragment, event.message)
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
        binding.fmTabletSegmentedTabs?.let { tabs ->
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
            binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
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
        binding.fmTabletSearchPill?.setOnClickListener {
            (activity as? MainActivity)?.openSearchFromHome()
        }
        binding.fmNotificationButton?.setOnClickListener {
            openNotificationEntry()
        }
        binding.menuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer(binding.menuButton)
        }
    }

    private fun setupTabsAndPager() {
        val ctx = requireContext()
        val tabletSegment = binding.fmTabletSegmentedTabs
        if (tabletSegment != null) {
            tabletSegment.setTabs(
                titles = listOf(
                    getString(R.string.fm_tab_kg),
                    getString(R.string.fm_tab_wy),
                    getString(R.string.fm_tab_qq),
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
            val strip = binding.fmTabStrip ?: return
            val tabKg = binding.tabKgContainer ?: return
            val tabWy = binding.tabWyContainer ?: return
            val tabQq = binding.tabQqContainer ?: return
            val labelKg = binding.tabKgLabel ?: return
            val labelWy = binding.tabWyLabel ?: return
            val labelQq = binding.tabQqLabel ?: return

            val indicator = (ContextCompat.getDrawable(ctx, R.drawable.bg_search_tab_indicator)?.mutate()
                as? GradientDrawable) ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
            }
            animatedTabs = PmAnimatedTextTabs(
                strip = strip,
                items = listOf(tabKg, tabWy, tabQq),
                labels = listOf(labelKg, labelWy, labelQq),
                selectedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary),
                normalColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary),
                normalScale = 16f / 20f,
                indicatorWidth = dp(20),
                indicatorHeight = dp(3),
                indicatorBottom = dp(5),
                indicator = indicator,
                updateWeight = true,
            )
            tabKg.setOnClickListener { selectTab(TAB_KG, true) }
            tabWy.setOnClickListener { selectTab(TAB_WY, true) }
            tabQq.setOnClickListener { selectTab(TAB_QQ, true) }
        }

        binding.fmViewPager.adapter = FmPagerAdapter(this)
        binding.fmViewPager.setCurrentItem(currentTabIndex, false)
        animatedTabs?.setProgress(currentTabIndex.toFloat())

        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                when (state) {
                    ViewPager2.SCROLL_STATE_DRAGGING -> {
                        pagerUserDragging = true
                        _binding?.fmTabletSegmentedTabs?.setPagerScrollActive(true)
                    }
                    ViewPager2.SCROLL_STATE_IDLE -> {
                        if (pagerUserDragging) {
                            pagerUserDragging = false
                            _binding?.fmTabletSegmentedTabs?.finishPagerScroll(currentTabIndex)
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
                    _binding?.fmTabletSegmentedTabs?.setPagerScrollProgress(position + positionOffset)
                }
            }

            override fun onPageSelected(position: Int) {
                currentTabIndex = position
                animatedTabs?.animateTo(position)
                if (!pagerUserDragging) {
                    _binding?.fmTabletSegmentedTabs?.setSelectedIndex(position, animate = true)
                }
                val source = tabIndexToSource(position)
                viewModel.selectSource(source, autoLoad = isHostForeground)
                syncActivePageSource()
                syncHeaderGlass(notifyBackdrop = true)
            }
        }.also(binding.fmViewPager::registerOnPageChangeCallback)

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
        val container = b.fmNotificationContainer ?: return
        val badge = b.fmNotificationBadge ?: return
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
                    SidebarMenuBadgeBinder.bind(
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
            b.fmTabletSegmentedTabs?.notifyBackdropChanged()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    internal companion object {
        const val STATE_TAB_INDEX = "fm.host.tab_index"
        const val TAB_KG = 0
        const val TAB_WY = 1
        const val TAB_QQ = 2

        fun tabIndexToSource(index: Int): FmSource = when (index) {
            TAB_WY -> FmSource.Y
            TAB_QQ -> FmSource.Q
            else -> FmSource.K
        }

        fun sourceToTabIndex(source: FmSource): Int = when (source) {
            FmSource.K -> TAB_KG
            FmSource.Y -> TAB_WY
            FmSource.Q -> TAB_QQ
        }
    }
}
