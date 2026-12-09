package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import cn.partialy.pm.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 可选彩色短标签，复用调用方的语义色资源而不覆盖共享滑块。 */
data class PmSegmentTagStyle(
    @param:ColorRes val textColorRes: Int,
    @param:ColorRes val fillColorRes: Int,
    @param:ColorRes val borderColorRes: Int,
) {
    fun background(context: Context) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = 4f * context.resources.displayMetrics.density
        setColor(ContextCompat.getColor(context, fillColorRes))
        setStroke((context.resources.displayMetrics.density * 0.5f).roundToInt().coerceAtLeast(1),
            ContextCompat.getColor(context, borderColorRes))
    }
}

data class PmSegmentItem(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val tagStyle: PmSegmentTagStyle? = null,
)

/** Label and enabled changes must not rebuild or interrupt the shared selection indicator. */
internal fun sameSegmentLayout(previous: List<PmSegmentItem>, next: List<PmSegmentItem>): Boolean =
    previous.size == next.size && previous.indices.all { i ->
        previous[i].id == next[i].id && previous[i].tagStyle == next[i].tagStyle
    }

/** 互斥分段控件样式；尺寸、颜色及描边均可按页面语义配置。 */
data class PmSegmentStyle(
    val heightDp: Float = 28f,
    val insetDp: Float = 2f,
    val spacingDp: Float = 2f,
    val labelPaddingDp: Float = 11f,
    val textSizeSp: Float = 11.5f,
    val equalWidth: Boolean = false,
    @param:DrawableRes val trackBackgroundRes: Int = R.drawable.bg_pm_segment_track,
    @param:DrawableRes val indicatorBackgroundRes: Int = R.drawable.bg_pm_segment_indicator,
    @param:ColorRes val selectedTextColorRes: Int = R.color.search_text_primary,
    @param:ColorRes val normalTextColorRes: Int = R.color.search_text_secondary,
    val durationMs: Long = 240L,
) {
    companion object {
        val Compact = PmSegmentStyle()
        val Standard = PmSegmentStyle(heightDp = 32f, textSizeSp = 12f, labelPaddingDp = 6f, equalWidth = true)
        val Large = PmSegmentStyle(heightDp = 44f, textSizeSp = 14f, labelPaddingDp = 6f, equalWidth = true)
    }
}

