package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/**
 * 监听后代视图重绘通知的 Backdrop 容器，用于驱动跨层级实时磨砂（如底部导航栏）刷新。
 */
class PmBackdropObservingLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onBackdropContentInvalidated: ((target: View) -> Unit)? = null

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (child.visibility != View.VISIBLE) return
        if (target is PlayingSpectrumView) return
        onBackdropContentInvalidated?.invoke(target)
    }

    /** 仅当重绘源与顶部采样带相交时，刷新平板顶部玻璃。 */
    fun isDescendantIntersectingTopRegion(target: View, regionBottomPx: Int): Boolean {
        if (regionBottomPx <= 0) return false
        var top = 0f
        var bottom = target.height.toFloat()
        var view = target
        while (view !== this) {
            val parent = view.parent as? View ?: return false
            if (view.rotation != 0f || view.rotationX != 0f || view.rotationY != 0f) return true
            val scale = view.scaleY
            val offset = view.top + view.translationY - parent.scrollY + view.pivotY * (1f - scale)
            val transformedTop = top * scale + offset
            val transformedBottom = bottom * scale + offset
            top = minOf(transformedTop, transformedBottom)
            bottom = maxOf(transformedTop, transformedBottom)
            view = parent
        }
        return top < regionBottomPx && bottom > 0f
    }

    /**
     * 零分配判断重绘源是否与容器底部 [bottomRegionHeightPx] 区域存在交集，
     * 避免顶部动画（如每日推荐 Lottie）高频重绘误触发底部磨砂重录。
     */
    fun isDescendantIntersectingBottomRegion(target: View, bottomRegionHeightPx: Int): Boolean {
        if (height <= 0 || bottomRegionHeightPx <= 0) return false
        if (target === this) return true

        var yOffset = 0f
        var current: View? = target
        while (current != null && current !== this) {
            yOffset += current.top - current.scrollY + current.translationY
            current = current.parent as? View ?: return false
        }
        if (current !== this) return false

        val targetBottom = yOffset + target.height
        return targetBottom >= height - bottomRegionHeightPx
    }

    /**
     * 零分配判断重绘源是否与容器左侧 [leftRegionWidthPx] 区域存在交集，
     * 用于横屏左侧导航栏与左下角封面岛的实时玻璃重录。
     */
    fun isDescendantIntersectingLeftRegion(target: View, leftRegionWidthPx: Int): Boolean {
        if (width <= 0 || leftRegionWidthPx <= 0) return false
        if (target === this) return true

        var xOffset = 0f
        var current: View? = target
        while (current != null && current !== this) {
            xOffset += current.left - current.scrollX + current.translationX
            current = current.parent as? View ?: return false
        }
        if (current !== this) return false

        return xOffset <= leftRegionWidthPx
    }
}
