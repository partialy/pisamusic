package cn.partialy.pm.network.kw

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.cache.Cache
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.forMusicService
import javax.inject.Inject
import javax.inject.Singleton
import cn.partialy.pm.fault.PlaybackDiagnosticRequest

@Singleton
class KwRepository @Inject constructor(
    private val searchApi: KwSearchApiService,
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

    /** W 和 WN 的歌曲统一通过 music-service 取链。 */
    suspend fun getTrackUrl(
        id: String,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
        capability: MusicCapability = MusicCapability.PLAY,
    ): KwUrlResponse {
        val source = MusicServiceSource.KUWO
        val snapshot = musicServiceRepository.currentRuntime()
        // 下载队列已在入队时受理，续传时沿用已受理权限。
        val runtime = snapshot.forMusicService(source, capability, configManager.isLocalMode(),
            acceptedDownload = capability == MusicCapability.DOWNLOAD) ?: return KwUrlResponse()
        val url = musicServiceRepository.getUrl(source, id, quality, runtime, diagnostic, usePlaybackProxy = capability == MusicCapability.PLAY)
        return KwUrlResponse(quality = quality, url = url)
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
