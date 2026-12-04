package cn.partialy.pm.ui.search

import cn.partialy.pm.ui.search.adapter.SuggestionsAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHeaderScrollPolicyTest {

    private val density = 3f

    @Test
    fun paradigmOneRemainsTransparentAtTopAndRampsBetween4And20Dp() {
        val atZero = SearchHeaderScrollPolicy.resolveParadigmOne(0f, density)
        val at4dp = SearchHeaderScrollPolicy.resolveParadigmOne(4f * density, density)
        val at12dp = SearchHeaderScrollPolicy.resolveParadigmOne(12f * density, density)
        val at20dp = SearchHeaderScrollPolicy.resolveParadigmOne(20f * density, density)
        val deep = SearchHeaderScrollPolicy.resolveParadigmOne(240f * density, density)

        assertEquals(0f, atZero.glassProgress, 1e-4f)
        assertFalse(atZero.useScrolledFieldStyle)

        assertEquals(0f, at4dp.glassProgress, 1e-4f)
        assertFalse(at4dp.useScrolledFieldStyle)

        assertEquals(0.5f, at12dp.glassProgress, 1e-4f)
        assertTrue(at12dp.useScrolledFieldStyle)

        assertEquals(1f, at20dp.glassProgress, 1e-4f)
        assertTrue(at20dp.useScrolledFieldStyle)

        assertEquals(1f, deep.glassProgress, 1e-4f)
        assertTrue(deep.useScrolledFieldStyle)
    }

    @Test
    fun paradigmTwoTopFeatherRemainsOffAtTopAndRampsBetween4And16Dp() {
        assertEquals(0f, SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(0f, density), 1e-4f)
        assertEquals(0f, SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(4f * density, density), 1e-4f)
        assertEquals(0.5f, SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(10f * density, density), 1e-4f)
        assertEquals(1f, SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(16f * density, density), 1e-4f)
        assertEquals(1f, SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength(100f * density, density), 1e-4f)
    }

    @Test
    fun suggestionHighlightMatchesCaseInsensitivelyWithoutOverlap() {
        assertEquals(
            listOf(0..1),
            SuggestionsAdapter.findHighlightRanges("梁博 出现又离开", "梁博"),
        )
        assertEquals(
            listOf(0..2, 7..9),
            SuggestionsAdapter.findHighlightRanges("EXO vs exo live", "ExO"),
        )
        assertTrue(SuggestionsAdapter.findHighlightRanges("晴天", "   ").isEmpty())
        assertTrue(SuggestionsAdapter.findHighlightRanges("晴天", "梁博").isEmpty())
    }
}
