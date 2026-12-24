package cn.partialy.pm.ui.player.apple

import kotlin.math.abs
import kotlin.math.sign

/**
 * 类 Apple Music 3D 内凹弧面画廊切歌的纯数学变换与队列计数规则。
 */
internal object AppleCoverGalleryMath {

    data class PageTransform(
        val scale: Float,
        val rotationYDeg: Float,
        val translationXFactor: Float,
        val alpha: Float,
        val translationZFactor: Float,
    )

    internal const val REFLECTION_GAP_DP = 7f
    internal const val GALLERY_REFLECTION_HEIGHT_RATIO = 0.25f

    private const val MAX_ROTATION_Y_DEG = 24f
    private const val CLAMPED_ROTATION_Y_DEG = 30f
    private const val SCALE_DROP_PER_PAGE = 0.10f
    private const val MIN_SCALE = 0.82f
    private const val ALPHA_DROP_PER_PAGE = 0.08f
    private const val MIN_ALPHA = 0.82f
    private const val LINEAR_PULL_IN = 0.12f
    private const val TUCK_QUADRATIC_PULL_IN = 0.06f
    private const val FAR_PULL_IN_SLOPE = 0.14f
    private const val CAMERA_DISTANCE_WIDTH_MULTIPLIER = 4.6f
    private const val MIN_CAMERA_DISTANCE_DP = 2400f

    /**
     * 计算归一化页面偏移 [position]（0=居中，-1=左邻，+1=右邻）对应的 3D 变换参数：
     * - 居中卡片：正向全尺寸、层级最高，稳稳压住左右相邻封面；
     * - 左右相邻卡片：温和 ±24° 内凹折转，向中心适度收拢 0.18*cardW，
     *   使其内边缘无间隔轻藏在主封面背面（遮挡量克制，露出更多侧边画面）且保持清晰无模糊。
     */
    fun computePageTransform(position: Float): PageTransform {
        val clamped = position.coerceIn(-2f, 2f)
        val absPos = abs(clamped)
        val scale = (1f - SCALE_DROP_PER_PAGE * absPos).coerceAtLeast(MIN_SCALE)
        val rotationYDeg = (-clamped * MAX_ROTATION_Y_DEG).coerceIn(-CLAMPED_ROTATION_Y_DEG, CLAMPED_ROTATION_Y_DEG)

        val unitAbs = absPos.coerceAtMost(1f)
        val overflowAbs = (absPos - 1f).coerceAtLeast(0f)
        val pullInMag = LINEAR_PULL_IN * unitAbs +
            TUCK_QUADRATIC_PULL_IN * unitAbs * unitAbs +
            FAR_PULL_IN_SLOPE * overflowAbs
        val translationXFactor = -sign(clamped) * pullInMag

        val alpha = (1f - ALPHA_DROP_PER_PAGE * absPos).coerceAtLeast(MIN_ALPHA)
        val translationZFactor = (1f - absPos).coerceIn(0f, 1f)
        return PageTransform(
            scale = scale,
            rotationYDeg = rotationYDeg,
            translationXFactor = translationXFactor,
            alpha = alpha,
            translationZFactor = translationZFactor,
        )
    }

    /**
     * 透视摄像机距离（像素）：
     * Android View.setCameraDistance 需按屏幕 density 归一化，取 cardWidthPx * 4.6 * density
     * （约 8500~10500px），保证柔和高级的立体纵深而不出现尖锐梯形畸变。
     */
    fun computeCameraDistancePx(cardWidthPx: Float, density: Float): Float =
        (cardWidthPx * CAMERA_DISTANCE_WIDTH_MULTIPLIER * density)
            .coerceAtLeast(MIN_CAMERA_DISTANCE_DP * density)

    /**
     * 画廊主卡片相对封面区垂直中心的偏移量（负值=向上微移）：
     * 因画廊单卡包含底部悬浮倒影与间隔并整体垂直居中，主封面中心自然上移 (gap + reflectionH) / 2。
     */
    fun computeGalleryCardCenterOffsetYPx(reflectionGapPx: Float, reflectionHeightPx: Float): Float =
        -((reflectionGapPx + reflectionHeightPx) * 0.5f)

    /** 格式化左上角「当前 / 总数」计数胶囊文本（1-based），列表为空返回空串。 */
    fun formatCounterText(currentIndex: Int, totalCount: Int): String {
        if (totalCount <= 0) return ""
        val displayIndex = (currentIndex + 1).coerceIn(1, totalCount)
        return "$displayIndex / $totalCount"
    }

    /** 在队列中定位当前歌曲索引，优先按唯一键匹配，未命中则回退到安全范围。 */
    fun resolveCurrentIndex(
        songKeys: List<String>,
        currentSongKey: String?,
        fallbackIndex: Int,
    ): Int {
        if (songKeys.isEmpty()) return -1
        if (currentSongKey != null) {
            val matched = songKeys.indexOf(currentSongKey)
            if (matched >= 0) return matched
        }
        return fallbackIndex.coerceIn(0, songKeys.lastIndex)
    }
}
