package cn.partialy.pm.ui.widget.coverflow

import androidx.annotation.ColorInt

/**
 * 通用 Cover Flow 图片滚动器卡片形状。
 */
enum class PmCoverFlowShape {
    SQUARE,
    RECTANGLE,
    CIRCLE,
}

/**
 * 底部指示器样式。
 */
enum class PmCoverFlowIndicatorStyle {
    /** 滑动窗口圆点 + 动态胶囊进度条。 */
    DOTS,

    /** 纯数字计数（例如 `1/30`）。 */
    NUMBER,
}

/**
 * 通用 Cover Flow 图片条目。
 * [imageModel] 支持 Coil 通用图片源（URL String、`@DrawableRes Int`、Uri、File、Bitmap、Drawable、ByteArray）。
 */
data class PmCoverFlowItem(
    val id: String,
    val imageModel: Any?,
    val title: String? = null,
    val contentDescription: String? = null,
    @param:ColorInt val accentColor: Int? = null,
) {
    companion object {
        fun fromModels(models: List<Any?>): List<PmCoverFlowItem> =
            models.mapIndexed { index, model ->
                PmCoverFlowItem(
                    id = "item_$index",
                    imageModel = model,
                )
            }
    }
}

/**
 * 通用 Cover Flow 图片滚动器配置。
 * 默认：1:1 方形、18dp 圆角、非 CD、无限循环、自动滚动 5 秒、开启底部倒影/指示器/氛围光晕/快滑/触感。
 */
data class PmCoverFlowConfig(
    val shape: PmCoverFlowShape = PmCoverFlowShape.SQUARE,
    val cornerRadiusDp: Float = DEFAULT_CORNER_RADIUS_DP,
    val rectangleAspectRatio: Float = DEFAULT_RECTANGLE_ASPECT_RATIO,
    val isCd: Boolean = false,
    val loopEnabled: Boolean = true,
    val autoScrollEnabled: Boolean = true,
    val autoScrollIntervalMs: Long = DEFAULT_AUTO_SCROLL_INTERVAL_MS,
    val reflectionEnabled: Boolean = true,
    val showIndicator: Boolean = true,
    val indicatorStyle: PmCoverFlowIndicatorStyle = PmCoverFlowIndicatorStyle.DOTS,
    val showAmbientGlow: Boolean = true,
    val fastScrollEnabled: Boolean = true,
    val maxFlingSteps: Int = PmCoverFlowMath.DEFAULT_MAX_FLING_STEPS,
    val maxVisibleIndicators: Int = PmCoverFlowMath.DEFAULT_MAX_VISIBLE_INDICATORS,
    val switchHapticEnabled: Boolean = false,
    val longPressHapticEnabled: Boolean = true,
) {
    /** 圆形或启用 CD 盘面时统一按正圆裁剪与布局。 */
    val effectiveCircular: Boolean
        get() = isCd || shape == PmCoverFlowShape.CIRCLE

    companion object {
        const val DEFAULT_CORNER_RADIUS_DP = 18f
        const val DEFAULT_RECTANGLE_ASPECT_RATIO = 1f / 0.54f
        const val DEFAULT_AUTO_SCROLL_INTERVAL_MS = 5_000L
        const val MIN_AUTO_SCROLL_INTERVAL_MS = 1_000L
    }
}
