package cn.partialy.pm.network.qa

import cn.partialy.pm.pmdoc.PmDoc
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

object QaContentParser {

    private val gson = Gson()

    fun resolveContentDoc(doc: PmDoc?, fallbackAnswer: String? = null): PmDoc {
        if (doc != null && doc.blocks.isNotEmpty()) return doc
        return PmDocParser.plainTextDoc(fallbackAnswer.orEmpty())
    }

    fun normalizePostCommentResponse(raw: JsonElement?): QaPostCommentOutcome {
        val obj = raw?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return QaPostCommentOutcome.TopLevel(QaCommentDto())
        val kind = obj.get("kind")?.takeIf { it.isJsonPrimitive }?.asString
        if (kind == "reply" && obj.get("reply")?.isJsonObject == true) {
            return QaPostCommentOutcome.Reply(gson.fromJson(obj.get("reply"), QaReplyDto::class.java))
        }
        if (kind == "comment" && obj.get("comment")?.isJsonObject == true) {
            return QaPostCommentOutcome.TopLevel(gson.fromJson(obj.get("comment"), QaCommentDto::class.java))
        }
        val rootId = obj.stringOrNull("rootCommentId")
        return if (!rootId.isNullOrBlank()) {
            QaPostCommentOutcome.Reply(gson.fromJson(obj, QaReplyDto::class.java))
        } else {
            QaPostCommentOutcome.TopLevel(gson.fromJson(obj, QaCommentDto::class.java))
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString
}

class QaRequestIdTracker(
    private val prefix: String,
    private val idGenerator: () -> String = {
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(16)}".take(64)
    },
) {
    private var pendingKey: String? = null
    private var pendingId: String? = null

    fun acquire(payloadKey: String): String {
        val existing = pendingId
        if (pendingKey == payloadKey && !existing.isNullOrBlank()) {
            return existing
        }
        val created = idGenerator()
        pendingKey = payloadKey
        pendingId = created
        return created
    }

    fun clear() {
        pendingKey = null
        pendingId = null
    }
}

object QaTimeFormatter {
    fun formatDate(timestampMs: Long?, withTime: Boolean = false, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        val target = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }
        val pattern = when {
            withTime -> "yyyy-MM-dd HH:mm"
            target.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> "MM-dd"
            else -> "yyyy-MM-dd"
        }
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatDetailDate(timestampMs: Long?): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatRelative(timestampMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        val diff = nowMs - timestampMs
        return when {
            diff < 60_000L -> "刚刚"
            diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
            diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L} 天前"
            else -> formatDate(timestampMs, withTime = false, nowMs = nowMs)
        }
    }
}
