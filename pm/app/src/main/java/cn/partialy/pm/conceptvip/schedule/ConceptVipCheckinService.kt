package cn.partialy.pm.conceptvip.schedule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.ConceptVipActivity
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogLevel
import cn.partialy.pm.conceptvip.checkin.ConceptVipRunLock
import cn.partialy.pm.conceptvip.ui.ConceptVipBannerDispatcher
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 概念会员后台自动领取前台服务（dataSync）：
 * 由精确闹钟或“打开即领”触发，直连官方接口逐账号串行领取，实时输出进度通知与日志总线。
 */
class ConceptVipCheckinService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var acquired = false
    private var activeTrigger = ""
    private var activeIsManual = false
    private lateinit var nm: NotificationManager
    private lateinit var notifier: ConceptVipNotifier
    private lateinit var logArchive: ConceptVipLogArchive

    @Volatile private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        notifier = ConceptVipNotifier(applicationContext)
        logArchive = ConceptVipLogArchive(applicationContext)
        nm.createNotificationChannel(
            NotificationChannel(
                ConceptVipNotifier.CHANNEL_PROGRESS,
                "KLAUTO 领取进度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "自动领取 KLAUTO 执行过程中的实时进度"
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (job != null) {
                    job?.cancel()
                } else {
                    if (activeTrigger == "alarm") scheduleNextIfNeeded(allowToday = false)
                    finishRun()
                }
            }
            else -> {
                val trigger = intent?.getStringExtra(EXTRA_TRIGGER) ?: "alarm"
                val isManual = trigger == TRIGGER_MANUAL
                val targetUids = intent?.getStringArrayListExtra(EXTRA_TARGET_UIDS)?.toList().orEmpty()
                val label = when (trigger) {
                    TRIGGER_MANUAL -> "手动领取"
                    "startup" -> "启动补领"
                    else -> "定时领取"
                }
                if (job?.isActive != true) {
                    activeTrigger = trigger
                    activeIsManual = isManual
                }
                startAsForeground("准备$label...")
                when {
                    job?.isActive == true -> Unit
                    !ConceptVipRunLock.tryAcquire(trigger) -> {
                        updateProgress("检测到正在领取中，本次后台任务自动避让")
                        if (!isManual && shouldNotify()) {
                            notifier.notifySkipped("应用内正在执行领取，本次${label}自动避让")
                        }
                        if (trigger == "alarm") scheduleNextIfNeeded(allowToday = false)
                        finishRun()
                    }
                    else -> {
                        acquired = true
                        job = scope.launch {
                            holdWakeLock()
                            try {
                                if (isManual) {
                                    runManualAccounts(targetUids)
                                } else {
                                    runScheduledAccounts(trigger, label)
                                }
                            } catch (e: CancellationException) {
                                postLog(ConceptVipLogEvent.warn(if (isManual) "已手动取消本次领取" else "${label}已取消"))
                            } finally {
                                if (acquired) {
                                    ConceptVipRunLock.release()
                                    acquired = false
                                }
                                releaseWakeLock()
                                if (trigger == "alarm") scheduleNextIfNeeded(allowToday = false)
                                finishRun()
                            }
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        job?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        job?.cancel()
        if (acquired) {
            ConceptVipRunLock.release()
            acquired = false
        }
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun shouldNotify(): Boolean = runCatching {
        ConceptVipAutoConfigStore(applicationContext).read().notify
    }.getOrDefault(true)

    @dagger.hilt.EntryPoint
    @dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
    interface PermissionEntryPoint {
        fun configManager(): cn.partialy.pm.network.config.ConfigManager
    }

    private suspend fun verifyKlAutoPermission(): Boolean {
        val token = cn.partialy.pm.network.auth.AccountSessionStore.read(applicationContext).token
        val configManager = dagger.hilt.android.EntryPointAccessors.fromApplication(
            applicationContext,
            PermissionEntryPoint::class.java,
        ).configManager()
        val result = configManager.verifyKlAutoLivePermission(token)
        return result == cn.partialy.pm.network.config.ConfigManager.KlAutoLiveCheckResult.ALLOWED
    }

    private suspend fun runManualAccounts(targetUids: List<String>) {
        if (!verifyKlAutoPermission()) {
            postLog(ConceptVipLogEvent.warn(cn.partialy.pm.network.config.MusicSourceRuntime.PERMISSION_DENIED_MESSAGE))
            return
        }
        val service = ConceptVipService(applicationContext)
        val allById = runCatching { service.list() }.getOrDefault(emptyList()).associateBy { it.userid }
        val targets = targetUids.distinct().mapNotNull { allById[it] }
        if (targets.isEmpty()) {
            postLog(ConceptVipLogEvent.warn("暂无有效的本地 KLAUTO 账号"))
            return
        }

        if (!awaitNetwork()) {
            postLog(ConceptVipLogEvent.warn("等待网络超时（${NETWORK_WAIT_SECONDS}秒），仍尝试继续执行"))
        }

        postLog(ConceptVipLogEvent.info("==== 开始手动领取（共 ${targets.size} 个账号）===="))
        updateProgress("开始手动领取（共 ${targets.size} 个账号）")

        val results = mutableListOf<ConceptVipCheckinOutcome>()
        targets.forEachIndexed { idx, acc ->
            val name = acc.nickname.ifBlank { acc.userid }
            updateProgress("领取中：$name（${idx + 1}/${targets.size}）")
            try {
                val outcome = service.runCheckinForAccount(acc.userid) { event -> postLog(event) }
                results.add(outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLog(ConceptVipLogEvent.error("账号 $name 执行异常：${e.message ?: "未知错误"}"))
            }
        }
        postLog(ConceptVipLogEvent.info("==== 手动领取结束 ===="))
        if (results.isNotEmpty()) {
            val preferStatusBarOnly = !PmOverlayRuntime.isAppInForeground() && PmOverlayRuntime.canDrawOverlays()
            val systemNotified = notifier.notifyResult(results, preferStatusBarOnly = preferStatusBarOnly)
            ConceptVipBannerDispatcher.publishResult(
                results = results,
                systemNotified = systemNotified,
                allowHiddenFallback = !systemNotified,
                allowBackgroundOverlay = true,
            )
        }
    }

    private suspend fun runScheduledAccounts(trigger: String, label: String) {
        if (!verifyKlAutoPermission()) {
            return
        }
        val config = ConceptVipAutoConfigStore(applicationContext).read()
        val service = ConceptVipService(applicationContext)
        val allAccounts = runCatching { service.list() }.getOrDefault(emptyList())
        val targets = allAccounts.filter { it.userid in config.accounts }
        if (targets.isEmpty()) {
            postLog(ConceptVipLogEvent.warn("暂无已启用的 KLAUTO 账号，跳过本次$label"))
            if (config.notify) notifier.notifySkipped("暂无已启用的 KLAUTO 账号，本次${label}已跳过")
            return
        }

        val now = System.currentTimeMillis()
        var weeklyRefreshed = false
        if (config.autoRefreshWeekly) {
            targets.forEach { acc ->
                val name = acc.nickname.ifBlank { acc.userid }
                if (service.shouldAutoRefresh(acc.userid, now)) {
                    weeklyRefreshed = true
                    if (!awaitNetwork()) {
                        postLog(ConceptVipLogEvent.warn("等待网络超时，仍尝试检查周日续票"))
                    }
                    when (service.refreshToken(acc.userid) { postLog(it) }) {
                        is ConceptVipService.RefreshFlowResult.AuthExpired -> {
                            if (config.notify) notifier.notifyReloginNeeded(name)
                        }
                        else -> Unit
                    }
                }
            }
        }

        val refreshMap = runCatching { service.refreshStates() }.getOrDefault(emptyMap())
        val today = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
        val pendingTargets = targets.filter { acc ->
            service.findDayRecord(acc.userid, today)?.success != true &&
                refreshMap[acc.userid]?.needsRelogin != true
        }
        if (pendingTargets.isEmpty()) {
            val skipMsg = if (weeklyRefreshed) "本周 Token 保活检查完成，今日会员已全部领取" else "今日已全部领取成功，本次${label}自动跳过"
            postLog(ConceptVipLogEvent.info(skipMsg))
            if (config.notify) notifier.notifySkipped(skipMsg)
            return
        }

        if (!awaitNetwork()) {
            postLog(ConceptVipLogEvent.warn("等待网络超时（${NETWORK_WAIT_SECONDS}秒），仍尝试继续执行"))
        }

        postLog(ConceptVipLogEvent.info("==== ${label}开始（共 ${pendingTargets.size} 个账号）===="))
        updateProgress("开始${label}（共 ${pendingTargets.size} 个账号）")

        val results = mutableListOf<ConceptVipCheckinOutcome>()
        pendingTargets.forEachIndexed { idx, acc ->
            val name = acc.nickname.ifBlank { acc.userid }
            updateProgress("领取中：$name（${idx + 1}/${pendingTargets.size}）")
            try {
                val outcome = service.runCheckinForAccount(acc.userid) { event -> postLog(event) }
                results.add(outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLog(ConceptVipLogEvent.error("账号 $name 执行异常：${e.message ?: "未知错误"}"))
            }
        }
        postLog(ConceptVipLogEvent.info("==== ${label}结束 ===="))
        if (results.isNotEmpty()) {
            val preferStatusBarOnly = !PmOverlayRuntime.isAppInForeground() && PmOverlayRuntime.canDrawOverlays()
            val systemNotified = if (config.notify) {
                notifier.notifyResult(results, preferStatusBarOnly = preferStatusBarOnly)
            } else {
                false
            }
            ConceptVipBannerDispatcher.publishResult(
                results = results,
                systemNotified = systemNotified,
                allowHiddenFallback = config.notify && !systemNotified,
                allowBackgroundOverlay = config.notify,
            )
        }
    }

    private suspend fun awaitNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val deadline = System.currentTimeMillis() + NETWORK_WAIT_SECONDS * 1000L
        while (System.currentTimeMillis() < deadline) {
            if (isNetworkValidated(cm)) return true
            updateProgress("等待网络连接...")
            delay(2000L)
        }
        return isNetworkValidated(cm)
    }

    private fun isNetworkValidated(cm: ConnectivityManager): Boolean = runCatching {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    private fun postLog(event: ConceptVipLogEvent) {
        ConceptVipLogBus.record(logArchive, event)
        val now = System.currentTimeMillis()
        val important = event.level == ConceptVipLogLevel.ACCOUNT ||
            event.level == ConceptVipLogLevel.SUCCESS ||
            event.level == ConceptVipLogLevel.ERROR
        if (important || now - lastNotifyAt >= 1500L) {
            lastNotifyAt = now
            updateProgress(event.message)
        }
    }

    private fun startAsForeground(text: String) {
        startForeground(
            NOTIFY_PROGRESS_ID,
            buildProgressNotification(text),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    private fun updateProgress(text: String) {
        runCatching { nm.notify(NOTIFY_PROGRESS_ID, buildProgressNotification(text)) }
    }

    private fun buildProgressNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            8622,
            Intent(this, ConceptVipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            8623,
            Intent(this, ConceptVipCheckinService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, ConceptVipNotifier.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle(if (activeIsManual) "KLAUTO 领取中" else "KLAUTO 自动领取中")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "取消", stopIntent)
            .build()
    }

    private fun scheduleNextIfNeeded(allowToday: Boolean) {
        val app = applicationContext
        processScope.launch {
            withContext(NonCancellable) {
                runCatching {
                    // 消耗本次已触发的抽定时刻后再续排下一次
                    val store = ConceptVipAutoConfigStore(app)
                    val s = store.read()
                    if (s.autoEnabled && s.nextPickEpochMillis <= System.currentTimeMillis()) {
                        store.updateNextPick(0L)
                    }
                    ConceptVipAlarmScheduler.ensureArmed(app, allowToday = allowToday)
                }
            }
        }
    }

    private fun finishRun() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun holdWakeLock() {
        runCatching {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pisamusic:concept_vip_checkin")
                ?.apply {
                    setReferenceCounted(false)
                    acquire(WAKELOCK_TIMEOUT_MS)
                }
        }.onFailure { wakeLock = null }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    companion object {
        const val ACTION_STOP = "cn.partialy.pm.action.CONCEPT_VIP_CHECKIN_STOP"
        const val EXTRA_TRIGGER = "trigger"
        const val EXTRA_TARGET_UIDS = "target_uids"
        const val TRIGGER_MANUAL = "manual"
        private const val NOTIFY_PROGRESS_ID = 8613
        private const val NETWORK_WAIT_SECONDS = 60
        private const val WAKELOCK_TIMEOUT_MS = 15 * 60 * 1000L

        /** 进程级协程作用域：Service 销毁后仍保证闹钟续排完成。 */
        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun start(context: Context, trigger: String = "alarm") {
            val intent = Intent(context, ConceptVipCheckinService::class.java)
                .putExtra(EXTRA_TRIGGER, trigger)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startManual(context: Context, targetUids: List<String>) {
            val intent = Intent(context, ConceptVipCheckinService::class.java)
                .putExtra(EXTRA_TRIGGER, TRIGGER_MANUAL)
                .putStringArrayListExtra(EXTRA_TARGET_UIDS, ArrayList(targetUids.distinct()))
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, ConceptVipCheckinService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }
}
