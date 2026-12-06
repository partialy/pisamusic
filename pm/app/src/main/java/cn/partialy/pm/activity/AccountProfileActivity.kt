package cn.partialy.pm.activity

import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showAccountPasswordDialog
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.imageupload.ImageUploadController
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
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@AndroidEntryPoint
class AccountProfileActivity : BaseActivity() {
    private lateinit var views: AccountProfileViews
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var refreshedView: RefreshedAccountProfileView? = null
    private val avatarHttpClient = OkHttpClient()
    private var avatarUpdateJob: Job? = null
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

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) uploadSelectedAvatar(uri)
        }

    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var syncManager: SyncManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var kugouCookieRepository: KugouCookieRepository
    @Inject lateinit var wyCookieRepository: WyCookieRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        refreshedView = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            RefreshedAccountProfileView(ActivityAccountProfileRefreshedBinding.inflate(layoutInflater))
        } else null
        views = AccountProfileViews(
            refreshedView?.binding?.root ?: ActivityAccountProfileBinding.inflate(layoutInflater).root,
        )
        setContentView(views.root)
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
        if (refreshedView == null) views.avatar.setOnClickListener { showAvatarOptionsSheet() }
        views.avatarAction.setOnClickListener { showAvatarOptionsSheet() }
        views.usernameRow.setOnClickListener { showEditUsernameDialog() }
        views.emailRow.setOnClickListener { showEditContactDialog(false) }
        views.phoneRow.setOnClickListener { showEditContactDialog(true) }
        views.genderRow.setOnClickListener { showGenderPicker() }
        views.birthdayRow.setOnClickListener { showBirthdayPicker() }
        views.classicBio?.root?.setOnClickListener { showBioEditor() }
        views.passwordRow.setOnClickListener { showPasswordEditor() }
        views.idRow.setOnClickListener { copyUserIdToClipboard() }
        views.save.setOnClickListener { saveProfile() }
        views.logout.setOnClickListener { confirmLogout() }
        refreshedView?.binding?.apply {
            profileHeroNameRow.setOnClickListener { showEditUsernameDialog() }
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
        return if (refreshedView == null) "$count ${getString(unit)}" else count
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
        val dialog = BottomSheetDialog(
            this,
            R.style.ThemeOverlay_Pm_BottomSheetDialog,
        )
        val root = layoutInflater.inflate(
            R.layout.layout_bottom_radius_options_sheet,
            null,
            false,
        ) as ViewGroup
        root.findViewById<TextView>(R.id.bottomRadiusOptionsSheetTitle).text =
            getString(R.string.account_profile_avatar_picker_title)
        val container = root.findViewById<LinearLayout>(R.id.bottomRadiusOptionsSheetContainer)
        root.findViewById<View>(R.id.bottomRadiusOptionsSheetCancel).setOnClickListener {
            dialog.dismiss()
        }
        root.findViewById<View>(R.id.bottomRadiusOptionsSheetConfirm).visibility = View.GONE

        val options = buildAvatarOptions()
        options.forEachIndexed { index, opt ->
            val row = layoutInflater.inflate(
                R.layout.item_account_profile_avatar_option,
                container,
                false,
            )
            row.findViewById<TextView>(R.id.avatarOptionLabel).apply {
                text = opt.label
                setOnClickListener {
                    dialog.dismiss()
                    opt.action()
                }
            }
            if (index == options.lastIndex) {
                row.findViewById<View>(R.id.avatarOptionDivider).visibility = View.GONE
            }
            container.addView(row)
        }

        dialog.setContentView(root)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet,
            ) ?: return@setOnShowListener
            BottomSheetBehavior.from(sheet as ViewGroup).apply {
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun buildAvatarOptions(): List<AvatarOption> = buildList {
        add(
            AvatarOption(getString(R.string.account_profile_avatar_pick)) {
                pickAvatarLauncher.launch("image/*")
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

    private fun showEditUsernameDialog() {
        if (profileUpdateInProgress) return
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_username) { view, _ ->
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
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isBlank()) {
                    PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_username_required))
                    return@setConfirmButton
                }
                draft = draft.copy(username = newName)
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
                            PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.account_profile_email_code_failed))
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
                    PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_email_code_required))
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
            button.text = getString(R.string.account_profile_resend_code)
            button.isEnabled = true
        }
    }

    private fun saveProfile() {
        val username = draft.username.takeIf { it != savedProfile.username }
        if (username?.isBlank() == true) {
            PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_username_required))
            return
        }
        val fields = draft.changesFrom(savedProfile)
        if (username == null && fields.isEmpty()) return
        refreshedView?.binding?.profileBioInput?.let { input ->
            if (input.hasFocus()) {
                WindowCompat.getInsetsController(window, input).hide(WindowInsetsCompat.Type.ime())
                input.clearFocus()
            }
        }
        commitProfile(username = username, profileFields = fields)
    }

    private fun renderDraft() {
        views.username.text = draft.username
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
            refreshed.renderName(draft.username)
            refreshed.renderDraft(
                usernameChanged = draft.username != savedProfile.username,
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
        val today = LocalDate.now(ZoneOffset.UTC)
        val date = draft.birthday?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: today.minusYears(20)
        val dialog = DatePickerDialog(this, { _, year, month, day ->
            draft = draft.copy(birthday = LocalDate.of(year, month + 1, day).toString())
            renderDraft()
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        dialog.datePicker.maxDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        dialog.setButton(DatePickerDialog.BUTTON_NEUTRAL, getString(R.string.account_profile_clear_birthday)) { _, _ ->
            draft = draft.copy(birthday = null)
            renderDraft()
        }
        dialog.show()
    }

    private fun commitProfile(
        username: String? = null,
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
        if (refreshedView == null || (draft.username == savedProfile.username && draft.changesFrom(savedProfile).isEmpty())) {
            finish()
            return
        }
        PmMinimalDialog.Builder(this)
            .setMessage(getString(R.string.account_profile_unsaved_exit))
            .setCancelButton()
            .setConfirmButton(getString(R.string.account_profile_discard_exit)) { finish() }
            .show()
    }

    private fun uploadSelectedAvatar(uri: Uri) {
        uploadAvatar(R.string.account_profile_avatar_upload_failed) {
            ImageDecoder.createSource(contentResolver, uri)
        }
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

    private fun uploadAvatar(@StringRes failureMessage: Int, avatarSource: suspend () -> ImageDecoder.Source) {
        if (isFinishing || isDestroyed || avatarUpdateJob?.isActive == true || profileUpdateInProgress) return
        val accountGeneration = AccountSessionStore.libraryGeneration
        val session = currentSessionOrFinish() ?: return
        launchAvatarUpdate {
            val failure = try {
                val result = withTimeoutOrNull(AVATAR_UPLOAD_TIMEOUT_MS) {
                    ImageUploadController.upload(
                        activity = this@AccountProfileActivity,
                        prepare = {
                            ImageUploadController.prepare(
                                context = this@AccountProfileActivity,
                                fileBaseName = "avatar",
                                maxLongEdge = AVATAR_MAX_LONG_EDGE,
                                source = avatarSource(),
                            )
                        },
                    ) { image -> uploadAvatarBytes(session.token, image) }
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

    private suspend fun uploadAvatarBytes(token: String, image: ImageUploadController.PreparedImage): AccountAuthResult {
        val uploadToken = configManager.requestAccountAvatarUploadToken(
            token = token,
            fileName = image.fileName,
            fileSize = image.bytes.size.toLong(),
            mimeType = image.mimeType,
        )
        val request = storageUploadRequest(
            uploadToken.uploadUrl, uploadToken.method, uploadToken.headers, uploadToken.uploadToken,
            uploadToken.key, image.fileName, image.bytes.toRequestBody(image.mimeType.toMediaTypeOrNull()),
        )
        avatarHttpClient.newCall(request).awaitResult { response ->
            if (!response.isSuccessful && !(uploadToken.method == "PUT" && response.code == 412)) {
                throw IllegalStateException("头像上传失败：HTTP ${response.code}")
            }
        }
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
        private const val MAX_EXTERNAL_AVATAR_BYTES = 5L * 1024 * 1024
        private const val AVATAR_MAX_LONG_EDGE = 1024
        private const val AVATAR_UPLOAD_TIMEOUT_MS = 90_000L

        fun start(context: Context) {
            context.startActivity(Intent(context, AccountProfileActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
