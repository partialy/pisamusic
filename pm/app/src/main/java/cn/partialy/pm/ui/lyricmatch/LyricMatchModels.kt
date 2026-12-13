package cn.partialy.pm.ui.lyricmatch

import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.ui.widget.PmStateKind

internal data class LyricMatchTimedLine(
    val timeText: String,
    val text: String,
)

internal data class LyricMatchCardItem(
    val source: SearchSource,
    val row: SearchTrackRow,
    val raw: RawLyric,
    val preview: LyricContent,
    val previewLines: List<String>,
    val allLines: List<LyricMatchTimedLine>,
)

internal sealed interface LyricMatchDeckState {
    data object Loading : LyricMatchDeckState
    data object Empty : LyricMatchDeckState
    data class Failed(val kind: PmStateKind) : LyricMatchDeckState
    data class Ready(val cards: List<LyricMatchCardItem>) : LyricMatchDeckState
}

internal fun SearchSource.lyricMatchDisplayName(context: Context): String = when (this) {
    SearchSource.KG -> "KG"
    SearchSource.KGL -> "酷狗概念版"
    SearchSource.WY -> "WY"
    SearchSource.KW, SearchSource.KUWO_MUSIC_SERVICE -> "酷我"
    SearchSource.QQ -> context.getString(R.string.search_source_qq_name)
    SearchSource.SODA -> context.getString(R.string.search_source_soda_name)
    SearchSource.MIGU -> context.getString(R.string.search_source_migu_name)
    SearchSource.QIANQIAN -> context.getString(R.string.search_source_qianqian_name)
    SearchSource.FIVESING -> context.getString(R.string.search_source_fivesing_name)
    SearchSource.BILIBILI -> context.getString(R.string.search_source_bilibili_name)
    SearchSource.APPLE -> context.getString(R.string.search_source_apple_name)
    SearchSource.JAMENDO -> context.getString(R.string.search_source_jamendo_name)
    SearchSource.JOOX -> context.getString(R.string.search_source_joox_name)
}
