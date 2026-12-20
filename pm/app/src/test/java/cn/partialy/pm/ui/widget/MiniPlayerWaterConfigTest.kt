package cn.partialy.pm.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerWaterConfigTest {

    @Test
    fun `legacy migration respects explicit key and defaults fresh installs to WATER_GLASS`() {
        val fresh = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = null,
            hasLegacyGlassKey = false,
            legacyGlassEnabled = true,
        )
        assertEquals(MiniPlayerBackdropMode.WATER_GLASS, fresh.backdropMode)
        assertEquals(30, fresh.targetFps)
        assertEquals(MiniPlayerAutoRippleFrequency.RECOMMENDED, fresh.autoRippleFrequency)
        assertEquals(3_000L, MiniPlayerAutoRippleFrequency.FAST.intervalMs)
        assertEquals(5_000L, MiniPlayerAutoRippleFrequency.RECOMMENDED.intervalMs)
        assertEquals(8_000L, MiniPlayerAutoRippleFrequency.SLOW.intervalMs)
        assertEquals(0L, MiniPlayerAutoRippleFrequency.OFF.intervalMs)

        val legacyOn = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = null,
            hasLegacyGlassKey = true,
            legacyGlassEnabled = true,
        )
        assertEquals(MiniPlayerBackdropMode.GLASS, legacyOn.backdropMode)

        val legacyOff = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = null,
            hasLegacyGlassKey = true,
            legacyGlassEnabled = false,
        )
        assertEquals(MiniPlayerBackdropMode.CLASSIC, legacyOff.backdropMode)
    }

    @Test
    fun `corrupt json falls back safely and out of range values are clamped`() {
        val corrupt = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = "{not-valid-json",
            hasLegacyGlassKey = false,
            legacyGlassEnabled = true,
        )
        assertEquals(MiniPlayerAppearanceConfig(), corrupt)

        val outOfRange = MiniPlayerAppearanceConfig(
            bubbleCount = 999,
            riseSpeedX100 = 10,
            bubbleAlphaX100 = 999,
            rippleDurationMs = 100,
            rippleAlphaX100 = 10,
            pushStrengthX100 = 500,
            targetFps = 75,
        ).normalized()

        assertEquals(28, outOfRange.bubbleCount)
        assertEquals(40, outOfRange.riseSpeedX100)
        assertEquals(160, outOfRange.bubbleAlphaX100)
        assertEquals(1000, outOfRange.rippleDurationMs)
        assertEquals(40, outOfRange.rippleAlphaX100)
        assertEquals(220, outOfRange.pushStrengthX100)
        assertEquals(30, outOfRange.targetFps)
    }

    @Test
    fun `json roundtrip preserves custom colors and fps`() {
        val original = MiniPlayerAppearanceConfig(
            backdropMode = MiniPlayerBackdropMode.WATER_SOLID,
            tintMode = MiniPlayerWaterTintMode.CUSTOM,
            customPrimaryColor = 0xFF10B981.toInt(),
            customAccentColor = 0xFF6EE7B7.toInt(),
            bubbleCount = 20,
            riseSpeedX100 = 135,
            bubbleAlphaX100 = 120,
            rippleDurationMs = 2600,
            rippleAlphaX100 = 115,
            pushStrengthX100 = 150,
            targetFps = 60,
            autoRippleFrequency = MiniPlayerAutoRippleFrequency.SLOW,
        )
        val restored = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = original.toJsonString(),
            hasLegacyGlassKey = true,
            legacyGlassEnabled = false,
        )
        assertEquals(original, restored)

        val reset = restored.resetWaterParamsKeepingModeAndTint()
        assertEquals(MiniPlayerBackdropMode.WATER_SOLID, reset.backdropMode)
        assertEquals(MiniPlayerWaterTintMode.CUSTOM, reset.tintMode)
        assertNull(reset.customAccentColor)
        assertEquals(14, reset.bubbleCount)
        assertEquals(30, reset.targetFps)
        assertEquals(MiniPlayerAutoRippleFrequency.RECOMMENDED, reset.autoRippleFrequency)
    }

    @Test
    fun `contrast guard darkens overly bright custom color for white play icon`() {
        val brightYellow = 0xFFFFF59D.toInt()
        val guarded = MiniPlayerWaterPalette.ensurePlayButtonContrast(brightYellow)
        assertTrue(guarded != brightYellow)
    }

    @Test
    fun `liquid glass backdrop mode flags and json roundtrip work`() {
        val liquid = MiniPlayerBackdropMode.LIQUID_GLASS
        assertTrue(liquid.isGlassEnabled)
        assertTrue(liquid.isLiquidGlassEnabled)
        assertTrue(!liquid.isWaterEnabled)

        val config = MiniPlayerAppearanceConfig(backdropMode = liquid)
        val restored = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = config.toJsonString(),
            hasLegacyGlassKey = true,
            legacyGlassEnabled = false,
        )
        assertEquals(liquid, restored.backdropMode)
    }
}
