package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.ui.player.lyricstyle.*
import cn.partialy.pm.utils.localdata.AppConfigStore
import cn.partialy.pm.utils.localdata.AppConfigStorage
import cn.partialy.pm.utils.localdata.AppConfigRecord
import org.junit.Assert.*
import org.junit.Test

class StatusBarLyricEffectConfigTest {
    private class Storage : AppConfigStorage {
        val data = mutableMapOf<String, AppConfigRecord>()
        override fun get(key: String) = data[key]
        override fun put(record: AppConfigRecord) { data[record.key] = record }
        override fun delete(key: String) { data.remove(key) }
        override fun listByNamespace(namespace: String) = data.values.filter { it.namespace == namespace }
    }
    private val defaults = StatusBarLyricEffectConfigRepository.DEFAULT
    @Test fun defaultsAndInvalidFps() {
        assertEquals(60, defaults.fps)
        for (raw in listOf(null, "", "{", "{}", """{"fps":144}""", """{"fps":"bad"}""")) {
            assertEquals(60, LyricEffectConfig.fromJson(raw, defaults).fps)
        }
        assertEquals(0, LyricEffectConfig.fromJson("""{"fps":0}""", defaults).fps)
        assertEquals(LyricEffectStyleId.NEON, LyricEffectConfig.fromJson("""{"fps":"bad","style":"neon"}""", defaults).styleId)
        assertEquals(0, LyricEffectConfig.fromJson(null).fps)
    }
    @Test fun migratesLegacyDefaultFpsOnce() {
        val storage = Storage()
        val app = AppConfigStore(storage)
        val status = LyricEffectConfigStore(app, StatusBarLyricEffectConfigRepository.KEY,
            StatusBarLyricEffectConfigRepository.NAMESPACE, defaults, StatusBarLyricEffectConfigRepository::normalize)
        status.write(defaults.copy(fps = 30))
        assertEquals(60, StatusBarLyricEffectConfigRepository.migrateDefaultFpsOnce(app, status).fps)
        assertEquals(60, status.read().fps)
        // 迁移后用户手动改回 30 应保留
        status.update { it.copy(fps = 30) }
        assertEquals(30, StatusBarLyricEffectConfigRepository.migrateDefaultFpsOnce(app, status).fps)
        assertEquals(30, status.read().fps)

        // 非 30 的已有配置（0/90/120）不被改写
        for (fps in listOf(0, 90, 120)) {
            val s2 = Storage()
            val app2 = AppConfigStore(s2)
            val st2 = LyricEffectConfigStore(app2, StatusBarLyricEffectConfigRepository.KEY,
                StatusBarLyricEffectConfigRepository.NAMESPACE, defaults, StatusBarLyricEffectConfigRepository::normalize)
            st2.write(defaults.copy(fps = fps))
            assertEquals(fps, StatusBarLyricEffectConfigRepository.migrateDefaultFpsOnce(app2, st2).fps)
        }
    }
    @Test fun clampAndExcludeAccompanist() {
        val value = StatusBarLyricEffectConfigRepository.normalize(LyricEffectConfig(
            style = "accompanist", bounce = BounceEffectConfig(jumpHeightDp = 16),
            ocean = OceanEffectConfig(jumpHeightDp = 24), ink = InkEffectConfig(liftOffsetDp = 8f)
        ))
        assertEquals(LyricEffectStyleId.DEFAULT, value.styleId)
        assertEquals(4, value.bounce.jumpHeightDp)
        assertEquals(4, value.ocean.jumpHeightDp)
        assertEquals(4f, value.ink.liftOffsetDp, 0f)
        assertEquals(7, LyricEffectStyleId.STATUS_BAR_STYLES.size)
    }
    @Test fun storesRemainIsolated() {
        val storage = Storage()
        val app = AppConfigStore(storage)
        val player = LyricEffectConfigStore(app)
        val status = LyricEffectConfigStore(app, StatusBarLyricEffectConfigRepository.KEY,
            StatusBarLyricEffectConfigRepository.NAMESPACE, defaults, StatusBarLyricEffectConfigRepository::normalize)
        status.update { it.copy(style = "neon") }
        player.update { it.copy(style = "ocean", fps = 60) }
        assertEquals("neon", status.read().style)
        assertEquals(60, status.read().fps)
        assertEquals("ocean", player.read().style)
        assertEquals(60, player.read().fps)
        assertEquals(2, storage.data.size)
    }
    @Test fun sharedPaletteOnlyChangesMatchingColor() {
        val app = AppConfigStore(Storage())
        val player = LyricEffectConfigStore(app)
        var status = defaults
        val palette = LyricStyleColorPresetsStore(app, player) { f -> f(status).also { status = it } }
        val slot = LyricColorPresetRegistry.slotsFor(LyricEffectStyleId.OCEAN).first()
        val old = palette.getPresets(slot).first()
        val write = slot.writeEffectColor!!
        val read = slot.readEffectColor!!
        player.update { write(it, old) }
        val custom = 0xFF123456.toInt()
        status = write(status, custom)
        val replacement = 0xFF765432.toInt()
        palette.updatePreset(slot, 0, replacement)
        assertEquals(replacement, read(player.read()))
        assertEquals(custom, read(status))
        palette.resetPresetsForStyle(listOf(slot), LyricStyleParamsMode.STATUS_BAR)
        assertEquals(replacement, read(player.read()))
        assertEquals(slot.defaultColor, read(status))
    }
}
