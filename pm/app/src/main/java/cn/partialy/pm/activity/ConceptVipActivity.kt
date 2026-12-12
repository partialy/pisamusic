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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import cn.partialy.pm.conceptvip.auth.DeviceBindingResult
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogLevel
import cn.partialy.pm.conceptvip.checkin.ConceptVipRunLock
import cn.partialy.pm.conceptvip.contribution.ConceptContributionClient
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import cn.partialy.pm.conceptvip.schedule.ConceptVipCheckinService
import cn.partialy.pm.conceptvip.schedule.ConceptVipNotifier
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.conceptvip.ui.ConceptVipAutoSettingsSheet
import cn.partialy.pm.conceptvip.ui.ConceptVipCalendarSheet
import cn.partialy.pm.databinding.ActivityConceptVipBinding
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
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
import javax.inject.Inject

/** 概念会员本地账号管理、真实官方领取、实时日志、月历与自动定时设置页面。 */
@AndroidEntryPoint
class ConceptVipActivity : AppCompatActivity() {
    @Inject lateinit var discovery: ServiceDiscoveryManager

    private lateinit var binding: ActivityConceptVipBinding
    private lateinit var service: ConceptVipService
    private lateinit var contribution: ConceptContributionClient
    private lateinit var logArchive: ConceptVipLogArchive
    private lateinit var notifier: ConceptVipNotifier

    private var contributionBusy = false
    private var activeSheet: BottomSheetDialog? = null
    private var refreshJob: Job? = null
    private var checkinJob: Job? = null

    private var cachedAccounts: List<ConceptVipAccountView> = emptyList()
    private var autoSettings: ConceptVipAutoSettings = ConceptVipAutoSettings()
    private val logEvents = mutableListOf<ConceptVipLogEvent>()
    private var logExpanded = true

    private lateinit var runAllBtn: TextView
    private lateinit var autoSettingBtn: TextView
    private lateinit var addAccountBtn: TextView
    private lateinit var logTextView: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var logToggleBtn: TextView

    private val shanghaiFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
    private val localFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConceptVipBinding.inflate(layoutInflater)
        setContentView(binding.root)
        service = ConceptVipService(this)
        contribution = ConceptContributionClient(this, discovery)
        logArchive = ConceptVipLogArchive(this)
        notifier = ConceptVipNotifier(this)

        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.applySystemBarsInsets { bars -> binding.root.updatePadding(top = bars.top, bottom = bars.bottom) }
        binding.backButton.setOnClickListener { finish() }

