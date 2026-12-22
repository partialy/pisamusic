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

    private val assetExtension = Regex("""[.](avif|gif|ico|jpeg|jpg|png|svg|webp|aac|flac|m4a|m3u8|mp3|mp4|ogg|wav|woff2?|ttf|otf|zip)$""", RegexOption.IGNORE_CASE)

    fun shouldSkipRequest(request: Request): Boolean {
        val tag = request.tag(LogTraceTag::class.java)
        if (tag?.internalRequest == true) return true
        val path = request.url.encodedPath.lowercase()
        return internalPaths.any { path.startsWith(it) } ||
            request.header("Range") != null ||
            request.header("Accept").orEmpty().let { it.startsWith("image/") || it.startsWith("audio/") || it.startsWith("video/") } ||
            assetExtension.containsMatchIn(path)
    }

    fun isStreamingMedia(contentType: MediaType?): Boolean {
        if (contentType == null) return false
        val type = contentType.type.lowercase()
        if (type == "audio" || type == "video" || type == "image") return true
        val subtype = contentType.subtype.lowercase()
        return type == "application" && (subtype.contains("mpegurl") || subtype.contains("dash"))
    }
}
