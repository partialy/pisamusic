package cn.partialy.pm.download

import cn.partialy.pm.model.*
import cn.partialy.pm.network.api.MusicLinkDownloadRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import com.google.gson.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

enum class DownloadFailureKind(val description: String) {
    ACCESS("当前账号无权使用所选音质"), AUTH("音乐源鉴权失败"), PAID("音乐源要求购买或授权"),
    UNAVAILABLE("所选及可用较低音质均无资源"), NETWORK("取链网络请求失败"),
    INVALID_URL("音乐源返回无效下载地址"), INVALID_SONG("歌曲标识无效"), STORAGE("文件下载或处理失败"),
}

class DownloadResolutionException(val kind: DownloadFailureKind) : Exception(kind.description)

data class ResolvedDownloadUrl(val url: String, val choice: DownloadQualityChoice, val extension: String)

/** 下载统一经 Server 取链，不经过播放缓存 URI；错误只保留安全类别。 */
@Singleton
class DownloadUrlResolver @Inject constructor(
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
) {
    suspend fun resolvePrepared(song: SongInfo, batchId: String, taskId: String): ResolvedDownloadUrl {
        val response = deviceRequest.execute { authorization, token ->
            val result = systemApi.getPreparedDownloadLink(song.type.toCanonicalSource(), authorization, token, MusicLinkDownloadRequest(batchId, taskId))
            if (!result.isSuccessful) {
                if (result.code() == 409) {
                    val raw = result.errorBody()?.string().orEmpty()
                    val message = runCatching { org.json.JSONObject(raw).optString("msg") }.getOrNull().orEmpty()
                    throw ConfigManager.ApiException(409, message.ifBlank { "下载配额不足或任务授权已变化" })
                }
                throw HttpException(result)
            }
            result
        }
        val body = response.body() ?: throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        val actual = playbackQualityChoiceFromKey(response.headers()["x-pm-download-quality"])
            ?: throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        val data = body.get("data")
        val nested = data?.takeIf { it.isJsonObject }?.asJsonObject
        val wy = data?.takeIf { song.type == SongType.WY && it.isJsonArray }?.asJsonArray
            ?.asSequence()?.filter { it.isJsonObject }?.map { it.asJsonObject }
            ?.firstOrNull { !it.get("url").firstUrl().isNullOrBlank() }
        val raw = when (song.type) {
            SongType.KG -> nested?.get("url").firstUrl() ?: nested?.get("backupUrl").firstUrl()
                ?: body.get("url").firstUrl() ?: body.get("backupUrl").firstUrl()
            SongType.WY -> wy?.get("url").firstUrl()
            SongType.CLOUD -> body.get("url").firstUrl()
            else -> data.firstUrl()
        }
        val url = raw?.toHttpUrlOrNull() ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        }
        val reported = wy?.get("type").firstUrl() ?: body.get("extName").firstUrl() ?: body.get("format").firstUrl()
        val extension = safeAudioExtension(reported)
            ?: if (actual is DownloadQualityChoice.MusicService) musicServiceExtension(url, actual)
            else safeAudioExtension(url.pathSegments.lastOrNull()?.substringAfterLast('.', ""))
                ?: if (downloadQualityRank(actual) >= 2) "flac" else "mp3"
        return ResolvedDownloadUrl(url.toString(), actual, extension)
    }

    private fun JsonElement?.firstUrl(): String? = when {
        this == null -> null
        isJsonPrimitive && asJsonPrimitive.isString -> asString.trim().takeIf { it.isNotEmpty() }
        isJsonArray -> asJsonArray.firstNotNullOfOrNull { it.takeIf { value -> value.isJsonPrimitive }?.firstUrl() }
        else -> null
    }

    private fun musicServiceExtension(url: okhttp3.HttpUrl, choice: DownloadQualityChoice.MusicService): String {
        // B 站的 m4s 为可独立播放的 MPEG-4 音轨。
        if (choice.type == SongType.BILIBILI) return "m4a"
        if (choice.type == SongType.QQ) {
            return when (choice.quality) {
                "master", "atmos", "atmos_51", "lossless" -> "flac"
                "atmos_71", "ultra", "ogg_320", "ogg_192", "ogg_96" -> "ogg"
                "dolby", "dts_x", "aac_192", "aac_96", "aac_48" -> "m4a"
                "nac" -> "nac"
                "high", "standard" -> "mp3"
                else -> "mp3"
            }
        }
        val pathFormat = url.pathSegments.lastOrNull().orEmpty().substringAfterLast('.', "")
        for (hint in listOf(url.queryParameter("format"), pathFormat)) {
            val format = hint?.lowercase()
            if (format == "mp4") return "m4a"
            safeAudioExtension(format)?.let { return it }
        }
        if (choice.type == SongType.JAMENDO && choice.quality == "standard") return "ogg"
        if (choice.type == SongType.JOOX && choice.quality == "standard") return "m4a"
        return when (choice.quality) {
            "master", "hires", "lossless" -> "flac"
            "spatial" -> "m4a"
            "low" -> if (choice.type == SongType.QIANQIAN) "aac" else "mp3"
            else -> if (choice.type == SongType.SODA) "m4a" else "mp3"
        }
    }

    private fun safeAudioExtension(raw: String?): String? =
        raw?.lowercase()?.removePrefix(".")?.takeIf { it in setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "aiff", "nac") }
}
