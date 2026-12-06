package cn.partialy.pm.ui.mine

import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.toCanonicalSource

/**
 * 「我的」焕新版歌单区动态音源提取与筛选纯逻辑（无 Android 依赖，便于单测）。
 */
internal object MineRefreshedPlaylistRules {

    const val SOURCE_ALL = "all"

    private val preferredSourceOrder = listOf(
        "kg",
        "wy",
        "qq",
        "kw",
        "soda",
        "migu",
        "qianqian",
        "fivesing",
        "bilibili",
        "apple",
        "jamendo",
        "joox",
    )

    /** 归一化在线歌单来源键（IMPORT_KG -> kg，IMPORT_WY -> wy）。 */
    fun normalizedOnlineSource(type: CollectedPlaylistType): String? {
        if (type == CollectedPlaylistType.LOCAL) return null
        return type.toCanonicalSource().lowercase()
    }

    /**
     * 提取当前已收藏在线歌单中实际存在的唯一音源列表，按产品常用顺序排列。
     * 只有存在至少 2 种音源时才展示筛选胶囊栏（含「全部」+ 动态音源）。
     */
    fun extractDynamicSources(collectedOnlinePlaylists: List<CollectedPlaylist>): List<String> {
        val present = linkedSetOf<String>()
        for (playlist in collectedOnlinePlaylists) {
            normalizedOnlineSource(playlist.type)?.let { present.add(it) }
        }
        if (present.size < 2) return emptyList()
        val ordered = mutableListOf<String>()
        for (key in preferredSourceOrder) {
            if (present.remove(key)) ordered.add(key)
        }
        ordered.addAll(present.sorted())
        return ordered
    }

    /** 若当前选中的音源在最新动态音源列表中已消失，自动回退为「全部」。 */
    fun coerceSelectedSource(selectedSource: String, dynamicSources: List<String>): String {
        if (selectedSource == SOURCE_ALL) return SOURCE_ALL
        return if (selectedSource in dynamicSources) selectedSource else SOURCE_ALL
    }

    /** 组合来源筛选 + 名称/简介关键词过滤。 */
    fun filterCollectedPlaylists(
        source: List<CollectedPlaylist>,
        selectedSource: String,
        query: String,
    ): List<CollectedPlaylist> {
        val trimmed = query.trim()
        return source.filter { playlist ->
            val srcMatch = selectedSource == SOURCE_ALL ||
                normalizedOnlineSource(playlist.type) == selectedSource
            if (!srcMatch) return@filter false
            if (trimmed.isEmpty()) return@filter true
            playlist.name.contains(trimmed, ignoreCase = true) ||
                playlist.intro.contains(trimmed, ignoreCase = true)
        }
    }
}
