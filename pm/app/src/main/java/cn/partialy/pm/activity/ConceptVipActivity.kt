package cn.partialy.pm.activity

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshRecord
import cn.partialy.pm.conceptvip.auth.DeviceBindingResult
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogLevel
import cn.partialy.pm.conceptvip.checkin.ConceptVipRunLock
import cn.partialy.pm.conceptvip.checkin.ConceptVipSequencedLog
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import cn.partialy.pm.conceptvip.schedule.ConceptVipCheckinService
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.conceptvip.ui.ConceptVipAutoSettingsSheet
import cn.partialy.pm.conceptvip.ui.ConceptVipCalendarSheet
import cn.partialy.pm.conceptvip.ui.ConceptVipLoginSheet
import cn.partialy.pm.databinding.ActivityConceptVipBinding
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** KLAUTO 本地账号管理、官方领取、实时日志、月历与自动定时设置页面。 */
@AndroidEntryPoint
class ConceptVipActivity : BaseActivity() {
    override val defaultActivityTransitionEnabled = false

    @javax.inject.Inject lateinit var configManager: cn.partialy.pm.network.config.ConfigManager

    private lateinit var binding: ActivityConceptVipBinding
    private lateinit var service: ConceptVipService
    private val personal = false
    private lateinit var logArchive: ConceptVipLogArchive

    private var actionBusy = false
    private var activeSheet: BottomSheetDialog? = null
    private var refreshJob: Job? = null

    private var cachedAccounts: List<ConceptVipAccountView> = emptyList()
    private var autoSettings: ConceptVipAutoSettings = ConceptVipAutoSettings()
    private val logEvents = mutableListOf<ConceptVipLogEvent>()
    private val pendingLogs = mutableListOf<ConceptVipSequencedLog>()
    private var loadedLogSeq = -1L
    private var logExpanded = false

    private lateinit var runAllBtn: TextView
    private lateinit var logTitleView: TextView
    private lateinit var logTextView: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var logToggleBtn: TextView

