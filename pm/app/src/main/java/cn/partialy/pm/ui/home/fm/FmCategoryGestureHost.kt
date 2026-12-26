package cn.partialy.pm.ui.home.fm

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** 分类区的横向手势归内部分页，纵向手势交还整页 NestedScrollView。 */
class FmCategoryGestureHost @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var direction = Direction.NONE

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                pointerId = event.getPointerId(0)
                direction = Direction.UNDECIDED
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (direction == Direction.UNDECIDED) {
                    val index = event.findPointerIndex(pointerId)
                    if (index >= 0) {
                        val dx = abs(event.getX(index) - startX)
                        val dy = abs(event.getY(index) - startY)
                        if (maxOf(dx, dy) > touchSlop) {
                            direction = if (dx >= dy) Direction.HORIZONTAL else Direction.VERTICAL
                            if (direction == Direction.VERTICAL) {
                                // 斜向竖滑时同步取消内层分页手势，避免分类页短暂跟手偏移。
                                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                                super.dispatchTouchEvent(cancel)
                                cancel.recycle()
                            }
                        }
                    }
                }
                parent?.requestDisallowInterceptTouchEvent(direction != Direction.VERTICAL)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == pointerId) {
                    val index = if (event.actionIndex == 0) 1 else 0
                    pointerId = event.getPointerId(index)
                    startX = event.getX(index)
                    startY = event.getY(index)
                }
            }
        }
        val handled = if (direction == Direction.VERTICAL) true else super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            (event.actionMasked == MotionEvent.ACTION_DOWN && !handled)
        ) {
            direction = Direction.NONE
            pointerId = MotionEvent.INVALID_POINTER_ID
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // 内部横滑即便到达首尾，也继续保护外层音源分页。
        val disallowParent = when (direction) {
            Direction.UNDECIDED, Direction.HORIZONTAL -> true
            Direction.VERTICAL -> false
            Direction.NONE -> disallowIntercept
        }
        super.requestDisallowInterceptTouchEvent(disallowParent)
    }

    private enum class Direction { NONE, UNDECIDED, HORIZONTAL, VERTICAL }
}
