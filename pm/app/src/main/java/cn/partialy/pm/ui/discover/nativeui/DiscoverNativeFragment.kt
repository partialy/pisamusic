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
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.databinding.FragmentDiscoverNativeBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.discover.qa.DiscoverFaqSubFragment
import cn.partialy.pm.ui.discover.qa.DiscoverFaqViewModel
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainBottomChromeHost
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
 * - 顶栏双 Tab（发现 | 签到）+ ViewPager2 横滑切换 + PmAnimatedTextTabs 连续渐变指示器
 * - 签到 Tab 右上角未签红点实时联动
 * - 范式一悬浮清透磨砂 + 底部羽化，双向同步当前可见子页滚动偏移
 */
@AndroidEntryPoint
class DiscoverNativeFragment : Fragment(), DiscoverTabHost {

    private var _binding: FragmentDiscoverNativeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DiscoverNativeViewModel by viewModels()
    private val faqViewModel: DiscoverFaqViewModel by viewModels()

    @Inject lateinit var sidebarMenuRepository: SidebarMenuRepository

    private var animatedTabs: PmAnimatedTextTabs? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null

    private var statusBarTopPx: Int = 0
    private var topChromeHeightPx: Int = 0
    private var currentTabIndex: Int = TAB_FEED
    private var pendingTabIndex: Int? = null
    private val tabScrollOffsets = IntArray(3)

    private val _topChromeInsetFlow = MutableStateFlow(0)
    override val topChromeInsetFlow: StateFlow<Int> = _topChromeInsetFlow.asStateFlow()

    private val _bottomChromeInsetFlow = MutableStateFlow(0)
    override val bottomChromeInsetFlow: StateFlow<Int> = _bottomChromeInsetFlow.asStateFlow()

    private val _horizontalSafeInsetFlow = MutableStateFlow(0 to 0)
    override val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>> = _horizontalSafeInsetFlow.asStateFlow()

    private val accountChangedListener: () -> Unit = {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.onAccountChanged()
            faqViewModel.onAccountChanged()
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
        topChromeHeightPx = resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        _topChromeInsetFlow.value = topChromeHeightPx

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsets(view)
        setupHeaderActions()
        setupTabsAndPager()
        observeCheckinRedDot()
        observeBottomInset()
        observeSidebarRedDot()

        AccountSessionStore.onLibraryAccountChanged(accountChangedListener)
    }

    override fun onResume() {
        super.onResume()
        applyAppearanceSettings()
        viewModel.recomputeBadges()
        viewModel.refreshAll(initial = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB_INDEX, currentTabIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountChangedListener)
        pageChangeCallback?.let { _binding?.discoverViewPager?.unregisterOnPageChangeCallback(it) }
        pageChangeCallback = null
        animatedTabs?.dispose()
        animatedTabs = null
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
            syncHeaderGlass(notifyBackdrop = false)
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
        if (b.discoverViewPager.currentItem != target) {
            b.discoverViewPager.setCurrentItem(target, smoothScroll)
        }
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

    fun applyAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderGlass(notifyBackdrop = true)
    }

    fun transitionHeaderViews(): List<View> =
        _binding?.let { listOf(it.topChrome, it.headerGlassView) }.orEmpty()

    private fun setupInsets(root: View) {
        val baseHeaderHeightPx = resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyHeaderHorizontalPadding()
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            statusBarTopPx = bars.top
            val safeLeft = maxOf(bars.left, cutout.left)
            val safeRight = maxOf(bars.right, cutout.right)
            _binding?.let { b ->
                if (b.statusBarSpacer.layoutParams.height != statusBarTopPx) {
                    b.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                }
                topChromeHeightPx = statusBarTopPx + baseHeaderHeightPx
                _topChromeInsetFlow.value = topChromeHeightPx
                _horizontalSafeInsetFlow.value = safeLeft to safeRight
                applyHeaderHorizontalPadding()
                updateGlassBounds()
                syncHeaderGlass(notifyBackdrop = true)
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun applyHeaderHorizontalPadding() {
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
        // 右侧 menuButton 自身含 9dp 内边距，平板横屏取 28dp 即可使视觉右缘对齐下方 36dp 基线。
        val rightPad = if (useTabletWidePad) dp(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP - 8) else dp(10)
        b.headerBar.updatePadding(
            left = leftPad + safeLeft,
            right = rightPad + safeRight,
        )
    }

    private fun setupHeaderActions() {
        binding.searchButton.setOnClickListener {
            val main = activity as? MainActivity
            if (main != null) main.openSearchFromHome() else SearchActivity.start(requireContext())
        }
        binding.menuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer()
        }
    }

    private fun setupTabsAndPager() {
        val ctx = requireContext()
        val indicator = (ContextCompat.getDrawable(ctx, R.drawable.bg_search_tab_indicator)?.mutate()
            as? GradientDrawable) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
        }
        animatedTabs = PmAnimatedTextTabs(
            strip = binding.discoverTabStrip,
            items = listOf(binding.tabDiscoverContainer, binding.tabCheckinContainer, binding.tabFaqContainer),
            labels = listOf(binding.tabDiscoverLabel, binding.tabCheckinLabel, binding.tabFaqLabel),
            selectedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary),
            normalColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary),
            normalScale = 16f / 20f,
            indicatorWidth = dp(20),
            indicatorHeight = dp(3),
            indicatorBottom = dp(5),
            indicator = indicator,
            updateWeight = true,
        )

        binding.tabDiscoverContainer.setOnClickListener { selectTab(TAB_FEED, true) }
        binding.tabCheckinContainer.setOnClickListener { selectTab(TAB_CHECKIN, true) }
        binding.tabFaqContainer.setOnClickListener { selectTab(TAB_FAQ, true) }

        binding.discoverViewPager.adapter = DiscoverPagerAdapter(this)
        binding.discoverViewPager.offscreenPageLimit = 2
        binding.discoverViewPager.setCurrentItem(currentTabIndex, false)
        animatedTabs?.setProgress(currentTabIndex.toFloat())

        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int,
            ) {
                animatedTabs?.setProgress(position + positionOffset)
            }

            override fun onPageSelected(position: Int) {
                currentTabIndex = position
                animatedTabs?.animateTo(position)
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
                    _binding?.checkinTabRedDot?.isVisible = enabled && !signedToday
                }
            }
        }
    }

    private fun observeBottomInset() {
        val host = activity as? MainBottomChromeHost ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.bottomContentInsetFlow.collectLatest { inset ->
                    _bottomChromeInsetFlow.value = inset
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
    }
}
