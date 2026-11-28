package cn.partialy.pm.network.kw

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.cache.Cache
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.canFallbackFromMusicService
import cn.partialy.pm.network.musicservice.forMusicService
import javax.inject.Inject
import javax.inject.Singleton
import cn.partialy.pm.fault.PlaybackDiagnosticRequest

@Singleton
class KwRepository @Inject constructor(
    private val searchApi: KwSearchApiService,
    private val urlProxyApi: KwUrlProxyApiService,
    private val musicServiceRepository: MusicServiceRepository,
    private val configManager: ConfigManager,
) {
    private val cache = Cache(timeout = 2 * 60 * 1000)

    suspend fun search(keywords: String, page: Int = 1): Result<List<KwSearchItem>> {
        return try {
            val runtime = configManager.getRuntimeBootstrapState()
            val cacheKey = "kw_search_${runtime.endpoints.kwBaseUrl}_${keywords}_$page"
            cache.get<List<KwSearchItem>>(cacheKey)?.let { return Result.success(it) }
            val body = searchApi.search(keywords, page, runtime)
            val list = body.data.orEmpty()
            cache.set(cacheKey, list)
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPlayUrl(
        id: Long,
        quality: String = "standard",
        diagnostic: PlaybackDiagnosticRequest? = null,
        runtime: ConfigManager.RuntimeBootstrapState = configManager.getRuntimeBootstrapState(),
    ): Result<KwUrlResponse> {
        return try {
            val cacheKey = "kw_url_${runtime.endpoints.kwBaseUrl}_${id}_$quality"
            cache.get<KwUrlResponse>(cacheKey)?.let { return Result.success(it) }
            val body = urlProxyApi.getPlayUrl(id, quality, diagnostic?.traceId, diagnostic?.methodName, runtime)
            cache.set(cacheKey, body)
            Result.success(body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** W 和 WN 的取链路由独立于搜索入口。 */
    suspend fun getTrackUrl(
        id: String,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
        capability: MusicCapability = MusicCapability.PLAY,
    ): KwUrlResponse {
        val source = MusicServiceSource.KUWO
        val snapshot = musicServiceRepository.currentRuntime()
        val route = MusicSourceRuntime.kuwoPlaybackRoute(snapshot)
        // 下载队列已在入队时受理，暂停后的取链继续使用配置的路由。
        val runtime = snapshot.forMusicService(source, capability, configManager.isLocalMode(),
            acceptedDownload = capability == MusicCapability.DOWNLOAD)
        if (runtime != null) {
            try {
                val url = musicServiceRepository.getUrl(source, id, quality, runtime, diagnostic)
                return KwUrlResponse(quality = quality, url = url)
            } catch (error: Exception) {
                if (route != "prefer-music-service" || !error.canFallbackFromMusicService()) throw error
            }
        }
        if (route == "music-service") return KwUrlResponse()
        val legacyId = id.toLongOrNull() ?: return KwUrlResponse()
        return getPlayUrl(legacyId, quality, diagnostic, snapshot).getOrThrow()
    }

    suspend fun getDownloadUrl(
        songInfo: SongInfo,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
    ): Map<String, String> {
        return try {
            val res = getTrackUrl(songInfo.id, quality, diagnostic, MusicCapability.DOWNLOAD)
            val url = res.pickUrl().orEmpty()
            if (!url.startsWith("http")) return mapOf("url" to "error", "songName" to "error")
            val ext = if (quality.equals("lossless", ignoreCase = true)) "flac" else "mp3"
            mapOf(
                "url" to url,
                "songName" to "${songInfo.artist} - ${songInfo.name}.$ext",
            )
        } catch (e: Exception) {
            mapOf("url" to "error", "songName" to "error")
        }
    }
}
