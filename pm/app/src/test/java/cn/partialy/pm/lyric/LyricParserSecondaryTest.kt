package cn.partialy.pm.lyric

import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricParserSecondaryTest {

    @Test
    fun parseKrc_decodesLanguageTracksAndNormalizesEnglishSpaces() {
        val payload = """
            {
              "version": 1,
              "content": [
                {
                  "type": 1,
                  "language": 0,
                  "lyricContent": [
                    ["第一句翻译"],
                    [""],
                    ["第二句翻译"]
                  ]
                },
                {
                  "type": 0,
                  "language": 0,
                  "lyricContent": [
                    ["di", "yi", "ju"],
                    [" "],
                    ["hello", " ", " ", "world"]
                  ]
                }
              ]
            }
        """.trimIndent()
        val encoded = Base64.getEncoder().encodeToString(payload.toByteArray(StandardCharsets.UTF_8))
        val krc = """
            [language:$encoded]
            [1000,1500]<0,500,0>第<500,500,0>一<1000,500,0>句
            [2500,500]
            [3000,2000]<0,1000,0>hel<1000,1000,0>lo
        """.trimIndent()

        val lines = LyricParser.parseKrc(krc)
        assertEquals(2, lines.size)
        assertEquals("第一句翻译", lines[0].translatedText)
        assertEquals("diyiju", lines[0].romanText)
        assertEquals("第二句翻译", lines[1].translatedText)
        assertEquals("hello world", lines[1].romanText)
    }

    @Test
    fun parseContent_alignsWySecondaryWithinToleranceAndSkipsJsonMeta() {
        val yrc = """
            {"t":0,"c":[{"tx":"作曲: Test"}]}
            [1000,2000](1000,1000,0)Line(2000,1000,0)One
            [5000,2000](5000,1000,0)Line(6000,1000,0)Two
            [5000,2000](5000,1000,0)Line(6000,1000,0)TwoDup
        """.trimIndent()
        val tlyric = """
            {"t":0,"c":[{"tx":"翻译: User"}]}
            [00:01.02]第一行精确
            [00:05.30]第二行回退
            [00:05.32]第二行重复
        """.trimIndent()
        val romalrc = """
            [00:01.00]roma one
        """.trimIndent()

        val content = LyricParser.parseContent(
            RawLyric(
                text = yrc,
                format = LyricFormat.YRC,
                source = "network_wy_yrc",
                translatedText = tlyric,
                romanText = romalrc,
            ),
        )

        assertEquals(3, content.lines.size)
        assertEquals("第一行精确", content.lines[0].translatedText)
        assertEquals("roma one", content.lines[0].romanText)
        assertEquals("第二行回退", content.lines[1].translatedText)
        assertEquals("第二行重复", content.lines[2].translatedText)
        assertNull(content.lines[1].romanText)
    }

    @Test
    fun resolveEffectiveSecondaryMode_handlesFallbackAndPreservesExplicitOff() {
        val transOnly = listOf(LyricLine(listOf(LyricWord(0, 1000, "a")), 0, 1000, translatedText = "译"))
        val romaOnly = listOf(LyricLine(listOf(LyricWord(0, 1000, "a")), 0, 1000, romanText = "yin"))

        assertEquals(
            SecondaryLyricMode.TRANSLATION,
            LyricParser.resolveEffectiveSecondaryMode(transOnly, SecondaryLyricMode.ROMANIZATION),
        )
        assertEquals(
            SecondaryLyricMode.ROMANIZATION,
            LyricParser.resolveEffectiveSecondaryMode(romaOnly, SecondaryLyricMode.TRANSLATION),
        )
        assertEquals(
            SecondaryLyricMode.OFF,
            LyricParser.resolveEffectiveSecondaryMode(transOnly, SecondaryLyricMode.OFF),
        )
    }
}
