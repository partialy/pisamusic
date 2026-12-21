package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityCredentialContributionLoginBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.credentialcontribution.*
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@AndroidEntryPoint
class CredentialContributionLoginActivity : BaseActivity() {
    private val model: FireflyCenterViewModel by viewModels()
    private val authModel: CredentialContributionViewModel by viewModels()
    private lateinit var binding: ActivityCredentialContributionLoginBinding
    private lateinit var leaderboard: FireflyLeaderboardPage
    private lateinit var mine: FireflyMyContributionsPage
    private lateinit var rewards: FireflyRewardsPage
    private lateinit var tabs: PmAnimatedTextTabs
    private var authSheet: ContributionAuthBottomSheet? = null
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            tabs.setProgress(position + positionOffset)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityCredentialContributionLoginBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        super.onCreate(savedInstanceState)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        val footerPadding = binding.footer.paddingBottom
        binding.root.applySystemBarsInsets { bars ->
            binding.statusBarSpacer.updateLayoutParams { height = bars.top }
            binding.footer.updatePadding(bottom = footerPadding + bars.bottom)
        }
        binding.backButton.setOnClickListener { finish() }
        binding.savedCountBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(0xFFEF4444.toInt())
        }
        binding.savedCredentialsButton.setOnClickListener { openSavedCredentials() }
        binding.rulesButton.setOnClickListener { showRules() }
        binding.participateButton.setOnClickListener { openAuth() }

        leaderboard = FireflyLeaderboardPage(this, ::login, { binding.pager.setCurrentItem(TAB_MINE, true) }, model::refresh, runtimeConfigManager::resolveSystemUrl)
        mine = FireflyMyContributionsPage(this, ::login, model::refresh, model::loadMoreMine, ::confirmWithdraw) { source, id ->
            openAuth(source, id)
        }
        rewards = FireflyRewardsPage(this, ::login, model::refresh, model::loadMoreRewards, model::selectRewardSource)
        binding.pager.adapter = PmRetainedViewPagerAdapter(listOf(leaderboard.view, mine.view, rewards.view))
        binding.pager.offscreenPageLimit = 2
        val labels = listOf(binding.tabLeaderboard, binding.tabMine, binding.tabRewards)
        tabs = PmAnimatedTextTabs(
            strip = binding.tabsStrip, items = labels, labels = labels,
            selectedColor = getColor(R.color.firefly_accent), normalColor = getColor(R.color.text_secondary),
            normalScale = 0.91f, indicatorWidth = dp(26), indicatorHeight = dp(3), indicatorBottom = dp(4),
            indicator = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFFFBBF24.toInt(), 0xFFD97706.toInt())).apply { cornerRadius = dp(2).toFloat() },
            updateWeight = true,
        )
        labels.forEachIndexed { index, text -> text.setOnClickListener { binding.pager.setCurrentItem(index, true) } }
        binding.pager.registerOnPageChangeCallback(pageCallback)
        val initial = (savedInstanceState?.getInt(EXTRA_TAB) ?: intent.getIntExtra(EXTRA_TAB, TAB_LEADERBOARD)).coerceIn(0, 2)
        binding.pager.setCurrentItem(initial, false)
        tabs.setProgress(initial.toFloat())

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.state.collect { state ->
                        leaderboard.render(state)
                        mine.render(state)
                        rewards.render(state)
                        binding.tabMine.text = "我的"
                        binding.tabLeaderboard.text = if (state.leaderboardEnabled) "贡献榜" else "萤火进度"
                        state.actionMessage?.let {
                            if (state.actionFailed) PmMessage.error(this@CredentialContributionLoginActivity, it)
                            else PmMessage.success(this@CredentialContributionLoginActivity, it)
                            model.consumeActionMessage()
                        }
                    }
                }
                launch {
                    authModel.savedCredentials.collect { list ->
                        binding.savedCountBadge.isVisible = list.isNotEmpty()
                        binding.savedCountBadge.text = if (list.size > 99) "99+" else list.size.toString()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        leaderboard.view.applyAppearanceFromPrefs()
        mine.view.applyAppearanceFromPrefs()
        rewards.view.applyAppearanceFromPrefs()
        model.refresh()
        if (authSheet == null) authModel.load(force = true)
    }

    private fun login() = LoginActivity.start(this)

    private fun openSavedCredentials() {
        if (!AccountSessionStore.read(this).loggedIn) { login(); return }
        SavedContributionCredentialsSheet(this, authModel) {
            if (!isFinishing && !isDestroyed) model.refresh()
        }.show()
    }

    private fun openAuth(source: String? = null, credentialId: String? = null) {
        if (!AccountSessionStore.read(this).loggedIn) { login(); return }
        if (authSheet != null) return
        authSheet = ContributionAuthBottomSheet(this, authModel, source, credentialId) { completed ->
            authSheet = null
            if (completed && !isFinishing && !isDestroyed) model.refresh()
        }.also { it.show() }
    }

    private fun showRules() {
        if (!AccountSessionStore.read(this).loggedIn) { login(); return }
        val capabilities = authModel.state.value.capabilities
        if (capabilities == null) {
            authModel.load()
            PmMessage.warning(this, "授权规则暂未加载，请稍后重试")
            return
        }
        PmMinimalDialog.show(this, title = "萤火计划规则", message = capabilities.rulesText?.takeIf { it.isNotBlank() } ?: capabilities.consentText,
            messageGravity = Gravity.START, confirmText = "知道了")
    }

    private fun confirmWithdraw(id: String) {
        val generation = AccountSessionStore.libraryGeneration
        val userId = AccountSessionStore.read(this).user.id
        PmMinimalDialog.show(this, title = "撤回投稿", message = "撤回后停止使用此账号并清除服务端凭据，已获得的权益保留。",
            cancelText = getString(R.string.cancel), confirmText = "确认撤回", confirmColor = getColor(R.color.pm_dialog_danger),
            onConfirm = {
                if (generation == AccountSessionStore.libraryGeneration && AccountSessionStore.read(this).user.id == userId) {
                    model.withdraw(id)
                } else PmMessage.warning(this, "当前账号已变更")
            })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(EXTRA_TAB, binding.pager.currentItem)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        authSheet?.dismiss()
        authSheet = null
        if (::tabs.isInitialized) {
            binding.pager.unregisterOnPageChangeCallback(pageCallback)
            tabs.dispose()
        }
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val TAB_LEADERBOARD = 0
        const val TAB_MINE = 1
        const val TAB_REWARDS = 2
        private const val EXTRA_TAB = "firefly_tab"
        fun start(context: Context, tab: Int = TAB_LEADERBOARD) {
            AppActivityTransitions.startDrawerPage(context, Intent(context, CredentialContributionLoginActivity::class.java).putExtra(EXTRA_TAB, tab), useMiniPlayerTransition = false)
        }
    }
}
