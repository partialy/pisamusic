package cn.partialy.pm.ui.search

import cn.partialy.pm.model.HotSearchInfo
import kotlin.random.Random

/** 搜索发现页展示项（源自 KG `search/hot`，仅保留关键词与可选推荐理由）。 */
data class SearchHotItem(
    val keyword: String,
    val reason: String = "",
)

data class SearchDiscoverySample(
    val guessItems: List<SearchHotItem>,
    val hotRankItems: List<SearchHotItem>,
)

/**
 * 发现态「猜你喜欢（6 条）」与「大家都在搜（15 条）」的去重展平与随机抽样策略。
 */
internal object SearchDiscoverySampler {
    const val GUESS_COUNT = 6
    const val HOT_RANK_COUNT = 15

    /** 将热搜分组展平为按关键词去重的候选池；重复词优先保留非空 reason。 */
    fun flattenPool(list: List<HotSearchInfo>): List<SearchHotItem> {
        val byKeyword = LinkedHashMap<String, SearchHotItem>()
        list.forEach { group ->
            group.keywords.forEach { entry ->
                val kw = entry.keyword.trim()
                if (kw.isEmpty()) return@forEach
                val reason = entry.reason.trim()
                val existing = byKeyword[kw]
                if (existing == null || (existing.reason.isEmpty() && reason.isNotEmpty())) {
                    byKeyword[kw] = SearchHotItem(keyword = kw, reason = reason)
                }
            }
        }
        return byKeyword.values.toList()
    }

    /** 首次拉取后随机抽取 6 条「猜你喜欢」与 15 条「大家都在搜」，候选充足时两组互不重复。 */
    fun sampleInitial(
        pool: List<SearchHotItem>,
        random: Random = Random.Default,
    ): SearchDiscoverySample {
        if (pool.isEmpty()) return SearchDiscoverySample(emptyList(), emptyList())
        val shuffled = pool.shuffled(random)
        val guess = shuffled.take(GUESS_COUNT)
        val remaining = shuffled.drop(guess.size)
        val hotRank = if (remaining.size >= HOT_RANK_COUNT) {
            remaining.take(HOT_RANK_COUNT)
        } else {
            val need = HOT_RANK_COUNT - remaining.size
            remaining + guess.shuffled(random).take(need)
        }
        return SearchDiscoverySample(
            guessItems = guess,
            hotRankItems = hotRank.take(HOT_RANK_COUNT),
        )
    }

    /**
     * 点击「换一批」仅刷新「猜你喜欢」6 条，保持「大家都在搜」不变：
     * 1. 优先从既不在大家都在搜、也不在上一批猜你喜欢的候选中随机抽；
     * 2. 不足时依次从「不在大家都在搜」的候选、以及全池中补足，确保返回不重复的最多 6 条。
     */
    fun refreshGuess(
        pool: List<SearchHotItem>,
        currentGuess: List<SearchHotItem>,
        hotRankItems: List<SearchHotItem>,
        random: Random = Random.Default,
    ): List<SearchHotItem> {
        if (pool.isEmpty()) return emptyList()
        val hotSet = hotRankItems.mapTo(HashSet()) { it.keyword }
        val currentSet = currentGuess.mapTo(HashSet()) { it.keyword }

        val result = ArrayList<SearchHotItem>(GUESS_COUNT)
        val picked = HashSet<String>(GUESS_COUNT)

        fun takeFrom(candidates: List<SearchHotItem>) {
            if (result.size >= GUESS_COUNT || candidates.isEmpty()) return
            for (item in candidates.shuffled(random)) {
                if (picked.add(item.keyword)) {
                    result.add(item)
                    if (result.size >= GUESS_COUNT) break
                }
            }
        }

        takeFrom(pool.filter { it.keyword !in hotSet && it.keyword !in currentSet })
        takeFrom(pool.filter { it.keyword !in hotSet && it.keyword !in picked })
        takeFrom(pool.filter { it.keyword !in picked })
        return result
    }
}
