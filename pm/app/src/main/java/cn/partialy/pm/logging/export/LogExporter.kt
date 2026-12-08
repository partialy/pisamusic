package cn.partialy.pm.logging.export

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.LogQueryRepository
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.GsonBuilder
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 安全日志导出器：
 * - 以 Keyset 分页流式写入 ZIP（`manifest.json` + `events.jsonl`）。
 * - 逐条经过 `LogSanitizer` 二次脱敏，绝不直接分享 `.db` 文件。
 */
@Singleton
class LogExporter @Inject constructor(
    private val queryRepository: LogQueryRepository,
) {
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    fun exportToZip(
        outputStream: OutputStream,
        category: LogCategory? = null,
        minLevel: LogLevel? = null,
        traceId: String? = null,
        startTimeMs: Long? = null,
        endTimeMs: Long? = null,
        maxEvents: Int = 2000,
    ): Int {
        val safeMax = maxEvents.coerceIn(1, 5000)
        var exported = 0
        var beforeTime: Long? = null
        var beforeKey: String? = null

        ZipOutputStream(outputStream).use { zip ->
            zip.putNextEntry(ZipEntry("events.jsonl"))
            while (exported < safeMax) {
                val pageSize = minOf(100, safeMax - exported)
                val page = queryRepository.queryPage(
                    category = category,
                    minLevel = minLevel,
                    traceId = traceId,
                    startTimeMs = startTimeMs,
                    endTimeMs = endTimeMs,
                    beforeOccurredAt = beforeTime,
                    beforeStableKey = beforeKey,
                    limit = pageSize,
                )
                if (page.isEmpty()) break
                for (item in page) {
                    val line = serializeItem(item) + "\n"
                    zip.write(line.toByteArray(StandardCharsets.UTF_8))
                    exported++
                }
                val last = page.last()
                beforeTime = last.occurredAt
                beforeKey = last.stableKey
                if (page.size < pageSize) break
            }
            zip.closeEntry()

            val manifest = linkedMapOf(
                "schemaVersion" to 1,
                "exportedAtMs" to System.currentTimeMillis(),
                "exportedCount" to exported,
                "category" to (category?.wireName ?: "all"),
                "minLevel" to (minLevel?.wireName ?: "all"),
                "traceId" to (traceId ?: ""),
            )
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(gson.toJson(manifest).toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        return exported
    }

    internal fun serializeItem(item: UnifiedLogItem): String {
        val safeDetail = LogSanitizer.sanitizeJsonString(item.detailJson, 8192)
        val record = linkedMapOf(
            "kind" to item.kind.name.lowercase(),
            "id" to item.id,
            "occurredAt" to item.occurredAt,
            "category" to item.category.wireName,
            "level" to item.level.wireName,
            "title" to LogSanitizer.sanitizeText(item.title, 256),
            "summary" to LogSanitizer.sanitizeText(item.summary, 512),
            "source" to item.source,
            "traceId" to item.traceId,
            "uploaded" to item.uploaded,
            "detailJson" to safeDetail,
        )
        return gson.toJson(record)
    }
}
