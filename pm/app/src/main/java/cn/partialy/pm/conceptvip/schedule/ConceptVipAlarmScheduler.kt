package cn.partialy.pm.conceptvip.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * 概念会员每日定时闹钟调度器（复刻 KGAutoCheckin-Android 的时间窗口随机 + 持久化抽签 + 精确闹钟降级机制）。
 *
 * - 支持时间窗口内每日随机抽取一个分钟点，或固定时刻
 * - 抽定时刻持久化在 ConceptVipAutoConfigStore：重启/打开应用按原值重排，不重抽
 * - Android 12+ 优先 setExactAndAllowWhileIdle，未获精确闹钟权限自动降级 setAndAllowWhileIdle
 * - 一次性闹钟接力链：执行完毕由服务续排下一次（allowToday = false）
 */
internal object ConceptVipAlarmScheduler {
    private const val REQUEST_CODE = 8621

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ConceptVipAlarmReceiver::class.java).setAction(ConceptVipAlarmReceiver.ACTION_FIRE)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return runCatching {
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        }.getOrDefault(false)
    }

    /**
     * 幂等重排入口：
     * 1) 自动定时未开启或无参与账号 → 取消闹钟并清零 nextPick
     * 2) 已有未过期的抽定时刻 → 原样恢复闹钟
     * 3) 时刻已过期或未抽定 → 按规则重抽、持久化并注册闹钟
     */
    fun ensureArmed(context: Context, allowToday: Boolean): Long {
        val app = context.applicationContext
        val store = ConceptVipAutoConfigStore(app)
        val settings = store.read()
        if (!settings.autoEnabled || settings.accounts.isEmpty()) {
            cancel(app)
            return 0L
        }
        val now = System.currentTimeMillis()
        val at = settings.nextPickEpochMillis.takeIf { it > now } ?: run {
            val picked = computeNextPick(
                mode = settings.mode,
                startMinute = settings.startMinute,
                endMinute = settings.endMinute,
                allowToday = allowToday,
                nowMillis = now,
                zone = ZoneId.systemDefault(),
            )
            store.updateNextPick(picked)
            picked
        }
        register(app, at)
        return at
    }

    /**
     * 计算下一次执行时刻（纯函数，分钟粒度，秒/毫秒归零）。
     * - window 模式：
     *   - allowToday=true：若今天窗口还有剩余，在 [max(start, nowMin + 1), end) 内均匀随机；否则抽明天 [start, end)
     *   - allowToday=false：若 start > nowMin，抽今天 [start, end)；否则抽明天 [start, end)
     * - fixed 模式（或非法窗口兜底）：按 startMinute 整分执行，今天未过则今天，否则明天
     */
    fun computeNextPick(
        mode: String,
        startMinute: Int,
        endMinute: Int,
        allowToday: Boolean,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        random: Random = Random.Default,
    ): Long {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val today = zdt.toLocalDate()
        val nowMinuteOfDay = zdt.hour * 60 + zdt.minute
        val start = startMinute.coerceIn(0, 1439)
        val end = endMinute.coerceIn(0, 1439)

        fun toEpoch(date: LocalDate, minuteOfDay: Int): Long =
            date.atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).atZone(zone).toInstant().toEpochMilli()

        if (mode != ConceptVipAutoSettings.MODE_WINDOW || end <= start) {
            val offset = if (allowToday && start > nowMinuteOfDay) 0L
            else if (!allowToday && start > nowMinuteOfDay) 0L
            else 1L
            return toEpoch(today.plusDays(offset), start)
        }

        return if (allowToday) {
            val lo = maxOf(start, nowMinuteOfDay + 1)
            if (lo < end) {
                val picked = lo + random.nextInt(end - lo)
                toEpoch(today, picked)
            } else {
                val picked = start + random.nextInt(end - start)
                toEpoch(today.plusDays(1), picked)
            }
        } else {
            val targetDate = if (start > nowMinuteOfDay) today else today.plusDays(1)
            val picked = start + random.nextInt(end - start)
            toEpoch(targetDate, picked)
        }
    }

    private fun register(context: Context, atMillis: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context)
        runCatching {
            if (canScheduleExact(context)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            }
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        runCatching {
            app.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(app))
        }
        runCatching {
            ConceptVipAutoConfigStore(app).updateNextPick(0L)
        }
    }
}
