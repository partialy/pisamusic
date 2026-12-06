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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.appcompat.app.AlertDialog
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityAccountProfileBinding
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
import cn.partialy.pm.ui.dialog.showAccountPasswordDialog
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.PmMessageFlow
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
    private lateinit var binding: ActivityAccountProfileBinding
    private val avatarHttpClient = OkHttpClient()
    private var avatarUpdateJob: Job? = null
    private var draftGender: String? = null
    private var draftBirthday: String? = null
    private var draftBio: String? = null
    private var genderEdited = false
    private var birthdayEdited = false
    private var bioEdited = false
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
        binding = ActivityAccountProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
        binding.accountProfileRoot.applySystemBarsInsets { insets ->
            val lp = binding.accountProfileStatusBarSpacer.layoutParams
            lp.height = insets.top
            binding.accountProfileStatusBarSpacer.layoutParams = lp
            binding.accountProfileScrollView.setPadding(0, 0, 0, insets.bottom)
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = finish()
            },
        )

        binding.accountProfileBackButton.setOnClickListener { finish() }
        binding.accountProfileAvatar.setOnClickListener { showAvatarOptionsSheet() }
        binding.accountProfileAvatarChip.setOnClickListener { showAvatarOptionsSheet() }
        binding.accountProfileUsernameRow.setOnClickListener { showEditUsernameDialog() }
        binding.accountProfileEmailRow.setOnClickListener { showEditContactDialog(false) }
        binding.accountProfilePhoneRow.setOnClickListener { showEditContactDialog(true) }
        binding.accountProfileGender.profileEditLabel.setText(R.string.account_profile_label_gender)
        binding.accountProfileBirthday.profileEditLabel.setText(R.string.account_profile_label_birthday)
        binding.accountProfileBio.profileEditLabel.setText(R.string.account_profile_label_bio)
        binding.accountProfilePassword.profileEditLabel.setText(R.string.account_profile_change_password)
        binding.accountProfileGender.root.setOnClickListener { showGenderPicker() }
        binding.accountProfileBirthday.root.setOnClickListener { showBirthdayPicker() }
        binding.accountProfileBio.root.setOnClickListener { showBioEditor() }
        binding.accountProfilePassword.root.setOnClickListener { showPasswordEditor() }
        binding.accountProfileIdRow.setOnClickListener { copyUserIdToClipboard() }
        binding.accountProfileSaveButton.setOnClickListener { saveProfile() }
        binding.accountProfileLogoutButton.setOnClickListener { confirmLogout() }
    }

    override fun onResume() {
        super.onResume()
        renderProfile()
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

    private fun renderProfile(resetDetails: Boolean = true) {
        val session = currentSessionOrFinish() ?: return
        val user = session.user
        if (resetDetails) {
            genderEdited = false
            birthdayEdited = false
            bioEdited = false
        }
        if (!genderEdited) draftGender = user.gender
        if (!birthdayEdited) draftBirthday = user.birthday
        if (!bioEdited) draftBio = user.bio
        renderProfileDetails()
        binding.accountProfileUsernameValue.text = user.username
        binding.accountProfileEmailValue.text = AccountContactFormatter.mask(user.email)
        binding.accountProfilePhoneValue.text = AccountContactFormatter.mask(user.phone)
        binding.accountProfileIdValue.text = user.id
        binding.accountProfileCreatedAtValue.text = formatDate(user.createdAt)
        binding.accountProfileLastLoginValue.text = formatDateTime(user.lastLoginAt)

        val avatarUrl = resolveAccountAvatarUrl(user)
        if (avatarUrl == null) {
            binding.accountProfileAvatar.setImageResource(R.drawable.ic_pm_icon)
        } else {
            binding.accountProfileAvatar.load(avatarUrl) {
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
                transformations(CircleCropTransformation())
            }
        }

        renderStats()
    }

    private fun renderStats() {
        val loveCount = loveManager.loveListFlow.value.size
        val playlists = playlistCollectionManager.playlistsFlow.value
        val localCount = playlists.count { it.type == CollectedPlaylistType.LOCAL }
        val collectedCount = playlists.size - localCount
        binding.accountProfileLoveCountValue.text =
            "${formatCount(loveCount)} ${getString(R.string.account_profile_unit_song)}"
        binding.accountProfileCollectedPlaylistsValue.text =
            "${formatCount(collectedCount)} ${getString(R.string.account_profile_unit_playlist)}"
        binding.accountProfileLocalPlaylistsValue.text =
            "${formatCount(localCount)} ${getString(R.string.account_profile_unit_playlist)}"
    }

    private fun formatCount(value: Int): String = String.format(Locale.US, "%,d", value)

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
        val userId = binding.accountProfileIdValue.text?.toString()?.trim().orEmpty()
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
        if (avatarUpdateJob?.isActive == true || !binding.accountProfileSaveButton.isEnabled) return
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
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_username) { view, _ ->
                val input = view.findViewById<TextInputEditText>(R.id.usernameInput)
                val initial = binding.accountProfileUsernameValue.text?.toString().orEmpty()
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
                binding.accountProfileUsernameValue.text = newName
                dialog.dismiss()
            }
            .show()
    }

    private fun showEditContactDialog(phone: Boolean) {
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
                    username = binding.accountProfileUsernameValue.text?.toString()?.trim().orEmpty(),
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
        val username = binding.accountProfileUsernameValue.text?.toString()?.trim().orEmpty()
        if (username.isBlank()) {
            PmMessage.warning(this@AccountProfileActivity, getString(R.string.account_profile_username_required))
            return
        }
        commitProfile(username = username, email = null, phone = null, code = null)
    }

    private fun renderProfileDetails() {
        binding.accountProfileGender.profileEditValue.setText(
            genderOptions[draftGender] ?: R.string.account_profile_not_specified,
        )
        binding.accountProfileBirthday.profileEditValue.text =
            draftBirthday ?: getString(R.string.account_profile_not_specified)
        binding.accountProfileBio.profileEditValue.text =
            draftBio ?: getString(R.string.account_profile_not_specified)
    }

    private fun showBioEditor() {
        if (!binding.accountProfileSaveButton.isEnabled) return
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_account_profile_edit_bio) { view, _ ->
                val input = view.findViewById<TextInputEditText>(R.id.bioInput)
                input.setText(draftBio.orEmpty())
                input.setSelection(input.length())
            }
            .setCancelButton()
            .setConfirmButton { dialog ->
                val input = dialog.findViewById<TextInputEditText>(R.id.bioInput)
                draftBio = input.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                bioEdited = true
                renderProfileDetails()
            }
            .show()
    }

    private fun showPasswordEditor() {
        if (!binding.accountProfileSaveButton.isEnabled || avatarUpdateJob?.isActive == true) return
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
        if (!binding.accountProfileSaveButton.isEnabled) return
        val options = genderOptions.keys.toList()
        val items = genderOptions.values.map { getString(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.account_profile_label_gender)
            .setSingleChoiceItems(items, options.indexOf(draftGender)) { dialog, index ->
                draftGender = options[index]
                genderEdited = true
                renderProfileDetails()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showBirthdayPicker() {
        if (!binding.accountProfileSaveButton.isEnabled) return
        val today = LocalDate.now(ZoneOffset.UTC)
        val date = draftBirthday?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: today.minusYears(20)
        val dialog = DatePickerDialog(this, { _, year, month, day ->
            draftBirthday = LocalDate.of(year, month + 1, day).toString()
            birthdayEdited = true
            renderProfileDetails()
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        dialog.datePicker.maxDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        dialog.setButton(DatePickerDialog.BUTTON_NEUTRAL, getString(R.string.account_profile_clear_birthday)) { _, _ ->
            draftBirthday = null
            birthdayEdited = true
            renderProfileDetails()
        }
        dialog.show()
    }

    private fun commitProfile(username: String, email: String?, phone: String?, code: String?) {
        if (!binding.accountProfileSaveButton.isEnabled || avatarUpdateJob?.isActive == true) return
        val session = currentSessionOrFinish() ?: return
        val generation = AccountSessionStore.libraryGeneration
        val profileFields = buildMap {
            if (genderEdited && draftGender != session.user.gender) put("gender", draftGender)
            if (birthdayEdited && draftBirthday != session.user.birthday) put("birthday", draftBirthday)
            if (bioEdited && draftBio != session.user.bio) put("bio", draftBio)
        }
        binding.accountProfileSaveButton.isEnabled = false
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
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
            }.onSuccess { result ->
                synchronized(AccountSessionStore.libraryBoundary) {
                    if (AccountSessionStore.libraryGeneration != generation || result.user.id != session.user.id) return@onSuccess
                    AccountSessionStore.save(this@AccountProfileActivity, result)
                }
                renderProfile()
                PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_save_success))
            }.onFailure {
                PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.account_profile_save_failed))
            }
            binding.accountProfileSaveButton.isEnabled = true
        }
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
        if (isFinishing || isDestroyed || avatarUpdateJob?.isActive == true || !binding.accountProfileSaveButton.isEnabled) return
        val accountGeneration = AccountSessionStore.libraryGeneration
        val session = currentSessionOrFinish() ?: return
        avatarUpdateJob = lifecycleScope.launch {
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
                        if (AccountSessionStore.libraryGeneration != accountGeneration || result.user.id != session.user.id) return@launch
                        AccountSessionStore.save(this@AccountProfileActivity, result)
                    }
                    renderProfile(resetDetails = false)
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ImageUploadController.ProcessingException) {
                PmMessage.error(this@AccountProfileActivity, error.message, durationMs = 4_000L)
                return@launch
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
        if (avatarUpdateJob?.isActive == true) return
        val session = currentSessionOrFinish() ?: return
        avatarUpdateJob = lifecycleScope.launch {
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
                AccountSessionStore.save(this@AccountProfileActivity, result)
            }.onSuccess {
                renderProfile(resetDetails = false)
                PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_avatar_restored))
            }.onFailure {
                PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.account_profile_avatar_restore_failed))
            }
        }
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
        private const val MAX_EXTERNAL_AVATAR_BYTES = 5L * 1024 * 1024
        private const val AVATAR_MAX_LONG_EDGE = 1024
        private const val AVATAR_UPLOAD_TIMEOUT_MS = 90_000L

        fun start(context: Context) {
            context.startActivity(Intent(context, AccountProfileActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
