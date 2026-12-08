package cn.partialy.pm.ui.player.theme.settings

import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition

internal data class QuickThemeItem(
    val stableId: String,
    val title: String,
    val themeId: String? = null,
    val classicStyle: ClassicBackgroundStyle? = null,
    val definition: PlayerThemeDefinition? = null,
    val previewConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec(),
    val selected: Boolean = false,
)
