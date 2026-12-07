package cn.partialy.pm.audioeffect

import cn.partialy.pm.audioeffect.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DspPrefsTest {
    @Test fun validV2WinsOverLegacy() {
        val config=AudioEffectsStateV2(config=DspConfig(enabled=true,tone=ToneConfig(bassBoost=333)))
        val raw=Json{encodeDefaults=true}.encodeToString(config)
        val loaded=AudioEffectsPrefs.decodeV2(raw,AudioEffectsPrefs.encodeState(AudioEffectState(bass=99)),2)
        assertTrue(loaded.writable)
        assertFalse(loaded.needsSave)
        assertEquals(333,loaded.state.config.tone.bassBoost)
    }
    @Test fun corruptV2KeepsBackupAndMigrates() {
        val raw="{broken"
        val loaded=AudioEffectsPrefs.decodeV2(raw,AudioEffectsPrefs.encodeState(AudioEffectState(enabled=true,bass=32)),2)
        assertEquals(raw,loaded.backupV2)
        assertTrue(loaded.needsSave)
        assertEquals(320,loaded.state.config.tone.bassBoost)
        assertTrue(loaded.state.config.enabled)
    }
    @Test fun futureSchemaIsReadOnly() {
        assertFalse(AudioEffectsPrefs.decodeV2("""{"config":{"schemaVersion":3}}""",null,2).writable)
        assertFalse(AudioEffectsPrefs.decodeV2(null,null,3).writable)
    }
}
