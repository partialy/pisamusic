package cn.partialy.pm.network.ranking

import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.model.ranking.RankingDetailPage
import cn.partialy.pm.model.ranking.RankingHubData
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.model.ranking.RankingVolOption
import cn.partialy.pm.model.ranking.RankingWyNewAlbumsData
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.wy.WyApiService
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 多源排行榜仓库（KG / WY / QQ 三源分离调用）。
 * 统一接入 [RequestCacheManager] 三档持久化缓存（fast / medium / slow），不再维护局部内存缓存。
 */
@Singleton
class RankingRepository @Inject constructor(
    private val kgApi: KgApiService,
    private val wyApi: WyApiService,
    private val qqApi: QqApiService,
    private val musicServiceRepository: MusicServiceRepository,
    private val requestCacheManager: RequestCacheManager,
) {

    suspend fun loadHub(source: RankingSource, forceRefresh: Boolean = false): RankingHubData =
        requestCacheManager.load(
            operation = PublicCacheOperation.RANKING_MEDIUM,
            namespace = "ranking|${source.name.lowercase()}",
            params = listOf("hub"),
            valid = { it.sections.isNotEmpty() },
            forceRefresh = forceRefresh,
        ) {
            when (source) {
                RankingSource.KG -> RankingMapper.mapKgHub(kgApi.getRankList(withSong = 1))
                RankingSource.WY -> loadWyHub()
                RankingSource.QQ -> {
                    val runtime = requireQqRuntime()
                    RankingMapper.mapQqHub(qqApi.getTopCategory(runtime))
                }
            }
        }

    private suspend fun loadWyHub(): RankingHubData = supervisorScope {
        // 首屏仅等待轻量的榜单目录接口（/top/album 上游忽略 limit 约 3.5MB，改由 loadWyNewAlbumsCatalog 异步加载）
        val detailDeferred = async { wyApi.getToplistDetail() }
        val v2Deferred = async { optional { wyApi.getToplistDetailV2() } }

        val detailRaw = detailDeferred.await()
        RankingMapper.mapWyHub(
            detailRaw = detailRaw,
            v2Raw = v2Deferred.await(),
            artistRaw = null,
            albumRaw = null,
        )
    }

    suspend fun loadWyNewAlbumsCatalog(forceRefresh: Boolean = false): RankingWyNewAlbumsData =
        requestCacheManager.load(
            operation = PublicCacheOperation.RANKING_SLOW,
            namespace = "ranking|wy",
            params = listOf("wy_new_albums_v2"),
            valid = { it.weekAlbums.isNotEmpty() || it.monthAlbums.isNotEmpty() },
            forceRefresh = forceRefresh,
        ) {
            // 只缓存映射后的轻量化 DTO，绝不缓存上游原始大体积 JsonObject
            val raw = wyApi.getTopAlbums(area = "ALL", limit = 12, offset = 0)
            RankingMapper.mapWyNewAlbumsCatalog(raw)
        }

    suspend fun loadWyNewAlbums(forceRefresh: Boolean = false): List<RankingNewAlbumItem> =
        loadWyNewAlbumsCatalog(forceRefresh = forceRefresh).preview(12)

    suspend fun loadDetailPage(
        source: RankingSource,
        id: String,
        secondaryId: Long? = null,
        page: Int = 1,
        pageSize: Int = 30,
        updateText: String? = null,
        updateCycleSec: Int = 0,
        isHistoricalVol: Boolean = false,
        forceRefresh: Boolean = false,
    ): RankingDetailPage {
        val op = resolveDetailCacheOperation(
            source = source,
            updateText = updateText,
            updateCycleSec = updateCycleSec,
            isHistoricalVol = isHistoricalVol,
        )
        return requestCacheManager.load(
            operation = op,
            namespace = "ranking|${source.name.lowercase()}",
            params = listOf("detail", id, secondaryId, page, pageSize),
            valid = { it.tracks.isNotEmpty() },
            forceRefresh = forceRefresh,
        ) {
            when (source) {
                RankingSource.KG -> {
                    val raw = kgApi.getRankAudio(
                        rankId = id,
                        rankCid = secondaryId,
                        page = page,
                        pageSize = pageSize,
                    )
                    RankingMapper.mapKgDetailPage(raw, page = page, pageSize = pageSize)
                }
                RankingSource.WY -> {
                    val raw = wyApi.getTopListTracks(id = id)
                    RankingMapper.mapWyDetailPage(raw)
                }
                RankingSource.QQ -> {
                    val runtime = requireQqRuntime()
                    val raw = qqApi.getTopDetail(runtime = runtime, topId = id, num = pageSize, page = page)
                    RankingMapper.mapQqDetailPage(raw, page = page, pageSize = pageSize)
                }
            }
        }
    }

    suspend fun loadKgVols(
        rankId: String,
        rankCid: Long?,
        forceRefresh: Boolean = false,
    ): List<RankingVolOption> = requestCacheManager.load(
        operation = PublicCacheOperation.RANKING_SLOW,
        namespace = "ranking|kg",
        params = listOf("kg_vols", rankId, rankCid),
        valid = { it.isNotEmpty() },
        forceRefresh = forceRefresh,
    ) {
        val raw = kgApi.getRankVol(rankId = rankId, rankCid = rankCid)
        RankingMapper.mapKgVols(raw)
    }

    suspend fun loadKgNewSongs(
        tab: String,
        page: Int = 1,
        pageSize: Int = 30,
        forceRefresh: Boolean = false,
    ): List<RankingTrackItem> {
        val normalizedTab = when (tab) {
            "zh" -> "chinese"
            "en" -> "eu"
            "ko" -> "korea"
            "ja" -> "japan"
            else -> tab
        }
        return requestCacheManager.load(
            operation = PublicCacheOperation.RANKING_FAST,
            namespace = "ranking|kg",
            params = listOf("kg_new_songs", normalizedTab, page, pageSize),
            valid = { it.isNotEmpty() },
            forceRefresh = forceRefresh,
        ) {
            val raw = kgApi.getTopSongsByTab(tab = normalizedTab, page = page, pageSize = pageSize)
            RankingMapper.mapKgNewSongs(raw)
        }
    }

    suspend fun loadWyNewSongs(
        type: Int = 0,
        forceRefresh: Boolean = false,
    ): List<RankingTrackItem> = requestCacheManager.load(
        operation = PublicCacheOperation.RANKING_FAST,
        namespace = "ranking|wy",
        params = listOf("wy_new_songs", type),
        valid = { it.isNotEmpty() },
        forceRefresh = forceRefresh,
    ) {
        val raw = wyApi.getTopSongsByType(type = type)
        RankingMapper.mapWyNewSongs(raw)
    }

    suspend fun loadWyArtists(
        type: Int = 1,
        forceRefresh: Boolean = false,
    ): List<RankingArtistItem> =
        requestCacheManager.load(
            operation = PublicCacheOperation.RANKING_SLOW,
            namespace = "ranking|wy",
            params = listOf("wy_artists", type),
            valid = { it.isNotEmpty() },
            forceRefresh = forceRefresh,
        ) {
            val raw = wyApi.getToplistArtist(type = type)
            RankingMapper.mapWyArtists(raw)
        }

    /** 兼容旧调用点；持久化缓存由 RequestCacheManager 统一管理。 */
    @Suppress("UNUSED_PARAMETER")
    fun clearCache(source: RankingSource? = null) = Unit

    private fun requireQqRuntime() =
        musicServiceRepository.runtimeFor(MusicServiceSource.QQ, MusicCapability.SEARCH)
            ?: error("QQ 音源当前不可用")

    private suspend fun optional(block: suspend () -> JsonObject): JsonObject? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        private val wyUpdateCountRegex = Regex("更新\\d+首")
        private val timeClockRegex = Regex("\\b\\d{1,2}:\\d{2}\\b")
        private val dateOnlyRegex = Regex("^\\d{4}-\\d{1,2}-\\d{1,2}$")

        fun resolveDetailCacheOperation(
            source: RankingSource,
            updateText: String?,
            updateCycleSec: Int = 0,
            isHistoricalVol: Boolean = false,
        ): PublicCacheOperation {
            if (isHistoricalVol) return PublicCacheOperation.RANKING_SLOW
            if (updateCycleSec in 1..1799) return PublicCacheOperation.RANKING_FAST
            if (updateCycleSec >= 1800) return PublicCacheOperation.RANKING_MEDIUM
            val text = updateText.orEmpty().trim()
            return when {
                text.contains("刚刚更新") ||
                    text.contains("实时") ||
                    text.contains("分钟") ||
                    wyUpdateCountRegex.containsMatchIn(text) -> PublicCacheOperation.RANKING_FAST

                text.contains("半小时") ||
                    text.contains("小时") ||
                    timeClockRegex.containsMatchIn(text) -> PublicCacheOperation.RANKING_MEDIUM

                text.contains("每天") ||
                    text.contains("每日") ||
                    text.contains("工作日") ||
                    text.contains("每周") ||
                    text.contains("周") ||
                    text.contains("每月") ||
                    text.contains("每年") ||
                    text.contains("年底") ||
                    dateOnlyRegex.matches(text) -> PublicCacheOperation.RANKING_SLOW

                source == RankingSource.WY && text.isBlank() -> PublicCacheOperation.RANKING_FAST
                else -> PublicCacheOperation.RANKING_MEDIUM
            }
        }
    }
}
