package cn.partialy.pm.ui.player.theme.engine

/**
 * 播放页视觉事件：严格单向只读通知，主题层不得反过来调用 MusicController 或发起 Seek。
 */
sealed class ThemePlaybackEvent {
    data class SongChanged(
        val songKey: String,
        val durationMs: Long,
    ) : ThemePlaybackEvent()

    data class PlaybackChanged(
        val isPlaying: Boolean,
        val isBuffering: Boolean = false,
    ) : ThemePlaybackEvent()

    data class ScrubStarted(
        val progressFraction: Float,
    ) : ThemePlaybackEvent()

    data class ScrubMoved(
        val progressFraction: Float,
        val positionMs: Long,
    ) : ThemePlaybackEvent()

    data class ScrubEnded(
        val progressFraction: Float,
        val positionMs: Long,
    ) : ThemePlaybackEvent()

    data object ScrubCancelled : ThemePlaybackEvent()

    /**
     * 全屏只读触摸旁路触发的点击水波坐标（相对播放器根容器局部坐标，绝不消费事件）。
     */
    data class TouchRipple(
        val x: Float,
        val y: Float,
    ) : ThemePlaybackEvent()

    /**
     * 播放页按钮点击反馈（供阶段 C/D 冰冻碎冰粒子等前景效果响应）。
     */
    data class ButtonTap(
        val slot: String,
        val centerX: Float,
        val centerY: Float,
    ) : ThemePlaybackEvent()

    data class CoverPaletteChanged(
        val songKey: String,
        val palette: ThemeCoverPalette,
    ) : ThemePlaybackEvent()

    /**
     * 手动触发一次云间闪电（用于暗夜雨海设置面板与实时预览测试按钮）。
     */
    data object TriggerLightning : ThemePlaybackEvent()
}
