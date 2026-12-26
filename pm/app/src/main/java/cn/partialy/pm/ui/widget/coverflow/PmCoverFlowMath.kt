package cn.partialy.pm.ui.widget.coverflow

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 通用 3D 内凹弧面 Cover Flow 图片滚动器的纯数学计算引擎：
 * - 3D 变换沿用 `AppleCoverGalleryMath`（±24° 内凹折转、缩放 1.0→0.82、二次方收拢遮挡、无模糊高清晰）；
 * - 横向滚动采用基于实测速度数据标定的两段式策略：常规滑动严格最多进退 1 张，
 *   快速甩动按速度映射 2~10 张（循环模式下不超过图片总数），并配合高次方尾段减速缓动。
 */
object PmCoverFlowMath {

    const val REFLECTION_GAP_DP = 7f
    const val REFLECTION_HEIGHT_RATIO = 0.25f
    const val CIRCLE_REFLECTION_HEIGHT_RATIO = 0.24f

    const val RUBBER_BAND_FACTOR = 0.28f

    const val NORMAL_DRAG_STEP_THRESHOLD = 0.24f
    const val NORMAL_SWIPE_MIN_VEL_DP_PER_SEC = 260f

    // 基于 120Hz (density=3.25) 实测数据标定：
    // 常规 5 组：avgSpeedX 774~1076 dp/s，peakTotal/X 1509~2525 dp/s
    // 快速 4 组：avgSpeedX 1941~2860 dp/s，peakX 4130~5649 dp/s（peakTotal 4520~6534 dp/s）
    const val FAST_RELEASE_MIN_VEL_DP_PER_SEC = 900f
    const val FAST_PEAK_MIN_VEL_DP_PER_SEC = 3100f
    const val FAST_AVG_MIN_VEL_DP_PER_SEC = 1400f
    const val FAST_SCORE_MIN_DP_PER_SEC = 2500f
    const val FAST_SCORE_MAX_DP_PER_SEC = 5600f
    const val DEFAULT_MAX_FLING_STEPS = 10
    const val DEFAULT_MAX_VISIBLE_INDICATORS = 10
    const val MIN_VISIBLE_INDICATORS = 3

    data class IndicatorWindow(
        val windowStart: Int,
        val windowCount: Int,
        val activeSlotInWindow: Int,
        val hasLeftMore: Boolean,
        val hasRightMore: Boolean,
    )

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

    data class CardTransform(
        val scale: Float,
        val rotationYDeg: Float,
        val translationXFactor: Float,
        val alpha: Float,
        val zFactor: Float,
        val shadeAlpha: Float,
        val visible: Boolean,
    )

    data class SnapPlan(
        val targetPosition: Int,
        val steps: Int,
        val durationMs: Long,
        val isFling: Boolean,
        val releaseVelDpPerSec: Float,
        val peakVelDpPerSec: Float,
        val avgVelDpPerSec: Float,
    )

    /**
     * 计算归一化页面偏移 [rel]（0=居中，-1=左邻，+1=右邻）对应的 3D 内凹弧面变换参数。
     * 静止时 ±2 槽位 alpha 为 0 且 visible=false，保证稳态严格仅绘制 3 张可见卡片。
     */
    fun computeCardTransform(rel: Float): CardTransform {
        val clamped = rel.coerceIn(-2.2f, 2.2f)
        val absPos = abs(clamped)
        val scale = (1f - SCALE_DROP_PER_PAGE * absPos).coerceAtLeast(MIN_SCALE)
        val rotationYDeg = (-clamped * MAX_ROTATION_Y_DEG)
            .coerceIn(-CLAMPED_ROTATION_Y_DEG, CLAMPED_ROTATION_Y_DEG)

        val unitAbs = absPos.coerceAtMost(1f)
        val overflowAbs = (absPos - 1f).coerceAtLeast(0f)
        val pullInMag = LINEAR_PULL_IN * unitAbs +
            TUCK_QUADRATIC_PULL_IN * unitAbs * unitAbs +
            FAR_PULL_IN_SLOPE * overflowAbs
        val translationXFactor = -sign(clamped) * pullInMag

        var alpha = (1f - ALPHA_DROP_PER_PAGE * absPos).coerceAtLeast(MIN_ALPHA)
        if (absPos > 1.35f) {
            alpha *= (1f - (absPos - 1.35f) / 0.65f).coerceAtLeast(0f)
        }
        val zFactor = (1f - absPos).coerceIn(0f, 1f)
        val shadeAlpha = (absPos * 0.22f).coerceIn(0f, 0.42f)
        val visible = alpha > 0.01f && absPos < 1.98f
        return CardTransform(
            scale = scale,
            rotationYDeg = rotationYDeg,
            translationXFactor = translationXFactor,
            alpha = alpha,
            zFactor = zFactor,
            shadeAlpha = shadeAlpha,
            visible = visible,
        )
    }

