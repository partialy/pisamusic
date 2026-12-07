package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.graphics.Bitmap
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityCredentialContributionLoginBinding
import cn.partialy.pm.ui.credentialcontribution.*
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@AndroidEntryPoint
class CredentialContributionLoginActivity : BaseActivity() {
    private val model: CredentialContributionViewModel by viewModels()
    private lateinit var binding: ActivityCredentialContributionLoginBinding
    private var rendering = false
    private var qrData: String? = null
    private var qrBitmap: Bitmap? = null
    private var saving = false
    private var lastSource: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityCredentialContributionLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.statusBarSpacer.updateLayoutParams { height = bars.top }
            binding.contentScroll.updatePadding(bottom = bars.bottom)
        }
        binding.backButton.setOnClickListener { model.leave(); finish() }
        binding.historyButton.setOnClickListener { CredentialContributionHistoryActivity.start(this) }
        binding.sourceGroup.addOnButtonCheckedListener { _, id, checked ->
            if (checked && !rendering) model.choose(when(id){ R.id.sourceWy -> "wy"; R.id.sourceQq -> "qq"; else -> "kg" })
        }
        binding.methodGroup.addOnButtonCheckedListener { _,id,checked ->
            if (checked && !rendering) model.choose(model.state.value.source, if(id==R.id.methodSms) "sms" else "qr")
        }
        binding.consentLink.setOnClickListener { consent(false) }
        binding.primaryButton.setOnClickListener {
            val state = model.state.value
            when {
                state.loginRequired -> LoginActivity.start(this)
                state.capabilities == null -> model.load()
                qrData != null && (state.session?.expiresAt ?: 0) > System.currentTimeMillis() -> saveQr()
                else -> startWithConsent()
            }
        }
        binding.refreshButton.setOnClickListener { startWithConsent() }
        binding.sendSms.setOnClickListener {
            val phone = binding.phoneInput.text?.toString()?.trim().orEmpty()
            if (!phone.matches(Regex("1\\d{10}"))) PmMessage.warning(this,"请输入有效手机号")
            else model.send(phone)
        }
        binding.verifySms.setOnClickListener {
            val code = binding.codeInput.text?.toString()?.trim().orEmpty()
            if (!code.matches(Regex("\\d{4,8}"))) PmMessage.warning(this,"请输入有效验证码")
            else { model.verify(code); binding.codeInput.text?.clear() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.state.collect { render(it) } }
                launch { while (true) { renderTimer(); model.pollOnce(); delay(2000) } }
            }
        }
    }
    override fun onResume() { super.onResume(); model.load() }
    private fun startWithConsent() {
        if (model.state.value.consentAccepted) model.start() else consent(true)
    }
    private fun consent(startAfter: Boolean) {
        val caps = model.state.value.capabilities ?: return
        PmMinimalDialog.show(this,title=getString(R.string.contribution_consent_title),message=caps.consentText,
            messageGravity=Gravity.START, cancelText=getString(R.string.cancel),confirmText=getString(R.string.contribution_consent_accept),
            onConfirm={ model.acceptConsent(); if(startAfter) model.start() })
    }
    private fun render(s: ContributionLoginUiState) {
        rendering = true
        val cap = s.capabilities?.sources.orEmpty().associateBy { it.source }
        val selected = cap[s.source]
        binding.sourceGroup.check(when(s.source){"wy"->R.id.sourceWy;"qq"->R.id.sourceQq;else->R.id.sourceKg})
        binding.methodGroup.check(if(s.method=="sms") R.id.methodSms else R.id.methodQr)
        binding.sourceKg.isEnabled = !s.busy && cap["kg"]?.qr == true
        binding.sourceWy.isEnabled = !s.busy && cap["wy"]?.qr == true
        binding.sourceQq.isEnabled = !s.busy && cap["qq"]?.qr == true
        binding.methodGroup.isVisible = selected?.sms == true
        binding.methodQr.isEnabled = !s.busy
        binding.methodSms.isEnabled = !s.busy
        binding.brandIcon.setImageResource(when(s.source){"wy"->R.drawable.third_party_wy;"qq"->R.drawable.ic_qq_24;else->R.drawable.third_party_kg})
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
            s.capabilities==null -> "加载投稿配置失败"
            selected?.qr!=true -> "该音源投稿暂未开放"
            expired -> "授权会话已过期"
            state=="WAIT_SCAN" -> "等待扫码"
            state=="WAIT_CONFIRM" -> "已扫码，请在音乐 App 中确认"
            state=="READY" -> "输入手机号"
            state=="SMS_SENT" -> "请输入短信验证码"
            state=="VALIDATING" || state=="AUTHORIZED" -> "正在校验会员资格"
            state=="COMPLETED" -> when(session?.result?.decision) {
                "approved" -> if(session?.result?.enabled == true) "投稿成功" else "审核通过，账号暂未启用"
                "pending" -> "投稿成功，等待审核"
                "no_vip" -> "该账号未开通会员"
                "expired" -> "授权或会员已过期"
                else -> "投稿已处理"
            }
            state=="ACTION_REQUIRED" -> "需要官方额外验证，请改用扫码"
            state=="FAILED" || state=="REJECTED" -> "授权未完成"
            state=="EXPIRED" -> "二维码已过期"
            s.busy -> "正在获取授权"
            else -> if(s.method=="qr") "选择音源后获取二维码" else "手机号验证码登录"
        }
        binding.hintText.text=s.error ?: session?.result?.reason ?: when {
            state=="COMPLETED" && session?.result?.decision=="approved" -> "权益按现有规则结算，可前往我的投稿查看。"
            state=="COMPLETED" && session?.result?.decision=="pending" -> "审核通过后生效，可前往我的投稿查看。"
            s.method=="qr" -> getString(R.string.contribution_scan_hint)
            else -> "使用本人手机号接收验证码并完成授权。"
        }
        binding.primaryButton.isVisible=!binding.smsFields.isVisible
        binding.primaryButton.text=when {
            s.loginRequired->"去登录"
            s.capabilities==null->"重新加载"
            qrData!=null->getString(R.string.contribution_save_qr)
            state=="COMPLETED"->"再次投稿"
            s.method=="sms"->"开始手机号登录"
            else->getString(R.string.contribution_get_qr)
        }
        binding.primaryButton.isEnabled=!s.busy&&!saving&&(s.loginRequired||s.capabilities==null||selected?.qr==true)&&state!="VALIDATING"&&state!="AUTHORIZED"
        binding.refreshButton.isVisible=qrData!=null
        binding.refreshButton.isEnabled=!s.busy&&!saving
        binding.consentLink.isEnabled=s.capabilities!=null&&!s.busy
        rendering=false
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
        lifecycleScope.launch {
            try {
                ContributionQrAlbumSaver.save(this@CredentialContributionLoginActivity,image,s.source,s.expiresAt)
                PmMessage.success(this@CredentialContributionLoginActivity,R.string.contribution_saved)
            } catch(c:CancellationException){throw c}
            catch(e:Exception){PmMessage.error(this@CredentialContributionLoginActivity,e.message?:"保存失败")}
            finally {saving=false;render(model.state.value)}
        }
    }
    override fun onDestroy() {
        binding.qrImage.setImageDrawable(null);qrBitmap?.recycle();qrBitmap=null;qrData=null
        if(isFinishing) model.leave()
        super.onDestroy()
    }
    companion object {
        fun start(context:Context){context.startActivity(Intent(context,CredentialContributionLoginActivity::class.java));AppActivityTransitions.applyForward(context)}
    }
}
