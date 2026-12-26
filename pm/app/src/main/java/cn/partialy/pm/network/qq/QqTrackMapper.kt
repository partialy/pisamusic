package cn.partialy.pm.network.qq

import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.musicservice.MusicServicePlaylist
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.utils.SongCoverUrl

object QqTrackMapper {
    private val emTagRegex = Regex("</?em>", RegexOption.IGNORE_CASE)
    private const val QQ_PLAYLIST_HOST = "y.qq.com"

    fun toSearchTrackRow(dto: QqSongDto): SearchTrackRow? {
        val mid = dto.mid?.trim().orEmpty()
        if (!isValidQqSongMid(mid)) return null
        val rawTitle = dto.name?.trim().orEmpty().ifBlank { dto.title?.trim().orEmpty() }
        val title = stripHighlight(rawTitle)
        if (title.isBlank()) return null

        val artist = dto.singer.orEmpty()
            .mapNotNull { stripHighlight(it.name.orEmpty()).takeIf(String::isNotBlank) }
            .joinToString(" / ")

        val albumName = dto.album?.name?.trim().orEmpty()
            .ifBlank { dto.album?.title?.trim().orEmpty() }
            .let(::stripHighlight)
            .takeIf(String::isNotBlank)

        val albumMid = dto.album?.mid?.trim()?.takeIf(::isValidQqMediaMid)
        val mediaMid = dto.file?.mediaMid?.trim()?.takeIf(::isValidQqMediaMid)
        val songId = dto.id?.takeIf { it > 0L }?.toString()
        val songType = dto.type?.takeIf { it in 0..1000 }?.toString()

        val extra = LinkedHashMap<String, String>(5).apply {
            put("songmid", mid)
            if (songId != null) put("song_id", songId)
            if (mediaMid != null) put("media_mid", mediaMid)
            if (songType != null) put("song_type", songType)
            if (albumMid != null) put("album_mid", albumMid)
        }.qqPlaybackFields()

        val coverUrl = resolveQqTrackCoverUrl(dto.album, dto.singer, 300)
        val durationSec = dto.interval?.takeIf { it > 0 }

        return SearchTrackRow(
            stableId = "${MusicServiceSource.QQ.platform}_$mid",
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            durationSec = durationSec,
            source = SongType.QQ,
            playRef = mid,
            album = albumName,
            musicServiceExtra = extra,
            artistRefs = dto.singer.orEmpty().mapNotNull { ArtistRef.create(SongType.QQ, it.mid, stripHighlight(it.name.orEmpty())) }.distinctBy { it.key }.takeIf { it.isNotEmpty() },
        )
    }

    fun toMusicServicePlaylist(dto: QqPlaylistDto): MusicServicePlaylist? {
        val id = dto.id?.takeIf { it > 0L }?.toString()
            ?: dto.dissid?.trim()?.takeIf(::isValidQqSongId)
            ?: dto.dissId?.takeIf { it > 0L }?.toString()
            ?: dto.tid?.takeIf { it > 0L }?.toString()
            ?: return null
        val name = stripHighlight(dto.title?.trim().orEmpty().ifBlank { dto.name?.trim().orEmpty() })
        if (name.isBlank()) return null
        val rawCover = dto.picurl?.trim().orEmpty().ifBlank { dto.cover?.trim().orEmpty() }
        val normalizedCover = when {
            rawCover.startsWith("//") -> "https:$rawCover"
            rawCover.startsWith("http://") -> "https://${rawCover.removePrefix("http://")}"
            else -> rawCover
        }.let(SongCoverUrl::getRawRemoteCover)
        val creator = dto.creatorNick?.trim().orEmpty()
            .ifBlank { dto.nickname?.trim().orEmpty() }
            .ifBlank { dto.creator?.nick?.trim().orEmpty() }
            .ifBlank { dto.creator?.name?.trim().orEmpty() }
            .let(::stripHighlight)
            .takeIf(String::isNotBlank)
        val description = stripHighlight(dto.desc?.trim().orEmpty().ifBlank { dto.introduction?.trim().orEmpty() })
            .takeIf(String::isNotBlank)
        return MusicServicePlaylist(
            id = id,
            source = MusicServiceSource.QQ.wireSource,
            name = name,
            cover = normalizedCover,
            creator = creator,
            description = description,
            link = "https://$QQ_PLAYLIST_HOST/n/ryqq/playlist/$id",
            trackCount = dto.songnum ?: dto.songCount,
            playCount = dto.listennum ?: dto.playCount,
            extra = null,
        )
    }

    fun toMusicServicePlaylist(info: QqPlaylistInfoDto, fallbackId: String): MusicServicePlaylist? {
        val id = info.id?.takeIf { it > 0L }?.toString()
            ?: info.dissid?.takeIf { it > 0L }?.toString()
            ?: fallbackId.trim().takeIf(::isValidQqSongId)
            ?: return null
        val name = stripHighlight(info.title?.trim().orEmpty().ifBlank { info.name?.trim().orEmpty() })
        if (name.isBlank()) return null
        val rawCover = info.logo?.trim().orEmpty().ifBlank { info.picurl?.trim().orEmpty() }
        val normalizedCover = when {
            rawCover.startsWith("//") -> "https:$rawCover"
            rawCover.startsWith("http://") -> "https://${rawCover.removePrefix("http://")}"
            else -> rawCover
        }.let(SongCoverUrl::getRawRemoteCover)
        val creator = info.creator?.nick?.trim().orEmpty()
            .ifBlank { info.creator?.name?.trim().orEmpty() }
            .let(::stripHighlight)
            .takeIf(String::isNotBlank)
        return MusicServicePlaylist(
            id = id,
            source = MusicServiceSource.QQ.wireSource,
            name = name,
            cover = normalizedCover,
            creator = creator,
            description = stripHighlight(info.desc?.trim().orEmpty()).takeIf(String::isNotBlank),
            link = "https://$QQ_PLAYLIST_HOST/n/ryqq/playlist/$id",
            trackCount = info.songnum,
            playCount = info.visitnum,
            extra = null,
        )
    }

    private fun stripHighlight(raw: String): String =
        emTagRegex.replace(raw, "").trim()
}
