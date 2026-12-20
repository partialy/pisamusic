package cn.partialy.pm.nfc.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.nfc.hardware.NfcTagWriter
import cn.partialy.pm.nfc.playback.NfcTargetVerifier
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@AndroidEntryPoint
class NfcWriteActivity : BaseActivity() {
    @Inject lateinit var verifier: NfcTargetVerifier
    private val adapter by lazy { NfcAdapter.getDefaultAdapter(this) }
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private lateinit var status: TextView
    private lateinit var preview: TextView
    private lateinit var verify: TextView
    private lateinit var start: TextView
    private lateinit var cancel: TextView
    private var verifySpacer: View? = null
    private var statusPill: View? = null
    private var emblemBg: View? = null
    private var verifyBadge: TextView? = null
    private var stageHint: TextView? = null
    private var targetCard: View? = null
    private var targetKind: TextView? = null
    private var pulseInner: View? = null
    private var pulseOuter: View? = null
    private var pulseAnimator: AnimatorSet? = null
    private var action: NfcAction? = null
    private var raw: String? = null
    private var read = false
    private var verified = false
    private var verifiedAccount: String? = null
    private var verifiedGeneration = -1L
    private var verifiedRuntime: cn.partialy.pm.network.config.ConfigManager.RuntimeBootstrapState? = null
    private fun verificationCurrent() = verified && verifiedAccount == account() &&
        verifiedGeneration == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration &&
        verifiedRuntime == runtimeConfigManager.getRuntimeBootstrapState()
    private var verifying: Job? = null
    private var waiting = false
    private var verifyOnly = false
    private var verificationUid: ByteArray? = null
    private var confirmed: NfcTagWriter.Outcome.ConfirmOverwrite? = null
    private var resumed = false
    private val busy = AtomicBoolean(false)
    private var generation = 0L

    private enum class VisualTone { BRAND, SUCCESS, WARN, ERROR }
    private var currentTone = VisualTone.BRAND

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        val refreshed = layoutMode == SettingsPrefs.LayoutMode.Refreshed
        val contentView = layoutInflater.inflate(
            if (refreshed) R.layout.activity_nfc_write_refreshed else R.layout.activity_nfc_write,
            null,
        )
        setDrawerContentView(contentView, savedInstanceState)
        super.onCreate(savedInstanceState)

        read = intent.getBooleanExtra("read", false)
        raw = intent.getStringExtra("uri")
        action = raw?.let(NfcActionProtocol::parse)
        if (!read && action == null) {
            finish()
            return
        }

        val pageTitle = if (read) "读取 NFC 标签" else "写入 NFC 音乐贴纸"
        if (refreshed) {
            val root = findViewById<ViewGroup>(R.id.nfcWriteRoot)
            val scroll = findViewById<View>(R.id.nfcWriteScroll)
            val dock = findViewById<View>(R.id.nfcBottomDock)
            val baseDockBottom = dock.paddingBottom
            findViewById<MaterialToolbar>(R.id.toolbar).apply {
                title = pageTitle
                setNavigationOnClickListener { finish() }
            }
            var lastTop = 0
            var lastBottom = 0
            fun syncScrollPadding() {
                val dockHeight = dock.height.takeIf { it > 0 } ?: (128 * resources.displayMetrics.density).toInt()
                scroll.updatePadding(top = lastTop, bottom = dockHeight + lastBottom)
            }
            dock.doOnLayout { syncScrollPadding() }
            header = SettingsHeaderController(
                activity = this,
                root = root,
                scroll = scroll,
                applyContentInsets = { topPx, bottomPx ->
                    lastTop = topPx
                    lastBottom = bottomPx
                    dock.updatePadding(bottom = baseDockBottom + bottomPx)
                    syncScrollPadding()
                },
            )
            verifySpacer = findViewById(R.id.nfcVerifySpacer)
            statusPill = findViewById(R.id.nfcStatusPill)
            emblemBg = findViewById(R.id.nfcEmblemBg)
            verifyBadge = findViewById(R.id.nfcVerifyBadge)
            stageHint = findViewById(R.id.nfcStageHint)
            targetCard = findViewById(R.id.nfcTargetCard)
            targetKind = findViewById(R.id.nfcTargetKind)
            pulseInner = findViewById(R.id.nfcPulseInner)
            pulseOuter = findViewById(R.id.nfcPulseOuter)
            bindRefreshedTargetStyle()
        } else {
            findViewById<TextView>(R.id.nfcTitle).text = pageTitle
            findViewById<View>(R.id.nfcBack).setOnClickListener { finish() }
        }

        preview = findViewById(R.id.nfcPreview)
        status = findViewById(R.id.nfcStatus)
        verify = findViewById(R.id.nfcVerify)
        start = findViewById(R.id.nfcStart)
        cancel = findViewById(R.id.nfcCancel)

