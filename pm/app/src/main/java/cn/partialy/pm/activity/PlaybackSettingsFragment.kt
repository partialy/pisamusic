package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.ui.player.background.DynamicBackgroundSettingsSheet
import cn.partialy.pm.ui.dialog.displayPlaybackQualityChoice
import cn.partialy.pm.ui.dialog.effectivePlaybackQualityChoice
import cn.partialy.pm.ui.dialog.formatQualityOptionLabel
import cn.partialy.pm.ui.dialog.qualitySourceDisplayName
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityPicker
import cn.partialy.pm.ui.settings.PlaybackSettingsControls
import cn.partialy.pm.ui.settings.SettingsSearchIndex
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PlaybackSettingsFragment : SubSettingsFragment() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_playback_title) }
    private val playbackControls by lazy { PlaybackSettingsControls(settingsHost, settingsHost.musicController) }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val localMode = settingsHost.runtimeConfigManager.isLocalMode()
        val qualityItems = if (localMode) {
            emptyList()
        } else {
            listOf(
                SubSettingsItem.Option(
                    id = ITEM_PLAYBACK_QUALITY_KG,
                    title = getString(R.string.settings_default_playback_quality),
                    value = playbackQualitySummary(SongType.KG),
                    sourceTag = SongType.KG,
                    iconRes = R.drawable.ic_audio_quality_24,
                    iconTone = SettingsTone.SKY,
                    accentValue = true,
                ),
                SubSettingsItem.Option(
                    id = ITEM_PLAYBACK_QUALITY_WY,
                    title = getString(R.string.settings_default_playback_quality),
                    value = playbackQualitySummary(SongType.WY),
                    sourceTag = SongType.WY,
                    iconRes = R.drawable.ic_audio_quality_24,
                    iconTone = SettingsTone.ROSE,
                    accentValue = true,
                ),
            )
        }
        return listOf(
            SubSettingsSection(
                id = "playback",
                items = qualityItems.plus(playbackControls.items()).filter { item ->
                    if (localMode && item.id == PlaybackSettingsControls.AUTO_NEXT_NO_SOURCE) return@filter false
                    val type = (item as? SubSettingsItem.Option)?.sourceTag
                    type == null || MusicSourceRuntime.can(type, MusicCapability.QUALITY)
                },
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_PLAYBACK_QUALITY_KG -> showDefaultPlaybackQualityPicker(SongType.KG)
            ITEM_PLAYBACK_QUALITY_WY -> showDefaultPlaybackQualityPicker(SongType.WY)
            else -> viewLifecycleOwner.lifecycleScope.launch { playbackControls.pickOption(item, ::refreshSettings) }
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        playbackControls.setSwitch(item, checked)
        refreshSettings()
    }

    private fun playbackQualitySummary(type: SongType): String =
        formatQualityOptionLabel(settingsHost, type, displayPlaybackQualityChoice(settingsHost, type))

    private fun showDefaultPlaybackQualityPicker(type: SongType) {
        if (!MusicSourceRuntime.can(type, MusicCapability.QUALITY)) return
        viewLifecycleOwner.lifecycleScope.launch {
            val access = settingsHost.readMusicQualityAccessState()
            val options = cn.partialy.pm.model.MusicQualityAccessPolicy.playbackOptions(type, access)
            val currentChoice = displayPlaybackQualityChoice(settingsHost, type, access)
            val selected = showDownloadQualityPicker(
                context = settingsHost,
                songSubtitle = "",
                options = options,
                title = getString(
                    R.string.settings_playback_quality_picker_title,
                    qualitySourceDisplayName(type),
                ),
                selectedQualityKey = currentChoice?.toPlaybackQualityKey(),

            ) ?: return@launch
            if (!cn.partialy.pm.model.MusicQualityAccessPolicy.isPlaybackSelectionAllowed(type, selected.choice, settingsHost.readMusicQualityAccessState())) return@launch
            SettingsPrefs.setPlaybackQualityKey(
                settingsHost,
                type,
                selected.choice.toPlaybackQualityKey(),
            )
            refreshSettings()
        }
    }

    companion object {
        private const val ITEM_PLAYBACK_QUALITY_KG = "playback_quality_kg"
        private const val ITEM_PLAYBACK_QUALITY_WY = "playback_quality_wy"

        fun start(context: Context, highlightFailureHandling: Boolean = false) {
            val target = SettingsActivity.pageIntent(context, PlaybackSettingsFragment::class.java)
            if (highlightFailureHandling) {
                target.putExtra(SettingsSearchIndex.EXTRA_ITEM, PlaybackSettingsControls.AUTO_SWITCH_LIST)
                target.putExtra(SettingsSearchIndex.EXTRA_ITEM_BLINK, true)
            }
            AppActivityTransitions.startDrawerPage(context, target)        }
    }
}
