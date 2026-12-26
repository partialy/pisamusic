package cn.partialy.pm.ui.thirdparty

import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetContributionAuthBinding
import cn.partialy.pm.network.login.PublicLoginSessionView
import cn.partialy.pm.network.login.UnifiedLoginEngine
import cn.partialy.pm.network.login.UnifiedLoginPurpose
import cn.partialy.pm.network.login.UnifiedLoginState
import cn.partialy.pm.ui.credentialcontribution.ContributionQrAlbumSaver
import cn.partialy.pm.ui.credentialcontribution.ContributionSmsAccountPickerSheet
import cn.partialy.pm.ui.credentialcontribution.FireflySourceSegments
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.bindEditorActions
import cn.partialy.pm.ui.dialog.configureSmsLoginSheet
import cn.partialy.pm.ui.dialog.hideKeyboard
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class ThirdPartyLoginBottomSheet(
    private val activity: AppCompatActivity,
    private val engine: UnifiedLoginEngine,
    private val source: String,
    private val title: String,
    private val onAuthorized: (sessionId: String) -> Unit,
    private val onWebFallback: (() -> Unit)? = null,
    private val onImportKlAuto: (() -> Unit)? = null,
) {
    private val dialog = PmBottomSheet.createDialog(activity)
    private val binding = BottomSheetContributionAuthBinding.inflate(dialog.layoutInflater)
    private val smsFields = binding.smsFields
    private val verifySms = binding.smsAction.verifySms
    private val scope = CoroutineScope(SupervisorJob(activity.lifecycleScope.coroutineContext[Job]) + Dispatchers.Main.immediate)

    private var method = "qr"
    private var session: PublicLoginSessionView? = null
    private var busy = false
    private var errorText: String? = null
    private var qrRenderKey: String? = null
    private var qrBitmap: Bitmap? = null
    private var pollJob: Job? = null
    private var tickerJob: Job? = null
    private var pickerDialog: BottomSheetDialog? = null
    private var lastPickerSessionId: String? = null
    private var closed = false

    fun show() {
        configureSmsLoginSheet(dialog, binding.root)
        dialog.setOnDismissListener {
            if (!closed) {
                closed = true
                pollJob?.cancel()
                tickerJob?.cancel()
                pickerDialog?.dismiss()
                pickerDialog = null
                session?.sessionId?.let { id ->
                    if (session?.state != UnifiedLoginState.AUTHORIZED) {
                        engine.cancel(id)
                    }
                }
                scope.cancel()
                clearQrBitmap()
            }
        }

        binding.sheetTitle.text = title
        val subtitleRes = when (source) {
            "kg", "kg-lite" -> R.string.third_party_login_subtitle_kg_kl
            "wy" -> R.string.third_party_login_subtitle_wy
            "qq" -> R.string.third_party_login_subtitle_qq
            else -> null
        }
        binding.sheetSubtitle.isVisible = subtitleRes != null
        if (subtitleRes != null) {
            binding.sheetSubtitle.setText(subtitleRes)
        }
        binding.loginModeGroup.isVisible = false
        binding.sourceGroup.isVisible = false
        binding.methodGroup.isVisible = true
        binding.methodGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.methodGroup.autoSelect = false
        binding.methodGroup.onItemSelected = { item ->
            if (!busy && item.id != method) {
                switchMethod(item.id)
            }
        }

        smsFields.sendSms.setOnClickListener { sendSms() }
        verifySms.setText(R.string.pm_sms_confirm_login)
        verifySms.setOnClickListener { verifySms(null) }
        smsFields.bindEditorActions(verifySms)

        binding.refreshButton.setOnClickListener {
            if (method == "qr") startQrSession()
        }
        binding.primaryButton.setOnClickListener {
            if (method == "qr") startQrSession()
        }
        binding.secondaryActionButton.setOnClickListener {
            when {
                source == "kg-lite" && onImportKlAuto != null -> {
                    dismiss()
                    onImportKlAuto.invoke()
                }
                (source == "wy" || source == "qq") && onWebFallback != null -> {
                    dismiss()
                    onWebFallback.invoke()
                }
            }
        }

        render()
        startTicker()
        dialog.show()
    }

    fun dismiss() {
        if (dialog.isShowing) dialog.dismiss()
    }

    private fun clearQrBitmap() {
        binding.qrImage.setImageDrawable(null)
        qrBitmap?.recycle()
        qrBitmap = null
        qrRenderKey = null
    }

    private fun switchMethod(nextMethod: String) {
        pollJob?.cancel()
        session?.sessionId?.let { engine.cancel(it) }
        session = null
        errorText = null
        clearQrBitmap()
        smsFields.hideKeyboard()
        smsFields.phoneInput.text?.clear()
        smsFields.codeInput.text?.clear()
        method = nextMethod
        render()
        if (method == "sms") {
            startSmsSession()
        }
    }

    private fun startQrSession() {
        if (busy) return
        pollJob?.cancel()
        session?.sessionId?.let { engine.cancel(it) }
        busy = true
        errorText = null
        clearQrBitmap()
        render()
        scope.launch {
            try {
                val created = engine.start(UnifiedLoginPurpose.THIRD_PARTY, source, "qr")
                if (closed) {
                    engine.cancel(created.sessionId)
                    return@launch
                }
                session = created
                busy = false
                render()
                if (created.state == UnifiedLoginState.AUTHORIZED) {
                    handleAuthorized(created.sessionId)
                } else {
                    startQrPolling(created.sessionId)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                busy = false
                errorText = e.message ?: "获取二维码失败"
                render()
            }
        }
    }

    private fun startQrPolling(sessionId: String) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (!closed && session?.sessionId == sessionId) {
                delay(2000L)
                val current = session ?: break
                if (current.state !in setOf(UnifiedLoginState.WAIT_SCAN, UnifiedLoginState.WAIT_CONFIRM)) break
                try {
                    val next = engine.poll(sessionId)
                    if (closed || session?.sessionId != sessionId) break
                    session = next
                    render()
                    if (next.state == UnifiedLoginState.AUTHORIZED) {
                        handleAuthorized(next.sessionId)
                        break
                    }
                    if (next.state in setOf(UnifiedLoginState.EXPIRED, UnifiedLoginState.REJECTED, UnifiedLoginState.FAILED)) {
                        break
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    errorText = e.message ?: "扫码状态查询失败"
                    render()
                    break
                }
            }
        }
    }

    private fun startSmsSession() {
        if (busy) return
        session?.sessionId?.let { engine.cancel(it) }
        busy = true
        errorText = null
        render()
        scope.launch {
            try {
                val created = engine.start(UnifiedLoginPurpose.THIRD_PARTY, source, "sms")
                if (closed) {
                    engine.cancel(created.sessionId)
                    return@launch
                }
                session = created
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorText = e.message ?: "短信会话初始化失败"
            } finally {
                busy = false
                render()
            }
        }
    }

    private fun sendSms() {
        val phone = smsFields.phoneInput.text?.toString()?.trim().orEmpty()
        if (!Regex("^1\\d{10}$").matches(phone)) {
            PmMessage.error(activity, "请输入有效的 11 位手机号")
            return
        }
        val currentId = session?.sessionId
        if (busy) return
        busy = true
        errorText = null
        render()
        scope.launch {
            try {
                val targetId = currentId ?: engine.start(UnifiedLoginPurpose.THIRD_PARTY, source, "sms").sessionId
                val next = engine.sendSms(targetId, phone)
                if (closed) return@launch
                session = next
                errorText = next.reason
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorText = e.message ?: activity.getString(R.string.get_verification_code_failed)
            } finally {
                busy = false
                render()
            }
        }
    }

    private fun verifySms(selectedUserid: String?) {
        val current = session ?: return
        val code = smsFields.codeInput.text?.toString()?.trim().orEmpty()
        if (current.state != UnifiedLoginState.SELECT_ACCOUNT && !Regex("^\\d{4,8}$").matches(code)) {
            PmMessage.error(activity, "请输入有效验证码")
            return
        }
        if (busy) return
        busy = true
        errorText = null
        render()
        scope.launch {
            try {
                val next = engine.verifySms(current.sessionId, code, selectedUserid)
                if (closed) return@launch
                session = next
                errorText = next.reason
                render()
                if (next.state == UnifiedLoginState.AUTHORIZED) {
                    handleAuthorized(next.sessionId)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorText = e.message ?: "验证码验证失败"
                render()
            } finally {
                busy = false
                render()
            }
        }
    }

    private fun handleAuthorized(sessionId: String) {
        pollJob?.cancel()
        onAuthorized(sessionId)
        dismiss()
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (!closed) {
                delay(1000L)
                renderTimer()
            }
        }
    }

    private fun renderTimer() {
        val s = session ?: return
        if (method == "sms") {
            val leftSec = (((s.cooldownUntil ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L
            if (leftSec > 0L) {
                smsFields.sendSms.isEnabled = false
                smsFields.sendSms.text = activity.getString(R.string.pm_sms_send_countdown, leftSec)
            } else {
                smsFields.sendSms.isEnabled = !busy
                smsFields.sendSms.setText(R.string.get_verification_code)
            }
            return
        }
        if (s.state == UnifiedLoginState.WAIT_SCAN || s.state == UnifiedLoginState.WAIT_CONFIRM) {
            val seconds = ((s.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L
            if (seconds > 0L) {
                val label = if (s.state == UnifiedLoginState.WAIT_CONFIRM) "已扫码，请在手机确认" else "等待扫码"
                binding.statusText.text = String.format(Locale.ROOT, "%s · %02d:%02d", label, seconds / 60, seconds % 60)
            } else {
                binding.statusText.text = "二维码已过期"
            }
        }
    }

    private fun render() {
        binding.methodGroup.submitItems(
            listOf(
                PmSegmentItem("qr", activity.getString(R.string.contribution_qr), !busy),
                PmSegmentItem("sms", activity.getString(R.string.contribution_sms), !busy),
            ),
            method,
        )

        val s = session
        val state = s?.state
        val activeQr = method == "qr" && (state == UnifiedLoginState.WAIT_SCAN || state == UnifiedLoginState.WAIT_CONFIRM)
        val newQrKey = if (activeQr) (s?.qrImage ?: s?.qrUrl) else null
        if (newQrKey != qrRenderKey) {
            clearQrBitmap()
            if (newQrKey != null) {
                runCatching { ContributionQrAlbumSaver.decodeOrGenerate(s?.qrImage, s?.qrUrl) }
                    .onSuccess {
                        qrBitmap = it
                        qrRenderKey = newQrKey
                        binding.qrImage.setImageBitmap(it)
                    }
            }
        }

        binding.qrFrame.isVisible = activeQr && qrBitmap != null
        binding.loadingView.isVisible = busy || state == UnifiedLoginState.AUTHORIZED
        val showSms = method == "sms"
        if (!showSms && smsFields.root.isVisible) smsFields.hideKeyboard()
        smsFields.root.isVisible = showSms
        smsFields.phoneInput.isEnabled = showSms && !busy
        smsFields.codeInput.isEnabled = showSms && !busy
        verifySms.isVisible = showSms
        verifySms.isEnabled = showSms && !busy && (state == UnifiedLoginState.SMS_SENT || state == UnifiedLoginState.SELECT_ACCOUNT)
        verifySms.alpha = if (verifySms.isEnabled) 1f else 0.5f

        if (state == UnifiedLoginState.SELECT_ACCOUNT && s != null && s.candidates.isNotEmpty()) {
            if (lastPickerSessionId != s.sessionId || pickerDialog?.isShowing != true) {
                lastPickerSessionId = s.sessionId
                pickerDialog?.dismiss()
                pickerDialog = ContributionSmsAccountPickerSheet.show(
                    activity = activity,
                    candidates = s.candidates,
                    onSelected = { selectedUserid ->
                        pickerDialog = null
                        verifySms(selectedUserid)
                    },
                    onDismiss = { pickerDialog = null },
                )
            }
        } else {
            pickerDialog?.dismiss()
            pickerDialog = null
        }

        binding.statusText.text = when {
            busy -> "正在处理..."
            state == UnifiedLoginState.WAIT_SCAN -> "等待扫码"
            state == UnifiedLoginState.WAIT_CONFIRM -> "已扫码，请在手机确认"
            state == UnifiedLoginState.SMS_SENT -> "验证码已发送"
            state == UnifiedLoginState.SELECT_ACCOUNT -> "请选择要登录的账号"
            state == UnifiedLoginState.ACTION_REQUIRED -> "需要官方验证，请换用其他方式"
            state == UnifiedLoginState.EXPIRED -> "登录会话已过期"
            state == UnifiedLoginState.REJECTED -> "已取消授权"
            state == UnifiedLoginState.FAILED -> "登录失败"
            method == "qr" -> activity.getString(R.string.contribution_get_qr)
            else -> ""
        }
        binding.statusText.isVisible = binding.statusText.text.isNotBlank()

        val defaultQrHint = when {
            activeQr -> activity.getString(R.string.contribution_scan_hint)
            method == "qr" && !busy -> "点击下方按钮获取登录二维码"
            else -> ""
        }
        binding.hintText.text = errorText ?: s?.reason ?: defaultQrHint
        binding.hintText.isVisible = binding.hintText.text.isNotBlank()

        binding.refreshButton.isVisible = method == "qr" && activeQr
        binding.refreshButton.isEnabled = !busy

        binding.primaryButton.isVisible = method == "qr" && !activeQr
        binding.primaryButton.isEnabled = !busy
        binding.primaryButton.alpha = if (binding.primaryButton.isEnabled) 1f else 0.5f
        binding.primaryButton.text = activity.getString(R.string.contribution_get_qr)

        val fallbackText = when {
            source == "kg-lite" && onImportKlAuto != null -> "从 KLAUTO 导入"
            (source == "wy" || source == "qq") && onWebFallback != null -> "网页登录兜底"
            else -> null
        }
        binding.secondaryActionButton.isVisible = fallbackText != null
        binding.secondaryActionButton.isEnabled = !busy
        binding.secondaryActionButton.alpha = if (binding.secondaryActionButton.isEnabled) 1f else 0.5f
        if (fallbackText != null) {
            binding.secondaryActionButton.text = fallbackText
        }
        renderTimer()
    }
}
