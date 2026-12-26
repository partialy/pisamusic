package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.lyric.CurrentLyricLine
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterlude

internal data class StatusBarLyricEpoch(
    val songKey: String?,
    val lyricRevision: Long,
    val mediaGeneration: Long,
    val discontinuityGeneration: Long,
    val previewSession: Long = 0L,
    val resumeGeneration: Long = 0L,
)

internal sealed interface StatusBarLyricPlaybackState {
    val positionMs: Long
    val advancing: Boolean
    val speed: Float
    val epoch: StatusBarLyricEpoch
    val reserveSecondaryRow: Boolean

    data class Line(
        val current: CurrentLyricLine,
        override val positionMs: Long,
        override val epoch: StatusBarLyricEpoch,
        val wordMode: Boolean,
        override val advancing: Boolean,
        override val speed: Float,
        val preview: Boolean = false,
        val previewCycle: Long = 0L,
        val nextStartMs: Long? = null,
        val secondaryText: String? = null,
        override val reserveSecondaryRow: Boolean = false,
    ) : StatusBarLyricPlaybackState

    data class Interlude(
        val interlude: KaraokeInterlude,
        override val positionMs: Long,
        override val epoch: StatusBarLyricEpoch,
        override val advancing: Boolean,
        override val speed: Float,
        override val reserveSecondaryRow: Boolean = false,
    ) : StatusBarLyricPlaybackState
}
