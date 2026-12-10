package cn.partialy.pm.listening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningCoverTest {
    @Test fun publicCoverOnly() {
        val valid = "https://p1.music.126.net/a.jpg?param=240y240"
        assertEquals(valid, normalizeListeningCover("wy", valid))
        assertNull(normalizeListeningCover("local", "file:///local/a.jpg"))
        assertNull(normalizeListeningCover("kg", "https://imge.kugou.com/a.jpg?token=secret"))
        assertNull(normalizeListeningCover("kg", "https://127.0.0.1/a.jpg"))
    }
}
