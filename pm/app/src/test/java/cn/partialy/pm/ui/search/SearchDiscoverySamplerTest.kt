package cn.partialy.pm.ui.search

import cn.partialy.pm.R
import cn.partialy.pm.model.HotSearchInfo
import cn.partialy.pm.model.SearchKeyword
import cn.partialy.pm.ui.search.adapter.SearchRecommendAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SearchDiscoverySamplerTest {

    private fun kw(keyword: String, reason: String = ""): SearchKeyword = SearchKeyword(
        reason = reason,
        json_url = "",
        jumpurl = "",
        keyword = keyword,
        is_cover_word = 0,
        type = 0,
        icon = 0,
    )

    @Test
    fun flattenPoolDeduplicatesTrimsAndPrefersNonEmptyReason() {
        val raw = listOf(
            HotSearchInfo(
                name = "热搜榜",
                keywords = listOf(
                    kw("  梁博  ", ""),
                    kw("   ", "空词应忽略"),
                    kw("晴天", "周杰伦经典"),
                ),
            ),
            HotSearchInfo(
                name = "飙升榜",
                keywords = listOf(
                    kw("梁博", "现场封神"),
                    kw("晴天", ""),
                    kw("日落大道", ""),
                ),
            ),
        )

        val pool = SearchDiscoverySampler.flattenPool(raw)
        assertEquals(3, pool.size)
        assertEquals(SearchHotItem("梁博", "现场封神"), pool[0])
        assertEquals(SearchHotItem("晴天", "周杰伦经典"), pool[1])
        assertEquals(SearchHotItem("日落大道", ""), pool[2])
    }

    @Test
    fun sampleInitialSplitsSixGuessAndFifteenHotRankWithoutOverlapWhenPoolSufficient() {
        val pool = (1..30).map { SearchHotItem("热词$it", if (it % 2 == 0) "理由$it" else "") }

        val sample = SearchDiscoverySampler.sampleInitial(pool, Random(42))

        assertEquals(SearchDiscoverySampler.GUESS_COUNT, sample.guessItems.size)
        assertEquals(SearchDiscoverySampler.HOT_RANK_COUNT, sample.hotRankItems.size)

        val guessKeys = sample.guessItems.mapTo(HashSet()) { it.keyword }
        val rankKeys = sample.hotRankItems.mapTo(HashSet()) { it.keyword }
        assertEquals(6, guessKeys.size)
        assertEquals(15, rankKeys.size)
        assertTrue(guessKeys.intersect(rankKeys).isEmpty())
    }

    @Test
    fun sampleInitialHandlesSmallPoolGracefully() {
        val pool = (1..10).map { SearchHotItem("热词$it") }

        val sample = SearchDiscoverySampler.sampleInitial(pool, Random(7))

        assertEquals(6, sample.guessItems.size)
        assertEquals(10, sample.hotRankItems.size)
        assertEquals(10, sample.hotRankItems.map { it.keyword }.distinct().size)
    }

    @Test
    fun refreshGuessAvoidsHotRankAndPreviousBatchWhenEnoughCandidatesExist() {
        val pool = (1..30).map { SearchHotItem("热词$it") }
        val initial = SearchDiscoverySampler.sampleInitial(pool, Random(100))

        val refreshed = SearchDiscoverySampler.refreshGuess(
            pool = pool,
            currentGuess = initial.guessItems,
            hotRankItems = initial.hotRankItems,
            random = Random(200),
        )

        assertEquals(6, refreshed.size)
        val refreshedKeys = refreshed.mapTo(HashSet()) { it.keyword }
        val previousGuessKeys = initial.guessItems.mapTo(HashSet()) { it.keyword }
        val hotRankKeys = initial.hotRankItems.mapTo(HashSet()) { it.keyword }

        assertEquals(6, refreshedKeys.size)
        assertTrue(refreshedKeys.intersect(hotRankKeys).isEmpty())
        assertTrue(refreshedKeys.intersect(previousGuessKeys).isEmpty())
    }

    @Test
    fun recommendSlotBackgroundsFollowFourColorsAndTwoNeutrals() {
        assertEquals(R.drawable.bg_search_guess_rose, SearchRecommendAdapter.backgroundForSlot(0))
        assertEquals(R.drawable.bg_search_guess_sky, SearchRecommendAdapter.backgroundForSlot(1))
        assertEquals(R.drawable.bg_search_guess_violet, SearchRecommendAdapter.backgroundForSlot(2))
        assertEquals(R.drawable.bg_search_guess_emerald, SearchRecommendAdapter.backgroundForSlot(3))
        assertEquals(R.drawable.bg_search_guess_neutral, SearchRecommendAdapter.backgroundForSlot(4))
        assertEquals(R.drawable.bg_search_guess_neutral, SearchRecommendAdapter.backgroundForSlot(5))
        assertEquals(R.drawable.bg_search_guess_neutral, SearchRecommendAdapter.backgroundForSlot(99))
    }
}
