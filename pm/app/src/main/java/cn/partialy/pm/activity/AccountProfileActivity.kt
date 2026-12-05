package cn.partialy.pm.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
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
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import okio.buffer
import okio.source

@AndroidEntryPoint
class AccountProfileActivity : BaseActivity() {
    private lateinit var binding: ActivityAccountProfileBinding
    private val avatarHttpClient = OkHttpClient()
    private var avatarUpdateJob: Job? = null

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

    private fun renderProfile() {
        val session = currentSessionOrFinish() ?: return
        val user = session.user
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

    private fun commitProfile(username: String, email: String?, phone: String?, code: String?) {
        val session = currentSessionOrFinish() ?: return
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
                    )
                }
            }.onSuccess { result ->
                AccountSessionStore.save(this@AccountProfileActivity, result)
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
            runInterruptible(Dispatchers.IO) { readPickedAvatar(uri) }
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

    private fun uploadAvatar(@StringRes failureMessage: Int, readAvatar: suspend () -> PickedAvatar) {
        if (isFinishing || isDestroyed || avatarUpdateJob?.isActive == true || !binding.accountProfileSaveButton.isEnabled) return
        val accountGeneration = AccountSessionStore.libraryGeneration
        val session = currentSessionOrFinish() ?: return
        avatarUpdateJob = lifecycleScope.launch {
            val loading = PmLoadingDialog.show(
                activity = this@AccountProfileActivity,
                message = getText(R.string.account_profile_avatar_uploading),
                timeoutMs = null,
                useBrandAnimation = true,
            )
            val failure = try {
                val result = withTimeoutOrNull(AVATAR_UPLOAD_TIMEOUT_MS) {
                    withContext(Dispatchers.IO) { uploadAvatarBytes(session.token, readAvatar()) }
                }
                if (result == null) {
                    getString(R.string.account_profile_avatar_upload_timeout)
                } else {
                    synchronized(AccountSessionStore.libraryBoundary) {
                        if (AccountSessionStore.libraryGeneration != accountGeneration || result.user.id != session.user.id) return@launch
                        AccountSessionStore.save(this@AccountProfileActivity, result)
                    }
                    renderProfile()
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                getString(failureMessage)
            } catch (error: Exception) {
                error.message?.takeIf { it.isNotBlank() } ?: getString(failureMessage)
            } finally {
                loading.dismiss()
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
                renderProfile()
                PmMessage.success(this@AccountProfileActivity, getString(R.string.account_profile_avatar_restored))
            }.onFailure {
                PmMessage.error(this@AccountProfileActivity, it.message ?: getString(R.string.account_profile_avatar_restore_failed))
            }
        }
    }

    private suspend fun uploadAvatarBytes(token: String, picked: PickedAvatar): AccountAuthResult {
        val uploadToken = configManager.requestAccountAvatarUploadToken(
            token = token,
            fileName = picked.fileName,
            fileSize = picked.bytes.size.toLong(),
            mimeType = picked.mimeType,
        )
        val request = storageUploadRequest(
            uploadToken.uploadUrl, uploadToken.method, uploadToken.headers, uploadToken.uploadToken,
            uploadToken.key, picked.fileName, picked.bytes.toRequestBody(picked.mimeType.toMediaTypeOrNull()),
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

    private fun readPickedAvatar(uri: Uri): PickedAvatar {
        val mimeType = contentResolver.getType(uri) ?: "image/jpeg"
        val fileName = normalizeAvatarFileName(queryDisplayName(uri), mimeType)
        val bytes = contentResolver.openInputStream(uri)?.source()?.buffer()?.use { readAvatarBytes(it) }
            ?: throw IllegalStateException("头像文件读取失败")
        require(bytes.isNotEmpty()) { "头像文件为空" }
        return PickedAvatar(fileName, mimeType, bytes)
    }

    private suspend fun downloadExternalAvatar(url: String): PickedAvatar? {
        val request = Request.Builder().url(url).build()
        return avatarHttpClient.newCall(request).awaitResult { response ->
            if (!response.isSuccessful) return@awaitResult null
            val rawMime = response.header("Content-Type").orEmpty()
            val mimeType = rawMime.substringBefore(';').trim().takeIf { it.startsWith("image/") }
                ?: "image/jpeg"
            val bytes = response.body?.source()?.let { readAvatarBytes(it) } ?: return@awaitResult null
            if (bytes.isEmpty()) return@awaitResult null
            val fileName = "external_avatar.${extensionForMime(mimeType)}"
            PickedAvatar(fileName, mimeType, bytes)
        }
    }

    private fun readAvatarBytes(source: BufferedSource): ByteArray {
        require(!source.request(MAX_AVATAR_BYTES + 1L)) { "头像文件不能超过 5MB" }
        return source.readByteArray()
    }

    private fun queryDisplayName(uri: Uri): String {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use ""
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun extensionForMime(mimeType: String): String =
        MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)?.takeIf { it.isNotBlank() } ?: "jpg"

    private fun normalizeAvatarFileName(rawName: String, mimeType: String): String {
        val cleanName = rawName.trim().ifBlank { "avatar" }
        val hasExtension = cleanName.substringAfterLast('.', "").isNotBlank()
        return if (hasExtension) cleanName else "$cleanName.${extensionForMime(mimeType)}"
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
                    syncManager.clearLocalSyncState()
                    AccountSessionStore.clear(this@AccountProfileActivity)
                }
                finish()
            }
        }
    }

    private data class PickedAvatar(
        val fileName: String,
        val mimeType: String,
        val bytes: ByteArray,
    )

    companion object {
        private const val MAX_AVATAR_BYTES = 5 * 1024 * 1024
        private const val AVATAR_UPLOAD_TIMEOUT_MS = 90_000L

        fun start(context: Context) {
            context.startActivity(Intent(context, AccountProfileActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
