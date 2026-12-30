package cn.partialy.pm.logging.crash

import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * 崩溃应急文件记录模型，仅在启动导入并确认 commit 后删除。
 */
data class CrashSpoolRecord(
    val eventId: String,
    val occurredAt: Long,
    val elapsedMs: Long,
    val scene: String = "app_crash",
    val errorType: String,
    val errorMessage: String,
    val stackTrace: String,
    val appVersion: String = "",
    val accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
    val eventName: String = "app_crash",
    val threadName: String = "",
    val isMainThread: Boolean = true,
    val methodName: String = "",
    val traceId: String? = null,
)

/**
 * 进程崩溃应急通道：
 * - 同步原子写（`.tmp` -> `renameTo`），绝不等待 writer、网络或打开主库。
 * - 单文件硬限制 <= 16 KiB，最多 20 个文件（总计 <= 320 KiB）。
 */
class CrashSpool(
    private val spoolDir: File,
    private val maxSingleFileBytes: Int = MAX_SINGLE_FILE_BYTES,
    private val maxFiles: Int = MAX_FILES,
) {
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    fun clear() = synchronized(fileLock) {
        if (!spoolDir.exists()) return@synchronized
        val files = checkNotNull(spoolDir.listFiles())
        files.filter { it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".json.tmp")) }
            .forEach { check(it.delete() || !it.exists()) }
    }

    fun writeCrashSync(record: CrashSpoolRecord): Boolean = synchronized(fileLock) {
        runCatching {
            if (!spoolDir.exists()) {
                spoolDir.mkdirs()
            }
            val sanitized = record.copy(
                errorMessage = LogSanitizer.sanitizeText(record.errorMessage, 1024),
                stackTrace = LogSanitizer.sanitizeText(record.stackTrace, 12_000),
            )
            val jsonBytes = fitRecordToLimit(sanitized)
            val safeId = sanitized.eventId.replace(Regex("""[^A-Za-z0-9_\-]"""), "_")
            val fileName = "${sanitized.occurredAt}_$safeId.json"
            val target = File(spoolDir, fileName)
            val tmp = File(spoolDir, "$fileName.tmp")
            tmp.writeBytes(jsonBytes)
            if (target.exists()) {
                target.delete()
            }
            val renamed = tmp.renameTo(target)
            if (!renamed) {
                target.writeBytes(jsonBytes)
                tmp.delete()
            }
            trimExcessFiles()
            true
        }.getOrDefault(false)
    }

    fun readPending(): List<CrashSpoolRecord> {
        return runCatching {
            if (!spoolDir.isDirectory) return emptyList()
            val files = spoolDir.listFiles { file ->
                file.isFile && file.name.endsWith(".json")
            }?.sortedBy { it.name }.orEmpty()

            val result = mutableListOf<CrashSpoolRecord>()
            for (file in files) {
                val parsed = runCatching {
                    val raw = file.readText(StandardCharsets.UTF_8)
                    gson.fromJson(raw, CrashSpoolRecord::class.java)
                }.getOrNull()
                if (parsed == null || parsed.eventId.isBlank()) {
                    // 损坏文件直接删除，防止每次启动死循环。
                    runCatching { file.delete() }
                } else {
                    result.add(parsed)
                }
            }
            result.sortedBy { it.occurredAt }
        }.getOrDefault(emptyList())
    }

    fun delete(eventId: String): Boolean {
        return runCatching {
            if (!spoolDir.isDirectory) return false
            val safeId = eventId.replace(Regex("""[^A-Za-z0-9_\-]"""), "_")
            val matches = spoolDir.listFiles { file ->
                file.isFile && file.name.endsWith("_$safeId.json")
            }.orEmpty()
            var deleted = false
            for (file in matches) {
                if (file.delete()) deleted = true
            }
            deleted
        }.getOrDefault(false)
    }

    fun totalBytes(): Long {
        if (!spoolDir.isDirectory) return 0L
        return spoolDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    private fun trimExcessFiles() {
        val files = spoolDir.listFiles { file ->
            file.isFile && file.name.endsWith(".json")
        }?.sortedBy { it.name }.orEmpty()
        if (files.size <= maxFiles) return
        val toRemove = files.size - maxFiles
        for (i in 0 until toRemove) {
            runCatching { files[i].delete() }
        }
    }

    private fun fitRecordToLimit(record: CrashSpoolRecord): ByteArray {
        val first = gson.toJson(record).toByteArray(StandardCharsets.UTF_8)
        if (first.size <= maxSingleFileBytes) return first

        var currentStack = record.stackTrace
        var currentMsg = record.errorMessage
        // 优先缩减 stackTrace，必要时再缩减 errorMessage，始终保留合法 JSON。
        while (currentStack.length > 256) {
            currentStack = currentStack.take((currentStack.length * 0.6).toInt())
            val candidate = gson.toJson(
                record.copy(errorMessage = currentMsg, stackTrace = currentStack),
            ).toByteArray(StandardCharsets.UTF_8)
            if (candidate.size <= maxSingleFileBytes) return candidate
        }
        if (currentMsg.length > 128) {
            currentMsg = currentMsg.take(128)
        }
        return gson.toJson(
            record.copy(errorMessage = currentMsg, stackTrace = currentStack.take(256)),
        ).toByteArray(StandardCharsets.UTF_8)
    }

    companion object {
        private val fileLock = Any()
        const val SPOOL_DIR_NAME = "pm_log_crash_spool"
        const val EXPORT_DIR_NAME = "pm_log_exports"
        const val MAX_SINGLE_FILE_BYTES = 16 * 1024
        const val MAX_FILES = 20
    }
}
