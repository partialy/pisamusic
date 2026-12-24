package cn.partialy.pm.ui.settings

import android.app.Dialog
import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SettingsPrefs.AudioCoexistenceMode
import cn.partialy.pm.utils.SettingsPrefs.AutoSwitchListMode

internal class PlaybackSettingsControls(
    private val context: Context,
    private val musicController: MusicController,
    private val includePlayerInterfaceStyle: Boolean = false,
    private val onPlayerInterfaceStyleChanged: () -> Unit = {},
) {
    fun items(): List<SubSettingsItem> = buildList {
        val isAppleMusic = SettingsPrefs.isAppleMusicPlayerEnabled(context)
        if (includePlayerInterfaceStyle) {
            val currentStyle = SettingsPrefs.getPlayerInterfaceStyle(context)
            add(
                SubSettingsItem.Option(
                    id = PLAYER_INTERFACE_STYLE,
                    title = context.getString(R.string.settings_player_interface_style_title),
                    value = interfaceStyleOptions.getValue(currentStyle).label,
                    summary = interfaceStyleOptions.getValue(currentStyle).summary,
                    iconRes = R.drawable.ic_settings_player_v2,
                    iconTone = SettingsTone.VIOLET,
                    accentValue = true,
                ),
            )
        }
        add(
            SubSettingsItem.Option(
                id = AUTO_SWITCH_LIST,
                title = context.getString(R.string.settings_playback_switch),
                value = failureOptions.getValue(SettingsPrefs.getAutoSwitchListMode(context)).label,
                iconRes = R.drawable.ic_shuffle_24,
                iconTone = SettingsTone.VIOLET,
            ),
        )
        add(
            SubSettingsItem.Option(
                id = AUDIO_COEXISTENCE,
                title = context.getString(R.string.settings_audio_coexistence),
                value = coexistenceOptions.getValue(SettingsPrefs.getAudioCoexistenceMode(context)).label,
                iconRes = R.drawable.ic_listen_together_equalizer,
                iconTone = SettingsTone.EMERALD,
            ),
        )
        if (includePlayerInterfaceStyle && isAppleMusic) {
            add(
                SubSettingsItem.Switch(
                    id = APPLE_SIDE_TRANSPORT_BUTTONS,
                    title = context.getString(R.string.settings_player_apple_side_buttons_title),
                    summary = context.getString(R.string.settings_player_apple_side_buttons_summary),
                    checked = !SettingsPrefs.isAppleMusicSideTransportButtonsEnabled(context),
                    iconRes = R.drawable.ic_play_24,
                    iconTone = SettingsTone.SKY,
                ),
            )
        }
        add(
            SubSettingsItem.Switch(
                id = KEEP_SCREEN_ON,
                title = context.getString(R.string.settings_playback_keep_screen_on),
                summary = context.getString(R.string.settings_playback_keep_screen_on_summary),
                checked = SettingsPrefs.isPlayerKeepScreenOnEnabled(context),
                iconRes = R.drawable.ic_lighting_24,
                iconTone = SettingsTone.AMBER,
            ),
        )
        if (!includePlayerInterfaceStyle || !isAppleMusic) {
            add(
                SubSettingsItem.Switch(
                    id = REALISTIC_CD_PLAYER,
                    title = context.getString(R.string.settings_realistic_cd_player),
                    summary = context.getString(R.string.settings_realistic_cd_player_summary),
                    checked = SettingsPrefs.isRealisticCdPlayerEnabled(context),
                    iconRes = R.drawable.ic_settings_player_v2,
                    iconTone = SettingsTone.VIOLET,
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = LANDSCAPE_AUTO_IMMERSIVE,
                    title = context.getString(R.string.settings_playback_landscape_auto_immersive),
                    summary = context.getString(R.string.settings_playback_landscape_auto_immersive_summary),
                    checked = SettingsPrefs.isPlayerLandscapeAutoImmersiveEnabled(context),
                    iconRes = R.drawable.ic_settings_player_v2,
                    iconTone = SettingsTone.SKY,
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = LANDSCAPE_IMMERSIVE_CONTROLS,
                    title = context.getString(R.string.settings_playback_landscape_immersive_controls),
                    summary = context.getString(R.string.settings_playback_landscape_immersive_controls_summary),
                    checked = SettingsPrefs.isPlayerLandscapeImmersiveControlsEnabled(context),
                    iconRes = R.drawable.ic_play_24,
                    iconTone = SettingsTone.VIOLET,
                ),
            )
        }
        add(
            SubSettingsItem.Switch(
                id = AUTO_NEXT_NO_SOURCE,
                title = context.getString(R.string.settings_auto_next_no_source),
                summary = context.getString(R.string.settings_auto_next_no_source_summary),
                checked = SettingsPrefs.isAutoNextNoSourceEnabled(context),
                iconRes = R.drawable.ic_next_new_24,
                iconTone = SettingsTone.SKY,
            ),
        )
    }

    fun setSwitch(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            APPLE_SIDE_TRANSPORT_BUTTONS -> SettingsPrefs.setAppleMusicSideTransportButtonsEnabled(context, !checked)
            REALISTIC_CD_PLAYER -> SettingsPrefs.setRealisticCdPlayerEnabled(context, checked)
            KEEP_SCREEN_ON -> SettingsPrefs.setPlayerKeepScreenOnEnabled(context, checked)
            LANDSCAPE_AUTO_IMMERSIVE -> SettingsPrefs.setPlayerLandscapeAutoImmersiveEnabled(context, checked)
            LANDSCAPE_IMMERSIVE_CONTROLS -> SettingsPrefs.setPlayerLandscapeImmersiveControlsEnabled(context, checked)
            AUTO_NEXT_NO_SOURCE -> SettingsPrefs.setAutoNextNoSourceEnabled(context, checked)
        }
    }

    suspend fun pickOption(item: SubSettingsItem, onChanged: () -> Unit): Dialog? = when (item.id) {
        PLAYER_INTERFACE_STYLE -> {
            val current = SettingsPrefs.getPlayerInterfaceStyle(context)
            val next = pickMode(
                context.getString(R.string.settings_player_interface_style_title),
                interfaceStyleOptions,
                current,
            )
            if (next != null && next != current) {
                SettingsPrefs.setPlayerInterfaceStyle(context, next)
                onChanged()
                onPlayerInterfaceStyleChanged()
            }
            null
        }
        AUTO_SWITCH_LIST -> pickPlaybackFailureMode(onChanged)
        AUDIO_COEXISTENCE -> {
            val mode = pickMode(
                context.getString(R.string.settings_coexistence_picker_title),
                coexistenceOptions,
                SettingsPrefs.getAudioCoexistenceMode(context),
            )
            if (mode != null) {
                musicController.applyAudioCoexistenceMode(mode)
                onChanged()
            }
            null
        }
        else -> null
    }

    private suspend fun pickPlaybackFailureMode(onChanged: () -> Unit): Dialog? {
        val mode = pickMode(
            context.getString(R.string.settings_playback_switch),
            failureOptions,
            SettingsPrefs.getAutoSwitchListMode(context),
        ) ?: return null
        SettingsPrefs.setAutoSwitchListMode(context, mode)
        onChanged()
        return PmMinimalDialog.show(
            context = context,
            message = context.getString(
                if (mode == AutoSwitchListMode.Off) R.string.settings_switch_failure_pause
                else R.string.settings_switch_failure_list,
            ),
            confirmText = context.getString(R.string.dialog_i_know),
            singleButton = true,
        )
    }

    private suspend fun <T> pickMode(title: String, options: Map<T, SettingsOption>, current: T): T? {
        val picked = showSettingsOptionPicker(
            context = context,
            title = title,
            options = options.values.toList(),
            selectedIndex = options.keys.indexOf(current),
        ) ?: return null
        return options.entries.firstOrNull { it.value.id == picked.id }?.key
    }

    private val interfaceStyleOptions = mapOf(
        SettingsPrefs.PlayerInterfaceStyle.Classic to SettingsOption(
            SettingsPrefs.PlayerInterfaceStyle.Classic.key,
            context.getString(R.string.settings_player_interface_style_classic),
            context.getString(R.string.settings_player_interface_style_classic_summary),
            badge = context.getString(R.string.settings_option_badge_default),
        ),
        SettingsPrefs.PlayerInterfaceStyle.AppleMusic to SettingsOption(
            SettingsPrefs.PlayerInterfaceStyle.AppleMusic.key,
            context.getString(R.string.settings_player_interface_style_apple_music),
            context.getString(R.string.settings_player_interface_style_apple_music_summary),
        ),
    )

    private val failureOptions = mapOf(
        AutoSwitchListMode.Off to SettingsOption("off", context.getString(R.string.settings_auto_switch_off)),
        AutoSwitchListMode.Local to SettingsOption("local", context.getString(R.string.settings_auto_switch_local)),
        AutoSwitchListMode.Cached to SettingsOption("cached", context.getString(R.string.settings_auto_switch_cached)),
        AutoSwitchListMode.Downloaded to SettingsOption("downloaded", context.getString(R.string.settings_auto_switch_downloaded)),
    )

    private val coexistenceOptions = mapOf(
        AudioCoexistenceMode.All to SettingsOption(
            "all", context.getString(R.string.settings_coexistence_all), context.getString(R.string.settings_coexistence_all_summary),
        ),
        AudioCoexistenceMode.Partial to SettingsOption(
            "partial", context.getString(R.string.settings_coexistence_partial), context.getString(R.string.settings_coexistence_partial_summary),
        ),
        AudioCoexistenceMode.Off to SettingsOption("off", context.getString(R.string.settings_coexistence_off)),
    )

    companion object {
        const val PLAYER_INTERFACE_STYLE = "player_interface_style"
        const val APPLE_SIDE_TRANSPORT_BUTTONS = "apple_music_side_transport_buttons"
        const val REALISTIC_CD_PLAYER = "realistic_cd_player"
        const val KEEP_SCREEN_ON = "keep_screen_on"
        const val LANDSCAPE_AUTO_IMMERSIVE = "landscape_auto_immersive"
        const val LANDSCAPE_IMMERSIVE_CONTROLS = "landscape_immersive_controls"
        const val AUTO_SWITCH_LIST = "auto_switch_list"
        const val AUTO_NEXT_NO_SOURCE = "auto_next_no_source"
        const val AUDIO_COEXISTENCE = "audio_coexistence"
    }
}
