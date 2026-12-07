package cn.partialy.pm.ui.settings

import android.content.Context
import cn.partialy.pm.R

/** Presentation-only grouping; keep every original item and its callback, including future items. */
object SettingsSectionGrouping {
    fun group(context: Context, sections: List<SubSettingsSection>): List<SubSettingsSection> =
        group(sections) { context.getString(it) }

    internal fun group(sections: List<SubSettingsSection>, label: (Int) -> CharSequence): List<SubSettingsSection> =
        sections.flatMap { section ->
            val buckets = when (section.id) {
                "playback" -> listOf(
                    R.string.settings_group_quality to setOf("playback_quality_kg", "playback_quality_wy"),
                    R.string.settings_group_playback_behavior to setOf("auto_switch_list", "audio_coexistence"),
                    R.string.settings_group_player to setOf("dynamic_lyric_background", "dynamic_background_settings", "player_cover_linkage"),
                    R.string.settings_group_timer to setOf("sleep_timer_config"))
                "download" -> listOf(
                    R.string.settings_group_storage to setOf("folder_access", "storage_mode", "download_location", "probe_directory"),
                    R.string.settings_group_quality to setOf("download_quality_kg", "download_quality_wy"),
                    R.string.settings_group_files to setOf("file_naming_rule", "download_lyrics", "write_cover", "write_tags", "write_lyrics"))
                "appearance" -> listOf(
                    R.string.settings_group_appearance to setOf("layout_mode", "splash_color_scheme"),
                    R.string.settings_group_glass to setOf("header_frosted_glass", "bottom_nav_frosted_glass", "header_edge_feather", "header_feather_height"))
                else -> emptyList()
            }
            if (buckets.isEmpty()) listOf(section)
            else {
                val grouped = buckets.mapIndexedNotNull { i, (title, ids) ->
                    val items = section.items.filter { it.id in ids }
                    if (items.isEmpty()) null else SubSettingsSection("${section.id}_$i", label(title), items)
                }
                val remaining = section.items.filter { item -> buckets.none { item.id in it.second } }
                grouped + if (remaining.isEmpty()) emptyList() else listOf(section.copy(items = remaining))
            }
        }

}