package cn.partialy.pm.download

import android.graphics.BitmapFactory
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.playlistdetail.requestablePlaylistCoverCandidates
import java.io.ByteArrayOutputStream
import java.net.URI
import okhttp3.OkHttpClient
import okhttp3.Request

/** 下载与缺图修复共用高清候选；失败不影响音频，拒绝 HTML 错误页和过大响应。 */
object DownloadCoverFetcher {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    @JvmStatic
    fun candidates(song: SongInfo): List<String> =
        requestablePlaylistCoverCandidates(song.type, song.coverUrl)

    @JvmStatic
    fun fetch(client: OkHttpClient, candidates: List<String>): ByteArray? {
        for (url in candidates) {
            val bytes = runCatching {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                coverRefererFor(url)?.let { reqBuilder.header("Referer", it) }
                client.newCall(reqBuilder.build()).execute().use response@{ response ->
                    if (!response.isSuccessful) return@response null
                    val body = response.body ?: return@response null
                    if (body.contentLength() > MAX_BYTES) return@response null
                    body.byteStream().use stream@{ stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > MAX_BYTES) return@stream null
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                }
            }.getOrNull() ?: continue
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0 &&
                bounds.outWidth.toLong() * bounds.outHeight <= 20_000_000L) return bytes
        }
        return null
    }

    internal fun coverRefererFor(url: String): String? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return null
        return when {
            host == "bilibili.com" || host.endsWith(".bilibili.com") || host.endsWith(".hdslb.com") ->
                "https://www.bilibili.com/"
            host == "joox.com" || host.endsWith(".joox.com") ->
                "https://www.joox.com/"
            host == "qq.com" || host.endsWith(".qq.com") || host.endsWith(".gtimg.cn") ->
                "https://y.qq.com/"
            host == "music.126.net" || host.endsWith(".music.126.net") || host.endsWith(".163.com") ->
                "https://music.163.com/"
            host == "kugou.com" || host.endsWith(".kugou.com") || host.endsWith(".kgimg.com") ->
                "https://www.kugou.com/"
            host == "kuwo.cn" || host.endsWith(".kuwo.cn") ->
                "https://www.kuwo.cn/"
            host == "migu.cn" || host.endsWith(".migu.cn") ->
                "https://music.migu.cn/"
            else -> null
        }
    }
}
