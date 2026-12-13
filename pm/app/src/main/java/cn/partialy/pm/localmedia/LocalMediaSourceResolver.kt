package cn.partialy.pm.localmedia

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cache.CacheHttpStatusException
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.NativeSourceException
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.utils.LocalLibraryTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max

@Singleton
class LocalMediaSourceResolver @Inject constructor(
    private val tags: LocalSourceTagResolver,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
    private val search: SongSearchRepository,
) {
    private val matcher = LocalMediaMatcher()

    suspend fun tag(track: LocalLibraryTrack): LocalSourceTag = tags.resolve(track)

    /** 精确来源信息可用于歌词直取；元数据查询失败不会改写本地身份。 */
    fun taggedSong(local: SongInfo, tag: LocalSourceTag): SongInfo? {
        if (tag.state != LocalSourceTagState.PRESENT) return null
        val source = tag.source ?: return null
        val id = tag.songId ?: return null
        if (source !in setOf(SongType.KG, SongType.WY, SongType.QQ)) return null
        return SongInfo(id, source, local.name, local.artist, "", album = local.album,
            duration = local.duration, durationMs = local.durationMs)
    }

    suspend fun exact(local: SongInfo, tag: LocalSourceTag): SongInfo? {
        val known = taggedSong(local, tag) ?: return null
        if (!MusicSourceRuntime.can(known.type, MusicCapability.SEARCH)) return null
        val song = try {
            if (known.type == SongType.QQ) {
                qqNative.querySongDetail(known.id)?.let(QqTrackMapper::toSearchTrackRow)?.toSongInfo() ?: return null
            } else {
                native.exact(known) ?: return null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            // 网络断开、超时或限流由上层任务统一退避，不用另一音源重复冲击网络。
            if (isLocalMediaRetryable(error)) throw error
            return null
        }
        val a = local.durationMs?.takeIf { it > 0 }
        val b = song.durationMs?.takeIf { it > 0 }
        if (a != null && b != null && abs(a - b) > max(8000L, a / 20)) return null
        return song
    }

    /** 元数据匹配入口；资源级获取失败时可单独调用 searchKg 补齐缺失项。 */
    suspend fun resolve(track: LocalLibraryTrack): LocalMediaMatchResult {
        val tag = tag(track)
        check(tag.state != LocalSourceTagState.UNREADABLE && tag.state != LocalSourceTagState.UNKNOWN) {
            "无法读取歌曲来源，请检查文件权限"
        }
        exact(track.song, tag)?.let {
            return LocalMediaMatchResult.Matched(
                LocalMediaCandidate(it, 100.0, true, null), LocalMediaMatchMethod.TAG)
        }
        return searchKg(track)
    }

    suspend fun searchKg(track: LocalLibraryTrack): LocalMediaMatchResult {
        val sources = listOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ)
            .filter { MusicSourceRuntime.can(it.songType, MusicCapability.SEARCH) }
        if (sources.isEmpty()) throw LocalMediaSourceUnavailable()
        val local = track.song
        val title = local.name.trim().ifBlank { track.displayName.substringBeforeLast('.').trim() }
        if (title.isBlank()) return LocalMediaMatchResult.NotFound
        val normalizedLocal = if (local.name.isBlank()) local.copy(name = title) else local
        val queries = listOf(listOf(title, local.artist.trim()).filter(String::isNotBlank).joinToString(" "), title)
            .distinct().take(2)
        for (source in sources) for (query in queries) {
            currentCoroutineContext().ensureActive()
            val rows = search.page(source, query, 1, 20, preview = true, directOnly = true).rows
            val result = matcher.decide(matcher.rank(normalizedLocal, rows))
            if (result != LocalMediaMatchResult.NotFound) return result
        }
        return LocalMediaMatchResult.NotFound
    }
}

internal class LocalMediaSourceUnavailable : IllegalStateException("酷狗、网易云、QQ 搜索均已停用")

/** 统一识别需要由任务层处理的临时网络异常，不能当作没有候选。 */
internal fun isLocalMediaRetryable(error: Throwable): Boolean {
    return generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(8).any {
        (it is NativeSourceException && (it.status == 429 || it.status in 500..599)) || (it is IOException && it !is NativeSourceException) || (it is HttpException && (it.code() == 429 || it.code() in 500..599)) ||
            (it is CacheHttpStatusException && (it.status == 429 || it.status in 500..599))
    }
}
