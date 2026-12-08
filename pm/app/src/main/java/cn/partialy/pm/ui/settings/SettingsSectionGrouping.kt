package cn.partialy.pm.ui.settings

import android.content.Context
import cn.partialy.pm.R

/** Presentation-only grouping; keep every original item and its callback, including future items. */
object SettingsSectionGrouping {
    private data class BucketStyle(
        val tone: SettingsTone,
        val extraLabelRes: Int = 0,
        val footnoteRes: Int = 0,
    )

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
                        val style = resolveBucketStyle(section.id, i)
                        SubSettingsSection(
                            id = "${section.id}_$i",
                            title = label(title),
                            items = items,
                            tone = style.tone,
                            extraLabel = style.extraLabelRes.takeIf { it != 0 }?.let(label),
                            footnote = style.footnoteRes.takeIf { it != 0 }?.let(label),
                        )
                    }
                }
                val remaining = section.items.filter { item -> buckets.none { item.id in it.second } }
                grouped + if (remaining.isEmpty()) emptyList() else listOf(section.copy(items = remaining))
            }
        }

    private fun resolveBucketStyle(sectionId: String, bucketIndex: Int): BucketStyle = when (sectionId) {
        "playback" -> when (bucketIndex) {
            0 -> BucketStyle(SettingsTone.SKY, extraLabelRes = R.string.settings_extra_per_source)
            1 -> BucketStyle(SettingsTone.VIOLET)
            2 -> BucketStyle(SettingsTone.AMBER, footnoteRes = R.string.settings_playback_timer_footnote)
            else -> BucketStyle(SettingsTone.SKY)
        }
        "download" -> when (bucketIndex) {
            0 -> BucketStyle(SettingsTone.SKY, extraLabelRes = R.string.settings_extra_ask_optional)
            1 -> BucketStyle(SettingsTone.EMERALD)
            2 -> BucketStyle(SettingsTone.VIOLET)
            else -> BucketStyle(SettingsTone.SKY)
        }
        "appearance" -> when (bucketIndex) {
            0 -> BucketStyle(SettingsTone.ROSE)
            1 -> BucketStyle(
                SettingsTone.SKY,
                extraLabelRes = R.string.settings_extra_live_effect,
                footnoteRes = R.string.settings_appearance_glass_footnote,
            )
            else -> BucketStyle(SettingsTone.SKY)
        }
        else -> BucketStyle(SettingsTone.SKY)
    }
}
