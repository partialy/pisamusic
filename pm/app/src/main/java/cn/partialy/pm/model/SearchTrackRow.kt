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
    /** KG 使用 hash，WY/KW 使用数字 ID 字符串，QQ 使用 MID。 */
    val playRef: String,
    val album: String? = null,
    val showKuwoMusicServiceLabel: Boolean = false,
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
        durationMs = durationSec?.toLong()?.times(1000L),
    )
}
