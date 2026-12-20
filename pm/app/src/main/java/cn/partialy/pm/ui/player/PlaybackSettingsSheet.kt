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
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object PlaybackSettingsSheet {
    fun show(
        activity: ComponentActivity,
        musicController: MusicController,
        onKeepScreenOnChanged: () -> Unit,
        onLandscapeImmersiveSettingsChanged: () -> Unit = {},
        onDismiss: () -> Unit,
    ): Dialog {
        val dialog = PmBottomSheet.createAdaptiveDialog(activity)
        val binding = BottomSheetPlaybackSettingsBinding.inflate(dialog.layoutInflater)
        val controls = PlaybackSettingsControls(activity, musicController)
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
                when (item.id) {
                    PlaybackSettingsControls.KEEP_SCREEN_ON -> onKeepScreenOnChanged()
                    PlaybackSettingsControls.LANDSCAPE_AUTO_IMMERSIVE,
                    PlaybackSettingsControls.LANDSCAPE_IMMERSIVE_CONTROLS,
                    -> onLandscapeImmersiveSettingsChanged()
                }
                render()
            },
            refreshed = SettingsPrefs.getLayoutMode(activity) == SettingsPrefs.LayoutMode.Refreshed,
        )
        binding.playbackSettingsList.layoutManager = LinearLayoutManager(activity)
        binding.playbackSettingsList.adapter = adapter
        render()

        dialog.setContentView(binding.root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, binding.root)
        dialog.setOnShowListener { PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.85f) }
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
