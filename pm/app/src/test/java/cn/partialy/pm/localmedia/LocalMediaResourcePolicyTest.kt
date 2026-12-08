package cn.partialy.pm.localmedia

import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.RawLyric
import org.junit.Assert.*
import org.junit.Test

class LocalMediaResourcePolicyTest {
    private val ordinary = RawLyric("[00:01.00]hello\n[00:03.00]world", LyricFormat.LRC, "test")
    private val word = RawLyric("[1000,1000]<0,500,0>你<500,500,0>好", LyricFormat.KRC, "test")
    private val lrc = LyricParser.parseContent(ordinary)
    private val krc = LyricParser.parseContent(word)

    @Test fun missingLyricsAreEligible() {
        assertEquals(LocalMediaLyricNeed.ANY, LocalMediaResourcePolicy.lyricNeed(
            LyricContent.noLyrics(), false, false, true, true, false))
    }

    @Test fun ordinaryLyricsCanUpgradeWithoutReplacingThemWithOrdinaryLyrics() {
        assertTrue(lrc.hasLyrics)
        assertFalse(lrc.hasWordTiming)
        assertEquals(LocalMediaLyricNeed.WORD, LocalMediaResourcePolicy.lyricNeed(
            lrc, false, false, true, true, false))
        assertFalse(LocalMediaResourcePolicy.validLyric(ordinary, LocalMediaLyricNeed.WORD, 10000))
        assertTrue(LocalMediaResourcePolicy.validLyric(word, LocalMediaLyricNeed.WORD, 10000))
    }

    @Test fun localWordTimingAndManualMatchesAreProtected() {
        assertTrue(krc.hasWordTiming)
        assertEquals(LocalMediaLyricNeed.NONE, LocalMediaResourcePolicy.lyricNeed(
            krc, false, false, true, true, true))
        assertEquals(LocalMediaLyricNeed.NONE, LocalMediaResourcePolicy.lyricNeed(
            lrc, true, false, true, true, true))
        assertEquals(LocalMediaLyricNeed.WORD, LocalMediaResourcePolicy.lyricNeed(
            krc, false, true, true, true, true))
    }

    @Test fun ordinaryLocalLyricsAreKeptWhenWordUpgradeDisabled() {
        assertEquals(LocalMediaLyricNeed.NONE, LocalMediaResourcePolicy.lyricNeed(
            lrc, false, false, true, false, true))
        assertEquals(LocalMediaLyricNeed.ANY, LocalMediaResourcePolicy.lyricNeed(
            lrc, false, true, true, false, true))
    }

    @Test fun rejectsInvalidOrWrongTimeline() {
        assertFalse(LocalMediaResourcePolicy.validLyric(
            RawLyric("[05:00.00]wrong", LyricFormat.LRC, "test"),
            LocalMediaLyricNeed.ANY, 60000))
        assertFalse(LocalMediaResourcePolicy.validLyric(
            RawLyric("error", LyricFormat.LRC, "test"), LocalMediaLyricNeed.ANY, 60000))
        assertTrue(LocalMediaResourcePolicy.validLyric(ordinary, LocalMediaLyricNeed.ANY, 60000))
    }
}
