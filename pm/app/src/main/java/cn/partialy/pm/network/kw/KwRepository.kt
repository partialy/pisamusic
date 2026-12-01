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
    private val systemApi: cn.partialy.pm.network.api.SystemApiService,
    private val musicServiceRepository: MusicServiceRepository,
    private val configManager: ConfigManager,
) {
    private val cache = Cache(timeout = 2 * 60 * 1000)

    suspend fun search(keywords: String, page: Int = 1, limit: Int = 20): Result<KwSearchPage> {
        return try {
            require(page in 1..5000 && limit in 1..100)
            val cacheKey = "kw_server_search_" + keywords + "_" + page + "_" + limit
            cache.get<KwSearchPage>(cacheKey)?.let { return Result.success(it) }
            val response = systemApi.searchKuwoLegacy(keywords, (page - 1) * limit, limit)
            check(response.code == 0 && response.success == true) { "酷我搜索失败" }
            val data = requireNotNull(response.data) { "酷我搜索响应无效" }
            cache.set(cacheKey, data)
            Result.success(data)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    /** W 和 WN 的歌曲统一通过 music-service 取链。 */
    suspend fun getTrackUrl(
        id: String,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest? = null,
    ): KwUrlResponse {
        val source = MusicServiceSource.KUWO
        val snapshot = musicServiceRepository.currentRuntime()
        val runtime = snapshot.forMusicService(source, MusicCapability.PLAY, configManager.isLocalMode()) ?: return KwUrlResponse()
        val url = musicServiceRepository.getUrl(source, id, quality, runtime, diagnostic)
        return KwUrlResponse(quality = quality, url = url)
    }

}
