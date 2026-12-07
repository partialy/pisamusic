package cn.partialy.pm.player.queue

import cn.partialy.pm.player.history.safeQueueCover
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueHistorySnapshotTest {
    @Test fun coverDoesNotRetainQueryOrFragment() {
        assertEquals("https://example.com/cover.jpg", safeQueueCover("https://example.com/cover.jpg?token=abc#fragment"))
    }
}
