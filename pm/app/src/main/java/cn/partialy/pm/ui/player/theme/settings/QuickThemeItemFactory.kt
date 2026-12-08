package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.data.PlayerThemeRegistry
import cn.partialy.pm.ui.player.theme.data.ThemeResolver
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile

internal object QuickThemeItemFactory {
    fun create(context: Context, profile: PlayerThemeProfile, registry: PlayerThemeRegistry): List<QuickThemeItem> {
        val active = ThemeResolver.resolve(profile, registry)
        val builtins = registry.builtinThemes().map { it.id }.toSet()
        val definitions = registry.allThemeDefinitions().filter { it.isEngineCompatible }
        return buildList {
            fun appendDefinitions(builtin: Boolean) {
                definitions.filter { (it.id in builtins) == builtin }.forEach { def ->
                    add(QuickThemeItem(
                        stableId = "theme:${def.id}",
                        title = def.name,
                        themeId = def.id,
                        definition = def,
                        previewConfig = def.config,
                        selected = active.mode == PlayerThemeMode.REFRESHED && active.activeThemeId == def.id,
                    ))
                }
            }
            appendDefinitions(true)
            ClassicBackgroundStyle.entries.forEach { style ->
                val title = context.getString(when (style) {
                    ClassicBackgroundStyle.COVER_FLOW -> R.string.player_theme_classic_flow_title
                    ClassicBackgroundStyle.COVER_BLUR -> R.string.player_theme_classic_blur_title
                    ClassicBackgroundStyle.BLACK -> R.string.player_theme_classic_black_title
                })
                add(QuickThemeItem(
                    stableId = "classic:${style.id}",
                    title = title,
                    classicStyle = style,
                    selected = active.mode == PlayerThemeMode.CLASSIC && active.classicBackground == style,
                ))
            }
            appendDefinitions(false)
            profile.customThemes.forEach { entry ->
                add(QuickThemeItem(
                    stableId = "theme:${entry.id}",
                    title = entry.name,
                    themeId = entry.id,
                    previewConfig = entry.config,
                    selected = active.mode == PlayerThemeMode.REFRESHED && active.activeThemeId == entry.id,
                ))
            }
        }.distinctBy { it.stableId }
    }
}
