package cn.partialy.pm.ui.lyricmatch

import cn.partialy.pm.ui.widget.SongSourceTagBinder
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

internal fun SearchSource.lyricMatchDisplayName(): String =
    SongSourceTagBinder.fullLabel(songType, showsMusicServiceKuwoLabel)
