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

    @Test
    fun `启动页配色枚举精准还原并默认回退晴空蓝`() {
        assertEquals(SettingsPrefs.SplashColorScheme.Sky, SettingsPrefs.SplashColorScheme.fromPrefValue(0))
        assertEquals(SettingsPrefs.SplashColorScheme.Violet, SettingsPrefs.SplashColorScheme.fromPrefValue(1))
        assertEquals(SettingsPrefs.SplashColorScheme.Emerald, SettingsPrefs.SplashColorScheme.fromPrefValue(2))
        assertEquals(SettingsPrefs.SplashColorScheme.Rose, SettingsPrefs.SplashColorScheme.fromPrefValue(3))
        assertEquals(SettingsPrefs.SplashColorScheme.Sky, SettingsPrefs.SplashColorScheme.fromPrefValue(-1))
        assertEquals(SettingsPrefs.SplashColorScheme.Sky, SettingsPrefs.SplashColorScheme.fromPrefValue(99))
    }
}
