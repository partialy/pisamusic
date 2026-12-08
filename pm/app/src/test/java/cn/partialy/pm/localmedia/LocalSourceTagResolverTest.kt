package cn.partialy.pm.localmedia

import cn.partialy.pm.model.SongType
import org.junit.Assert.*
import org.junit.Test

class LocalSourceTagResolverTest {
    @Test fun parsesSourceAndKeepsId() {
        val tag = LocalSourceTag.parse("qq:AbC:123", 1, "signature")
        assertEquals(LocalSourceTagState.PRESENT, tag.state)
        assertEquals(SongType.QQ, tag.source)
        assertEquals("AbC:123", tag.songId)
        assertEquals("signature", tag.signature)
    }

    @Test fun invalidIsNotAbsent() {
        assertEquals(LocalSourceTagState.ABSENT, LocalSourceTag.parse(null).state)
        for (value in listOf("", "kg", "kg:", "unknown:1", "local:1", "kg:a\u0000b")) {
            assertEquals(value, LocalSourceTagState.INVALID, LocalSourceTag.parse(value).state)
        }
    }
}
