package cn.partialy.pm.audioeffect

import cn.partialy.pm.audioeffect.model.*
import cn.partialy.pm.audioeffect.migration.AudioEffectsMigrationV2
import org.junit.Assert.*
import org.junit.Test

class DspConfigTest {
    @Test fun normalizesAndCopiesBands() {
        val original = mutableListOf(PeqBand(Double.NaN, 99.0, Double.POSITIVE_INFINITY))
        val config = DspConfigNormalizer.normalize(DspConfig(peq = PeqConfig(original),
            spatial = SpatialConfig(width = -5, bassProtectHz = Int.MIN_VALUE)))
        original.clear()
        assertEquals(10, config.peq.bands.size)
        assertEquals(31.25, config.peq.bands[0].frequencyHz, 0.0)
        assertEquals(12.0, config.peq.bands[0].gainDb, 0.0)
        assertEquals(1.2, config.peq.bands[0].q, 0.0)
        assertEquals(0, config.spatial.width)
        assertEquals(0, config.spatial.bassProtectHz)
    }

    @Test fun legacyPresetsRoundTrip() {
        for (preset in AudioEffectPreset.builtIns()) {
            val migrated = DspPreset(preset.id, preset.name, AudioEffectsMigrationV2.fromPreset(preset), true)
            assertEquals(preset, AudioEffectsMigrationV2.projectPreset(migrated))
        }
    }

    @Test fun migrationRetainsParametersWhenIdIsInvalid() {
        val state = AudioEffectState(enabled = true, selectedPresetId = "missing", bass = 32, stereoWidth = 140)
        val migrated = AudioEffectsMigrationV2.fromLegacy(state)
        assertEquals("manual", migrated.selectedPresetId)
        assertTrue(migrated.config.enabled)
        assertEquals(320, migrated.config.tone.bassBoost)
        assertEquals(500, migrated.config.spatial.width)
        assertFalse(migrated.manualConfig.enabled)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFutureSchema() {
        DspConfigNormalizer.normalize(DspConfig(schemaVersion = 3))
    }
}
