package cn.partialy.pm.ui.adaptive

import android.content.pm.ActivityInfo
import cn.partialy.pm.utils.SettingsPrefs.ScreenOrientationMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PmScreenOrientationControllerTest {

    @Test
    fun screenOrientationModePrefValueRoundTripAndFallback() {
        assertEquals(ScreenOrientationMode.Auto, ScreenOrientationMode.fromPrefValue(0))
        assertEquals(ScreenOrientationMode.Landscape, ScreenOrientationMode.fromPrefValue(1))
        assertEquals(ScreenOrientationMode.Portrait, ScreenOrientationMode.fromPrefValue(2))
        assertEquals(ScreenOrientationMode.Auto, ScreenOrientationMode.fromPrefValue(-1))
        assertEquals(ScreenOrientationMode.Auto, ScreenOrientationMode.fromPrefValue(99))
    }

    @Test
    fun resolveRequestedOrientationMatchesPolicy() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Auto, isSplash = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Auto, isSplash = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Landscape, isSplash = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Landscape, isSplash = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Portrait, isSplash = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Portrait, isSplash = true),
        )
    }
}
