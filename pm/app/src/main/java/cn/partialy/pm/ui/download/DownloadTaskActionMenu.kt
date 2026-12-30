package cn.partialy.pm.ui.download

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadArtifactKind
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.SongInfoHeaderBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredVerticalPlacement
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

object DownloadTaskActionMenu {

    private val REPAIRABLE_ARTIFACT_KINDS = setOf(
        DownloadArtifactKind.MEDIA_STORE,
        DownloadArtifactKind.LEGACY_FILE,
    )

    private fun canRepairArtifact(task: DownloadTask): Boolean =
        !task.usesStaging || task.finalArtifact?.kind in REPAIRABLE_ARTIFACT_KINDS

    /**
     * 终态歌曲行尾锚点菜单（PmAnchoredMenu · AUTO 上下翻转），
     * 完整保留播放 / 修复（仅 MediaStore & Legacy）/ 重下 / 残留清理 / 详情 / 删除（危险红）条件分支。
     */
    fun showAnchored(
        anchor: View,
        task: DownloadTask,
        file: DownloadTaskFileInfo,
        onPlay: () -> Unit,
        onRepair: () -> Unit,
        onDetails: () -> Unit,
        onDelete: () -> Unit,
        onRetry: () -> Unit,
        onCleanup: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null,
        allowOnlineRetry: Boolean = !cn.partialy.pm.network.config.MusicSourceRuntime.isLocalMode(),
    ): PmAnchoredPopupHandle {
        val context = anchor.context
        val items = buildTaskMenuItems(
            context = context,
            task = task,
            file = file,
            onPlay = onPlay,
            onRepair = onRepair,
            onDetails = onDetails,
            onDelete = onDelete,
            onRetry = onRetry,
            onCleanup = onCleanup,
            allowOnlineRetry = allowOnlineRetry,
        )
        return PmAnchoredMenu.show(
            anchor = anchor,
            items = items,
            minWidthDp = 152,
            maxWidthDp = 236,
            topOffsetDp = 40,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            verticalPlacement = PmAnchoredVerticalPlacement.AUTO,
            aboveGapDp = 8,
            onDismiss = onDismiss,
        )
    }

    internal fun buildTaskMenuItems(
        context: Context,
        task: DownloadTask,
        file: DownloadTaskFileInfo,
        onPlay: () -> Unit,
        onRepair: () -> Unit,
        onDetails: () -> Unit,
        onDelete: () -> Unit,
        onRetry: () -> Unit,
        onCleanup: (() -> Unit)? = null,
        allowOnlineRetry: Boolean = !cn.partialy.pm.network.config.MusicSourceRuntime.isLocalMode(),
    ): List<PmAnchoredMenuItem> {
        val items = mutableListOf<PmAnchoredMenuItem>()
        if (task.status == DownloadTaskStatus.COMPLETED && file.readable) {
            items += PmAnchoredMenuItem(
                title = context.getString(R.string.download_details_play),
                iconRes = R.drawable.ic_play_anim_24,
                onClick = onPlay,
            )
            if (canRepairArtifact(task)) {
                items += PmAnchoredMenuItem(
                    title = context.getString(R.string.download_management_repair_action),
                    iconRes = R.drawable.ic_edit_24,
                    onClick = onRepair,
                )
            }
        } else if (task.status == DownloadTaskStatus.COMPLETED && file.exists) {
            // 存在但损坏的音频不满足核心重下条件；保留诊断/修复及安全删除入口。
            if (canRepairArtifact(task)) {
                items += PmAnchoredMenuItem(
                    title = context.getString(R.string.download_management_repair_action),
                    iconRes = R.drawable.ic_edit_24,
                    onClick = onRepair,
                )
            }
        } else if (task.status != DownloadTaskStatus.COMPLETED || file.availability == DownloadArtifactAvailability.MISSING) {
            if (allowOnlineRetry) {
                items += PmAnchoredMenuItem(
                    title = context.getString(R.string.download_details_retry),
                    iconRes = R.drawable.ic_download_24,
                    onClick = onRetry,
                )
            }
            if (task.status == DownloadTaskStatus.FAILED && file.readable && canRepairArtifact(task)) {
                items += PmAnchoredMenuItem(
                    title = context.getString(R.string.download_management_repair_action),
                    iconRes = R.drawable.ic_edit_24,
                    onClick = onRepair,
                )
            }
        }
        onCleanup?.let {
            items += PmAnchoredMenuItem(
                title = context.getString(R.string.download_storage_retry_cleanup),
                iconRes = R.drawable.ic_delete_24,
                onClick = it,
            )
        }
        items += PmAnchoredMenuItem(
            title = context.getString(R.string.download_details_title),
            iconRes = R.drawable.ic_detail_24,
            onClick = onDetails,
        )
        items += PmAnchoredMenuItem(
            title = context.getString(R.string.delete),
            iconRes = R.drawable.ic_delete_24,
            danger = true,
            onClick = onDelete,
        )
        return items
    }

    /**
     * SAVE_FAILED 恢复操作面板：使用统一风格 ActionMenuBottomSheet + 顶部提示条，
     * 替代旧版 MaterialAlertDialogBuilder。
     */
    fun showSaveFailedSheet(
        activity: FragmentActivity,
        task: DownloadTask,
        onRetrySave: () -> Unit,
        onUseCurrentDir: () -> Unit,
        onUseDefaultDir: () -> Unit,
        onChooseFolder: () -> Unit,
        onDetails: () -> Unit,
        onCancelTask: () -> Unit,
    ): BottomSheetDialog {
        val items = listOf(
            ActionMenuItem(R.drawable.ic_restart_24, activity.getString(R.string.download_storage_save_retry), onClick = onRetrySave),
            ActionMenuItem(R.drawable.ic_local_music_folder, activity.getString(R.string.download_storage_use_current), onClick = onUseCurrentDir),
            ActionMenuItem(R.drawable.ic_local_music_folder, activity.getString(R.string.download_storage_use_default), onClick = onUseDefaultDir),
            ActionMenuItem(R.drawable.ic_local_music_folder, activity.getString(R.string.download_storage_choose_tree), onClick = onChooseFolder),
            ActionMenuItem(R.drawable.ic_detail_24, activity.getString(R.string.download_details_title), onClick = onDetails),
            ActionMenuItem(R.drawable.ic_delete_24, activity.getString(R.string.download_queue_cancel_action), R.color.pm_dialog_danger, onClick = onCancelTask),
        )
        return ActionMenuBottomSheet.show(
            activity = activity,
            items = items,
            bindHeader = { root ->
                SongInfoHeaderBinder.bind(
                    root = root,
                    song = SongInfo(
                        id = task.songId,
                        type = task.source,
                        name = task.title,
                        artist = task.artist,
                        coverUrl = task.coverUrl,
                        album = task.album,
                    ),
                )
                val container = root.findViewById<LinearLayout>(R.id.actionMenuItemsContainer)
                val density = activity.resources.displayMetrics.density
                val tipView = TextView(activity).apply {
                    setText(R.string.download_storage_save_options_summary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(ContextCompat.getColor(activity, R.color.download_status_warn))
                    setBackgroundResource(R.drawable.bg_download_save_tip_banner)
                    val padH = (12 * density).roundToInt()
                    val padV = (9 * density).roundToInt()
                    setPadding(padH, padV, padH, padV)
                    setLineSpacing(0f, 1.35f)
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = (16 * density).roundToInt()
                    marginEnd = (16 * density).roundToInt()
                    topMargin = (10 * density).roundToInt()
                    bottomMargin = (4 * density).roundToInt()
                }
                container.addView(tipView, lp)
            },
        )
    }
}
