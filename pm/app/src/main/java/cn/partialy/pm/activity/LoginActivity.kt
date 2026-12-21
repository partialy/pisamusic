package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.CountDownTimer
import android.text.InputType
import android.text.method.ScrollingMovementMethod
import android.view.View
import android.widget.ImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLoginBinding
import cn.partialy.pm.directmessage.DirectMessageCheckSource
import cn.partialy.pm.directmessage.DirectMessageCoordinator
import cn.partialy.pm.model.AccountAuthResult
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.account.formatLoginPageNotice
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.widget.LoadingTextButtonRenderer
import cn.partialy.pm.listening.ListeningManager
import cn.partialy.pm.sync.SyncManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

@AndroidEntryPoint
open class LoginActivity : BaseActivity() {
    protected open val openAsDrawer = false
    private lateinit var binding: ActivityLoginBinding
    private var loginMode: LoginMode = LoginMode.PASSWORD
    private var codeCountDownTimer: CountDownTimer? = null
    private var codeCountingDown = false
    private lateinit var submitLoading: LoadingTextButtonRenderer
    private lateinit var sendCodeLoading: LoadingTextButtonRenderer

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var syncManager: SyncManager

    @Inject
    lateinit var listeningManager: ListeningManager

    @Inject
    lateinit var directMessageCoordinator: DirectMessageCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityLoginBinding.inflate(layoutInflater)
        if (openAsDrawer) setDrawerContentView(binding.root, savedInstanceState) else setContentView(binding.root)
        super.onCreate(savedInstanceState)