    private val shanghaiFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
    private val localFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!personal) {
            val session = cn.partialy.pm.network.auth.AccountSessionStore.read(this)
            if (!session.loggedIn || session.token.isBlank()) {
                PmMessage.warning(this, "请先登录后使用")
                LoginActivity.start(this)
                finish()
                return
            }
            if (!cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("kl_auto")) {
                PmMessage.warning(this, cn.partialy.pm.network.config.MusicSourceRuntime.PERMISSION_DENIED_MESSAGE)
                finish()
                return
            }
        }
        binding = ActivityConceptVipBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        service = ConceptVipService(this, personal)
        if (!personal) logArchive = ConceptVipLogArchive(this)

        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.applySystemBarsInsets { bars -> binding.root.updatePadding(top = bars.top, bottom = bars.bottom) }
        binding.backButton.setOnClickListener { finish() }
        binding.addButton.setOnClickListener { login(null) }
        binding.autoSettingsButton.setOnClickListener { openAutoSettings() }

        binding.importAccountButton.contentDescription = if (personal) "从 KLAUTO 导入" else "从三方账号导入"
        binding.importAccountButton.setOnClickListener { chooseImport() }
        if (personal) {
            binding.accountPageTitle.text = "KL 三方账号"
            binding.autoSettingsButton.isVisible = false
            binding.summaryBanner.isVisible = false
            binding.actionRow.isVisible = false
            binding.logSection.isVisible = false
        } else {
            buildTopActions()
            buildLogSection()
            observeRunStateAndLogs()
            loadInitialLogs()
            verifyKlAutoOnEnter()
        }
        refresh()
    }

    private fun verifyKlAutoOnEnter() {
        lifecycleScope.launch {
            val token = cn.partialy.pm.network.auth.AccountSessionStore.read(this@ConceptVipActivity).token
            when (configManager.verifyKlAutoLivePermission(token)) {
                cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.UNAUTHENTICATED -> {
                    PmMessage.warning(this@ConceptVipActivity, "请先登录后使用")
                    LoginActivity.start(this@ConceptVipActivity)
                    finish()
                }
                cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.DENIED -> {
                    PmMessage.warning(this@ConceptVipActivity, cn.partialy.pm.network.config.MusicSourceRuntime.PERMISSION_DENIED_MESSAGE)
                    finish()
                }
                else -> Unit
            }
        }
    }

    private suspend fun ensureKlAutoLivePermission(): Boolean {
        if (personal) return true
        val session = cn.partialy.pm.network.auth.AccountSessionStore.read(this)
        if (!session.loggedIn || session.token.isBlank()) {
            PmMessage.warning(this, "请先登录后使用")
            LoginActivity.start(this)
            finish()
            return false
        }
        return when (configManager.verifyKlAutoLivePermission(session.token)) {
            cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.ALLOWED -> true
            cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.UNAUTHENTICATED -> {
                PmMessage.warning(this, "请先登录后使用")
                LoginActivity.start(this)
                finish()
                false
            }
            cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.DENIED -> {
                PmMessage.warning(this, cn.partialy.pm.network.config.MusicSourceRuntime.PERMISSION_DENIED_MESSAGE)
                finish()
                false
            }
            cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.UNKNOWN -> {
                PmMessage.warning(this, "无法校验权限，请检查网络后重试")
                false
            }
        }
    }

    private fun cardBackground(radiusDp: Int = 20): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.white_black_bg))
        setStroke(dp(1), ContextCompat.getColor(this@ConceptVipActivity, R.color.home_item_border))
    }

    private fun label(value: String, size: Float = 14f, secondary: Boolean = false, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@ConceptVipActivity, if (secondary) R.color.text_secondary else R.color.colorOnBgNormal))
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun buildTopActions() {
        binding.actionRow.removeAllViews()
        runAllBtn = PmBottomSheet.createActionButton(this, "一键领取全部", PmBottomSheet.ButtonStyle.PRIMARY) {
            if (ConceptVipRunLock.running.value) cancelActiveCheckin()
            else startManualCheckin(cachedAccounts.map { it.userid })
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44))
        }
        binding.actionRow.addView(runAllBtn)
        binding.actionRow.isVisible = false
    }

    private fun buildLogSection() {
        binding.logSection.removeAllViews()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(18)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        logTitleView = label("执行日志", size = 14f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        header.addView(logTitleView)
        val clearBtn = TextView(this).apply {
            text = "清空"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.text_secondary))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                lifecycleScope.launch(Dispatchers.IO) { ConceptVipLogBus.clearDay(logArchive) }
                ConceptVipRunLock.resetLastDuration()
                pendingLogs.clear()
                logEvents.clear()
                renderLogText()
                PmMessage.info(this@ConceptVipActivity, "已清空今日日志")
            }
        }
        logToggleBtn = TextView(this).apply {
            text = if (logExpanded) "收起" else "展开"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.primary))
            setPadding(dp(8), dp(4), dp(2), dp(4))
            setOnClickListener {
                logExpanded = !logExpanded
                logScrollView.isVisible = logExpanded
                text = if (logExpanded) "收起" else "展开"
            }
        }
        header.addView(clearBtn)
        header.addView(logToggleBtn)
        card.addView(header)

        logTextView = TextView(this).apply {
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.text_secondary))
            text = "暂无今日日志"
        }
        logScrollView = ScrollView(this).apply {
            isVisible = logExpanded
            layoutParams = LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(8) }
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.pm_sheet_secondary_button_bg))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(logTextView, ViewGroup.LayoutParams(-1, -2))
        }
        card.addView(logScrollView)
        binding.logSection.addView(card)
    }

    private fun expandLogPanel() {
        if (logExpanded) return
        logExpanded = true
        logScrollView.isVisible = true
        logToggleBtn.text = "收起"
    }

    private fun loadInitialLogs() {
        lifecycleScope.launch {
            val (baseSeq, historyLogs) = withContext(Dispatchers.IO) {
                ConceptVipLogBus.loadTodayWithSeq(logArchive)
            }
            val tail = pendingLogs.filter { it.seq > baseSeq }
            pendingLogs.clear()
            loadedLogSeq = maxOf(baseSeq, tail.lastOrNull()?.seq ?: baseSeq)
            logEvents.clear()
            logEvents.addAll(historyLogs)
            tail.forEach { appendLogEventBounded(it.event) }
            if (ConceptVipRunLock.running.value) expandLogPanel()
            renderLogText()
        }
    }

    private fun observeRunStateAndLogs() {
        lifecycleScope.launch {
            ConceptVipRunLock.running.collectLatest { running ->
                runAllBtn.text = if (running) "取消当前领取" else "一键领取全部"
                binding.actionRow.isVisible = running || cachedAccounts.isNotEmpty()
                if (running) {
                    expandLogPanel()
                } else {
                    refresh()
                }
            }
        }
        lifecycleScope.launch {
            ConceptVipLogBus.sequencedEvents.collect { item ->
                if (loadedLogSeq < 0L) {
                    pendingLogs.add(item)
                } else if (item.seq > loadedLogSeq) {
                    loadedLogSeq = item.seq
                    appendLogViewOnly(item.event)
                }
            }
        }
        lifecycleScope.launch {
            ConceptVipLogBus.clearSignals.collect {
                pendingLogs.clear()
                logEvents.clear()
                renderLogText()
            }
        }
    }

    private fun appendLogEventBounded(event: ConceptVipLogEvent) {
        logEvents.add(event)
        if (logEvents.size > 400) {
            logEvents.subList(0, logEvents.size - 400).clear()
        }
    }

    private fun appendLogViewOnly(event: ConceptVipLogEvent) {
        appendLogEventBounded(event)
        renderLogText()
    }

    private fun colorForLevel(level: ConceptVipLogLevel): Int = when (level) {
        ConceptVipLogLevel.ACCOUNT -> Color.parseColor("#8B5CF6")
        ConceptVipLogLevel.STEP -> ContextCompat.getColor(this, R.color.colorOnBgNormal)
        ConceptVipLogLevel.SUCCESS -> Color.parseColor("#10B981")
        ConceptVipLogLevel.DATETIME -> Color.parseColor("#2563EB")
        ConceptVipLogLevel.WARN -> Color.parseColor("#D97706")
        ConceptVipLogLevel.ERROR -> Color.parseColor("#EF4444")
        ConceptVipLogLevel.INFO -> ContextCompat.getColor(this, R.color.text_secondary)
    }

    private fun renderLogText() {
        logTitleView.text = if (logEvents.isEmpty()) "执行日志" else "执行日志（${logEvents.size}）"
        if (logEvents.isEmpty()) {
            logTextView.text = "暂无今日日志"
            return
        }
        val sb = SpannableStringBuilder()
        logEvents.forEachIndexed { idx, ev ->
            if (idx > 0) sb.append('\n')
            val start = sb.length
            sb.append("[${ev.timeText}] ${ev.message}")
            sb.setSpan(ForegroundColorSpan(colorForLevel(ev.level)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        logTextView.text = sb
        logScrollView.post { logScrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun startManualCheckin(targetUids: List<String>) {
        if (targetUids.isEmpty()) {
            PmMessage.warning(this, "请先添加账号")
            return
        }
        if (ConceptVipRunLock.running.value) {
            PmMessage.info(this, "已有领取任务正在执行中，可在下方日志查看实时进度")
            return
        }
        lifecycleScope.launch {
            if (!ensureKlAutoLivePermission()) return@launch
            expandLogPanel()
            ConceptVipCheckinService.startManual(this@ConceptVipActivity, targetUids)
            PmMessage.info(this@ConceptVipActivity, "已开始后台领取，切出页面仍会继续执行")
        }
    }

    private fun cancelActiveCheckin() {
        ConceptVipCheckinService.stop(this)
        PmMessage.info(this, "已发送取消领取指令")
    }

    private fun openAutoSettings() {
        if (activeSheet != null || actionBusy) return
        actionBusy = true
        lifecycleScope.launch {
            try {
                val settings = service.readAutoSettings()
                val accounts = service.list()
                autoSettings = settings
                activeSheet = ConceptVipAutoSettingsSheet.show(
                    activity = this@ConceptVipActivity,
                    service = service,
                    accounts = accounts,
                    initial = settings,
                    onSaved = { updated ->
                        autoSettings = updated
                        refresh()
                    },
                    onDismiss = { activeSheet = null },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "自动领取设置读取失败")
            } finally {
                actionBusy = false
            }
        }
    }

    private fun openCalendar(account: ConceptVipAccountView) {
        if (activeSheet != null || actionBusy) return
        activeSheet = ConceptVipCalendarSheet.show(
            activity = this,
            service = service,
            account = account,
            onDismiss = { activeSheet = null },
        )
    }

    private fun openAccountMoreMenu(account: ConceptVipAccountView) {
        if (activeSheet != null || actionBusy) return
        val items = buildList {
            if (!account.hasDeviceBinding) {
                add(ActionMenuItem(R.drawable.ic_settings_24, "补绑设备") { bindDevice(account.userid) })
            }
            add(ActionMenuItem(R.drawable.ic_restart_24, "刷新 Token") { refreshTokenManual(account.userid) })
            if (!personal && account.hasDeviceBinding) {
                add(ActionMenuItem(R.drawable.ic_list_check_24, "核验今日回执") { verifyReceipt(account.userid) })
            }
            add(ActionMenuItem(R.drawable.ic_login_24, "重新登录") { login(account.userid) })
            add(
                ActionMenuItem(
                    iconRes = R.drawable.ic_delete_24,
                    text = "删除本地账号",
                    colorRes = R.color.pm_dialog_danger,
                ) { confirmDeleteAccount(account) },
            )
        }
        activeSheet = ActionMenuBottomSheet.show(
            activity = this,
            items = items,
            bindHeader = { root ->
                val cover = root.findViewById<ImageView>(R.id.songInfoCoverView)
                cover.setBackgroundResource(R.drawable.bg_settings_icon_pill_violet)
                cover.setImageResource(R.drawable.ic_firefly_crown)
                cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
                val pad = dp(12)
                cover.setPadding(pad, pad, pad, pad)
                ImageViewCompat.setImageTintList(
                    cover,
                    ContextCompat.getColorStateList(this, R.color.primary),
                )
                root.findViewById<TextView>(R.id.songInfoTitleView).text =
                    account.nickname.ifBlank { if (personal) "KL 账号" else "KLAUTO 账号" }
                root.findViewById<TextView>(R.id.songInfoArtistView).text =
                    "UID ${account.userid}"
            },
            onDismiss = { activeSheet = null },
        )
    }

    private fun bindDevice(uid: String) {
        lifecycleScope.launch {
            try {
                when (service.bindDevice(uid)) {
                    DeviceBindingResult.BOUND, DeviceBindingResult.ALREADY_BOUND -> {
                        PmMessage.success(this@ConceptVipActivity, "设备绑定成功")
                        refresh()
                    }
                    DeviceBindingResult.BUSY -> PmMessage.warning(this@ConceptVipActivity, "设备注册正在进行或处于冷却期")
                    else -> PmMessage.warning(this@ConceptVipActivity, "设备注册未确认，请稍后重试")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "设备注册失败")
            }
        }
    }

    private fun confirmDeleteAccount(account: ConceptVipAccountView) {
        PmMinimalDialog.show(
            this,
            title = "删除账号",
            message = if (personal) "仅删除三方账号副本，不影响 KLAUTO。" else "仅删除 KLAUTO 账号及本机领取记录，不影响三方账号。",
            cancelText = "取消",
            confirmText = "删除",
            confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
            onConfirm = {
                lifecycleScope.launch {
                    try {
                        service.remove(account.userid)
                        refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        PmMessage.warning(this@ConceptVipActivity, "删除账号失败")
                    }
                }
            },
        )
    }

    private fun verifyReceipt(uid: String) {
        if (actionBusy) return
        actionBusy = true
        lifecycleScope.launch {
            try {
                val r = service.verifyReceipt(uid)
                val message = when (r.state) {
                    "claimed" -> "上游记录显示今日已领取，已保存本地确认"
                    "unclaimed" -> "上游记录显示今日未领取"
                    "conflict" -> "本地记录与上游不一致，请稍后核对"
                    else -> "今日领取状态尚未确认，请稍后核对"
                }
                PmMinimalDialog.show(this@ConceptVipActivity, title = "领取回执核验", message = "${r.day} · $message", singleButton = true)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "领取回执核验失败，请稍后重试")
            } finally {
                actionBusy = false
            }
        }
    }

    private fun refreshTokenManual(uid: String) {
        if (personal) {
            if (actionBusy) return
            actionBusy = true
            lifecycleScope.launch {
                try {
                    when (val result = service.refreshToken(uid)) {
                        is ConceptVipService.RefreshFlowResult.Refreshed, is ConceptVipService.RefreshFlowResult.Unchanged ->
                            PmMessage.success(this@ConceptVipActivity, "Token 有效")
                        is ConceptVipService.RefreshFlowResult.AuthExpired -> PmMessage.warning(this@ConceptVipActivity, result.reason)
                        is ConceptVipService.RefreshFlowResult.Failed -> PmMessage.warning(this@ConceptVipActivity, result.reason)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "刷新失败") }
                finally { actionBusy = false; refresh() }
            }
            return
        }
        if (!ConceptVipRunLock.tryAcquire("manual")) {
            PmMessage.info(this, "已有任务正在执行中，请稍候")
            return
        }
        expandLogPanel()
        lifecycleScope.launch {
            try {
                when (
                    val res = service.refreshToken(uid) { event ->
                        ConceptVipLogBus.record(logArchive, event)
                    }
                ) {
                    is ConceptVipService.RefreshFlowResult.Refreshed -> {
                        PmMessage.success(this@ConceptVipActivity, "Token 续票成功")
                    }
                    is ConceptVipService.RefreshFlowResult.Unchanged -> {
                        PmMessage.success(this@ConceptVipActivity, "Token 仍有效（无需更新）")
                    }
                    is ConceptVipService.RefreshFlowResult.AuthExpired -> {
                        PmMessage.warning(this@ConceptVipActivity, res.reason)
                    }
                    is ConceptVipService.RefreshFlowResult.Failed -> {
                        PmMessage.warning(this@ConceptVipActivity, res.reason)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } finally {
                ConceptVipRunLock.release()
                refresh()
            }
        }
    }

    private fun fmtMinute(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    private fun renderAutoSummaryBanner() {
        binding.summaryBanner.removeAllViews()
        binding.summaryBanner.isVisible = true
        val s = autoSettings
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBackground(16)
            setPadding(dp(14), dp(12), dp(12), dp(12))
            setOnClickListener { openAutoSettings() }
        }
        val text = if (!s.autoEnabled && !s.openToCheckin) {
            "自动领取未开启"
        } else {
            val parts = mutableListOf<String>()
            if (s.autoEnabled) {
                val windowText = if (s.mode == "fixed") {
                    "固定 ${fmtMinute(s.startMinute)}"
                } else {
                    "${fmtMinute(s.startMinute)}–${fmtMinute(s.endMinute)}"
                }
                parts.add(windowText)
                if (s.nextPickEpochMillis > System.currentTimeMillis()) {
                    parts.add("下次 ${localFormatter.format(Instant.ofEpochMilli(s.nextPickEpochMillis))}")
                }
            }
            if (s.openToCheckin) parts.add("打开补领")
            parts.add("${s.accounts.size} 账号")
            "自动领取 · ${parts.joinToString(" · ")}"
        }
        card.addView(
            label(
                text,
                size = 13f,
                secondary = !s.autoEnabled && !s.openToCheckin,
            ).apply {
                setPadding(0, 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        card.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right_24)
                ImageViewCompat.setImageTintList(
                    this,
                    ContextCompat.getColorStateList(this@ConceptVipActivity, R.color.colorOnBgSecond),
                )
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            },
        )
        binding.summaryBanner.addView(card)
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            try {
                val accounts = service.list()
                if (personal) {
                    cachedAccounts = accounts
                    binding.emptyStateView.isVisible = accounts.isEmpty()
                    binding.accounts.isVisible = accounts.isNotEmpty()
                    binding.accounts.removeAllViews()
                    val states = service.refreshStates()
                    accounts.forEach { renderPersonalAccount(it, states[it.userid]?.needsRelogin == true) }
                    return@launch
                }
                val settings = service.readAutoSettings()
                val refreshMap = service.refreshStates()
                val today = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
                val todayMap = withContext(Dispatchers.IO) {
                    accounts.associate { it.userid to service.findDayRecord(it.userid, today) }
                }
                cachedAccounts = accounts
                autoSettings = settings
                renderAutoSummaryBanner()
                val running = ConceptVipRunLock.running.value
                binding.actionRow.isVisible = running || accounts.isNotEmpty()
                binding.emptyStateView.isVisible = accounts.isEmpty()
                binding.accounts.isVisible = accounts.isNotEmpty()
                binding.accounts.removeAllViews()
                accounts.forEach { acc ->
                    renderAccount(acc, todayMap[acc.userid]?.let { it.success to it.summary }, refreshMap[acc.userid])
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "无法读取本地账号")
            }
        }
    }

    private fun pillBadge(text: String, textColor: Int, bgColor: Int): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 11f
            setTextColor(textColor)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(bgColor)
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
        }

    private fun renderAccount(
        account: ConceptVipAccountView,
        todayRecord: Pair<Boolean, String>?,
        refreshRecord: ConceptVipRefreshRecord?,
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBackground(20)
        }
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        binding.accounts.addView(card, params)

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        headRow.addView(
            label(account.nickname.ifBlank { if (personal) "KL 账号" else "KLAUTO 账号" }, size = 16f, bold = true).apply {
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        if (account.userid in autoSettings.accounts && (autoSettings.autoEnabled || autoSettings.openToCheckin)) {
            headRow.addView(
                pillBadge(
                    "自动",
                    ContextCompat.getColor(this, R.color.primary),
                    ContextCompat.getColor(this, R.color.search_brand_soft),
                ),
            )
        }
        if (!account.hasDeviceBinding) {
            headRow.addView(pillBadge("待绑设备", Color.parseColor("#D97706"), Color.parseColor("#26D97706")))
        }
        if (refreshRecord?.needsRelogin == true) {
            headRow.addView(pillBadge("已失效", Color.parseColor("#EF4444"), Color.parseColor("#26EF4444")))
        }
        card.addView(headRow)

        val todayStatus = when {
            todayRecord == null -> "今日未领"
            todayRecord.first -> "今日已领（${todayRecord.second}）"
            else -> "今日未完全成功（${todayRecord.second}）"
        }
        val summaryView = label("UID ${account.userid} · $todayStatus", size = 13f, secondary = todayRecord == null).apply {
            if (todayRecord != null) {
                setTextColor(Color.parseColor(if (todayRecord.first) "#10B981" else "#D97706"))
            }
            setPadding(0, dp(4), 0, 0)
        }
        card.addView(summaryView)

        if (refreshRecord?.needsRelogin == true) {
            card.addView(
                label("凭据已失效，请重新登录", size = 12f, secondary = false).apply {
                    setTextColor(Color.parseColor("#EF4444"))
                    setPadding(0, dp(2), 0, 0)
                },
            )
        }

        val vipStatus = label("", size = 12f, secondary = true).apply {
            isVisible = false
            setPadding(0, dp(4), 0, 0)
        }
        card.addView(vipStatus)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        actionRow.addView(
            PmBottomSheet.createActionButton(this, "立即领取", PmBottomSheet.ButtonStyle.PRIMARY) {
                startManualCheckin(listOf(account.userid))
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) },
        )
        actionRow.addView(
            PmBottomSheet.createActionButton(this, "日历", PmBottomSheet.ButtonStyle.SECONDARY) {
                openCalendar(account)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(8) }
                setPadding(dp(14), 0, dp(14), 0)
            },
        )
        actionRow.addView(
            PmBottomSheet.createActionButton(this, "查会员", PmBottomSheet.ButtonStyle.SECONDARY) {
                vipStatus.isVisible = true
                vipStatus.text = "正在查询..."
                lifecycleScope.launch {
                    try {
                        vipStatus.text = when (val result = service.vip(account.userid)) {
                            is ConceptVipResponse.VipSnapshot.Unknown -> "会员状态暂无法确认"
                            is ConceptVipResponse.VipSnapshot.Known -> result.entries.joinToString("\n") {
                                val end = it.endAt?.let { ms -> shanghaiFormatter.format(Instant.ofEpochMilli(ms)) } ?: "暂无到期时间"
                                "${it.productType} · ${if (it.active) "有效" else "未生效"} · $end"
                            }.ifBlank { "未查询到会员权益" }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        vipStatus.text = "会员状态查询失败，请重试"
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(8) }
                setPadding(dp(14), 0, dp(14), 0)
            },
        )
        val moreBtn = ImageButton(this).apply {
            contentDescription = "更多操作"
            setImageResource(R.drawable.ic_more_24)
            ImageViewCompat.setImageTintList(
                this,
                ContextCompat.getColorStateList(this@ConceptVipActivity, R.color.pm_sheet_secondary_button_text),
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.pm_sheet_secondary_button_bg))
            }
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) }
            setOnClickListener { openAccountMoreMenu(account) }
        }
        actionRow.addView(moreBtn)
        card.addView(actionRow)
    }

    private fun renderPersonalAccount(account: ConceptVipAccountView, expired: Boolean) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBackground(20)
        }
        binding.accounts.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        card.addView(label(account.nickname.ifBlank { "KL 账号" }, size = 16f, bold = true))
        card.addView(label("UID ${account.userid}" + if (expired) " · 已过期" else "", size = 13f, secondary = true))
        val button = PmBottomSheet.createActionButton(this, "管理账号", PmBottomSheet.ButtonStyle.SECONDARY) {
            openAccountMoreMenu(account)
        }
        card.addView(button, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(8) })
    }

    private fun chooseImport() {
        if (actionBusy || activeSheet != null) return
        lifecycleScope.launch {
            if (!ensureKlAutoLivePermission()) return@launch
            try {
                val choices = service.transferChoices()
                if (choices.isEmpty()) {
                    PmMessage.info(this@ConceptVipActivity, "另一处没有可导入的账号")
                    return@launch
                }
                val from = if (personal) "KLAUTO" else "三方账号"
                val selected = showSettingsOptionPicker(this@ConceptVipActivity, "从 $from 导入",
                    choices.map { SettingsOption(it.userid, it.nickname.ifBlank { it.userid }, it.userid + if (it.targetRevision != null) " · 已存在" else "") }, -1)
                val choice = choices.singleOrNull { it.userid == selected?.id } ?: return@launch
                PmMinimalDialog.show(this@ConceptVipActivity,
                    title = if (choice.targetRevision != null) "覆盖账号凭据" else "导入账号",
                    message = "导入 ${choice.nickname.ifBlank { choice.userid }} 的完整凭据。只修改当前账号库，不影响来源账号及自动设置。",
                    confirmText = "导入", onConfirm = {
                        lifecycleScope.launch {
                            try {
                                if (service.importAccount(choice)) { PmMessage.success(this@ConceptVipActivity, "导入成功"); refresh() }
                                else PmMessage.warning(this@ConceptVipActivity, "账号已变化，请重新选择")
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "导入失败，请检查账号设备信息") }
                        }
                    })
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "无法读取可导入账号") }
        }
    }

    private fun login(target: String?) {
        if (activeSheet != null) return
        lifecycleScope.launch {
            if (!ensureKlAutoLivePermission()) return@launch
            if (activeSheet != null || isFinishing || isDestroyed) return@launch
            activeSheet = ConceptVipLoginSheet.show(
                activity = this@ConceptVipActivity,
                service = service,
                target = target,
                onCompleted = {
                    refresh()
                },
                onDismiss = {
                    activeSheet = null
                },
            )
        }
    }

    override fun onDestroy() {
        activeSheet?.dismiss()
        super.onDestroy()
    }

    companion object {
        fun start(context: android.content.Context) {
            val intent = android.content.Intent(context, ConceptVipActivity::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
