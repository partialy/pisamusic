package cn.partialy.pm.conceptvip.ui

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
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
import cn.partialy.pm.ui.insets.applySystemBarsInsets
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

        fun finishSuccess(hasDeviceBinding: Boolean) {
            binding.phoneInput.text?.clear()
            binding.codeInput.text?.clear()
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
                binding.sendSms.isEnabled = false
                binding.sendSms.text = "重新发送（${left}s）"
            } else {
                binding.sendSms.isEnabled = !smsBusy
                binding.sendSms.text = "获取验证码"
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

        fun startQrFlow() {
            qrJob?.cancel()
            clearQrBitmap()
            qrExpiredOrFailed = false
            binding.qrFrame.isVisible = false
            binding.loadingView.isVisible = true
            binding.refreshButton.isVisible = false
            binding.primaryButton.isVisible = true
            binding.primaryButton.isEnabled = false
            binding.primaryButton.text = activity.getString(R.string.contribution_get_qr)
            binding.statusText.text = "正在获取二维码"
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
                                binding.statusText.text = "二维码已过期"
                                setHint("")
                                binding.primaryButton.text = "重新获取二维码"
                                binding.primaryButton.isEnabled = true
                                binding.refreshButton.isVisible = false
                                return@launch
                            }
                            "confirming" -> binding.statusText.text = "已扫码，请在手机上确认"
                            "unknown" -> binding.statusText.text = "登录状态暂无法确认"
                            else -> binding.statusText.text = "等待扫码"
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
                            binding.primaryButton.isEnabled = !savingQr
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
                    binding.statusText.text = "获取二维码失败"
                    setHint(e.message ?: "请检查网络后重试")
                    binding.primaryButton.text = "重新获取二维码"
                    binding.primaryButton.isEnabled = true
                    binding.refreshButton.isVisible = false
                }
            }
        }

        fun saveQrToAlbum() {
            val url = qrUrlData ?: return
            if (savingQr || qrBitmap == null) return
            savingQr = true
            binding.primaryButton.isEnabled = false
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
                        binding.primaryButton.isEnabled = true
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
            val code = binding.codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("^\\d{4,8}$"))) {
                PmMessage.warning(activity, "请输入有效验证码")
                return
            }
            smsBusy = true
            binding.verifySms.isEnabled = false
            binding.sendSms.isEnabled = false
            binding.switchQrButton.isVisible = false
            binding.statusText.text = "正在登录"
            setHint("")
            activity.lifecycleScope.launch {
                try {
                    when (val result = service.verifySms(code, selectedUserid)) {
                        is SmsVerifyResult.Completed -> {
                            finishSuccess(result.hasDeviceBinding)
                            return@launch
                        }
                        is SmsVerifyResult.RiskControl -> {
                            binding.statusText.text = "需要额外安全验证"
                            setHint(result.message)
                            binding.switchQrButton.isVisible = true
                        }
                        is SmsVerifyResult.SelectAccount -> {
                            binding.statusText.text = "请选择要登录的账号"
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
                    binding.statusText.text = "登录失败"
                    setHint(e.message ?: "请稍后重试")
                } finally {
                    smsBusy = false
                    binding.verifySms.isEnabled = true
                    updateSendBtnState()
                }
            }
        }

        binding.sendSms.setOnClickListener {
            if (smsBusy) return@setOnClickListener
            val mobile = binding.phoneInput.text?.toString()?.trim().orEmpty()
            if (!mobile.matches(Regex("^1[3-9]\\d{9}$"))) {
                PmMessage.warning(activity, "请输入有效手机号")
                return@setOnClickListener
            }
            smsBusy = true
            binding.sendSms.isEnabled = false
            binding.verifySms.isEnabled = false
            binding.switchQrButton.isVisible = false
            binding.statusText.text = "正在发送验证码"
            setHint("")
            activity.lifecycleScope.launch {
                try {
                    when (val result = service.sendSms(mobile, target)) {
                        is SmsSendResult.Sent -> {
                            binding.statusText.text = "请输入短信验证码"
                            setHint("验证码已发送至 ${result.maskedMobile}")
                            startCountdown(result.cooldownUntil)
                        }
                        is SmsSendResult.RiskControl -> {
                            binding.statusText.text = "需要额外安全验证"
                            setHint(result.message)
                            binding.switchQrButton.isVisible = true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    binding.statusText.text = "验证码发送失败"
                    setHint(e.message ?: "请稍后重试")
                } finally {
                    smsBusy = false
                    binding.verifySms.isEnabled = true
                    updateSendBtnState()
                }
            }
        }

        binding.verifySms.setOnClickListener { executeVerify(null) }

        fun applyModeSwitch(nextMode: String) {
            if (currentMode == nextMode) return
            currentMode = nextMode
            pickerDialog?.dismiss()
            pickerDialog = null
            if (currentMode == "qr") {
                binding.smsFields.isVisible = false
                startQrFlow()
            } else {
                qrJob?.cancel()
                clearQrBitmap()
                binding.loadingView.isVisible = false
                binding.qrFrame.isVisible = false
                binding.primaryButton.isVisible = false
                binding.refreshButton.isVisible = false
                binding.smsFields.isVisible = true
                binding.statusText.text = "输入手机号"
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

        dialog.setContentView(binding.root)
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.contentScroll.updatePadding(bottom = bars.bottom)
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.92f) }
        dialog.setOnDismissListener {
            qrJob?.cancel()
            countdownJob?.cancel()
            pickerDialog?.dismiss()
            pickerDialog = null
            clearQrBitmap()
            binding.phoneInput.text?.clear()
            binding.codeInput.text?.clear()
            activity.lifecycleScope.launch {
                runCatching { service.qr.cancel() }
                runCatching { service.cancelSms() }
            }
            onDismiss()
        }
        dialog.show()
        PmMessage.register(dialog)
        startQrFlow()
        return dialog
    }
}
