package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import cn.partialy.pm.network.cookie.KlPersonalAccountRepository
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.ThirdPartyAccountState
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
import cn.partialy.pm.network.cookie.ThirdPartyRefreshState
import cn.partialy.pm.network.cookie.WebMusicLoginSource
import cn.partialy.pm.network.cookie.WebMusicSessionStore
import cn.partialy.pm.network.login.UnifiedLoginEngine
import cn.partialy.pm.ui.credentialcontribution.FireflySourceSegments
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.thirdparty.ThirdPartyAccountsEvent
import cn.partialy.pm.ui.thirdparty.ThirdPartyAccountsViewModel
import cn.partialy.pm.ui.thirdparty.ThirdPartyLoginBottomSheet
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import coil.load
import coil.request.Disposable
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import dagger.hilt.android.AndroidEntryPoint
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    @Inject lateinit var unifiedLoginEngine: UnifiedLoginEngine
    private lateinit var binding: ActivityThirdPartyAccountsBinding
    private var firstResume = true
    private var recreated = false
    private var menu: PmAnchoredPopupHandle? = null
    private var accountMenu: BottomSheetDialog? = null
    private var confirmation: android.app.Dialog? = null
    private var renderingRefreshSettings = false
    private val avatarRequests = mutableMapOf<ImageView, Disposable>()
    private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val source = result.data?.getStringExtra(EXTRA_LOGGED_IN_SOURCE)
            if (source != null) model.onSourceLoggedIn(source, result.data?.getStringExtra(EXTRA_CHECKED_SESSION_KEY))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityThirdPartyAccountsBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        super.onCreate(savedInstanceState)
        recreated = savedInstanceState != null
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.bottomActions)),
            onSystemBarsChanged = { bars ->
                binding.statusBarSpacer.updateLayoutParams { height = bars.top }
                binding.bottomActions.updatePadding(bottom = dp(16) + bars.bottom)
            },
        )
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
    }

    override fun onResume() {
        super.onResume()
        renderWebAccounts(model.clearing.value || model.refreshState.value.refreshing)
        model.validateOnResume(recreated = firstResume && recreated)
        if (firstResume && !recreated) {
            val requested = intent.getStringExtra(EXTRA_LOGIN_SOURCE)
            intent.removeExtra(EXTRA_LOGIN_SOURCE)
            requested?.let { value -> SongType.entries.firstOrNull { it.name == value } }
                ?.takeIf { it in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ) }
                ?.let(::openLogin)
        }
        firstResume = false
    }

    private fun render(accounts: List<ThirdPartyAccountState>, clearing: Boolean, refresh: ThirdPartyRefreshState) {
        val busy = clearing || refresh.refreshing
        bindAccount(binding.kgAccount, accounts.firstOrNull { it.source == MusicCookieManager.SOURCE_KG }, SongType.KG, busy)
        bindAccount(binding.wyAccount, accounts.firstOrNull { it.source == MusicCookieManager.SOURCE_WY }, SongType.WY, busy)
        bindAccount(binding.klAccount, accounts.firstOrNull { it.source == KlPersonalAccountRepository.SOURCE_KL }, SongType.KGL, busy)
        bindAccount(binding.qqAccount, accounts.firstOrNull { it.source == WebMusicLoginSource.QQ.sourceKey }, SongType.QQ, busy)
        renderWebAccounts(busy)
        binding.importButton.isEnabled = accounts.any {
            it.loggedIn && (it.source in MusicCookieManager.sources || it.source == WebMusicLoginSource.QQ.sourceKey)
        } && !busy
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
        bindPlatformTag(row, songType, loggedIn = has)
        if (has) row.avatarView.setImageResource(R.drawable.ic_pm_icon)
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
            ActionMenuItem(R.drawable.ic_restart_24, getString(R.string.qq_web_login_again)) {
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
        row.statusTextView.text = if (account?.validity == ThirdPartyLoginValidity.VALID && profile?.isVip == null) "会员状态待确认" else baseStatus
        row.statusTextView.setTextColor(ContextCompat.getColor(this,
            if (loggedIn && expired) R.color.pm_dialog_danger else R.color.text_secondary))
        row.checkingProgress.isVisible = account?.checking == true
        row.moreButton.isVisible = loggedIn
        row.root.isEnabled = !clearing
        row.moreButton.isEnabled = !clearing
        bindPlatformTag(row, type, loggedIn)
        if (loggedIn) loadAvatar(row.avatarView, profile?.avatarUrl)
        row.root.setOnClickListener {
            if (clearing) return@setOnClickListener
            if (account?.loggedIn != true || expired) openLogin(type)
            else showAccountMenu(account, type)
        }
        row.moreButton.setOnClickListener { if (!clearing) account?.let { showAccountMenu(it, type) } }
    }

    private fun bindPlatformTag(row: ItemThirdPartyAccountBinding, type: SongType, loggedIn: Boolean) {
        row.avatarView.isVisible = loggedIn
        row.platformTag.isVisible = !loggedIn
        if (loggedIn) return

        avatarRequests.remove(row.avatarView)?.dispose()
        row.avatarView.setImageDrawable(null)
        FireflySourceSegments.bindTag(row.platformTag, type)
    }

    private fun openLogin(type: SongType) {
        val sourceKey = when (type) {
            SongType.KG -> MusicCookieManager.SOURCE_KG
            SongType.KGL -> KlPersonalAccountRepository.SOURCE_KL
            SongType.WY -> MusicCookieManager.SOURCE_WY
            SongType.QQ -> WebMusicLoginSource.QQ.sourceKey
            else -> error("Unsupported login source: $type")
        }
        val webFallback: (() -> Unit)? = when (type) {
            SongType.WY -> {
                {
                    val intent = WyWebPlaylistLoginActivity.loginIntent(this)
                    if (AppActivityTransitions.canOpenDrawer(this)) {
                        AppActivityTransitions.launchDrawerPage(this, login, intent)
                    } else {
                        login.launch(intent)
                        PlaylistLoginNavTransitions.applyOpenFromCaller(this)
                    }
                }
            }
            SongType.QQ -> {
                {
                    val intent = WyWebPlaylistLoginActivity.loginIntent(this, WebMusicLoginSource.QQ)
                    if (AppActivityTransitions.canOpenDrawer(this)) {
                        AppActivityTransitions.launchDrawerPage(this, login, intent)
                    } else {
                        login.launch(intent)
                        PlaylistLoginNavTransitions.applyOpenFromCaller(this)
                    }
                }
            }
            else -> null
        }
        val importKlAuto: (() -> Unit)? = if (type == SongType.KGL) {
            { showImportKlFromAutoDialog() }
        } else null

        ThirdPartyLoginBottomSheet(
            activity = this,
            engine = unifiedLoginEngine,
            source = sourceKey,
            title = "登录 ${platformName(type)}",
            onAuthorized = { sessionId ->
                model.saveUnifiedLogin(sessionId) { ok, err ->
                    if (ok) PmMessage.success(this, "登录成功")
                    else PmMessage.error(this, err ?: "保存登录凭据失败")
                }
            },
            onWebFallback = webFallback,
            onImportKlAuto = importKlAuto,
        ).show()
    }

    private fun showImportKlFromAutoDialog() {
        lifecycleScope.launch {
            val choices = runCatching { model.listKlAutoChoices() }.getOrDefault(emptyList())
            if (choices.isEmpty()) {
                PmMessage.info(this@ThirdPartyAccountsActivity, "KLAUTO 中暂无可导入的有效账号")
                return@launch
            }
            val selected = showSettingsOptionPicker(
                this@ThirdPartyAccountsActivity,
                "从 KLAUTO 导入（将整槽覆盖 KL 三方账号）",
                choices.map {
                    SettingsOption(
                        it.userid,
                        it.nickname.ifBlank { it.userid },
                        "UID ${it.userid}",
                    )
                },
                0,
            ) ?: return@launch
            val choice = choices.firstOrNull { it.userid == selected.id } ?: return@launch
            val currentKl = model.states.value.firstOrNull { it.source == KlPersonalAccountRepository.SOURCE_KL }
            val performImport = {
                model.importKlFromAuto(choice) { ok ->
                    if (ok) PmMessage.success(this@ThirdPartyAccountsActivity, "导入成功")
                    else PmMessage.error(this@ThirdPartyAccountsActivity, "导入失败，请检查账号状态")
                }
            }
            if (currentKl?.loggedIn == true) {
                confirmation = PmMinimalDialog.show(
                    this@ThirdPartyAccountsActivity,
                    title = "覆盖 KL 三方账号",
                    message = "导入将覆盖当前 KL 三方账号（UID ${currentKl.profile?.userId ?: "-"}），不影响 KLAUTO。",
                    cancelText = getString(R.string.cancel),
                    confirmText = "确认导入",
                    onConfirm = { performImport() },
                )
            } else {
                performImport()
            }
        }
    }

    private fun platformName(type: SongType): String = when (type) {
        SongType.KG -> getString(R.string.third_party_accounts_kg)
        SongType.KGL -> "酷狗概念版"
        SongType.WY -> getString(R.string.third_party_accounts_wy)
        else -> getString(R.string.third_party_accounts_qq)
    }

    private fun showMenu() {
        val enabled = model.states.value.any { it.loggedIn }
        val items = listOf(
            PmAnchoredMenuItem(
                title = getString(R.string.third_party_accounts_batch_refresh),
                iconRes = R.drawable.ic_restart_24,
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
            add(ActionMenuItem(R.drawable.ic_restart_24, getString(R.string.third_party_accounts_refresh)) { model.refresh(account) })
            add(ActionMenuItem(R.drawable.ic_restart_24, "重新登录") { openLogin(type) })
            if (type == SongType.KGL) {
                add(ActionMenuItem(R.drawable.ic_restart_24, "从 KLAUTO 导入") { showImportKlFromAutoDialog() })
            }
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
            loadAvatar(avatar, account.profile?.avatarUrl)
        }, onDismiss = {
            headerAvatar?.let { avatarRequests.remove(it)?.dispose() }
            accountMenu = null
        })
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

    private fun loadAvatar(view: ImageView, url: String?) {
        avatarRequests.remove(view)?.dispose()
        avatarRequests[view] = view.load(url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }) {
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            fallback(R.drawable.ic_pm_icon)
        }
    }

    override fun onDestroy() {
        menu?.dismissImmediate()
        menu = null
        accountMenu?.dismiss()
        confirmation?.dismiss()
        avatarRequests.values.forEach { it.dispose() }
        avatarRequests.clear()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).toInt()

    companion object {
        internal const val EXTRA_LOGGED_IN_SOURCE = "third_party_logged_in_source"
        internal const val EXTRA_CHECKED_SESSION_KEY = "third_party_checked_session_key"

        private const val EXTRA_LOGIN_SOURCE = "third_party_login_source"

        fun start(context: Context, loginSource: SongType? = null) {
            val intent = Intent(context, ThirdPartyAccountsActivity::class.java).apply {
                loginSource?.let { putExtra(EXTRA_LOGIN_SOURCE, it.name) }
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
