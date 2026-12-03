package cn.partialy.pm.ui.download

import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.SongInfoHeaderBinder
import com.google.android.material.bottomsheet.BottomSheetDialog

object DownloadTaskActionMenu {
    fun show(
        activity: FragmentActivity,
        task: DownloadTask,
        file: DownloadTaskFileInfo,
        onPlay: () -> Unit,
        onRepair: () -> Unit,
        onDetails: () -> Unit,
        onDelete: () -> Unit,
        onRetry: () -> Unit,
        onCleanup: (() -> Unit)? = null,
    ): BottomSheetDialog {
        val items = mutableListOf<ActionMenuItem>()
        if (task.status == DownloadTaskStatus.COMPLETED && file.readable) {
            items += ActionMenuItem(R.drawable.ic_play_anim_24, activity.getString(R.string.download_details_play), onClick = onPlay)
            if (!task.usesStaging || task.finalArtifact?.kind in setOf(cn.partialy.pm.download.storage.DownloadArtifactKind.MEDIA_STORE, cn.partialy.pm.download.storage.DownloadArtifactKind.LEGACY_FILE)) items += ActionMenuItem(R.drawable.ic_edit_24, activity.getString(R.string.download_management_repair_action), onClick = onRepair)
        } else if (task.status == DownloadTaskStatus.COMPLETED && file.exists) {
            // 存在但损坏的音频不满足核心重下条件；保留诊断/修复及安全删除入口。
            if (!task.usesStaging || task.finalArtifact?.kind in setOf(cn.partialy.pm.download.storage.DownloadArtifactKind.MEDIA_STORE, cn.partialy.pm.download.storage.DownloadArtifactKind.LEGACY_FILE)) items += ActionMenuItem(R.drawable.ic_edit_24, activity.getString(R.string.download_management_repair_action), onClick = onRepair)
        } else if (task.status != DownloadTaskStatus.COMPLETED || file.availability == DownloadArtifactAvailability.MISSING) {
            items += ActionMenuItem(R.drawable.ic_download_24, activity.getString(R.string.download_details_retry), onClick = onRetry)
            if (task.status == DownloadTaskStatus.FAILED && file.readable) {
                if (!task.usesStaging || task.finalArtifact?.kind in setOf(cn.partialy.pm.download.storage.DownloadArtifactKind.MEDIA_STORE, cn.partialy.pm.download.storage.DownloadArtifactKind.LEGACY_FILE)) items += ActionMenuItem(R.drawable.ic_edit_24, activity.getString(R.string.download_management_repair_action), onClick = onRepair)
            }
        }
        onCleanup?.let { items += ActionMenuItem(R.drawable.ic_delete_24, activity.getString(R.string.download_storage_retry_cleanup), onClick = it) }
        items += ActionMenuItem(R.drawable.ic_info_24, activity.getString(R.string.download_details_title), onClick = onDetails)
        items += ActionMenuItem(R.drawable.ic_delete_24, activity.getString(R.string.delete), R.color.pm_dialog_danger, onClick = onDelete)
        return ActionMenuBottomSheet.show(activity, items, bindHeader = { root ->
            SongInfoHeaderBinder.bind(root, if (file.readable) file.song else SongInfo(
                task.songId, task.source, task.title, task.artist, task.coverUrl, album = task.album,
            ))
        })
    }
}
