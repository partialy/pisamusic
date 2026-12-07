package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout

/**
 * Vertical wrap-content sheet with one bounded scrollable body.
 * Fixed children after the body are the footer and have priority over the header.
 * Mark the direct scrollable child with android:tag="pm_sheet_body".
 */
class PmSheetLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val body = (0 until childCount).map(::getChildAt)
            .firstOrNull { it.tag == BODY_TAG && it.visibility != View.GONE }
        if (body == null || MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val bodyIndex = indexOfChild(body)
        val fixed = (0 until childCount).map(::getChildAt)
            .filter { it !== body && it.visibility != View.GONE }
        val freeHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        fixed.forEach { measureChildWithMargins(it, widthMeasureSpec, 0, freeHeight, 0) }

        // First reserve the actual footer, then the header. On constrained windows
        // this protects the actions even when the fixed areas themselves are too tall.
        var remaining = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom)
            .coerceAtLeast(0)
        val originals = mutableListOf<Pair<LayoutParams, Int>>()
        fun reserve(child: View) {
            val params = child.layoutParams as LayoutParams
            val margins = params.topMargin + params.bottomMargin
            val height = minOf(child.measuredHeight, (remaining - margins).coerceAtLeast(0))
            originals += params to params.height
            params.height = height
            remaining = (remaining - height - margins).coerceAtLeast(0)
        }
        try {
            fixed.filter { indexOfChild(it) > bodyIndex }.forEach(::reserve)
            fixed.filter { indexOfChild(it) < bodyIndex }.forEach(::reserve)

            val params = body.layoutParams as LayoutParams
            val available = (remaining - params.topMargin - params.bottomMargin).coerceAtLeast(0)
            val width = getChildMeasureSpec(
                widthMeasureSpec, paddingLeft + paddingRight + params.leftMargin + params.rightMargin,
                params.width,
            )
            val cap = if (params.height >= 0) minOf(available, params.height) else available
            body.measure(width, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))

            // The normal LinearLayout pass now sees the allocated heights rather than
            // an unconstrained list. Keep the original declarations for later resizes.
            originals += params to params.height
            params.height = body.measuredHeight
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } finally {
            originals.forEach { (params, height) -> params.height = height }
        }
    }

    companion object {
        private const val BODY_TAG = "pm_sheet_body"
    }
}
