package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import cn.partialy.pm.R
import kotlin.math.abs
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
    val label: String = "",
    val enabled: Boolean = true,
    val tagStyle: PmSegmentTagStyle? = null,
    @param:DrawableRes val iconRes: Int? = null,
    val contentDescription: String? = null,
)

/** Label and enabled changes must not rebuild or interrupt the shared selection indicator. */
internal fun sameSegmentLayout(previous: List<PmSegmentItem>, next: List<PmSegmentItem>): Boolean =
    previous.size == next.size && previous.indices.all { i ->
        previous[i].id == next[i].id &&
            previous[i].tagStyle == next[i].tagStyle &&
            previous[i].iconRes == next[i].iconRes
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
    val iconSizeDp: Float = 16f,
) {
    companion object {
        val Compact = PmSegmentStyle()
        val Standard = PmSegmentStyle(heightDp = 32f, textSizeSp = 12f, labelPaddingDp = 6f, equalWidth = true)
        val Large = PmSegmentStyle(heightDp = 44f, textSizeSp = 14f, labelPaddingDp = 6f, equalWidth = true)
    }
}

/** 共享胶囊在原生文字按钮下滑动；支持点击 240ms 滑移与按住当前胶囊横向拖动跟手切项。 */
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
    private var dragSettleAnimator: ValueAnimator? = null
    private var indicator: Drawable? = null
    private var selectedColor = 0
    private var normalColor = 0

    // 轻量拖拽跟手状态（不改变原版指示胶囊视觉）
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var dragPressed = false
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var hoveredIndex = -1
    private var dragLeft = 0f
    private var dragWidth = 0f
    private var hasPendingReleaseOrigin = false
    private var pendingFromLeft = 0f
    private var pendingFromRight = 0f

    /** 是否在点击或拖动松手后由组件自动更新选中态；需要业务校验或拦截时设为 false 并手动调用 setSelectedId。 */
    var autoSelect: Boolean = true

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
            value.labelPaddingDp >= 0 && value.textSizeSp > 0 && value.durationMs >= 0 && value.iconSizeDp > 0)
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
            labels.forEachIndexed { i, label ->
                if (label.text.toString() != items[i].label) label.text = items[i].label
                val cd = items[i].contentDescription ?: items[i].label.takeIf { it.isNotEmpty() }
                if (label.contentDescription != cd) label.contentDescription = cd
            }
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
            if (!animate) {
                stopMotion()
                render(targetWeights())
            }
            return
        }
        val previous = selectedId
        selectedId = next
        val fromDrag = hasPendingReleaseOrigin
        val releaseLeft = pendingFromLeft
        val releaseRight = pendingFromRight
        stopMotion()
        updateSelectionSemantics()
        val target = targetWeights()
        if (!animate || previous == null || next == null || !isLaidOut || !isShown ||
            !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || style.durationMs == 0L) {
            render(target)
            return
        }
        if (fromDrag) {
            val targetLabel = labels.getOrNull(items.indexOfFirst { it.id == next })
            if (targetLabel != null && targetLabel.width > 0) {
                startSettleFromBounds(releaseLeft, releaseRight, targetLabel.left.toFloat(), targetLabel.right.toFloat(), target)
                return
            }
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
        dragSettleAnimator?.cancel()
        dragSettleAnimator = null
        dragPressed = false
        dragging = false
        hoveredIndex = -1
        hasPendingReleaseOrigin = false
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
                contentDescription = item.contentDescription ?: item.label.takeIf { it.isNotEmpty() }
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSizeSp)
                val pad = dp(style.labelPaddingDp)
                setPaddingRelative(pad, 0, pad, 0)
                tagBackground = item.tagStyle?.background(context)
                tagTextColor = item.tagStyle?.let { ContextCompat.getColor(context, it.textColorRes) }
                val icon = item.iconRes?.let { ContextCompat.getDrawable(context, it)?.let(DrawableCompat::wrap)?.mutate() }
                bindIcon(icon, dp(style.iconSizeDp), dp(4f))
                setOnClickListener {
                    val current = items.getOrNull(i) ?: return@setOnClickListener
                    if (current.enabled && isEnabled && this@PmSegmentedControl.isEnabled && selectedId != current.id) {
                        if (autoSelect) {
                            setSelectedId(current.id, animate = true)
                        }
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
            val widths = labels.map { it.measureNaturalWidth() }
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
            val color = label.tagTextColor
                ?: ColorUtils.blendARGB(normalColor, selectedColor, value[i].coerceIn(0f, 1f))
            label.setTextColor(color)
            label.setIconTintColor(color)
            label.alpha = if (isEnabled && items[i].enabled) 1f else 0.45f
        }
        invalidate()
    }

    private fun findLabelIndexAt(x: Float): Int {
        labels.forEachIndexed { i, label ->
            if (label.width > 0 && x >= label.left && x <= label.right) return i
        }
        return -1
    }

    private fun findNearestLabelIndex(x: Float): Int {
        if (labels.isEmpty()) return -1
        var bestIdx = 0
        var bestDist = abs(x - (labels[0].left + labels[0].right) * 0.5f)
        for (i in 1 until labels.size) {
            val d = abs(x - (labels[i].left + labels[i].right) * 0.5f)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun updateDragVisuals(fingerX: Float) {
        val first = labels.firstOrNull() ?: return
        val last = labels.lastOrNull() ?: return
        val nearestIdx = findNearestLabelIndex(fingerX)
        val nearest = labels.getOrNull(nearestIdx) ?: return
        dragWidth = nearest.width.toFloat().coerceAtLeast(1f)
        val minLeft = first.left.toFloat()
        val maxLeft = (last.right - dragWidth).coerceAtLeast(minLeft)
        dragLeft = (fingerX - dragWidth * 0.5f).coerceIn(minLeft, maxLeft)

        val dragCenter = dragLeft + dragWidth * 0.5f
        val nextWeights = FloatArray(labels.size) { i ->
            val label = labels[i]
            val center = (label.left + label.right) * 0.5f
            val span = label.width.toFloat().coerceAtLeast(1f)
            (1f - abs(dragCenter - center) / span).coerceIn(0f, 1f)
        }
        render(nextWeights)

        if (nearestIdx != hoveredIndex) {
            hoveredIndex = nearestIdx
            if (items.getOrNull(nearestIdx)?.enabled == true) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    private fun startSettleFromBounds(
        fromLeft: Float,
        fromRight: Float,
        toLeft: Float,
        toRight: Float,
        targetWeights: FloatArray,
    ) {
        dragSettleAnimator?.cancel()
        val startWeights = weights.copyOf()
        dragLeft = fromLeft
        dragWidth = (fromRight - fromLeft).coerceAtLeast(1f)
        dragSettleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = style.durationMs
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { va ->
                val t = va.animatedFraction
                dragLeft = fromLeft + (toLeft - fromLeft) * t
                val curRight = fromRight + (toRight - fromRight) * t
                dragWidth = (curRight - dragLeft).coerceAtLeast(1f)
                render(FloatArray(targetWeights.size) { i -> startWeights[i] + (targetWeights[i] - startWeights[i]) * t })
                if (t >= 1f) {
                    dragSettleAnimator = null
                    render(targetWeights)
                }
            }
            start()
        }
    }

    private fun settleBackToCurrentSelection(fromLeft: Float, fromRight: Float) {
        val selectedLabel = labels.getOrNull(items.indexOfFirst { it.id == selectedId })
        val target = targetWeights()
        if (selectedLabel != null && selectedLabel.width > 0 && ValueAnimator.areAnimatorsEnabled() && style.durationMs > 0L) {
            startSettleFromBounds(fromLeft, fromRight, selectedLabel.left.toFloat(), selectedLabel.right.toFloat(), target)
        } else {
            render(target)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled || items.size < 2) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitIdx = findLabelIndexAt(ev.x)
                val selectedIdx = items.indexOfFirst { it.id == selectedId }
                if (hitIdx >= 0 && hitIdx == selectedIdx) {
                    downX = ev.x
                    downY = ev.y
                    hoveredIndex = hitIdx
                    dragPressed = true
                    dragging = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragPressed) {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (dx > touchSlop * 0.65f && dx > dy) {
                        animator?.cancel()
                        animator = null
                        dragSettleAnimator?.cancel()
                        dragSettleAnimator = null
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        updateDragVisuals(ev.x)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragPressed && !dragging) {
                    dragPressed = false
                    hoveredIndex = -1
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                updateDragVisuals(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val fromLeft = dragLeft
                val fromRight = dragLeft + dragWidth
                val nearestIdx = findNearestLabelIndex(event.x)
                val item = items.getOrNull(nearestIdx)
                val prevSelectedId = selectedId
                dragging = false
                dragPressed = false
                hoveredIndex = -1
                if (item != null && item.enabled && item.id != selectedId) {
                    hasPendingReleaseOrigin = true
                    pendingFromLeft = fromLeft
                    pendingFromRight = fromRight
                    if (autoSelect) {
                        setSelectedId(item.id, animate = true)
                        hasPendingReleaseOrigin = false
                        onItemSelected?.invoke(item)
                    } else {
                        onItemSelected?.invoke(item)
                        hasPendingReleaseOrigin = false
                        // 业务未变更 selectedId（如拦截或拒绝）时，平滑吸附回原选中项
                        if (selectedId == prevSelectedId) {
                            settleBackToCurrentSelection(fromLeft, fromRight)
                        }
                    }
                } else {
                    settleBackToCurrentSelection(fromLeft, fromRight)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val fromLeft = dragLeft
                val fromRight = dragLeft + dragWidth
                dragging = false
                dragPressed = false
                hoveredIndex = -1
                settleBackToCurrentSelection(fromLeft, fromRight)
                return true
            }
        }
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        // 使用实际布局坐标，兼容 RTL、不同宽度和字体缩放。
        if (labels.isNotEmpty()) {
            val top = labels.first().top
            val bottom = labels.first().bottom
            if (bottom > top) {
                if (dragging || dragSettleAnimator?.isRunning == true) {
                    val left = dragLeft.roundToInt()
                    val right = (dragLeft + dragWidth).roundToInt()
                    if (right > left) {
                        indicator?.apply {
                            setBounds(left, top, right, bottom)
                            draw(canvas)
                        }
                    }
                } else if (weights.size == labels.size && weights.sum() > 0f) {
                    var left = 0f
                    var right = 0f
                    labels.forEachIndexed { i, label ->
                        left += label.left * weights[i]
                        right += label.right * weights[i]
                    }
                    if (right > left) {
                        indicator?.apply {
                            setBounds(left.roundToInt(), top, right.roundToInt(), bottom)
                            draw(canvas)
                        }
                    }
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
        if (!isVisible && (animator != null || dragSettleAnimator != null || dragging)) {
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

    /** 两种字重及图标模式均预留稳定空间，切换时胶囊宽度及相邻布局不跳动。 */
    private class SegmentLabel(context: Context) : TextView(context) {
        var tagBackground: Drawable? = null
        var tagTextColor: Int? = null
        private var centeredIcon: Drawable? = null
        private var compoundIcon: Drawable? = null
        private var iconSizePx: Int = 0
        private var lastIconTint: Int? = null

        fun bindIcon(icon: Drawable?, sizePx: Int, gapPx: Int) {
            iconSizePx = sizePx
            lastIconTint = null
            if (icon == null) {
                centeredIcon = null
                compoundIcon = null
                setCompoundDrawablesRelative(null, null, null, null)
                return
            }
            if (text.isNullOrEmpty()) {
                centeredIcon = icon
                compoundIcon = null
                setCompoundDrawablesRelative(null, null, null, null)
            } else {
                centeredIcon = null
                compoundIcon = icon
                icon.setBounds(0, 0, sizePx, sizePx)
                compoundDrawablePadding = gapPx
                setCompoundDrawablesRelative(icon, null, null, null)
            }
        }

        fun setIconTintColor(color: Int) {
            val icon = centeredIcon ?: compoundIcon ?: return
            if (lastIconTint == color) return
            lastIconTint = color
            DrawableCompat.setTint(icon, color)
            invalidate()
        }

        fun measureNaturalWidth(): Int {
            if (centeredIcon != null && text.isNullOrEmpty()) {
                return iconSizePx + compoundPaddingLeft + compoundPaddingRight
            }
            val measurePaint = TextPaint(paint).apply { typeface = Typeface.DEFAULT_BOLD }
            val bold = measurePaint.measureText(text.toString())
            measurePaint.typeface = Typeface.DEFAULT
            val normal = measurePaint.measureText(text.toString())
            return ceil(maxOf(bold, normal)).toInt() + compoundPaddingLeft + compoundPaddingRight
        }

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
            centeredIcon?.let { icon ->
                val left = ((width - iconSizePx) / 2f).roundToInt()
                val top = ((height - iconSizePx) / 2f).roundToInt()
                icon.setBounds(left, top, left + iconSizePx, top + iconSizePx)
                icon.draw(canvas)
                return
            }
            super.onDraw(canvas)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) {
                val width = resolveSize(measureNaturalWidth(), widthMeasureSpec)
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
