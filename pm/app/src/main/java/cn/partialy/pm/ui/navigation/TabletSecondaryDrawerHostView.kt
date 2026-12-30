package cn.partialy.pm.ui.navigation

import android.content.Context
import android.graphics.Outline
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.SideSheetSwipeContainer
import kotlin.math.roundToInt

/**
 * 宿主内二级 Fragment 容器外壳：
 * - 手机/竖屏模式（drawerMode = false）：零开销全屏透传；
 * - 大屏横屏模式（drawerMode = true）：右侧 430dp（最大窗口 90%）圆角抽屉，支持右滑关闭与右侧安全区消费。
 */
internal class TabletSecondaryDrawerHostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : SideSheetSwipeContainer(context, attrs = attrs, defStyleAttr = defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 20f * density
    private val drawerElevationPx = 12f * density
    private var drawerMode = false
    private var exitInputBlocked = false

    override val dismissVelocityPxPerSec: Float get() = 720f * density
    override val followDragAfterTouchSlop: Boolean get() = true
    override val limitDragToWidth: Boolean get() = true

    private val drawerOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            // 右侧圆角延伸至容器外，确保右边缘紧贴屏幕边缘。
            outline.setRoundRect(
                0,
                0,
                view.width + cornerRadiusPx.roundToInt(),
                view.height,
                cornerRadiusPx,
            )
        }
    }

    fun setDrawerMode(enabled: Boolean) {
        if (drawerMode == enabled && layoutParams != null) {
            applyLayoutGravity(enabled)
            return
        }
        drawerMode = enabled
        resetSwipeGesture()
        setExitInputBlocked(false)
        translationX = 0f

        if (enabled) {
            setBackgroundResource(R.color.home_page_bg)
            outlineProvider = drawerOutlineProvider
            clipToOutline = true
            elevation = drawerElevationPx
            isClickable = true
        } else {
            background = null
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = false
            elevation = 0f
            isClickable = false
            if (paddingRight != 0) {
                updatePadding(right = 0)
            }
        }
        applyLayoutGravity(enabled)
        requestLayout()
        invalidateOutline()
    }

    fun resolveDrawerWidthPx(parentWidthFallback: Int): Int {
        if (!drawerMode) {
            return width.takeIf { it > 0 } ?: parentWidthFallback
        }
        val parentWidth = (parent as? View)?.width?.takeIf { it > 0 }
            ?: parentWidthFallback.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        return PmAdaptiveMetrics.computeActivityDrawerWidthPx(parentWidth, density)
    }

    private fun applyLayoutGravity(enabled: Boolean) {
        val lp = layoutParams as? LayoutParams ?: return
        val desiredWidth = if (enabled) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
        val desiredGravity = if (enabled) Gravity.END else Gravity.NO_GRAVITY
        if (lp.width != desiredWidth ||
            lp.height != LayoutParams.MATCH_PARENT ||
            lp.gravity != desiredGravity
        ) {
            lp.width = desiredWidth
            lp.height = LayoutParams.MATCH_PARENT
            lp.gravity = desiredGravity
            layoutParams = lp
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!drawerMode) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
            .takeIf { it > 0 }
            ?: (parent as? View)?.width?.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val drawerWidth = PmAdaptiveMetrics.computeActivityDrawerWidthPx(availableWidth, density)
        val drawerWidthSpec = MeasureSpec.makeMeasureSpec(drawerWidth, MeasureSpec.EXACTLY)
        super.onMeasure(drawerWidthSpec, heightMeasureSpec)
    }

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (!drawerMode) {
            return super.dispatchApplyWindowInsets(insets)
        }
        val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
        val safeInsets = compat.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        if (safeInsets.right != paddingRight) {
            updatePadding(right = safeInsets.right)
        }
        // 在抽屉外壳统一消费水平安全区，避免右侧挖孔二次叠加或左侧挖孔误推抽屉内容。
        val childInsets = if (safeInsets.left > 0 || safeInsets.right > 0) {
            compat.inset(safeInsets.left, 0, safeInsets.right, 0)
        } else {
            compat
        }
        val childPlatformInsets = childInsets.toWindowInsets() ?: insets
        for (i in 0 until childCount) {
            getChildAt(i).dispatchApplyWindowInsets(childPlatformInsets)
        }
        return insets
    }

    fun setExitInputBlocked(blocked: Boolean) {
        if (exitInputBlocked == blocked) return
        exitInputBlocked = blocked
        descendantFocusability = if (blocked) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
        importantForAccessibility = if (blocked) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (blocked) {
            resetSwipeGesture()
            cancelPendingInputEvents()
        }
    }

    fun setBottomChromeOverlap(overlapPx: Int) {
        val resolved = if (drawerMode) overlapPx.coerceAtLeast(0) else 0
        if (paddingBottom != resolved) updatePadding(bottom = resolved)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        exitInputBlocked || (drawerMode && super.onInterceptTouchEvent(event))

    override fun onTouchEvent(event: MotionEvent): Boolean =
        exitInputBlocked || super.onTouchEvent(event)

    override fun settleSwipeBack() {
        onCancelDrag?.invoke()
    }
}
