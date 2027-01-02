package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.PmMessageFlow

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.withResumed
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityFeedbackRefreshedBinding
import cn.partialy.pm.databinding.IncludeFeedbackTypePickerBinding
import cn.partialy.pm.feedback.FeedbackFormRepository
import cn.partialy.pm.feedback.FeedbackRealtimeGuidePolicy
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.logging.upload.LogUploadRepository
import cn.partialy.pm.model.FeedbackFormConfigDto
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.imageeditor.PmImageEditorContract
import cn.partialy.pm.ui.imageeditor.PmImageEditorRequest
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.network.discovery.awaitResult
import cn.partialy.pm.network.crypto.SystemEncryptionInterceptor
import coil.load
import com.google.android.material.imageview.ShapeableImageView
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import cn.partialy.pm.network.storage.storageUploadRequest
import cn.partialy.pm.logging.network.diagnostic
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

@AndroidEntryPoint
class FeedbackFragment : SettingsPageFragment() {

    private var header: SettingsHeaderController? = null
    private var typePopup: PmAnchoredPopupHandle? = null
    private lateinit var views: FeedbackViews

    private class FeedbackViews(
        val typePicker: IncludeFeedbackTypePickerBinding,
        val descInputLayout: com.google.android.material.textfield.TextInputLayout,
        val descInput: com.google.android.material.textfield.TextInputEditText,
        val imagesHintText: android.widget.TextView,
        val imagesContainer: LinearLayout,
        val remarkInput: com.google.android.material.textfield.TextInputEditText,
        val attachLogsRow: View,
        val attachLogsSwitch: cn.partialy.pm.ui.widget.PmSwitch,
        val submitButton: android.widget.TextView,
    )

    @Inject
    lateinit var serviceDiscoveryManager: ServiceDiscoveryManager

    @Inject
    lateinit var encryptionInterceptor: SystemEncryptionInterceptor

    @Inject
    lateinit var formRepository: FeedbackFormRepository

