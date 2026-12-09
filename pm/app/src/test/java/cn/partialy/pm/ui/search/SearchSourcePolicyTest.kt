package cn.partialy.pm.ui.search

import cn.partialy.pm.network.search.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchSourcePolicyTest {

    private val defaultAvailable = listOf(
        SearchSource.KG,
        SearchSource.WY,
        SearchSource.KW,
        SearchSource.KUWO_MUSIC_SERVICE,
        SearchSource.MIGU,
    )

    @Test
    fun resolveInitialRestoresPersistedSourceWhenAvailable() {
        assertEquals(
            SearchSource.WY,
            SearchSourcePolicy.resolveInitial("WY", defaultAvailable),
        )
        assertEquals(
            SearchSource.KUWO_MUSIC_SERVICE,
            SearchSourcePolicy.resolveInitial("kuwo_music_service", defaultAvailable),
        )
    }

    @Test
    fun resolveInitialFallsBackToFirstAvailableWhenMissingOrDisabled() {
        assertEquals(
            SearchSource.KG,
            SearchSourcePolicy.resolveInitial(null, defaultAvailable),
        )
        assertEquals(
            SearchSource.KG,
            SearchSourcePolicy.resolveInitial("UNKNOWN", defaultAvailable),
        )
        assertEquals(
            SearchSource.KG,
            SearchSourcePolicy.resolveInitial("QQ", defaultAvailable),
        )
        assertNull(SearchSourcePolicy.resolveInitial("WY", emptyList()))
    }

    @Test
    fun resolveOnRefreshRestoresPersistedWhenItBecomesAvailableLater() {
        val resolved = SearchSourcePolicy.resolveOnRefresh(
            current = SearchSource.KG,
            persistedSourceName = "QQ",
            availableSources = listOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ),
            userChangedInSession = false,
            transientOverrideInSession = false,
        )
        assertEquals(SearchSource.QQ, resolved)
    }

    @Test
    fun resolveOnRefreshRespectsUserManualSelectionAndTransientOverride() {
        val afterUserSwitch = SearchSourcePolicy.resolveOnRefresh(
            current = SearchSource.WY,
            persistedSourceName = "QQ",
            availableSources = listOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ),
            userChangedInSession = true,
            transientOverrideInSession = false,
        )
        assertEquals(SearchSource.WY, afterUserSwitch)

        val afterTransientOverride = SearchSourcePolicy.resolveOnRefresh(
            current = SearchSource.MIGU,
            persistedSourceName = "WY",
            availableSources = listOf(SearchSource.KG, SearchSource.WY, SearchSource.MIGU),
            userChangedInSession = false,
            transientOverrideInSession = true,
        )
        assertEquals(SearchSource.MIGU, afterTransientOverride)
    }

    @Test
    fun resolveOnRefreshFallsBackWhenCurrentSourceBecomesUnavailable() {
        val fallbackToPersisted = SearchSourcePolicy.resolveOnRefresh(
            current = SearchSource.MIGU,
            persistedSourceName = "WY",
            availableSources = listOf(SearchSource.KG, SearchSource.WY),
            userChangedInSession = false,
            transientOverrideInSession = true,
        )
        assertEquals(SearchSource.WY, fallbackToPersisted)

        val fallbackToFirst = SearchSourcePolicy.resolveOnRefresh(
            current = SearchSource.MIGU,
            persistedSourceName = "QQ",
            availableSources = listOf(SearchSource.KG, SearchSource.WY),
            userChangedInSession = true,
            transientOverrideInSession = false,
        )
        assertEquals(SearchSource.KG, fallbackToFirst)

        assertNull(
            SearchSourcePolicy.resolveOnRefresh(
                current = SearchSource.KG,
                persistedSourceName = "KG",
                availableSources = emptyList(),
                userChangedInSession = false,
                transientOverrideInSession = false,
            ),
        )
    }

    @Test
    fun parseSourceTrimsAndMatchesCaseInsensitively() {
        assertEquals(SearchSource.MIGU, SearchSourcePolicy.parseSource(" migu "))
        assertNull(SearchSourcePolicy.parseSource("   "))
        assertNull(SearchSourcePolicy.parseSource(null))
    }
}
