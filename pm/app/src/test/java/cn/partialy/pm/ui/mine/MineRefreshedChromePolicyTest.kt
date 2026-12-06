package cn.partialy.pm.ui.mine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MineRefreshedChromePolicyTest {

    @Test
    fun `有图模式下未滚动时透明顶栏与白色图标`() {
        val state = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = 0,
            totalScrollRangePx = 900,
            appBarBottomPx = 1140,
            topChromeHeightPx = 240,
            stickyBarHeightPx = 144,
            heroCollapseTriggerPx = 400,
            hasPhoto = true,
            density = 3f,
        )
        assertEquals(0f, state.glassProgress, 0.001f)
        assertTrue(state.usePhotoWhiteIcons)
        assertFalse(state.showMiniTitle)
        assertFalse(state.stickyMerged)
        assertEquals(1140f, state.stickyTranslationYPx, 0.001f)
        assertEquals(240f, state.glassSolidHeightPx, 0.001f)
    }

    @Test
    fun `有图模式滚动过半后图标反色且完全折叠时吸顶融合扩张磨砂高度`() {
        val mid = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = -200,
            totalScrollRangePx = 900,
            appBarBottomPx = 940,
            topChromeHeightPx = 240,
            stickyBarHeightPx = 144,
            heroCollapseTriggerPx = 400,
            hasPhoto = true,
            density = 3f,
        )
        assertEquals(0.5f, mid.glassProgress, 0.001f)
        assertFalse(mid.usePhotoWhiteIcons)
        assertFalse(mid.showMiniTitle)
        assertFalse(mid.stickyMerged)

        val collapsed = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = -900,
            totalScrollRangePx = 900,
            appBarBottomPx = 240,
            topChromeHeightPx = 240,
            stickyBarHeightPx = 144,
            heroCollapseTriggerPx = 400,
            hasPhoto = true,
            density = 3f,
        )
        assertEquals(1f, collapsed.glassProgress, 0.001f)
        assertFalse(collapsed.usePhotoWhiteIcons)
        assertTrue(collapsed.showMiniTitle)
        assertTrue(collapsed.stickyMerged)
        assertEquals(240f, collapsed.stickyTranslationYPx, 0.001f)
        assertEquals(384f, collapsed.glassSolidHeightPx, 0.001f)
    }

    @Test
    fun `无图淡蓝白模式下图标永不反白且滚超4dp渐显磨砂`() {
        val top = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = -6,
            totalScrollRangePx = 700,
            appBarBottomPx = 934,
            topChromeHeightPx = 240,
            stickyBarHeightPx = 144,
            heroCollapseTriggerPx = 300,
            hasPhoto = false,
            density = 3f,
        )
        assertEquals(0f, top.glassProgress, 0.001f)
        assertFalse(top.usePhotoWhiteIcons)

        val scrolled = MineRefreshedChromePolicy.resolve(
            verticalOffsetPx = -120,
            totalScrollRangePx = 700,
            appBarBottomPx = 820,
            topChromeHeightPx = 240,
            stickyBarHeightPx = 144,
            heroCollapseTriggerPx = 300,
            hasPhoto = false,
            density = 3f,
        )
        assertEquals(1f, scrolled.glassProgress, 0.001f)
        assertFalse(scrolled.usePhotoWhiteIcons)
        assertFalse(scrolled.stickyMerged)
    }
}
