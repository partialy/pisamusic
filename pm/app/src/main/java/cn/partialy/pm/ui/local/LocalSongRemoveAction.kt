package cn.partialy.pm.ui.local

import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.LocalLibraryTrack
import com.google.android.material.checkbox.MaterialCheckBox

internal fun Fragment.localSongRemoveAction(
    track: LocalLibraryTrack,
    model: LocalMusicViewModel,
    deleteLauncher: ActivityResultLauncher<IntentSenderRequest>,
) = ActionMenuItem(
    iconRes = R.drawable.ic_delete_24,
    text = getString(R.string.local_music_song_remove),
    colorRes = R.color.pm_dialog_danger,
) action@{
    showLocalSongRemoveConfirmation(track, model, deleteLauncher)
}

/** 显示单曲移除确认；仅在曲库条目实际移除后回调 [onRemoved]，保留原有回执与生命周期约束。 */
internal fun Fragment.showLocalSongRemoveConfirmation(
    track: LocalLibraryTrack,
    model: LocalMusicViewModel,
    deleteLauncher: ActivityResultLauncher<IntentSenderRequest>,
    onRemoved: () -> Unit = {},
) {
    val host = activity ?: return
    val owner = viewLifecycleOwnerLiveData.value ?: return
    if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return

    val content = host.layoutInflater.inflate(R.layout.dialog_local_music_delete_confirm, null, false)
    val deleteFiles = content.findViewById<MaterialCheckBox>(R.id.deleteOriginalFileCheckBox)
    deleteFiles.setText(R.string.local_music_song_remove_with_files)
    content.findViewById<TextView>(R.id.deleteConfirmMessage).text =
        getString(R.string.local_music_song_remove_message, track.song.name)
    PmSlotDialog.Builder(host)
        .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
            view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.local_music_song_remove)
        }
        .setContentView(content)
        .setCancelButton()
        .setConfirmButton(getString(R.string.delete), ContextCompat.getColor(host, R.color.pm_dialog_danger)) confirm@{
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@confirm
            model.removeSong(track, deleteFiles.isChecked, launchConfirmation = { sender ->
                deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }) { result ->
                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    when (result) {
                        LocalSongRemovalResult.REMOVED -> {
                            PmMessage.success(host, R.string.local_music_delete_reference_done)
                            onRemoved()
                        }
                        LocalSongRemovalResult.FILES_REMOVED -> {
                            PmMessage.success(host, R.string.local_music_song_files_removed)
                            onRemoved()
                        }
                        LocalSongRemovalResult.FILES_PARTIAL -> {
                            PmMessage.warning(host, R.string.local_music_song_files_partial)
                            onRemoved()
                        }
                        LocalSongRemovalResult.CANCELLED -> PmMessage.info(host, R.string.local_music_song_delete_cancelled)
                        LocalSongRemovalResult.FILES_FAILED -> PmMessage.warning(host, R.string.local_music_song_files_failed)
                        LocalSongRemovalResult.FAILED -> PmMessage.warning(host, R.string.local_music_song_remove_failed)
                    }
                }
            }
        }
        .show()
}
