package cn.partialy.pm.model

/**
 * 搜索单曲列表统一行模型。
 */
data class SearchTrackRow(
    val stableId: String,
    val title: String,
    val artist: String,
    val coverUrl: String,
    val durationSec: Int?,
    val source: SongType,
    /** 音源原生播放标识。 */
    val playRef: String,
    val album: String? = null,
    val showKuwoMusicServiceLabel: Boolean = false,
    val musicServiceExtra: Map<String, String>? = null,
    val kgMixSongId: String? = null,
    val durationMs: Long? = null,
    val structuredArtists: List<String>? = null,
    val artistRefs: List<ArtistRef>? = null,
) {
    fun toSongInfo(): SongInfo = SongInfo(
        id = playRef,
        type = source,
        name = title,
        artist = artist,
        coverUrl = coverUrl.ifBlank { "" },
        album = album,
        lyric = null,
        duration = durationSec,
        durationMs = durationMs?.takeIf { it > 0L } ?: durationSec?.takeIf { it > 0 }?.toLong()?.times(1000L),
        musicServiceExtra = musicServiceExtra,
        kgMixSongId = kgMixSongId,
        artists = artistRefs,
    )
}
