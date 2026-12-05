package cn.partialy.pm.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPrefsLayoutModeTest {

    @Test
    fun `合法枚举值精准还原经典与焕新模式`() {
        assertEquals(SettingsPrefs.LayoutMode.Classic, SettingsPrefs.LayoutMode.fromPrefValue(0))
        assertEquals(SettingsPrefs.LayoutMode.Refreshed, SettingsPrefs.LayoutMode.fromPrefValue(1))
    }

    @Test
    fun `未知或越界持久化值默认回退焕新模式`() {
        assertEquals(SettingsPrefs.LayoutMode.Refreshed, SettingsPrefs.LayoutMode.fromPrefValue(-1))
        assertEquals(SettingsPrefs.LayoutMode.Refreshed, SettingsPrefs.LayoutMode.fromPrefValue(99))
    }
}
