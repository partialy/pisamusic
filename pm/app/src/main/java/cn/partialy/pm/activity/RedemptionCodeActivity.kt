package cn.partialy.pm.activity

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.core.text.HtmlCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import kotlin.math.ceil
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityRedemptionCodeBinding
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.redemption.RedemptionCode
import cn.partialy.pm.network.redemption.RedemptionRepository
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import coil.load
import coil.transform.CircleCropTransformation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class RedemptionCodeActivity : BaseActivity() {
    @Inject lateinit var redemption: RedemptionRepository
    @Inject lateinit var quotas: SongDownloadQuotaRepository
    @Inject lateinit var config: ConfigManager
    private lateinit var binding: ActivityRedemptionCodeBinding
    private var busy = false
    private var quotaJob: Job? = null
    private var displayedOwner: RedemptionRepository.Owner? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityRedemptionCodeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(!night, !night)
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.topBar.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            binding.scroll.updatePadding(bottom = bars.bottom)
        }
        binding.headerGlass.bindBackdropSource(binding.backdrop)
        binding.topBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateHeader() }
        binding.scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> updateHeader() })
        binding.back.setOnClickListener { finish() }
        binding.login.setOnClickListener { LoginActivity.start(this) }
        binding.paste.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) binding.code.setText(RedemptionCode.normalize(clip.getItemAt(0).coerceToText(this).toString()))
        }
        binding.clear.setOnClickListener { binding.code.text?.clear() }
        binding.code.setOnFocusChangeListener { _, focused ->
            if (!focused) binding.code.setText(RedemptionCode.normalize(binding.code.text.toString()))
        }
        binding.code.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        binding.submit.setOnClickListener { submit() }
        binding.ruleRetry.setOnClickListener { loadRules() }
        loadRules()
    }

    override fun onResume() {
        super.onResume()
        binding.headerGlass.applyAppearanceFromPrefs()
        updateHeader()
        val owner = redemption.owner()
        if (displayedOwner != owner) binding.result.isVisible = false
        displayedOwner = owner
        renderAccount()
        loadQuota()
    }

    private fun updateHeader() {
        val height = binding.topBar.height
        if (height <= 0) return
        if (binding.scroll.paddingTop != height) binding.scroll.updatePadding(top = height)
        val glass = binding.headerGlass
        glass.activeSolidHeightPx = height.toFloat()
        val total = height + ceil(glass.effectiveFeatherHeightPx).toInt()
        if (glass.layoutParams.height != total) glass.updateLayoutParams { this.height = total }
        glass.glassProgress = (binding.scroll.scrollY / (24f * resources.displayMetrics.density)).coerceIn(0f, 1f)
        if (glass.glassProgress > 0f) glass.notifyBackdropChanged()
    }

    private fun renderAccount() {
        val session = AccountSessionStore.read(this)
        binding.nickname.text = if (session.loggedIn) session.user.nickname.ifBlank { session.user.username } else "游客模式"
        binding.status.text = if (!session.loggedIn) "登录后兑换奖励" else if (session.vipActive) "特权有效" else "普通账号"
        binding.login.isVisible = !session.loggedIn
        binding.avatar.load(if (session.loggedIn) config.resolveSystemUrl(session.user.avatarUrl.ifBlank { session.user.avatar }) else null) {
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            fallback(R.drawable.ic_pm_icon)
            transformations(CircleCropTransformation())
        }
    }

    private fun loadQuota() {
        quotaJob?.cancel()
        val owner = redemption.owner()
        binding.quota.isVisible = owner != null
        binding.quota.text = "额外下载次数：—"
        if (owner == null) return
        quotaJob = lifecycleScope.launch {
            try {
                val quota = quotas.queryCurrentQuota()
                if (redemption.owner() == owner) binding.quota.text = "额外下载次数：${quota.extraRemaining}"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* 余额未知，不显示为零 */ }
        }
    }

    private fun loadRules() {
        binding.ruleRetry.isVisible = false
        binding.ruleLoading.isVisible = true
        binding.rules.text = ""
        lifecycleScope.launch {
            try {
                val html = redemption.getRules().take(100_000)
                    .replace(Regex("(?is)<(script|style|iframe|object|svg|math|template)\\b[^>]*>.*?(</\\1\\s*>|$)"), "")
                    .replace(Regex("(?is)<img\\b[^>]*>"), "")
                    .replace(Regex("(?i)<li\\b[^>]*>"), "<p>• ")
                    .replace(Regex("(?i)</li\\s*>"), "</p>")
                binding.rules.text = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim().ifBlank { "暂无兑换规则" }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                binding.rules.text = "规则加载失败"
                binding.ruleRetry.isVisible = true
            } finally { binding.ruleLoading.isVisible = false }
        }
    }

    private fun submit() {
        if (busy) return
        val owner = redemption.owner() ?: run { LoginActivity.start(this); return }
        val code = RedemptionCode.normalize(binding.code.text.toString())
        binding.code.setText(code)
        if (!RedemptionCode.valid(code)) {
            showResult("兑换码须为 4–32 位字母、数字、下划线或短横线", false)
            return
        }
        busy = true
        setBusy(true)
        binding.result.isVisible = false
        lifecycleScope.launch {
            try {
                val reward = redemption.redeem(owner, code)
                if (redemption.owner() != owner) return@launch
                val text = "兑换成功，已获得 ${reward.rewardAmount}" +
                    if (reward.rewardType == "vip") " 天 VIP" else " 次额外下载次数"
                showResult(text, true)
                binding.code.text?.clear()
                try { redemption.refreshAccount(owner) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (redemption.owner() == owner) showResult("$text（账号信息暂未刷新）", true) }
                if (redemption.owner() == owner) { renderAccount(); loadQuota() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (redemption.owner() == owner) showResult(error.message ?: "兑换失败，请稍后重试", false)
            } finally {
                busy = false
                setBusy(false)
            }
        }
    }

    private fun showResult(text: String, success: Boolean) {
        binding.result.text = (if (success) "✓ " else "提示：") + text
        binding.result.isVisible = true
    }

    private fun setBusy(value: Boolean) {
        binding.submit.isEnabled = !value
        binding.code.isEnabled = !value
        binding.paste.isEnabled = !value
        binding.clear.isEnabled = !value
        binding.submit.text = if (value) "兑换中…" else "立即兑换"
        binding.submitLoading.isVisible = value
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, RedemptionCodeActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
