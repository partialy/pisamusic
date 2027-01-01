package cn.partialy.pm.ui.songdetail

import cn.partialy.pm.localmedia.LocalMediaSourceResolver
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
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
 * 复用现有封面 URL 规则按目标清晰度构造降级候选链：
 * 优先请求选定档位（如 1600 / 1024 / 512 / 256），某档不存在或下载失败时依次回退至下一档。
 */
internal fun buildCoverSizeCandidates(
    source: SongType,
    originalUrl: String,
    targetSize: Int,
): List<String> {
    val trimmed = originalUrl.trim()
    if (trimmed.isBlank()) return emptyList()
    val original = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    val uri = runCatching { URI(original.replace("{size}", targetSize.toString())) }.getOrNull()
        ?: return emptyList()
    if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) return emptyList()

    val host = uri.host.lowercase()
    val kgHost = host == "kgimg.com" || host.endsWith(".kgimg.com") ||
        host == "kugou.com" || host.endsWith(".kugou.com")
    val wyHost = host == "music.126.net" || host.endsWith(".music.126.net")
    val qqHost = host == "gtimg.cn" || host.endsWith(".gtimg.cn") ||
        host == "y.qq.com" || host.endsWith(".y.qq.com")

    val tiers = CoverResolution.ALL_DESC.filter { it <= targetSize }.ifEmpty { listOf(256) }

    val rawCandidates = when {
        source == SongType.KG || source == SongType.KGL || kgHost -> {
            val secure = if (uri.scheme == "http") original.replaceFirst("http:", "https:") else original
            val kgTiers = (tiers + listOf(480, 240)).filter { it <= maxOf(targetSize, 480) }.distinct()
            kgTiers.map { size -> rewriteKgCoverSize(secure, size) }
        }
        source == SongType.WY || wyHost -> {
            val secure = if (uri.scheme == "http") original.replaceFirst("http:", "https:") else original
            tiers.map { size -> rewriteWyCoverSize(secure, size) }
        }
        source == SongType.QQ || qqHost -> {
            // QQ 常见 CDN 尺寸含 800 / 500 / 300，保留目标档位后按降序补充常规档位兜底
            val qqTiers = (tiers + listOf(800, 500, 300))
                .filter { it <= targetSize || (targetSize == 256 && it == 300) }
                .distinct()
                .sortedDescending()
            qqTiers.map { size -> rewriteQqCoverSize(original, size) }
        }
        else -> listOf(original)
    }

    return (rawCandidates + original.takeUnless { "{size}" in it }.orEmpty())
        .filter { url ->
            runCatching {
                val parsed = URI(url)
                parsed.scheme in listOf("http", "https") && !parsed.host.isNullOrBlank() &&
                    parsed.rawUserInfo == null && "{size}" !in url
            }.getOrDefault(false)
        }
        .distinct()
}

private val kgStdMusicRegex = Regex("^(https?://[^/?#]+/stdmusic/)\\d+(/)", RegexOption.IGNORE_CASE)
private val qqCoverSizeRegex = Regex("(/music/photo_new/T002R)\\d+x\\d+(M000[A-Za-z0-9]+\\.(?:jpg|png|webp))", RegexOption.IGNORE_CASE)

private fun rewriteKgCoverSize(original: String, size: Int): String {
    val replaced = original.replace("{size}", size.toString())
    return kgStdMusicRegex.replace(replaced) { "${it.groupValues[1]}$size${it.groupValues[2]}" }
}

private fun rewriteWyCoverSize(original: String, size: Int): String {
    val uri = runCatching { URI(original) }.getOrNull() ?: return original
    val query = uri.rawQuery.orEmpty()
    val param = Regex("(^|&)param=\\d+y\\d+(?=&|$)")
    val thumbnail = Regex("(^|&)thumbnail=\\d+y\\d+(?=&|$)")
    val next = when {
        param.containsMatchIn(query) -> query.replace(param) { "${it.groupValues[1]}param=${size}y$size" }
        thumbnail.containsMatchIn(query) -> query.replace(thumbnail) { "${it.groupValues[1]}thumbnail=${size}y$size" }
        "param=" in query || "thumbnail=" in query -> return original
        query.isEmpty() -> "param=${size}y$size"
        else -> "$query&param=${size}y$size"
    }
    return original.substringBefore('?').substringBefore('#') + "?" + next +
        (uri.rawFragment?.let { "#$it" } ?: "")
}

private fun rewriteQqCoverSize(original: String, size: Int): String =
    qqCoverSizeRegex.replace(original) { "${it.groupValues[1]}${size}x$size${it.groupValues[2]}" }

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
