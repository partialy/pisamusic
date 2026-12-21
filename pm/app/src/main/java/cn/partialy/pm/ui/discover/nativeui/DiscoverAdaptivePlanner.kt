package cn.partialy.pm.ui.discover.nativeui

import cn.partialy.pm.model.DiscoverModuleIds

/**
 * 发现页平板横屏 1A 智能配对 Bento 排布规划器（纯 Kotlin，不依赖 Android 框架）：
 * - 手机端：严格保持 Admin 下发顺序与单列全宽；
 * - 平板横屏：尊重 Admin 启用的积木集合，同时按视觉高度亲和组将等高卡片拉到同一行（1+1）：
 *   1) 轮播（admin_banner）+ 一起听（listen_together）同高成对；
 *   2) 萤火计划（firefly_top3）+ 听歌足迹（listening_digest）同高成对；
 *   3) 大家正在搜（hot_keywords）+ 常见问题（faq_quick）同高成对；
 * - 若亲和组中仅启用了其中一张，落单卡片自动占满全宽（span=2），绝不与不同高度的卡片硬拼同行。
 */
internal object DiscoverAdaptivePlanner {

    data class BlockPlacement(
        val spanSize: Int,
        val columnIndex: Int,
        val isPaired: Boolean,
    )

    data class PlanResult(
        val items: List<DiscoverBlockItem>,
        val placements: List<BlockPlacement>,
    )

    /** 高度亲和配对表：key -> 搭档 ID；成对展示时优先保持 canonicalPairOrder 的左右顺序。 */
    private val AFFINITY_PAIRS: List<Pair<String, String>> = listOf(
        DiscoverModuleIds.ADMIN_BANNER to DiscoverModuleIds.LISTEN_TOGETHER,
        DiscoverModuleIds.FIREFLY_TOP3 to DiscoverModuleIds.LISTENING_DIGEST,
        DiscoverModuleIds.HOT_KEYWORDS to DiscoverModuleIds.FAQ_QUICK,
    )

    private val PARTNER_MAP: Map<String, String> = buildMap {
        AFFINITY_PAIRS.forEach { (left, right) ->
            put(left, right)
            put(right, left)
        }
    }

    private val CANONICAL_LEFT_IDS: Set<String> = AFFINITY_PAIRS.mapTo(HashSet()) { it.first }

    fun isPairable(item: DiscoverBlockItem): Boolean = item.stableId in PARTNER_MAP

    fun plan(
        blocks: List<DiscoverBlockItem>,
        tabletWideMode: Boolean,
    ): PlanResult {
        if (blocks.isEmpty()) return PlanResult(emptyList(), emptyList())
        if (!tabletWideMode) {
            return PlanResult(
                items = blocks,
                placements = List(blocks.size) {
                    BlockPlacement(spanSize = 2, columnIndex = 0, isPaired = false)
                },
            )
        }

        val byId = LinkedHashMap<String, DiscoverBlockItem>(blocks.size)
        blocks.forEach { byId[it.stableId] = it }

        val consumed = HashSet<String>(blocks.size)
        val orderedItems = ArrayList<DiscoverBlockItem>(blocks.size)
        val placements = ArrayList<BlockPlacement>(blocks.size)

        for (block in blocks) {
            val id = block.stableId
            if (!consumed.add(id)) continue

            val partnerId = PARTNER_MAP[id]
            val partner = if (partnerId != null && partnerId !in consumed) byId[partnerId] else null
            if (partner != null) {
                consumed.add(partner.stableId)
                val (leftItem, rightItem) = if (id in CANONICAL_LEFT_IDS) {
                    block to partner
                } else {
                    partner to block
                }
                orderedItems.add(leftItem)
                placements.add(BlockPlacement(spanSize = 1, columnIndex = 0, isPaired = true))
                orderedItems.add(rightItem)
                placements.add(BlockPlacement(spanSize = 1, columnIndex = 1, isPaired = true))
            } else {
                orderedItems.add(block)
                placements.add(BlockPlacement(spanSize = 2, columnIndex = 0, isPaired = false))
            }
        }
        return PlanResult(items = orderedItems, placements = placements)
    }

    fun resolvePlacements(
        blocks: List<DiscoverBlockItem>,
        tabletWideMode: Boolean,
    ): List<BlockPlacement> = plan(blocks, tabletWideMode).placements
}
