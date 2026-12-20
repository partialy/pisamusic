package cn.partialy.pm.lyric

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QQLyricXmlTest {
    @Test
    fun multilineQrcProvidesPlaybackAndMatchLyrics() {
        val original = wrap("[ti:测试]\r\n[1000,500]第一(1000,250)句(1250,250)\n[2000,500]你 &amp; (2000,250)我(2250,250)")
        val roman = wrap("[1000,500]di yi ju(1000,500)\r[2000,500]ni he wo(2000,500)")
        val translation = wrap("[00:01.000]First line&#10;[00:02.000]You and me")
        val raw = requireNotNull(QQLyricParser.structured("qrc", original, roman, translation))

        assertEquals(LyricFormat.YRC, raw.format)
        val playback = LyricParser.parseContent(raw)
        assertTrue(playback.hasWordTiming)
        assertEquals(listOf(1000L, 2000L), playback.lines.map { it.startTime })
        assertEquals(listOf("第一句", "你 & 我"), playback.lines.map { it.lineText })
        assertEquals(listOf("di yi ju", "ni he wo"), playback.lines.map { it.romanText })
        assertEquals(listOf("First line", "You and me"), playback.lines.map { it.translatedText })
        assertEquals(playback.lines, requireNotNull(validMatch(raw)).lines)
    }

    @Test
    fun singleQuotedLineLyricsPreserveLiteralAndReferencedNewlines() {
        val xml = """
            <?xml version="1.0"?>
            <QrcInfos>
                <!-- <Lyric_1 LyricContent="ignored"> -->
                <![CDATA[<Lyric_1 LyricContent="ignored">]]>
                <Lyric_1 Notes="fake LyricContent='ignored > text'" lyriccontent = '[00:01.00]第一句
            [00:02.00]第二句&#10;[00:03.00]第三句'/>
            </QrcInfos>
        """.trimIndent()

        val raw = requireNotNull(QQLyricParser.structured("lrc", xml, null, null))
        assertEquals(LyricFormat.LRC, raw.format)
        assertEquals(listOf("第一句", "第二句", "第三句"), LyricParser.parseContent(raw).lines.map { it.lineText })
        assertNotNull(validMatch(raw))
    }

    private fun wrap(value: String): String =
        """<QrcInfos><LyricInfo><Lyric_1 LyricContent="$value"/></LyricInfo></QrcInfos>"""
}
