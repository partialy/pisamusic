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
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.SleepTimerPresetSettingsBottomSheet
import cn.partialy.pm.ui.dialog.displayPlaybackQualityChoice
import cn.partialy.pm.ui.dialog.effectivePlaybackQualityChoice
import cn.partialy.pm.ui.dialog.formatQualityOptionLabel
import cn.partialy.pm.ui.dialog.openQualityRestrictionAction
import cn.partialy.pm.ui.dialog.qualitySourceDisplayName
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityPicker
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PlaybackSettingsActivity : SubSettingsActivity() {
    @Inject
    lateinit var sleepTimerManager: SleepTimerManager

    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_playback_title) }

    override fun createSettingsSections(): List<SubSettingsSection> = listOf(
        SubSettingsSection(
            id = "playback",
            items = listOf(
                SubSettingsItem.Option(
                    id = ITEM_PLAYBACK_QUALITY_KG,
                    title = getString(R.string.settings_default_playback_quality),
                    value = playbackQualitySummary(SongType.KG),
                    sourceTag = SongType.KG,
                ),
                SubSettingsItem.Option(
                    id = ITEM_PLAYBACK_QUALITY_WY,
                    title = getString(R.string.settings_default_playback_quality),
                    value = playbackQualitySummary(SongType.WY),
                    sourceTag = SongType.WY,
                ),
                SubSettingsItem.Option(
                    id = ITEM_AUTO_SWITCH_LIST,
                    title = getString(R.string.settings_playback_switch),
                    value = autoSwitchListModeSummary(SettingsPrefs.getAutoSwitchListMode(this)),
                ),
                SubSettingsItem.Option(
                    id = ITEM_AUDIO_COEXISTENCE,
                    title = getString(R.string.settings_audio_coexistence),
                    value = audioCoexistenceModeSummary(SettingsPrefs.getAudioCoexistenceMode(this)),
                ),
                SubSettingsItem.Switch(
                    id = ITEM_DYNAMIC_LYRIC_BACKGROUND,
                    title = getString(R.string.settings_dynamic_lyric_background),
                    checked = SettingsPrefs.isDynamicLyricBackgroundEnabled(this),
                    summary = getString(R.string.settings_dynamic_lyric_background_summary),
                ),
                SubSettingsItem.Navigation(
                    id = ITEM_DYNAMIC_BACKGROUND_SETTINGS,
                    title = getString(R.string.dynamic_background_settings_title),
                    value = getString(if (SettingsPrefs.getPlayerFlowBackgroundConfig(this).isDefault)
                        R.string.dynamic_background_default else R.string.dynamic_background_custom),
                ),
                SubSettingsItem.Switch(
                    id = ITEM_PLAYER_COVER_LINKAGE,
                    title = getString(R.string.settings_player_cover_linkage),
                    checked = SettingsPrefs.isPlayerCoverLinkageEnabled(this),
                    summary = getString(R.string.settings_player_cover_linkage_summary),
                ),
                SubSettingsItem.Navigation(
                    id = ITEM_SLEEP_TIMER_CONFIG,
                    title = getString(R.string.settings_sleep_timer_config),
                    value = getString(
                        R.string.settings_sleep_timer_presets_value,
                        sleepTimerManager.presets.value.joinToString(" / "),
                    ),
                ),
            ).filter { item ->
                val type = (item as? SubSettingsItem.Option)?.sourceTag
                type == null || MusicSourceRuntime.can(type, MusicCapability.QUALITY)
            },
        ),
    )

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_PLAYBACK_QUALITY_KG -> showDefaultPlaybackQualityPicker(SongType.KG)
            ITEM_PLAYBACK_QUALITY_WY -> showDefaultPlaybackQualityPicker(SongType.WY)
            ITEM_DYNAMIC_BACKGROUND_SETTINGS -> DynamicBackgroundSettingsSheet.show(
                activity = this,
                song = musicController.currentSong.value,
                onSaved = ::refreshSettings,
            )
            ITEM_AUTO_SWITCH_LIST -> showAutoSwitchListPicker()
            ITEM_AUDIO_COEXISTENCE -> showAudioCoexistencePicker()
            ITEM_SLEEP_TIMER_CONFIG -> SleepTimerPresetSettingsBottomSheet.show(
                activity = this,
                sleepTimerManager = sleepTimerManager,
                onSaved = ::refreshSettings,
            )
        }
    }

    private fun playbackQualitySummary(type: SongType): String =
        formatQualityOptionLabel(this, type, displayPlaybackQualityChoice(this, type))

    private fun showDefaultPlaybackQualityPicker(type: SongType) {
        if (!MusicSourceRuntime.can(type, MusicCapability.QUALITY)) return
        lifecycleScope.launch {
            val access = readMusicQualityAccessState()
            val options = cn.partialy.pm.model.MusicQualityAccessPolicy.playbackOptions(type, access)
            val currentChoice = displayPlaybackQualityChoice(this@PlaybackSettingsActivity, type, access)
            val selected = showDownloadQualityPicker(
                context = this@PlaybackSettingsActivity,
                songSubtitle = "",
                options = options,
                title = getString(
                    R.string.settings_playback_quality_picker_title,
                    qualitySourceDisplayName(this@PlaybackSettingsActivity, type),
                ),
                selectedQualityKey = currentChoice?.toPlaybackQualityKey(),

            ) ?: return@launch
            if (!cn.partialy.pm.model.MusicQualityAccessPolicy.isPlaybackSelectionAllowed(type, selected.choice, readMusicQualityAccessState())) return@launch
            SettingsPrefs.setPlaybackQualityKey(
                this@PlaybackSettingsActivity,
                type,
                selected.choice.toPlaybackQualityKey(),
            )
            refreshSettings()
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            ITEM_DYNAMIC_LYRIC_BACKGROUND -> {
                SettingsPrefs.setDynamicLyricBackgroundEnabled(this, checked)
                refreshSettings()
            }
            ITEM_PLAYER_COVER_LINKAGE -> {
                SettingsPrefs.setPlayerCoverLinkageEnabled(this, checked)
                refreshSettings()
            }
        }
    }

    private fun showAutoSwitchListPicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getAutoSwitchListMode(this@PlaybackSettingsActivity)
            val picked = showSettingsOptionPicker(
                context = this@PlaybackSettingsActivity,
                title = getString(R.string.settings_playback_switch),
                options = listOf(
                    SettingsOption("off", getString(R.string.settings_auto_switch_off)),
                    SettingsOption("local", getString(R.string.settings_auto_switch_local)),
                    SettingsOption("cached", getString(R.string.settings_auto_switch_cached)),
                    SettingsOption("downloaded", getString(R.string.settings_auto_switch_downloaded)),
                ),
                selectedIndex = when (current) {
                    SettingsPrefs.AutoSwitchListMode.Off -> 0
                    SettingsPrefs.AutoSwitchListMode.Local -> 1
                    SettingsPrefs.AutoSwitchListMode.Cached -> 2
                    SettingsPrefs.AutoSwitchListMode.Downloaded -> 3
                },
            )
            val mode = when (picked?.id) {
                "off" -> SettingsPrefs.AutoSwitchListMode.Off
                "local" -> SettingsPrefs.AutoSwitchListMode.Local
                "cached" -> SettingsPrefs.AutoSwitchListMode.Cached
                "downloaded" -> SettingsPrefs.AutoSwitchListMode.Downloaded
                else -> return@launch
            }
            SettingsPrefs.setAutoSwitchListMode(this@PlaybackSettingsActivity, mode)
            refreshSettings()
            showAutoSwitchModeSavedDialog(mode)
        }
    }

    private fun showAudioCoexistencePicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getAudioCoexistenceMode(this@PlaybackSettingsActivity)
            val picked = showSettingsOptionPicker(
                context = this@PlaybackSettingsActivity,
                title = getString(R.string.settings_coexistence_picker_title),
                options = listOf(
                    SettingsOption(
                        id = "all",
                        label = getString(R.string.settings_coexistence_all),
                        summary = getString(R.string.settings_coexistence_all_summary),
                    ),
                    SettingsOption(
                        id = "partial",
                        label = getString(R.string.settings_coexistence_partial),
                        summary = getString(R.string.settings_coexistence_partial_summary),
                    ),
                    SettingsOption(id = "off", label = getString(R.string.settings_coexistence_off)),
                ),
                selectedIndex = when (current) {
                    SettingsPrefs.AudioCoexistenceMode.All -> 0
                    SettingsPrefs.AudioCoexistenceMode.Partial -> 1
                    SettingsPrefs.AudioCoexistenceMode.Off -> 2
                },
            )
            val mode = when (picked?.id) {
                "all" -> SettingsPrefs.AudioCoexistenceMode.All
                "partial" -> SettingsPrefs.AudioCoexistenceMode.Partial
                "off" -> SettingsPrefs.AudioCoexistenceMode.Off
                else -> return@launch
            }
            musicController.applyAudioCoexistenceMode(mode)
            refreshSettings()
        }
    }

    private fun autoSwitchListModeSummary(mode: SettingsPrefs.AutoSwitchListMode): String = when (mode) {
        SettingsPrefs.AutoSwitchListMode.Off -> getString(R.string.settings_auto_switch_off)
        SettingsPrefs.AutoSwitchListMode.Local -> getString(R.string.settings_auto_switch_local)
        SettingsPrefs.AutoSwitchListMode.Cached -> getString(R.string.settings_auto_switch_cached)
        SettingsPrefs.AutoSwitchListMode.Downloaded -> getString(R.string.settings_auto_switch_downloaded)
    }

    private fun audioCoexistenceModeSummary(mode: SettingsPrefs.AudioCoexistenceMode): String = when (mode) {
        SettingsPrefs.AudioCoexistenceMode.All -> getString(R.string.settings_coexistence_all)
        SettingsPrefs.AudioCoexistenceMode.Partial -> getString(R.string.settings_coexistence_partial)
        SettingsPrefs.AudioCoexistenceMode.Off -> getString(R.string.settings_coexistence_off)
    }

    private fun showAutoSwitchModeSavedDialog(mode: SettingsPrefs.AutoSwitchListMode) {
        PmMinimalDialog.show(
            context = this,
            message = if (mode == SettingsPrefs.AutoSwitchListMode.Off) {
                getString(R.string.settings_switch_failure_pause)
            } else {
                getString(R.string.settings_switch_failure_list)
            },
            confirmText = getString(R.string.dialog_i_know),
            singleButton = true,
        )
    }

    companion object {
        private const val ITEM_PLAYBACK_QUALITY_KG = "playback_quality_kg"
        private const val ITEM_PLAYBACK_QUALITY_WY = "playback_quality_wy"
        private const val ITEM_AUTO_SWITCH_LIST = "auto_switch_list"
        private const val ITEM_AUDIO_COEXISTENCE = "audio_coexistence"
        private const val ITEM_DYNAMIC_LYRIC_BACKGROUND = "dynamic_lyric_background"
        private const val ITEM_DYNAMIC_BACKGROUND_SETTINGS = "dynamic_background_settings"
        private const val ITEM_PLAYER_COVER_LINKAGE = "player_cover_linkage"
        private const val ITEM_SLEEP_TIMER_CONFIG = "sleep_timer_config"

        fun start(context: Context) {
            context.startActivity(Intent(context, PlaybackSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
