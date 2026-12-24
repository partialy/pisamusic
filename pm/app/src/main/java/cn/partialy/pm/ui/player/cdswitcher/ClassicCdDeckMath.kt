package cn.partialy.pm.ui.player.cdswitcher

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.truncate

/**
 * 经典播放页长按封面「圆形唱片切歌」的纯数学变换、首尾循环索引与阻尼计算。
 * 与 5 槽位动态复用池（3 张可见 + 左右各 1 张预载缓冲）配合，全正向 0° 无旋转无倾角。
 */
internal object ClassicCdDeckMath {

    const val SIDE_SCALE = 0.74f
    const val SIDE_DROP_DP = 14f
    const val THROW_TRIGGER_DP = -74f
    const val VISIBLE_REL_LIMIT = 1.38f

    const val NORMAL_DRAG_STEP_THRESHOLD = 0.24f
    const val NORMAL_SWIPE_MIN_VEL_DP_PER_SEC = 260f
    const val FLING_MIN_VEL_DP_PER_SEC = 1150f
    const val FLING_MAX_VEL_DP_PER_SEC = 4600f
    const val MAX_FLING_STEPS = 10

    data class FlingPlan(
        val targetIndex: Int,
        val steps: Int,
        val durationMs: Long,
        val isFling: Boolean,
    )

    data class SlotTransform(
        val translationX: Float,
        val translationY: Float,
        val scale: Float,
        val alpha: Float,
        val elevationFactor: Float,
        val visible: Boolean,
    )

    /** 安全的正模运算，保证队列任意负索引/越界索引首尾呼应循环。 */
    fun wrapIndex(index: Int, size: Int): Int {
        if (size <= 0) return -1
        return ((index % size) + size) % size
    }

    /** 格式化标题紧跟括号游标，如 "(3/10)"。 */
    fun formatCursor(index: Int, total: Int): String {
        if (total <= 0) return ""
        val display = (index + 1).coerceIn(1, total)
        return "($display/$total)"
    }

    /**
     * 计算相对于当前浮点焦点 [rel]（0=居中，-1=左错位，+1=右错位，±2=边缘预载槽位）的几何变换。
     * 静止时 ±2 槽位返回 visible=false（不参与绘制），确保稳态严格仅绘制 3 张可见唱片。
     */
    fun computeSlotTransform(
        rel: Float,
        isCenterSlot: Boolean,
        centerDragY: Float,
        spacingPx: Float,
        density: Float,
    ): SlotTransform {
        val absRel = abs(rel)
        val upLiftProgress = ((-centerDragY) / (110f * density)).coerceIn(0f, 1f)

        var tx = rel * spacingPx
        if (!isCenterSlot && upLiftProgress > 0f) {
            tx += sign(rel) * upLiftProgress * 12f * density
        }

        val unitAbs = min(1f, absRel)
        val extraAbs = (absRel - 1f).coerceAtLeast(0f)
        var scale = (1f - unitAbs * (1f - SIDE_SCALE) - extraAbs * 0.14f).coerceAtLeast(0.52f)
        var ty = unitAbs * SIDE_DROP_DP * density
        var alpha = if (absRel <= 1.05f) {
            1f - unitAbs * 0.16f
        } else {
            (0.84f - (absRel - 1.05f) * 1.15f).coerceAtLeast(0f)
        }

        if (isCenterSlot && centerDragY != 0f) {
            ty += centerDragY
            if (centerDragY < 0f) {
                // 向上拖拽跟手略微放大，贴近顶部 90% 封面 CD 尺度
                scale *= 1f + ((-centerDragY) / (135f * density) * 0.16f).coerceAtMost(0.16f)
            } else {
                // 向下拖拽至底部准备移除时轻柔微缩，视觉更利落
                scale *= 1f - ((centerDragY) / (120f * density) * 0.08f).coerceAtMost(0.08f)
            }
        } else if (!isCenterSlot && upLiftProgress > 0f) {
            alpha *= 1f - upLiftProgress * 0.35f
        }

        val visible = alpha > 0.01f && absRel <= VISIBLE_REL_LIMIT
        val elevationFactor = (1f - unitAbs).coerceIn(0f, 1f)
        return SlotTransform(
            translationX = tx,
            translationY = ty,
            scale = scale,
            alpha = alpha.coerceIn(0f, 1f),
            elevationFactor = elevationFactor,
            visible = visible,
        )
    }

    /** 横向微阻尼棘轮映射：跨曲目时保留柔和段落感。 */
    fun applyHorizontalDamping(rawDelta: Float): Float {
        val intPart = truncate(rawDelta)
        val fracPart = rawDelta - intPart
        val dampedFrac = sign(fracPart) * abs(fracPart).pow(1.08f)
        return intPart + dampedFrac
    }

    /**
     * 计算居中唱片纵向跟手位移：
     * - 向下拖拽：顺滑跟手直至卡片/屏幕底部（[maxDownDragPx]），触底停靠；
     * - 当前正在播放曲目向上：施加橡胶阻尼不重复播放；
     * - 非当前曲目向上：跟手拉起准备抛飞切歌。
     */
    fun computeVerticalDragY(
        dyTotalPx: Float,
        isCurrentSong: Boolean,
        density: Float,
        maxDownDragPx: Float = 96f * density,
    ): Float {
        val safeDensity = density.coerceAtLeast(1f)
        if (dyTotalPx > 0f) {
            val clampedMax = maxDownDragPx.coerceAtLeast(56f * safeDensity)
            return (dyTotalPx * 0.92f).coerceAtMost(clampedMax)
        }
        val dyDp = dyTotalPx / safeDensity
        val resultDp = if (isCurrentSong) {
            -min(42f, (-dyDp).pow(0.72f) * 1.35f)
        } else {
            (dyDp * 0.94f).coerceAtLeast(-175f)
        }
        return resultDp * safeDensity
    }

