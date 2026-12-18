package cn.partialy.pm.conceptvip.ui

import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.auth.SmsSendResult
import cn.partialy.pm.conceptvip.auth.SmsVerifyResult
import cn.partialy.pm.databinding.LayoutConceptVipLoginSheetBinding
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * KLAUTO 统一登录 BottomSheet（对齐萤火计划 ContributionAuthBottomSheet 结构与交互）。
 */
internal object ConceptVipLoginSheet {

    fun show(
        activity: FragmentActivity,
        service: ConceptVipService,
        target: String? = null,
        onCompleted: () -> Unit,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = LayoutConceptVipLoginSheetBinding.inflate(dialog.layoutInflater)
        val smsFields = binding.smsFields
        val verifySms = binding.smsAction.verifySms
        smsFields.bindEditorActions(verifySms)
        verifySms.setText(R.string.pm_sms_confirm_login)

        binding.loginTitle.text = if (target != null) "重新登录" else "添加账号"
        if (target != null) {
            binding.loginTargetUid.isVisible = true
            binding.loginTargetUid.text = "UID $target"
        }

        var currentMode = "qr"
        var qrUrlData: String? = null
        var qrBitmap: Bitmap? = null
        var qrExpiresAt: Long = 0L
        var qrExpiredOrFailed = false
        var savingQr = false
        var qrJob: Job? = null
        var countdownJob: Job? = null
        var smsBusy = false
        var cooldownUntil = 0L
        var pickerDialog: BottomSheetDialog? = null

        binding.loginModeControl.setStyle(FireflySourceSegments.sheetStyle)
        binding.loginModeControl.submitItems(
            listOf(
                PmSegmentItem("qr", "扫码登录"),
                PmSegmentItem("sms", "短信登录"),
            ),
            selectedId = currentMode,
            animate = false,
        )

        fun clearQrBitmap() {
            binding.qrImage.setImageDrawable(null)
            qrBitmap?.recycle()
            qrBitmap = null
            qrUrlData = null
            qrExpiresAt = 0L
        }

        fun setHint(text: String) {
            binding.hintText.text = text
            binding.hintText.isVisible = text.isNotBlank()
        }

        fun setStatus(text: String) {
            binding.statusText.text = text
            binding.statusText.isVisible = text.isNotBlank()
        }

        fun setPrimaryButtonEnabled(enabled: Boolean) {
            binding.primaryButton.isEnabled = enabled
            binding.primaryButton.alpha = if (enabled) 1f else 0.5f
        }

        fun setVerifySmsEnabled(enabled: Boolean) {
            verifySms.isEnabled = enabled
            verifySms.alpha = if (enabled) 1f else 0.5f
        }

        fun finishSuccess(hasDeviceBinding: Boolean) {
            smsFields.phoneInput.text?.clear()
            smsFields.codeInput.text?.clear()
            pickerDialog?.dismiss()
            pickerDialog = null
            dialog.dismiss()
            PmNotificationBanner.show(
                activity,
                BannerSpec(
                    "concept-vip-login",
                    "KLAUTO",
                    if (hasDeviceBinding) "账号登录成功" else "账号登录成功，设备尚未绑定",
                ),
            )
            onCompleted()
        }

        fun updateSendBtnState() {
            val left = ((cooldownUntil - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(0L)
            if (left > 0) {
                smsFields.sendSms.isEnabled = false
                smsFields.sendSms.text = activity.getString(R.string.pm_sms_send_countdown, left)
            } else {
                smsFields.sendSms.isEnabled = !smsBusy
                smsFields.sendSms.setText(R.string.get_verification_code)
            }
        }

        fun startCountdown(until: Long) {
            cooldownUntil = until
            countdownJob?.cancel()
            countdownJob = activity.lifecycleScope.launch {
                while (dialog.isShowing && System.currentTimeMillis() < cooldownUntil) {
                    updateSendBtnState()
                    delay(500L)
                }
                updateSendBtnState()
            }
            updateSendBtnState()
        }

        fun showQrIdleState() {
            qrJob?.cancel()
            clearQrBitmap()
            qrExpiredOrFailed = false
            binding.loadingView.isVisible = false
            binding.qrFrame.isVisible = false
            binding.refreshButton.isVisible = false
            binding.primaryButton.isVisible = true
            setPrimaryButtonEnabled(true)
            binding.primaryButton.text = activity.getString(R.string.contribution_get_qr)
            setStatus(activity.getString(R.string.contribution_get_qr))
            setHint("点击下方按钮获取酷狗概念版登录二维码")
        }

        fun startQrFlow() {
            qrJob?.cancel()
            clearQrBitmap()
            qrExpiredOrFailed = false
            binding.qrFrame.isVisible = false
            binding.loadingView.isVisible = true
            binding.refreshButton.isVisible = false
            binding.primaryButton.isVisible = true
            setPrimaryButtonEnabled(false)
            binding.primaryButton.text = activity.getString(R.string.contribution_get_qr)
            setStatus("正在获取二维码")
            setHint("")

            qrJob = activity.lifecycleScope.launch {
                try {
                    var state = withContext(Dispatchers.IO) { service.qr.start(target) }
                    while (dialog.isShowing && currentMode == "qr") {
                        qrExpiresAt = state.expiresAt
                        when (state.state) {
                            "completed" -> {
                                finishSuccess(state.hasDeviceBinding)
                                return@launch
                            }
                            "expired" -> {
                                clearQrBitmap()
                                qrExpiredOrFailed = true
                                binding.loadingView.isVisible = false
                                binding.qrFrame.isVisible = false
                                setStatus("二维码已过期")
                                setHint("")
                                binding.primaryButton.text = "重新获取二维码"
                                setPrimaryButtonEnabled(true)
                                binding.refreshButton.isVisible = false
                                return@launch
                            }
                            "confirming" -> setStatus("已扫码，请在手机上确认")
                            "unknown" -> setStatus("登录状态暂无法确认")
                            else -> setStatus("等待扫码")
                        }
                        if (qrBitmap == null && state.qrUrl != null) {
                            val url = requireNotNull(state.qrUrl)
                            val bmp = withContext(Dispatchers.Default) {
                                ContributionQrAlbumSaver.decodeOrGenerate(null, url)
                            }
                            qrUrlData = url
                            qrBitmap = bmp
                            binding.qrImage.setImageBitmap(bmp)
                            binding.loadingView.isVisible = false
                            binding.qrFrame.isVisible = true
                            setHint(activity.getString(R.string.contribution_scan_hint))
                            binding.primaryButton.text = activity.getString(R.string.contribution_save_qr)
                            setPrimaryButtonEnabled(!savingQr)
                            binding.refreshButton.isVisible = true
                        }
                        delay(maxOf(500L, state.nextPollAt - System.currentTimeMillis()))
                        state = service.pollQr(state.id)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    clearQrBitmap()
                    qrExpiredOrFailed = true
                    binding.loadingView.isVisible = false
                    binding.qrFrame.isVisible = false
                    setStatus("获取二维码失败")
                    setHint(e.message ?: "请检查网络后重试")
                    binding.primaryButton.text = "重新获取二维码"
                    setPrimaryButtonEnabled(true)
                    binding.refreshButton.isVisible = false
                }
            }
        }

        fun saveQrToAlbum() {
            val url = qrUrlData ?: return
            if (savingQr || qrBitmap == null) return
            savingQr = true
            setPrimaryButtonEnabled(false)
            binding.refreshButton.isEnabled = false
            activity.lifecycleScope.launch {
                try {
                    ContributionQrAlbumSaver.save(activity, null, "kg-lite", qrExpiresAt, url)
                    PmMessage.success(activity, R.string.contribution_saved)
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    PmMessage.error(activity, e.message ?: "保存失败")
                } finally {
                    savingQr = false
                    if (dialog.isShowing && currentMode == "qr" && qrBitmap != null) {
                        setPrimaryButtonEnabled(true)
                        binding.refreshButton.isEnabled = true
                    }
                }
            }
        }

        binding.primaryButton.setOnClickListener {
            if (qrBitmap != null && !qrExpiredOrFailed) {
                saveQrToAlbum()
            } else {
                startQrFlow()
            }
        }
        binding.refreshButton.setOnClickListener { startQrFlow() }

        fun executeVerify(selectedUserid: String? = null) {
            if (smsBusy) return
            val code = smsFields.codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("^\\d{4,8}$"))) {
                PmMessage.warning(activity, "请输入有效验证码")
                return
            }
            smsBusy = true
            smsFields.hideKeyboard()
            setVerifySmsEnabled(false)
            smsFields.sendSms.isEnabled = false
            binding.switchQrButton.isVisible = false
            setStatus("正在登录")
            setHint("")
            activity.lifecycleScope.launch {
                try {
                    when (val result = service.verifySms(code, selectedUserid)) {
                        is SmsVerifyResult.Completed -> {
                            finishSuccess(result.hasDeviceBinding)
                            return@launch
                        }
                        is SmsVerifyResult.RiskControl -> {
                            setStatus("需要额外安全验证")
                            setHint(result.message)
                            binding.switchQrButton.isVisible = currentMode == "sms"
                        }
                        is SmsVerifyResult.SelectAccount -> {
                            setStatus("请选择要登录的账号")
                            val host = activity as? AppCompatActivity
                            if (host != null && pickerDialog?.isShowing != true) {
                                pickerDialog = ContributionSmsAccountPickerSheet.show(
                                    activity = host,
                                    candidates = result.candidates,
                                    onSelected = { uid ->
                                        pickerDialog = null
                                        executeVerify(uid)
                                    },
                                    onDismiss = { pickerDialog = null },
                                )
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    setStatus("登录失败")
                    setHint(e.message ?: "请稍后重试")
                } finally {
                    smsBusy = false
                    setVerifySmsEnabled(true)
                    updateSendBtnState()
                }
            }
        }

        smsFields.sendSms.setOnClickListener {
            if (smsBusy) return@setOnClickListener
            val mobile = smsFields.phoneInput.text?.toString()?.trim().orEmpty()
            if (!mobile.matches(Regex("^1[3-9]\\d{9}$"))) {
                PmMessage.warning(activity, "请输入有效手机号")
                return@setOnClickListener
            }
            smsBusy = true
            smsFields.sendSms.isEnabled = false
            setVerifySmsEnabled(false)
            binding.switchQrButton.isVisible = false
            setStatus(activity.getString(R.string.getting_verification_code))
            setHint("")
            activity.lifecycleScope.launch {
                try {
                    when (val result = service.sendSms(mobile, target)) {
                        is SmsSendResult.Sent -> {
                            setStatus("")
                            setHint("验证码已发送至 ${result.maskedMobile}")
                            startCountdown(result.cooldownUntil)
                            if (currentMode == "sms" && smsFields.phoneInput.hasFocus()) {
                                smsFields.codeInput.requestFocus()
                            }
                        }
                        is SmsSendResult.RiskControl -> {
                            setStatus("需要额外安全验证")
                            setHint(result.message)
                            binding.switchQrButton.isVisible = currentMode == "sms"
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    setStatus(activity.getString(R.string.get_verification_code_failed))
                    setHint(e.message ?: "请稍后重试")
                } finally {
                    smsBusy = false
                    setVerifySmsEnabled(true)
                    updateSendBtnState()
                }
            }
        }

        verifySms.setOnClickListener { executeVerify(null) }

        fun applyModeSwitch(nextMode: String) {
            if (currentMode == nextMode) return
            currentMode = nextMode
            pickerDialog?.dismiss()
            pickerDialog = null
            smsFields.hideKeyboard()
            smsFields.root.isVisible = currentMode == "sms"
            verifySms.isVisible = currentMode == "sms"
            binding.switchQrButton.isVisible = false
            if (currentMode == "qr") {
                showQrIdleState()
            } else {
                qrJob?.cancel()
                clearQrBitmap()
                binding.loadingView.isVisible = false
                binding.qrFrame.isVisible = false
                binding.primaryButton.isVisible = false
                binding.refreshButton.isVisible = false
                setStatus("")
                setHint("")
                activity.lifecycleScope.launch { runCatching { service.qr.cancel() } }
            }
        }

        binding.switchQrButton.setOnClickListener {
            binding.loginModeControl.setSelectedId("qr", animate = true)
            applyModeSwitch("qr")
        }

        binding.loginModeControl.onItemSelected = { item ->
            binding.loginModeControl.setSelectedId(item.id, animate = true)
            applyModeSwitch(item.id)
        }

        configureSmsLoginSheet(dialog, binding.root)
        dialog.setOnDismissListener {
            qrJob?.cancel()
            countdownJob?.cancel()
            pickerDialog?.dismiss()
            pickerDialog = null
            clearQrBitmap()
            smsFields.phoneInput.text?.clear()
            smsFields.codeInput.text?.clear()
            activity.lifecycleScope.launch {
                runCatching { service.qr.cancel() }
                runCatching { service.cancelSms() }
            }
            onDismiss()
        }
        dialog.show()
        PmMessage.register(dialog)
        showQrIdleState()
        return dialog
    }
}
