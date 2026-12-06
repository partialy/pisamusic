package cn.partialy.pm.ui.local

import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.utils.localdata.readLocalSongPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSongPageTest {
    @Test
    fun firstPageReadsOnlyThirtyPlusLookaheadAndAppendsInOrder() {
        val source = (1..75).map { "id-$it" to it }
        val reads = mutableListOf<Pair<Int, Int>>()
        val read = { offset: Int, limit: Int ->
            reads.add(offset to limit)
            source.drop(offset).take(limit)
        }

        val first = readLocalSongPage(30, 0, emptySet(), read)
        assertEquals(listOf(0 to 31), reads)
        assertEquals((1..30).toList(), first.items)
        val second = readLocalSongPage(30, requireNotNull(first.nextOffset), first.identities, read)
        val third = readLocalSongPage(30, requireNotNull(second.nextOffset), second.identities, read)

        assertEquals((1..75).toList(), first.items + second.items + third.items)
        assertNull(third.nextOffset)
    }

    @Test
    fun skipsAliasesAcrossPagesAndDoesNotCreateAnEmptyTrailingPage() {
        val source = listOf("a" to 1, "a" to 2, "b" to 3, "a" to 4, "c" to 5, "c" to 6, "d" to 7, "b" to 8)
        val read = { offset: Int, limit: Int -> source.drop(offset).take(limit) }
        val first = readLocalSongPage(2, 0, emptySet(), read)
        val second = readLocalSongPage(2, requireNotNull(first.nextOffset), first.identities, read)

        assertEquals(listOf(1, 3), first.items)
        assertEquals(listOf(5, 7), second.items)
        assertNull(second.nextOffset)
    }

    @Test
    fun prefetchRunsNearTheEndOfAnExistingPage() {
        assertFalse(SongListPaging.shouldLoadMore(-1, 30))
        assertFalse(SongListPaging.shouldLoadMore(18, 30))
        assertTrue(SongListPaging.shouldLoadMore(19, 30))
        assertFalse(SongListPaging.shouldLoadMore(19, 60))
    }
}
