package cn.partialy.pm.nfc.playback

import cn.partialy.pm.network.kw.KwSearchItem
import org.junit.Assert.*
import org.junit.Test

class NfcKwMatcherTest {
    @Test fun exactIdOnly() {
        val rows = (1L..21L).map { KwSearchItem(id = it, name = "海阔天空") }
        assertEquals(20L, NfcKwMatcher.find(rows, "20")?.id)
        assertNull(NfcKwMatcher.find(rows, "21"))
        assertNull(NfcKwMatcher.find(rows, "999"))
        assertNull(NfcKwMatcher.find(rows, "020"))
    }

    @Test fun emptySearchDoesNotFallback() {
        assertNull(NfcKwMatcher.find(emptyList(), "5886682"))
    }
}
