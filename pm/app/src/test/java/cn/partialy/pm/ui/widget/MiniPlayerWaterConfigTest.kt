package cn.partialy.pm.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerWaterConfigTest {

    @Test
    fun `legacy migration respects explicit key and defaults fresh installs to FOLLOW_BOTTOM_NAV`() {
        val fresh = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = null,
            hasLegacyGlassKey = false,
            legacyGlassEnabled = true,
        )
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, fresh.backdropMode)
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
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, legacyOn.backdropMode)

        val legacyOff = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = null,
            hasLegacyGlassKey = true,
            legacyGlassEnabled = false,
        )
        assertEquals(MiniPlayerBackdropMode.CLASSIC, legacyOff.backdropMode)
    }

    @Test
    fun `legacy json keys migrate cleanly to the three new backdrop modes`() {
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, MiniPlayerBackdropMode.fromKey("follow_bottom_nav"))
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, MiniPlayerBackdropMode.fromKey("glass"))
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, MiniPlayerBackdropMode.fromKey("liquid_glass"))
        assertEquals(MiniPlayerBackdropMode.WATER, MiniPlayerBackdropMode.fromKey("water"))
        assertEquals(MiniPlayerBackdropMode.WATER, MiniPlayerBackdropMode.fromKey("water_glass"))
        assertEquals(MiniPlayerBackdropMode.WATER, MiniPlayerBackdropMode.fromKey("water_solid"))
        assertEquals(MiniPlayerBackdropMode.CLASSIC, MiniPlayerBackdropMode.fromKey("classic"))
        assertNull(MiniPlayerBackdropMode.fromKey("unknown_mode"))

        val oldLiquid = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = """{"schemaVersion":1,"backdropMode":"liquid_glass"}""",
            hasLegacyGlassKey = false,
            legacyGlassEnabled = false,
        )
        assertEquals(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV, oldLiquid.backdropMode)

        val oldWater = MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = """{"schemaVersion":1,"backdropMode":"water_solid"}""",
            hasLegacyGlassKey = false,
            legacyGlassEnabled = false,
        )
        assertEquals(MiniPlayerBackdropMode.WATER, oldWater.backdropMode)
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
            backdropMode = MiniPlayerBackdropMode.WATER,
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
        assertEquals(MiniPlayerBackdropMode.WATER, reset.backdropMode)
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
    fun `backdrop mode helper flags reflect the three new modes`() {
        assertTrue(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV.isFollowBottomNav)
        assertFalse(MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV.isWaterEnabled)

        assertTrue(MiniPlayerBackdropMode.WATER.isWaterEnabled)
        assertFalse(MiniPlayerBackdropMode.WATER.isFollowBottomNav)

        assertFalse(MiniPlayerBackdropMode.CLASSIC.isWaterEnabled)
        assertFalse(MiniPlayerBackdropMode.CLASSIC.isFollowBottomNav)
    }
}
