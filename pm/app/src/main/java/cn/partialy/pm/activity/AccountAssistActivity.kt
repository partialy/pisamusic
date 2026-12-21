package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.CountDownTimer
import android.text.InputType
import android.view.View
import android.widget.ImageButton
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.model.AccountUsernamePolicy
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityAccountAssistBinding
import cn.partialy.pm.directmessage.DirectMessageCheckSource
import cn.partialy.pm.directmessage.DirectMessageCoordinator
import cn.partialy.pm.model.AccountAuthResult
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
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
import javax.inject.Inject

@AndroidEntryPoint
class AccountAssistActivity : BaseActivity() {
    private lateinit var binding: ActivityAccountAssistBinding
    private var codeCountDownTimer: CountDownTimer? = null
    private var codeCountingDown = false
    private var contactMode = ContactMode.EMAIL
    private lateinit var submitLoading: LoadingTextButtonRenderer
    private lateinit var sendCodeLoading: LoadingTextButtonRenderer
    private val isResetMode: Boolean
        get() = intent.getStringExtra(EXTRA_MODE) == MODE_RESET

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var syncManager: SyncManager

    @Inject
    lateinit var listeningManager: ListeningManager

    @Inject
    lateinit var directMessageCoordinator: DirectMessageCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityAccountAssistBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        super.onCreate(savedInstanceState)

