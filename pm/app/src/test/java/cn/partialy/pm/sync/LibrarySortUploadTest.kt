package cn.partialy.pm.sync

import cn.partialy.pm.librarysort.LibrarySort
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.model.SyncChangeInput
import cn.partialy.pm.model.SyncPushResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortUploadTest {
    @Test fun chunkedUploadOnlyConfirmsFinalRequest() = runBlocking {
        val keys = (1..2001).map { "wy:$it" }
        val change = SyncChangeInput("op", "library_sort", "favorites", "upsert",
            mapOf("mode" to "manual", "orderedKeys" to keys), baseVersion = 3)
        val sent = mutableListOf<SyncChangeInput>()
        val result = pushWithSortParts(listOf(change)) { batch ->
            sent.add(batch.single())
            SyncPushResult(sent.size.toLong(), 0, 0)
        }
        assertEquals(4L, result.version)
        assertEquals(change.copy(payload = mapOf("mode" to "manual", "partCount" to 3)), sent.last())
        keys.chunked(1000).forEachIndexed { index, part ->
            assertEquals(change.copy(itemType = "library_sort_part",
                payload = mapOf("index" to index, "orderedKeys" to part)), sent[index])
        }
    }

    @Test fun manualOrderSurvivesAutomaticModesAndMissingTracks() {
        val sort = LibrarySort(SortScope.library(null), LibrarySortMode.MANUAL,
            positions = mapOf("3" to 0, "removed" to 1, "1" to 2))
        val input = listOf("1", "2", "3", "4")
        val titles = mapOf("1" to "B", "2" to "a", "3" to "A", "4" to "C")
        fun sorted(mode: LibrarySortMode) = sort.copy(mode = mode)
            .order(input, { it }, { titles.getValue(it) }, { if (it == "2") "Z" else "A" })
        assertEquals(input, sorted(LibrarySortMode.DEFAULT))
        assertEquals(listOf("3", "2", "1", "4"), sorted(LibrarySortMode.TITLE_ASC))
        assertEquals(listOf("4", "1", "3", "2"), sorted(LibrarySortMode.TITLE_DESC))
        assertEquals(listOf("3", "1", "4", "2"), sorted(LibrarySortMode.ARTIST_ASC))
        assertEquals(listOf("2", "3", "1", "4"), sorted(LibrarySortMode.ARTIST_DESC))
        assertEquals(listOf("3", "1", "2", "4"), sorted(LibrarySortMode.MANUAL))
    }
}
