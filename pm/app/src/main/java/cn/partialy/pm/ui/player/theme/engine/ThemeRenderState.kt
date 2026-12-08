package cn.partialy.pm.ui.player.theme.engine

/**
 * 封面提取色板轻快照（解耦于 CoverFlowPalette，便于主题渲染器与纯 JVM 单测共用）。
 */
data class ThemeCoverPalette(
    val baseColor: Int = 0xFF081426.toInt(),
    val accentColors: List<Int> = DEFAULT_ACCENTS,
) {
    val primaryColor: Int
        get() = accentColors.firstOrNull() ?: baseColor

    companion object {
        private val DEFAULT_ACCENTS = listOf(
            0xFF3178C6.toInt(),
            0xFF6A5CCB.toInt(),
            0xFF1696A7.toInt(),
            0xFFC05283.toInt(),
        )
        val DEFAULT = ThemeCoverPalette()
    }
}

/**
 * 不可变单帧渲染状态快照，由 ThemeRenderSession / PlayerThemeController 构造并供各槽位渲染器只读消费。
 */
data class ThemeRenderState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val progressFraction: Float = 0f,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isSeekable: Boolean = false,
    val isScrubbing: Boolean = false,
    val scrubFraction: Float = 0f,
    val deltaSeconds: Float = 0f,
    val elapsedSeconds: Float = 0f,
    val flowFactor: Float = 0f,
    val reduceMotion: Boolean = false,
    val songKey: String = "",
    val coverPalette: ThemeCoverPalette = ThemeCoverPalette.DEFAULT,
) {
    /**
     * 当前展示进度（拖动期间采用控件本地预览位置，否则跟随平滑播放进度）。
     */
    val displayProgress: Float
        get() = (if (isScrubbing) scrubFraction else progressFraction).coerceIn(0f, 1f)

    companion object {
        val EMPTY = ThemeRenderState()
    }
}
