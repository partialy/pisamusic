package cn.partialy.pm.download

import cn.partialy.pm.model.*
import cn.partialy.pm.network.api.MusicLinkDownloadRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.cloudmusic.CloudMusicRepository
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.kw.pickUrl
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import com.google.gson.JsonElement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

enum class DownloadFailureKind(val description: String) {
    ACCESS("当前账号无权使用所选音质"), AUTH("音乐源鉴权失败"), PAID("音乐源要求购买或授权"),
    UNAVAILABLE("所选及可用较低音质均无资源"), NETWORK("取链网络请求失败"),
    INVALID_URL("音乐源返回无效下载地址"), INVALID_SONG("歌曲标识无效"), STORAGE("文件下载或处理失败"),
}

class DownloadResolutionException(val kind: DownloadFailureKind) : Exception(kind.description)

data class ResolvedDownloadUrl(val url: String, val choice: DownloadQualityChoice, val extension: String)

/** 下载直接访问源仓库，不经过播放缓存 URI；错误只保留安全类别。 */
@Singleton
class DownloadUrlResolver @Inject constructor(
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
    private val kwRepository: KwRepository,
    private val cloudRepository: CloudMusicRepository,
    private val musicServiceRepository: MusicServiceRepository,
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

    suspend fun resolve(song: SongInfo, requested: DownloadQualityChoice, access: MusicQualityAccessState): ResolvedDownloadUrl {
        if (!requested.canDownload(song.type)) throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        val candidates = downloadQualityCandidates(song.type, requested, access).ifEmpty { listOf(requested) }
        var failure = DownloadFailureKind.UNAVAILABLE
        for (choice in candidates) {
            currentCoroutineContext().ensureActive()
            try {
                return resolveChoice(song, choice)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val kind = when (error) {
                    is DownloadResolutionException -> error.kind
                    is HttpException -> if (error.code() == 401 || error.code() == 403) DownloadFailureKind.AUTH else DownloadFailureKind.NETWORK
                    is IOException -> DownloadFailureKind.NETWORK
                    is IllegalArgumentException -> DownloadFailureKind.INVALID_SONG
                    else -> DownloadFailureKind.UNAVAILABLE
                }
                // 优先保留明确的鉴权/付费/网络原因，而不是被下一档空资源覆盖。
                if (failure == DownloadFailureKind.UNAVAILABLE || kind != DownloadFailureKind.UNAVAILABLE) failure = kind
            }
        }
        throw DownloadResolutionException(failure)
    }

    suspend fun resolveExact(song: SongInfo, choice: DownloadQualityChoice): ResolvedDownloadUrl {
        if (!choice.canDownload(song.type)) throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        val result = resolveChoice(song, choice)
        if (result.choice.toPlaybackQualityKey() != choice.toPlaybackQualityKey()) throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        return result
    }

    private suspend fun resolveChoice(song: SongInfo, choice: DownloadQualityChoice): ResolvedDownloadUrl {
        val raw: String?
        val extension: String
        var actual = choice
        when (choice) {
            is DownloadQualityChoice.MusicService -> {
                val source = requireNotNull(MusicServiceSource.forSongType(song.type))
                val runtime = musicServiceRepository.runtimeFor(source, MusicCapability.DOWNLOAD, acceptedDownload = true)
                    ?: throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
                raw = musicServiceRepository.getUrl(source, song.id, choice.quality, runtime, songExtra = song.musicServiceExtra, usePlaybackProxy = false)
                val stream = raw.toHttpUrlOrNull() ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
                extension = musicServiceExtension(stream, choice)
            }
            is DownloadQualityChoice.Kugou -> {
                val response = kgRepository.getSongUrl(song.id, choice.quality).getOrThrow()
                if (response.failProcess?.contains("buy") == true) throw DownloadResolutionException(DownloadFailureKind.PAID)
                raw = response.pickKgStreamUrl()
                extension = response.extName ?: if (choice.quality == "128" || choice.quality == "320") "mp3" else "flac"
            }
            is DownloadQualityChoice.NeteaseBr, is DownloadQualityChoice.NeteaseLevel -> {
                val response = when (choice) {
                    is DownloadQualityChoice.NeteaseBr -> wyRepository.getSongUrl(song.id, choice.br).getOrThrow()
                    is DownloadQualityChoice.NeteaseLevel -> wyRepository.getSongUrlV1(song.id, choice.level).getOrThrow()
                    else -> error("unreachable")
                }
                val item = response.data.firstOrNull { !it.url.isNullOrBlank() }
                if (item == null && (response.code == 401 || response.code == 403)) throw DownloadResolutionException(DownloadFailureKind.AUTH)
                if (item == null && response.data.any { it.code == -110 || it.code == 403 }) throw DownloadResolutionException(DownloadFailureKind.PAID)
                raw = item?.url
                if (item != null) actual = reportedWyDownloadChoice(choice, item.br, item.level)
                extension = item?.type?.takeIf { it.isNotBlank() }
                    ?: if (downloadQualityRank(actual) >= 3) "flac" else "mp3"
            }
            is DownloadQualityChoice.Kuwo -> {
                val response = kwRepository.getTrackUrl(song.id, choice.quality, capability = MusicCapability.DOWNLOAD)
                raw = response.pickUrl()
                actual = reportedKwDownloadChoice(choice, response.quality)
                extension = if ((actual as DownloadQualityChoice.Kuwo).quality == "lossless") "flac" else "mp3"
            }
            DownloadQualityChoice.CloudDefault -> {
                val resource = cloudRepository.getPlayResource(song.id)
                raw = resource.url
                extension = resource.format.orEmpty().ifBlank { "mp3" }
            }
        }
        currentCoroutineContext().ensureActive()
        if (raw.isNullOrBlank() || raw == "error") throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        if (raw == "buy") throw DownloadResolutionException(DownloadFailureKind.PAID)
        val url = raw.toHttpUrlOrNull() ?: throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
        return ResolvedDownloadUrl(raw, actual, safeAudioExtension(extension) ?: "mp3")
    }

    private fun musicServiceExtension(url: okhttp3.HttpUrl, choice: DownloadQualityChoice.MusicService): String {
        // B 站的 m4s 为可独立播放的 MPEG-4 音轨。
        if (choice.type == SongType.BILIBILI) return "m4a"
        val pathFormat = url.pathSegments.lastOrNull().orEmpty().substringAfterLast('.', "")
        for (hint in listOf(url.queryParameter("format"), pathFormat)) {
            val format = hint?.lowercase()
            if (format == "mp4") return "m4a"
            safeAudioExtension(format)?.let { return it }
        }
        return when (choice.quality) {
            "master", "hires", "lossless" -> "flac"
            "spatial" -> "m4a"
            "low" -> if (choice.type == SongType.QIANQIAN) "aac" else "mp3"
            else -> if (choice.type == SongType.SODA) "m4a" else "mp3"
        }
    }

    private fun safeAudioExtension(raw: String?): String? =
        raw?.lowercase()?.removePrefix(".")?.takeIf { it in setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "aiff") }
}
