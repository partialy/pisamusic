package cn.partialy.pm.ui.credentialcontribution

import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.BottomSheetContributionAuthBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.bindEditorActions
import cn.partialy.pm.ui.dialog.configureSmsLoginSheet
import cn.partialy.pm.ui.dialog.hideKeyboard
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Reuses the existing authorization state machine; the sheet owns only presentation and polling. */
internal class ContributionAuthBottomSheet(
    private val activity: AppCompatActivity,
    private val model: CredentialContributionViewModel,
    source: String? = null,
    private val updateCredentialId: String? = null,
    private val onClosed: (Boolean) -> Unit = {},
) {
    private val dialog = PmBottomSheet.createDialog(activity)
    private val binding = BottomSheetContributionAuthBinding.inflate(dialog.layoutInflater)
    private val smsFields = binding.smsFields
    private val verifySms = binding.smsAction.verifySms
    private val scope = CoroutineScope(SupervisorJob(activity.lifecycleScope.coroutineContext[Job]) + Dispatchers.Main.immediate)
    private var pendingSource = source
    private var qrKeyOrImage: String? = null
    private var promptedSessionId: String? = null
    private var qrUrlData: String? = null
    private var qrImageData: String? = null
    private var qrBitmap: Bitmap? = null
    private var saving = false
    private var lastSource: String? = null
    private var lastLoginMode: String? = null
    private var lastSmsCooldownUntil = 0L
    private var closed = false
    private var completed = false
    private var renderedConsentVersion: String? = null
    private var pickerDialog: BottomSheetDialog? = null
    private var lastPickerSessionKey: String? = null
    private val accountGeneration = AccountSessionStore.libraryGeneration
    private val accountListener: () -> Unit = { activity.runOnUiThread { if (AccountSessionStore.libraryGeneration != accountGeneration) dismiss() } }

    private fun getString(id: Int) = activity.getString(id)

    fun show() {
        configureSmsLoginSheet(dialog, binding.root)
        dialog.setOnDismissListener {
            if (!closed) {
                closed = true
                pickerDialog?.dismiss()
                pickerDialog = null
                AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
                scope.cancel()
                clearQrBitmap()
                model.leave()
                onClosed(completed)
            }
        }
        binding.loginModeGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.sourceGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.methodGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.loginModeGroup.autoSelect = false
        binding.sourceGroup.autoSelect = false
        binding.methodGroup.autoSelect = false
        binding.loginModeGroup.onItemSelected = { item ->
            pickerDialog?.dismiss()
            pickerDialog = null
            lastPickerSessionKey = null
            model.chooseLoginMode(item.id)
        }
        binding.sourceGroup.onItemSelected = { item ->
            val s = model.state.value
            val cap = s.capabilities?.sources?.firstOrNull { it.source == item.id }
            if (cap != null) {
                if (s.loginMode == "local" && cap.clientLogin && cap.clientMethods.isNotEmpty()) {
                    model.choose(item.id, s.method)
                } else if (s.loginMode == "remote" && (cap.qr || cap.sms)) {
                    model.choose(item.id, if (cap.qr) "qr" else "sms")
                }
            }
        }
        binding.methodGroup.onItemSelected = { item -> model.choose(model.state.value.source, item.id) }
        binding.primaryButton.setOnClickListener {
            val state = model.state.value
            val session = state.session
            when {
                state.loginRequired -> { dismiss(); LoginActivity.start(activity) }
                state.capabilities == null -> model.load()
                session?.state == "DEVICE_REGISTRATION_FAILED" -> model.retryDeviceRegistration()
                session?.state == "SUBMISSION_FAILED" -> model.retrySubmit()
                hasActiveQr() && (session?.expiresAt ?: 0) > System.currentTimeMillis() -> saveQr()
                else -> startWithConsent(allowConsent = true)
            }
        }
        binding.refreshButton.setOnClickListener { startWithConsent(allowConsent = false) }
        smsFields.bindEditorActions(verifySms)
        verifySms.setText(R.string.contribution_verify_sms)
        smsFields.sendSms.setOnClickListener {
            val phone = smsFields.phoneInput.text?.toString()?.trim().orEmpty()
            if (!phone.matches(Regex("1\\d{10}"))) PmMessage.warning(activity, "请输入有效手机号")
            else model.send(phone)
        }
        verifySms.setOnClickListener {
            val code = smsFields.codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("\\d{4,8}"))) PmMessage.warning(activity, "请输入有效验证码")
            else {
                smsFields.hideKeyboard()
                lastPickerSessionKey = null
                model.verify(code)
                if (model.state.value.loginMode != "local") {
                    smsFields.codeInput.text?.clear()
                }
            }
        }
        AccountSessionStore.onLibraryAccountChanged(accountListener)
        model.load(force = true)
        scope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.state.collect { state ->
                        val target = pendingSource
                        if (target != null && state.capabilities != null && !state.busy) {
                            pendingSource = null
                            model.prepareUpdate(target, updateCredentialId)
                        }
                        val current = model.state.value
                        if (current.session?.state == "COMPLETED") completed = true
                        render(current)
                    }
                }
                launch {
                    var tick = 0
                    while (true) {
                        renderTimer()
                        if (tick++ % 2 == 0) model.pollOnce()
                        delay(1000)
                    }
                }
            }
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    fun dismiss() = dialog.dismiss()

    private fun hasActiveQr(): Boolean = qrBitmap != null && (!qrImageData.isNullOrBlank() || !qrUrlData.isNullOrBlank())

    private fun clearQrBitmap() {
        binding.qrImage.setImageDrawable(null)
        qrBitmap?.recycle()
        qrBitmap = null
        qrKeyOrImage = null
        qrImageData = null
        qrUrlData = null
    }

    private fun startWithConsent(allowConsent: Boolean) {
        val state = model.state.value
        val caps = state.capabilities ?: return
        if (!state.consentAccepted) {
            if (!allowConsent || renderedConsentVersion != caps.consentVersion) return
            model.acceptConsent(caps.consentVersion)
        }
        model.start()
    }

    private fun showAccountPickerIfNeeded(sessionId: String, candidates: List<SmsAccountCandidate>) {
        if (candidates.isEmpty()) return
        val key = "$sessionId:${candidates.joinToString(",") { it.userid }}"
        if (lastPickerSessionKey == key || pickerDialog?.isShowing == true) return
        lastPickerSessionKey = key
        pickerDialog = ContributionSmsAccountPickerSheet.show(
            activity = activity,
            candidates = candidates,
            onSelected = { uid ->
                pickerDialog = null
                model.selectSmsAccount(uid)
            },
            onDismiss = {
                pickerDialog = null
            },
        )
    }

    private fun render(s: ContributionLoginUiState) {
        val cap = s.capabilities?.sources.orEmpty().associateBy { it.source }
        val selected = cap[s.source]
        val isLocalMode = s.loginMode == "local"
        val isLocalSourceSupported = selected?.let { it.clientLogin && it.clientMethods.isNotEmpty() } == true
        val localMethods = selected?.clientMethods.orEmpty()
        val anyLocalOpen = cap.values.any { it.clientLogin && it.clientMethods.isNotEmpty() }
        val anyRemoteOpen = cap.values.any { it.qr || it.sms }

        binding.loginModeGroup.submitItems(
            listOf(
                PmSegmentItem("local", getString(R.string.contribution_mode_local), !s.busy),
                PmSegmentItem("remote", getString(R.string.contribution_mode_remote), !s.busy),
            ),
            s.loginMode,
        )

        val methodAvailable = if (isLocalMode) {
            isLocalSourceSupported && s.method in localMethods
        } else {
            if (s.method == "sms") selected?.sms == true else selected?.qr == true
        }

        binding.sourceGroup.submitItems(
            FireflySourceSegments.items { id ->
                !s.busy && if (isLocalMode) {
                    cap[id]?.let { it.clientLogin && it.clientMethods.isNotEmpty() } == true
                } else {
                    cap[id]?.let { it.qr || it.sms } == true
                }
            },
            s.source,
        )

        val showMethodGroup = if (isLocalMode) (isLocalSourceSupported && "sms" in localMethods) else selected?.sms == true
        binding.methodGroup.isVisible = showMethodGroup
        binding.methodGroup.submitItems(
            listOf(
                PmSegmentItem(
                    "qr",
                    getString(R.string.contribution_qr),
                    !s.busy && if (isLocalMode) (isLocalSourceSupported && "qr" in localMethods) else selected?.qr == true,
                ),
                PmSegmentItem(
                    "sms",
                    getString(R.string.contribution_sms),
                    !s.busy && if (isLocalMode) (isLocalSourceSupported && "sms" in localMethods) else selected?.sms == true,
                ),
            ),
            s.method,
        )

        if (lastSource != s.source || lastLoginMode != s.loginMode) {
            smsFields.hideKeyboard()
            smsFields.phoneInput.text?.clear()
            smsFields.codeInput.text?.clear()
            lastSmsCooldownUntil = 0L
            pickerDialog?.dismiss()
            pickerDialog = null
            lastPickerSessionKey = null
            lastSource = s.source
            lastLoginMode = s.loginMode
        }

        val session = s.session
        val state = session?.state
        val expired = (session?.expiresAt ?: Long.MAX_VALUE) <= System.currentTimeMillis() &&
            state in setOf("WAIT_SCAN", "WAIT_CONFIRM", "SMS_SENT", "READY", "SELECT_ACCOUNT")
        val validQrImage = session?.qrImage?.takeIf { !expired && state in setOf("WAIT_SCAN", "WAIT_CONFIRM") }
        val validQrUrl = session?.qrUrl?.takeIf { !expired && state in setOf("WAIT_SCAN", "WAIT_CONFIRM") }
        val qrRenderKey = validQrImage ?: validQrUrl

        if (qrRenderKey != qrKeyOrImage) {
            clearQrBitmap()
            if (qrRenderKey != null) {
                runCatching { ContributionQrAlbumSaver.decodeOrGenerate(validQrImage, validQrUrl) }
                    .onSuccess {
                        qrBitmap = it
                        qrKeyOrImage = qrRenderKey
                        qrImageData = validQrImage
                        qrUrlData = validQrUrl
                        binding.qrImage.setImageBitmap(it)
                    }
            }
        }

        if (state == "SELECT_ACCOUNT" && !expired && session.smsCandidates.isNotEmpty()) {
            showAccountPickerIfNeeded(session.sessionId, session.smsCandidates)
        } else if (state != "SELECT_ACCOUNT") {
            pickerDialog?.dismiss()
            pickerDialog = null
        }

        binding.qrFrame.isVisible = hasActiveQr()
        binding.loadingView.isVisible = s.busy || state in setOf("CREATING_QR", "VALIDATING", "AUTHORIZED", "REGISTERING_DEVICE", "SUBMITTING")
        val showSms = s.method == "sms" && !expired && state in setOf("READY", "SMS_SENT", "SELECT_ACCOUNT")
        if (!showSms && smsFields.root.isVisible) smsFields.hideKeyboard()
        smsFields.root.isVisible = showSms
        smsFields.phoneInput.isEnabled = showSms && !s.busy
        smsFields.codeInput.isEnabled = showSms && !s.busy
        verifySms.isVisible = showSms
        verifySms.isEnabled = state in setOf("SMS_SENT", "SELECT_ACCOUNT") && !s.busy
        verifySms.alpha = if (verifySms.isEnabled) 1f else 0.5f
        if (showSms && !s.busy && state == "SMS_SENT" && session.cooldownUntil != lastSmsCooldownUntil) {
            lastSmsCooldownUntil = session.cooldownUntil
            if (smsFields.phoneInput.hasFocus()) smsFields.codeInput.requestFocus()
        }

        binding.statusText.text = when {
            s.loginRequired -> "请先登录 Pisa Music"
            s.capabilities == null && s.busy -> "正在加载"
            s.capabilities == null -> "加载失败"
            isLocalMode && !anyLocalOpen -> "本地登录暂未开放，请切换远程登录"
            isLocalMode && !isLocalSourceSupported -> "本地登录暂不支持该音源，请切换远程登录"
            !isLocalMode && !anyRemoteOpen -> "远程登录暂未开放"
            !isLocalMode && selected?.let { it.qr || it.sms } != true -> "该音源远程登录暂未开放"
            !methodAvailable -> "该授权方式暂未开放"
            expired -> "授权会话已过期"
            state == "CREATING_QR" -> "正在获取二维码"
            state == "WAIT_SCAN" -> "等待扫码"
            state == "WAIT_CONFIRM" -> "已扫码，请在音乐 App 中确认"
            state == "READY" || state == "SMS_SENT" -> ""
            state == "SELECT_ACCOUNT" -> "请选择要授权的账号"
            state == "AUTHORIZED" -> "授权成功"
            state == "REGISTERING_DEVICE" -> "正在注册设备"
            state == "DEVICE_REGISTRATION_FAILED" -> "设备注册失败，请重试"
            state == "SUBMITTING" -> "正在提交授权"
            state == "VALIDATING" -> "正在校验会员资格"
            state == "SUBMISSION_FAILED" -> "投稿失败，请重试"
            state == "COMPLETED" -> when (session.result?.decision) {
                "approved" -> when {
                    session.result.refreshScheduled -> "参与成功，已安排自动刷新"
                    session.result.enabled -> "参与成功"
                    else -> "审核通过，账号暂未启用"
                }
                "pending" -> "等待审核"
                "no_vip" -> "该账号未开通会员"
                "expired" -> "授权或会员已过期"
                else -> "授权已处理"
            }
            state == "ACTION_REQUIRED" -> "需要额外安全验证，请改用扫码登录"
            state == "FAILED" || state == "REJECTED" -> "授权失败"
            state == "EXPIRED" -> "授权已过期"
            s.busy -> "正在获取授权"
            else -> ""
        }
        binding.statusText.isVisible = binding.statusText.text.isNotBlank()

        val defaultHint = when {
            isLocalMode && (!anyLocalOpen || !isLocalSourceSupported) -> "可点击上方「远程登录（备用）」继续参与"
            hasActiveQr() -> getString(R.string.contribution_scan_hint)
            else -> ""
        }
        binding.hintText.text = s.error ?: session?.result?.reason ?: defaultHint
        binding.hintText.isVisible = binding.hintText.text.isNotBlank()

        val canStartAuthorization = !s.consentAccepted && !s.loginRequired && s.capabilities != null &&
            methodAvailable && !hasActiveQr() && !showSms &&
            state !in setOf("DEVICE_REGISTRATION_FAILED", "SUBMISSION_FAILED")
        renderedConsentVersion = if (canStartAuthorization) s.capabilities?.consentVersion else null

        binding.primaryButton.isVisible = !showSms
        binding.primaryButton.text = when {
            s.loginRequired -> "去登录"
            s.capabilities == null -> "重新加载"
            state == "DEVICE_REGISTRATION_FAILED" -> getString(R.string.contribution_retry_device)
            state == "SUBMISSION_FAILED" -> getString(R.string.contribution_retry_submit)
            hasActiveQr() -> getString(R.string.contribution_save_qr)
            state == "COMPLETED" -> "继续参与"
            s.method == "sms" -> "开始手机号登录"
            else -> getString(R.string.contribution_get_qr)
        }
        val canRetry = state in setOf("DEVICE_REGISTRATION_FAILED", "SUBMISSION_FAILED")
        binding.primaryButton.isEnabled = !s.busy && !saving &&
            (s.loginRequired || s.capabilities == null || methodAvailable || canRetry) &&
            state !in setOf("CREATING_QR", "VALIDATING", "AUTHORIZED", "REGISTERING_DEVICE", "SUBMITTING")
        binding.primaryButton.alpha = if (binding.primaryButton.isEnabled) 1f else 0.5f
        binding.refreshButton.isVisible = hasActiveQr()
        binding.refreshButton.isEnabled = !s.busy && !saving
        renderTimer()
        maybePromptCompletion(s, session)
    }

    private fun maybePromptCompletion(
        s: ContributionLoginUiState,
        session: cn.partialy.pm.network.credentialcontribution.ContributionLoginSession?,
    ) {
        if (session == null || session.loginMode != "local" || session.sessionId.isBlank()) return
        if (session.state !in setOf("COMPLETED", "SUBMISSION_FAILED")) return
        if (promptedSessionId == session.sessionId) return
        if (activity.isFinishing || activity.isDestroyed) return
        promptedSessionId = session.sessionId

        val isSuccess = session.state == "COMPLETED" &&
            session.result?.decision in setOf("approved", "pending")
        if (isSuccess) {
            val title = if (session.result?.decision == "pending") "已提交等待校验" else "投稿成功"
            PmMinimalDialog.show(
                context = activity,
                title = title,
                message = "投稿成功，凭据已保存到本机，可前往右上角查看",
                confirmText = "知道了",
                singleButton = true,
            )
        } else {
            val reasonText = (session.result?.reason ?: session.reason ?: s.error)
                ?.takeIf { it.isNotBlank() }
                ?: "校验未通过"
            PmMinimalDialog.show(
                context = activity,
                title = "校验未通过",
                message = "$reasonText\n\n当前账号凭据已保存到本机，可在右上角重新发起",
                confirmText = "知道了",
                singleButton = true,
            )
        }
    }

    private fun renderTimer() {
        val s = model.state.value.session ?: return
        if (s.state in setOf("READY", "SMS_SENT", "SELECT_ACCOUNT")) {
            val leftSec = ((s.cooldownUntil - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L
            val busy = model.state.value.busy
            if (leftSec > 0L) {
                smsFields.sendSms.isEnabled = false
                smsFields.sendSms.text = activity.getString(R.string.pm_sms_send_countdown, leftSec)
            } else {
                smsFields.sendSms.isEnabled = !busy
                smsFields.sendSms.setText(R.string.get_verification_code)
            }
            return
        }
        if (s.state !in setOf("WAIT_SCAN", "WAIT_CONFIRM")) return
        val seconds = ((s.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L) + 999) / 1000
        if (seconds <= 0 && hasActiveQr()) {
            render(model.state.value)
            return
        }
        if (seconds > 0 && hasActiveQr()) {
            val label = if (s.state == "WAIT_CONFIRM") "已扫码，请确认" else "等待扫码"
            binding.statusText.text = String.format(Locale.ROOT, "%s · %02d:%02d", label, seconds / 60, seconds % 60)
        }
    }

    private fun saveQr() {
        val s = model.state.value.session ?: return
        if (saving || !hasActiveQr()) return
        saving = true
        binding.primaryButton.isEnabled = false
        binding.refreshButton.isEnabled = false
        scope.launch {
            try {
                ContributionQrAlbumSaver.save(activity, qrImageData, s.source, s.expiresAt, qrUrlData)
                PmMessage.success(activity, R.string.contribution_saved)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                PmMessage.error(activity, e.message ?: "保存失败")
            } finally {
                saving = false
                if (!closed) render(model.state.value)
            }
        }
    }
}
