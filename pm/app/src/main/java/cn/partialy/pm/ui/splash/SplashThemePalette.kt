package cn.partialy.pm.ui.splash

import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs

/**
 * 焕新启动页 4 套主题配色与日夜双模 Lottie 资源映射表。
 */
data class SplashThemePalette(
    val brandLottieRes: Int,
    val wordmarkLottieRes: Int,
    val glowLight1: Int,
    val glowLight2: Int,
    val glowLight3: Int,
    val glowDark1: Int,
    val glowDark2: Int,
    val glowDark3: Int,
    val avatarRingLightStart: Int,
    val avatarRingLightEnd: Int,
    val avatarRingDarkStart: Int,
    val avatarRingDarkEnd: Int,
)

object SplashThemePalettes {
    private val sky = SplashThemePalette(
        brandLottieRes = R.raw.pm_splash_brand_sky,
        wordmarkLottieRes = R.raw.pm_splash_wordmark_sky,
        glowLight1 = 0x577DC8FF,
        glowLight2 = 0x47A5D8FF,
        glowLight3 = 0x33BAE2FF,
        glowDark1 = 0x3838BDF8,
        glowDark2 = 0x2960A5FA,
        glowDark3 = 0x1A38BDF8,
        avatarRingLightStart = 0xFF25B2F3.toInt(),
        avatarRingLightEnd = 0xFF0077FF.toInt(),
        avatarRingDarkStart = 0xFF7DD3FC.toInt(),
        avatarRingDarkEnd = 0xFF38BDF8.toInt(),
    )

    private val violet = SplashThemePalette(
        brandLottieRes = R.raw.pm_splash_brand_violet,
        wordmarkLottieRes = R.raw.pm_splash_wordmark_violet,
        glowLight1 = 0x57C4B5FD,
        glowLight2 = 0x4DDDD6FE,
        glowLight3 = 0x2EC4B5FD,
        glowDark1 = 0x388B5CF6,
        glowDark2 = 0x26A78BFA,
        glowDark3 = 0x1A8B5CF6,
        avatarRingLightStart = 0xFF8B5CF6.toInt(),
        avatarRingLightEnd = 0xFF7C3AED.toInt(),
        avatarRingDarkStart = 0xFFC4B5FD.toInt(),
        avatarRingDarkEnd = 0xFFA78BFA.toInt(),
    )

    private val emerald = SplashThemePalette(
        brandLottieRes = R.raw.pm_splash_brand_emerald,
        wordmarkLottieRes = R.raw.pm_splash_wordmark_emerald,
        glowLight1 = 0x4D6EE7B7,
        glowLight2 = 0x47A7F3D0,
        glowLight3 = 0x2EA7F3D0,
        glowDark1 = 0x3310B981,
        glowDark2 = 0x2434D399,
        glowDark3 = 0x1710B981,
        avatarRingLightStart = 0xFF10B981.toInt(),
        avatarRingLightEnd = 0xFF059669.toInt(),
        avatarRingDarkStart = 0xFF6EE7B7.toInt(),
        avatarRingDarkEnd = 0xFF34D399.toInt(),
    )

    private val rose = SplashThemePalette(
        brandLottieRes = R.raw.pm_splash_brand_rose,
        wordmarkLottieRes = R.raw.pm_splash_wordmark_rose,
        glowLight1 = 0x4DFDA4AF,
        glowLight2 = 0x47FECDD3,
        glowLight3 = 0x2EFECDD3,
        glowDark1 = 0x33F43F5E,
        glowDark2 = 0x24FB7185,
        glowDark3 = 0x17F43F5E,
        avatarRingLightStart = 0xFFF43F5E.toInt(),
        avatarRingLightEnd = 0xFFE11D48.toInt(),
        avatarRingDarkStart = 0xFFFDA4AF.toInt(),
        avatarRingDarkEnd = 0xFFFB7185.toInt(),
    )

    fun forScheme(scheme: SettingsPrefs.SplashColorScheme): SplashThemePalette = when (scheme) {
        SettingsPrefs.SplashColorScheme.Sky -> sky
        SettingsPrefs.SplashColorScheme.Violet -> violet
        SettingsPrefs.SplashColorScheme.Emerald -> emerald
        SettingsPrefs.SplashColorScheme.Rose -> rose
    }
}
