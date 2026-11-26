package cn.partialy.pm.network.kw

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.cache.Cache
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.canFallbackFromMusicService
import javax.inject.Inject
import javax.inject.Singleton
import cn.partialy.pm.fault.PlaybackDiagnosticRequest

@Singleton
class KwRepository @Inject constructor(
    private val searchApi: KwSearchApiService,
    private val urlProxyApi: KwUrlProxyApiService,
    private val musicServiceRepository: MusicServiceRepository,
) {
    private val cache = Cache(timeout = 2 * 60 * 1000)

    suspend fun search(keywords: String, page: Int = 1): Result<List<KwSearchItem>> {
        return try {
            val cacheKey = "kw_search_${keywords}_$page"
            cache.get<List<KwSearchItem>>(cacheKey)?.let { return Result.success(it) }
            val body = searchApi.search(keywords, page)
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
    ): Result<KwUrlResponse> {
        return try {
            val cacheKey = "kw_url_${id}_$quality"
            cache.get<KwUrlResponse>(cacheKey)?.let { return Result.success(it) }
            val body = urlProxyApi.getPlayUrl(id, quality, diagnostic?.traceId, diagnostic?.methodName)
            cache.set(cacheKey, body)
            Result.success(body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** W 和 WN 共用酷我歌曲 ID，启用 WN 时优先走 music-service 取链。 */
    suspend fun getTrackUrl(
        id: String,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
    ): KwUrlResponse {
        val source = MusicServiceSource.KUWO
        val runtime = musicServiceRepository.runtimeFor(source)
        if (runtime != null) {
            try {
                val url = musicServiceRepository.getUrl(source, id, quality, runtime, diagnostic)
                return KwUrlResponse(quality = quality, url = url)
            } catch (error: Exception) {
                if (!error.canFallbackFromMusicService()) throw error
            }
        }
        val legacyId = id.toLongOrNull() ?: return KwUrlResponse()
        return getPlayUrl(legacyId, quality, diagnostic).getOrThrow()
    }

    suspend fun getDownloadUrl(
        songInfo: SongInfo,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
    ): Map<String, String> {
        return try {
            val res = getTrackUrl(songInfo.id, quality, diagnostic)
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
