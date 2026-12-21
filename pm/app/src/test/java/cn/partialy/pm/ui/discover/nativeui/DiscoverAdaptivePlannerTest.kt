package cn.partialy.pm.ui.discover.nativeui

import cn.partialy.pm.model.DiscoverBannerConfigDto
import cn.partialy.pm.model.DiscoverBannerItemDto
import cn.partialy.pm.model.DiscoverFaqDto
import cn.partialy.pm.model.DiscoverModuleIds
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.ui.search.SearchHotItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverAdaptivePlannerTest {

    private fun sampleNotice() = DiscoverBlockItem.NoticeStrip(
        listOf(DiscoverNoticeDto(id = "n1", title = "公告")),
    )

    private fun sampleBanner() = DiscoverBlockItem.AdminBanner(
        DiscoverBannerConfigDto(items = listOf(DiscoverBannerItemDto(id = "b1", title = "轮播"))),
    )

    private fun sampleFirefly() = DiscoverBlockItem.FireflyTop3(loggedIn = true, leaderboard = null)

    private fun sampleListening() = DiscoverBlockItem.ListeningDigest(
        loggedIn = true,
        summary = null,
        tracks = emptyList(),
    )

    private fun sampleService() = DiscoverBlockItem.ServiceGrid(
        entries = listOf(DiscoverServiceEntryDto(id = "e1", title = "下载管理")),
        badgeRefreshEpoch = 0L,
    )

    private fun sampleHot() = DiscoverBlockItem.HotKeywords(
        listOf(SearchHotItem(keyword = "周杰伦", reason = "热搜")),
    )

    private fun sampleNewSongs() = DiscoverBlockItem.NewSongs(
        songs = emptyList(),
        selectedSource = "all",
    )

    private fun sampleFaq() = DiscoverBlockItem.FaqQuick(
        faqs = listOf(DiscoverFaqDto(id = "f1", question = "Q", answer = "A")),
        expandedFaqId = null,
        moreAction = null,
    )

    @Test
    fun phoneModeKeepsOriginalOrderAndFullWidthSpan() {
        val blocks = listOf(
            sampleNotice(),
            sampleBanner(),
            sampleFirefly(),
            sampleListening(),
            DiscoverBlockItem.ListenTogether,
            sampleService(),
            sampleHot(),
            sampleNewSongs(),
            sampleFaq(),
        )
        val plan = DiscoverAdaptivePlanner.plan(blocks, tabletWideMode = false)
        assertEquals(blocks.map { it.stableId }, plan.items.map { it.stableId })
        assertTrue(plan.placements.all { it.spanSize == 2 && !it.isPaired && it.columnIndex == 0 })
    }

    @Test
    fun tabletModePairsHeightMatchedAffinityGroups() {
        // 默认 9 块顺序下：Banner+一起听同行、萤火+听歌足迹同行、热搜+常见问题同行，通栏块全宽
        val blocks = listOf(
            sampleNotice(),
            sampleBanner(),
            sampleFirefly(),
            sampleListening(),
            DiscoverBlockItem.ListenTogether,
            sampleService(),
            sampleHot(),
            sampleNewSongs(),
            sampleFaq(),
        )
        val plan = DiscoverAdaptivePlanner.plan(blocks, tabletWideMode = true)
        assertEquals(
            listOf(
                DiscoverModuleIds.NOTICE_STRIP,
                DiscoverModuleIds.ADMIN_BANNER,
                DiscoverModuleIds.LISTEN_TOGETHER,
                DiscoverModuleIds.FIREFLY_TOP3,
                DiscoverModuleIds.LISTENING_DIGEST,
                DiscoverModuleIds.SERVICE_GRID,
                DiscoverModuleIds.HOT_KEYWORDS,
                DiscoverModuleIds.FAQ_QUICK,
                DiscoverModuleIds.NEW_SONGS,
            ),
            plan.items.map { it.stableId },
        )
        assertEquals(listOf(2, 1, 1, 1, 1, 2, 1, 1, 2), plan.placements.map { it.spanSize })
        assertEquals(listOf(0, 0, 1, 0, 1, 0, 0, 1, 0), plan.placements.map { it.columnIndex })
        assertEquals(listOf(false, true, true, true, true, false, true, true, false), plan.placements.map { it.isPaired })
    }

    @Test
    fun tabletModeExpandsUnmatchedCardToFullWidthWhenPartnerDisabled() {
        // 关闭「一起听」与「听歌足迹」后，Banner 与萤火计划各自拉满全宽，不把不同高度卡片硬拼同行
        val blocks = listOf(
            sampleNotice(),
            sampleBanner(),
            sampleFirefly(),
            sampleService(),
            sampleHot(),
            sampleFaq(),
        )
        val plan = DiscoverAdaptivePlanner.plan(blocks, tabletWideMode = true)
        assertEquals(listOf(2, 2, 2, 2, 1, 1), plan.placements.map { it.spanSize })
        assertFalse(plan.placements[1].isPaired)
        assertFalse(plan.placements[2].isPaired)
        assertTrue(plan.placements[4].isPaired && plan.placements[5].isPaired)
    }

    @Test
    fun tabletModeKeepsCanonicalLeftRightOrderEvenIfPartnerComesFirst() {
        val blocks = listOf(
            DiscoverBlockItem.ListenTogether,
            sampleBanner(),
            sampleListening(),
            sampleFirefly(),
        )
        val plan = DiscoverAdaptivePlanner.plan(blocks, tabletWideMode = true)
        assertEquals(
            listOf(
                DiscoverModuleIds.ADMIN_BANNER,
                DiscoverModuleIds.LISTEN_TOGETHER,
                DiscoverModuleIds.FIREFLY_TOP3,
                DiscoverModuleIds.LISTENING_DIGEST,
            ),
            plan.items.map { it.stableId },
        )
        assertEquals(listOf(1, 1, 1, 1), plan.placements.map { it.spanSize })
    }
}
