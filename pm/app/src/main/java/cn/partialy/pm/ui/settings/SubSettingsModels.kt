package cn.partialy.pm.ui.settings

import cn.partialy.pm.model.SongType

data class SubSettingsSection(
    val id: String,
    val title: CharSequence? = null,
    val items: List<SubSettingsItem>,
)

sealed interface SubSettingsItem {
    val id: String
    val title: CharSequence
    val summary: CharSequence?
    val enabled: Boolean

    data class Option(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        val sourceTag: SongType? = null,
    ) : SubSettingsItem

    data class Navigation(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
    ) : SubSettingsItem

    data class Info(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
    ) : SubSettingsItem

    data class Switch(
        override val id: String,
        override val title: CharSequence,
        val checked: Boolean,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        val systemManaged: Boolean = false,
    ) : SubSettingsItem

    data class Stepper(
        override val id: String,
        override val title: CharSequence,
        val value: Int,
        val range: IntRange,
        val unitLabel: CharSequence? = null,
        val inputContentDescription: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
    ) : SubSettingsItem
}
