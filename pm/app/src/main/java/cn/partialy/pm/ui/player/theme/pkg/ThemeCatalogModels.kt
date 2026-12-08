package cn.partialy.pm.ui.player.theme.pkg

import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import kotlinx.serialization.Serializable

/**
 * 远端主题馆目录响应模型（GET /api/client/player-themes/catalog）。
 */
@Serializable
data class RemoteThemeCatalogResponse(
    val schemaVersion: Int = 1,
    val categories: List<RemoteThemeCategoryDto> = emptyList(),
    val items: List<RemoteThemeCatalogItem> = emptyList(),
)

@Serializable
data class RemoteThemeCategoryDto(
    val id: String,
    val label: String,
)

@Serializable
data class RemoteThemeCatalogItem(
    val id: String,
    val name: String,
    val description: String = "",
    val categoryId: String = "all",
    val badgeText: String = "在线",
    val metaNote: String = "",
    val version: Int = 1,
    val minEngineVersion: Int = ThemeIds.ENGINE_VERSION,
    val minAppVersionCode: Int = 1,
    val packageUrl: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val previewConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec(),
    val thumbnailUrl: String? = null,
) {
    val isEngineCompatible: Boolean
        get() = minEngineVersion in 1..ThemeIds.ENGINE_VERSION

    fun isCompatible(appVersionCode: Int): Boolean =
        isEngineCompatible && minAppVersionCode in 1..appVersionCode
}

/**
 * 本地已安装在线主题包索引条目（持久化在 filesDir/player-themes/installed-index.json）。
 */
@Serializable
data class InstalledThemeRecord(
    val id: String,
    val version: Int,
    val installedAtMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val dirName: String,
)

@Serializable
data class InstalledThemeIndex(
    val schemaVersion: Int = 1,
    val packages: List<InstalledThemeRecord> = emptyList(),
)
