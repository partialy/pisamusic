package cn.partialy.pm.utils.playlistUtil

import cn.partialy.pm.network.musicservice.MusicServiceSource
import java.net.URI

data class MusicServicePlaylistLink(val source: MusicServiceSource, val link: String)

object MusicServicePlaylistLinkParser {
    private val urls = Regex("https?://[^\\s<>\"“”《》]+", RegexOption.IGNORE_CASE)
    private val qqPlaylistPath = Regex("/n/ryqq/playlist/(\\d+)/?")

    fun extractQqPlaylistId(linkOrText: String): String? {
        for (match in urls.findAll(linkOrText.replace("&amp;", "&"))) {
            val uri = runCatching { URI(match.value.trimEnd { it in "。，、；;！）》]}」』," }) }.getOrNull() ?: continue
            if (uri.userInfo != null || uri.port != -1 || uri.scheme?.lowercase() !in setOf("http", "https")) continue
            if (uri.host?.lowercase() != "y.qq.com") continue
            val id = qqPlaylistPath.matchEntire(uri.path.orEmpty())?.groupValues?.getOrNull(1)
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    fun parse(text: String): MusicServicePlaylistLink? {
        for (match in urls.findAll(text.replace("&amp;", "&"))) {
            val uri = runCatching { URI(match.value.trimEnd { it in "。，、；;！）》]}」』," }) }.getOrNull() ?: continue
            if (uri.userInfo != null || uri.port != -1 || uri.scheme?.lowercase() !in setOf("http", "https")) continue
            val host = uri.host?.lowercase() ?: continue
            val path = uri.path.orEmpty()
            val source = when {
                host in setOf("kuwo.cn", "www.kuwo.cn") && path.matches(Regex("/playlist_detail/\\d+/?")) -> MusicServiceSource.KUWO
                host == "y.qq.com" && path.matches(qqPlaylistPath) -> MusicServiceSource.QQ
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
