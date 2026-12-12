package cn.partialy.pm.conceptvip.schedule

import android.content.Context
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.checkin.ConceptVipRunLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用启动时的概念会员协调器：
 * 1) 幂等核对每日定时闹钟（漏触发/强停恢复后自动续上）
 * 2) 清理 30 天前过期日志
 * 3) 若用户开启“打开即领”且存在今日未成功领取的启用账号，每进程最多自动拉起一次补领
 */
internal object ConceptVipStartupCoordinator {
    private val startupAttempted = AtomicBoolean(false)

    fun onAppStartup(context: Context) {
        val app = context.applicationContext
        runCatching { ConceptVipLogArchive(app).cleanup() }
        runCatching { ConceptVipAlarmScheduler.ensureArmed(app, allowToday = true) }

        if (!startupAttempted.compareAndSet(false, true)) return
        runCatching {
            val settings = ConceptVipAutoConfigStore(app).read()
            if (!settings.openToCheckin || settings.accounts.isEmpty()) return
            if (ConceptVipRunLock.running.value) return

            val service = ConceptVipService(app)
            val available = service.listBlocking().filter { it.userid in settings.accounts }
            if (available.isEmpty()) return

            val today = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
            val anyPending = available.any { acc ->
                service.findDayRecord(acc.userid, today)?.success != true
            }
            if (anyPending) {
                val event = ConceptVipLogEvent.info("「打开即领」已开启，检测到今日有待领账号，自动开始领取...")
                ConceptVipLogArchive(app).append(event)
                ConceptVipLogBus.post(event)
                ConceptVipCheckinService.start(app, trigger = "startup")
            }
        }
    }
}
