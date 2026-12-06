package cn.partialy.pm.ui.home.adapters

import androidx.recyclerview.widget.DiffUtil
import cn.partialy.pm.model.RecommendSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.widget.SongListItemOptions

class HomeDailySongGridAdapter(
    isLiked: (SongInfo) -> Boolean,
    onItemClick: (RecommendSongInfo, Int) -> Unit,
    onDownloadClick: (RecommendSongInfo, Int) -> Unit,
    onLoveClick: (RecommendSongInfo, Int) -> Unit,
    onMoreClick: (RecommendSongInfo, Int) -> Unit,
    itemOptions: SongListItemOptions = SongListItemOptions(),
) : HorizontalSongGridAdapter<RecommendSongInfo>(
    diffCallback = Diff,
    toSongInfo = { it.convertToSongInfo() },
    displayTitle = { it.songname },
    displayArtist = { it.author_name },
    isLiked = isLiked,
    onItemClick = onItemClick,
    onDownloadClick = onDownloadClick,
    onLoveClick = onLoveClick,
    onMoreClick = onMoreClick,
    itemOptions = itemOptions,
    skeletonCount = 12,
) {
    private object Diff : DiffUtil.ItemCallback<RecommendSongInfo>() {
        override fun areItemsTheSame(a: RecommendSongInfo, b: RecommendSongInfo) =
            a.hash == b.hash && a.sourceType == b.sourceType

        override fun areContentsTheSame(a: RecommendSongInfo, b: RecommendSongInfo) = a == b
    }
}
