package cn.partialy.pm.ui.settings

import android.content.Context
import cn.partialy.pm.R

/** Presentation-only grouping; keep every original item and its callback, including future items. */
object SettingsSectionGrouping {
    fun group(context: Context, sections: List<SubSettingsSection>): List<SubSettingsSection> =
        group(sections) { context.getString(it) }

    internal fun group(sections: List<SubSettingsSection>, label: (Int) -> CharSequence): List<SubSettingsSection> =
        sections.flatMap { section ->
            val buckets = SettingsRegistry.groupsFor(section.id)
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