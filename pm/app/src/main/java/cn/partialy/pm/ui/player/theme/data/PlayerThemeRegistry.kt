package cn.partialy.pm.ui.player.theme.data

import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ThemeIds

/**
 * 统一注册表：合并内置主题、已安装在线主题与用户个人自定义搭配，为解析器与主题中心提供单一查询入口。
 */
class PlayerThemeRegistry(
    private val builtinCatalog: BuiltinThemeCatalog,
    private val installedRemoteProvider: () -> List<PlayerThemeDefinition> = { emptyList() },
) {
    /**
     * 返回所有内置主题（保持内置顺序）。
     */
    fun builtinThemes(): List<PlayerThemeDefinition> = builtinCatalog.loadAll()

    /**
     * 返回当前引擎兼容的已安装在线主题。
     */
    fun installedRemoteThemes(): List<PlayerThemeDefinition> =
        installedRemoteProvider()
            .asSequence()
            .map { it.normalized() }
            .filter { it.id.isNotEmpty() && !ThemeIds.isCustomThemeId(it.id) && it.isEngineCompatible }
            .toList()

    /**
     * 合并内置与已安装在线主题（同 ID 时内置不覆盖有效在线更新，或按需要去重保持唯一）。
     */
    fun allThemeDefinitions(): List<PlayerThemeDefinition> {
        val byId = linkedMapOf<String, PlayerThemeDefinition>()
        builtinThemes().forEach { byId[it.id] = it }
        installedRemoteThemes().forEach { remote ->
            val existing = byId[remote.id]
            if (existing == null || remote.version > existing.version) {
                byId[remote.id] = remote
            }
        }
        return byId.values.toList()
    }

    fun findDefinition(themeId: String): PlayerThemeDefinition? {
        if (themeId.isBlank() || ThemeIds.isCustomThemeId(themeId)) return null
        return allThemeDefinitions().firstOrNull { it.id == themeId }
    }

    fun findCustomTheme(profile: PlayerThemeProfile, customId: String): CustomThemeEntry? {
        if (!ThemeIds.isCustomThemeId(customId)) return null
        return profile.customThemes.firstOrNull { it.id == customId }
    }

    fun defaultRefreshedThemeId(): String =
        builtinThemes().firstOrNull()?.id ?: ThemeIds.THEME_WINTER_SNOW

    fun defaultDefinition(): PlayerThemeDefinition? =
        builtinThemes().firstOrNull()
}
