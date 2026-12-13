package cn.partialy.pm.conceptvip.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.auth.SmsAccountCandidate
import cn.partialy.pm.conceptvip.auth.SmsSendResult
import cn.partialy.pm.conceptvip.auth.SmsVerifyResult
import cn.partialy.pm.conceptvip.contribution.ConceptContributionClient
import cn.partialy.pm.conceptvip.contribution.RenewalContext
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 概念会员统一登录 BottomSheet（支持扫码登录与短信验证码登录，兼容重登与萤火续登同步）。
 */
internal object ConceptVipLoginSheet {

    fun show(
        activity: FragmentActivity,
        service: ConceptVipService,
        contribution: ConceptContributionClient,
        target: String? = null,
        syncTicket: String? = null,
        onCompleted: (syncResult: String?) -> Unit,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        fun label(text: String, size: Float = 14f, secondary: Boolean = false, bold: Boolean = false) =
            TextView(activity).apply {
                this.text = text
                textSize = size
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (secondary) R.color.text_secondary else R.color.colorOnBgNormal,
                    )
                )
            }

        fun inputBox(hintText: String, maxLength: Int): EditText = EditText(activity).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            setSingleLine(true)
            textSize = 15f
            setTextColor(ContextCompat.getColor(activity, R.color.colorOnBgNormal))
            setHintTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setBackgroundResource(R.drawable.kg_login_input_bg)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(10), dp(20), dp(16))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        val titleText = when {
            syncTicket != null -> "续登并同步账号"
            target != null -> "重新登录概念版账号"
            else -> "添加概念版账号"
        }
        root.addView(label(titleText, size = 18f, bold = true).apply {
            setPadding(0, dp(4), 0, dp(4))
        })
        if (target != null) {
            root.addView(label("目标 UID：$target", size = 12f, secondary = true).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }

        var currentMode = "qr"
        val modeControl = PmSegmentedControl(activity).apply {
            setStyle(PmSegmentStyle(heightDp = 36f))
            submitItems(
                listOf(
                    PmSegmentItem("qr", "扫码登录"),
                    PmSegmentItem("sms", "短信登录"),
                ),
                selectedId = currentMode,
                animate = false,
            )
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
                bottomMargin = dp(12)
            }
        }
        root.addView(modeControl)

        // ═══════ 扫码容器 ═══════
        val qrPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val qrStatus = label("正在获取登录二维码", secondary = true)
        val qrImage = ImageView(activity).apply {
            contentDescription = "概念版登录二维码"
            isVisible = false
            setBackgroundColor(Color.WHITE)
        }
        qrPanel.addView(qrStatus)
        qrPanel.addView(qrImage, LinearLayout.LayoutParams(dp(216), dp(216)).apply {
            topMargin = dp(10)
            bottomMargin = dp(12)
        })
        root.addView(qrPanel)

        // ═══════ 短信容器 ═══════
        val smsPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val mobileInput = inputBox("请输入 11 位手机号", 11).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) }
        }
        smsPanel.addView(mobileInput)

        val codeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        val codeInput = inputBox("请输入短信验证码", 8).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        }
        lateinit var sendBtn: TextView
        lateinit var smsLoginBtn: TextView
        val smsStatus = label("仅直连酷狗概念版官方接口验证，不会上传手机号。", size = 12f, secondary = true).apply {
            setPadding(0, dp(2), 0, dp(8))
        }
        val candidateContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
        lateinit var switchToQrMode: () -> Unit
        val switchQrHintBtn = PmBottomSheet.createActionButton(
            activity,
            "切换扫码登录",
            PmBottomSheet.ButtonStyle.SECONDARY,
        ) {
            switchToQrMode()
        }.apply {
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(8) }
        }

        var renewalContext: RenewalContext? = null
        var renewalConsumed = false
        var qrJob: Job? = null
        var countdownJob: Job? = null
        var smsBusy = false
        var cooldownUntil = 0L

        suspend fun ensureRenewalContext(): RenewalContext? {
            if (syncTicket == null) return null
            renewalContext?.let { return it }
            val ctx = contribution.beginRenewal(requireNotNull(target), syncTicket)
            renewalContext = ctx
            return ctx
        }

        suspend fun finishSuccess(hasDeviceBinding: Boolean, committedRevision: String?, statusView: TextView) {
            val ctx = renewalContext
            val syncResult = if (ctx != null) {
                statusView.text = "正在确认凭据同步"
                renewalConsumed = true
                committedRevision?.let { contribution.finishRenewal(ctx, it) } ?: "skipped"
            } else null
            mobileInput.text?.clear()
            codeInput.text?.clear()
            dialog.dismiss()
            PmNotificationBanner.show(
                activity,
                BannerSpec(
                    "concept-vip-login",
                    "概念会员",
                    if (hasDeviceBinding) "账号登录成功" else "账号登录成功，设备尚未绑定",
                ),
            )
            onCompleted(syncResult)
        }

        fun updateSendBtnState() {
            val left = ((cooldownUntil - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(0L)
            if (left > 0) {
                sendBtn.isEnabled = false
                sendBtn.text = "${left}s"
            } else {
                sendBtn.isEnabled = !smsBusy
                sendBtn.text = "获取验证码"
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
            qrImage.isVisible = false
            qrStatus.text = "正在获取登录二维码"
            qrJob = activity.lifecycleScope.launch {
                try {
                    val context = ensureRenewalContext()
                    var state = withContext(Dispatchers.IO) { service.qr.start(target, context?.capture?.localRevision) }
                    while (dialog.isShowing && currentMode == "qr") {
                        when (state.state) {
                            "completed" -> {
                                finishSuccess(state.hasDeviceBinding, state.committedRevision, qrStatus)
                                return@launch
                            }
                            "expired" -> {
                                qrStatus.text = "二维码已过期，请关闭后重新获取"
                                qrImage.isVisible = false
                                return@launch
                            }
                            "confirming" -> qrStatus.text = "已扫码，请在手机上确认"
                            "unknown" -> qrStatus.text = "登录状态暂无法确认"
                            else -> qrStatus.text = "请使用酷狗扫码登录"
                        }
                        if (!qrImage.isVisible && state.qrUrl != null) {
                            val qrUrl = requireNotNull(state.qrUrl)
                            val bitmap = withContext(Dispatchers.Default) { qrBitmap(qrUrl) }
                            qrImage.setImageBitmap(bitmap)
                            qrImage.isVisible = true
                        }
                        delay(maxOf(500L, state.nextPollAt - System.currentTimeMillis()))
                        state = service.pollQr(state.id)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    qrStatus.text = e.message ?: "登录请求失败，请关闭后重新尝试"
                    qrImage.isVisible = false
                }
            }
        }

        fun renderCandidates(candidates: List<SmsAccountCandidate>, verifyAction: (String) -> Unit) {
            candidateContainer.removeAllViews()
            candidateContainer.isVisible = true
            candidateContainer.addView(label("该手机号绑定了多个账号，请选择登录：", size = 12f, secondary = true).apply {
                setPadding(0, 0, 0, dp(4))
            })
            candidates.forEach { item ->
                val text = if (item.nickname.isNotBlank()) "${item.nickname}（UID ${item.userid}）" else "UID ${item.userid}"
                candidateContainer.addView(
                    PmBottomSheet.createActionButton(activity, text, PmBottomSheet.ButtonStyle.SECONDARY) {
                        verifyAction(item.userid)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(6) }
                    }
                )
            }
        }

        fun executeVerify(selectedUserid: String? = null) {
            if (smsBusy) return
            val code = codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("^\\d{4,8}$"))) {
                smsStatus.text = "请输入有效的短信验证码"
                return
            }
            smsBusy = true
            smsLoginBtn.isEnabled = false
            sendBtn.isEnabled = false
            switchQrHintBtn.isVisible = false
            smsStatus.text = "正在登录..."
            activity.lifecycleScope.launch {
                try {
                    ensureRenewalContext()
                    when (val result = service.verifySms(code, selectedUserid)) {
                        is SmsVerifyResult.Completed -> {
                            finishSuccess(result.hasDeviceBinding, result.committedRevision, smsStatus)
                            return@launch
                        }
                        is SmsVerifyResult.RiskControl -> {
                            smsStatus.text = result.message
                            switchQrHintBtn.isVisible = true
                        }
                        is SmsVerifyResult.SelectAccount -> {
                            smsStatus.text = "请选择要登录的酷狗账号"
                            renderCandidates(result.candidates) { uid -> executeVerify(uid) }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    smsStatus.text = e.message ?: "登录失败，请稍后重试"
                } finally {
                    smsBusy = false
                    smsLoginBtn.isEnabled = true
                    updateSendBtnState()
                }
            }
        }

        sendBtn = PmBottomSheet.createActionButton(activity, "获取验证码", PmBottomSheet.ButtonStyle.SECONDARY) {
            if (smsBusy) return@createActionButton
            val mobile = mobileInput.text?.toString()?.trim().orEmpty()
            if (!mobile.matches(Regex("^1[3-9]\\d{9}$"))) {
                smsStatus.text = "请输入正确的 11 位手机号"
                return@createActionButton
            }
            smsBusy = true
            sendBtn.isEnabled = false
            smsLoginBtn.isEnabled = false
            switchQrHintBtn.isVisible = false
            candidateContainer.isVisible = false
            smsStatus.text = "正在发送验证码..."
            activity.lifecycleScope.launch {
                try {
                    val context = ensureRenewalContext()
                    when (val result = service.sendSms(mobile, target, context?.capture?.localRevision)) {
                        is SmsSendResult.Sent -> {
                            smsStatus.text = "验证码已发送至 ${result.maskedMobile}，请注意查收"
                            startCountdown(result.cooldownUntil)
                        }
                        is SmsSendResult.RiskControl -> {
                            smsStatus.text = result.message
                            switchQrHintBtn.isVisible = true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    smsStatus.text = e.message ?: "验证码发送失败，请稍后重试"
                } finally {
                    smsBusy = false
                    smsLoginBtn.isEnabled = true
                    updateSendBtnState()
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(44)).apply { marginStart = dp(8) }
        }

        codeRow.addView(codeInput)
        codeRow.addView(sendBtn)
        smsPanel.addView(codeRow)
        smsPanel.addView(smsStatus)
        smsPanel.addView(candidateContainer)
        smsPanel.addView(switchQrHintBtn)

        smsLoginBtn = PmBottomSheet.createActionButton(activity, "短信登录", PmBottomSheet.ButtonStyle.PRIMARY) {
            executeVerify(null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) }
        }
        smsPanel.addView(smsLoginBtn)
        root.addView(smsPanel)

        root.addView(
            PmBottomSheet.createActionButton(activity, "关闭", PmBottomSheet.ButtonStyle.SECONDARY) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(42))
            }
        )

        fun applyModeSwitch(nextMode: String) {
            if (currentMode == nextMode) return
            currentMode = nextMode
            if (currentMode == "qr") {
                smsPanel.isVisible = false
                qrPanel.isVisible = true
                startQrFlow()
            } else {
                qrJob?.cancel()
                qrImage.setImageDrawable(null)
                qrPanel.isVisible = false
                smsPanel.isVisible = true
                activity.lifecycleScope.launch { runCatching { service.qr.cancel() } }
            }
        }

        switchToQrMode = {
            modeControl.setSelectedId("qr", animate = true)
            applyModeSwitch("qr")
        }

        modeControl.onItemSelected = { item ->
            applyModeSwitch(item.id)
        }

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.9f) }
        dialog.setOnDismissListener {
            qrJob?.cancel()
            countdownJob?.cancel()
            qrImage.setImageDrawable(null)
            mobileInput.text?.clear()
            codeInput.text?.clear()
            if (!renewalConsumed) {
                syncTicket?.let { contribution.cancelRevoke(it) }
            }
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

    private fun qrBitmap(value: String): Bitmap {
        val size = 540
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 3))
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }
}
