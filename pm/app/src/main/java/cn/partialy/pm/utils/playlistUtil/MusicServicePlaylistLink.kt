package cn.partialy.pm.utils.playlistUtil

import cn.partialy.pm.network.musicservice.MusicServiceSource
import java.net.URI
import java.net.URLDecoder

data class MusicServicePlaylistLink(val source: MusicServiceSource, val link: String)

object MusicServicePlaylistLinkParser {
    private val urls = Regex("https?://[^\\s<>\"“”《》]+", RegexOption.IGNORE_CASE)
    private val qqPlaylistPath = Regex("/n/ryqq/playlist/([1-9][0-9]{0,19})/?")
    private val qqPlaylistId = Regex("[1-9][0-9]{0,19}")
    private const val qqSharePath = "/n3/other/pages/details/playlist.html"

    private fun qqId(uri: URI): String? {
        qqPlaylistPath.matchEntire(uri.rawPath.orEmpty())?.let { return it.groupValues[1] }
        if (uri.rawPath != qqSharePath) return null
        val ids = uri.rawQuery.orEmpty().split('&').mapNotNull { parameter ->
            val key = parameter.substringBefore('=')
            if (URLDecoder.decode(key, "UTF-8") == "id") {
                URLDecoder.decode(parameter.substringAfter('=', ""), "UTF-8")
            } else null
        }
        return ids.singleOrNull()?.takeIf(qqPlaylistId::matches)
    }

    fun extractQqPlaylistId(linkOrText: String): String? =
        parse(linkOrText)?.takeIf { it.source == MusicServiceSource.QQ }?.link?.substringAfterLast('/')

    fun parse(text: String): MusicServicePlaylistLink? {
        val normalized = text.replace("\\:", ":").replace("\\/", "/").replace("&amp;", "&")
        for (match in urls.findAll(normalized)) {
            val uri = runCatching { URI(match.value.trimEnd { it in "。，、；;！）》]}」』," }) }.getOrNull() ?: continue
            if (uri.userInfo != null || uri.port != -1 || uri.scheme?.lowercase() !in setOf("http", "https")) continue
            val host = uri.host?.lowercase() ?: continue
            val path = uri.path.orEmpty()
            if (host == "y.qq.com") {
                val id = runCatching { qqId(uri) }.getOrNull() ?: continue
                return MusicServicePlaylistLink(MusicServiceSource.QQ, "https://y.qq.com/n/ryqq/playlist/$id")
            }
            val source = when {
                host in setOf("kuwo.cn", "www.kuwo.cn") && path.matches(Regex("/playlist_detail/\\d+/?")) -> MusicServiceSource.KUWO
                host in setOf("qishui.com", "www.qishui.com") && path.matches(Regex("/playlist/\\d+/?")) -> MusicServiceSource.SODA
                host == "music.migu.cn" && path == "/v5/" && uri.rawFragment.orEmpty().startsWith("/playlist?") -> MusicServiceSource.MIGU
                host == "music.91q.com" && path.matches(Regex("/songlist/\\d+/?")) -> MusicServiceSource.QIANQIAN
                host in setOf("bilibili.com", "www.bilibili.com") && path.matches(Regex("/video/BV[a-zA-Z0-9]+/?")) -> MusicServiceSource.BILIBILI
                host == "music.apple.com" && path.matches(Regex("/[a-z]{2}/playlist/.+/pl\\.[a-zA-Z0-9.-]+/?")) -> MusicServiceSource.APPLE
                host in setOf("jamendo.com", "www.jamendo.com") && path.matches(Regex("/playlist/\\d+/?")) -> MusicServiceSource.JAMENDO
                host == "5sing.kugou.com" && path.matches(Regex("/\\d+/dj/[a-fA-F0-9]{24}\\.html")) -> MusicServiceSource.FIVESING
                else -> continue
            }
            return MusicServicePlaylistLink(source, uri.toASCIIString())
        }
        return null
    }
}
