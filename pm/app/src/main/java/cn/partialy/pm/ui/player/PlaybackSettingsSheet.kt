package cn.partialy.pm.ui.player

import android.app.Dialog
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.databinding.BottomSheetPlaybackSettingsBinding
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.PlaybackSettingsControls
import cn.partialy.pm.ui.settings.SubSettingsAdapter
import cn.partialy.pm.ui.settings.SubSettingsSection
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object PlaybackSettingsSheet {
    fun show(
        activity: ComponentActivity,
        musicController: MusicController,
        onKeepScreenOnChanged: () -> Unit,
        onLandscapeImmersiveSettingsChanged: () -> Unit = {},
        onPlayerInterfaceStyleChanged: () -> Unit = {},
        onAppleSideButtonsChanged: () -> Unit = {},
        onDismiss: () -> Unit,
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetPlaybackSettingsBinding.inflate(dialog.layoutInflater)
        val controls = PlaybackSettingsControls(
            context = activity,
            musicController = musicController,
            includePlayerInterfaceStyle = true,
            onPlayerInterfaceStyleChanged = {
                dialog.dismiss()
                onPlayerInterfaceStyleChanged()
            },
        )
        var optionJob: Job? = null
        var feedbackDialog: Dialog? = null
        lateinit var adapter: SubSettingsAdapter

        fun render() {
            adapter.submitList(listOf(SubSettingsSection(id = "playback", items = controls.items())))
        }

        adapter = SubSettingsAdapter(
            onItemClick = { item ->
                if (optionJob?.isActive != true) {
                    optionJob = activity.lifecycleScope.launch {
                        feedbackDialog = controls.pickOption(item, ::render)
                    }
                }
            },
            onSwitchChanged = { item, checked ->
                controls.setSwitch(item, checked)
                if (item.id == PlaybackSettingsControls.KEEP_SCREEN_ON) onKeepScreenOnChanged()
                if (item.id == PlaybackSettingsControls.APPLE_SIDE_TRANSPORT_BUTTONS) onAppleSideButtonsChanged()
                if (item.id == PlaybackSettingsControls.LANDSCAPE_AUTO_IMMERSIVE ||
                    item.id == PlaybackSettingsControls.LANDSCAPE_IMMERSIVE_CONTROLS
                ) {
                    onLandscapeImmersiveSettingsChanged()
                }
                render()
            },
        )
        binding.playbackSettingsList.layoutManager = LinearLayoutManager(activity)
        binding.playbackSettingsList.adapter = adapter
        render()

        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }
        dialog.setOnDismissListener {
            optionJob?.cancel()
            feedbackDialog?.dismiss()
            binding.playbackSettingsList.adapter = null
            onDismiss()
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