        buildTopActions()
        buildLogSection()
        observeRunStateAndLogs()
        loadInitialLogs()
        refresh()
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
            layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) }
        }
        binding.actionRow.addView(runAllBtn)

        val secondaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        addAccountBtn = PmBottomSheet.createActionButton(this, "添加账号", PmBottomSheet.ButtonStyle.SECONDARY) {
            login(null)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f) }
        autoSettingBtn = PmBottomSheet.createActionButton(this, "自动领取设置", PmBottomSheet.ButtonStyle.SECONDARY) {
            openAutoSettings()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(10) } }
        secondaryRow.addView(addAccountBtn)
        secondaryRow.addView(autoSettingBtn)
        binding.actionRow.addView(secondaryRow)
    }

    private fun buildLogSection() {
        binding.logSection.removeAllViews()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
        header.addView(label("今日执行日志", size = 15f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        val clearBtn = TextView(this).apply {
            text = "清空"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.text_secondary))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                lifecycleScope.launch(Dispatchers.IO) { logArchive.clearDay() }
                ConceptVipRunLock.resetLastDuration()
                logEvents.clear()
                renderLogText()
                PmMessage.info(this@ConceptVipActivity, "已清空今日日志")
            }
        }
        logToggleBtn = TextView(this).apply {
            text = "收起"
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
            text = "暂无今日执行日志。点击「一键领取全部」或账号卡片「立即领取」即可查看实时过程。"
        }
        logScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(220))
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

    private fun loadInitialLogs() {
        lifecycleScope.launch {
            val historyLogs = withContext(Dispatchers.IO) { logArchive.loadDay() }
            logEvents.clear()
            logEvents.addAll(historyLogs)
            renderLogText()
        }
    }

    private fun observeRunStateAndLogs() {
        lifecycleScope.launch {
            ConceptVipRunLock.running.collectLatest { running ->
                runAllBtn.text = if (running) "取消当前领取" else "一键领取全部"
                if (!running) refresh()
            }
        }
        lifecycleScope.launch {
            ConceptVipLogBus.events.collect { event ->
                appendLogViewOnly(event)
            }
        }
        lifecycleScope.launch {
            ConceptVipLogBus.clearSignals.collect {
                logEvents.clear()
                renderLogText()
            }
        }
    }

    private fun emitManualLog(event: ConceptVipLogEvent) {
        lifecycleScope.launch(Dispatchers.IO) { logArchive.append(event) }
        appendLogViewOnly(event)
    }

    private fun appendLogViewOnly(event: ConceptVipLogEvent) {
        logEvents.add(event)
        if (logEvents.size > 400) {
            logEvents.subList(0, logEvents.size - 400).clear()
        }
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
        if (logEvents.isEmpty()) {
            logTextView.text = "暂无今日执行日志。点击「一键领取全部」或账号卡片「立即领取」即可查看实时过程。"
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
            PmMessage.warning(this, "请先扫码添加概念版账号")
            return
        }
        if (!ConceptVipRunLock.tryAcquire("manual")) {
            PmMessage.info(this, "已有领取任务正在执行中，可在下方日志查看实时进度")
            return
        }
        if (!logExpanded) {
            logExpanded = true
            logScrollView.isVisible = true
            logToggleBtn.text = "收起"
        }
        checkinJob = lifecycleScope.launch {
            val results = mutableListOf<ConceptVipCheckinOutcome>()
            try {
                emitManualLog(ConceptVipLogEvent.info("==== 开始手动领取（共 ${targetUids.size} 个账号）===="))
                for (uid in targetUids) {
                    val outcome = service.runCheckinForAccount(uid) { event ->
                        runOnUiThread { emitManualLog(event) }
                    }
                    results.add(outcome)
                }
                emitManualLog(ConceptVipLogEvent.info("==== 手动领取结束 ===="))
                val ok = results.count { it.success }
                val summary = when {
                    results.isEmpty() -> "领取未完成"
                    ok == results.size -> "领取完成：全部成功（$ok/${results.size}）"
                    ok == 0 -> "领取完成：全部失败（0/${results.size}），请查看日志"
                    else -> "领取完成：成功 $ok/${results.size} 个账号"
                }
                if (ok == results.size && results.isNotEmpty()) {
                    PmMessage.success(this@ConceptVipActivity, summary)
                } else {
                    PmMessage.warning(this@ConceptVipActivity, summary)
                }
                if (autoSettings.notify && results.isNotEmpty()) {
                    notifier.notifyResult(results)
                }
            } catch (_: CancellationException) {
                emitManualLog(ConceptVipLogEvent.warn("已手动取消本次领取"))
                PmMessage.info(this@ConceptVipActivity, "已取消本次领取")
            } finally {
                ConceptVipRunLock.release()
                checkinJob = null
                refresh()
            }
        }
    }

    private fun cancelActiveCheckin() {
        val localJob = checkinJob
        if (localJob != null && localJob.isActive) {
            localJob.cancel()
        } else {
            ConceptVipCheckinService.stop(this)
            PmMessage.info(this, "已发送取消后台领取指令")
        }
    }

    private fun openAutoSettings() {
        if (activeSheet != null || contributionBusy) return
        contributionBusy = true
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
                contributionBusy = false
            }
        }
    }

    private fun openCalendar(account: ConceptVipAccountView) {
        if (activeSheet != null || contributionBusy) return
        activeSheet = ConceptVipCalendarSheet.show(
            activity = this,
            service = service,
            account = account,
            onDismiss = { activeSheet = null },
        )
    }

    private fun openAccountMoreMenu(account: ConceptVipAccountView) {
        if (activeSheet != null || contributionBusy) return
        val dialog = PmBottomSheet.createDialog(this)
        activeSheet = dialog
        val root = PmSheetLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        LayoutInflater.from(this).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)
        root.addView(label("${account.nickname.ifBlank { "概念版账号" }} · 更多操作", size = 17f, bold = true))
        root.addView(label("UID：${account.userid}", size = 12f, secondary = true))

        val scroll = ScrollView(this).apply { tag = "pm_sheet_body" }
        val items = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        scroll.addView(items, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        var pendingAction: (() -> Unit)? = null
        fun addAction(title: String, style: PmBottomSheet.ButtonStyle = PmBottomSheet.ButtonStyle.SECONDARY, action: () -> Unit) {
            items.addView(
                PmBottomSheet.createActionButton(this, title, style) {
                    pendingAction = action
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(8) }
                }
            )
        }

        if (!account.hasDeviceBinding) {
            addAction("补绑设备（V3）") { bindDevice(account.userid) }
        }
        if (account.hasDeviceBinding) {
            addAction("核验今日官方回执") { verifyReceipt(account.userid) }
            addAction("投稿萤火计划") { prepareContribution(account.userid) }
            addAction("重新授权投稿") { prepareContribution(account.userid, reauthorize = true) }
        }
        addAction("查看投稿状态") { queryContribution(account.userid) }
        addAction("凭据同步状态") { querySync(account.userid) }
        if (account.hasDeviceBinding) {
            addAction("扫码续登并同步") { prepareRenewal(account.userid) }
        }
        addAction("重新扫码登录") { login(account.userid) }
        addAction("删除本地账号", PmBottomSheet.ButtonStyle.WEAK) { confirmDeleteAccount(account) }

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.8f) }
        dialog.setOnDismissListener {
            activeSheet = null
            val act = pendingAction
            pendingAction = null
            act?.invoke()
        }
        dialog.show()
        PmMessage.register(dialog)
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
            message = "仅删除本地账号及本机领取记录，不撤回已有萤火投稿。",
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
        if (contributionBusy) return
        contributionBusy = true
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
                contributionBusy = false
            }
        }
    }

    private fun querySync(uid: String) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result = contribution.syncState(uid)
                if (result == null) {
                    PmMessage.warning(this@ConceptVipActivity, "当前设备暂无可关联的已审核投稿")
                    contributionBusy = false
                    return@launch
                }
                val state = result.state
                val ticket = result.revokeTicket
                val message = buildString {
                    append("投稿登录方式：" + when (state.loginMode) { "client_login" -> "客户端"; "server_login" -> "Server"; else -> "未知" })
                    append("\n刷新责任方：" + if (state.refreshOwner == "client") "客户端" else "Server")
                    append("\n自动同步：" + if (state.autoSync) "已启用" else "未启用")
                    append("\n当前凭据版本：${state.revision}")
                    append(
                        if (ticket != null) "\n\n撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。"
                        else "\n\n当前由 Server 维护刷新任务。"
                    )
                }
                if (ticket == null) {
                    PmMinimalDialog.show(this@ConceptVipActivity, title = "凭据同步", message = message, singleButton = true)
                    contributionBusy = false
                } else {
                    val dialog = PmMinimalDialog.show(
                        this@ConceptVipActivity,
                        title = "凭据同步",
                        message = message,
                        cancelText = "关闭",
                        confirmText = "撤销授权",
                        onCancel = { contribution.cancelRevoke(ticket); contributionBusy = false },
                        onConfirm = {
                            lifecycleScope.launch {
                                try {
                                    contribution.revokeSync(ticket)
                                    PmMessage.success(this@ConceptVipActivity, "已撤销客户端同步授权")
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (_: Exception) {
                                    PmMessage.warning(this@ConceptVipActivity, "撤销未确认，请重新查询状态")
                                } finally {
                                    contribution.cancelRevoke(ticket)
                                    contributionBusy = false
                                }
                            }
                        },
                    )
                    dialog.setOnCancelListener { contribution.cancelRevoke(ticket); contributionBusy = false }
                }
            } catch (c: CancellationException) {
                contributionBusy = false
                throw c
            } catch (_: Exception) {
                contributionBusy = false
                PmMessage.warning(this@ConceptVipActivity, "同步状态查询失败")
            }
        }
    }

    private fun prepareRenewal(uid: String) {
        if (contributionBusy || activeSheet != null) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result = contribution.syncState(uid)
                val ticket = result?.revokeTicket
                if (ticket == null || !result.state.autoSync || result.pendingConflict) {
                    ticket?.let { contribution.cancelRevoke(it) }
                    PmMessage.warning(
                        this@ConceptVipActivity,
                        if (result?.pendingConflict == true) "同步已停止，请重新授权投稿" else "客户端同步尚未获授权",
                    )
                    contributionBusy = false
                    return@launch
                }
                val retry = result.pendingSync
                val dialog = PmMinimalDialog.show(
                    this@ConceptVipActivity,
                    title = if (retry) "重试原同步" else "扫码续登并同步",
                    message = if (retry) "仅重试上一笔未确认的同步请求，不更换原凭据版本或幂等编号。"
                    else "继续后将重新扫码登录，并把本人账号的新凭据提交至已授权的 Pisa Music Server，不会新建投稿。",
                    cancelText = "取消",
                    confirmText = "继续",
                    onCancel = { contribution.cancelRevoke(ticket); contributionBusy = false },
                    onConfirm = {
                        contributionBusy = false
                        if (retry) {
                            lifecycleScope.launch {
                                contributionBusy = true
                                try {
                                    notifyRenewal(contribution.retryRenewal(ticket))
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (_: Exception) {
                                    PmMessage.warning(this@ConceptVipActivity, "同步未确认，请查询状态")
                                } finally {
                                    contribution.cancelRevoke(ticket)
                                    contributionBusy = false
                                }
                            }
                        } else {
                            login(uid, ticket)
                        }
                    },
                )
                dialog.setOnCancelListener { contribution.cancelRevoke(ticket); contributionBusy = false }
            } catch (c: CancellationException) {
                contributionBusy = false
                throw c
            } catch (_: Exception) {
                contributionBusy = false
                PmMessage.warning(this@ConceptVipActivity, "同步授权查询失败")
            }
        }
    }

    private fun notifyRenewal(result: String) {
        when (result) {
            "synced" -> PmMessage.success(this, "凭据同步已确认")
            "unchanged" -> PmMessage.success(this, "凭据未变更，无需同步")
            "conflict" -> PmMessage.warning(this, "同步已停止，请核对授权或重新授权投稿")
            else -> PmMessage.warning(this, "同步未确认，请查询凭据同步状态")
        }
    }

    private fun queryContribution(uid: String) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result = contribution.status(uid)
                val message = when (result?.decision) {
                    null -> "当前设备暂无关联投稿"
                    "approved" -> if (result.enabled) "投稿已通过" else "投稿已通过，当前未启用"
                    "pending" -> "等待审核"
                    "unknown" -> "投稿结果尚未确认"
                    "expired" -> "凭据失效"
                    "no_vip" -> "会员条件不满足"
                    else -> "投稿未通过"
                }
                PmMinimalDialog.show(this@ConceptVipActivity, title = "投稿状态", message = message, singleButton = true)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "投稿状态查询失败，请检查登录及网络")
            } finally {
                contributionBusy = false
            }
        }
    }

    private fun prepareContribution(uid: String, reauthorize: Boolean = false) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val consent = contribution.prepare(uid, reauthorize)
                val dialog = PmMinimalDialog.show(
                    this@ConceptVipActivity,
                    title = if (consent.updating) "重新授权投稿" else "投稿萤火",
                    message = "账号 UID：${consent.userid}\n确认后将向 Pisa Music Server 提交此账号的完整登录凭据及设备标识。请仅授权本人账号。\n" +
                        "${if (consent.updating) "将更新原投稿，自动同步保持关闭。\n" else ""}\n${consent.consentText}",
                    cancelText = "取消",
                    confirmText = "同意并投稿",
                    messageMaxHeightDp = 320,
                    onCancel = { contribution.cancel(consent.id); contributionBusy = false },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                val result = contribution.submit(consent.id)
                                val message = when (result.decision) {
                                    "approved" -> if (result.enabled) "投稿已通过" else "投稿已通过，当前未启用"
                                    "pending" -> "投稿已提交，等待审核"
                                    "no_vip" -> "会员权益不满足投稿条件"
                                    "expired" -> "账号凭据已失效"
                                    else -> "投稿未通过"
                                }
                                if (result.decision in setOf("approved", "pending")) {
                                    PmMessage.success(this@ConceptVipActivity, message)
                                } else {
                                    PmMessage.warning(this@ConceptVipActivity, message)
                                }
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Exception) {
                                PmMessage.warning(this@ConceptVipActivity, "投稿结果未确认，请到萤火计划查询记录")
                            } finally {
                                contributionBusy = false
                            }
                        }
                    },
                )
                dialog.setOnCancelListener { contribution.cancel(consent.id); contributionBusy = false }
            } catch (c: CancellationException) {
                contributionBusy = false
                throw c
            } catch (e: Exception) {
                contributionBusy = false
                PmMessage.warning(this@ConceptVipActivity, e.message ?: "暂时无法投稿")
            }
        }
    }

    private fun renderAutoSummaryBanner() {
        binding.summaryBanner.removeAllViews()
        val s = autoSettings
        if (!s.autoEnabled && !s.openToCheckin) {
            binding.summaryBanner.isVisible = false
            return
        }
        binding.summaryBanner.isVisible = true
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(16)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val parts = mutableListOf<String>()
        if (s.autoEnabled) {
            val nextText = if (s.nextPickEpochMillis > System.currentTimeMillis()) {
                "下次 ${localFormatter.format(Instant.ofEpochMilli(s.nextPickEpochMillis))}"
            } else {
                "每日定时已开启"
            }
            parts.add(nextText)
        }
        if (s.openToCheckin) parts.add("打开即领已开启")
        parts.add("已选 ${s.accounts.size} 个账号")
        card.addView(label("自动领取 · ${parts.joinToString(" · ")}", size = 13f, secondary = true))
        binding.summaryBanner.addView(card)
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            try {
                val accounts = service.list()
                val settings = service.readAutoSettings()
                val today = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
                val todayMap = withContext(Dispatchers.IO) {
                    accounts.associate { it.userid to service.findDayRecord(it.userid, today) }
                }
                cachedAccounts = accounts
                autoSettings = settings
                renderAutoSummaryBanner()
                binding.accounts.removeAllViews()
                if (accounts.isEmpty()) {
                    binding.accounts.addView(label("暂无概念版账号，请点击「添加账号」扫码登录", secondary = true))
                } else {
                    accounts.forEach { acc -> renderAccount(acc, todayMap[acc.userid]?.let { it.success to it.summary }) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.warning(this@ConceptVipActivity, "无法读取本地概念会员账号")
            }
        }
    }

    private fun renderAccount(account: ConceptVipAccountView, todayRecord: Pair<Boolean, String>?) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBackground(20)
        }
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        binding.accounts.addView(card, params)

        val autoTag = if (account.userid in autoSettings.accounts && (autoSettings.autoEnabled || autoSettings.openToCheckin)) " · 自动领取" else ""
        card.addView(label(account.nickname.ifBlank { "概念版账号" }, size = 16f, bold = true))
        card.addView(
            label(
                "UID：${account.userid} · " + (if (account.hasDeviceBinding) "设备已绑定" else "设备待绑定") + autoTag,
                size = 12f,
                secondary = true,
            )
        )
        val todayText = when {
            todayRecord == null -> "今日领取：尚未执行"
            todayRecord.first -> "今日领取：已完成（${todayRecord.second}）"
            else -> "今日领取：未完全成功（${todayRecord.second}）"
        }
        card.addView(label(todayText, size = 13f, secondary = todayRecord?.first != true))

        val vipStatus = label("会员状态：点击「查询会员」获取最新到期时间", size = 12f, secondary = true)
        card.addView(vipStatus)

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        row1.addView(
            PmBottomSheet.createActionButton(this, "立即领取", PmBottomSheet.ButtonStyle.PRIMARY) {
                startManualCheckin(listOf(account.userid))
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) }
        )
        row1.addView(
            PmBottomSheet.createActionButton(this, "领取日历", PmBottomSheet.ButtonStyle.SECONDARY) {
                openCalendar(account)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(8) } }
        )
        card.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        row2.addView(
            PmBottomSheet.createActionButton(this, "查询会员", PmBottomSheet.ButtonStyle.SECONDARY) {
                lifecycleScope.launch {
                    vipStatus.text = "正在查询会员状态..."
                    try {
                        vipStatus.text = when (val result = service.vip(account.userid)) {
                            is ConceptVipResponse.VipSnapshot.Unknown -> "会员状态暂无法确认"
                            is ConceptVipResponse.VipSnapshot.Known -> result.entries.joinToString("\n") {
                                val end = it.endAt?.let { ms -> shanghaiFormatter.format(Instant.ofEpochMilli(ms)) + "（北京时间）" } ?: "暂无到期时间"
                                "${it.productType} · ${if (it.active) "有效" else "未生效"} · $end"
                            }.ifBlank { "未查询到会员权益" }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        vipStatus.text = "会员状态查询失败，请重试"
                    }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) }
        )
        row2.addView(
            PmBottomSheet.createActionButton(this, "更多操作", PmBottomSheet.ButtonStyle.SECONDARY) {
                openAccountMoreMenu(account)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(8) } }
        )
        card.addView(row2)
    }

    private fun login(target: String?, syncTicket: String? = null) {
        if (activeSheet != null) {
            syncTicket?.let { contribution.cancelRevoke(it) }
            return
        }
        val dialog = PmBottomSheet.createDialog(this)
        activeSheet = dialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(12), dp(20), dp(16))
        }
        LayoutInflater.from(this).inflate(R.layout.include_pm_bottom_sheet_handle, content, true)
        content.addView(label("扫码登录", 18f, bold = true))
        val status = label("正在获取登录二维码", secondary = true)
        content.addView(status)
        val image = ImageView(this).apply {
            contentDescription = "概念版登录二维码"
            isVisible = false
            setBackgroundColor(Color.WHITE)
        }
        content.addView(image, LinearLayout.LayoutParams(dp(216), dp(216)).apply {
            topMargin = dp(8)
            bottomMargin = dp(12)
        })
        content.addView(PmBottomSheet.createActionButton(this, "关闭", PmBottomSheet.ButtonStyle.SECONDARY) { dialog.dismiss() })
        dialog.setContentView(content)
        PmBottomSheet.applyNavigationBarInsetPadding(content)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.9f) }
        var job: Job? = null
        dialog.setOnDismissListener {
            job?.cancel()
            image.setImageDrawable(null)
            syncTicket?.let { contribution.cancelRevoke(it) }
            lifecycleScope.launch { service.qr.cancel(); activeSheet = null }
        }
        dialog.show()
        PmMessage.register(dialog)
        job = lifecycleScope.launch {
            try {
                val context = syncTicket?.let { contribution.beginRenewal(requireNotNull(target), it) }
                var state = withContext(Dispatchers.IO) { service.qr.start(target, context?.capture?.localRevision) }
                while (dialog.isShowing) {
                    when (state.state) {
                        "completed" -> {
                            val syncResult = if (context != null) {
                                status.text = "正在确认凭据同步"
                                state.committedRevision?.let { contribution.finishRenewal(context, it) } ?: "skipped"
                            } else null
                            dialog.dismiss()
                            PmNotificationBanner.show(
                                this@ConceptVipActivity,
                                BannerSpec(
                                    "concept-vip-login",
                                    "概念会员",
                                    if (state.hasDeviceBinding) "账号登录成功" else "账号登录成功，设备尚未绑定",
                                ),
                            )
                            syncResult?.let { notifyRenewal(it) }
                            refresh()
                            return@launch
                        }
                        "expired" -> {
                            status.text = "二维码已过期，请关闭后重新获取"
                            image.isVisible = false
                            return@launch
                        }
                        "confirming" -> status.text = "已扫码，请在手机上确认"
                        "unknown" -> status.text = "登录状态暂无法确认"
                        else -> status.text = "请使用酷狗扫码登录"
                    }
                    if (!image.isVisible && state.qrUrl != null) {
                        val qrUrl = requireNotNull(state.qrUrl)
                        val bitmap = withContext(Dispatchers.Default) { qrBitmap(qrUrl) }
                        image.setImageBitmap(bitmap)
                        image.isVisible = true
                    }
                    delay(maxOf(500L, state.nextPollAt - System.currentTimeMillis()))
                    state = service.pollQr(state.id)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.text = "登录请求失败，请关闭后重新尝试"
                image.isVisible = false
            }
        }
    }

    private fun qrBitmap(value: String): Bitmap {
        val size = 540
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 3))
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }

    override fun onDestroy() {
        activeSheet?.dismiss()
        super.onDestroy()
    }
}
