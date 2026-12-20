package cn.partialy.pm.ui.playlistdetail

import cn.partialy.pm.activity.toSongInfoOrNull
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.cookie.model.toSongInfoOrNull
import cn.partialy.pm.network.repository.KgRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.security.MessageDigest
import javax.inject.Inject

data class OnlinePlaylistLoadState(
    val songs: List<SongInfo>,
    val complete: Boolean = false,
    val failed: Boolean = false,
    val readCount: Int = 0,
    val skippedCount: Int = 0,
)

/** 按原始行游标重新读取；初始快照只补充加载中展示及已知 playable=false。 */
class OnlinePlaylistBatchTrackLoader @Inject constructor(
    private val kgRepository: KgRepository,
    private val wyRepository: WyCookieRepository,
    private val musicServiceRepository: cn.partialy.pm.network.musicservice.MusicServiceRepository,
    private val thirdPartyFavoritesRepository: cn.partialy.pm.thirdpartyfav.ThirdPartyFavoritesRepository,
) {
    @Suppress("UNUSED_PARAMETER")
    suspend fun load(
        source: SongType,
        playlistId: String,
        totalHint: Int,
        initial: List<SongInfo>,
        publicOnly: Boolean = false,
        publish: suspend (OnlinePlaylistLoadState) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val tpFavoriteSource = cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSource.fromBatchPlaylistId(playlistId)
        if (tpFavoriteSource != null) {
            val rows = thirdPartyFavoritesRepository.readCachedSongs(tpFavoriteSource)
            publish(OnlinePlaylistLoadState(rows, complete = true, readCount = rows.size))
            return@withContext
        }
        val musicSource = cn.partialy.pm.network.musicservice.MusicServiceSource.forSongType(source)
        if (musicSource != null) {
            try {
                val rows = withTimeout(60000) { musicServiceRepository.playlistTracks(musicSource, playlistId) }.map { it.toSongInfo() }
                publish(OnlinePlaylistLoadState(rows, complete = true, readCount = rows.size))
            } catch (_: TimeoutCancellationException) { publish(OnlinePlaylistLoadState(initial, failed = true)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { publish(OnlinePlaylistLoadState(initial, failed = true)) }
            return@withContext
        }
        val accumulator = OnlinePlaylistTrackAccumulator(initial)
        val fingerprints = hashSetOf<String>()
        var offset = 0
        var page = 1
        var total = -1
        val kgUseOffset = source == SongType.KG && kgRepository.supportsPlaylistOffsetPaging(publicOnly)
        val kgPageSize = if (kgUseOffset) resolveDynamicBatchSize(totalHint) else PAGE_SIZE
        val wySessionKey = if (source == SongType.WY) wyRepository.playlistSessionKey() else null
        fun snapshot(complete: Boolean = false, failed: Boolean = false) = OnlinePlaylistLoadState(
            if (complete) accumulator.songs() else accumulator.partialWithSeed(),
            complete, failed, offset, accumulator.skippedCount,
        )
        try {
            while (true) {
                ensureActive()
                check(page <= 10000) { "Playlist pagination limit" }
                val rows: List<SongInfo?>
                val rawSize: Int
                val requestedPageSize: Int
                val fingerprint: String
                when (source) {
                    SongType.KG -> {
                        requestedPageSize = kgPageSize
                        val response = withTimeout(60000) {
                            kgRepository.getPlaylistTrackAll(
                                id = playlistId,
                                page = page,
                                pagesize = kgPageSize,
                                publicOnly = publicOnly,
                                offsetOverride = if (kgUseOffset) offset.toLong() else null,
                            ).getOrThrow().data
                        } ?: error("Missing playlist data")
                        total = response.count
                        val raw = response.tracks ?: error("Missing playlist rows")
                        rawSize = raw.size
                        fingerprint = fingerprint(raw.map { it.pageKey() })
                        rows = raw.map { it.toSongInfoOrNull() }
                    }
                    SongType.WY -> {
                        requestedPageSize = PAGE_SIZE
                        val response = withTimeout(60000) {
                            wyRepository.getPlaylistTrackAll(playlistId, PAGE_SIZE, offset, expectedSessionKey = wySessionKey).getOrThrow()
                        }
                        check(response.code == null || response.code == 200) { "Missing successful playlist response" }
                        val raw = response.songs ?: error("Missing playlist songs")
                        rawSize = raw.size
                        fingerprint = fingerprint(raw.map { it.id })
                        rows = raw.map { row ->
                            if ((row.id ?: 0) <= 0) null else {
                                // 名称为空仍是有效 ID，不能因为展示校验丢失歌曲。
                                row.toSongInfoOrNull(allowBlankName = true)
                            }
                        }
                    }
                    else -> error("Unsupported playlist source")
                }
                val repeated = rawSize > 0 && !fingerprints.add(fingerprint)
                val nextOffset = offset + rawSize
                val outcome = onlinePlaylistPageOutcome(total, nextOffset, rawSize, requestedPageSize,
                    totalIsAuthoritative = false, repeatedPage = repeated)
                check(outcome != OnlinePlaylistPageOutcome.FAILED) { "Invalid or repeated playlist page" }
                accumulator.append(rows)
                offset = nextOffset
                if (outcome == OnlinePlaylistPageOutcome.COMPLETE) {
                    publish(snapshot(complete = true))
                    return@withContext
                }
                publish(snapshot())
                page++
            }
        } catch (_: TimeoutCancellationException) {
            publish(snapshot(failed = true))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            publish(snapshot(failed = true))
        }
    }

    private fun fingerprint(rows: List<*>): String = MessageDigest.getInstance("SHA-256")
        .digest(rows.toString().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private companion object { const val PAGE_SIZE = 30 }
}
