package cn.partialy.pm.nfc.ui

import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.nfc.hardware.NfcTagWriter
import cn.partialy.pm.nfc.playback.NfcTargetVerifier
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@AndroidEntryPoint
class NfcWriteActivity : BaseActivity() {
    @Inject lateinit var verifier: NfcTargetVerifier
    private val adapter by lazy { NfcAdapter.getDefaultAdapter(this) }
    private lateinit var status: TextView
    private lateinit var preview: TextView
    private lateinit var verify: Button
    private lateinit var start: Button
    private lateinit var cancel: Button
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_nfc_write)
        read = intent.getBooleanExtra("read", false)
        raw = intent.getStringExtra("uri")
        action = raw?.let(NfcActionProtocol::parse)
        if (!read && action == null) { finish(); return }
        findViewById<TextView>(R.id.nfcTitle).text = if (read) "读取 NFC 标签" else "写入 NFC 音乐贴纸"
        findViewById<View>(R.id.nfcBack).setOnClickListener { finish() }
        preview = findViewById(R.id.nfcPreview)
        status = findViewById(R.id.nfcStatus)
        verify = findViewById(R.id.nfcVerify)
        start = findViewById(R.id.nfcStart)
        cancel = findViewById(R.id.nfcCancel)
        preview.text = if (read) "靠近贴纸，查看绑定的播放动作" else listOf(intent.getStringExtra("title"), intent.getStringExtra("subtitle")).filterNotNull().filter(String::isNotBlank).joinToString("\n")
        verify.visibility = if (action is NfcAction.PlaySong) View.VISIBLE else View.GONE
        verify.setOnClickListener { verifyTarget(false) }
        start.setOnClickListener {
            if (adapter == null) { status.text = "当前设备不支持 NFC"; return@setOnClickListener }
            if (adapter?.isEnabled != true) { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)); return@setOnClickListener }
            if (action is NfcAction.PlaySong && !verificationCurrent()) verifyTarget(true)
            else beginWaiting()
        }
        cancel.setOnClickListener {
            generation++
            stopWaiting()
            verifying?.cancel()
            finish()
        }
        status.text = when {
            adapter == null -> "当前设备不支持 NFC"
            adapter?.isEnabled != true -> "请先开启 NFC"
            action is NfcAction.PlaySong -> "歌曲信息未校验"
            else -> "准备好 NFC 贴纸"
        }
        start.text = if (read) "开始读取" else "开始写入"
        render()
    }

    private fun account() = PmLoggerRuntime.currentAccountScope(this)

    private fun verifyTarget(thenWrite: Boolean) {
        val target = action as? NfcAction.PlaySong ?: return
        if (verifying?.isActive == true || waiting || busy.get()) return
        val scope = account()
        val runtime = runtimeConfigManager.getRuntimeBootstrapState()
        val generation = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        verified = false
        status.text = "正在校验歌曲信息…"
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
                status.text = "校验通过，歌曲 ID 匹配一致"
                preview.text = "${song.name}\n${song.artist} · ${target.source.uppercase()}\nID：${target.id}"
                log("nfc_target_verify_success")
                if (thenWrite && resumed) beginWaiting()
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                status.text = error.message?.takeIf { it in setOf("前20首搜索结果中未找到该歌曲", "歌曲信息不完整或 ID 不一致", "当前音源已停用", "酷我 W 搜索已停用", "账号或配置已变化，请重新校验", "未找到指定歌曲") }
                    ?: "校验失败，请检查网络或重新选择歌曲"
                log("nfc_target_verify_failed")
            } finally {
                loading.dismiss()
                verify.isEnabled = !waiting
                start.isEnabled = !waiting && adapter != null
            }
        }
    }

    private fun beginWaiting() {
        if (!resumed || adapter?.isEnabled != true || busy.get()) return
        waiting = true
        confirmed = null
        verifyOnly = false
        verificationUid = null
        status.text = if (read) "请将手机靠近 NFC 贴纸" else "请将贴纸靠近手机背部"
        render()
        enableReader()
    }

    private fun enableReader() {
        if (!resumed || adapter?.isEnabled != true) return
        val token = generation
        adapter?.enableReaderMode(this, { tag ->
            if (busy.compareAndSet(false, true)) {
                runOnUiThread {
                    if (token != generation || !resumed || !waiting) { busy.set(false); return@runOnUiThread }
                    processTag(tag, token)
                }
            }
        }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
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
                status.text = if (read) "正在读取…" else if (only) "正在回读校验…" else "正在写入并校验…"
                val result = withContext(Dispatchers.IO) {
                    if (read) NfcTagWriter.read(tag) else NfcTagWriter.write(tag, NfcTagWriter.message(requireNotNull(raw), packageName), confirm, only)
                }
                if (token != generation || !resumed) return@launch
                when (result) {
                    is String -> { stopWaiting(); preview.text = result; status.text = "读取成功，不会自动播放"; log("nfc_tag_read_success") }
                    NfcTagWriter.Outcome.Success -> {
                        stopWaiting(); confirmed = null; verifyOnly = false; verificationUid = null
                        status.text = "写入成功，已回读校验"; start.text = "继续写入"; log("nfc_tag_write_success")
                        PmMessage.success(this@NfcWriteActivity, "写入成功")
                    }
                    NfcTagWriter.Outcome.VerifyAgain -> {
                        verifyOnly = true; verificationUid = tag.id.copyOf()
                        status.text = "已格式化，请移开并重新靠近标签，完成回读校验"
                    }
                    is NfcTagWriter.Outcome.ConfirmOverwrite -> {
                        stopWaiting()
                        PmMinimalDialog.show(this@NfcWriteActivity, title = "覆盖已有标签？",
                            message = "该标签已有其他内容，覆盖后原内容将被替换。",
                            onConfirm = {
                                confirmed = result; waiting = true
                                status.text = "请重新靠近刚才确认的标签"
                                render(); enableReader()
                            })
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (token == generation && resumed) {
                    stopWaiting()
                    status.text = error.message?.takeIf { it.length < 80 && it.any { c -> c in '\u4e00'..'\u9fff' } } ?: "标签读写失败，请重新靠近"
                    log("nfc_tag_write_failed")
                }
            } finally { busy.set(false); render() }
        }
    }

    private fun log(event: String) {
        PmLoggerRuntime.getOrNull()?.info(LogCategory.SYSTEM, event, accountScope = account())
    }

    private fun render() {
        if (!::start.isInitialized) return
        start.isEnabled = !waiting && !busy.get() && verifying?.isActive != true && adapter != null
        verify.isEnabled = !waiting && !busy.get() && verifying?.isActive != true
    }

    private fun stopWaiting() {
        // 保持 Reader Mode 直到页面退出，防止贴纸未移开时重新触发系统播放入口。
        waiting = false
        render()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (::status.isInitialized && adapter?.isEnabled == false) status.text = "请先开启 NFC"
        enableReader()
        render()
    }

    override fun onPause() {
        resumed = false
        generation++
        stopWaiting()
        adapter?.disableReaderMode(this)
        verifying?.cancel()
        super.onPause()
    }
}