/** 共享胶囊在原生文字按钮下滑动；选中状态由调用方驱动，首绑与离屏恢复不播放动画。 */
class PmSegmentedControl @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private var style = PmSegmentStyle()
    private var items = emptyList<PmSegmentItem>()
    private val labels = mutableListOf<SegmentLabel>()
    private var selectedId: String? = null
    // 权重同时决定背景边界与文字颜色，中断时保留当前显示位置。
    private var weights = FloatArray(0)
    private var animator: ValueAnimator? = null
    private var indicator: Drawable? = null
    private var selectedColor = 0
    private var normalColor = 0

    var onItemSelected: ((PmSegmentItem) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyStyle()
    }

    fun currentSelectedId(): String? = selectedId

    fun setStyle(value: PmSegmentStyle) {
        require(value.heightDp > 2 * value.insetDp && value.insetDp >= 0 && value.spacingDp >= 0 &&
            value.labelPaddingDp >= 0 && value.textSizeSp > 0 && value.durationMs >= 0)
        if (style == value) return
        style = value
        stopMotion()
        applyStyle()
        rebuild()
    }

    fun submitItems(value: List<PmSegmentItem>, selectedId: String?, animate: Boolean = true) {
        require(value.map { it.id }.distinct().size == value.size) { "Segment IDs must be unique" }
        if (sameSegmentLayout(items, value)) {
            items = value.toList()
            labels.forEachIndexed { i, label -> if (label.text.toString() != items[i].label) label.text = items[i].label }
            updateEnabledStates()
            setSelectedId(selectedId, animate)
            render(weights)
            return
        }
        stopMotion()
        items = value.toList()
        this.selectedId = validSelection(selectedId)
        rebuild()
    }

    fun setSelectedId(id: String?, animate: Boolean = true) {
        val next = validSelection(id)
        if (next == selectedId) {
            if (!animate) { stopMotion(); render(targetWeights()) }
            return
        }
        val previous = selectedId
        selectedId = next
        stopMotion()
        updateSelectionSemantics()
        val target = targetWeights()
        if (!animate || previous == null || next == null || !isLaidOut || !isShown ||
            !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || style.durationMs == 0L) {
            render(target)
            return
        }
        val start = weights.copyOf()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = style.durationMs
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { animation ->
                val t = animation.animatedFraction
                render(FloatArray(target.size) { i -> start[i] + (target[i] - start[i]) * t })
            }
            start()
        }
    }

    private fun validSelection(id: String?) = id?.takeIf { key -> items.any { it.id == key } }
    private fun targetWeights() = FloatArray(items.size) { if (items[it].id == selectedId) 1f else 0f }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
    }

    private fun applyStyle() {
        setBackgroundResource(style.trackBackgroundRes)
        indicator = ContextCompat.getDrawable(context, style.indicatorBackgroundRes)?.mutate()
        selectedColor = ContextCompat.getColor(context, style.selectedTextColorRes)
        normalColor = ContextCompat.getColor(context, style.normalTextColorRes)
        val inset = dp(style.insetDp)
        setPaddingRelative(inset, inset, inset, inset)
        minimumHeight = dp(style.heightDp)
    }

    private fun rebuild() {
        removeAllViews()
        labels.clear()
        items.forEachIndexed { i, item ->
            val label = SegmentLabel(context).apply {
                text = item.label
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSizeSp)
                val pad = dp(style.labelPaddingDp)
                setPaddingRelative(pad, 0, pad, 0)
                tagBackground = item.tagStyle?.background(context)
                tagTextColor = item.tagStyle?.let { ContextCompat.getColor(context, it.textColorRes) }
                setOnClickListener {
                    val current = items.getOrNull(i) ?: return@setOnClickListener
                    if (current.enabled && isEnabled && this@PmSegmentedControl.isEnabled && selectedId != current.id) {
                        // 业务接受后由 setSelectedId 驱动动画，不抢占业务状态。
                        onItemSelected?.invoke(current)
                    }
                }
            }
            labels.add(label)
            addView(label, LayoutParams(
                if (style.equalWidth) 0 else LayoutParams.WRAP_CONTENT,
                LayoutParams.MATCH_PARENT,
                if (style.equalWidth) 1f else 0f,
            ).apply { if (i > 0) marginStart = dp(style.spacingDp) })
        }
        updateEnabledStates()
        updateSelectionSemantics()
        render(targetWeights())
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (childCount == 0) return
        updateEnabledStates()
        render(weights)
    }

    // A horizontal scroll host measures its child with UNSPECIFIED width. Reserve the
    // bold/normal text widths so long lists never collapse into zero-width weighted labels.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthSpec = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED && labels.isNotEmpty()) {
            val widths = labels.map { label ->
                val paint = TextPaint(label.paint).apply { typeface = Typeface.DEFAULT_BOLD }
                val bold = paint.measureText(label.text.toString())
                paint.typeface = Typeface.DEFAULT
                ceil(maxOf(bold, paint.measureText(label.text.toString()))).toInt() +
                    label.compoundPaddingLeft + label.compoundPaddingRight
            }
            val content = if (style.equalWidth) widths.maxOrNull()!! * widths.size else widths.sum()
            val natural = paddingLeft + paddingRight + content + dp(style.spacingDp) * (labels.size - 1)
            MeasureSpec.makeMeasureSpec(maxOf(suggestedMinimumWidth, natural), MeasureSpec.EXACTLY)
        } else widthMeasureSpec
        super.onMeasure(widthSpec, heightMeasureSpec)
    }

    private fun updateEnabledStates() {
        labels.forEachIndexed { i, label ->
            val enabled = isEnabled && items[i].enabled
            label.isEnabled = enabled
            label.isClickable = enabled
            label.isFocusable = enabled
        }
    }

    private fun updateSelectionSemantics() {
        labels.forEachIndexed { i, label ->
            label.isSelected = items[i].id == selectedId
            label.setTypeface(Typeface.DEFAULT, if (label.isSelected || items[i].tagStyle != null) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun render(value: FloatArray) {
        weights = value
        labels.forEachIndexed { i, label ->
            label.setTextColor(label.tagTextColor
                ?: ColorUtils.blendARGB(normalColor, selectedColor, value[i].coerceIn(0f, 1f)))
            label.alpha = if (isEnabled && items[i].enabled) 1f else 0.45f
        }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        // 使用实际布局坐标，兼容 RTL、不同宽度和字体缩放。
        if (labels.isNotEmpty() && weights.size == labels.size && weights.sum() > 0f) {
            var left = 0f
            var right = 0f
            labels.forEachIndexed { i, label ->
                left += label.left * weights[i]
                right += label.right * weights[i]
            }
            val top = labels.first().top
            val bottom = labels.first().bottom
            if (right > left && bottom > top) {
                indicator?.apply {
                    setBounds(left.roundToInt(), top, right.roundToInt(), bottom)
                    draw(canvas)
                }
            }
        }
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        render(targetWeights())
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible && animator != null) {
            stopMotion()
            render(targetWeights())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        stopMotion()
        applyStyle()
        rebuild()
    }

    private fun dp(value: Float) = (value * resources.displayMetrics.density).roundToInt()

    /** 两种字重都预留空间，切换时胶囊宽度及相邻布局不跳动。 */
    private class SegmentLabel(context: Context) : TextView(context) {
        var tagBackground: Drawable? = null
        var tagTextColor: Int? = null

        override fun onDraw(canvas: Canvas) {
            tagBackground?.let { tag ->
                val density = resources.displayMetrics.density
                val halfWidth = paint.measureText(text.toString()) / 2f + 5f * density
                val halfHeight = (paint.fontMetrics.descent - paint.fontMetrics.ascent) / 2f + 2f * density
                val cx = width / 2f
                val cy = height / 2f
                tag.setBounds(
                    (cx - halfWidth).roundToInt().coerceAtLeast(0),
                    (cy - halfHeight).roundToInt().coerceAtLeast(0),
                    (cx + halfWidth).roundToInt().coerceAtMost(width),
                    (cy + halfHeight).roundToInt().coerceAtMost(height),
                )
                tag.draw(canvas)
            }
            super.onDraw(canvas)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) {
                val measurePaint = TextPaint(paint).apply { typeface = Typeface.DEFAULT_BOLD }
                val bold = measurePaint.measureText(text.toString())
                measurePaint.typeface = Typeface.DEFAULT
                val normal = measurePaint.measureText(text.toString())
                val needed = ceil(maxOf(bold, normal)).toInt() + compoundPaddingLeft + compoundPaddingRight
                val width = resolveSize(needed, widthMeasureSpec)
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            } else {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = "android.widget.RadioButton"
            info.isCheckable = true
            info.isChecked = isSelected
        }
    }
}
