package cn.partialy.pm.logging.network

import cn.partialy.pm.logging.trace.LogTraceTag
import okhttp3.MediaType
import okhttp3.Request

/**
 * 网络日志采集策略：
 * - 严格跳过内部日志/故障上报请求，防止上报产生新日志的递归循环。
 * - 标记流式/大媒体响应，绝不读取 body。
 */
object NetworkLogPolicy {
    private val internalPaths = listOf(
        "/api/client-logs", "/api/music-credentials/login",
        "/api/fault-reports",
        "/api/playback-source-traces",
    )

    fun shouldSkipRequest(request: Request): Boolean {
        val tag = request.tag(LogTraceTag::class.java)
        if (tag?.internalRequest == true) return true
        val path = request.url.encodedPath.lowercase()
        return internalPaths.any { path.startsWith(it) }
    }

    fun isStreamingMedia(contentType: MediaType?): Boolean {
        if (contentType == null) return false
        val type = contentType.type.lowercase()
        if (type == "audio" || type == "video" || type == "image") return true
        val subtype = contentType.subtype.lowercase()
        return type == "application" && (subtype == "octet-stream" || subtype.contains("mpegurl") || subtype.contains("dash"))
    }
}
