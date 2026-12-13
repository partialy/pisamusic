package cn.partialy.pm.conceptvip.checkin

import android.content.Context
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class ConceptVipLogLevel { INFO, ACCOUNT, STEP, SUCCESS, DATETIME, WARN, ERROR }

internal data class ConceptVipSequencedLog(
    val seq: Long,
    val event: ConceptVipLogEvent,
)

internal data class ConceptVipLogEvent(
    val timeText: String,
    val level: ConceptVipLogLevel = ConceptVipLogLevel.INFO,
    val message: String,
) {
    companion object {
        private val SHANGHAI = ZoneId.of("Asia/Shanghai")
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(SHANGHAI)

        private fun nowText(nowMillis: Long) = TIME_FORMAT.format(Instant.ofEpochMilli(nowMillis))

        fun info(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.INFO, msg)
        fun account(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.ACCOUNT, msg)
        fun step(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.STEP, msg)
        fun success(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.SUCCESS, msg)
        fun datetime(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.DATETIME, msg)
        fun warn(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.WARN, msg)
        fun error(msg: String, now: Long = System.currentTimeMillis()) = ConceptVipLogEvent(nowText(now), ConceptVipLogLevel.ERROR, msg)
    }
}

/**
 * 进程级领取互斥锁与执行状态。防止手动触发、打开即领与后台定时服务并发重复执行。
 */
internal object ConceptVipRunLock {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    @Volatile var startedAt: Long = 0L
        private set

    @Volatile var lastDurationMs: Long = 0L
        private set

    @Volatile var sourceLabel: String = ""
        private set

    fun tryAcquire(source: String = "manual"): Boolean = synchronized(this) {
        if (_running.value) return false
        _running.value = true
        startedAt = System.currentTimeMillis()
        sourceLabel = source
        true
    }

    fun release() = synchronized(this) {
        if (startedAt > 0L) {
            lastDurationMs = System.currentTimeMillis() - startedAt
            startedAt = 0L
        }
        sourceLabel = ""
        _running.value = false
    }

    fun resetLastDuration() = synchronized(this) {
        lastDurationMs = 0L
    }
}

/** 进程级实时日志总线，供前台服务与页面双向同步执行过程。 */
internal object ConceptVipLogBus {
    private val LOCK = Any()
    private var seq = 0L

    private val _events = MutableSharedFlow<ConceptVipLogEvent>(extraBufferCapacity = 4096)
    val events: SharedFlow<ConceptVipLogEvent> = _events.asSharedFlow()

    private val _sequencedEvents = MutableSharedFlow<ConceptVipSequencedLog>(extraBufferCapacity = 4096)
    val sequencedEvents: SharedFlow<ConceptVipSequencedLog> = _sequencedEvents.asSharedFlow()

    private val _clearSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val clearSignals: SharedFlow<Unit> = _clearSignals.asSharedFlow()

    fun post(event: ConceptVipLogEvent) {
        _events.tryEmit(event)
    }

    fun record(
        archive: ConceptVipLogArchive,
        event: ConceptVipLogEvent,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long = synchronized(LOCK) {
        archive.append(event, nowMillis)
        val next = ++seq
        _sequencedEvents.tryEmit(ConceptVipSequencedLog(next, event))
        _events.tryEmit(event)
        next
    }

    fun loadTodayWithSeq(
        archive: ConceptVipLogArchive,
        day: LocalDate = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()),
    ): Pair<Long, List<ConceptVipLogEvent>> = synchronized(LOCK) {
        seq to archive.loadDay(day)
    }

    fun clearDay(
        archive: ConceptVipLogArchive,
        day: LocalDate = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()),
    ) = synchronized(LOCK) {
        archive.clearDay(day)
        _clearSignals.tryEmit(Unit)
    }

    fun requestClear() {
        _clearSignals.tryEmit(Unit)
    }
}

/**
 * 按北京时间业务日持久化领取过程日志（保留 30 天，不含凭据/Token）。
 */
internal class ConceptVipLogArchive internal constructor(baseDir: File) {
    constructor(context: Context) : this(File(context.applicationContext.noBackupFilesDir, "concept-vip-logs"))

    private val dir = baseDir.apply { mkdirs() }
    private val dayFormat = DateTimeFormatter.ISO_LOCAL_DATE

    private fun fileFor(day: LocalDate): File = File(dir, "${day.format(dayFormat)}.log")

    fun append(event: ConceptVipLogEvent, nowMillis: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        runCatching {
            val day = ConceptVipSchedulePolicy.businessDay(nowMillis)
            val safeMsg = event.message.replace("\r", "").replace("\n", " ⏎ ")
            fileFor(day).appendText("${event.timeText}|${event.level.name}|$safeMsg\n", Charsets.UTF_8)
        }
    }

    fun loadDay(day: LocalDate = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis())): List<ConceptVipLogEvent> = synchronized(LOCK) {
        val file = fileFor(day)
        if (!file.exists()) return emptyList()
        runCatching {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                val parts = line.split("|", limit = 3)
                if (parts.size < 3) return@mapNotNull null
                val level = runCatching { ConceptVipLogLevel.valueOf(parts[1]) }.getOrDefault(ConceptVipLogLevel.INFO)
                ConceptVipLogEvent(parts[0], level, parts[2])
            }
        }.getOrDefault(emptyList())
    }

    fun clearDay(day: LocalDate = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis())) = synchronized(LOCK) {
        runCatching { fileFor(day).delete() }
    }

    fun cleanup(nowMillis: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        runCatching {
            val cutoff = ConceptVipSchedulePolicy.businessDay(nowMillis).minusDays(MAX_KEEP_DAYS).toEpochDay()
            dir.listFiles()?.forEach { file ->
                val date = runCatching { LocalDate.parse(file.nameWithoutExtension, dayFormat) }.getOrNull() ?: return@forEach
                if (date.toEpochDay() < cutoff) file.delete()
            }
        }
    }

    companion object {
        private const val MAX_KEEP_DAYS = 30L
        private val LOCK = Any()
    }
}
