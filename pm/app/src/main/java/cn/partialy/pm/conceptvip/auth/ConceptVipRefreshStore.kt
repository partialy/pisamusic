package cn.partialy.pm.conceptvip.auth

import android.content.Context
import android.util.AtomicFile
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.WeekFields

@Serializable
internal data class ConceptVipRefreshRecord(
    val userid: String,
    val lastRefreshAt: Long = 0L,
    val lastRefreshWeekKey: String = "",
    val lastResult: String = "",
    val consecutiveFailures: Int = 0,
    val needsRelogin: Boolean = false,
    val lastAutoHealDay: String = "",
)

internal interface RefreshStateRepository {
    fun readAll(): List<ConceptVipRefreshRecord>
    fun read(userid: String): ConceptVipRefreshRecord?
    fun recordSuccess(userid: String, unchanged: Boolean, nowMillis: Long)
    fun recordAuthExpired(userid: String, nowMillis: Long)
    fun recordTransientError(userid: String, nowMillis: Long)
    fun clearRelogin(userid: String)
    fun canAutoHealToday(userid: String, nowMillis: Long): Boolean
    fun markAutoHealAttempted(userid: String, nowMillis: Long)
    fun remove(userid: String)
}

internal object ConceptVipRefreshPolicy {
    private val SHANGHAI = ZoneId.of("Asia/Shanghai")
    private const val SIX_DAYS_MS = 6L * 86_400_000L

    fun isoWeekKeyShanghai(nowMillis: Long): String {
        val date = Instant.ofEpochMilli(nowMillis).atZone(SHANGHAI).toLocalDate()
        val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
        val year = date.get(WeekFields.ISO.weekBasedYear())
        return "%04d-W%02d".format(year, week)
    }

    fun isSundayShanghai(nowMillis: Long): Boolean =
        Instant.ofEpochMilli(nowMillis).atZone(SHANGHAI).dayOfWeek == DayOfWeek.SUNDAY

    fun shouldAutoRefresh(record: ConceptVipRefreshRecord?, nowMillis: Long): Boolean {
        if (record?.needsRelogin == true) return false
        val weekKey = isoWeekKeyShanghai(nowMillis)
        if (isSundayShanghai(nowMillis) && record?.lastRefreshWeekKey != weekKey) {
            return true
        }
        val lastAt = record?.lastRefreshAt ?: 0L
        return lastAt > 0L && (nowMillis - lastAt) > SIX_DAYS_MS
    }
}

/**
 * 独立于加密凭据库的刷新状态存储（noBackupFilesDir/concept-vip-refresh-state.json），不含任何凭据。
 */
internal class ConceptVipRefreshStore(
    private val targetFile: File,
) : RefreshStateRepository {

    constructor(context: Context) : this(
        File(context.applicationContext.noBackupFilesDir, "concept-vip-refresh-state.json")
    )

    private val atomic = AtomicFile(targetFile)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun readAll(): List<ConceptVipRefreshRecord> = synchronized(LOCK) {
        val bytes = try {
            atomic.readFully()
        } catch (e: FileNotFoundException) {
            if (atomic.baseFile.exists() || File(atomic.baseFile.path + ".bak").exists()) throw e
            return@synchronized emptyList()
        }
        runCatching {
            json.decodeFromString<List<ConceptVipRefreshRecord>>(bytes.toString(Charsets.UTF_8))
                .filter { it.userid.matches(UID_REGEX) }
        }.getOrElse { emptyList() }
    }

    override fun read(userid: String): ConceptVipRefreshRecord? = synchronized(LOCK) {
        readAll().firstOrNull { it.userid == userid }
    }

    private fun saveAll(records: List<ConceptVipRefreshRecord>) {
        targetFile.parentFile?.mkdirs()
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(records).toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    private fun updateRecord(userid: String, transform: (ConceptVipRefreshRecord?) -> ConceptVipRefreshRecord?) {
        synchronized(LOCK) {
            val all = readAll()
            val prev = all.firstOrNull { it.userid == userid }
            val next = transform(prev)
            val filtered = all.filterNot { it.userid == userid }
            saveAll(if (next != null) filtered + next else filtered)
        }
    }

    override fun recordSuccess(userid: String, unchanged: Boolean, nowMillis: Long) {
        val weekKey = ConceptVipRefreshPolicy.isoWeekKeyShanghai(nowMillis)
        updateRecord(userid) { prev ->
            (prev ?: ConceptVipRefreshRecord(userid)).copy(
                lastRefreshAt = nowMillis,
                lastRefreshWeekKey = weekKey,
                lastResult = if (unchanged) "unchanged" else "refreshed",
                consecutiveFailures = 0,
                needsRelogin = false,
            )
        }
    }

    override fun recordAuthExpired(userid: String, nowMillis: Long) {
        updateRecord(userid) { prev ->
            val current = prev ?: ConceptVipRefreshRecord(userid)
            current.copy(
                lastResult = "auth_expired",
                consecutiveFailures = current.consecutiveFailures + 1,
                needsRelogin = true,
            )
        }
    }

    override fun recordTransientError(userid: String, nowMillis: Long) {
        updateRecord(userid) { prev ->
            val current = prev ?: ConceptVipRefreshRecord(userid)
            current.copy(
                lastResult = "transient_error",
                consecutiveFailures = current.consecutiveFailures + 1,
            )
        }
    }

    override fun clearRelogin(userid: String) {
        updateRecord(userid) { prev ->
            prev?.copy(consecutiveFailures = 0, needsRelogin = false)
        }
    }

    override fun canAutoHealToday(userid: String, nowMillis: Long): Boolean {
        val today = ConceptVipSchedulePolicy.businessDay(nowMillis).toString()
        val prev = read(userid)
        return prev?.lastAutoHealDay != today
    }

    override fun markAutoHealAttempted(userid: String, nowMillis: Long) {
        val today = ConceptVipSchedulePolicy.businessDay(nowMillis).toString()
        updateRecord(userid) { prev ->
            (prev ?: ConceptVipRefreshRecord(userid)).copy(lastAutoHealDay = today)
        }
    }

    override fun remove(userid: String) {
        updateRecord(userid) { null }
    }

    companion object {
        private val LOCK = Any()
        private val UID_REGEX = Regex("^[1-9][0-9]{0,29}$")
    }
}
