package cn.partialy.pm.ui.roam.skin

import cn.partialy.pm.utils.localdata.AppConfigRecord
import cn.partialy.pm.utils.localdata.AppConfigStorage
import cn.partialy.pm.utils.localdata.AppConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurntableSkinSpecTest {

    @Test
    fun `4 套内置皮肤规格完整且无打包 WebP 依赖`() {
        assertEquals(4, BuiltinTurntableSkins.ALL_SKINS.size)
        BuiltinTurntableSkins.ALL_SKINS.forEach { skin ->
            assertNull("V1 不打包 WebP 贴图，plinthAsset 应为 null", skin.plinthAsset)
            val a = skin.anchors
            assertTrue(a.platterCx in 0f..1f)
            assertTrue(a.platterCy in 0f..1f)
            assertTrue(a.tonearmPivotXValid())
            assertTrue(a.vinylRadiusNorm in 0.1f..0.5f)
            assertEquals(skin.id, BuiltinTurntableSkins.byId(skin.id).id)
        }
        assertEquals(TurntableChassisMode.PROCEDURAL_GLASS, BuiltinTurntableSkins.CLEAR_ACRYLIC.chassisMode)
        assertEquals(StrobeColorMode.FOLLOW_COVER, BuiltinTurntableSkins.MIDNIGHT_NEON.palette.strobeColorMode)
    }

    @Test
    fun `AppConfigStore 读写皮肤与氛围配置并对非法值回退默认`() {
        val storage = MemoryStorage()
        val repo = RoamTurntablePrefsRepository(AppConfigStore(storage))

        assertEquals(BuiltinTurntableSkins.ID_OBSIDIAN, repo.readSkinId())
        assertEquals(TurntableFxPreset.AUTO, repo.readFxPreset())
        assertEquals(false, repo.readAmbientLightEnabled())
        assertEquals(true, repo.readVinylTranslucentEnabled())

        repo.writeSkinId(BuiltinTurntableSkins.ID_CLEAR_ACRYLIC)
        repo.writeFxPreset(TurntableFxPreset.BOTH)
        repo.writeAmbientLightEnabled(true)
        repo.writeVinylTranslucentEnabled(false)

        val reloaded = RoamTurntablePrefsRepository(AppConfigStore(storage))
        assertEquals(BuiltinTurntableSkins.ID_CLEAR_ACRYLIC, reloaded.readSkinId())
        assertEquals(TurntableFxPreset.BOTH, reloaded.readFxPreset())
        assertEquals(true, reloaded.readAmbientLightEnabled())
        assertEquals(false, reloaded.readVinylTranslucentEnabled())

        reloaded.writeSkinId("invalid_id")
        assertEquals(BuiltinTurntableSkins.ID_OBSIDIAN, reloaded.readSkinId())
    }

    private fun TurntableAnchorSpec.tonearmPivotXValid(): Boolean =
        pivotX in 0f..1f && pivotY in 0f..1f

    private class MemoryStorage : AppConfigStorage {
        private val map = LinkedHashMap<String, AppConfigRecord>()
        override fun get(key: String): AppConfigRecord? = map[key]
        override fun put(record: AppConfigRecord) { map[record.key] = record }
        override fun delete(key: String) { map.remove(key) }
        override fun listByNamespace(namespace: String): List<AppConfigRecord> =
            map.values.filter { it.namespace == namespace }.sortedBy { it.key }
    }
}
