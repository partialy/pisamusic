package cn.partialy.pm.ui.home

import cn.partialy.pm.ui.home.viewModels.PlaylistParentTagUi

/** 所有分类页 5 大语义色系（与 UI_DESIGN_SPEC.md §2.3 固定业务语义对齐）。 */
enum class PlaylistCategoryTone {
    SKY,
    VIOLET,
    EMERALD,
    ROSE,
    AMBER,
}

/**
 * 「所有分类」页纯计算策略：语义色分配、搜索过滤、总数统计、滚动位置与锚点胶囊联动。
 */
internal object PlaylistCategoryExplorePolicy {

    private val ORDERED_TONES = PlaylistCategoryTone.entries

    /** 按分组名称优先绑定对应语义色；未命中关键词时按索引 5 色循环。 */
    fun resolveTone(parentName: String, index: Int): PlaylistCategoryTone {
        val name = parentName.trim()
        return when {
            name.contains("语") || name.contains("国语") || name.contains("欧美") -> PlaylistCategoryTone.SKY
            name.contains("风") || name.contains("流派") || name.contains("曲风") -> PlaylistCategoryTone.VIOLET
            name.contains("场") || name.contains("景") || name.contains("生活") -> PlaylistCategoryTone.EMERALD
            name.contains("心") || name.contains("情") -> PlaylistCategoryTone.ROSE
            name.contains("主") || name.contains("题") || name.contains("年代") || name.contains("特色") -> PlaylistCategoryTone.AMBER
            else -> ORDERED_TONES[Math.floorMod(index, ORDERED_TONES.size)]
        }
    }

    /** 过滤空分组并按关键词检索（父分组名命中则保留整组，子标签名不区分大小写包含匹配）。 */
    fun filterSections(
        sections: List<PlaylistParentTagUi>,
        rawQuery: String,
    ): List<PlaylistParentTagUi> {
        val nonEmpty = sections.filter { it.children.isNotEmpty() }
        val query = rawQuery.trim()
        if (query.isEmpty()) return nonEmpty

        return nonEmpty.mapNotNull { parent ->
            if (parent.name.contains(query, ignoreCase = true)) {
                parent
            } else {
                val matchedChildren = parent.children.filter { it.name.contains(query, ignoreCase = true) }
                if (matchedChildren.isEmpty()) null else parent.copy(children = matchedChildren)
            }
        }
    }

    /** 统计所有非空分组的子分类总项数（用于顶栏「N 项」总数徽标）。 */
    fun totalCategoryCount(sections: List<PlaylistParentTagUi>): Int =
        sections.sumOf { it.children.size }

    /**
     * 根据当前纵向滚动偏移量推导应高亮的分组 ID（与设计稿 `el.offsetTop - 24 <= scrollTop` 规则一致）。
     *
     * @param sectionTops 按展示顺序排列的 `(sectionId, sectionTopPx)` 列表
     * @param scrollY 当前滚动容器纵向偏移
     * @param reachedBottom 是否已滚动到最底部（防止末尾分组不足一屏时无法触发高亮）
     * @param triggerOffsetPx 提前切换阈值像素（默认 24dp）
     */
    fun resolveActiveSectionId(
        sectionTops: List<Pair<Int, Int>>,
        scrollY: Int,
        reachedBottom: Boolean,
        triggerOffsetPx: Int,
    ): Int? {
        if (sectionTops.isEmpty()) return null
        if (reachedBottom) return sectionTops.last().first

        val safeScrollY = scrollY.coerceAtLeast(0)
        val safeOffset = triggerOffsetPx.coerceAtLeast(0)
        var current = sectionTops.first().first
        for ((sectionId, topPx) in sectionTops) {
            if (topPx - safeOffset <= safeScrollY) {
                current = sectionId
            } else {
                break
            }
        }
        return current
    }
}
