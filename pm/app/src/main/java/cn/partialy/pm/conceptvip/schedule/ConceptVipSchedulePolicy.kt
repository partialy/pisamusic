package cn.partialy.pm.conceptvip.schedule

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** Pure scheduling policy; persisted plans are reused until their configuration changes. */
object ConceptVipSchedulePolicy {
    enum class Mode { FIXED, WINDOW }
    data class Settings(
        val startupEnabled: Boolean = false,
        val dailyEnabled: Boolean = false,
        val mode: Mode = Mode.FIXED,
        val start: LocalTime = LocalTime.of(8, 0),
        val end: LocalTime = LocalTime.of(9, 0),
    )
    data class Plan(val atMillis: Long, val settings: Settings, val zoneId: String)
    private val businessZone = ZoneId.of("Asia/Shanghai")
    fun businessDay(atMillis: Long): LocalDate = Instant.ofEpochMilli(atMillis).atZone(businessZone).toLocalDate()

    fun next(settings: Settings, nowMillis: Long, zone: ZoneId, previous: Plan? = null, random: Random = Random.Default): Plan? {
        if (!settings.dailyEnabled) return null
        require(settings.start.second == 0 && settings.start.nano == 0)
        require(settings.end.second == 0 && settings.end.nano == 0)
        require(settings.mode != Mode.WINDOW || settings.start < settings.end) { "时间窗口结束必须晚于开始" }
        if (previous != null && previous.settings == settings && previous.zoneId == zone.id && previous.atMillis > nowMillis) return previous
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        for (offset in 0L..2L) {
            val date = today.plusDays(offset)
            val first = date.atTime(settings.start).atZone(zone).toInstant().toEpochMilli()
            val last = if (settings.mode == Mode.FIXED) first else date.atTime(settings.end).atZone(zone).toInstant().toEpochMilli()
            if (last <= nowMillis) continue
            val lower = maxOf(first, (Math.floorDiv(nowMillis, 60_000L) + 1) * 60_000L)
            if (lower > last) continue
            val at = if (settings.mode == Mode.FIXED) first else lower + random.nextLong((last - lower) / 60_000L + 1) * 60_000L
            return Plan(at, settings, zone.id)
        }
        error("无法计算下一次执行时间")
    }
}
