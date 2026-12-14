package cn.partialy.pm.download

import cn.partialy.pm.model.*
import cn.partialy.pm.download.quota.DAILY_DOWNLOAD_LIMIT_EXCEEDED
import cn.partialy.pm.network.api.MusicLinkDownloadRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import com.google.gson.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

enum class DownloadFailureKind(val description: String) {
    ACCESS("当前账号无权使用所选音质"), AUTH("音乐源鉴权失败"), PAID("音乐源要求购买或授权"),
    UNAVAILABLE("所选及可用较低音质均无资源"), NETWORK("取链网络请求失败"),
    INVALID_URL("音乐源返回无效下载地址"), INVALID_SONG("歌曲标识无效"), STORAGE("文件下载或处理失败"),
}

class DownloadResolutionException(val kind: DownloadFailureKind) : Exception(kind.description)

data class ResolvedDownloadUrl(val url: String, val choice: DownloadQualityChoice, val extension: String, val actualSource: SongType? = null, val actualSongId: String? = null, val resourceIdentity: String? = null, val switched: Boolean = false, val downgraded: Boolean = false, val localAllowed: (() -> Boolean)? = null)

/** 下载统一经 Server 取链，不经过播放缓存 URI；错误只保留安全类别。 */
@Singleton
class DownloadUrlResolver @Inject constructor(
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
) {
    suspend fun resolvePrepared(song: SongInfo, batchId: String, taskId: String, protocol: Int = 2, requestedQualityKey: String? = null): ResolvedDownloadUrl {
        val response = deviceRequest.execute { authorization, token ->
            val result = if (protocol == 3) systemApi.getPreparedDownloadLinkV3(authorization, token, MusicLinkDownloadRequest(batchId, taskId))
            else systemApi.getPreparedDownloadLink(song.type.toCanonicalSource(), authorization, token, MusicLinkDownloadRequest(batchId, taskId))
            if (!result.isSuccessful) {
                if (result.code() == 409) {
                    val raw = result.errorBody()?.string().orEmpty()
                    val payload = runCatching { org.json.JSONObject(raw) }.getOrNull()
                    val message = payload?.optString("msg").orEmpty()
                    val quota = payload?.optJSONObject("data")
                    val reason = quota?.optString("reason").orEmpty()
                    val quotaRejected=quota?.has("subjectType")==true&&quota.has("daily")&&quota.has("extraRemaining")
                    throw ConfigManager.ApiException(409, message.ifBlank { "下载配额不足或任务授权已变化" },
                        errorKey = if (reason == DAILY_DOWNLOAD_LIMIT_EXCEEDED) reason else if(quotaRejected)"DOWNLOAD_QUOTA_EXCEEDED" else "")
                }
                if (result.code() == 502) {
                    val message=runCatching { org.json.JSONObject(result.errorBody()?.string().orEmpty()).optString("msg") }.getOrDefault("")
                    if(message in setOf("所选及可用的较低音质暂无完整音频","候选音源暂不可下载")) throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
                }
                throw HttpException(result)
            }
            result
        }
        val body = response.body() ?: throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        if (protocol == 3) {
            val data = body.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
            fun field(key: String) = data.get(key).firstUrl()
            val actualSource = SongType.entries.firstOrNull { it.toCanonicalSource() == field("actualSource") }
                ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
            val actualId = field("actualSongId") ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
            val identity = field("resourceIdentity")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
                ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
            val switched = data.get("switched")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
            val downgraded = data.get("downgraded")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
            if (body.get("success")?.asBoolean != true || field("originSource") != song.type.toCanonicalSource() ||
                field("originSongId") != song.id || field("requestedQualityKey") != requestedQualityKey ||
                switched != (actualSource != song.type) || downgraded == null ||
                (actualSource != song.type && (song.type != SongType.KG || actualSource !in setOf(SongType.KGL, SongType.WY, SongType.KW, SongType.QQ)))) {
                throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
            }
            val actual = playbackQualityChoiceFromKey(field("actualQualityKey"))
                ?.takeIf { it.canDownload(actualSource) } ?: throw DownloadResolutionException(DownloadFailureKind.ACCESS)
            val url = field("url")?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
            return ResolvedDownloadUrl(url.toString(), actual, resolveAudioExtension(field("extension"), url, actual),
                actualSource, actualId, identity, switched == true, downgraded)
        }
        val actual = playbackQualityChoiceFromKey(response.headers()["x-pm-download-quality"])
            ?: throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        if (song.type == SongType.KGL && !actual.canDownload(song.type)) {
            throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        }
        val data = body.get("data")
        val nested = data?.takeIf { it.isJsonObject }?.asJsonObject
        val wy = data?.takeIf { song.type == SongType.WY && it.isJsonArray }?.asJsonArray
            ?.asSequence()?.filter { it.isJsonObject }?.map { it.asJsonObject }
            ?.firstOrNull { !it.get("url").firstUrl().isNullOrBlank() }
        val raw = when (song.type) {
            SongType.KG, SongType.KGL -> nested?.get("url").firstUrl() ?: nested?.get("backupUrl").firstUrl()
                ?: body.get("url").firstUrl() ?: body.get("backupUrl").firstUrl()
            SongType.WY -> wy?.get("url").firstUrl()
            SongType.CLOUD -> body.get("url").firstUrl()
            else -> data.firstUrl()
        }
        val url = raw?.toHttpUrlOrNull() ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        }
        val reported = wy?.get("type").firstUrl() ?: body.get("extName").firstUrl()
            ?: nested?.get("extName").firstUrl() ?: body.get("format").firstUrl()
        val extension = resolveAudioExtension(reported, url, actual)
        return ResolvedDownloadUrl(url.toString(), actual, extension)
    }

    private fun JsonElement?.firstUrl(): String? = when {
        this == null -> null
        isJsonPrimitive && asJsonPrimitive.isString -> asString.trim().takeIf { it.isNotEmpty() }
        isJsonArray -> asJsonArray.firstNotNullOfOrNull { it.takeIf { value -> value.isJsonPrimitive }?.firstUrl() }
        else -> null
    }
}

