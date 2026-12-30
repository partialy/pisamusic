package cn.partialy.pm.ui.dialog

import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetPlaylistBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.queue.QueuePanelController
import cn.partialy.pm.utils.loveUtil.LoveManager
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Modal host; queue interactions are shared with the embedded full-player sheet. */
internal object PlayerQueueBottomSheet {
    fun show(
        activity: ComponentActivity,
        musicController: MusicController,
        loveManager: LoveManager,
        listenTogetherManager: ListenTogetherManager,
        onDismiss: (() -> Unit)? = null,
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetPlaylistBinding.inflate(dialog.layoutInflater)
        binding.root.setViewTreeLifecycleOwner(activity)
        binding.root.setBackgroundResource(R.drawable.bg_bottom_sheet)
        dialog.setContentView(binding.root)
        PmBottomSheet.bindIme(
            dialog = dialog,
            contentRoot = binding.root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            fixedHeightFraction = 0.7f,
            alwaysHiddenOnShow = false,
        )
        val panel = QueuePanelController(activity, binding, musicController, listenTogetherManager, loveManager,
            dialog = dialog, close = { dialog.dismiss() }, onDragging = { dialog.behavior.isDraggable = !it })
        panel.setup()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { if (dialog.isShowing) dialog.dismiss() }
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, fixedHeightFraction = .7f)
            PmMessage.register(dialog)
            panel.open()
        }
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(observer)
            panel.dispose()
            onDismiss?.invoke()
        }
        dialog.show()
        return dialog
    }
}
