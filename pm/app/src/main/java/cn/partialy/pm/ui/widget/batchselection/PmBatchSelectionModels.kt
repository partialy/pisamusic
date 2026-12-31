package cn.partialy.pm.ui.widget.batchselection

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import cn.partialy.pm.R
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.local.LocalAudioGrade
import java.io.File

enum class PmBatchDirectActionStyle {
    PRIMARY,
    DANGER,
}

sealed interface PmBatchThirdActionMode {
    /** 多操作页：底部第 3 键显示「操作」与已选角标，点击向上弹出 PmAnchoredMenu。 */
    data object OperationsMenu : PmBatchThirdActionMode

    /** 单操作页：底部第 3 键直出具体动作与已选数量，如「删除(N)」「导入(N)」「加入歌单(N)」「上传(N)」。 */
    data class DirectAction(
        @param:DrawableRes val iconRes: Int,
        val baseLabel: CharSequence,
        @param:StringRes val countLabelFormatRes: Int? = null,
        val style: PmBatchDirectActionStyle = PmBatchDirectActionStyle.PRIMARY,
    ) : PmBatchThirdActionMode
}

data class PmBatchSelectionConfig(
    val title: CharSequence,
    val searchHint: CharSequence,
    val showHeaderRefresh: Boolean = false,
    val showSourceFilter: Boolean = false,
    val thirdActionMode: PmBatchThirdActionMode = PmBatchThirdActionMode.OperationsMenu,
)

data class PmBatchStatusStripState(
    val text: CharSequence,
    val actionText: CharSequence? = null,
    val loading: Boolean = false,
    val isError: Boolean = false,
    val clickable: Boolean = false,
    @param:DrawableRes val iconRes: Int? = null,
)

data class PmBatchSongItem(
    val stableKey: String,
    val title: String,
    val artist: String,
    val subtitleExtra: String? = null,
    val sourceType: SongType? = null,
    val linkedLocalSource: SongType? = null,
    val sourcePlayable: Boolean = true,
    val localGrade: LocalAudioGrade? = null,
    val hasLyrics: Boolean = false,
    val coverModel: Any? = null,
    val localCoverReference: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val trailingBadgeText: String? = null,
    val personalCloud: Boolean = false,
)

data class PmBatchPlaylistItem(
    val stableKey: String,
    val title: String,
    val metaText: String,
    val sourceType: SongType? = null,
    @param:DrawableRes val coverLocalRes: Int? = null,
    val coverFile: File? = null,
    val coverUrl: String? = null,
    @param:DrawableRes val fallbackCoverRes: Int = R.drawable.default_playlist_cover,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val trailingBadgeText: String? = null,
    val trailingCountText: String? = null,
)
