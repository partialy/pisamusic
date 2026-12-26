package cn.partialy.pm.logging.export

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.LogQueryRepository
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.logging.ui.LogDisplayFormatter
import com.google.gson.GsonBuilder
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 安全日志导出器：
 * - 以 Keyset 分页流式写入 ZIP（`manifest.json` + `events.jsonl`）。
 * - 仅导出客户端可见的安全摘要字段，隐藏域名、URL、接口路径与原始技术 JSON，绝不直接分享 `.db` 文件。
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

    internal fun serializeItem(item: UnifiedLogItem): String = serializeSafeItem(item, gson)

    companion object {
        private val defaultGson = GsonBuilder().disableHtmlEscaping().create()

        internal fun serializeSafeItem(
            item: UnifiedLogItem,
            gson: com.google.gson.Gson = defaultGson,
        ): String {
            val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(item.occurredAt))
            val safeFields = linkedMapOf<String, String>()
            for ((label, value) in LogDisplayFormatter.formatDetailFields(item, formattedTime)) {
                safeFields[label] = value
            }
            val record = linkedMapOf<String, Any?>(
                "kind" to item.kind.name.lowercase(),
                "id" to item.id,
                "occurredAt" to item.occurredAt,
                "category" to item.category.wireName,
                "level" to item.level.wireName,
                "title" to LogDisplayFormatter.formatTitle(item),
                "summary" to LogDisplayFormatter.formatSummary(item),
                "source" to item.source,
                "traceId" to item.traceId,
                "uploaded" to item.uploaded,
                "fields" to safeFields,
            )
            return gson.toJson(record)
        }
    }
}