        setupSystemBars()
        submitLoading = LoadingTextButtonRenderer(binding.accountAssistSubmitButton, binding.accountAssistSubmitLoading)
        sendCodeLoading = LoadingTextButtonRenderer(binding.accountAssistSendCodeButton, binding.accountAssistSendCodeLoading)
        bindActions()
        applyMode()
        submitLoading.syncText()
        applyContactMode(ContactMode.EMAIL)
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
        binding.accountAssistRoot.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onInsetsApplied = { insets, _ ->
                val top = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
                ).top
                binding.accountAssistRoot.updatePadding(left = 0, top = top, right = 0)
            },
        )
    }

    private fun bindActions() {
        binding.accountAssistBackButton.setOnClickListener { finish() }
        binding.accountAssistEmailModeButton.setOnClickListener { applyContactMode(ContactMode.EMAIL) }
        binding.accountAssistPhoneModeButton.setOnClickListener { applyContactMode(ContactMode.PHONE) }
        binding.accountAssistSendCodeButton.setOnClickListener { sendCode() }
        binding.accountAssistSubmitButton.setOnClickListener {
            if (isResetMode) resetPassword() else registerAccount()
        }
    }

    private fun applyMode() {
        if (isResetMode) {
            binding.accountAssistTitleText.setText(R.string.account_assist_reset_title)
            binding.accountAssistSubtitleText.setText(R.string.account_assist_reset_subtitle)
            binding.accountAssistModeIcon.setImageResource(R.drawable.ic_account_assist_reset_24)
            binding.accountAssistUsernameLayout.visibility = View.GONE
            binding.accountAssistPasswordLayout.hint = getString(R.string.account_assist_new_password_hint)
            binding.accountAssistSubmitButton.setText(R.string.account_assist_reset_submit)
        } else {
            binding.accountAssistTitleText.setText(R.string.account_assist_register_title)
            binding.accountAssistSubtitleText.setText(R.string.account_assist_register_subtitle)
            binding.accountAssistModeIcon.setImageResource(R.drawable.ic_account_assist_register_24)
            binding.accountAssistUsernameLayout.visibility = View.VISIBLE
            binding.accountAssistPasswordLayout.hint = getString(R.string.account_login_password_hint)
            binding.accountAssistSubmitButton.setText(R.string.account_assist_register_submit)
        }
    }

    private fun applyContactMode(mode: ContactMode) {
        contactMode = mode
        val email = mode == ContactMode.EMAIL
        binding.accountAssistEmailLayout.hint = getString(if (email) R.string.account_login_email_hint else R.string.account_login_phone_hint)
        binding.accountAssistEmailEditText.inputType = if (email) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        } else InputType.TYPE_CLASS_PHONE
        binding.accountAssistCodeLayout.hint = getString(if (email) R.string.account_assist_email_code_hint else R.string.account_login_code_hint)
        styleContactModeButton(binding.accountAssistEmailModeButton, email)
        styleContactModeButton(binding.accountAssistPhoneModeButton, !email)
        if (isResetMode) {
            binding.accountAssistSubtitleText.setText(
                if (email) R.string.account_assist_reset_subtitle else R.string.account_assist_reset_phone_subtitle,
            )
        }
    }

    private fun styleContactModeButton(button: ImageButton, selected: Boolean) {
        button.setBackgroundResource(
            if (selected) R.drawable.bg_account_login_method_button_selected
            else R.drawable.bg_account_login_method_button,
        )
        button.imageTintList = getColorStateList(
            if (selected) R.color.account_login_brand else R.color.account_login_text_secondary,
        )
    }

    private fun sendCode() {
        val contact = contactText()
        if (contact.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, if (contactMode == ContactMode.EMAIL) R.string.account_login_email_required else R.string.account_login_phone_required)
            return
        }
        sendCodeLoading.setLoading(true)
        lifecycleScope.launch {
            runCatching {
                val purpose = if (isResetMode) "reset_password" else "register"
                withContext(Dispatchers.IO) {
                    if (contactMode == ContactMode.EMAIL) configManager.sendAccountEmailCode(contact, purpose)
                    else configManager.sendAccountPhoneCode(contact, purpose)
                }
            }.onSuccess {
                sendCodeLoading.setLoading(false)
                PmMessage.success(this@AccountAssistActivity, R.string.account_login_code_sent)
                startCodeCountDown(it.nextSendAt)
            }.onFailure { error ->
                sendCodeLoading.setLoading(false)
                (error as? ConfigManager.ApiException)?.retryAfterSeconds?.takeIf { it > 0 }?.let { startCodeCountDown(System.currentTimeMillis() + it * 1000L) }
                PmMessage.error(this@AccountAssistActivity, error.message ?: getString(R.string.get_verification_code_failed))
            }
        }
    }

    private fun registerAccount() {
        if (submitInProgress || completionScheduled) return
        val contact = contactText()
        val username = usernameText()
        val password = passwordText()
        val code = codeText()
        if (contact.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, if (contactMode == ContactMode.EMAIL) R.string.account_login_email_required else R.string.account_login_phone_required)
            return
        }
        if (username.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, R.string.account_assist_username_required)
            return
        }
        AccountUsernamePolicy.validateLoginUsername(username)?.let { message ->
            PmMessage.warning(this@AccountAssistActivity, message)
            return
        }
        if (password.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, R.string.account_login_password_required)
            return
        }
        if (code.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, R.string.account_login_code_required)
            return
        }
        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    configManager.registerAccount(if (contactMode == ContactMode.EMAIL) contact else null, username, password, code, if (contactMode == ContactMode.PHONE) contact else null)
                }
            }.onSuccess(::notifyRegistered)
                .onFailure { error ->
                    setLoading(false)
                    PmMessage.error(this@AccountAssistActivity, error.message ?: getString(R.string.account_assist_register_failed))
                }
        }
    }

    private fun resetPassword() {
        if (submitInProgress || completionScheduled) return
        val contact = contactText()
        val password = passwordText()
        val code = codeText()
        if (contact.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, if (contactMode == ContactMode.EMAIL) R.string.account_login_email_required else R.string.account_login_phone_required)
            return
        }
        if (password.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, R.string.account_login_password_required)
            return
        }
        if (code.isBlank()) {
            PmMessage.warning(this@AccountAssistActivity, R.string.account_login_code_required)
            return
        }
        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    configManager.resetAccountPassword(if (contactMode == ContactMode.EMAIL) contact else null, code, password, if (contactMode == ContactMode.PHONE) contact else null)
                }
            }.onSuccess {
                binding.accountAssistBackButton.isEnabled = true
                cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(this@AccountAssistActivity, getString(R.string.account_assist_reset_success))
            }.onFailure { error ->
                setLoading(false)
                PmMessage.error(this@AccountAssistActivity, error.message ?: getString(R.string.account_assist_reset_failed))
            }
        }
    }

    @javax.inject.Inject lateinit var playlistCollectionManager: cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager

    private var completionScheduled = false

    private fun notifyRegistered(result: AccountAuthResult) {
        if (completionScheduled) return
        completionScheduled = true
        val previousUserId = AccountSessionStore.read(this).user.id
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                if (previousUserId.isNotBlank() && previousUserId != result.user.id) {
                    syncManager.clearLocalSyncState()
                }
                AccountSessionStore.save(this@AccountAssistActivity, result)
                syncManager.startAccountSync()
                listeningManager.onAccountAvailable()
            }
            binding.accountAssistBackButton.isEnabled = true
            if (cn.partialy.pm.ui.dialog.UnassociatedLibraryImportPrompt.show(this@AccountAssistActivity)) {
                withContext(Dispatchers.IO) {
                    loveManager.reload()
                    playlistCollectionManager.reload()
                    syncManager.syncNow()
                }
            }
            cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenNavigate(this@AccountAssistActivity, R.string.account_login_success) {
                directMessageCoordinator.checkAndShow(this@AccountAssistActivity, DirectMessageCheckSource.REGISTER)
                if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) finish()
            }
        }
    }

    private fun startCodeCountDown(nextSendAt: Long) {
        codeCountDownTimer?.cancel()
        codeCountingDown = true
        binding.accountAssistSendCodeButton.isEnabled = false
        codeCountDownTimer = object : CountDownTimer((nextSendAt - System.currentTimeMillis()).coerceAtLeast(1000L), 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val seconds = (millisUntilFinished / 1000L).coerceAtLeast(1L)
                binding.accountAssistSendCodeButton.text =
                    getString(R.string.account_login_send_code_countdown, seconds)
            }

            override fun onFinish() {
                codeCountingDown = false
                binding.accountAssistSendCodeButton.isEnabled = true
                binding.accountAssistSendCodeButton.setText(R.string.get_verification_code)
            }
        }.also { it.start() }
    }

    private var submitInProgress = false

    private fun setLoading(loading: Boolean) {
        submitInProgress = loading
        submitLoading.setLoading(loading)
        binding.accountAssistBackButton.isEnabled = !loading
        binding.accountAssistSendCodeButton.isEnabled = !loading && !codeCountingDown
        binding.accountAssistSubmitButton.alpha = if (loading) 0.72f else 1f
    }

    private fun contactText(): String =
        binding.accountAssistEmailEditText.text?.toString()?.trim().orEmpty()

    private enum class ContactMode { EMAIL, PHONE }

    private fun usernameText(): String =
        binding.accountAssistUsernameEditText.text?.toString()?.trim().orEmpty()

    private fun passwordText(): String =
        binding.accountAssistPasswordEditText.text?.toString().orEmpty()

    private fun codeText(): String =
        binding.accountAssistCodeEditText.text?.toString()?.trim().orEmpty()


    companion object {
        const val MODE_REGISTER = "register"
        const val MODE_RESET = "reset"
        private const val EXTRA_MODE = "cn.partialy.pm.extra.ACCOUNT_ASSIST_MODE"

        fun start(context: Context, mode: String) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, AccountAssistActivity::class.java)
                    .putExtra(EXTRA_MODE, if (mode == MODE_RESET) MODE_RESET else MODE_REGISTER),
            )
        }
    }
}