    /** 透视摄像机距离（像素），按屏幕 density 归一化避免出现尖锐梯形畸变。 */
    fun computeCameraDistancePx(cardWidthPx: Float, density: Float): Float =
        (cardWidthPx * CAMERA_DISTANCE_WIDTH_MULTIPLIER * density)
            .coerceAtLeast(MIN_CAMERA_DISTANCE_DP * density)

    /** 倒影开启时主卡片垂直中心的向上偏移量。 */
    fun computeCenterOffsetYPx(reflectionGapPx: Float, reflectionHeightPx: Float): Float =
        -((reflectionGapPx + reflectionHeightPx) * 0.5f)

    /** 安全正模运算，保证任意正负虚拟索引都映射到 `[0, count - 1]`。 */
    fun wrapIndex(index: Int, count: Int): Int {
        if (count <= 0) return -1
        return ((index % count) + count) % count
    }

    /** 根据是否循环约束目标虚拟位置。 */
    fun clampTarget(target: Int, count: Int, loopEnabled: Boolean): Int {
        if (count <= 0) return 0
        return if (loopEnabled) target else target.coerceIn(0, count - 1)
    }

    /** 非循环模式下对超界拖拽施加 0.28x 橡皮筋阻尼。 */
    fun applyEdgeRubberBand(rawPos: Float, count: Int, loopEnabled: Boolean): Float {
        if (loopEnabled || count <= 0) return rawPos
        val maxPos = (count - 1).toFloat()
        return when {
            rawPos < 0f -> rawPos * RUBBER_BAND_FACTOR
            rawPos > maxPos -> maxPos + (rawPos - maxPos) * RUBBER_BAND_FACTOR
            else -> rawPos
        }
    }

    /** 点击侧卡或指示点时计算相对当前位置的最短滚动差值。 */
    fun shortestDelta(targetIndex: Int, currentPos: Float, count: Int, loopEnabled: Boolean): Float {
        if (count <= 0) return 0f
        if (!loopEnabled) return targetIndex - currentPos
        var delta = (targetIndex - currentPos) % count
        if (delta > count * 0.5f) delta -= count
        if (delta < -count * 0.5f) delta += count
        return delta
    }

    /**
     * 两段式横向滑动目标规划：
     * - 常规滑动：严格最多进退 1 张（慢速长拖多张除外）；
     * - 快速甩动：同时满足离手速度、峰值速度与均速阈值，按加权速度映射 2~maxFlingSteps 张
     *   （循环模式下单次最多不超过图片总数），并配高次方尾段减速缓动。
     */
    fun planHorizontalSnap(
        currentPos: Float,
        startPos: Float,
        releaseVelocityXPxPerSec: Float,
        peakVelocityXPxPerSec: Float,
        avgSpeedXPxPerSec: Float,
        density: Float,
        itemCount: Int,
        loopEnabled: Boolean,
        fastScrollEnabled: Boolean,
        maxFlingSteps: Int = DEFAULT_MAX_FLING_STEPS,
    ): SnapPlan {
        val safeDensity = density.coerceAtLeast(1f)
        val absReleaseVelDp = abs(releaseVelocityXPxPerSec) / safeDensity
        val peakVelDp = abs(peakVelocityXPxPerSec) / safeDensity
        val avgVelDp = abs(avgSpeedXPxPerSec) / safeDensity
        val effectivePeakDp = maxOf(peakVelDp, absReleaseVelDp)

        if (itemCount <= 1) {
            return SnapPlan(
                targetPosition = 0,
                steps = 0,
                durationMs = computeSnapDurationMs(0, isFling = false),
                isFling = false,
                releaseVelDpPerSec = absReleaseVelDp,
                peakVelDpPerSec = effectivePeakDp,
                avgVelDpPerSec = avgVelDp,
            )
        }

        val startAnchor = startPos.roundToInt()
        val dragDelta = currentPos - startAnchor
        // 手指向左滑（vx < 0）代表向后滚动（position 增大）
        val velDir = when {
            releaseVelocityXPxPerSec < -1f -> 1
            releaseVelocityXPxPerSec > 1f -> -1
            else -> 0
        }

        val isFastGesture = fastScrollEnabled &&
            velDir != 0 &&
            absReleaseVelDp >= FAST_RELEASE_MIN_VEL_DP_PER_SEC &&
            effectivePeakDp >= FAST_PEAK_MIN_VEL_DP_PER_SEC &&
            avgVelDp >= FAST_AVG_MIN_VEL_DP_PER_SEC

        if (isFastGesture) {
            val maxAllowed = min(maxFlingSteps.coerceAtLeast(2), itemCount)
            val score = 0.65f * effectivePeakDp + 0.35f * avgVelDp
            val ratio = ((score - FAST_SCORE_MIN_DP_PER_SEC) /
                (FAST_SCORE_MAX_DP_PER_SEC - FAST_SCORE_MIN_DP_PER_SEC)).coerceIn(0f, 1f)
            val rawSteps = (2f + ratio.pow(0.88f) * (maxAllowed - 2)).roundToInt()
            val clampedSteps = rawSteps.coerceIn(min(2, maxAllowed), maxAllowed)
            val planned = startAnchor + velDir * clampedSteps
            val currentNearest = currentPos.roundToInt()
            val directedTarget = if (velDir > 0) {
                maxOf(planned, currentNearest)
            } else {
                minOf(planned, currentNearest)
            }
            val target = clampTarget(directedTarget, itemCount, loopEnabled)
            val effectiveSteps = abs(target - startAnchor)
            val isFling = abs(target - currentPos) >= 1.35f && effectiveSteps >= 2
            return SnapPlan(
                targetPosition = target,
                steps = effectiveSteps,
                durationMs = computeSnapDurationMs(effectiveSteps, isFling = isFling),
                isFling = isFling,
                releaseVelDpPerSec = absReleaseVelDp,
                peakVelDpPerSec = effectivePeakDp,
                avgVelDpPerSec = avgVelDp,
            )
        }

        // 慢速长拖多张：就近吸附，不额外跳跃
        if (abs(dragDelta) >= 1.15f) {
            val target = clampTarget(currentPos.roundToInt(), itemCount, loopEnabled)
            val effectiveSteps = abs(target - startAnchor)
            return SnapPlan(
                targetPosition = target,
                steps = effectiveSteps,
                durationMs = computeSnapDurationMs(effectiveSteps, isFling = false),
                isFling = false,
                releaseVelDpPerSec = absReleaseVelDp,
                peakVelDpPerSec = effectivePeakDp,
                avgVelDpPerSec = avgVelDp,
            )
        }

        val rawTarget = when {
            abs(dragDelta) >= NORMAL_DRAG_STEP_THRESHOLD -> startAnchor + sign(dragDelta).toInt()
            absReleaseVelDp >= NORMAL_SWIPE_MIN_VEL_DP_PER_SEC && velDir != 0 -> startAnchor + velDir
            else -> startAnchor
        }
        val target = clampTarget(rawTarget, itemCount, loopEnabled)
        val effectiveSteps = abs(target - startAnchor)
        return SnapPlan(
            targetPosition = target,
            steps = effectiveSteps,
            durationMs = computeSnapDurationMs(effectiveSteps, isFling = false),
            isFling = false,
            releaseVelDpPerSec = absReleaseVelDp,
            peakVelDpPerSec = effectivePeakDp,
            avgVelDpPerSec = avgVelDp,
        )
    }

