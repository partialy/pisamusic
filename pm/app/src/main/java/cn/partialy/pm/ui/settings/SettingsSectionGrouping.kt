package cn.partialy.pm.ui.settings

import android.content.Context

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
                    if (items.isEmpty()) {
                        null
                    } else {
                        val tone = resolveBucketTone(section.id, i)
                        SubSettingsSection(
                            id = "${section.id}_$i",
                            title = label(title),
                            items = items,
                            tone = tone,
                        )
                    }
                }
                val remaining = section.items.filter { item -> buckets.none { item.id in it.second } }
                grouped + if (remaining.isEmpty()) emptyList() else listOf(section.copy(items = remaining))
            }
        }

    private fun resolveBucketTone(sectionId: String, bucketIndex: Int): SettingsTone = when (sectionId) {
        "playback" -> when (bucketIndex) {
            0 -> SettingsTone.SKY
            1 -> SettingsTone.VIOLET
            2 -> SettingsTone.AMBER
            else -> SettingsTone.SKY
        }
        "download" -> when (bucketIndex) {
            0 -> SettingsTone.SKY
            1 -> SettingsTone.EMERALD
            2 -> SettingsTone.VIOLET
            else -> SettingsTone.SKY
        }
        "appearance" -> when (bucketIndex) {
            0 -> SettingsTone.EMERALD
            1 -> SettingsTone.ROSE
            2 -> SettingsTone.SKY
            else -> SettingsTone.SKY
        }
        else -> SettingsTone.SKY
    }
}