    /** 判定居中唱片是否已下拉接触底部（仅触底时显示红色删除叉号并允许松手移除）。 */
    fun isAtBottomForDelete(
        centerDragYPx: Float,
        maxDownDragPx: Float,
        density: Float,
    ): Boolean {
        val safeDensity = density.coerceAtLeast(1f)
        val clampedMax = maxDownDragPx.coerceAtLeast(56f * safeDensity)
        return centerDragYPx >= clampedMax - 4f * safeDensity
    }

    /**
     * 两段式横向滑动目标规划：
     * 1. 正常滑动（|v| < 1150 dp/s）：严格最多进退 1 张（慢拖超 0.24 张或轻拨超 260 dp/s 即过 1 张，否则回弹）；
     * 2. 快速甩动（|v| >= 1150 dp/s）：按速度/加速度映射 2~10 张（且不超过队列总长度），
     *    配合前快后慢的四次方减速曲线与动态时长，呈现类列表的自然惯性衰减停稳。
     */
    fun planHorizontalSnap(
        currentDeckPos: Float,
        startDeckPos: Float,
        velocityPxPerSec: Float,
        density: Float,
        queueSize: Int,
    ): FlingPlan {
        if (queueSize <= 1) {
            return FlingPlan(targetIndex = 0, steps = 0, durationMs = 240L, isFling = false)
        }
        val safeDensity = density.coerceAtLeast(1f)
        val absVelDp = abs(velocityPxPerSec) / safeDensity
        val startAnchor = startDeckPos.roundToInt()
        val dragDelta = currentDeckPos - startAnchor
        // 手指向左滑（vx < 0）代表向后切歌（deckPosition 增大）
        val velDir = when {
            velocityPxPerSec < -1f -> 1
            velocityPxPerSec > 1f -> -1
            else -> 0
        }

        // 快速滑动 / Fling：依据速度映射 2~10 张，小队列不超过队列长度
        if (absVelDp >= FLING_MIN_VEL_DP_PER_SEC && velDir != 0) {
            val maxAllowed = min(MAX_FLING_STEPS, queueSize)
            val ratio = ((absVelDp - FLING_MIN_VEL_DP_PER_SEC) /
                (FLING_MAX_VEL_DP_PER_SEC - FLING_MIN_VEL_DP_PER_SEC)).coerceIn(0f, 1f)
            val rawSteps = (2f + ratio.pow(0.88f) * (MAX_FLING_STEPS - 2)).roundToInt()
            val steps = rawSteps.coerceIn(min(2, maxAllowed), maxAllowed)
            val plannedTarget = startAnchor + velDir * steps
            val currentNearest = currentDeckPos.roundToInt()
            val target = if (velDir > 0) {
                maxOf(plannedTarget, currentNearest)
            } else {
                minOf(plannedTarget, currentNearest)
            }
            val effectiveSteps = abs(target - startAnchor).coerceAtLeast(1)
            val durationMs = computeSnapDurationMs(effectiveSteps, isFling = effectiveSteps >= 2)
            return FlingPlan(
                targetIndex = target,
                steps = effectiveSteps,
                durationMs = durationMs,
                isFling = effectiveSteps >= 2,
            )
        }

        // 正常滑动：如果慢速长拖本身已经跨越多张，则就近吸附不额外跳跃；否则严格只过 0 或 1 张
        if (abs(dragDelta) >= 1.15f) {
            val target = currentDeckPos.roundToInt()
            val effectiveSteps = abs(target - startAnchor)
            return FlingPlan(
                targetIndex = target,
                steps = effectiveSteps,
                durationMs = 340L,
                isFling = false,
            )
        }

        val target = when {
            abs(dragDelta) >= NORMAL_DRAG_STEP_THRESHOLD -> startAnchor + sign(dragDelta).toInt()
            absVelDp >= NORMAL_SWIPE_MIN_VEL_DP_PER_SEC && velDir != 0 -> startAnchor + velDir
            else -> startAnchor
        }
        val effectiveSteps = abs(target - startAnchor)
        return FlingPlan(
            targetIndex = target,
            steps = effectiveSteps,
            durationMs = computeSnapDurationMs(effectiveSteps, isFling = false),
            isFling = false,
        )
    }

    fun computeSnapDurationMs(steps: Int, isFling: Boolean): Long {
        if (!isFling || steps <= 1) return 340L
        return (560L + steps * 98L).coerceIn(660L, 1540L)
    }

    /** 3.8 次方缓出曲线配合更长的尾段减速时长：前段畅快掠过，后段逐张明显放慢并轻柔停稳。 */
    fun evaluateFlingEasing(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        val inv = 1f - clamped
        return 1f - inv.pow(3.8f)
    }

    /** 判定纵向松手是否满足抛飞切歌条件。 */
    fun shouldLaunchThrow(
        centerDragYPx: Float,
        velocityYPxPerSec: Float,
        isCurrentSong: Boolean,
        density: Float,
    ): Boolean {
        if (isCurrentSong) return false
        val triggerPx = THROW_TRIGGER_DP * density
        val quickSwipeMinPx = -34f * density
        val quickSwipeVelPxPerSec = -450f * density
        return centerDragYPx <= triggerPx ||
            (centerDragYPx < quickSwipeMinPx && velocityYPxPerSec < quickSwipeVelPxPerSec)
    }
}