    fun computeSnapDurationMs(steps: Int, isFling: Boolean): Long {
        if (!isFling || steps <= 1) return 340L
        return (560L + steps * 105L).coerceIn(680L, 1650L)
    }

    /** 前快后慢 3.8 次方缓出曲线：起步干脆掠过，尾段逐张明显放慢并轻柔停稳。 */
    fun evaluateFlingEasing(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        val inv = 1f - clamped
        return 1f - inv.pow(3.8f)
    }

    /**
     * 计算底部滑动窗口指示器展示范围：
     * - totalCount <= maxVisible 时全量展示，两侧不显示微缩省略点；
     * - totalCount > maxVisible 时，选中点到达第 `maxVisible/2 + 1` 位（默认 10 时即第 6 位）后保持居中，
     *   窗口随滚动滑动并按需在左右两侧显示渐缩省略点；进入最后一段时窗口贴底并让选中点滑至末尾。
     */
    fun computeIndicatorWindow(
        totalCount: Int,
        activeIndex: Int,
        maxVisible: Int = DEFAULT_MAX_VISIBLE_INDICATORS,
    ): IndicatorWindow {
        val safeTotal = totalCount.coerceAtLeast(0)
        if (safeTotal == 0) {
            return IndicatorWindow(
                windowStart = 0,
                windowCount = 0,
                activeSlotInWindow = 0,
                hasLeftMore = false,
                hasRightMore = false,
            )
        }
        val safeMax = maxVisible.coerceAtLeast(MIN_VISIBLE_INDICATORS)
        val safeIndex = activeIndex.coerceIn(0, safeTotal - 1)
        if (safeTotal <= safeMax) {
            return IndicatorWindow(
                windowStart = 0,
                windowCount = safeTotal,
                activeSlotInWindow = safeIndex,
                hasLeftMore = false,
                hasRightMore = false,
            )
        }
        val anchorSlot = safeMax / 2
        val windowStart = (safeIndex - anchorSlot).coerceIn(0, safeTotal - safeMax)
        return IndicatorWindow(
            windowStart = windowStart,
            windowCount = safeMax,
            activeSlotInWindow = safeIndex - windowStart,
            hasLeftMore = windowStart > 0,
            hasRightMore = windowStart + safeMax < safeTotal,
        )
    }
}
