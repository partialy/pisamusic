package cn.partialy.pm.listening

import java.net.URI

/** 仅同步已知公开 CDN 的稳定图片地址；不携带本地路径、签名或凭证。 */
internal fun normalizeListeningCover(source: String, raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotBlank() && it.length <= 2048 } ?: return null
    val hosts = when (source) {
        "kg", "kg-lite" -> Regex("^(?:img[a-z0-9-]*|album|singer)(?:\\.[a-z0-9-]+)*\\.(?:kugou|kgimg)\\.com$", RegexOption.IGNORE_CASE)
        "wy" -> Regex("^p[0-9]+\\.music\\.126\\.net$", RegexOption.IGNORE_CASE)
        "kw" -> Regex("^img[0-9]*\\.kuwo\\.cn$", RegexOption.IGNORE_CASE)
        else -> return null
    }
    return runCatching {
        val uri = URI(value)
        if (uri.scheme !in listOf("http", "https") || uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null ||
            !hosts.matches(uri.host.orEmpty()) || !Regex("\\.(jpg|jpeg|png|webp|gif|bmp|avif)$", RegexOption.IGNORE_CASE).containsMatchIn(uri.path.orEmpty())) return null
        if (uri.rawQuery?.split("&")?.any { !Regex("param=\\d{1,4}y\\d{1,4}").matches(it) } == true) return null
        value
    }.getOrNull()
}
