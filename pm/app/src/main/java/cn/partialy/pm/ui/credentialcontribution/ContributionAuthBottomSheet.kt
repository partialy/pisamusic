package cn.partialy.pm.ui.credentialcontribution

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.databinding.BottomSheetContributionAuthBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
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
    private val scope = CoroutineScope(SupervisorJob(activity.lifecycleScope.coroutineContext[Job]) + Dispatchers.Main.immediate)
    private var pendingSource = source
    private var qrData: String? = null
    private var qrBitmap: Bitmap? = null
    private var saving = false
    private var lastSource: String? = null
    private var closed = false
    private var completed = false
    private var renderedConsentVersion: String? = null
    private val accountGeneration = AccountSessionStore.libraryGeneration
    private val accountListener: () -> Unit = { activity.runOnUiThread { if (AccountSessionStore.libraryGeneration != accountGeneration) dismiss() } }

    private fun getString(id: Int) = activity.getString(id)

    fun show() {
        dialog.setContentView(binding.root)
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.contentScroll.updatePadding(bottom = bars.bottom)
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.92f) }
        dialog.setOnDismissListener {
            if (!closed) {
                closed = true
                AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
                scope.cancel()
                binding.qrImage.setImageDrawable(null)
                qrBitmap?.recycle()
                qrBitmap = null
                qrData = null
                model.leave()
                onClosed(completed)
            }
        }
        binding.sourceGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.methodGroup.setStyle(FireflySourceSegments.sheetStyle)
        binding.sourceGroup.onItemSelected = { item ->
            val cap = model.state.value.capabilities?.sources?.firstOrNull { it.source == item.id }
            if (cap != null && (cap.qr || cap.sms)) model.choose(item.id, if (cap.qr) "qr" else "sms")
        }
        binding.methodGroup.onItemSelected = { item -> model.choose(model.state.value.source, item.id) }
        binding.localConceptButton.setOnClickListener {
            val s = model.state.value
            if (s.busy || s.loginRequired || updateCredentialId != null || s.capabilities?.sources?.any { it.source == "kg-lite" && it.clientLogin == true } != true) return@setOnClickListener
            dismiss()
            activity.startActivity(android.content.Intent(activity, cn.partialy.pm.activity.ConceptVipActivity::class.java))
        }
        binding.primaryButton.setOnClickListener {
            val state = model.state.value
            when {
                state.loginRequired -> { dismiss(); LoginActivity.start(activity) }
                state.capabilities == null -> model.load()
                qrData != null && (state.session?.expiresAt ?: 0) > System.currentTimeMillis() -> saveQr()
                else -> startWithConsent(allowConsent = true)
            }
        }
        binding.refreshButton.setOnClickListener { startWithConsent(allowConsent = false) }
        binding.sendSms.setOnClickListener {
            val phone = binding.phoneInput.text?.toString()?.trim().orEmpty()
            if (!phone.matches(Regex("1\\d{10}"))) PmMessage.warning(activity,"请输入有效手机号")
            else model.send(phone)
        }
        binding.verifySms.setOnClickListener {
            val code = binding.codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("\\d{4,8}"))) PmMessage.warning(activity,"请输入有效验证码")
            else { model.verify(code); binding.codeInput.text?.clear() }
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

    private fun startWithConsent(allowConsent: Boolean) {
        val state = model.state.value
        val caps = state.capabilities ?: return
        if (!state.consentAccepted) {
            if (!allowConsent || renderedConsentVersion != caps.consentVersion) return
            model.acceptConsent(caps.consentVersion)
        }
        model.start()
    }
    private fun render(s: ContributionLoginUiState) {
        val cap = s.capabilities?.sources.orEmpty().associateBy { it.source }
        val selected = cap[s.source]
        binding.localConceptButton.isVisible = updateCredentialId == null && !s.loginRequired && cap["kg-lite"]?.clientLogin == true
        binding.localConceptButton.isEnabled = !s.busy && !saving
        val methodAvailable = if (s.method == "sms") selected?.sms == true else selected?.qr == true
        binding.sourceGroup.submitItems(FireflySourceSegments.items { id ->
            !s.busy && cap[id]?.let { it.qr || it.sms } == true
        }, s.source)
        binding.methodGroup.isVisible = selected?.sms == true
        binding.methodGroup.submitItems(listOf(
            PmSegmentItem("qr", getString(R.string.contribution_qr), !s.busy && selected?.qr == true),
            PmSegmentItem("sms", getString(R.string.contribution_sms), !s.busy && selected?.sms == true),
        ), s.method)
        if(lastSource != s.source) {
            binding.phoneInput.text?.clear(); binding.codeInput.text?.clear(); lastSource=s.source
        }
        val session=s.session
        val state=session?.state
        val expired=(session?.expiresAt ?: Long.MAX_VALUE) <= System.currentTimeMillis() && state in setOf("WAIT_SCAN","WAIT_CONFIRM","SMS_SENT","READY")
        val validQr= session?.qrImage?.takeIf { !expired && state in setOf("WAIT_SCAN","WAIT_CONFIRM") }
        if (validQr != qrData) {
            binding.qrImage.setImageDrawable(null)
            qrBitmap?.recycle(); qrBitmap=null; qrData=null
            if (validQr != null) runCatching { ContributionQrAlbumSaver.decode(validQr) }.onSuccess {
                qrBitmap=it; qrData=validQr; binding.qrImage.setImageBitmap(it)
            }
        }
        binding.qrFrame.isVisible=qrData!=null
        binding.loadingView.isVisible=s.busy || state=="VALIDATING" || state=="AUTHORIZED"
        binding.smsFields.isVisible=s.method=="sms" && !expired && state in setOf("READY","SMS_SENT")
        binding.phoneInput.isEnabled=state=="READY"&&!s.busy
        binding.codeInput.isEnabled=state=="SMS_SENT"&&!s.busy
        binding.sendSms.isEnabled=state=="READY"&&!s.busy
        binding.verifySms.isEnabled=state=="SMS_SENT"&&!s.busy
        binding.statusText.text=when {
            s.loginRequired -> "请先登录 Pisa Music"
            s.capabilities==null && s.busy -> "正在加载"
            s.capabilities==null -> "加载失败"
            selected?.let { it.qr || it.sms } != true -> "该音源投稿暂未开放"
            !methodAvailable -> "该授权方式暂未开放"
            expired -> "授权会话已过期"
            state=="WAIT_SCAN" -> "等待扫码"
            state=="WAIT_CONFIRM" -> "已扫码，请在音乐 App 中确认"
            state=="READY" -> "输入手机号"
            state=="SMS_SENT" -> "请输入短信验证码"
            state=="VALIDATING" || state=="AUTHORIZED" -> "正在校验会员资格"
            state=="COMPLETED" -> when(session?.result?.decision) {
                "approved" -> when {
                    session?.result?.refreshScheduled == true -> "参与成功，已安排自动刷新"
                    session?.result?.enabled == true -> "参与成功"
                    else -> "审核通过，账号暂未启用"
                }
                "pending" -> "等待审核"
                "no_vip" -> "该账号未开通会员"
                "expired" -> "授权或会员已过期"
                else -> "授权已处理"
            }
            state=="ACTION_REQUIRED" -> "需要官方额外验证，请改用扫码"
            state=="FAILED" || state=="REJECTED" -> "授权未完成"
            state=="EXPIRED" -> "二维码已过期"
            s.busy -> "正在获取授权"
            else -> ""
        }
        binding.statusText.isVisible = binding.statusText.text.isNotBlank()
        binding.hintText.text=s.error ?: session?.result?.reason ?: if (qrData != null) getString(R.string.contribution_scan_hint) else ""
        binding.hintText.isVisible = binding.hintText.text.isNotBlank()
        val canStartAuthorization = !s.consentAccepted && !s.loginRequired && s.capabilities != null && methodAvailable && qrData == null && !binding.smsFields.isVisible
        renderedConsentVersion = if (canStartAuthorization) s.capabilities?.consentVersion else null
        binding.primaryButton.isVisible=!binding.smsFields.isVisible
        binding.primaryButton.text=when {
            s.loginRequired->"去登录"
            s.capabilities==null->"重新加载"
            qrData!=null->getString(R.string.contribution_save_qr)
            state=="COMPLETED"->"继续参与"
            s.method=="sms"->"开始手机号登录"
            else->getString(R.string.contribution_get_qr)
        }
        binding.primaryButton.isEnabled=!s.busy&&!saving&&(s.loginRequired||s.capabilities==null||methodAvailable)&&state!="VALIDATING"&&state!="AUTHORIZED"
        binding.refreshButton.isVisible=qrData!=null
        binding.refreshButton.isEnabled=!s.busy&&!saving
        renderTimer()
    }
    private fun renderTimer() {
        val s=model.state.value.session ?: return
        if(s.state !in setOf("WAIT_SCAN","WAIT_CONFIRM")) return
        val seconds=((s.expiresAt-System.currentTimeMillis()).coerceAtLeast(0L)+999)/1000
        if(seconds<=0 && qrData!=null) { render(model.state.value); return }
        if(seconds>0 && qrData!=null) {
            val label=if(s.state=="WAIT_CONFIRM") "已扫码，请确认" else "等待扫码"
            binding.statusText.text=String.format(Locale.ROOT,"%s · %02d:%02d",label,seconds/60,seconds%60)
        }
    }
    private fun saveQr() {
        val image=qrData?:return
        val s=model.state.value.session?:return
        if(saving)return
        saving=true;binding.primaryButton.isEnabled=false;binding.refreshButton.isEnabled=false
        scope.launch {
            try {
                ContributionQrAlbumSaver.save(activity,image,s.source,s.expiresAt)
                PmMessage.success(activity,R.string.contribution_saved)
            } catch(c:CancellationException){throw c}
            catch(e:Exception){PmMessage.error(activity,e.message?:"保存失败")}
            finally {saving=false;if (!closed) render(model.state.value)}
        }
    }
}
