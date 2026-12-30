package cn.partialy.pm.model.ranking

import cn.partialy.pm.model.SongInfo

enum class RankingSource { KG, WY, QQ }

enum class RankingSectionDisplayMode { WIDE_LIST, GRID_3, NEW_SONGS, WY_DERIVATIVE }

data class RankingPreviewTrack(
    val rank: Int,
    val title: String,
    val artist: String,
)

data class RankingSummaryItem(
    val source: RankingSource,
    val id: String,
    val secondaryId: Long? = null,
    val name: String,
    val updateText: String = "",
    val playCountText: String = "",
    val coverUrl: String = "",
    val cardCoverUrl: String = "",
    val coverColor: String? = null,
    val totalCount: Int = 0,
    val intro: String = "",
    val supportsVol: Boolean = false,
    val updateCycleSec: Int = 0,
    val previewTracks: List<RankingPreviewTrack> = emptyList(),
)

data class RankingSection(
    val key: String,
    val title: String,
    val displayMode: RankingSectionDisplayMode,
    val items: List<RankingSummaryItem> = emptyList(),
)

data class RankingVolOption(
    val year: Int,
    val volId: Long,
    val label: String,
    val publishTime: String,
)

data class RankingTrackItem(
    val rank: Int,
    val song: SongInfo,
)

data class RankingDetailPage(
    val total: Int,
    val hasMore: Boolean,
    val tracks: List<RankingTrackItem>,
    val titleDetail: String? = null,
    val updateText: String? = null,
    val playCountText: String? = null,
    val coverUrl: String? = null,
    val issueText: String? = null,
    val intro: String? = null,
)

data class RankingArtistItem(
    val rank: Int,
    val id: String,
    val name: String,
    val picUrl: String = "",
    val scoreText: String = "",
)

data class RankingNewAlbumItem(
    val id: String,
    val name: String,
    val artist: String,
    val coverUrl: String = "",
    val areaId: Int = 0,
    val publishTime: Long = 0L,
    val albumType: String = "",
)

data class RankingWyNewAlbumsData(
    val weekAlbums: List<RankingNewAlbumItem> = emptyList(),
    val monthAlbums: List<RankingNewAlbumItem> = emptyList(),
) {
    val totalCount: Int get() = weekAlbums.size + monthAlbums.size
    fun preview(limit: Int = 12): List<RankingNewAlbumItem> =
        weekAlbums.ifEmpty { monthAlbums }.take(limit)
}

data class RankingHubData(
    val source: RankingSource,
    val sections: List<RankingSection>,
    val wyArtists: List<RankingArtistItem> = emptyList(),
    val wyNewAlbums: List<RankingNewAlbumItem> = emptyList(),
    val wyArtistUpdateText: String = "",
)