internal fun normalizeAudioExtension(raw: String?): String? {
    val cleaned = raw?.trim()?.lowercase(Locale.ROOT)?.removePrefix(".")?.takeIf { it.isNotEmpty() } ?: return null
    val mapped = when (cleaned) {
        "mp4", "m4s" -> "m4a"
        "aif" -> "aiff"
        else -> cleaned
    }
    return mapped.takeIf { it in AudioContainerSniffer.SUPPORTED_AUDIO_EXTENSIONS }
}

internal fun resolveAudioExtension(
    reported: String?,
    url: HttpUrl,
    actual: DownloadQualityChoice,
): String {
    normalizeAudioExtension(reported)?.let { return it }
    if (actual is DownloadQualityChoice.MusicService) {
        return musicServiceExtension(url, actual)
    }
    val urlExt = url.pathSegments.lastOrNull()?.takeIf { '.' in it }?.substringAfterLast('.', "")
    normalizeAudioExtension(urlExt)?.let { return it }
    return fallbackAudioExtension(actual)
}

internal fun fallbackAudioExtension(choice: DownloadQualityChoice): String = when (choice) {
    is DownloadQualityChoice.NeteaseLevel -> when (choice.level.lowercase(Locale.ROOT)) {
        "dolby" -> "m4a"
        "standard", "higher", "exhigh" -> "mp3"
        else -> if (downloadQualityRank(choice) >= 3) "flac" else "mp3"
    }
    is DownloadQualityChoice.NeteaseBr -> if (choice.br > 320_000) "flac" else "mp3"
    is DownloadQualityChoice.Kugou -> if (downloadQualityRank(choice) >= 2) "flac" else "mp3"
    is DownloadQualityChoice.KugouLite -> if (downloadQualityRank(choice) >= 2) "flac" else "mp3"
    is DownloadQualityChoice.Kuwo -> if (downloadQualityRank(choice) >= 2) "flac" else "mp3"
    is DownloadQualityChoice.MusicService -> when (choice.quality) {
        "master", "hires", "lossless" -> "flac"
        "spatial", "dolby", "dts_x" -> "m4a"
        else -> "mp3"
    }
    DownloadQualityChoice.CloudDefault -> "mp3"
}

private fun musicServiceExtension(url: HttpUrl, choice: DownloadQualityChoice.MusicService): String {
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
    val pathFormat = url.pathSegments.lastOrNull().orEmpty().takeIf { '.' in it }?.substringAfterLast('.', "")
    for (hint in listOf(url.queryParameter("format"), pathFormat)) {
        normalizeAudioExtension(hint)?.let { return it }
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
