package cn.partialy.pm.ui.widget

/**
 * 原生 FadingEdge 在 clipToPadding=false 且存在内边距时的偏移补偿策略。
 *
 * Android View.draw() 默认从 padding 边界开始绘制边缘羽化，导致 clipToPadding=false 时
 * [0, paddingTop) 等内边距区间未被羽化遮罩覆盖而被父边界硬切。
 * 通过统一补偿四向 PaddingOffset，使羽化起点对齐到控件真实裁剪边界。
 */
internal object PmFadingEdgePaddingPolicy {

    fun isPaddingOffsetRequired(clipToPadding: Boolean): Boolean = !clipToPadding

    fun resolveTopPaddingOffset(clipToPadding: Boolean, paddingTop: Int): Int =
        if (!clipToPadding) -paddingTop.coerceAtLeast(0) else 0

    fun resolveBottomPaddingOffset(clipToPadding: Boolean, paddingBottom: Int): Int =
        if (!clipToPadding) paddingBottom.coerceAtLeast(0) else 0

    fun resolveLeftPaddingOffset(clipToPadding: Boolean, paddingLeft: Int): Int =
        if (!clipToPadding) -paddingLeft.coerceAtLeast(0) else 0

    fun resolveRightPaddingOffset(clipToPadding: Boolean, paddingRight: Int): Int =
        if (!clipToPadding) paddingRight.coerceAtLeast(0) else 0
}
