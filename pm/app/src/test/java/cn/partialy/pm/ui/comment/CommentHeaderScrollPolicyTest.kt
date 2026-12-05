package cn.partialy.pm.ui.comment

import cn.partialy.pm.utils.SettingsPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentHeaderScrollPolicyTest {

    private val density = 3f
    private val topChromeH = 84f * density
    private val songCardH = 80f * density
    private val stickyBarH = 46f * density

    @Test
    fun restingAtTopProducesTransparentGlassAndUnmergedStickyBar() {
        val state = CommentHeaderScrollPolicy.resolve(
            scrollYPx = 0f,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )

        assertEquals(0f, state.glassProgress, 1e-4f)
        assertEquals(topChromeH, state.glassSolidHeightPx, 1e-4f)
        assertEquals(songCardH, state.stickyBarTranslationYPx, 1e-4f)
        assertEquals(0f, state.titleTransitionProgress, 1e-4f)
    }

    @Test
    fun glassProgressFollowsFingerLinearlyBetween4dpAnd20dp() {
        val at4dp = CommentHeaderScrollPolicy.resolve(
            scrollYPx = 4f * density,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )
        val at12dp = CommentHeaderScrollPolicy.resolve(
            scrollYPx = 12f * density,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )
        val at20dp = CommentHeaderScrollPolicy.resolve(
            scrollYPx = 20f * density,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )

        assertEquals(0f, at4dp.glassProgress, 1e-4f)
        assertEquals(0.5f, at12dp.glassProgress, 1e-4f)
        assertEquals(1f, at20dp.glassProgress, 1e-4f)
        assertEquals(topChromeH, at20dp.glassSolidHeightPx, 1e-4f)
    }

    @Test
    fun stickyMergeSmoothlyExpandsGlassOverLast16dpBeforeDocking() {
        val halfwayGapPx = 8f * density
        val halfway = CommentHeaderScrollPolicy.resolve(
            scrollYPx = songCardH - halfwayGapPx,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )
        val docked = CommentHeaderScrollPolicy.resolve(
            scrollYPx = songCardH,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )
        val deepScrolled = CommentHeaderScrollPolicy.resolve(
            scrollYPx = songCardH + 400f,
            topChromeHeightPx = topChromeH,
            songCardHeightPx = songCardH,
            stickyBarHeightPx = stickyBarH,
            density = density,
        )

        assertEquals(halfwayGapPx, halfway.stickyBarTranslationYPx, 1e-4f)
        assertEquals(topChromeH + stickyBarH * 0.5f, halfway.glassSolidHeightPx, 1e-4f)
        assertTrue(halfway.titleTransitionProgress > 0.5f && halfway.titleTransitionProgress < 1f)

        assertEquals(0f, docked.stickyBarTranslationYPx, 1e-4f)
        assertEquals(topChromeH + stickyBarH, docked.glassSolidHeightPx, 1e-4f)
        assertEquals(1f, docked.glassProgress, 1e-4f)
        assertEquals(1f, docked.titleTransitionProgress, 1e-4f)

        assertEquals(0f, deepScrolled.stickyBarTranslationYPx, 1e-4f)
        assertEquals(topChromeH + stickyBarH, deepScrolled.glassSolidHeightPx, 1e-4f)
    }

    @Test
    fun appearanceFeatherHeightClampsWithin10To40DpRange() {
        assertEquals(10..40, SettingsPrefs.HEADER_FEATHER_DP_RANGE)
        assertEquals(16, SettingsPrefs.DEFAULT_HEADER_FEATHER_DP)
        assertEquals(10, SettingsPrefs.clampHeaderFeatherHeightDp(-5))
        assertEquals(10, SettingsPrefs.clampHeaderFeatherHeightDp(0))
        assertEquals(10, SettingsPrefs.clampHeaderFeatherHeightDp(9))
        assertEquals(16, SettingsPrefs.clampHeaderFeatherHeightDp(16))
        assertEquals(40, SettingsPrefs.clampHeaderFeatherHeightDp(40))
        assertEquals(40, SettingsPrefs.clampHeaderFeatherHeightDp(64))
    }
}
