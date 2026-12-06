package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityThirdPartyAccountsBinding
import cn.partialy.pm.databinding.ItemThirdPartyAccountBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.cookie.CredentialContributeOutcome
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.MusicCredentialContributionRepository
import cn.partialy.pm.network.cookie.ThirdPartyAccountState
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
import cn.partialy.pm.network.cookie.ThirdPartyRefreshState
import cn.partialy.pm.network.cookie.WebMusicLoginSource
import cn.partialy.pm.network.cookie.WebMusicSessionStore
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.thirdparty.ThirdPartyAccountsEvent
import cn.partialy.pm.ui.thirdparty.ThirdPartyAccountsViewModel
import cn.partialy.pm.ui.thirdparty.VipContributionInvite
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import coil.load
import coil.request.Disposable
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class ThirdPartyAccountsActivity : BaseActivity() {
    private val model: ThirdPartyAccountsViewModel by viewModels()
    @Inject lateinit var webSessionStore: WebMusicSessionStore
    @Inject lateinit var contributionRepository: MusicCredentialContributionRepository
    private lateinit var binding: ActivityThirdPartyAccountsBinding
    private var firstResume = true
    private var recreated = false
    private var menu: PmAnchoredPopupHandle? = null
    private var accountMenu: BottomSheetDialog? = null
    private var confirmation: android.app.Dialog? = null
    private var vipDialog: android.app.Dialog? = null
    private var loadingHandle: PmLoadingDialog.Handle? = null
    private var contributing = false
    private var renderingRefreshSettings = false
    private var contributionStatusBySource = emptyMap<String, String>()
    private val avatarRequests = mutableMapOf<ImageView, Disposable>()
    private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val source = result.data?.getStringExtra(EXTRA_LOGGED_IN_SOURCE)
            if (source != null) model.onSourceLoggedIn(source, result.data?.getStringExtra(EXTRA_CHECKED_SESSION_KEY))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityThirdPartyAccountsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        recreated = savedInstanceState != null
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.statusBarSpacer.updateLayoutParams { height = bars.top }
            binding.bottomActions.updatePadding(bottom = dp(16) + bars.bottom)
        }
        binding.backButton.setOnClickListener { finish() }
        binding.moreButton.setOnClickListener { showMenu() }
        binding.importButton.setOnClickListener { ThirdPartyPlaylistImportActivity.start(this) }
        binding.autoRefreshSwitch.setOnCheckedChangeListener { _, enabled ->
            if (!renderingRefreshSettings) model.setAutoRefresh(enabled)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(model.states, model.clearing, model.refreshState) { accounts, clearing, refresh ->
                        Triple(accounts, clearing, refresh)
                    }.collect { (accounts, clearing, refresh) -> render(accounts, clearing, refresh) }
                }
                launch {
                    model.events.collect { event ->
                        when (event) {
                            ThirdPartyAccountsEvent.NETWORK_ERROR -> PmMessage.error(this@ThirdPartyAccountsActivity, R.string.third_party_accounts_network_error)
                            ThirdPartyAccountsEvent.CLEAR_FAILED -> PmMessage.error(this@ThirdPartyAccountsActivity, R.string.third_party_accounts_clear_failed)
                            ThirdPartyAccountsEvent.CLEARED -> PmMessage.success(this@ThirdPartyAccountsActivity, R.string.drawer_clear_third_party_login_done)
                            is ThirdPartyAccountsEvent.RefreshFailed -> PmMessage.error(
                                this@ThirdPartyAccountsActivity,
                                getString(
                                    R.string.third_party_accounts_refresh_failed,
                                    event.sources.map { it.uppercase(Locale.ROOT) }.distinct().joinToString("、"),
                                ),
                            )
                            ThirdPartyAccountsEvent.REFRESHED -> PmMessage.success(this@ThirdPartyAccountsActivity, R.string.third_party_accounts_refreshed)
                            ThirdPartyAccountsEvent.SETTINGS_FAILED -> {
                                render(model.states.value, model.clearing.value, model.refreshState.value)
                                PmMessage.error(this@ThirdPartyAccountsActivity, R.string.third_party_accounts_settings_failed)
                            }
                        }
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(model.vipInvite, model.clearing, model.refreshState) { invite, clearing, refresh ->
                    invite.takeUnless { clearing || refresh.refreshing }
                }.collect { invite ->
                    if (invite == null) {
                        vipDialog?.dismiss()
                        vipDialog = null
                    } else if (vipDialog?.isShowing != true) {
                        showVipInvite(invite)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderWebAccounts(model.clearing.value || model.refreshState.value.refreshing || contributing)
        model.validateOnResume(recreated = firstResume && recreated)
        refreshContributionStatusCache()
        firstResume = false
    }

    private fun refreshContributionStatusCache() {
        if (!AccountSessionStore.read(this).loggedIn) {
            contributionStatusBySource = emptyMap()
            return
        }
        lifecycleScope.launch {
            val map = runCatching {
                val page = contributionRepository.mine(0)
                val result = mutableMapOf<String, String>()
                for (s in page.submissions) {
                    if (s.decision == "pending") result.putIfAbsent(s.source.lowercase(), "投稿待审核")
                }
                for (a in page.list) {
                    if (a.withdrawnAt == null) {
                        val key = a.source.lowercase()
                        val label = if (a.enabled == 1) "已投稿（今日 ${a.todayCount} 次）" else "投稿已停用"
                        result[key] = label
                    }
                }
                result as Map<String, String>
            }.getOrNull() ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            contributionStatusBySource = map
            render(model.states.value, model.clearing.value, model.refreshState.value)
        }
    }

    private fun render(accounts: List<ThirdPartyAccountState>, clearing: Boolean, refresh: ThirdPartyRefreshState) {
        val busy = clearing || refresh.refreshing || contributing
        bindAccount(binding.kgAccount, accounts.firstOrNull { it.source == MusicCookieManager.SOURCE_KG }, SongType.KG, busy)
        bindAccount(binding.wyAccount, accounts.firstOrNull { it.source == MusicCookieManager.SOURCE_WY }, SongType.WY, busy)
        bindAccount(binding.qqAccount, accounts.firstOrNull { it.source == WebMusicLoginSource.QQ.sourceKey }, SongType.QQ, busy)
        renderWebAccounts(busy)
        binding.importButton.isEnabled = accounts.any { it.loggedIn && it.source in MusicCookieManager.sources } && !busy
        binding.moreButton.isEnabled = !busy
        renderingRefreshSettings = true
        binding.autoRefreshSwitch.isChecked = refresh.autoRefresh
        renderingRefreshSettings = false
        binding.autoRefreshSwitch.isEnabled = !busy
        val lastRefresh = if (refresh.lastAttemptAt > 0) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(refresh.lastAttemptAt))
        } else getString(R.string.third_party_accounts_refresh_none)
        binding.lastRefreshTextView.text = getString(R.string.third_party_accounts_last_refresh, lastRefresh)
        val result = when {
            refresh.refreshing -> R.string.third_party_accounts_refreshing
            refresh.lastSucceeded == true -> R.string.third_party_accounts_refresh_success
            refresh.lastSucceeded == false -> R.string.third_party_accounts_refresh_failure
            else -> R.string.third_party_accounts_refresh_none
        }
        binding.lastRefreshResultTextView.text = getString(R.string.third_party_accounts_last_refresh_result, getString(result))
        if (busy) {
            menu?.dismissImmediate()
            accountMenu?.dismiss()
        }
    }

    private fun renderWebAccounts(busy: Boolean) {
        renderExtraWebAccount(binding.miguAccount, binding.miguAccountDivider, WebMusicLoginSource.MIGU, SongType.MIGU, busy)
        renderExtraWebAccount(binding.fivesingAccount, binding.fivesingAccountDivider, WebMusicLoginSource.FIVESING, SongType.FIVESING, busy)
        renderExtraWebAccount(binding.qianqianAccount, binding.qianqianAccountDivider, WebMusicLoginSource.QIANQIAN, SongType.QIANQIAN, busy)
    }

    private fun renderExtraWebAccount(
        row: ItemThirdPartyAccountBinding,
        divider: View,
        source: WebMusicLoginSource,
        songType: SongType,
        busy: Boolean,
    ) {
        val has = webSessionStore.hasSession(source)
        row.root.isVisible = true
        divider.isVisible = true
        row.nameTextView.setText(source.platformNameRes)
        row.vipTag.isVisible = false
        row.avatarView.setImageResource(R.drawable.ic_pm_icon)
        row.statusTextView.isVisible = has
        row.statusTextView.setText(R.string.qq_web_login_saved_status)
        row.notLoggedInTextView.isVisible = !has
        row.moreButton.isVisible = has
        row.checkingProgress.isVisible = false
        if (has) SongSourceTagBinder.bind(row.sourceTag, songType) else SongSourceTagBinder.hide(row.sourceTag)
        row.root.isEnabled = !busy
        row.moreButton.isEnabled = !busy
        row.root.setOnClickListener {
            if (busy) return@setOnClickListener
            if (!has) WyWebPlaylistLoginActivity.startWebSource(this, source)
            else showExtraWebAccountMenu(source)
        }
        row.moreButton.setOnClickListener {
            if (!busy && has) showExtraWebAccountMenu(source)
        }
    }

    private fun showExtraWebAccountMenu(source: WebMusicLoginSource) {
        accountMenu?.dismiss()
        accountMenu = ActionMenuBottomSheet.show(this, listOf(
            ActionMenuItem(R.drawable.ic_share_24, getString(R.string.third_party_accounts_contribute)) {
                confirmContribution(source.sourceKey)
            },
            ActionMenuItem(R.drawable.ic_refresh_24, getString(R.string.qq_web_login_again)) {
                WyWebPlaylistLoginActivity.startWebSource(this, source)
            },
            ActionMenuItem(R.drawable.ic_delete_24, getString(R.string.third_party_accounts_clear), R.color.pm_dialog_danger) {
                confirmClearExtraWeb(source)
            },
        ), bindHeader = { root ->
            root.findViewById<TextView>(R.id.songInfoTitleView).setText(source.platformNameRes)
            root.findViewById<TextView>(R.id.songInfoArtistView).setText(R.string.qq_web_login_saved_status)
            root.findViewById<ShapeableImageView>(R.id.songInfoCoverView).setImageResource(R.drawable.ic_pm_icon)
        }, onDismiss = { accountMenu = null })
    }

    private fun confirmClearExtraWeb(source: WebMusicLoginSource) {
        val attempt = webSessionStore.begin(source)
        confirmation = PmMinimalDialog.show(this,
            title = getString(R.string.drawer_clear_third_party_login_confirm_title),
            message = getString(R.string.third_party_accounts_clear_confirm, getString(source.platformNameRes)),
            cancelText = getString(R.string.cancel), confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
            onConfirm = {
                if (webSessionStore.isCurrent(attempt)) {
                    webSessionStore.clear(source)
                    renderWebAccounts(false)
                    PmMessage.success(this, R.string.drawer_clear_third_party_login_done)
                }
            })
    }

    private fun bindAccount(row: ItemThirdPartyAccountBinding, account: ThirdPartyAccountState?, type: SongType, clearing: Boolean) {
        val loggedIn = account?.loggedIn == true
        val platform = platformName(type)
        val brand = brandIcon(type)
        val profile = account?.profile
        row.nameTextView.text = if (loggedIn) {
            profile?.nickname?.takeIf { it.isNotBlank() } ?: profile?.username?.takeIf { it.isNotBlank() } ?: platform
        } else platform
        val expired = account?.validity == ThirdPartyLoginValidity.EXPIRED
        row.vipTag.isVisible = account?.validity == ThirdPartyLoginValidity.VALID && profile?.isVip == true
        if (loggedIn) SongSourceTagBinder.bind(row.sourceTag, type)
        else SongSourceTagBinder.hide(row.sourceTag)
        row.statusTextView.isVisible = loggedIn
        row.notLoggedInTextView.isVisible = !loggedIn
        val baseStatus = getString(when (account?.validity) {
            ThirdPartyLoginValidity.VALID -> R.string.third_party_accounts_valid
            ThirdPartyLoginValidity.EXPIRED -> R.string.third_party_accounts_expired
            else -> R.string.third_party_accounts_unchecked
        })
        val sourceKey = account?.source?.lowercase() ?: when (type) {
            SongType.KG -> MusicCookieManager.SOURCE_KG
            SongType.WY -> MusicCookieManager.SOURCE_WY
            else -> WebMusicLoginSource.QQ.sourceKey
        }
        val contribSuffix = if (loggedIn) contributionStatusBySource[sourceKey]?.let { " · $it" } ?: "" else ""
        row.statusTextView.text = baseStatus + contribSuffix
        row.statusTextView.setTextColor(ContextCompat.getColor(this,
            if (loggedIn && expired) R.color.pm_dialog_danger else R.color.text_secondary))
        row.checkingProgress.isVisible = account?.checking == true
        row.moreButton.isVisible = loggedIn
        row.root.isEnabled = !clearing
        row.moreButton.isEnabled = !clearing
        loadAvatar(row.avatarView, if (loggedIn) profile?.avatarUrl else null, brand)
        row.root.setOnClickListener {
            if (clearing) return@setOnClickListener
            if (account?.loggedIn != true || expired) openLogin(type)
            else showAccountMenu(account, type)
        }
        row.moreButton.setOnClickListener { if (!clearing) account?.let { showAccountMenu(it, type) } }
    }

    private fun openLogin(type: SongType) {
        login.launch(when (type) {
            SongType.KG -> PlaylistImportActivity.kugouLoginIntent(this)
            SongType.WY -> WyWebPlaylistLoginActivity.loginIntent(this)
            SongType.QQ -> WyWebPlaylistLoginActivity.loginIntent(this, WebMusicLoginSource.QQ)
            else -> error("Unsupported login source: $type")
        })
        PlaylistLoginNavTransitions.applyOpenFromCaller(this)
    }

    private fun platformName(type: SongType): String = getString(when (type) {
        SongType.KG -> R.string.third_party_accounts_kg
        SongType.WY -> R.string.third_party_accounts_wy
        else -> R.string.third_party_accounts_qq
    })

    private fun brandIcon(type: SongType): Int = when (type) {
        SongType.KG -> R.drawable.third_party_kg
        SongType.WY -> R.drawable.third_party_wy
        else -> R.drawable.ic_qq_24
    }

    private fun showMenu() {
        val enabled = model.states.value.any { it.loggedIn }
        val items = listOf(
            PmAnchoredMenuItem(
                title = getString(R.string.third_party_accounts_batch_refresh),
                iconRes = R.drawable.ic_refresh_24,
                enabled = enabled,
            ) { model.refreshAll() },
            PmAnchoredMenuItem(
                title = getString(R.string.third_party_accounts_clear_kg_wy),
                iconRes = R.drawable.ic_delete_24,
                enabled = model.states.value.any { it.loggedIn && it.source in MusicCookieManager.sources },
                danger = true,
            ) { confirmClearAll() },
        )
        menu = PmAnchoredMenu.show(binding.moreButton, items)
    }

    private fun showAccountMenu(account: ThirdPartyAccountState, type: SongType) {
        accountMenu?.dismiss()
        var headerAvatar: ImageView? = null
        val name = account.profile?.nickname?.takeIf { it.isNotBlank() }
            ?: account.profile?.username?.takeIf { it.isNotBlank() }
            ?: platformName(type)
        val actions = buildList {
            add(ActionMenuItem(R.drawable.ic_share_24, getString(R.string.third_party_accounts_contribute)) {
                confirmContribution(account.source, account.sessionKey)
            })
            add(ActionMenuItem(R.drawable.ic_refresh_24, getString(R.string.third_party_accounts_refresh)) { model.refresh(account) })
            if (type == SongType.QQ) add(ActionMenuItem(R.drawable.ic_refresh_24, getString(R.string.qq_web_login_again)) { openLogin(type) })
            add(ActionMenuItem(R.drawable.ic_delete_24, getString(R.string.third_party_accounts_clear), R.color.pm_dialog_danger) {
                confirmClear(account, type)
            })
        }
        accountMenu = ActionMenuBottomSheet.show(this, actions, bindHeader = { root ->
            root.findViewById<TextView>(R.id.songInfoTitleView).text = name
            root.findViewById<TextView>(R.id.songInfoArtistView).text = platformName(type)
            val avatar = root.findViewById<ShapeableImageView>(R.id.songInfoCoverView)
            headerAvatar = avatar
            avatar.shapeAppearanceModel = avatar.shapeAppearanceModel.toBuilder().setAllCornerSizes(dp(28).toFloat()).build()
            loadAvatar(avatar, account.profile?.avatarUrl, brandIcon(type))
        }, onDismiss = {
            headerAvatar?.let { avatarRequests.remove(it)?.dispose() }
            accountMenu = null
        })
    }

    private fun showVipInvite(invite: VipContributionInvite) {
        if (!model.isInviteCurrent(invite)) {
            model.dismissInvite(invite)
            return
        }
        vipDialog = PmMinimalDialog.show(this,
            message = invite.text.ifBlank { getString(R.string.third_party_accounts_vip_invite) },
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.third_party_accounts_confirm_contribute),
            onCancel = { model.dismissInvite(invite) },
            onConfirm = {
                model.dismissInvite(invite)
                if (model.isInviteCurrent(invite)) confirmContribution(invite.source, invite.sessionKey)
            },
        ).apply { setOnCancelListener { model.dismissInvite(invite) } }
    }

    private fun confirmContribution(source: String, sessionKey: String? = null) {
        confirmation?.dismiss()
        confirmation = PmMinimalDialog.show(this,
            title = getString(R.string.third_party_accounts_contribute_dialog_title),
            message = getString(R.string.third_party_accounts_contribute_dialog_message),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.third_party_accounts_confirm_contribute),
            onConfirm = { contributeAccount(source, sessionKey) },
        )
    }

    private fun contributeAccount(source: String, sessionKey: String? = null) {
        if (contributing || model.clearing.value || model.refreshState.value.refreshing) return
        if (!AccountSessionStore.read(this).loggedIn) {
            PmMessage.warning(this, R.string.third_party_accounts_contribute_login_required)
            LoginActivity.start(this)
            return
        }
        contributing = true
        loadingHandle?.dismiss()
        loadingHandle = PmLoadingDialog.show(this, getString(R.string.third_party_accounts_contributing))
        lifecycleScope.launch {
            try {
                val outcome = contributionRepository.contribute(source, sessionKey)
                if (isFinishing || isDestroyed) return@launch
                when (outcome) {
                    is CredentialContributeOutcome.Success -> {
                        PmMessage.success(this@ThirdPartyAccountsActivity, outcome.message)
                        refreshContributionStatusCache()
                    }
                    is CredentialContributeOutcome.Duplicate -> {
                        confirmation?.dismiss()
                        confirmation = PmMinimalDialog.show(
                            this@ThirdPartyAccountsActivity,
                            message = outcome.message,
                            cancelText = getString(R.string.cancel),
                            confirmText = getString(R.string.third_party_accounts_go_feedback),
                            onConfirm = { FeedbackActivity.start(this@ThirdPartyAccountsActivity) },
                        )
                    }
                    CredentialContributeOutcome.LoginRequired -> {
                        PmMessage.warning(this@ThirdPartyAccountsActivity, R.string.third_party_accounts_contribute_login_required)
                        LoginActivity.start(this@ThirdPartyAccountsActivity)
                    }
                    is CredentialContributeOutcome.Failure -> PmMessage.error(this@ThirdPartyAccountsActivity, outcome.message)
                }
            } finally {
                contributing = false
                loadingHandle?.dismiss()
                loadingHandle = null
            }
        }
    }

    private fun confirmClear(account: ThirdPartyAccountState, type: SongType) {
        if (confirmation?.isShowing == true || model.clearing.value || model.refreshState.value.refreshing) return
        val platform = platformName(type)
        confirmation = PmMinimalDialog.show(this,
            title = getString(R.string.drawer_clear_third_party_login_confirm_title),
            message = getString(R.string.third_party_accounts_clear_confirm, platform),
            cancelText = getString(R.string.cancel), confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
            onConfirm = { model.clear(account) },
        )
    }

    private fun confirmClearAll() {
        if (confirmation?.isShowing == true || model.clearing.value || model.refreshState.value.refreshing) return
        val expected = model.states.value.filter { it.source in MusicCookieManager.sources }
        if (expected.none { it.loggedIn }) return
        confirmation = PmMinimalDialog.show(this,
            title = getString(R.string.drawer_clear_third_party_login_confirm_title),
            message = getString(R.string.third_party_accounts_clear_kg_wy_confirm),
            cancelText = getString(R.string.cancel), confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
            onConfirm = { model.clearAll(expected) },
        )
    }

    private fun loadAvatar(view: ImageView, url: String?, brand: Int) {
        avatarRequests.remove(view)?.dispose()
        // 两张 nodpi 品牌 PNG 均有 6px 透明边，先移出显示边界再由头像控件裁成圆形。
        val icon = requireNotNull(ContextCompat.getDrawable(this, brand))
        val brandAvatar = if (brand == R.drawable.ic_qq_24) icon else InsetDrawable(icon, -6)
        avatarRequests[view] = view.load(url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: brandAvatar) {
            placeholder(brandAvatar)
            error(brandAvatar)
            fallback(brandAvatar)
        }
    }

    override fun onDestroy() {
        menu?.dismissImmediate()
        menu = null
        accountMenu?.dismiss()
        confirmation?.dismiss()
        vipDialog?.dismiss()
        loadingHandle?.dismiss()
        avatarRequests.values.forEach { it.dispose() }
        avatarRequests.clear()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).toInt()

    companion object {
        internal const val EXTRA_LOGGED_IN_SOURCE = "third_party_logged_in_source"
        internal const val EXTRA_CHECKED_SESSION_KEY = "third_party_checked_session_key"

        fun start(context: Context) {
            context.startActivity(Intent(context, ThirdPartyAccountsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