        preview.text = if (read) {
            "靠近贴纸，查看绑定的播放动作"
        } else {
            listOf(intent.getStringExtra("title"), intent.getStringExtra("subtitle"))
                .filterNotNull()
                .filter(String::isNotBlank)
                .joinToString("\n")
        }

        val showVerify = action is NfcAction.PlaySong
        verify.isVisible = showVerify
        verifySpacer?.isVisible = showVerify
        verify.setOnClickListener { verifyTarget(false) }
        start.setOnClickListener {
            if (adapter == null) {
                setStatus("当前设备不支持 NFC", VisualTone.ERROR, "未检测到 NFC 硬件模块，无法执行标签读写。")
                return@setOnClickListener
            }
            if (adapter?.isEnabled != true) {
                startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                return@setOnClickListener
            }
            if (action is NfcAction.PlaySong && !verificationCurrent()) verifyTarget(true)
            else beginWaiting()
        }
        cancel.setOnClickListener {
            generation++
            stopWaiting()
            verifying?.cancel()
            finish()
        }

        when {
            adapter == null -> setStatus("当前设备不支持 NFC", VisualTone.ERROR, "未检测到 NFC 硬件模块，无法执行标签读写。")
            adapter?.isEnabled != true -> setStatus("请先开启 NFC", VisualTone.WARN, "点击下方按钮前往系统设置打开 NFC 开关后返回。")
            action is NfcAction.PlaySong -> setStatus("歌曲信息未校验", VisualTone.WARN, "单曲写入前会自动核对音源与歌曲 ID，避免写入失效曲目。")
            else -> setStatus(
                if (read) "准备好读取 NFC 贴纸" else "准备好 NFC 贴纸",
                VisualTone.BRAND,
                if (read) "点击开始读取后，将手机背部贴近需要检查的 NFC 标签。" else "点击开始写入后，将贴纸靠近手机背部 NFC 感应区域。",
            )
        }
        start.text = if (read) "开始读取" else "开始写入"
        render()
    }

    private fun bindRefreshedTargetStyle() {
        when {
            read -> {
                targetCard?.setBackgroundResource(R.drawable.bg_mine_card_emerald)
                targetKind?.text = "标签读卡模式"
                findViewById<TextView>(R.id.nfcTipsHeading)?.text = "读取说明"
                findViewById<TextView>(R.id.nfcTipsBody)?.text =
                    "1. 点击「开始读取」进入读卡等待，将手机背部贴近 NFC 贴纸。\n2. 读取结果仅在上方展示，不会自动触发播放。"
            }
            action is NfcAction.PlaySong -> {
                targetCard?.setBackgroundResource(R.drawable.bg_mine_card_sky)
                targetKind?.text = "待写入动作 · 播放单曲"
                verifyBadge?.isVisible = true
            }
            action is NfcAction.PlayPlaylist -> {
                targetCard?.setBackgroundResource(R.drawable.bg_mine_card_sky)
                targetKind?.text = "待写入动作 · 播放歌单"
            }
            action is NfcAction.PlayFavorites -> {
                targetCard?.setBackgroundResource(R.drawable.bg_mine_card_rose)
                targetKind?.text = "待写入动作 · 播放收藏"
            }
        }
    }

    private fun setStatus(text: String, tone: VisualTone, hint: String? = null) {
        status.text = text
        currentTone = tone
        if (hint != null) stageHint?.text = hint
        applyVisualTone(tone)
    }

    private fun applyVisualTone(tone: VisualTone) {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed) return
        when (tone) {
            VisualTone.BRAND -> {
                emblemBg?.setBackgroundResource(R.drawable.bg_mine_icon_sky)
                statusPill?.setBackgroundResource(R.drawable.bg_settings_pill_btn_brand_soft)
                status.setTextColor(ContextCompat.getColor(this, R.color.search_brand))
            }
            VisualTone.SUCCESS -> {
                emblemBg?.setBackgroundResource(R.drawable.bg_mine_icon_emerald)
                statusPill?.setBackgroundResource(R.drawable.bg_settings_pill_emerald_soft)
                status.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_emerald_fg))
            }
            VisualTone.WARN -> {
                emblemBg?.setBackgroundResource(R.drawable.bg_mine_icon_amber)
                statusPill?.setBackgroundResource(R.drawable.bg_settings_icon_pill_amber)
                status.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_amber_fg))
            }
            VisualTone.ERROR -> {
                emblemBg?.setBackgroundResource(R.drawable.bg_mine_icon_rose)
                statusPill?.setBackgroundResource(R.drawable.bg_settings_pill_btn_danger_soft)
                status.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_rose_fg))
            }
        }
        verifyBadge?.takeIf { action is NfcAction.PlaySong }?.let { badge ->
            if (verificationCurrent()) {
                badge.text = "已校验 · ID 一致"
                badge.setBackgroundResource(R.drawable.bg_settings_pill_emerald_soft)
                badge.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_emerald_fg))
            } else {
                badge.text = "未校验"
                badge.setBackgroundResource(R.drawable.bg_settings_icon_pill_amber)
                badge.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_amber_fg))
            }
        }
    }

    private fun updatePulseAnimation(active: Boolean) {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed) return
        val inner = pulseInner ?: return
        val outer = pulseOuter ?: return
        if (!active || !ValueAnimator.areAnimatorsEnabled()) {
            pulseAnimator?.cancel()
            pulseAnimator = null
            inner.scaleX = 1f
            inner.scaleY = 1f
            inner.alpha = 0.5f
            outer.scaleX = 1f
            outer.scaleY = 1f
            outer.alpha = 0.25f
            return
        }
        if (pulseAnimator?.isRunning == true) return
        fun makeRing(view: View, delayMs: Long): AnimatorSet = AnimatorSet().apply {
            val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.82f, 1.24f).apply {
                repeatCount = ValueAnimator.INFINITE
                duration = 1600L
            }
            val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.82f, 1.24f).apply {
                repeatCount = ValueAnimator.INFINITE
                duration = 1600L
            }
            val al = ObjectAnimator.ofFloat(view, View.ALPHA, 0.72f, 0f).apply {
                repeatCount = ValueAnimator.INFINITE
                duration = 1600L
            }
            playTogether(sx, sy, al)
            startDelay = delayMs
            interpolator = DecelerateInterpolator()
        }
        pulseAnimator = AnimatorSet().apply {
            playTogether(makeRing(inner, 0L), makeRing(outer, 650L))
            start()
        }
    }

    private fun account() = PmLoggerRuntime.currentAccountScope(this)

    private fun verifyTarget(thenWrite: Boolean) {
        val target = action as? NfcAction.PlaySong ?: return
        if (verifying?.isActive == true || waiting || busy.get()) return
        val scope = account()
        val runtime = runtimeConfigManager.getRuntimeBootstrapState()
        val generation = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        verified = false
        setStatus("正在校验歌曲信息…", VisualTone.BRAND, "正在核对当前音源与曲目 ID，请稍候。")
        verify.isEnabled = false
        start.isEnabled = false
        val loading = PmLoadingDialog.show(this, "正在校验歌曲信息…", timeoutMs = null)
        verifying = lifecycleScope.launch {
            try {
                log("nfc_target_verify_started")
                val song = verifier.verify(target)
                check(scope == account() && generation == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration && runtime == runtimeConfigManager.getRuntimeBootstrapState()) { "账号或配置已变化，请重新校验" }
                verified = true
                verifiedAccount = scope
                verifiedGeneration = generation
                verifiedRuntime = runtime
                setStatus("校验通过，歌曲 ID 匹配一致", VisualTone.SUCCESS, "曲目信息已确认可用，点击开始写入后贴近 NFC 贴纸。")
                preview.text = "${song.name}\n${song.artist} · ${target.source.uppercase()}\nID：${target.id}"
                log("nfc_target_verify_success")
                if (thenWrite && resumed) beginWaiting()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val msg = error.message?.takeIf {
                    it in setOf(
                        "前20首搜索结果中未找到该歌曲",
                        "歌曲信息不完整或 ID 不一致",
                        "当前音源已停用",
                        "酷我 W 搜索已停用",
                        "账号或配置已变化，请重新校验",
                        "未找到指定歌曲",
                    )
                } ?: "校验失败，请检查网络或重新选择歌曲"
                setStatus(msg, VisualTone.ERROR)
                log("nfc_target_verify_failed")
            } finally {
                loading.dismiss()
                render()
            }
        }
    }

    private fun beginWaiting() {
        if (!resumed || adapter?.isEnabled != true || busy.get()) return
        waiting = true
        confirmed = null
        verifyOnly = false
        verificationUid = null
        setStatus(
            if (read) "请将手机靠近 NFC 贴纸" else "请将贴纸靠近手机背部",
            VisualTone.BRAND,
            if (read) "保持贴纸靠近感应区域直至读取完成。" else "保持贴纸贴紧手机背部，写入期间请勿移开。",
        )
        render()
        enableReader()
    }

    private fun enableReader() {
        if (!resumed || adapter?.isEnabled != true) return
        val token = generation
        adapter?.enableReaderMode(
            this,
            { tag ->
                if (busy.compareAndSet(false, true)) {
                    runOnUiThread {
                        if (token != generation || !resumed || !waiting) {
                            busy.set(false)
                            return@runOnUiThread
                        }
                        processTag(tag, token)
                    }
                }
            },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V,
            null,
        )
    }

    private fun processTag(tag: Tag, token: Long) {
        lifecycleScope.launch {
            try {
                if (!read && action is NfcAction.PlaySong) check(verificationCurrent()) { "请重新校验歌曲" }
                if (verifyOnly) check(verificationUid?.contentEquals(tag.id) == true) { "请靠近刚才写入的标签" }
                if (confirmed != null) check(confirmed?.uid?.contentEquals(tag.id) == true) { "请靠近刚才确认的标签" }
                val confirm = confirmed
                val only = verifyOnly
                if (!read && !only) log("nfc_tag_write_started")
                setStatus(
                    if (read) "正在读取…" else if (only) "正在回读校验…" else "正在写入并校验…",
                    VisualTone.BRAND,
                )
                val result = withContext(Dispatchers.IO) {
                    if (read) NfcTagWriter.read(tag) else NfcTagWriter.write(tag, NfcTagWriter.message(requireNotNull(raw), packageName), confirm, only)
                }
                if (token != generation || !resumed) return@launch
                when (result) {
                    is String -> {
                        stopWaiting()
                        preview.text = result
                        targetKind?.text = "已读取标签内容"
                        setStatus("读取成功，不会自动播放", VisualTone.SUCCESS, "上方卡片已展示解析出的完整内容，可再次读取其他标签。")
                        log("nfc_tag_read_success")
                    }
                    NfcTagWriter.Outcome.Success -> {
                        stopWaiting()
                        confirmed = null
                        verifyOnly = false
                        verificationUid = null
                        setStatus("写入成功，已回读校验", VisualTone.SUCCESS, "贴纸已绑定完成！可直接返回，或继续制作下一张。")
                        start.text = "继续写入"
                        log("nfc_tag_write_success")
                        PmMessage.success(this@NfcWriteActivity, "写入成功")
                    }
                    NfcTagWriter.Outcome.VerifyAgain -> {
                        verifyOnly = true
                        verificationUid = tag.id.copyOf()
                        setStatus(
                            "已格式化，请移开并重新靠近标签，完成回读校验",
                            VisualTone.WARN,
                            "为确保空白标签写入完整，请稍作移开后再次贴近同一张贴纸。",
                        )
                    }
                    is NfcTagWriter.Outcome.ConfirmOverwrite -> {
                        stopWaiting()
                        PmMinimalDialog.show(
                            this@NfcWriteActivity,
                            title = "覆盖已有标签？",
                            message = "该标签已有其他内容，覆盖后原内容将被替换。",
                            onConfirm = {
                                confirmed = result
                                waiting = true
                                setStatus("请重新靠近刚才确认的标签", VisualTone.WARN, "确认覆盖后请再次贴近同一张标签完成写入。")
                                render()
                                enableReader()
                            },
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (token == generation && resumed) {
                    stopWaiting()
                    val msg = error.message?.takeIf { it.length < 80 && it.any { c -> c in '\u4e00'..'\u9fff' } }
                        ?: "标签读写失败，请重新靠近"
                    setStatus(msg, VisualTone.ERROR)
                    log("nfc_tag_write_failed")
                }
            } finally {
                busy.set(false)
                render()
            }
        }
    }

    private fun log(event: String) {
        PmLoggerRuntime.getOrNull()?.info(LogCategory.SYSTEM, event, accountScope = account())
    }

    private fun render() {
        if (!::start.isInitialized) return
        val canInteract = !waiting && !busy.get() && verifying?.isActive != true
        start.isEnabled = canInteract && adapter != null
        verify.isEnabled = canInteract
        start.alpha = if (start.isEnabled) 1f else 0.45f
        verify.alpha = if (verify.isEnabled) 1f else 0.45f
        updatePulseAnimation(waiting || verifying?.isActive == true)
        applyVisualTone(currentTone)
    }

    private fun stopWaiting() {
        // 保持 Reader Mode 直到页面退出，防止贴纸未移开时重新触发系统播放入口。
        waiting = false
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::layoutMode.isInitialized && layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        resumed = true
        header?.refresh()
        if (::status.isInitialized && adapter?.isEnabled == false) {
            setStatus("请先开启 NFC", VisualTone.WARN, "点击下方按钮前往系统设置打开 NFC 开关后返回。")
        }
        enableReader()
        render()
    }

    override fun onPause() {
        resumed = false
        generation++
        stopWaiting()
        updatePulseAnimation(false)
        adapter?.disableReaderMode(this)
        verifying?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        updatePulseAnimation(false)
        header?.release()
        super.onDestroy()
    }
}
