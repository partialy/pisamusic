package cn.partialy.pm.activity

import cn.partialy.pm.model.AccountUsernamePolicy
import cn.partialy.pm.ui.dialog.PmDatePickerBottomSheet
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.ImageDecoder
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityAccountProfileBinding
import cn.partialy.pm.databinding.ActivityAccountProfileRefreshedBinding
import cn.partialy.pm.model.AccountAuthResult
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.AccountContactFormatter
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.KugouCookieRepository
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.discovery.awaitResult
import cn.partialy.pm.network.storage.storageUploadRequest
import cn.partialy.pm.sync.SyncManager
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.OptionPickerRows
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showAccountPasswordDialog
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.imageeditor.PmImageEditorContract
import cn.partialy.pm.ui.imageeditor.PmImageEditorRequest
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.PmMessageFlow
import cn.partialy.pm.ui.profile.AccountProfileDraft
import cn.partialy.pm.ui.profile.AccountProfileViews
import cn.partialy.pm.ui.profile.RefreshedAccountProfileView
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.textfield.TextInputEditText
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@AndroidEntryPoint
class AccountProfileActivity : BaseActivity() {
    private lateinit var views: AccountProfileViews
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var refreshedView: RefreshedAccountProfileView? = null
    private val avatarHttpClient = OkHttpClient.Builder().diagnostic("avatar_storage").build()
    private var avatarUpdateJob: Job? = null
    private var pendingAvatarSelection: AvatarSelection? = null
    private var profileUpdateInProgress = false
    private var draftOwnerId: String? = null
    private var savedProfile = AccountProfileDraft()
    private var draft = AccountProfileDraft()
    private val genderOptions = linkedMapOf(
        null to R.string.account_profile_not_specified,
        "male" to R.string.account_profile_gender_male,
        "female" to R.string.account_profile_gender_female,
        "non_binary" to R.string.account_profile_gender_non_binary,
        "other" to R.string.account_profile_gender_other,
        "prefer_not_to_say" to R.string.account_profile_gender_private,
    )

    private data class AvatarSelection(val accountId: String, val generation: Long)