    @Inject
    lateinit var logUploadRepository: LogUploadRepository

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    // 反馈提交只复用系统加密头和响应解密，账号凭证由下方显式附加。
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .diagnostic("feedback_api", settingsHost.applicationContext)
            .addInterceptor(encryptionInterceptor)
            .build()
    }
    private val storageClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val pickedImages = mutableListOf<Uri>()
    private var imageOwnerId: String? = null
    private var imageOwnerGeneration = 0L
    private var replacingImages = false
    private var selectedType: String = ""
    private var submitting: Boolean = false
    private var config: FeedbackFormConfigDto = FeedbackFormRepository.DEFAULT_CONFIG
    private var pendingOpenHistoryAfterLogin: Boolean = false
    private var realtimeGuideDialog: android.app.Dialog? = null
    private var realtimeGuideHandled: Boolean = false

    private val imageEditorLauncher = registerForActivityResult(PmImageEditorContract()) { result ->
        if (result == null || !isImageOwnerCurrent()) return@registerForActivityResult
        val outputUris = result.items.map { it.outputUri }
        if (replacingImages) {
            // 编辑期间配置上限可能下调，只替换仍在表单里的位置。
            outputUris.take(pickedImages.size).forEachIndexed { index, uri -> pickedImages[index] = uri }
        } else {
            val remaining = (config.maxImages - pickedImages.size).coerceAtLeast(0)
            if (outputUris.size > remaining) showImageLimit()
            pickedImages.addAll(outputUris.take(remaining))
        }
        renderImagePreviews()
    }

    private val pickImagesLauncher =
        registerForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK_IMAGES),
        ) { uris ->
            if (uris.isNullOrEmpty() || !isImageOwnerCurrent()) return@registerForActivityResult
            val remaining = config.maxImages - pickedImages.size
            if (uris.size > remaining) showImageLimit()
            if (remaining <= 0) {
                return@registerForActivityResult
            }
            openImageEditor(uris.take(remaining), initialIndex = 0, replaceExisting = false)
        }

    private val loginLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (!AccountSessionStore.read(settingsHost).loggedIn) {
                closePage()
                return@registerForActivityResult
            }
            if (pendingOpenHistoryAfterLogin) {
                pendingOpenHistoryAfterLogin = false
                FeedbackHistoryFragment.start(settingsHost)
                return@registerForActivityResult
            }
            refreshConfigAsync()
            maybeShowRealtimeGuideAsync()
        }

    override fun createPage(savedInstanceState: Bundle?) {
        val rb = ActivityFeedbackRefreshedBinding.inflate(layoutInflater)
        setPageContentView(rb.root)
        super.createPage(savedInstanceState)
        header = SettingsHeaderController(
            activity = settingsHost,
            root = rb.root,
            scroll = rb.feedbackScrollView,
            protectIme = true,
            statusSpacer = rb.feedbackStatusBarSpacer,
        )
        rb.toolbar.setNavigationOnClickListener { closePage() }
        rb.feedbackHistoryButton.setOnClickListener { openHistory() }
        views = FeedbackViews(
            typePicker = rb.feedbackTypePicker,
            descInputLayout = rb.feedbackDescInputLayout,
            descInput = rb.feedbackDescInput,
            imagesHintText = rb.feedbackImagesHintText,
            imagesContainer = rb.feedbackImagesContainer,
            remarkInput = rb.feedbackRemarkInput,
            attachLogsRow = rb.feedbackAttachLogsRow,
            attachLogsSwitch = rb.feedbackAttachLogsSwitch,
            submitButton = rb.feedbackSubmitButton,
        )
        views.attachLogsRow.setOnClickListener { views.attachLogsSwitch.toggle() }

        views.typePicker.feedbackTypeSelector.setOnClickListener { openTypePicker() }
        views.remarkInput.setOnTouchListener { input, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                (input.canScrollVertically(-1) || input.canScrollVertically(1))
            ) {
                input.parent?.requestDisallowInterceptTouchEvent(true)
            }
            false
        }

        config = formRepository.current()
        selectedType = savedInstanceState?.getString(STATE_FEEDBACK_TYPE).orEmpty()
        imageOwnerId = savedInstanceState?.getString(STATE_IMAGE_OWNER)
        imageOwnerGeneration = savedInstanceState?.getLong(STATE_IMAGE_GENERATION) ?: 0L
        replacingImages = savedInstanceState?.getBoolean(STATE_REPLACING_IMAGES) ?: false
        realtimeGuideHandled = savedInstanceState?.getBoolean(STATE_REALTIME_GUIDE_HANDLED) ?: false
        savedInstanceState?.getStringArrayList(STATE_PICKED_IMAGES)?.mapTo(pickedImages, Uri::parse)
        applyConfig(config)
        renderImagePreviews()

        views.submitButton.setOnClickListener { onSubmitClicked() }

        if (isLoggedIn()) {
            refreshConfigAsync()
            maybeShowRealtimeGuideAsync()
        } else {
            requestLogin()
        }
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
        discardStaleImages()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_FEEDBACK_TYPE, selectedType)
        outState.putString(STATE_IMAGE_OWNER, imageOwnerId)
        outState.putLong(STATE_IMAGE_GENERATION, imageOwnerGeneration)
        outState.putBoolean(STATE_REPLACING_IMAGES, replacingImages)
        outState.putBoolean(STATE_REALTIME_GUIDE_HANDLED, realtimeGuideHandled)
        outState.putStringArrayList(STATE_PICKED_IMAGES, ArrayList(pickedImages.map(Uri::toString)))
    }

    override fun onDestroyView() {
        realtimeGuideDialog?.dismiss()
        realtimeGuideDialog = null
        typePopup?.dismissImmediate()
        header?.release()
        super.onDestroyView()
    }

    private fun maybeShowRealtimeGuideAsync() {
        if (realtimeGuideHandled || configManager.isLocalMode() || SettingsPrefs.isFeedbackRealtimeGuideDismissed(settingsHost)) {
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            var snap = imSessionCoordinator.unreadState.value
            if (!snap.available) {
                withContext(Dispatchers.IO) { runCatching { imSessionCoordinator.refreshConfig() } }
                snap = imSessionCoordinator.unreadState.value
            }
            val shouldShow = FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = isLoggedIn(),
                isLocalMode = configManager.isLocalMode(),
                dismissedPermanently = SettingsPrefs.isFeedbackRealtimeGuideDismissed(settingsHost),
                shownInSession = realtimeGuideHandled,
                imEnabled = snap.enabled,
                hasValidAuthor = snap.hasValidAuthor,
                isAuthorRole = snap.isAuthorRole,
            )
            if (!shouldShow) return@launch
            lifecycle.withResumed {
                showRealtimeGuideDialog()
            }
        }
    }

    private fun showRealtimeGuideDialog() {
        if (realtimeGuideHandled || settingsHost.isFinishing || settingsHost.isDestroyed) return
        if (SettingsPrefs.isFeedbackRealtimeGuideDismissed(settingsHost)) return
        realtimeGuideHandled = true
        val content = layoutInflater.inflate(R.layout.dialog_feedback_realtime_guide, null, false)
        val dontShowCheckBox =
            content.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(
                R.id.feedbackGuideDontShowCheckBox,
            )
        dontShowCheckBox.isChecked = false
        val persistDontShowIfChecked = {
            if (dontShowCheckBox.isChecked) {
                SettingsPrefs.setFeedbackRealtimeGuideDismissed(settingsHost, true)
            }
        }
        val dialog = PmSlotDialog.Builder(settingsHost)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<android.widget.TextView>(R.id.dialogTitleText)
                    .setText(R.string.feedback_realtime_guide_title)
            }
            .setContentView(content)
            .setCancelable(true)
            .setCancelButton(getString(R.string.cancel)) {
                persistDontShowIfChecked()
            }
            .setConfirmButton(getString(R.string.feedback_realtime_guide_go_now)) {
                persistDontShowIfChecked()
                ImConversationListActivity.start(
                    context = settingsHost,
                    preferDrawer = settingsHost.isHostInActivityDrawer(),
                    autoOpenAuthorChat = true,
                )
                closePage()
            }
            .show()
        dialog.setOnCancelListener {
            persistDontShowIfChecked()
        }
        dialog.setOnDismissListener {
            if (realtimeGuideDialog === dialog) {
                realtimeGuideDialog = null
            }
        }
        realtimeGuideDialog = dialog
    }

    /** 记录页与提交都要求登录，未登录先跳登录，取消则返回上一页 */
    private fun requestLogin() {
        pendingOpenHistoryAfterLogin = false
        PmMessage.info(settingsHost, getString(R.string.feedback_login_required_submit))
        launchLogin()
    }

    private fun openHistory() {
        if (!isLoggedIn()) {
            pendingOpenHistoryAfterLogin = true
            launchLogin()
            return
        }
        FeedbackHistoryFragment.start(settingsHost)
    }

    private fun launchLogin() {
        AppActivityTransitions.launchDrawerPage(settingsHost, loginLauncher, LoginActivity.createIntent(settingsHost))
    }

    private fun isLoggedIn(): Boolean = AccountSessionStore.read(settingsHost).loggedIn

    private fun refreshConfigAsync() {
        viewLifecycleOwner.lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) { runCatching { formRepository.refresh() }.getOrNull() }
            if (latest != null && !settingsHost.isFinishing && !settingsHost.isDestroyed) {
                applyConfig(latest)
                renderImagePreviews()
            }
        }
    }

    private fun applyConfig(value: FeedbackFormConfigDto) {
        if (config.types != value.types) typePopup?.dismissImmediate()
        config = value
        val typeOptions = value.types.orEmpty()
        if (typeOptions.none { it.value == selectedType }) {
            selectedType = typeOptions.firstOrNull()?.value.orEmpty()
        }
        renderTypeSelector()

        views.descInputLayout.counterMaxLength = value.maxDescriptionLength
        views.descInput.filters = arrayOf(InputFilter.LengthFilter(value.maxDescriptionLength))
        views.imagesHintText.text =
            getString(R.string.feedback_images_hint_format, value.maxImages)

        // 配置上限变小后丢弃超出的已选图片，避免提交时才报错
        if (pickedImages.size > value.maxImages) {
            pickedImages.subList(value.maxImages, pickedImages.size).clear()
        }
    }

    private fun renderTypeSelector() {
        val option = config.types.orEmpty().firstOrNull { it.value == selectedType }
        val picker = views.typePicker
        picker.feedbackTypeValueText.text = option?.label?.takeIf { it.isNotBlank() }
            ?: getString(R.string.feedback_type_placeholder)
        val hint = option?.hint?.trim().orEmpty()
        picker.feedbackTypeHintText.text = hint
        picker.feedbackTypeHintText.isVisible = hint.isNotEmpty()
    }

    private fun openTypePicker() {
        val options = config.types.orEmpty()
        if (options.isEmpty()) return
        val picker = views.typePicker
        val anchor = picker.feedbackTypeSelector
        typePopup = PmAnchoredSelect.show(
            anchor = anchor,
            options = options.map { PmAnchoredSelectOption(it.value, it.label) },
            selectedValue = selectedType,
            arrowView = picker.feedbackTypeArrow,
            minWidthDp = 120,
            topOffsetDp = (anchor.height / resources.displayMetrics.density).toInt() + 4,
        ) { picked ->
            selectedType = picked
            renderTypeSelector()
        }
    }

    private fun isImageOwnerCurrent(): Boolean {
        val session = AccountSessionStore.read(settingsHost)
        return session.loggedIn && session.user.id == imageOwnerId &&
            AccountSessionStore.libraryGeneration == imageOwnerGeneration
    }

    private fun discardStaleImages(): Boolean {
        if (imageOwnerId == null || isImageOwnerCurrent()) return false
        val hadImages = pickedImages.isNotEmpty()
        imageOwnerId = null
        pickedImages.clear()
        if (hadImages) {
            renderImagePreviews()
            PmMessage.warning(settingsHost, R.string.feedback_images_account_changed)
        }
        return hadImages
    }

    private fun showImageLimit() {
        PmMessage.warning(settingsHost, getString(R.string.feedback_image_count_exceeded, config.maxImages))
    }

    private fun openImageEditor(uris: List<Uri>, initialIndex: Int, replaceExisting: Boolean) {
        replacingImages = replaceExisting
        imageEditorLauncher.launch(PmImageEditorRequest(
            uris = uris,
            initialIndex = initialIndex,
            validateUploadSources = true,
        ))
    }

    private fun renderImagePreviews() {
        val container = views.imagesContainer
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val size = (76 * density + 0.5f).toInt()
        val gap = (10 * density + 0.5f).toInt()

        pickedImages.forEachIndexed { index, uri ->
            val frame = FrameLayout(settingsHost).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (index > 0) marginStart = gap
                }
                background = ContextCompat.getDrawable(settingsHost, R.drawable.bg_feedback_image_preview)
                clipToOutline = true
            }
            val image = ShapeableImageView(settingsHost).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
                    .setAllCornerSizes(16 * density)
                    .build()
                scaleType = ImageView.ScaleType.CENTER_CROP
                load(uri)
                contentDescription = getString(R.string.feedback_edit_image, index + 1)
                setOnClickListener {
                    if (!submitting && !discardStaleImages() && index in pickedImages.indices) {
                        openImageEditor(pickedImages.toList(), index, replaceExisting = true)
                    }
                }
            }
            val deleteSize = (22 * density + 0.5f).toInt()
            val delete = ImageButton(settingsHost).apply {
                layoutParams = FrameLayout.LayoutParams(deleteSize, deleteSize).apply {
                    gravity = android.view.Gravity.TOP or android.view.Gravity.END
                    topMargin = (4 * density + 0.5f).toInt()
                    marginEnd = (4 * density + 0.5f).toInt()
                }
                setBackgroundResource(R.drawable.bg_feedback_image_delete)
                setImageResource(R.drawable.ic_close_24dp)
                setPadding(
                    (4 * density + 0.5f).toInt(),
                    (4 * density + 0.5f).toInt(),
                    (4 * density + 0.5f).toInt(),
                    (4 * density + 0.5f).toInt(),
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.feedback_image_delete)
                setColorFilter(android.graphics.Color.WHITE)
                setOnClickListener {
                    if (submitting) return@setOnClickListener
                    pickedImages.removeAt(index)
                    renderImagePreviews()
                }
            }
            frame.addView(image)
            frame.addView(delete)
            container.addView(frame)
        }

        if (pickedImages.size < config.maxImages) {
            val pickBtn = LinearLayout(settingsHost).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (pickedImages.isNotEmpty()) marginStart = gap
                }
                background = ContextCompat.getDrawable(settingsHost, R.drawable.bg_feedback_pick_button)
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.feedback_pick_image)
                setOnClickListener {
                    if (submitting || discardStaleImages()) return@setOnClickListener
                    val session = AccountSessionStore.read(settingsHost)
                    if (!session.loggedIn) {
                        requestLogin()
                        return@setOnClickListener
                    }
                    imageOwnerId = session.user.id
                    imageOwnerGeneration = AccountSessionStore.libraryGeneration
                    pickImagesLauncher.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                }
            }
            val iconSize = (22 * density + 0.5f).toInt()
            val icon = ImageView(settingsHost).apply {
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                setImageResource(R.drawable.ic_add_24)
                setColorFilter(
                    ContextCompat.getColor(settingsHost, R.color.feedback_pick_button_icon),
                )
            }
            val label = android.widget.TextView(settingsHost).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (4 * density + 0.5f).toInt() }
                text = getString(R.string.feedback_section_images)
                textSize = 10f
                setTextColor(
                    ContextCompat.getColor(settingsHost, R.color.feedback_pick_button_icon),
                )
            }
            pickBtn.addView(icon)
            pickBtn.addView(label)
            container.addView(pickBtn)
        }
    }

    private fun onSubmitClicked() {
        if (submitting || discardStaleImages()) return
        val accountGeneration = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(settingsHost)
        if (!session.loggedIn) {
            requestLogin()
            return
        }
        if (selectedType.isBlank()) {
            PmMessage.warning(settingsHost, getString(R.string.feedback_type_required))
            return
        }
        val desc = views.descInput.text?.toString()?.trim().orEmpty()
        if (desc.isBlank()) {
            PmMessage.warning(settingsHost, getString(R.string.feedback_desc_required))
            views.descInput.requestFocus()
            return
        }
        if (desc.length > config.maxDescriptionLength) {
            PmMessage.warning(settingsHost, getString(R.string.feedback_desc_too_long, config.maxDescriptionLength))
            return
        }
        val remark = views.remarkInput.text?.toString()?.trim().orEmpty()
        if (remark.length > REMARK_MAX_LENGTH) {
            PmMessage.warning(settingsHost, getString(R.string.feedback_remark_too_long, REMARK_MAX_LENGTH))
            return
        }
        submitFeedback(session.user.id, accountGeneration, desc, remark)
    }

    private fun submitFeedback(accountId: String, accountGeneration: Long, description: String, remark: String) {
        submitting = true
        views.submitButton.isEnabled = false
        views.submitButton.alpha = 0.7f

        val typeForUpload = selectedType
        val attachLogs = views.attachLogsSwitch.isChecked
        val images = pickedImages.toList()
        val maxImageBytes = config.maxImageBytes.toLong()

        viewLifecycleOwner.lifecycleScope.launch {
            val response = try {
                val diagnosticBatchId = if (attachLogs) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            logUploadRepository.uploadBatch(triggerMode = "manual", maxEvents = 50)?.batchId
                        }.getOrNull()
                    }
                } else {
                    null
                }
                val device = buildDeviceMetaJson(diagnosticBatchId)
                val submit: suspend (List<ImageUploadController.PreparedImage>) -> FeedbackSubmitResponse = { prepared ->
                    uploadFeedback(
                        accountId = accountId,
                        accountGeneration = accountGeneration,
                        type = typeForUpload,
                        description = description,
                        remark = remark,
                        device = device,
                        images = prepared,
                    )
                }
                if (images.isEmpty()) {
                    withContext(Dispatchers.IO) { submit(emptyList()) }
                } else {
                    ImageUploadController.upload(
                        activity = settingsHost,
                        prepare = { prepareImages(images, maxImageBytes) },
                        uploadPrepared = submit,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ImageUploadController.ProcessingException) {
                PmMessage.error(settingsHost, error.message, durationMs = 4_000L)
                return@launch
            } catch (_: FeedbackImageTooLargeException) {
                PmMessage.warning(
                    settingsHost,
                    getString(R.string.feedback_image_too_large, formatBytes(maxImageBytes)),
                )
                return@launch
            } catch (_: Exception) {
                PmMessage.error(settingsHost, getString(R.string.feedback_network_error))
                return@launch
            } finally {
                submitting = false
                views.submitButton.isEnabled = true
                views.submitButton.alpha = 1f
            }
            if (response.success) {
                submitting = true
                views.submitButton.isEnabled = false
                PmMessageFlow.showSuccessThenNavigate(
                    this@FeedbackFragment,
                    response.msg ?: getString(R.string.feedback_submitted),
                ) { closePage() }
            } else {
                if (response.status == 400) {
                    // 配置可能已被后台调整，刷新后保留草稿以便重试。
                    refreshConfigAsync()
                }
                PmMessage.error(settingsHost, response.msg ?: getString(R.string.feedback_submit_failed))
            }
        }
    }

    private suspend fun prepareImages(images: List<Uri>, maxImageBytes: Long): List<ImageUploadController.PreparedImage> =
        ImageUploadController.prepareBatch(
            context = settingsHost,
            items = images.mapIndexed { index, uri ->
                val source: suspend () -> ImageDecoder.Source = {
                    ImageUploadController.sourceFromUriAsync(settingsHost, uri)
                }
                "image_${index + 1}" to source
            },
            policy = ImageUploadController.Policy.FEEDBACK,
            maxBytes = maxImageBytes,
        ).also { prepared ->
            if (prepared.any { it.bytes.size > maxImageBytes }) throw FeedbackImageTooLargeException()
        }

    private suspend fun uploadFeedback(
        accountId: String,
        accountGeneration: Long,
        type: String,
        description: String,
        remark: String,
        device: String,
        images: List<ImageUploadController.PreparedImage>,
    ): FeedbackSubmitResponse {
        fun accountChanged() = AccountSessionStore.libraryGeneration != accountGeneration
        val sessionChanged = FeedbackSubmitResponse(false, getString(R.string.feedback_login_required_submit), 401)
        val session = AccountSessionStore.read(settingsHost)
        if (accountChanged() || !session.loggedIn || session.user.id != accountId) return sessionChanged
        val jsonType = "application/json".toMediaTypeOrNull()
        val sessionIds = JSONArray()
        images.forEach { image ->
            if (accountChanged()) return sessionChanged
            val fileDetails = JSONObject().put("fileSize", image.bytes.size).put("mimeType", image.mimeType)
            val ticketRequest = Request.Builder()
                .url(serviceDiscoveryManager.resolveApiUrl("/api/feedback/uploads"))
                .header("Authorization", "Bearer ${session.token}")
                .post(fileDetails.toString().toRequestBody(jsonType))
                .build()
            val ticket = httpClient.newCall(ticketRequest).awaitResult { response ->
                val json = JSONObject(response.body?.string().orEmpty())
                check(response.isSuccessful && json.optBoolean("success")) { json.optString("msg", "申请反馈图片凭证失败") }
                json.getJSONObject("data")
            }
            if (accountChanged()) return sessionChanged
            val rawHeaders = ticket.optJSONObject("headers")
            val headers = rawHeaders?.keys()?.asSequence()?.associateWith { rawHeaders.getString(it) }
            val method = ticket.optString("method").ifBlank { null }
            val storageRequest = storageUploadRequest(
                ticket.getString("uploadUrl"), method, headers, ticket.optString("uploadToken"),
                ticket.getString("key"), image.fileName,
                image.bytes.toRequestBody((headers?.get("Content-Type") ?: image.mimeType).toMediaTypeOrNull()),
            )
            storageClient.newCall(storageRequest).awaitResult { response ->
                check(response.isSuccessful || (method == "PUT" && response.code == 412)) { "反馈图片上传失败：HTTP ${response.code}" }
            }
            sessionIds.put(ticket.getString("sessionId"))
        }
        if (accountChanged()) return sessionChanged
        val payload = JSONObject().put("feedback_type", type).put("description", description)
            .put("device", device).put("remark", remark).put("imageSessionIds", sessionIds)
        val requestBuilder = Request.Builder()
            .url(serviceDiscoveryManager.resolveApiUrl("/api/feedback/v3"))
            .header("Authorization", "Bearer ${session.token}")
            .post(payload.toString().toRequestBody(jsonType))
        val deviceToken = ServerDevicePrefs.getMessageToken(settingsHost)
        if (deviceToken.isNotBlank()) {
            requestBuilder.header("x-pm-device-token", deviceToken)
        }
        return httpClient.newCall(requestBuilder.build()).awaitResult { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: throw IllegalStateException("响应解析失败")
            FeedbackSubmitResponse(
                success = json.optBoolean("success", false),
                msg = json.optString("msg").takeIf { it.isNotBlank() },
                status = response.code,
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb == mb.toLong().toDouble()) "${mb.toLong()}MB" else String.format(java.util.Locale.US, "%.1fMB", mb)
    }

    private fun buildDeviceMetaJson(diagnosticBatchId: String? = null): String {
        return runCatching {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                settingsHost.packageManager.getPackageInfo(
                    settingsHost.packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                settingsHost.packageManager.getPackageInfo(settingsHost.packageName, 0)
            }
            val vc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            JSONObject().apply {
                put("manufacturer", Build.MANUFACTURER ?: "")
                put("brand", Build.BRAND ?: "")
                put("model", Build.MODEL ?: "")
                put("device", Build.DEVICE ?: "")
                put("product", Build.PRODUCT ?: "")
                put("display", Build.DISPLAY ?: "")
                put("sdkInt", Build.VERSION.SDK_INT)
                put("release", Build.VERSION.RELEASE ?: "")
                put("versionName", pi.versionName ?: "")
                put("versionCode", vc)
                put("packageName", settingsHost.packageName ?: "")
                put("serverDeviceId", ServerDevicePrefs.getDeviceId(settingsHost))
                if (!diagnosticBatchId.isNullOrBlank()) {
                    put("diagnosticBatchId", diagnosticBatchId)
                }
            }.toString()
        }.getOrDefault("{}")
    }

    private data class FeedbackSubmitResponse(
        val success: Boolean,
        val msg: String?,
        val status: Int,
    )

    private class FeedbackImageTooLargeException : Exception()

    companion object {
        private const val MAX_PICK_IMAGES = 10
        private const val REMARK_MAX_LENGTH = 500
        private const val STATE_FEEDBACK_TYPE = "feedback.type"
        private const val STATE_PICKED_IMAGES = "feedback.images"
        private const val STATE_IMAGE_OWNER = "feedback.imagesOwner"
        private const val STATE_IMAGE_GENERATION = "feedback.imagesGeneration"
        private const val STATE_REPLACING_IMAGES = "feedback.replacingImages"
        private const val STATE_REALTIME_GUIDE_HANDLED = "feedback.realtimeGuideHandled"

        fun start(context: Context) {
            val intent = SettingsActivity.pageIntent(context, FeedbackFragment::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
