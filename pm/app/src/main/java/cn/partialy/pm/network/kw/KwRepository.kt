package cn.partialy.pm.network.kw

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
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
    private val requestCache: RequestCacheManager,
) {

    suspend fun search(keywords: String, page: Int = 1, limit: Int = 20, forceRefresh: Boolean = false): Result<KwSearchPage> {
        return try {
            require(page in 1..5000 && limit in 1..100)
            val data = requestCache.load<KwSearchPage>(
                PublicCacheOperation.SONG_SEARCH,
                configManager.isLocalMode().toString() + "|kw|legacy|" + configManager.resolveSystemUrl("/api/music/v2/kw/song/search").orEmpty(),
                listOf(keywords, page, limit), { it.list.isNotEmpty() }, forceRefresh = forceRefresh
            ) {
                val response = systemApi.searchKuwoLegacy(keywords, (page - 1) * limit, limit)
                check(response.code == 0 && response.success == true)
                requireNotNull(response.data)
            }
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