        setupSystemBars()
        submitLoading = LoadingTextButtonRenderer(binding.accountLoginSubmitButton, binding.accountLoginSubmitLoading)
        sendCodeLoading = LoadingTextButtonRenderer(binding.accountLoginSendCodeButton, binding.accountLoginSendCodeLoading)
        bindActions()
        applyMode(LoginMode.PASSWORD)
        loadLoginNotice()
    }

    private fun loadLoginNotice() {
        binding.accountLoginNoticeText.apply {
            keyListener = null
            showSoftInputOnFocus = false
            movementMethod = ScrollingMovementMethod.getInstance()
        }
        lifecycleScope.launch {
            val notice = try {
                withTimeoutOrNull(5_000) {
                    val config = configManager.getDynamicConfigInfo("login_page_notice")
                    if (config.type == "object_array") formatLoginPageNotice(config.content) else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (notice != null && (notice.title != null || notice.body.isNotBlank()) && !isFinishing) {
                binding.accountLoginNoticeLayout.hint = notice.title ?: getString(R.string.account_login_notice_label)
                binding.accountLoginNoticeText.setText(notice.body)
                binding.accountLoginNoticeLayout.visibility = View.VISIBLE
            }
        }
    }

    override fun onDestroy() {
        codeCountDownTimer?.cancel()
        super.onDestroy()
    }

    private fun setupSystemBars() {
        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }
        binding.accountLoginScroll.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onInsetsApplied = { insets, _ ->
                val top = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
                ).top
                binding.accountLoginScroll.updatePadding(left = 0, top = top, right = 0)
            },
        )
    }

    private fun bindActions() {
        binding.accountLoginBackButton.setOnClickListener { finish() }
        binding.accountLoginRegisterButton.setOnClickListener {
            AccountAssistActivity.start(this, AccountAssistActivity.MODE_REGISTER)
        }
        binding.accountLoginResetButton.setOnClickListener {
            AccountAssistActivity.start(this, AccountAssistActivity.MODE_RESET)
        }
        binding.accountLoginPasswordModeButton.setOnClickListener {
            applyMode(LoginMode.PASSWORD)
        }
        binding.accountLoginEmailModeButton.setOnClickListener {
            applyMode(LoginMode.EMAIL_CODE)
        }
        binding.accountLoginPhoneModeButton.setOnClickListener {
            applyMode(LoginMode.PHONE)
        }
        binding.accountLoginSendCodeButton.setOnClickListener {
            when (loginMode) {
                LoginMode.EMAIL_CODE -> sendEmailCode()
                LoginMode.PHONE -> sendPhoneCode()
                LoginMode.PASSWORD -> Unit
            }
        }
        binding.accountLoginSubmitButton.setOnClickListener { submitLogin() }
    }

    private fun applyMode(next: LoginMode) {
        loginMode = next
        binding.accountLoginTitleText.setText(
            when (next) {
                LoginMode.PASSWORD -> R.string.account_login_password_title
                LoginMode.EMAIL_CODE -> R.string.account_login_email_title
                LoginMode.PHONE -> R.string.account_login_phone_title
            },
        )
        binding.accountLoginIdentifierLayout.hint = getString(
            when (next) {
                LoginMode.PASSWORD -> R.string.account_login_identifier_hint
                LoginMode.EMAIL_CODE -> R.string.account_login_email_hint
                LoginMode.PHONE -> R.string.account_login_phone_hint
            },
        )
        binding.accountLoginIdentifierEditText.apply {
            inputType = when (next) {
                LoginMode.PASSWORD -> InputType.TYPE_CLASS_TEXT
                LoginMode.EMAIL_CODE -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                LoginMode.PHONE -> InputType.TYPE_CLASS_PHONE
            }
            setSelection(text?.length ?: 0)
        }
        binding.accountLoginPasswordLayout.visibility =
            if (next == LoginMode.PASSWORD) View.VISIBLE else View.GONE
        binding.accountLoginCodeRow.visibility =
            if (next == LoginMode.PASSWORD) View.GONE else View.VISIBLE
        styleModeButton(binding.accountLoginPhoneModeButton, next == LoginMode.PHONE)
        styleModeButton(binding.accountLoginEmailModeButton, next == LoginMode.EMAIL_CODE)
        styleModeButton(binding.accountLoginPasswordModeButton, next == LoginMode.PASSWORD)
    }

    private fun styleModeButton(button: ImageButton, selected: Boolean) {
        button.setBackgroundResource(
            if (selected) R.drawable.bg_account_login_method_button_selected
            else R.drawable.bg_account_login_method_button,
        )
        button.imageTintList = ContextCompat.getColorStateList(
            this,
            if (selected) R.color.account_login_brand else R.color.account_login_text_secondary,
        )
    }

    private fun submitLogin() {
        if (submitInProgress || completionScheduled) return
        when (loginMode) {
            LoginMode.PASSWORD -> submitPasswordLogin()
            LoginMode.EMAIL_CODE -> submitEmailCodeLogin()
            LoginMode.PHONE -> submitPhoneCodeLogin()
        }
    }

    private fun submitPasswordLogin() {
        val identifier = binding.accountLoginIdentifierEditText.text?.toString()?.trim().orEmpty()
        val password = binding.accountLoginPasswordEditText.text?.toString().orEmpty()
        if (identifier.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_identifier_required)
            return
        }
        if (password.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_password_required)
            return
        }
        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    configManager.loginAccountByPassword(identifier, password)
                }
            }.onSuccess(::notifyLoggedIn)
                .onFailure { error ->
                    setLoading(false)
                    PmMessage.error(this@LoginActivity, error.message ?: getString(R.string.account_login_failed))
                }
        }
    }

    private fun submitEmailCodeLogin() {
        val email = binding.accountLoginIdentifierEditText.text?.toString()?.trim().orEmpty()
        val code = binding.accountLoginCodeEditText.text?.toString()?.trim().orEmpty()
        if (email.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_email_required)
            return
        }
        if (code.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_code_required)
            return
        }
        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    configManager.loginAccountByCode(email, code)
                }
            }.onSuccess(::notifyLoggedIn)
                .onFailure { error ->
                    setLoading(false)
                    PmMessage.error(this@LoginActivity, error.message ?: getString(R.string.account_login_failed))
                }
        }
    }

    private fun submitPhoneCodeLogin() {
        val phone = binding.accountLoginIdentifierEditText.text?.toString()?.trim().orEmpty()
        val code = binding.accountLoginCodeEditText.text?.toString()?.trim().orEmpty()
        if (phone.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_phone_required)
            return
        }
        if (code.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_code_required)
            return
        }
        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { configManager.loginAccountByCode(null, code, phone) }
            }.onSuccess(::notifyLoggedIn)
                .onFailure { error ->
                    setLoading(false)
                    PmMessage.error(this@LoginActivity, error.message ?: getString(R.string.account_login_failed))
                }
        }
    }

    private fun sendEmailCode() {
        val email = binding.accountLoginIdentifierEditText.text?.toString()?.trim().orEmpty()
        if (email.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_email_required)
            return
        }
        sendCodeLoading.setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    configManager.sendAccountEmailCode(email, "login")
                }
            }.onSuccess {
                PmMessage.success(this@LoginActivity, R.string.account_login_code_sent)
                sendCodeLoading.setLoading(false)
                startCodeCountDown(it.nextSendAt)
            }.onFailure { error ->
                sendCodeLoading.setLoading(false)
                (error as? ConfigManager.ApiException)?.retryAfterSeconds?.takeIf { it > 0 }?.let { startCodeCountDown(System.currentTimeMillis() + it * 1000L) }
                PmMessage.error(this@LoginActivity, error.message ?: getString(R.string.get_verification_code_failed))
            }
        }
    }

    private fun sendPhoneCode() {
        val phone = binding.accountLoginIdentifierEditText.text?.toString()?.trim().orEmpty()
        if (phone.isBlank()) {
            PmMessage.warning(this@LoginActivity, R.string.account_login_phone_required)
            return
        }
        sendCodeLoading.setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { configManager.sendAccountPhoneCode(phone, "login") }
            }.onSuccess {
                sendCodeLoading.setLoading(false)
                PmMessage.success(this@LoginActivity, R.string.account_login_code_sent)
                startCodeCountDown(it.nextSendAt)
            }.onFailure { error ->
                sendCodeLoading.setLoading(false)
                (error as? ConfigManager.ApiException)?.retryAfterSeconds?.takeIf { it > 0 }?.let { startCodeCountDown(System.currentTimeMillis() + it * 1000L) }
                PmMessage.error(this@LoginActivity, error.message ?: getString(R.string.get_verification_code_failed))
            }
        }
    }

    private fun startCodeCountDown(nextSendAt: Long) {
        codeCountDownTimer?.cancel()
        codeCountingDown = true
        binding.accountLoginSendCodeButton.isEnabled = false
        codeCountDownTimer = object : CountDownTimer((nextSendAt - System.currentTimeMillis()).coerceAtLeast(1000L), 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val seconds = (millisUntilFinished / 1000L).coerceAtLeast(1L)
                binding.accountLoginSendCodeButton.text =
                    getString(R.string.account_login_send_code_countdown, seconds)
            }

            override fun onFinish() {
                codeCountingDown = false
                binding.accountLoginSendCodeButton.isEnabled = true
                binding.accountLoginSendCodeButton.setText(R.string.get_verification_code)
            }
        }.also { it.start() }
    }

    @javax.inject.Inject lateinit var playlistCollectionManager: cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager

    private var completionScheduled = false

    private fun notifyLoggedIn(result: AccountAuthResult) {
        if (completionScheduled) return
        completionScheduled = true
        val previousUserId = AccountSessionStore.read(this).user.id
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                if (previousUserId.isNotBlank() && previousUserId != result.user.id) {
                    syncManager.clearLocalSyncState()
                }
                AccountSessionStore.save(this@LoginActivity, result)
                syncManager.startAccountSync()
                listeningManager.onAccountAvailable()
            }
            if (cn.partialy.pm.ui.dialog.UnassociatedLibraryImportPrompt.show(this@LoginActivity)) {
                withContext(Dispatchers.IO) {
                    loveManager.reload()
                    playlistCollectionManager.reload()
                    syncManager.syncNow()
                }
            }
            cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenNavigate(this@LoginActivity, R.string.account_login_success) {
                directMessageCoordinator.checkAndShow(this@LoginActivity, DirectMessageCheckSource.LOGIN)
                if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) finish()
            }
        }
    }

    private var submitInProgress = false

    private fun setLoading(loading: Boolean) {
        submitInProgress = loading
        submitLoading.setLoading(loading)
        binding.accountLoginSendCodeButton.isEnabled = !loading && !codeCountingDown
        binding.accountLoginPhoneModeButton.isEnabled = !loading
        binding.accountLoginEmailModeButton.isEnabled = !loading
        binding.accountLoginPasswordModeButton.isEnabled = !loading
        binding.accountLoginRegisterButton.isEnabled = !loading
        binding.accountLoginResetButton.isEnabled = !loading
        binding.accountLoginSubmitButton.alpha = if (loading) 0.72f else 1f
    }


    private enum class LoginMode {
        PASSWORD,
        EMAIL_CODE,
        PHONE,
    }

    companion object {

        fun start(context: Context, preferDrawer: Boolean = false) {
            AppActivityTransitions.startConfiguredPage(context, createIntent(context, preferDrawer))
        }

        internal fun createIntent(context: Context, preferDrawer: Boolean): Intent {
            val page = if (preferDrawer && AppActivityTransitions.canOpenDrawer(context)) {
                SidebarLoginActivity::class.java
            } else {
                LoginActivity::class.java
            }
            return Intent(context, page)
        }
    }
}
