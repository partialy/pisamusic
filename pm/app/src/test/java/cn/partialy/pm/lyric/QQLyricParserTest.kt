package cn.partialy.pm.lyric

import org.junit.Assert.*
import org.junit.Test

class QQLyricParserTest {
    @Test fun independentTracksAndAbsoluteWordTimes() {
        val raw = QQLyricParser.structured("qrc",
            "[10000,1500]?(10000,500)? (live)(10500,1000)\n[12000,500]?(12000,500)",
            "[10000,1500]ni(10000,500) hao(10500,1000)",
            "[00:10.000]Hello")!!
        val lines = LyricParser.parseContent(raw).lines
        assertEquals(LyricFormat.YRC, raw.format)
        assertEquals(2, lines.size)
        assertEquals("?? (live)", lines[0].lineText)
        assertEquals(10500L, lines[0].words[1].startTime)
        assertEquals(11500L, lines[0].words[1].endTime)
        assertEquals("ni hao", lines[0].romanText)
        assertEquals("Hello", lines[0].translatedText)
        assertNull(lines[1].romanText)
        assertEquals("[00:10.000]?? (live)\n[00:12.000]?", QQLyricParser.toLrc(lines))
    }
    @Test fun legacyKeepsPrimaryOnly() {
        val raw=QQLyricParser.legacy("[00:30.91]?[00:31.10]?[00:31.35]\n[00:30.91]a [00:31.10]b [00:31.35]\n[00:35.000]???")!!
        val lines=LyricParser.parseContent(raw).lines
        assertEquals(2,lines.size)
        assertEquals("??",lines[0].lineText)
        assertEquals(31100L,lines[0].words[1].startTime)
        assertEquals(31350L,lines[0].endTime)
        assertNull(lines[0].romanText)
    }
    @Test fun plainAndInvalid() {
        assertEquals(LyricFormat.LRC,QQLyricParser.structured("lrc","[00:01.00]word","","")!!.format)
        assertNull(QQLyricParser.structured("bad","[00:01.00]word","",""))
        assertNull(QQLyricParser.structured("qrc","[ti:metadata]","",""))
    }
}
