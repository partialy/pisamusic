package cn.partialy.pm.ui.songdetail

import android.graphics.Rect
import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLocalSongMetadataEditBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmSheetImeConfig
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.LocalLibraryTrack

internal object LocalSongMetadataEditSheet {
    fun show(
        activity: FragmentActivity,
        track: LocalLibraryTrack,
        initialTitle: String,
        initialArtist: String,
        initialAlbum: String,
        capability: LocalSongWriteCapability,
        onSave: (LocalSongMetadataEditRequest) -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = PmBottomSheet.createDialog(
            context = activity,
            imeConfig = PmSheetImeConfig(
                mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
                maxHeightFraction = 0.88f,
                alwaysHiddenOnShow = true,
            ),
        )
        val b = BottomSheetLocalSongMetadataEditBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(b.root)

        PmBottomSheet.bindIme(
            dialog = dialog,
            contentRoot = b.root,
            mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
            maxHeightFraction = 0.88f,
            alwaysHiddenOnShow = true,
            onImeStateChanged = { state ->
                if (state.imeVisible) {
                    val focused = dialog.currentFocus ?: return@bindIme
                    if (b.editBodyScroll.isAttachedToWindow) {
                        val rect = Rect(0, 0, focused.width, focused.height)
                        b.editBodyScroll.requestChildRectangleOnScreen(focused, rect, false)
                    }
                }
            },
        )

        val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)

        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.88f)
            PmMessage.register(dialog)
        }
        dialog.setOnDismissListener {
            PmMessage.unregister(dialog)
            activity.lifecycle.removeObserver(lifecycleObserver)
        }

        b.editTitleInput.setText(initialTitle)
        b.editTitleInput.setSelection(initialTitle.length)
        b.editArtistInput.setText(initialArtist)
        b.editAlbumInput.setText(initialAlbum)

        when (capability) {
            is LocalSongWriteCapability.Writable -> {
                b.editWriteFileCheck.isEnabled = true
                b.editWriteFileCheck.isChecked = true
                b.editWriteFileNote.isVisible = false
            }
            is LocalSongWriteCapability.NeedsMediaStoreConsent -> {
                b.editWriteFileCheck.isEnabled = true
                b.editWriteFileCheck.isChecked = true
                b.editWriteFileNote.isVisible = true
                b.editWriteFileNote.setText(R.string.local_song_detail_edit_consent_note)
            }
            is LocalSongWriteCapability.UnsupportedFormat -> {
                b.editWriteFileCheck.isEnabled = false
                b.editWriteFileCheck.isChecked = false
                b.editWriteFileNote.isVisible = true
                b.editWriteFileNote.setText(R.string.local_song_detail_edit_unsupported_note)
            }
            is LocalSongWriteCapability.ReadOnlySaf -> {
                b.editWriteFileCheck.isEnabled = false
                b.editWriteFileCheck.isChecked = false
                b.editWriteFileNote.isVisible = true
                b.editWriteFileNote.setText(R.string.local_song_detail_edit_readonly_note)
            }
        }

        fun hideKeyboard() {
            PmImeActions.hide(dialog.currentFocus ?: b.root, clearFocus = true)
        }

        fun submit() {
            val title = b.editTitleInput.text?.toString()?.trim().orEmpty()
            if (title.isEmpty()) {
                PmMessage.warning(activity, R.string.local_song_detail_edit_title_required, dialog = dialog)
                return
            }
            val artist = b.editArtistInput.text?.toString()?.trim().orEmpty()
            val album = b.editAlbumInput.text?.toString()?.trim().orEmpty()
            val writeFile = b.editWriteFileCheck.isEnabled && b.editWriteFileCheck.isChecked
            hideKeyboard()
            dialog.dismiss()
            onSave(
                LocalSongMetadataEditRequest(
                    track = track,
                    title = title,
                    artist = artist,
                    album = album,
                    writeToAudioFile = writeFile,
                ),
            )
        }

        b.editAlbumInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
        b.editCancelButton.setOnClickListener {
            hideKeyboard()
            dialog.dismiss()
        }
        b.editSaveButton.setOnClickListener { submit() }

        b.root.requestFocus()
        dialog.show()
    }
}
