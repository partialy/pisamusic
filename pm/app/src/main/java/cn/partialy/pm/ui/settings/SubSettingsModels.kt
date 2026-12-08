package cn.partialy.pm.ui.settings

import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import cn.partialy.pm.model.SongType

data class SubSettingsSection(
    val id: String,
    val title: CharSequence? = null,
    val items: List<SubSettingsItem>,
    val tone: SettingsTone = SettingsTone.SKY,
    val extraLabel: CharSequence? = null,
    val footnote: CharSequence? = null,
)

sealed interface SubSettingsItem {
    val id: String
    val title: CharSequence
    val summary: CharSequence?
    val enabled: Boolean
    @get:DrawableRes
    val iconRes: Int
    val iconTone: SettingsTone

    data class Option(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        val sourceTag: SongType? = null,
        @DrawableRes override val iconRes: Int = 0,
        override val iconTone: SettingsTone = SettingsTone.NEUTRAL,
        val accentValue: Boolean = false,
        @ColorRes val valueTextColorRes: Int = 0,
        val pathCode: CharSequence? = null,
        @ColorInt val valueSwatchColor: Int? = null,
        val valueSwatchColors: List<Int> = emptyList(),
    ) : SubSettingsItem

    data class Navigation(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        @DrawableRes override val iconRes: Int = 0,
        override val iconTone: SettingsTone = SettingsTone.NEUTRAL,
        val accentValue: Boolean = false,
        @ColorRes val valueTextColorRes: Int = 0,
        val dangerTitle: Boolean = false,
        val valueSwatchColors: List<Int> = emptyList(),
    ) : SubSettingsItem

    data class Info(
        override val id: String,
        override val title: CharSequence,
        val value: CharSequence? = null,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        @DrawableRes override val iconRes: Int = 0,
        override val iconTone: SettingsTone = SettingsTone.NEUTRAL,
        val pathCode: CharSequence? = null,
    ) : SubSettingsItem

    data class Switch(
        override val id: String,
        override val title: CharSequence,
        val checked: Boolean,
        override val summary: CharSequence? = null,
        override val enabled: Boolean = true,
        val systemManaged: Boolean = false,
        @DrawableRes override val iconRes: Int = 0,
        override val iconTone: SettingsTone = SettingsTone.NEUTRAL,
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
        @DrawableRes override val iconRes: Int = 0,
        override val iconTone: SettingsTone = SettingsTone.NEUTRAL,
    ) : SubSettingsItem
}
