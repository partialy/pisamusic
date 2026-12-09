package cn.partialy.pm.network.search

import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.kw.KwSearchItem
import cn.partialy.pm.network.wy.WySongDto

fun SearchSongInfo.toSearchTrackRow(): SearchTrackRow {
    val hash = fileHash.ifBlank { playHash() }
    val structured = singers
        ?.mapNotNull { it.name.trim().takeIf(String::isNotEmpty) }
        ?.takeIf { it.isNotEmpty() }
    return SearchTrackRow(
        stableId = "kg_$hash",
        title = displayTitle(),
        artist = singerName,
        coverUrl = image.orEmpty(),
        durationSec = duration.takeIf { it > 0 },
        source = SongType.KG,
        playRef = hash,
        kgMixSongId = mixSongId,
        album = albumName?.takeIf { it.isNotBlank() },
        durationMs = duration.takeIf { it > 0 }?.toLong()?.times(1000L),
        structuredArtists = structured,
        artistRefs = singers?.mapNotNull { ArtistRef.create(SongType.KG, it.id, it.name) }?.distinctBy { it.key }?.takeIf { it.isNotEmpty() },
    )
}

fun WySongDto.toSearchTrackRow(): SearchTrackRow? {
    if (id == 0L) return null
    val structured = ar.mapNotNull { it.name.trim().takeIf(String::isNotEmpty) }
    val artists = structured.joinToString("、")
    val validDurationMs = dt?.takeIf { it > 0L } ?: duration?.takeIf { it > 0L }
    val durationSec = validDurationMs?.let { ((it + 500L) / 1000L).toInt().coerceAtLeast(1) }
    return SearchTrackRow(
        stableId = "wy_$id",
        title = name,
        artist = artists,
        coverUrl = al?.picUrl.orEmpty(),
        durationSec = durationSec,
        source = SongType.WY,
        playRef = id.toString(),
        album = al?.name?.takeIf { it.isNotBlank() },
        durationMs = validDurationMs,
        structuredArtists = structured.takeIf { it.isNotEmpty() },
        artistRefs = ar.mapNotNull { ArtistRef.create(SongType.WY, it.id.toString(), it.name) }.distinctBy { it.key }.takeIf { it.isNotEmpty() },
    )
}

fun KwSearchItem.toSearchTrackRow(): SearchTrackRow? {
    if (id == 0L) return null
    return SearchTrackRow(
        stableId = "kw_$id",
        title = name,
        artist = artist,
        coverUrl = cover.orEmpty(),
        durationSec = duration.takeIf { it > 0 },
        source = SongType.KW,
        playRef = id.toString(),
        album = album,
    )
}
