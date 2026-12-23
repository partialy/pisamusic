package cn.partialy.pm.lockscreen

import kotlinx.serialization.Serializable

@Serializable
enum class LockScreenClockWeight(val label: String) {
    SEMIBOLD("经典圆润"),
    LIGHT("通透细体"),
}

@Serializable
enum class LockScreenTabletClockAlign(val label: String) {
    SPLIT("顶栏两端"),
    CENTER("顶栏居中"),
}

@Serializable
enum class LockScreenSwipeDirection(val label: String) {
    RIGHT("向右滑动"),
    UP("向上滑动"),
}

@Serializable
enum class LockScreenDefaultView(val label: String) {
    COVER("封面视图"),
    LYRICS("沉浸歌词"),
}

@Serializable
data class LockScreenConfig(
    val enabled: Boolean = false,
    val keepOnPaused: Boolean = true,
    val showTime: Boolean = true,
    val showSeconds: Boolean = false,
    val use24Hour: Boolean = true,
    val showDate: Boolean = true,
    val showLunar: Boolean = true,
    val clockWeight: LockScreenClockWeight = LockScreenClockWeight.SEMIBOLD,
    val tabletClockAlign: LockScreenTabletClockAlign = LockScreenTabletClockAlign.SPLIT,
    val defaultView: LockScreenDefaultView = LockScreenDefaultView.COVER,
    val showCompactLyrics: Boolean = true,
    val showTranslation: Boolean = true,
    val showProgress: Boolean = true,
    val showAuxButtons: Boolean = true,
    val swipeDirection: LockScreenSwipeDirection = LockScreenSwipeDirection.RIGHT,
    val directUnlock: Boolean = true,
)
