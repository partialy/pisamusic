package cn.partialy.pm.logging.ui

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.logging.db.UnifiedLogKind
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * 客户端日志中心安全展示格式化器（仅 Debug 可见）：
 * - 程序报错（CRASH / 程序告警）：展示线程、报错方法/行号、异常类型、错误消息与完整脱敏调用堆栈；
 * - 业务/网络日志：严格隐藏域名、URL、IP 与接口路径，仅展示安全摘要字段；详细请求体上报后供管理员排查。
 */
object LogDisplayFormatter {

    private val schemeUrlRegex = Regex(
        """(?:https?|wss?|file|ftp)://[^\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val ipv4PortRegex = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?(?:/[^\s"'<>]*)?""")
    private val domainOrHostRegex = Regex(
        """\b(?!java\.|javax\.|kotlin\.|kotlinx\.|android\.|androidx\.|cn\.partialy\.|okhttp3\.|okio\.|retrofit2\.|com\.google\.|dalvik\.|sun\.)[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+){1,}(?::\d+)?(?:/[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val apiPathRegex = Regex(
        """(?:\b(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\s+)?/[a-zA-Z0-9_.-]+(?:/[a-zA-Z0-9_.:-]+)*""",
        RegexOption.IGNORE_CASE,
    )
    private val standaloneMethodRegex = Regex("""^\s*(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\b\s*""", RegexOption.IGNORE_CASE)
    private val technicalEventKeyRegex = Regex("""^[a-z0-9_.:-]+$""")

    private val eventLabels = mapOf(
        "http_request" to "网络请求",
        "http_response" to "网络请求",
        "http_failed" to "网络请求失败",
        "http_business_failed" to "服务响应异常",
        "http_parse_failed" to "数据解析失败",
        "http_cancelled" to "网络请求已取消",
        "media_cdn_response" to "音频流读取",
        "media_cdn_failed" to "音频流读取失败",
        "playback_resolve" to "播放取链",
        "playback_start" to "开始播放",
        "playback_state" to "播放状态变化",
        "playback_error" to "播放异常",
        "playback_source_fallback" to "自动换源",
        "media_cache_hit" to "本地缓存命中",
        "media_cache_miss" to "本地缓存未命中",
        "media_cache_range_hit" to "缓存分片命中",
        "media_cache_request" to "媒体缓存读取",
        "media_cache_fill" to "媒体后台缓存",
        "media_cache_recover" to "音频断流恢复",
        "download_task" to "下载任务",
        "download_start" to "开始下载",
        "download_complete" to "下载完成",
        "download_failed" to "下载失败",
        "download_transfer" to "下载传输",
        "download_assets" to "下载后处理",
        "search_songs" to "搜索歌曲",
        "search_playlists" to "搜索歌单",
        "search_suggest" to "搜索联想",
        "search_failed" to "搜索失败",
        "source_match" to "跨音源匹配",
        "music_api_route" to "音乐服务调度",
        "network_system" to "系统网络请求",
        "network_gateway" to "音源网络请求",
        "app_crash" to "应用异常崩溃",
        "uncaught_main_crash" to "主线程异常",
        "uncaught_bg_crash" to "后台线程异常",
        "handled_exception" to "捕获异常",
        "app_runtime_warn" to "程序告警",
    )

    private val outcomeLabels = mapOf(
        "ok" to "成功", "success" to "成功", "http_ok" to "成功", "closed" to "已完成",
        "failed" to "失败", "business_failed" to "业务响应异常", "parse_failed" to "响应解析异常",
        "transport_failed" to "网络传输失败", "timeout" to "请求超时", "cancelled" to "已取消", "paused" to "已暂停",
        "queued" to "排队中", "playing" to "播放中", "stopped" to "已停止",
        "unavailable" to "暂不可用", "switched_success" to "换源成功",
        "origin_success" to "原音源成功", "all_failed" to "全部失败", "skipped" to "已跳过",
        "crashed" to "已拦截", "handled" to "已捕获",
    )

    private val failureStageLabels = mapOf(
        "dns" to "域名解析", "tls" to "安全连接", "connect" to "建立连接", "transport" to "网络传输",
        "http" to "服务响应", "decrypt" to "数据解密", "parse" to "数据解析", "business" to "业务校验",
        "open" to "打开音频流", "read" to "读取音频流", "close" to "关闭音频流",
    )

    fun isProgramError(item: UnifiedLogItem): Boolean =
        item.category == LogCategory.CRASH ||
            (item.category == LogCategory.SYSTEM && item.title.lowercase() == "app_runtime_warn")

    fun categoryZh(category: LogCategory): String = when (category) {
        LogCategory.PLAYBACK -> "播放"
        LogCategory.DOWNLOAD -> "下载"
        LogCategory.SEARCH -> "搜索"
        LogCategory.NETWORK -> "网络"
        LogCategory.SOURCE_MATCH -> "换源"
        LogCategory.SYSTEM -> "系统"
        LogCategory.WEBVIEW -> "网页"
        LogCategory.CRASH -> "代码报错"
    }

    /** 剥离 URL、域名、IP 与接口路径，同时保留 Java/Kotlin 异常类名。 */
    fun stripTechnicalLocation(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(schemeUrlRegex, "")
            .replace(ipv4PortRegex, "")
            .replace(domainOrHostRegex, "")
            .replace(apiPathRegex, "")
            .replace(standaloneMethodRegex, "")
            .replace(Regex("""\s*->\s*"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .trim('-', '·', ':', '：')
            .trim()
    }

    fun outcomeLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val lower = raw.trim().lowercase()
        outcomeLabels[lower]?.let { return it }
        if (lower.startsWith("http_")) {
            val code = lower.removePrefix("http_")
            return if (code == "ok") "成功" else "HTTP $code"
        }
        return stripTechnicalLocation(raw)
    }

    fun formatTitle(item: UnifiedLogItem): String {
        val rawTitle = item.title.trim()
        eventLabels[rawTitle.lowercase()]?.let { return it }
        return when {
            rawTitle.startsWith("crash:") -> {
                val suffix = rawTitle.removePrefix("crash:").lowercase()
                eventLabels[suffix] ?: "应用异常崩溃"
            }
            rawTitle.startsWith("fault:") -> "播放故障记录"
            rawTitle.startsWith("diag:") -> "播放状态诊断"
            rawTitle.startsWith("source_match:") -> {
                val suffix = outcomeLabel(rawTitle.removePrefix("source_match:"))
                if (suffix.isNotBlank()) "自动换源 · $suffix" else "自动换源"
            }
            rawTitle.isNotBlank() && !technicalEventKeyRegex.matches(rawTitle) -> {
                stripTechnicalLocation(rawTitle).ifBlank { "${categoryZh(item.category)}事件" }
            }
            else -> "${categoryZh(item.category)}事件"
        }
    }

    fun formatSummary(item: UnifiedLogItem): String {
        val json = parseObject(item.detailJson)
        val payload = json?.getAsJsonObjectOrNull("payload")
        val parts = mutableListOf<String>()

        if (isProgramError(item)) {
            val errType = (payload?.stringOrNull("error_type") ?: json?.stringOrNull("errorType") ?: json?.stringOrNull("errorCode"))
                ?.substringAfterLast('.')
            if (!errType.isNullOrBlank()) parts += errType
            val method = payload?.stringOrNull("method_name") ?: json?.stringOrNull("methodName")
            if (!method.isNullOrBlank()) parts += method
            val msg = stripTechnicalLocation(json?.stringOrNull("message") ?: json?.stringOrNull("errorMessage"))
            if (msg.isNotBlank()) parts += if (msg.length > 72) msg.take(72) + "…" else msg
            return parts.joinToString(" · ").ifBlank { "已记录堆栈" }
        }

        if (item.kind == UnifiedLogKind.PLAYBACK_SOURCE_TRACE) {
            val origin = json?.stringOrNull("originSource")?.uppercase()
            val actual = json?.stringOrNull("actualSource")?.uppercase()
            if (!origin.isNullOrBlank()) {
                parts += if (!actual.isNullOrBlank() && actual != origin) "$origin → $actual" else origin
            }
            val outcome = outcomeLabel(json?.stringOrNull("finalOutcome"))
            if (outcome.isNotBlank()) parts += outcome
            json?.longOrNull("totalDurationMs")?.let { parts += "${it} ms" }
            return parts.joinToString(" · ").ifBlank { "换源记录" }
        }

        val outcome = outcomeLabel(json?.stringOrNull("outcome"))
        if (outcome.isNotBlank()) parts += outcome
        val httpStatus = payload?.intOrNull("status") ?: json?.intOrNull("responseCode")
        if (httpStatus != null && (httpStatus < 200 || httpStatus >= 300)) {
            val label = "HTTP $httpStatus"
            if (label !in parts) parts += label
        }
        item.source?.trim()?.takeIf { it.isNotBlank() }?.let { parts += it.uppercase() }
        val durationMs = json?.longOrNull("durationMs") ?: payload?.longOrNull("total_ms")
        if (durationMs != null && durationMs >= 0L) parts += "${durationMs} ms"
        if (parts.isEmpty() && item.category != LogCategory.NETWORK) {
            val cleaned = stripTechnicalLocation(item.summary)
            if (cleaned.isNotBlank() && !technicalEventKeyRegex.matches(cleaned)) parts += cleaned
        }
        return parts.joinToString(" · ").ifBlank { "已记录" }
    }

    fun formatDetailFields(item: UnifiedLogItem, formattedTime: String): List<Pair<String, String>> {
        val json = parseObject(item.detailJson)
        val payload = json?.getAsJsonObjectOrNull("payload")
        val fields = mutableListOf<Pair<String, String>>()
        fields += "事件" to formatTitle(item)
        fields += "分类" to categoryZh(item.category)
        fields += "等级" to item.level.wireName
        fields += "时间" to formattedTime

        if (isProgramError(item)) {
            val thread = payload?.stringOrNull("thread")
            val isMain = payload?.booleanOrNull("is_main_thread")
            if (!thread.isNullOrBlank()) {
                val mainTag = if (isMain == true) "（主线程）" else if (isMain == false) "（后台线程）" else ""
                fields += "线程" to "$thread$mainTag"
            }
            val method = payload?.stringOrNull("method_name") ?: json?.stringOrNull("methodName")
            if (!method.isNullOrBlank()) fields += "触发位置" to method
            val errType = payload?.stringOrNull("error_type") ?: json?.stringOrNull("errorType") ?: json?.stringOrNull("errorCode")
            if (!errType.isNullOrBlank()) fields += "异常类型" to errType
            val msg = stripTechnicalLocation(json?.stringOrNull("message") ?: json?.stringOrNull("errorMessage"))
            if (msg.isNotBlank()) fields += "错误信息" to msg
            item.traceId?.takeIf { it.isNotBlank() }?.let { fields += "关联编号" to it }
            fields += "上报状态" to if (item.uploaded) "已上报" else "未上报（本地）"
            return fields
        }

        item.source?.trim()?.takeIf { it.isNotBlank() }?.let { fields += "音源" to it.uppercase() }
        if (item.kind == UnifiedLogKind.PLAYBACK_SOURCE_TRACE) {
            json?.stringOrNull("originSource")?.uppercase()?.let { fields += "原音源" to it }
            json?.stringOrNull("actualSource")?.uppercase()?.let { fields += "实际音源" to it }
            val outcome = outcomeLabel(json?.stringOrNull("finalOutcome"))
            if (outcome.isNotBlank()) fields += "结果" to outcome
            json?.longOrNull("totalDurationMs")?.let { fields += "耗时" to "${it} ms" }
        } else {
            val outcome = outcomeLabel(json?.stringOrNull("outcome"))
            if (outcome.isNotBlank()) fields += "结果" to outcome
            val durationMs = json?.longOrNull("durationMs") ?: payload?.longOrNull("total_ms")
            if (durationMs != null && durationMs >= 0L) fields += "耗时" to "${durationMs} ms"
        }
        val httpStatus = payload?.intOrNull("status") ?: json?.intOrNull("responseCode")
        if (httpStatus != null && (httpStatus < 200 || httpStatus >= 300)) fields += "状态码" to "HTTP $httpStatus"
        val businessCode = payload?.stringOrNull("business_code")
        if (!businessCode.isNullOrBlank() && businessCode != "0" && businessCode != "200") fields += "业务码" to businessCode
        val stageRaw = payload?.stringOrNull("failure_stage") ?: json?.stringOrNull("failedStage")
        if (!stageRaw.isNullOrBlank()) fields += "阶段" to (failureStageLabels[stageRaw.lowercase()] ?: stripTechnicalLocation(stageRaw))
        val errCode = json?.stringOrNull("errorCode") ?: json?.stringOrNull("errorType")
        if (!errCode.isNullOrBlank()) fields += "错误码" to stripTechnicalLocation(errCode)
        val reason = listOf(
            payload?.stringOrNull("response_message"),
            payload?.stringOrNull("error_message"),
            json?.stringOrNull("errorMessage"),
            json?.stringOrNull("errorSummary"),
        ).firstNotNullOfOrNull { stripTechnicalLocation(it).takeIf { v -> v.isNotBlank() && v != "[PRIVATE_ERROR]" } }
        if (reason != null) fields += "简要说明" to reason
        item.traceId?.takeIf { it.isNotBlank() }?.let { fields += "关联编号" to it }
        fields += "上报状态" to if (item.uploaded) "已上报" else "未上报（本地）"
        return fields
    }

    /** 提取程序报错的调用堆栈（仅对 CRASH / 程序告警返回，并剔除其中偶发的 URL）。 */
    fun extractStackTrace(item: UnifiedLogItem): String? {
        if (!isProgramError(item)) return null
        val json = parseObject(item.detailJson) ?: return null
        val payload = json.getAsJsonObjectOrNull("payload")
        val raw = payload?.stringOrNull("stack_trace")
            ?: json.stringOrNull("stackTrace")
            ?: return null
        val cleaned = raw.replace(schemeUrlRegex, "[URL]")
        return cleaned.takeIf { it.isNotBlank() }
    }

    private fun parseObject(raw: String?): JsonObject? =
        if (raw.isNullOrBlank()) null else runCatching { JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()
    private fun JsonObject.getAsJsonObjectOrNull(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.stringOrNull(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotBlank() }
    private fun JsonObject.intOrNull(key: String): Int? = get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }
    private fun JsonObject.longOrNull(key: String): Long? = get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() }
    private fun JsonObject.booleanOrNull(key: String): Boolean? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
}
