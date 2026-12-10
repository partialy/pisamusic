package cn.partialy.pm.bluetoothlyric

import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricWord
import org.junit.Assert.*
import org.junit.Test

class BluetoothLyricRulesTest {
    private val device = BluetoothLyricDevice("device-a", "Car", true)
    private val route = BluetoothRouteState(RouteStatus.ROUTE_CONFIRMED, device, setOf(device.address))
    private val enabled = BluetoothLyricConfig(enabled = true)

    @Test fun activationRequiresConfirmedRouteAndExplicitPolicy() {
        assertFalse(BluetoothLyricActivationPolicy.active(enabled.copy(enabled = false), route, setOf(device.address), null))
        assertFalse(BluetoothLyricActivationPolicy.active(enabled, route, emptySet(), null))
        assertTrue(BluetoothLyricActivationPolicy.active(enabled, route, setOf(device.address), null))
        for (status in RouteStatus.entries.filter { it != RouteStatus.ROUTE_CONFIRMED }) {
            assertFalse(BluetoothLyricActivationPolicy.active(enabled, route.copy(status = status), setOf(device.address), null))
        }
        assertTrue(BluetoothLyricActivationPolicy.active(enabled.copy(triggerMode = TriggerMode.AUTO), route, emptySet(), null))
        assertFalse(BluetoothLyricActivationPolicy.active(enabled.copy(triggerMode = TriggerMode.AUTO), route.copy(device = device.copy(car = false)), emptySet(), null))
        assertTrue(BluetoothLyricActivationPolicy.active(enabled.copy(triggerMode = TriggerMode.MANUAL), route, emptySet(), device.address))
        assertFalse(BluetoothLyricActivationPolicy.active(enabled.copy(triggerMode = TriggerMode.MANUAL), route, emptySet(), "device-b"))
    }

    @Test fun defaultsAndProfileOverrideOnlyChangedFields() {
        val defaults = BluetoothLyricConfig()
        assertFalse(defaults.enabled)
        assertEquals(TriggerMode.DEVICE, defaults.triggerMode)
        assertEquals(500L, defaults.minUpdateIntervalMs)
        val invalid = defaults.copy(offsetMs = 9000, minUpdateIntervalMs = 1).normalized()
        assertEquals(3000L, invalid.offsetMs)
        assertEquals(500L, invalid.minUpdateIntervalMs)
        val profile = BluetoothLyricDeviceProfile().withChange(defaults, defaults.copy(offsetMs = -500, displayMode = DisplayMode.ARTIST))
        assertEquals(-500L, profile.applyTo(defaults).offsetMs)
        assertEquals(DisplayMode.ARTIST, profile.applyTo(defaults).displayMode)
        val changed = profile.applyTo(defaults.copy(minUpdateIntervalMs = 1000, dualLineMode = DualLineMode.TRANSLATION, offsetMs = 200))
        assertEquals(1000L, changed.minUpdateIntervalMs)
        assertEquals(DualLineMode.TRANSLATION, changed.dualLineMode)
        assertEquals(-500L, changed.offsetMs)
    }

    private fun content(format: LyricFormat, lines: List<LyricLine>) = LyricContent("", format, "test", lines)
    private fun line(start: Long, end: Long, text: String, translation: String? = null) =
        LyricLine(listOf(LyricWord(start, end, text)), start, end, translation)

    @Test fun timelineBeforeFirstLineGapsAndSeek() {
        val t = BluetoothLyricTimeline.from(content(LyricFormat.KRC, listOf(
            line(2000, 3000, "第一句", "first"),
            line(3500, 5000, "第二句"),
            line(15000, 17000, "第三句"),
        )))
        assertNull(t.at(0, InterludeMode.SONG).line)
        assertNull(t.at(0, InterludeMode.LAST).line)
        assertEquals(2000L, t.at(0, InterludeMode.SONG).boundaryMs)
        assertEquals("第一句", t.at(2000, InterludeMode.SONG).line)
        assertEquals("first", t.at(2000, InterludeMode.SONG).translation)
        assertEquals("第二句", t.at(2000, InterludeMode.SONG).next)
        // 短停顿不闪回歌名，明确长间奏才进入间奏模式。
        assertEquals("第一句", t.at(3200, InterludeMode.SONG).line)
        assertNull(t.at(5000, InterludeMode.SONG).line)
        assertEquals("♪", t.at(9000, InterludeMode.MUSIC).line)
        assertEquals("第二句", t.at(9000, InterludeMode.LAST).line)
        assertEquals(15000L, t.at(9000, InterludeMode.SONG).boundaryMs)
        assertEquals("第三句", t.at(15000, InterludeMode.SONG).line)
        assertNull(t.at(17000, InterludeMode.SONG).line)
        assertEquals("第一句", t.at(2500, InterludeMode.SONG).line)
    }

    @Test fun lrcDoesNotInventInterludeAndNoLyricsNeverSendsSymbol() {
        val lines = LyricParser.parseLrc("[00:02.00]第一句\n[00:20.00]第二句")
        val t = BluetoothLyricTimeline.from(content(LyricFormat.LRC, lines))
        assertEquals("第一句", t.at(19000, InterludeMode.SONG).line)
        assertEquals("第二句", t.at(20000, InterludeMode.SONG).line)
        assertNull(BluetoothLyricTimeline.from(LyricContent.noLyrics()).at(1000, InterludeMode.MUSIC).line)
    }

    @Test fun threeMetadataModesAndTranslationFallback() {
        val f = BluetoothLyricFrame("原句", "下一句", "翻译", 5000)
        fun output(mode: DisplayMode, dual: DualLineMode = DualLineMode.NEXT, frame: BluetoothLyricFrame = f) =
            BluetoothLyricMetadataMapper.output("a", frame, enabled.copy(displayMode = mode, dualLineMode = dual), "歌曲", "歌手")
        assertEquals(BluetoothLyricOutput("a", "原句", "歌曲 · 歌手"), output(DisplayMode.TITLE))
        assertEquals(BluetoothLyricOutput("a", null, "原句"), output(DisplayMode.ARTIST))
        assertEquals(BluetoothLyricOutput("a", "原句", "下一句"), output(DisplayMode.DUAL))
        assertEquals("翻译", output(DisplayMode.DUAL, DualLineMode.TRANSLATION)?.artist)
        assertEquals("下一句", output(DisplayMode.DUAL, DualLineMode.TRANSLATION, f.copy(translation = null))?.artist)
        assertEquals("歌手", output(DisplayMode.DUAL, DualLineMode.TRANSLATION, f.copy(translation = null, next = null))?.artist)
        assertNull(output(DisplayMode.TITLE, frame = f.copy(line = null)))
    }

    @Test fun schedulerAccountsForSpeedAndRateLimit() {
        assertEquals(500L, BluetoothLyricScheduler.delayToBoundary(1000, 2000, 2f))
        assertEquals(2000L, BluetoothLyricScheduler.delayToBoundary(1000, 2000, 0.5f))
        assertNull(BluetoothLyricScheduler.delayToBoundary(1000, 2000, 0f))
        assertNull(BluetoothLyricScheduler.delayToBoundary(1000, null, 1f))
        assertEquals(400L, BluetoothLyricScheduler.remainingInterval(1100, 1000, 500))
        assertEquals(0L, BluetoothLyricScheduler.remainingInterval(2000, 1000, 500))
        assertEquals(0L, BluetoothLyricScheduler.remainingInterval(0, null, 500))
    }
}
