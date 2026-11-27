package cn.partialy.pm.network.musicservice

import cn.partialy.pm.model.SongType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** B 站媒体 CDN 校验来源，播放与下载的 Range 请求都需要带上。 */
internal fun musicServiceMediaHeaders(type: SongType, url: String): Map<String, String> {
    if (type != SongType.BILIBILI) return emptyMap()
    val host = url.toHttpUrlOrNull()?.host ?: return emptyMap()
    return if (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn") ||
        host.endsWith(".bilivideo.net")) {
        mapOf("Referer" to "https://www.bilibili.com/")
    } else emptyMap()
}
