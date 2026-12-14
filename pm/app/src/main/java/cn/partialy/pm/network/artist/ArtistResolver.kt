package cn.partialy.pm.network.artist

import cn.partialy.pm.model.*
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.metadata.ExactSongMetadataRepository
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArtistResolver @Inject constructor(
    private val repository: ArtistRepository,
    private val metadata: ExactSongMetadataRepository,
    private val kg: KgRepository,
) {
    fun canOpen(song: SongInfo): Boolean = !song.isPersonalCloud && repository.available(song.type.artistLookupSource)

    suspend fun fromSong(song: SongInfo): List<ArtistRef> {
        if (!canOpen(song)) return emptyList()
        val source = song.type.artistLookupSource
        val mixSongId = song.kgMixSongId ?: if (song.type == SongType.KGL) song.musicServiceExtra?.kglPlaybackFields()?.get("album_audio_id") else null
        fun validated(refs: List<ArtistRef>?) = refs.orEmpty()
            .filter { it.key.source == source && ArtistKey.isValidId(it.key.source, it.key.artistId) && it.name.isNotBlank() }
            .distinctBy { it.key }
        validated(song.artists).takeIf { it.isNotEmpty() }?.let { return it }
        if (source == SongType.KG && !mixSongId.isNullOrBlank()) {
            val refs = optional {
                val data = kg.getKrmAudio(mixSongId).getOrThrow()
                if (data.status != 1 || data.errorCode != 0) emptyList()
                else data.data.orEmpty().filter { it.base?.albumAudioId == mixSongId }
                    .flatMap { it.authors.orEmpty() }
                    .mapNotNull { ArtistRef.create(source, it.base?.authorId, it.base?.authorName) }
            }
            validated(refs).takeIf { it.isNotEmpty() }?.let { return it }
        }
        val resolved = optional { metadata.resolve(source, song.id, song.name) }
        validated(resolved?.artists).takeIf { it.isNotEmpty() }?.let { return it }

        val fullName = song.artist.trim()
        if (fullName.isBlank()) return emptyList()
        val whole = exact(source, fullName)
        if (whole.isNotEmpty()) return whole.map { it.ref }
        // 仅在完整名称没有结果时按明确分隔符分流，组合名优先整体匹配。
        val names = fullName.split(Regex("[/、,，]")).map(String::trim).filter(String::isNotBlank).distinct()
        if (names.size <= 1) return emptyList()
        return names.flatMap { exact(source, it).map(ArtistSummary::ref) }.distinctBy { it.key }
    }

    suspend fun exact(target: SongType, name: String): List<ArtistSummary> {
        if (!repository.available(target) || name.isBlank()) return emptyList()
        val normalized = normalizeArtistName(name)
        val page = repository.search(target, name.trim(), pageSize = 50)
        return page.items.filter { normalizeArtistName(it.ref.name) == normalized }
            .distinctBy { it.ref.key }
            .sortedWith(compareByDescending<ArtistSummary> { it.heat ?: it.stats.fanCount ?: -1L })
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
