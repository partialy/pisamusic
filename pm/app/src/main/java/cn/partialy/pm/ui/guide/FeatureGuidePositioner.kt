package cn.partialy.pm.ui.guide

import kotlin.math.max
import kotlin.math.min

/** 纯几何矩形（不依赖 Android RectF，方便 JVM 单元测试直接校验）。 */
data class GuideBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun expand(padding: Float): GuideBounds =
        GuideBounds(left - padding, top - padding, right + padding, bottom + padding)

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom
}

/** 提示气泡指向箭头的方向。 */
enum class GuideArrowDirection {
    Top,
    Bottom,
    Left,
    Right,
    None,
}

/** 定位计算结果：气泡卡片坐标 + 指向箭头方向与相对卡片的锚点偏移。 */
data class GuideCardLayoutResult(
    val cardLeft: Float,
    val cardTop: Float,
    val resolvedPlacement: GuidePlacement,
    val arrowDirection: GuideArrowDirection,
    /**
     * 当箭头位于 Top/Bottom 时，表示箭头中心相对卡片左侧的偏移；
     * 当箭头位于 Left/Right 时，表示箭头中心相对卡片顶部的偏移。
     */
    val arrowOffsetPx: Float,
)

/**
 * 提示卡片与指向箭头纯定位计算器。
 * - 自动避让安全区（状态栏 / 导航栏 / 刘海）；
 * - 支持上 / 下 / 左 / 右 / 自动判断；
 * - 指向箭头自动对齐多目标联合中心，并钳制在卡片圆角安全范围内。
 */
internal object FeatureGuidePositioner {

    fun unionBounds(targets: List<GuideBounds>): GuideBounds {
        require(targets.isNotEmpty()) { "targets must not be empty" }
        var l = targets[0].left
        var t = targets[0].top
        var r = targets[0].right
        var b = targets[0].bottom
        for (i in 1 until targets.size) {
            val item = targets[i]
            l = min(l, item.left)
            t = min(t, item.top)
            r = max(r, item.right)
            b = max(b, item.bottom)
        }
        return GuideBounds(l, t, r, b)
    }

    fun resolvePlacement(
        preferred: GuidePlacement,
        targetUnion: GuideBounds,
        safeArea: GuideBounds,
        cardWidth: Float,
        cardHeight: Float,
        gapPx: Float,
    ): GuidePlacement {
        val spaceAbove = targetUnion.top - safeArea.top - gapPx
        val spaceBelow = safeArea.bottom - targetUnion.bottom - gapPx
        val spaceLeft = targetUnion.left - safeArea.left - gapPx
        val spaceRight = safeArea.right - targetUnion.right - gapPx

        if (preferred != GuidePlacement.Auto) {
            return when (preferred) {
                GuidePlacement.Above -> if (spaceAbove >= cardHeight || spaceAbove >= spaceBelow) GuidePlacement.Above else GuidePlacement.Below
                GuidePlacement.Below -> if (spaceBelow >= cardHeight || spaceBelow >= spaceAbove) GuidePlacement.Below else GuidePlacement.Above
                GuidePlacement.Left -> if (spaceLeft >= cardWidth || spaceLeft >= spaceRight) GuidePlacement.Left else GuidePlacement.Right
                GuidePlacement.Right -> if (spaceRight >= cardWidth || spaceRight >= spaceLeft) GuidePlacement.Right else GuidePlacement.Left
                GuidePlacement.Auto -> GuidePlacement.Above
            }
        }

        return when {
            spaceAbove >= cardHeight -> GuidePlacement.Above
            spaceBelow >= cardHeight -> GuidePlacement.Below
            spaceRight >= cardWidth -> GuidePlacement.Right
            spaceLeft >= cardWidth -> GuidePlacement.Left
            spaceAbove >= spaceBelow -> GuidePlacement.Above
            else -> GuidePlacement.Below
        }
    }

    fun compute(
        preferred: GuidePlacement,
        targets: List<GuideBounds>,
        safeArea: GuideBounds,
        cardWidth: Float,
        cardHeight: Float,
        gapPx: Float,
        arrowEdgeMarginPx: Float,
    ): GuideCardLayoutResult {
        val union = unionBounds(targets)
        val placement = resolvePlacement(preferred, union, safeArea, cardWidth, cardHeight, gapPx)

        val maxLeft = (safeArea.right - cardWidth).coerceAtLeast(safeArea.left)
        val maxTop = (safeArea.bottom - cardHeight).coerceAtLeast(safeArea.top)

        val rawLeft: Float
        val rawTop: Float
        val arrowDirection: GuideArrowDirection

        when (placement) {
            GuidePlacement.Above -> {
                rawLeft = union.centerX - cardWidth * 0.5f
                rawTop = union.top - gapPx - cardHeight
                arrowDirection = GuideArrowDirection.Bottom
            }
            GuidePlacement.Below -> {
                rawLeft = union.centerX - cardWidth * 0.5f
                rawTop = union.bottom + gapPx
                arrowDirection = GuideArrowDirection.Top
            }
            GuidePlacement.Left -> {
                rawLeft = union.left - gapPx - cardWidth
                rawTop = union.centerY - cardHeight * 0.5f
                arrowDirection = GuideArrowDirection.Right
            }
            GuidePlacement.Right -> {
                rawLeft = union.right + gapPx
                rawTop = union.centerY - cardHeight * 0.5f
                arrowDirection = GuideArrowDirection.Left
            }
            GuidePlacement.Auto -> {
                rawLeft = union.centerX - cardWidth * 0.5f
                rawTop = union.top - gapPx - cardHeight
                arrowDirection = GuideArrowDirection.Bottom
            }
        }

        val clampedLeft = rawLeft.coerceIn(safeArea.left, maxLeft)
        val clampedTop = rawTop.coerceIn(safeArea.top, maxTop)

        val arrowOffset = when (arrowDirection) {
            GuideArrowDirection.Top, GuideArrowDirection.Bottom -> {
                val minOffset = arrowEdgeMarginPx.coerceAtMost(cardWidth * 0.5f)
                val maxOffset = (cardWidth - minOffset).coerceAtLeast(minOffset)
                (union.centerX - clampedLeft).coerceIn(minOffset, maxOffset)
            }
            GuideArrowDirection.Left, GuideArrowDirection.Right -> {
                val minOffset = arrowEdgeMarginPx.coerceAtMost(cardHeight * 0.5f)
                val maxOffset = (cardHeight - minOffset).coerceAtLeast(minOffset)
                (union.centerY - clampedTop).coerceIn(minOffset, maxOffset)
            }
            GuideArrowDirection.None -> 0f
        }

        return GuideCardLayoutResult(
            cardLeft = clampedLeft,
            cardTop = clampedTop,
            resolvedPlacement = placement,
            arrowDirection = arrowDirection,
            arrowOffsetPx = arrowOffset,
        )
    }
}
