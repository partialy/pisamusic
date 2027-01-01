package cn.partialy.pm.ui.songdetail

import cn.partialy.pm.localmedia.LocalMediaSourceResolver
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.playlistdetail.toSizedCoverCandidates
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/** 更换封面可选清晰度档位（默认 1024，某档缺失时自动逐级回退）。 */
internal enum class CoverResolution(val px: Int, val label: String) {
    PX_256(256, "256"),
    PX_512(512, "512"),
    PX_1024(1024, "1024"),
    PX_1600(1600, "1600"),
    ;

    companion object {
        val DEFAULT = PX_1024
        val ALL_DESC = listOf(1600, 1024, 512, 256)
    }
}

internal data class LocalCoverPickerCandidate(
    val song: SongInfo,
    val title: String,
    val artist: String,
    val previewUrl: String,
    val isOriginalSource: Boolean = false,
)

internal data class LocalCoverInitialInfo(
    val preferredSource: SongType?,
    val exactSong: SongInfo?,
)

/**
 * 复用 [toSizedCoverCandidates] 按目标清晰度构造降级候选链：
 * 优先请求选定档位（如 1600 / 1024 / 512 / 256），某档不存在或下载失败时依次回退至下一档。
 */
internal fun buildCoverSizeCandidates(
    source: SongType,
    originalUrl: String,
    targetSize: Int,
): List<String> {
    val tiers = CoverResolution.ALL_DESC.filter { it <= targetSize }.ifEmpty { listOf(256) }
    val defaultSizes = when (source) {
        SongType.KG, SongType.KGL -> (tiers + listOf(480, 240))
            .filter { it <= maxOf(targetSize, 480) }
            .distinct()
            .sortedDescending()
        else -> tiers
    }
    val qqSizes = (tiers + listOf(800, 500, 300))
        .filter { it <= targetSize || (targetSize == 256 && it == 300) }
        .distinct()
        .sortedDescending()
    return toSizedCoverCandidates(source, originalUrl, defaultSizes = defaultSizes, qqSizes = qqSizes)
        .filter { url ->
            runCatching {
                val parsed = URI(url)
                parsed.scheme in listOf("http", "https") && !parsed.host.isNullOrBlank() &&
                    parsed.rawUserInfo == null && "{size}" !in url
            }.getOrDefault(false)
        }
}

/**
 * 更换封面候选查询服务：
 * 1. 先查 PM info（LocalSourceTag），若命中则精确查询原曲封面置顶；
 * 2. 同时支持按 KG / WY / QQ 三个音源搜索「歌名 歌手」返回封面候选列表。
 */
@Singleton
internal class LocalSongCoverSearchService @Inject constructor(
    private val sourceResolver: LocalMediaSourceResolver,
    private val searchRepository: SongSearchRepository,
) {
    fun availableSources(): List<SongType> = listOf(SongType.KG, SongType.WY, SongType.QQ)
        .filter { MusicSourceRuntime.can(it, MusicCapability.SEARCH) }

    suspend fun resolveInitial(track: LocalLibraryTrack): LocalCoverInitialInfo = withContext(Dispatchers.IO) {
        val tag = runCatching { sourceResolver.tag(track) }.getOrNull()
        val preferred = tag?.source?.takeIf { it in setOf(SongType.KG, SongType.WY, SongType.QQ) }
        val exactSong = if (tag != null) {
            try {
                sourceResolver.exact(track.song, tag)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else null
        LocalCoverInitialInfo(preferredSource = preferred, exactSong = exactSong)
    }

    suspend fun searchCandidates(
        source: SongType,
        query: String,
        exactOriginal: SongInfo?,
    ): List<LocalCoverPickerCandidate> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        val result = mutableListOf<LocalCoverPickerCandidate>()
        val seenKeys = hashSetOf<String>()

        if (exactOriginal != null && exactOriginal.type == source && exactOriginal.coverUrl.isNotBlank()) {
            val preview = previewUrlFor(source, exactOriginal.coverUrl)
            if (preview.isNotBlank()) {
                seenKeys.add(dedupKey(exactOriginal))
                result.add(
                    LocalCoverPickerCandidate(
                        song = exactOriginal,
                        title = exactOriginal.name,
                        artist = exactOriginal.artist,
                        previewUrl = preview,
                        isOriginalSource = true,
                    ),
                )
            }
        }

        val searchSource = when (source) {
            SongType.KG -> SearchSource.KG
            SongType.WY -> SearchSource.WY
            SongType.QQ -> SearchSource.QQ
            else -> return@withContext result
        }
        if (trimmedQuery.isNotBlank() && MusicSourceRuntime.can(source, MusicCapability.SEARCH)) {
            val rows = try {
                searchRepository.page(searchSource, trimmedQuery, 1, 24, preview = true, directOnly = true).rows
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            for (row in rows) {
                val song = row.toSongInfo()
                if (song.coverUrl.isBlank()) continue
                val key = dedupKey(song)
                if (!seenKeys.add(key)) continue
                val preview = previewUrlFor(source, song.coverUrl)
                if (preview.isBlank()) continue
                result.add(
                    LocalCoverPickerCandidate(
                        song = song,
                        title = song.name,
                        artist = song.artist,
                        previewUrl = preview,
                        isOriginalSource = false,
                    ),
                )
            }
        }
        result
    }

    private fun previewUrlFor(source: SongType, coverUrl: String): String =
        buildCoverSizeCandidates(source, coverUrl, 256).firstOrNull()
            ?: SongCoverUrl.getSongCover(source, coverUrl, SongCoverUrl.SIZE_MEDIUM)

    private fun dedupKey(song: SongInfo): String =
        "${song.type.name}:${song.coverUrl.trim().lowercase()}"
}
