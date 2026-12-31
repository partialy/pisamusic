package cn.partialy.pm.ui.adaptive

import android.content.pm.ActivityInfo
import cn.partialy.pm.utils.SettingsPrefs.ScreenOrientationMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PmScreenOrientationControllerTest {

    @Test
    fun screenOrientationModePrefValueRoundTripAndFallback() {
        assertEquals(ScreenOrientationMode.Portrait, ScreenOrientationMode.fromPrefValue(0))
        assertEquals(ScreenOrientationMode.Landscape, ScreenOrientationMode.fromPrefValue(1))
        assertEquals(ScreenOrientationMode.Portrait, ScreenOrientationMode.fromPrefValue(2))
        assertEquals(ScreenOrientationMode.Portrait, ScreenOrientationMode.fromPrefValue(-1))
        assertEquals(ScreenOrientationMode.Portrait, ScreenOrientationMode.fromPrefValue(99))
    }

    @Test
    fun resolveRequestedOrientationMatchesPolicy() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Landscape),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            PmScreenOrientationController.resolveRequestedOrientation(ScreenOrientationMode.Portrait),
        )
    }
}