    private val avatarEditorLauncher = registerForActivityResult(PmImageEditorContract()) { result ->
        val selection = pendingAvatarSelection
        pendingAvatarSelection = null
        val uri = result?.items?.firstOrNull()?.outputUri ?: return@registerForActivityResult
        if (selection == null) return@registerForActivityResult
        uploadAvatar(R.string.account_profile_avatar_upload_failed, selection) {
            ImageUploadController.sourceFromUri(this@AccountProfileActivity, uri)
        }
    }

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val selection = pendingAvatarSelection ?: return@registerForActivityResult
            if (uri == null) {
                pendingAvatarSelection = null
                return@registerForActivityResult
            }
            val session = AccountSessionStore.read(this)
            if (!session.loggedIn || session.user.id != selection.accountId ||
                AccountSessionStore.libraryGeneration != selection.generation
            ) {
                pendingAvatarSelection = null
                PmMessage.warning(this, R.string.account_profile_session_changed)
                return@registerForActivityResult
            }
            avatarEditorLauncher.launch(
                PmImageEditorRequest(uris = listOf(uri), initialIndex = 0, validateUploadSources = true),
            )
        }

    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var syncManager: SyncManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var kugouCookieRepository: KugouCookieRepository
    @Inject lateinit var wyCookieRepository: WyCookieRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        pendingAvatarSelection = savedInstanceState?.let { state ->
            state.getString(STATE_AVATAR_OWNER)?.let { accountId ->
                AvatarSelection(accountId, state.getLong(STATE_AVATAR_GENERATION))
            }
        }
        layoutMode = SettingsPrefs.getLayoutMode(this)
        refreshedView = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            RefreshedAccountProfileView(ActivityAccountProfileRefreshedBinding.inflate(layoutInflater))
        } else null
        views = AccountProfileViews(
            refreshedView?.binding?.root ?: ActivityAccountProfileBinding.inflate(layoutInflater).root,
        )
        setDrawerContentView(views.root, savedInstanceState)
        super.onCreate(savedInstanceState)
        draftOwnerId = savedInstanceState?.getString(STATE_DRAFT_OWNER)
        savedProfile = AccountProfileDraft.fromBundle(savedInstanceState?.getBundle(STATE_SAVED_PROFILE))
        draft = AccountProfileDraft.fromBundle(savedInstanceState?.getBundle(STATE_DRAFT))

        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
        views.root.applySystemBarsInsets(protectIme = refreshedView != null) { insets ->
            if (views.statusBarSpacer.layoutParams.height != insets.top) {
                views.statusBarSpacer.updateLayoutParams { height = insets.top }
            }
            views.root.updatePadding(left = insets.left, right = insets.right)
            refreshedView?.applyBottomInset(insets.bottom)
                ?: views.scroll.updatePadding(bottom = insets.bottom)
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = leaveProfile()
            },
        )

        views.back.setOnClickListener { leaveProfile() }
        views.avatar.setOnClickListener { showAvatarOptionsSheet() }
        views.avatarAction.setOnClickListener { showAvatarOptionsSheet() }
        views.usernameRow.setOnClickListener { showEditNicknameDialog() }
        views.loginNameRow.setOnClickListener { showEditLoginUsernameDialog() }
        views.emailRow.setOnClickListener { showEditContactDialog(false) }
        views.phoneRow.setOnClickListener { showEditContactDialog(true) }
        views.genderRow.setOnClickListener { showGenderPicker() }
        views.birthdayRow.setOnClickListener { showBirthdayPicker() }
        views.classicBio?.root?.setOnClickListener { showBioEditor() }
        views.passwordRow.setOnClickListener { showPasswordEditor() }
        views.idRow.setOnClickListener { copyUserIdToClipboard() }
        views.save.setOnClickListener { saveProfile() }
        views.logout.setOnClickListener { confirmLogout() }
        views.root.findViewById<View>(R.id.accountProfileRedemptionButton).setOnClickListener { cn.partialy.pm.ui.dialog.RedemptionCodeBottomSheet.show(this) }
        refreshedView?.binding?.apply {
            profileHeroNameRow.setOnClickListener { showEditNicknameDialog() }
            profileDiscard.setOnClickListener {
                draft = savedProfile
                renderDraft()
            }
            profileBioInput.doAfterTextChanged { text ->
                val bio = text?.toString()?.ifEmpty { null }
                if (bio != draft.bio) {
                    draft = draft.copy(bio = bio)
                    renderDraft()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        refreshedView?.applyAppearance()
        renderProfile()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DRAFT_OWNER, draftOwnerId)
        outState.putBundle(STATE_SAVED_PROFILE, savedProfile.toBundle())
        outState.putBundle(STATE_DRAFT, draft.toBundle())
        pendingAvatarSelection?.let { selection ->
            outState.putString(STATE_AVATAR_OWNER, selection.accountId)
            outState.putLong(STATE_AVATAR_GENERATION, selection.generation)
        }
    }

    private fun currentSessionOrFinish(): AccountSessionStore.Session? {
        val session = AccountSessionStore.read(this)
        if (!session.loggedIn) {
            PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_not_logged_in))
            finish()
            return null
        }
        return session
    }

    private fun renderProfile() {
        val session = currentSessionOrFinish() ?: return
        val user = session.user
        val current = AccountProfileDraft(user)
        draft = if (draftOwnerId == user.id) draft.rebase(savedProfile, current) else current
        draftOwnerId = user.id
        savedProfile = current
        renderDraft()
        views.email.text = AccountContactFormatter.mask(user.email)
        views.phone.text = AccountContactFormatter.mask(user.phone)
        views.userId.text = user.id
        views.createdAt.text = formatDate(user.createdAt)
        views.lastLogin.text = formatDateTime(user.lastLoginAt)

        val avatarUrl = resolveAccountAvatarUrl(user)
        loadAvatar(views.avatar, avatarUrl)
        refreshedView?.binding?.profileHeaderAvatar?.let { loadAvatar(it, avatarUrl) }

        renderStats()
    }

    private fun loadAvatar(view: ImageView, url: String?) {
        view.load(url) {
            placeholder(R.drawable.ic_pm_icon)
            fallback(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            transformations(CircleCropTransformation())
            listener(onSuccess = { _, _ -> refreshedView?.binding?.profileHeaderGlass?.notifyBackdropChanged() })
        }
    }

    private fun renderStats() {
        val loveCount = loveManager.loveListFlow.value.size
        val playlists = playlistCollectionManager.playlistsFlow.value
        val localCount = playlists.count { it.type == CollectedPlaylistType.LOCAL }
        val collectedCount = playlists.size - localCount
        views.loveCount.text = formatCount(loveCount, R.string.account_profile_unit_song)
        views.collectedCount.text = formatCount(collectedCount, R.string.account_profile_unit_playlist)
        views.localCount.text = formatCount(localCount, R.string.account_profile_unit_playlist)
    }

    private fun formatCount(value: Int, @StringRes unit: Int): String {
        val count = String.format(Locale.US, "%,d", value)
        return "$count ${getString(unit)}"
    }

    private fun formatDate(timestamp: Long): String {
        if (timestamp <= 0L) return getString(R.string.account_profile_value_placeholder)
        return SimpleDateFormat(getString(R.string.account_profile_date_pattern), Locale.CHINA)
            .format(Date(timestamp))
    }

    private fun formatDateTime(timestamp: Long?): String {
        if (timestamp == null || timestamp <= 0L) {
            return getString(R.string.account_profile_value_placeholder)
        }
        return SimpleDateFormat(getString(R.string.account_profile_datetime_pattern), Locale.CHINA)
            .format(Date(timestamp))
    }

    private fun copyUserIdToClipboard() {
        val userId = views.userId.text?.toString()?.trim().orEmpty()
        if (userId.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.clipboard_user_id_label), userId))
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_id_copied))
        }
    }

    private fun resolveAccountAvatarUrl(user: AccountUser): String? {
        val raw = user.avatarUrl.ifBlank { user.avatar }.trim()
        return configManager.resolveSystemUrl(raw)
    }

    private data class AvatarOption(
        val label: String,
        val action: () -> Unit,
    )

    private fun showAvatarOptionsSheet() {
        if (avatarUpdateJob?.isActive == true || profileUpdateInProgress) return
        val dialog = cn.partialy.pm.ui.dialog.PmBottomSheet.createDialog(this)
        val sheetBinding = cn.partialy.pm.databinding.LayoutBottomRadiusOptionsSheetBinding.inflate(layoutInflater)
        sheetBinding.bottomRadiusOptionsSheetTitle.text =
            getString(R.string.account_profile_avatar_picker_title)
        val options = buildAvatarOptions()
        OptionPickerRows.bindOptions(
            context = this,
            container = sheetBinding.bottomRadiusOptionsSheetContainer,
            options = options.mapIndexed { idx, opt ->
                SettingsOption(id = idx.toString(), label = opt.label)
            },
            selectedIndex = -1,
            allowNoSelection = true,
            onOptionClick = { index, _ ->
                dialog.dismiss()
                options[index].action()
            },
        )
        dialog.setContentView(sheetBinding.root)
        cn.partialy.pm.ui.dialog.PmBottomSheet.applyNavigationBarInsetPadding(sheetBinding.root)
        dialog.setOnShowListener {
            cn.partialy.pm.ui.dialog.PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun buildAvatarOptions(): List<AvatarOption> = buildList {
        add(
            AvatarOption(getString(R.string.account_profile_avatar_pick)) {
                pickAvatar()
            },
        )
        add(
            AvatarOption(getString(R.string.account_profile_avatar_restore)) {
                restoreDefaultAvatar()
            },
        )
        val kgUrl = kugouCookieRepository.getProfile()?.avatarUrl?.trim().orEmpty()
        if (kugouCookieRepository.hasCookie() && kgUrl.isNotBlank()) {
            add(
                AvatarOption(getString(R.string.account_profile_avatar_use_kg)) {
                    useExternalAvatar(kgUrl)
                },
            )
        }
        val wyUrl = wyCookieRepository.getProfile()?.avatarUrl?.trim().orEmpty()
        if (wyCookieRepository.hasCookie() && wyUrl.isNotBlank()) {
            add(
                AvatarOption(getString(R.string.account_profile_avatar_use_wy)) {
                    useExternalAvatar(wyUrl)
                },
            )
        }
    }

    private fun showEditNicknameDialog() {
        if (profileUpdateInProgress) return
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_username) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitle).setText(R.string.account_profile_edit_username_title)
                view.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.usernameInputLayout).hint =
                    getString(R.string.account_profile_edit_username_hint)
                view.findViewById<TextView>(R.id.usernameHelperText).isVisible = false
                val input = view.findViewById<TextInputEditText>(R.id.usernameInput)
                val initial = draft.nickname
                input.setText(initial)
                input.setSelection(initial.length)
                input.requestFocus()
            }
            .setCancelButton(getString(R.string.account_profile_edit_cancel))
            .setConfirmButton(
                text = getString(R.string.account_profile_edit_confirm),
                dismissOnConfirm = false,
            ) { dialog ->
                val input = dialog.findViewById<TextInputEditText>(R.id.usernameInput)
                    ?: return@setConfirmButton
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isBlank()) {
                    PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_username_required))
                    return@setConfirmButton
                }
                draft = draft.copy(nickname = newName)
                renderDraft()
                dialog.dismiss()
            }
            .show()
    }

    private fun showEditLoginUsernameDialog() {
        if (profileUpdateInProgress) return
        val remaining = AccountSessionStore.read(this).user.usernameChangesRemainingToday.coerceIn(0, 5)
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_username) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitle).setText(R.string.account_profile_edit_login_username_title)
                view.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.usernameInputLayout).hint =
                    getString(R.string.account_profile_edit_login_username_hint)
                view.findViewById<TextView>(R.id.usernameHelperText).apply {
                    isVisible = true
                    text = buildString {
                        append(getString(R.string.account_profile_login_username_rules))
                        append('\n')
                        append(getString(R.string.account_profile_login_username_remaining, remaining, 5))
                    }
                }
                val input = view.findViewById<TextInputEditText>(R.id.usernameInput)
                val initial = draft.username
                input.setText(initial)
                input.setSelection(initial.length)
                input.requestFocus()
            }
            .setCancelButton(getString(R.string.account_profile_edit_cancel))
            .setConfirmButton(
                text = getString(R.string.account_profile_edit_confirm),
                dismissOnConfirm = false,
            ) { dialog ->
                val input = dialog.findViewById<TextInputEditText>(R.id.usernameInput)
                    ?: return@setConfirmButton
                val newLoginName = input.text?.toString()?.trim().orEmpty()
                if (newLoginName.isBlank()) {
                    PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_login_username_required))
                    return@setConfirmButton
                }
                if (newLoginName != draft.username) {
                    AccountUsernamePolicy.validateLoginUsername(newLoginName)?.let { msg ->
                        PmMessage.warning(this@AccountProfileActivity, msg)
                        return@setConfirmButton
                    }
                }
                draft = draft.copy(username = newLoginName)
                renderDraft()
                dialog.dismiss()
            }
            .show()
    }

    private fun showEditContactDialog(phone: Boolean) {
        if (profileUpdateInProgress || avatarUpdateJob?.isActive == true) return
        var cooldownJob: Job? = null
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_email) { view, dialog ->
                val emailInput = view.findViewById<TextInputEditText>(R.id.emailInput)
                view.findViewById<TextView>(R.id.dialogTitle).setText(
                    if (phone) R.string.account_profile_edit_phone_title else R.string.account_profile_edit_email_title,
                )
                view.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.emailInputLayout).hint =
                    getString(if (phone) R.string.account_profile_edit_phone_hint else R.string.account_profile_edit_email_hint)
                if (phone) {
                    view.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.codeInputLayout).hint =
                        getString(R.string.pm_sms_code_hint)
                }
                emailInput.inputType = if (phone) android.text.InputType.TYPE_CLASS_PHONE
                else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                emailInput.filters = arrayOf(android.text.InputFilter.LengthFilter(if (phone) 11 else 64))
                val sendCodeButton = view.findViewById<TextView>(R.id.sendCodeButton)
                sendCodeButton.setOnClickListener {
                    val emailText = emailInput.text?.toString()?.trim().orEmpty()
                    if (emailText.isBlank()) {
                        PmMessage.warning(this@AccountProfileActivity, getString(if (phone) R.string.account_profile_phone_required else R.string.account_profile_email_required))
                        return@setOnClickListener
                    }
                    val session = AccountSessionStore.read(this)
                    if (!session.loggedIn) {
                        PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_not_logged_in))
                        return@setOnClickListener
                    }
                    sendCodeButton.isEnabled = false
                    lifecycleScope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                if (phone) configManager.sendAccountProfilePhoneCode(session.token, emailText)
                                else configManager.sendAccountProfileEmailCode(session.token, emailText)
                            }
                        }.onSuccess {
                            PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_email_code_sent))
                            cooldownJob?.cancel()
                            cooldownJob = startCooldown(sendCodeButton, it.nextSendAt)
                        }.onFailure {
                            val retry = (it as? ConfigManager.ApiException)?.retryAfterSeconds ?: 0
                            if (retry > 0) {
                                cooldownJob?.cancel()
                                cooldownJob = startCooldown(sendCodeButton, System.currentTimeMillis() + retry * 1000L)
                            } else sendCodeButton.isEnabled = true
                            PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.get_verification_code_failed))
                        }
                    }
                }
                dialog.setOnDismissListener { cooldownJob?.cancel() }
            }
            .setCancelButton(getString(R.string.account_profile_edit_cancel))
            .setConfirmButton(
                text = getString(R.string.account_profile_edit_confirm),
                dismissOnConfirm = false,
            ) { dialog ->
                val emailInput = dialog.findViewById<TextInputEditText>(R.id.emailInput)
                val codeInput = dialog.findViewById<TextInputEditText>(R.id.codeInput)
                if (emailInput == null || codeInput == null) return@setConfirmButton
                val newContact = emailInput.text?.toString()?.trim().orEmpty()
                val code = codeInput.text?.toString()?.trim().orEmpty()
                if (newContact.isBlank()) {
                    PmMessage.warning(this@AccountProfileActivity, getString(if (phone) R.string.account_profile_phone_required else R.string.account_profile_email_required))
                    return@setConfirmButton
                }
                if (code.isBlank()) {
                    PmMessage.warning(this@AccountProfileActivity, getString(
                        if (phone) R.string.pm_sms_code_required else R.string.account_profile_email_code_required,
                    ))
                    return@setConfirmButton
                }
                commitProfile(
                    email = if (phone) null else newContact,
                    phone = if (phone) newContact else null,
                    code = code,
                )
                dialog.dismiss()
            }
            .show()
    }

    private fun startCooldown(button: TextView, nextSendAt: Long): Job {
        return lifecycleScope.launch {
            var remaining = ((nextSendAt - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(0L).toInt()
            while (remaining > 0) {
                button.text = getString(R.string.account_profile_send_code_countdown, remaining)
                delay(1000)
                remaining--
            }
            button.setText(R.string.get_verification_code)
            button.isEnabled = true
        }
    }

    private fun saveProfile() {
        val nickname = draft.nickname.trim().takeIf { it != savedProfile.nickname }
        if (nickname?.isBlank() == true) {
            PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_username_required))
            return
        }
        val username = draft.username.trim().takeIf { it != savedProfile.username }
        if (username != null) {
            AccountUsernamePolicy.validateLoginUsername(username)?.let { msg ->
                PmMessage.warning(this@AccountProfileActivity, msg)
                return
            }
        }
        val fields = draft.changesFrom(savedProfile)
        if (nickname == null && username == null && fields.isEmpty()) return
        refreshedView?.binding?.profileBioInput?.let { input ->
            if (input.hasFocus()) {
                PmImeActions.hide(input, clearFocus = true)
            }
        }
        commitProfile(username = username, nickname = nickname, profileFields = fields)
    }

    private fun renderDraft() {
        views.username.text = draft.nickname
        views.loginName.text = draft.username
        views.gender.setText(genderOptions[draft.gender] ?: R.string.account_profile_not_specified)
        views.birthday.text = draft.birthday ?: getString(R.string.account_profile_not_specified)
        views.classicBio?.profileEditValue?.text =
            draft.normalizedBio ?: getString(R.string.account_profile_not_specified)
        val busy = profileUpdateInProgress || avatarUpdateJob?.isActive == true
        views.save.isEnabled = !busy
        refreshedView?.let { refreshed ->
            val input = refreshed.binding.profileBioInput
            val bio = draft.bio.orEmpty()
            if (input.text?.toString() != bio) input.setText(bio)
            refreshed.renderName(draft.nickname.ifBlank { draft.username })
            refreshed.renderDraft(
                nicknameChanged = draft.nickname != savedProfile.nickname,
                loginNameChanged = draft.username != savedProfile.username,
                genderChanged = draft.gender != savedProfile.gender,
                birthdayChanged = draft.birthday != savedProfile.birthday,
                bioChanged = draft.normalizedBio != savedProfile.normalizedBio,
                saving = profileUpdateInProgress,
                busy = busy,
            )
        }
    }

    private fun showBioEditor() {
        if (profileUpdateInProgress) return
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_bio) { view, _ ->
                val input = view.findViewById<TextInputEditText>(R.id.bioInput)
                input.setText(draft.bio.orEmpty())
                input.setSelection(input.length())
            }
            .setCancelButton()
            .setConfirmButton { dialog ->
                val input = dialog.findViewById<TextInputEditText>(R.id.bioInput)
                draft = draft.copy(bio = input.text?.toString()?.trim()?.ifEmpty { null })
                renderDraft()
            }
            .show()
    }

    private fun showPasswordEditor() {
        if (profileUpdateInProgress || avatarUpdateJob?.isActive == true) return
        val session = currentSessionOrFinish() ?: return
        val generation = AccountSessionStore.libraryGeneration
        showAccountPasswordDialog(
            activity = this,
            changePassword = { current, password ->
                withContext(Dispatchers.IO) {
                    val currentSession = AccountSessionStore.read(this@AccountProfileActivity)
                    check(AccountSessionStore.libraryGeneration == generation && currentSession.user.id == session.user.id) {
                        getString(R.string.account_profile_session_changed)
                    }
                    configManager.changeAccountPassword(currentSession.token, current, password)
                    synchronized(AccountSessionStore.libraryBoundary) {
                        if (AccountSessionStore.libraryGeneration == generation) clearLocalAccount()
                    }
                }
            },
            onChanged = { PmMessageFlow.showSuccessThenFinish(this, R.string.account_profile_password_changed) },
        )
    }

    private fun showGenderPicker() {
        if (profileUpdateInProgress) return
        val options = genderOptions.map { (value, label) -> SettingsOption(value.orEmpty(), getString(label)) }
        lifecycleScope.launch {
            val selected = showSettingsOptionPicker(
                context = this@AccountProfileActivity,
                title = getString(R.string.account_profile_label_gender),
                options = options,
                selectedIndex = options.indexOfFirst { it.id == draft.gender.orEmpty() }.coerceAtLeast(0),
            ) ?: return@launch
            draft = draft.copy(gender = selected.id.ifEmpty { null })
            renderDraft()
        }
    }

    private fun showBirthdayPicker() {
        if (profileUpdateInProgress) return
        val currentBirthday = draft.birthday?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        PmDatePickerBottomSheet.show(
            context = this,
            title = getString(R.string.account_profile_label_birthday),
            initialDate = currentBirthday,
            minDate = LocalDate.of(1900, 1, 1),
            maxDate = LocalDate.now(),
            defaultDate = LocalDate.of(2000, 1, 1),
            showClearButton = currentBirthday != null,
            onClear = {
                draft = draft.copy(birthday = null)
                renderDraft()
            },
            onConfirm = { chosen ->
                draft = draft.copy(birthday = chosen.toString())
                renderDraft()
            },
        )
    }

    private fun commitProfile(
        username: String? = null,
        nickname: String? = null,
        email: String? = null,
        phone: String? = null,
        code: String? = null,
        profileFields: Map<String, String?> = emptyMap(),
    ) {
        if (profileUpdateInProgress || avatarUpdateJob?.isActive == true) return
        val session = currentSessionOrFinish() ?: return
        if (session.user.id != draftOwnerId) {
            renderProfile()
            return
        }
        val generation = AccountSessionStore.libraryGeneration
        val savesDraft = email == null && phone == null
        profileUpdateInProgress = true
        renderDraft()
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    configManager.updateAccountProfile(
                        token = session.token,
                        username = username,
                        nickname = nickname,
                        email = email,
                        phone = phone,
                        code = code,
                        avatarKey = null,
                        profileFields = profileFields,
                    )
                }
                synchronized(AccountSessionStore.libraryBoundary) {
                    if (AccountSessionStore.libraryGeneration != generation || result.user.id != session.user.id) {
                        return@launch
                    }
                    AccountSessionStore.save(this@AccountProfileActivity, result)
                }
                if (savesDraft) draft = savedProfile
                renderProfile()
                PmMessage.success(
                    this@AccountProfileActivity,
                    if (savesDraft) R.string.account_profile_save_success else R.string.account_profile_contact_saved,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PmMessage.error(this@AccountProfileActivity, error.message ?: getString(R.string.account_profile_save_failed))
            } finally {
                profileUpdateInProgress = false
                if (!isFinishing && !isDestroyed) renderDraft()
            }
        }
    }

    private fun leaveProfile() {
        if (profileUpdateInProgress) return
        if (refreshedView == null ||
            (draft.nickname == savedProfile.nickname && draft.username == savedProfile.username && draft.changesFrom(savedProfile).isEmpty())
        ) {
            finish()
            return
        }
        PmMinimalDialog.Builder(this)
            .setMessage(getString(R.string.account_profile_unsaved_exit))
            .setCancelButton()
            .setConfirmButton(getString(R.string.account_profile_discard_exit)) { finish() }
            .show()
    }

    private fun pickAvatar() {
        val generation = AccountSessionStore.libraryGeneration
        val session = currentSessionOrFinish() ?: return
        pendingAvatarSelection = AvatarSelection(session.user.id, generation)
        pickAvatarLauncher.launch("image/*")
    }

    private fun useExternalAvatar(sourceUrl: String) {
        if (sourceUrl.isBlank()) {
            PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_avatar_no_source))
            return
        }
        uploadAvatar(R.string.account_profile_avatar_use_failed) {
            downloadExternalAvatar(sourceUrl)
                ?: throw IllegalStateException(getString(R.string.account_profile_avatar_use_failed))
        }
    }

    private fun uploadAvatar(
        @StringRes failureMessage: Int,
        selection: AvatarSelection? = null,
        avatarSource: suspend () -> ImageDecoder.Source,
    ) {
        if (isFinishing || isDestroyed || avatarUpdateJob?.isActive == true || profileUpdateInProgress) return
        val accountGeneration = selection?.generation ?: AccountSessionStore.libraryGeneration
        val session = currentSessionOrFinish() ?: return
        if (AccountSessionStore.libraryGeneration != accountGeneration ||
            (selection != null && session.user.id != selection.accountId)
        ) {
            PmMessage.warning(this, R.string.account_profile_session_changed)
            return
        }
        launchAvatarUpdate {
            val failure = try {
                val result = withTimeoutOrNull(AVATAR_UPLOAD_TIMEOUT_MS) {
                    ImageUploadController.upload(
                        activity = this@AccountProfileActivity,
                        prepare = {
                            ImageUploadController.prepare(
                                context = this@AccountProfileActivity,
                                fileBaseName = "avatar",
                                policy = ImageUploadController.Policy.AVATAR,
                                source = avatarSource,
                            )
                        },
                    ) { image -> uploadAvatarBytes(session.token, accountGeneration, image) }
                }
                if (result == null) {
                    getString(R.string.account_profile_avatar_upload_timeout)
                } else {
                    synchronized(AccountSessionStore.libraryBoundary) {
                        if (AccountSessionStore.libraryGeneration != accountGeneration || result.user.id != session.user.id) return@launchAvatarUpdate
                        AccountSessionStore.save(this@AccountProfileActivity, result)
                    }
                    renderProfile()
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ImageUploadController.ProcessingException) {
                PmMessage.error(this@AccountProfileActivity, error.message, durationMs = 4_000L)
                return@launchAvatarUpdate
            } catch (_: IOException) {
                getString(failureMessage)
            } catch (error: Exception) {
                error.message?.takeIf { it.isNotBlank() } ?: getString(failureMessage)
            }
            if (failure == null) {
                PmMessage.success(this@AccountProfileActivity, R.string.account_profile_avatar_updated)
            } else {
                PmMessage.error(this@AccountProfileActivity, failure)
            }
        }
    }

    private fun restoreDefaultAvatar() {
        if (avatarUpdateJob?.isActive == true || profileUpdateInProgress) return
        val session = currentSessionOrFinish() ?: return
        val generation = AccountSessionStore.libraryGeneration
        launchAvatarUpdate {
            runCatching {
                val result = withContext(Dispatchers.IO) {
                    configManager.updateAccountProfile(
                        token = session.token,
                        username = null,
                        email = null,
                        code = null,
                        avatarKey = "default",
                    )
                }
                synchronized(AccountSessionStore.libraryBoundary) {
                    if (AccountSessionStore.libraryGeneration != generation || result.user.id != session.user.id) {
                        return@launchAvatarUpdate
                    }
                    AccountSessionStore.save(this@AccountProfileActivity, result)
                }
            }.onSuccess {
                renderProfile()
                PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_avatar_restored))
            }.onFailure {
                PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.account_profile_avatar_restore_failed))
            }
        }
    }

    private fun launchAvatarUpdate(update: suspend () -> Unit) {
        avatarUpdateJob = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                update()
            } finally {
                avatarUpdateJob = null
                if (!isFinishing && !isDestroyed) renderDraft()
            }
        }
        avatarUpdateJob?.start()
        renderDraft()
    }

    private suspend fun uploadAvatarBytes(
        token: String,
        accountGeneration: Long,
        image: ImageUploadController.PreparedImage,
    ): AccountAuthResult {
        fun checkAccount() {
            check(AccountSessionStore.libraryGeneration == accountGeneration) {
                getString(R.string.account_profile_session_changed)
            }
        }
        checkAccount()
        val uploadToken = configManager.requestAccountAvatarUploadToken(
            token = token,
            fileName = image.fileName,
            fileSize = image.bytes.size.toLong(),
            mimeType = image.mimeType,
        )
        checkAccount()
        val request = storageUploadRequest(
            uploadToken.uploadUrl, uploadToken.method, uploadToken.headers, uploadToken.uploadToken,
            uploadToken.key, image.fileName, image.bytes.toRequestBody(image.mimeType.toMediaTypeOrNull()),
        )
        avatarHttpClient.newCall(request).awaitResult { response ->
            if (!response.isSuccessful && !(uploadToken.method == "PUT" && response.code == 412)) {
                throw IllegalStateException("头像上传失败：HTTP ${response.code}")
            }
        }
        checkAccount()
        return configManager.updateAccountProfile(
            token = token,
            username = null,
            email = null,
            code = null,
            avatarKey = uploadToken.key,
            avatarSessionId = uploadToken.sessionId,
        )
    }

    private suspend fun downloadExternalAvatar(url: String): ImageDecoder.Source? {
        val request = Request.Builder().url(url).build()
        return avatarHttpClient.newCall(request).awaitResult { response ->
            if (!response.isSuccessful) return@awaitResult null
            val source = response.body?.source() ?: return@awaitResult null
            require(!source.request(MAX_EXTERNAL_AVATAR_BYTES + 1L)) {
                getString(R.string.account_profile_external_avatar_too_large)
            }
            ImageDecoder.createSource(ByteBuffer.wrap(source.readByteArray()))
        }
    }

    private fun confirmLogout() {
        if (profileUpdateInProgress) return
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.account_profile_logout_title),
            message = getString(R.string.account_profile_logout_message),
            confirmText = getString(R.string.account_profile_logout_confirm),
            confirmColor = ContextCompat.getColor(this, R.color.account_profile_logout_text),
        ) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    clearLocalAccount()
                }
                finish()
            }
        }
    }

    private fun clearLocalAccount() {
        syncManager.clearLocalSyncState()
        AccountSessionStore.clear(this)
    }

    companion object {
        private const val STATE_DRAFT_OWNER = "accountProfile.owner"
        private const val STATE_SAVED_PROFILE = "accountProfile.saved"
        private const val STATE_DRAFT = "accountProfile.draft"
        private const val STATE_AVATAR_OWNER = "accountProfile.avatarOwner"
        private const val STATE_AVATAR_GENERATION = "accountProfile.avatarGeneration"
        private const val MAX_EXTERNAL_AVATAR_BYTES = 5L * 1024 * 1024
        private const val AVATAR_UPLOAD_TIMEOUT_MS = 90_000L

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(context, Intent(context, AccountProfileActivity::class.java), useMiniPlayerTransition = false)
        }
    }
}
