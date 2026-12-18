package cn.partialy.pm.ui.mine

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import cn.partialy.pm.activity.AccountProfileActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.databinding.FragmentMineBinding
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.listening.ListeningManager
import cn.partialy.pm.listening.orEmpty
import cn.partialy.pm.listening.formatListeningDuration
import cn.partialy.pm.ui.collapsing.CollapsingHeaderPolicy
import cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.im.ImFormatters
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.color.MaterialColors
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MineFragment : Fragment(), MinePageHost {

    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var listeningManager: ListeningManager
    @Inject lateinit var sidebarMenuRepository: SidebarMenuRepository
    @Inject lateinit var thirdPartyAccountsRepository: ThirdPartyAccountsRepository
    @Inject lateinit var wyCookieRepository: WyCookieRepository

    private var _binding: FragmentMineBinding? = null
    private val binding get() = _binding!!
    private var appBarOffsetListener: AppBarLayout.OnOffsetChangedListener? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var currentHeaderAlpha = 0f
    private var pendingTabIndex: Int? = null
    private var backgroundController: MineHeaderBackgroundController? = null
    private val backgroundPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { backgroundController?.importImage(it) }
    }

    override fun selectTab(tabKey: String, smoothScroll: Boolean) {
        val target = when (tabKey) {
            "overview" -> 0
            "playlist", "custom_playlists", "favorite_playlists" -> 1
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

    override fun refreshProfileBackground() {
        backgroundController?.refresh()
    }

    override fun onResume() {
        super.onResume()
        refreshProfileBackground()
        refreshAccountHeader()
        if ((activity as? MainActivity)?.isMineContentActive() == true) {
            restoreSystemBarStyleForCurrentHeader()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentMineBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        backgroundController?.close()
        backgroundController = null
        appBarOffsetListener?.let { binding.mineAppBar.removeOnOffsetChangedListener(it) }
        appBarOffsetListener = null
        pageChangeCallback?.let(binding.mineTabViewPager::unregisterOnPageChangeCallback)
        pageChangeCallback = null
        binding.mineTabViewPager.adapter = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, null)
        super.onDestroyView()
        _binding = null
    }

    @SuppressLint("ResourceAsColor")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupInsets(view)

        binding.mineMenuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer()
        }
        binding.mineNotificationButton.setOnClickListener {
            openNotificationEntry()
        }

        binding.avatarImageView.setOnClickListener { openAccountEntry() }
        binding.mineHeaderAccountEntry.setOnClickListener { openAccountEntry() }
        val background = MineHeaderBackgroundController(
            activity = requireActivity(),
            owner = viewLifecycleOwner,
            imageView = binding.profileBgImageView,
            accounts = thirdPartyAccountsRepository,
            wyRepository = wyCookieRepository,
        )
        backgroundController = background
        binding.profileBgImageView.setOnClickListener {
            background.showOptions { backgroundPicker.launch("image/*") }
        }
        background.refresh()

        refreshAccountHeader()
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
            }
        }

        val triggerPx = (200f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        appBarOffsetListener = AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            val chrome = CollapsingHeaderPolicy.resolveChrome(
                verticalOffset = verticalOffset,
                triggerPx = triggerPx,
            )
            currentHeaderAlpha = chrome.progress
            binding.mineHeaderBg.alpha = currentHeaderAlpha
            applyStatusBarIconStyle(currentHeaderAlpha)

            val iconTint = if (chrome.useSurfaceIcons) {
                R.color.colorOnBgNormal
            } else {
                android.R.color.white
            }
            binding.mineHeaderAccountEntry.isVisible = chrome.showTitle
            val color = requireContext().getColor(iconTint)
            binding.mineMenuButton.setColorFilter(color)
            binding.mineNotificationButton.setColorFilter(color)
        }
        appBarOffsetListener?.let(binding.mineAppBar::addOnOffsetChangedListener)

        binding.mineHeaderBg.alpha = 0f
        applyStatusBarIconStyle(0f)
        run {
            val color = requireContext().getColor(android.R.color.white)
            binding.mineMenuButton.setColorFilter(color)
            binding.mineNotificationButton.setColorFilter(color)
        }

        binding.mineTabViewPager.adapter = MineTabPagerAdapter(this)
        binding.mineTabViewPager.offscreenPageLimit = 1
        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                applyMineTabStyle(position)
            }
        }
        pageChangeCallback?.let(binding.mineTabViewPager::registerOnPageChangeCallback)
        val initialTab = pendingTabIndex ?: 0
        pendingTabIndex = null
        if (initialTab != 0) {
            binding.mineTabViewPager.setCurrentItem(initialTab, false)
        }
        applyMineTabStyle(initialTab)

        binding.tabMineText.setOnClickListener {
            binding.mineTabViewPager.setCurrentItem(0, true)
        }
        binding.tabPlaylistsText.setOnClickListener {
            binding.mineTabViewPager.setCurrentItem(1, true)
        }
    }

    private fun setupInsets(root: View) {
        val baseHeaderHeightPx = resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val statusBarTopPx = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val metrics = CollapsingHeaderPolicy.resolveLayout(
                baseHeaderHeightPx = baseHeaderHeightPx,
                statusBarTopPx = statusBarTopPx,
            )

            binding.mineHeaderBar.updateLayoutParams<ViewGroup.LayoutParams> {
                height = metrics.overlayHeightPx
            }
            binding.mineHeaderContent.updatePadding(top = metrics.contentPaddingTopPx)
            binding.mineCollapsingHeader.minimumHeight = metrics.collapsingMinimumHeightPx
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun applyStatusBarIconStyle(headerAlpha: Float) {
        val host = activity as? MainActivity ?: return
        if (!host.isMineContentActive() || host.isMainDrawerActive()) return
        val isDarkMode =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(requireActivity().window, requireView())
        controller.isAppearanceLightStatusBars = !isDarkMode && headerAlpha >= 0.5f
    }

    /** MainActivity 确认「我的」为当前顶层页后，按当前折叠进度恢复状态栏图标颜色。 */
    override fun restoreSystemBarStyleForCurrentHeader() {
        if (_binding == null || view == null) return
        applyStatusBarIconStyle(currentHeaderAlpha)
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

    /** 两处账号入口共用同一份系统账号快照。 */
    override fun refreshAccountHeader() {
        val b = _binding ?: return
        val session = AccountSessionStore.read(requireContext())
        val username = session.user.displayName.ifBlank { getString(R.string.account_default_user) }
        if (session.loggedIn) {
            b.nicknameTextView.text = username
            b.subtitleTextView.text = session.user.email.ifBlank { getString(R.string.account_logged_in_sync_hint) }
        } else {
            b.nicknameTextView.setText(R.string.account_login_or_register)
            b.subtitleTextView.setText(R.string.account_login_sync_hint)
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
            b.vipExpiryTextView.contentDescription = getString(
                R.string.mine_vip_expiry_cd,
                expiryText,
            )
            b.vipExpiryTextView.isVisible = true
        } else {
            b.vipExpiryTextView.text = ""
            b.vipExpiryTextView.contentDescription = null
            b.vipExpiryTextView.isVisible = false
        }
        cn.partialy.pm.ui.credentialcontribution.bindContributorBadge(b.contributorBadge, session.user, session.loggedIn, onPhoto = true)
        applyListeningSummary()
        renderNotificationEntry()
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

    /** 选中：onSurface、加粗。未选：onSurfaceVariant（随浅色/深色主题变化，避免夜间仍用 #333）。 */
    private fun applyMineTabStyle(selectedIndex: Int) {
        val ctx = requireContext()
        val onSurface = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurface,
            android.graphics.Color.BLACK,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            ContextCompat.getColor(ctx, R.color.text_secondary),
        )
        fun styleTab(tv: android.widget.TextView, selected: Boolean) {
            tv.setTextColor(if (selected) onSurface else onSurfaceVariant)
            tv.alpha = 1f
            tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        styleTab(binding.tabMineText, selectedIndex == 0)
        styleTab(binding.tabPlaylistsText, selectedIndex == 1)
    }

}
