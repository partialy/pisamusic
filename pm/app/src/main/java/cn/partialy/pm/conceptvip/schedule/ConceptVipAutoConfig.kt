package cn.partialy.pm.conceptvip.schedule

import android.content.Context
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException

/**
 * 概念会员自动领取配置（独立于 Pisa 账号，存在 noBackupFilesDir）。
 * - autoEnabled / openToCheckin 默认均为 false（需要用户显式开启）
 * - mode: "window"（时间窗口随机）或 "fixed"（固定时刻）
 * - nextPickEpochMillis: 已抽定的下一次执行时刻，重启/打开应用按原值恢复，不重抽
 */
@Serializable
internal data class ConceptVipAutoSettings(
    val autoEnabled: Boolean = false,
    val openToCheckin: Boolean = false,
    val autoRefreshWeekly: Boolean = false,
    val mode: String = MODE_WINDOW,
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 10 * 60,
    val nextPickEpochMillis: Long = 0L,
    val notify: Boolean = true,
    val accounts: List<String> = emptyList(),
) {
    fun validate() {
        require(mode == MODE_WINDOW || mode == MODE_FIXED) { "定时模式无效" }
        require(startMinute in 0..1439 && endMinute in 0..1439) { "定时时间无效" }
        require(mode != MODE_WINDOW || endMinute > startMinute) { "时间窗口结束时间必须晚于开始时间" }
        require(nextPickEpochMillis >= 0L) { "下次执行时间无效" }
        require(accounts.size <= MAX_ACCOUNTS) { "最多选择 $MAX_ACCOUNTS 个账号" }
        require(accounts.distinct().size == accounts.size) { "账号列表重复" }
        require(accounts.all { it.matches(UID_REGEX) }) { "账号标识无效" }
        require((!autoEnabled && !openToCheckin && !autoRefreshWeekly) || accounts.isNotEmpty()) { "请至少选择一个参与自动领取的账号" }
    }

    companion object {
        const val MODE_WINDOW = "window"
        const val MODE_FIXED = "fixed"
        const val MAX_ACCOUNTS = 20
        private val UID_REGEX = Regex("[1-9][0-9]{0,29}")
    }
}

internal class ConceptVipAutoConfigStore(context: Context) {
    private val target = AtomicFile(File(context.applicationContext.noBackupFilesDir, "concept-vip-auto-checkin.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun read(): ConceptVipAutoSettings = synchronized(LOCK) {
        val bytes = try {
            target.readFully()
        } catch (e: FileNotFoundException) {
            if (target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()) throw e
            return@synchronized ConceptVipAutoSettings()
        }
        runCatching {
            json.decodeFromString<ConceptVipAutoSettings>(bytes.toString(Charsets.UTF_8)).also { it.validate() }
        }.getOrElse { ConceptVipAutoSettings() }
    }

    fun save(settings: ConceptVipAutoSettings) = synchronized(LOCK) {
        settings.validate()
        val stream = target.startWrite()
        try {
            stream.write(json.encodeToString(settings).toByteArray(Charsets.UTF_8))
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
    }

    fun updateNextPick(epochMillis: Long) = synchronized(LOCK) {
        val current = read()
        save(current.copy(nextPickEpochMillis = epochMillis.coerceAtLeast(0L)))
    }

    fun removeAccount(userid: String): ConceptVipAutoSettings = synchronized(LOCK) {
        val current = read()
        val remaining = current.accounts.filterNot { it == userid }
        val next = current.copy(
            accounts = remaining,
            autoEnabled = current.autoEnabled && remaining.isNotEmpty(),
            openToCheckin = current.openToCheckin && remaining.isNotEmpty(),
            autoRefreshWeekly = current.autoRefreshWeekly && remaining.isNotEmpty(),
            nextPickEpochMillis = if (remaining.isEmpty()) 0L else current.nextPickEpochMillis,
        )
        save(next)
        next
    }

    companion object {
        private val LOCK = Any()
    }
}
