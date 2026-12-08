package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

/** 11 档固定刻度，拖动只预览，抬手提交；取消时回到已提交值。 */
class PmSpeedScaleView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val density = resources.displayMetrics.density
    private val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary)
    private val onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)
    private val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    private var committed = 10
    private var preview = 10
    private var tracking = false
    var onCommit: ((Int) -> Unit)? = null

    init {
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setStep(step: Int) {
        val next = step.coerceIn(5, 15)
        if (next != committed || !isEnabled) cancelPreview()
        committed = next
        if (!tracking) preview = next
        invalidate()
    }

    fun cancelPreview() {
        tracking = false
        preview = committed
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun inset() = 17f * density
    private fun spacing() = (width - 2 * inset()).coerceAtLeast(1f) / 10f
    private fun center(step: Int) = inset() + (step - 5) * spacing()
    private fun stepAt(x: Float) = (5 + ((x - inset()) / spacing()).roundToInt()).coerceIn(5, 15)
    private fun label(step: Int) = if (step == 10) context.getString(cn.partialy.pm.R.string.playback_tuning_normal)
        else "${step / 10}.${step % 10}x"

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val mid = height / 2f
        val r = 8 * density
        paint.color = onSurface
        paint.alpha = if (isEnabled) 12 else 7
        rect.set(0f, 4 * density, width.toFloat(), height - 4 * density)
        canvas.drawRoundRect(rect, r, r, paint)
        for (step in 5..15) {
            val x = center(step)
            if (step == preview) {
                val half = (spacing() * .48f).coerceAtLeast(12 * density)
                paint.color = primary
                paint.alpha = if (isEnabled) 255 else 85
                rect.set(x-half, 0f, x+half, height.toFloat())
                canvas.drawRoundRect(rect, r, r, paint)
                paint.color = onPrimary
                paint.alpha = 255
            } else {
                paint.color = onSurface
                paint.alpha = if (isEnabled) 130 else 65
            }
            if (step == preview || step in listOf(8, 10, 12)) {
                paint.typeface = if (step == preview) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = (spacing() * .40f).coerceIn(8 * density, 12 * density)
                canvas.drawText(label(step), x, mid - (paint.ascent() + paint.descent()) / 2, paint)
            } else {
                paint.strokeWidth = (if (step == 5 || step == 15) 2.5f else 1.5f) * density
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(x, mid - 6*density, x, mid + 6*density, paint)
            }
        }
    }

    private fun previewUserStep(step: Int) {
        val next = step.coerceIn(5, 15)
        if (next == preview) return
        preview = next
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun commit(step: Int) {
        if (!isEnabled) return
        previewUserStep(step)
        if (preview != committed) {
            committed = preview
            onCommit?.invoke(committed)
        }
        invalidate()
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                parent?.requestDisallowInterceptTouchEvent(true)
                previewUserStep(stepAt(event.x))
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                previewUserStep(stepAt(event.x))
            }
            MotionEvent.ACTION_UP -> if (tracking) {
                tracking = false
                parent?.requestDisallowInterceptTouchEvent(false)
                commit(stepAt(event.x))
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> cancelPreview()
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isEnabled && keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            commit(committed + if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.SeekBar::class.java.name
        info.contentDescription = context.getString(cn.partialy.pm.R.string.playback_tuning_speed) + " " + label(committed)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, .5f, 1.5f, committed / 10f)
        if (isEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        if (isEnabled) when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { commit(committed + 1); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { commit(committed - 1); return true }
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val value = args?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                if (!value.isFinite()) return false
                commit((value * 10).roundToInt())
                return true
            }
        }
        return super.performAccessibilityAction(action, args)
    }
}
