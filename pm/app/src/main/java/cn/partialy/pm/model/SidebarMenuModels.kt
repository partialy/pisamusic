package cn.partialy.pm.model

import cn.partialy.pm.action.PmActionBinding

data class SidebarMenuResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: SidebarMenuConfigDto? = null,
)

data class SidebarMenuConfigDto(
    val schemaVersion: Int = 3,
    val builtinItems: List<SidebarBuiltinItemDto> = emptyList(),
    val listSections: List<SidebarListSectionDto> = emptyList(),
    val listSection: SidebarListSectionDto = SidebarListSectionDto(),
    val gridSection: SidebarGridSectionDto = SidebarGridSectionDto(),
    val updatedAt: Long = 0L,
)

data class SidebarBuiltinItemDto(
    val key: String = "",
    val enabled: Boolean? = null,
    val name: String = "",
    val iconType: String = "default",
    val iconValue: String = "",
    val iconColor: String? = null,
)

data class SidebarListSectionDto(
    val id: String = "",
    val enabled: Boolean = false,
    val sortOrder: Int = 0,
    val title: String = "",
    val items: List<SidebarMenuItemDto> = emptyList(),
)

internal const val SIDEBAR_GRID_COLUMNS = 4

data class SidebarGridSectionDto(
    val enabled: Boolean = false,
    val position: String = "top",
    val items: List<SidebarMenuItemDto> = emptyList(),
    val columns: Int = SIDEBAR_GRID_COLUMNS,
)

data class SidebarMenuItemDto(
    val id: String = "",
    val sortOrder: Int = 0,
    val name: String = "",
    val iconType: String = "none",
    val iconValue: String = "",
    val iconColor: String? = null,
    val badgeType: String = "none",
    val badgeRule: SidebarBadgeRuleDto = SidebarBadgeRuleDto(),
    val subtitleText: String = "",
    val badgeVersion: Int = 1,
    val action: PmActionBinding? = null,
)
