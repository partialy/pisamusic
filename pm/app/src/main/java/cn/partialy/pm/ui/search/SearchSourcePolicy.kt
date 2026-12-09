package cn.partialy.pm.ui.search

import cn.partialy.pm.network.search.SearchSource

/**
 * 搜索音源初始化与运行时刷新回退策略。
 */
internal object SearchSourcePolicy {

    /**
     * 按持久化音源名称解析可用音源：
     * 1. 若持久化音源存在于当前可用列表，直接选中；
     * 2. 否则回退到可用列表首个音源；
     * 3. 可用列表为空时返回 null。
     */
    fun resolveInitial(
        persistedSourceName: String?,
        availableSources: List<SearchSource>,
    ): SearchSource? {
        if (availableSources.isEmpty()) return null
        val persisted = parseSource(persistedSourceName)
        if (persisted != null && persisted in availableSources) {
            return persisted
        }
        return availableSources.first()
    }

    /**
     * 运行时配置刷新时解析目标音源：
     * - 若用户本次会话未手动切换且无外部临时指定，且持久化音源变为可用，则自动恢复持久化音源；
     * - 否则若当前音源仍可用则保持不变；
     * - 否则回退到持久化或首个可用音源。
     */
    fun resolveOnRefresh(
        current: SearchSource?,
        persistedSourceName: String?,
        availableSources: List<SearchSource>,
        userChangedInSession: Boolean,
        transientOverrideInSession: Boolean,
    ): SearchSource? {
        if (availableSources.isEmpty()) return null
        val persisted = parseSource(persistedSourceName)
        if (!userChangedInSession && !transientOverrideInSession && persisted != null && persisted in availableSources) {
            return persisted
        }
        if (current != null && current in availableSources) {
            return current
        }
        return resolveInitial(persistedSourceName, availableSources)
    }

    fun parseSource(raw: String?): SearchSource? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return SearchSource.entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
    }
}
