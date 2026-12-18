package cn.partialy.pm.ui.guide

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 挂载于 Activity 根级 `decorView` 的聚焦式功能引导覆盖层。
 * - 三层结构：真实页面（底） → 镂空遮罩（中） → 带指向箭头的原生提示卡片（顶）；
 * - 支持 `BlockAll` 与 `PassThroughTarget`（透传点击、拖动、长按等真实手势至高亮目标）；
 * - 自动适配状态栏 / 导航栏 / 刘海安全区、昼夜主题切换及系统返回键。
 */
@SuppressLint("ViewConstructor")
internal class PmFeatureGuideOverlay(
    private val activity: Activity,
    val spec: FeatureGuideSpec,
    private val onDismissed: (GuideDismissReason) -> Unit,
) : FrameLayout(activity) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    private val maskView = FeatureGuideMaskView(context)
    private val bubbleCard = GuideBubbleCardView(context)
    private val overlayLoc = IntArray(2)
    private val targetLoc = IntArray(2)
    private val cardHitRect = RectF()

    private var safeInsetLeft = 0
    private var safeInsetTop = 0
    private var safeInsetRight = 0
    private var safeInsetBottom = 0

    private var shownAnimated = false
    private var dismissed = false
    private var lastTargetSignature: Int = 0
    private var backCallback: OnBackPressedCallback? = null

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (!dismissed && isAttachedToWindow) {
            recomputeGeometry(allowEnterAnimation = false)
        }
        true
    }

    init {
        id = R.id.tag_pm_feature_guide_overlay
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false

        maskView.setScrimAlpha(spec.scrimAlpha)
        addView(maskView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        bubbleCard.bind(
            title = spec.title,
            message = spec.message,
            confirmText = spec.confirmText,
            showCloseButton = spec.showCloseButton,
            onClose = { dismiss(GuideDismissReason.CloseButton) },
            onConfirm = { dismiss(GuideDismissReason.ConfirmButton) },
        )
        bubbleCard.visibility = INVISIBLE
        addView(bubbleCard, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            if (safeInsetLeft != bars.left ||
                safeInsetTop != bars.top ||
                safeInsetRight != bars.right ||
                safeInsetBottom != bars.bottom
            ) {
                safeInsetLeft = bars.left
                safeInsetTop = bars.top
                safeInsetRight = bars.right
                safeInsetBottom = bars.bottom
                lastTargetSignature = 0
                recomputeGeometry(allowEnterAnimation = false)
            }
            insets
        }
    }

    fun attachToActivity(): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val decor = activity.window?.decorView as? ViewGroup ?: return false
        if (!decor.isAttachedToWindow) return false

        decor.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        decor.setTag(R.id.tag_pm_feature_guide_overlay, this)
        ViewCompat.requestApplyInsets(this)

        if (activity is ComponentActivity) {
            val cb = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    dismiss(GuideDismissReason.BackPressed)
                }
            }
            backCallback = cb
            activity.onBackPressedDispatcher.addCallback(cb)
        }

        viewTreeObserver.addOnPreDrawListener(preDrawListener)
        post {
            if (!dismissed && isAttachedToWindow) {
                if (!recomputeGeometry(allowEnterAnimation = true)) {
                    dismiss(GuideDismissReason.TargetUnavailable, immediate = true)
                }
            }
        }
        return true
    }

    fun dismiss(reason: GuideDismissReason, immediate: Boolean = false) {
        if (dismissed) return
        dismissed = true
        detachListeners()

        val finalizeRemoval = {
            val decor = activity.window?.decorView as? ViewGroup
            if (decor?.getTag(R.id.tag_pm_feature_guide_overlay) === this) {
                decor.setTag(R.id.tag_pm_feature_guide_overlay, null)
            }
            (parent as? ViewGroup)?.removeView(this)
            onDismissed(reason)
        }

        if (immediate || !isAttachedToWindow) {
            finalizeRemoval()
        } else {
            FeatureGuideMotion.animateExit(this) {
                finalizeRemoval()
            }
        }
    }

    fun isShowing(): Boolean = !dismissed && isAttachedToWindow

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (dismissed) return false

        // 1. 卡片区域始终由卡片内部控件优先处理
        if (bubbleCard.visibility == VISIBLE) {
            cardHitRect.set(
                bubbleCard.left.toFloat(),
                bubbleCard.top.toFloat(),
                bubbleCard.right.toFloat(),
                bubbleCard.bottom.toFloat(),
            )
            if (cardHitRect.contains(ev.x, ev.y)) {
                return super.dispatchTouchEvent(ev)
            }
        }

        // 2. 高亮目标区域透传：返回 false，使底层真实 View 直接收到 DOWN/MOVE/UP/长按
        if (spec.interaction == GuideInteraction.PassThroughTarget &&
            maskView.containsPointInTargets(ev.x, ev.y)
        ) {
            return false
        }

        // 3. 其他遮罩区域统一消费，防止误触穿透到背景页面
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        maskView.refreshThemeColors()
        bubbleCard.refreshThemeColors()
        lastTargetSignature = 0
        post {
            if (!dismissed && isAttachedToWindow) {
                recomputeGeometry(allowEnterAnimation = false)
            }
        }
    }

    override fun onDetachedFromWindow() {
        detachListeners()
        super.onDetachedFromWindow()
    }

    private fun detachListeners() {
        backCallback?.remove()
        backCallback = null
        if (viewTreeObserver.isAlive) {
            viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
    }

    private fun recomputeGeometry(allowEnterAnimation: Boolean): Boolean {
        if (width <= 0 || height <= 0) return false
        getLocationInWindow(overlayLoc)

        val defaultStrokeColor = ContextCompat.getColor(context, R.color.pm_feature_guide_highlight_stroke)
        val resolved = ArrayList<FeatureGuideMaskView.ResolvedTarget>(spec.targets.size)
        val boundsList = ArrayList<GuideBounds>(spec.targets.size)
        var sig = 17

        for (target in spec.targets) {
            val v = target.view
            if (!v.isAttachedToWindow || !v.isShown || v.width <= 0 || v.height <= 0) continue
            v.getLocationInWindow(targetLoc)
            val left = (targetLoc[0] - overlayLoc[0]).toFloat()
            val top = (targetLoc[1] - overlayLoc[1]).toFloat()
            val padPx = dpF(target.paddingDp.coerceAtLeast(0f))
            val expanded = GuideBounds(
                left = left,
                top = top,
                right = left + v.width,
                bottom = top + v.height,
            ).expand(padPx)

            resolved.add(
                FeatureGuideMaskView.ResolvedTarget(
                    bounds = expanded,
                    shape = target.shape,
                    strokeColor = target.strokeColor ?: defaultStrokeColor,
                    strokeWidthPx = dpF(target.strokeWidthDp.coerceAtLeast(0f)),
                ),
            )
            boundsList.add(expanded)
            sig = 31 * sig + expanded.left.roundToInt()
            sig = 31 * sig + expanded.top.roundToInt()
            sig = 31 * sig + expanded.right.roundToInt()
            sig = 31 * sig + expanded.bottom.roundToInt()
        }

        if (boundsList.isEmpty()) return false
        if (sig == lastTargetSignature && shownAnimated) return true
        lastTargetSignature = sig

        maskView.updateTargets(resolved)

        val marginH = dpF(16f)
        val marginV = dpF(12f)
        val safeArea = GuideBounds(
            left = safeInsetLeft + marginH,
            top = safeInsetTop + marginV,
            right = (width - safeInsetRight - marginH).coerceAtLeast(safeInsetLeft + marginH + dpF(160f)),
            bottom = (height - safeInsetBottom - marginV).coerceAtLeast(safeInsetTop + marginV + dpF(120f)),
        )

        val cardWidthPx = minOf(safeArea.width.roundToInt(), dp(328f)).coerceAtLeast(dp(200f))
        val union = FeatureGuidePositioner.unionBounds(boundsList)
        // 气泡 View 四周自带 8dp 阴影留白，gapPx=2dp 时箭头尖端距高亮描边恰好约 10dp，指向紧凑不贴边
        val gapPx = dpF(2f)

        fun measureCardAtWidth(direction: GuideArrowDirection, widthPx: Int): Pair<Float, Float> {
            bubbleCard.setArrowConfig(direction, widthPx * 0.5f)
            bubbleCard.measure(
                MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(safeArea.height.roundToInt().coerceAtLeast(1), MeasureSpec.AT_MOST),
            )
            return widthPx.toFloat() to bubbleCard.measuredHeight.toFloat()
        }

        // 先按推断方向以 EXACTLY 宽度测量，保证测量尺寸与最终 LayoutParams 完全一致
        val preDirection = when (
            FeatureGuidePositioner.resolvePlacement(
                preferred = spec.placement,
                targetUnion = union,
                safeArea = safeArea,
                cardWidth = cardWidthPx.toFloat(),
                cardHeight = dpF(150f),
                gapPx = gapPx,
            )
        ) {
            GuidePlacement.Above -> GuideArrowDirection.Bottom
            GuidePlacement.Below -> GuideArrowDirection.Top
            GuidePlacement.Left -> GuideArrowDirection.Right
            GuidePlacement.Right -> GuideArrowDirection.Left
            GuidePlacement.Auto -> GuideArrowDirection.Bottom
        }
        var (cardW, cardH) = measureCardAtWidth(preDirection, cardWidthPx)

        var result = FeatureGuidePositioner.compute(
            preferred = spec.placement,
            targets = boundsList,
            safeArea = safeArea,
            cardWidth = cardW,
            cardHeight = cardH,
            gapPx = gapPx,
            arrowEdgeMarginPx = dpF(32f),
        )
        if (result.arrowDirection != preDirection) {
            val remeasured = measureCardAtWidth(result.arrowDirection, cardWidthPx)
            cardW = remeasured.first
            cardH = remeasured.second
            result = FeatureGuidePositioner.compute(
                preferred = spec.placement,
                targets = boundsList,
                safeArea = safeArea,
                cardWidth = cardW,
                cardHeight = cardH,
                gapPx = gapPx,
                arrowEdgeMarginPx = dpF(32f),
            )
        }

        bubbleCard.setArrowConfig(result.arrowDirection, result.arrowOffsetPx)
        bubbleCard.updateLayoutParamsIfNeeded(
            leftMargin = result.cardLeft.roundToInt(),
            topMargin = result.cardTop.roundToInt(),
            maxWidth = cardWidthPx,
        )

        if (allowEnterAnimation && !shownAnimated) {
            shownAnimated = true
            bubbleCard.visibility = VISIBLE
            FeatureGuideMotion.animateEnter(
                maskView = maskView,
                cardView = bubbleCard,
                arrowDirection = result.arrowDirection,
                shiftPx = dpF(12f),
            )
        } else if (bubbleCard.visibility != VISIBLE) {
            bubbleCard.visibility = VISIBLE
        }
        return true
    }

    private fun GuideBubbleCardView.updateLayoutParamsIfNeeded(
        leftMargin: Int,
        topMargin: Int,
        maxWidth: Int,
    ) {
        val lp = layoutParams as LayoutParams
        val changed = lp.leftMargin != leftMargin || lp.topMargin != topMargin || lp.width != maxWidth
        if (changed) {
            lp.width = maxWidth
            lp.height = LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = leftMargin
            lp.topMargin = topMargin
            layoutParams = lp
        }
    }

    /**
     * 原生气泡提示卡片：将圆角卡片本体与指向三角箭头合绘为单一 Path，
     * 共享日夜底色、细描边与柔和阴影，避免拼接缝隙。
     */
    private class GuideBubbleCardView(context: Context) : FrameLayout(context) {
        private val density = resources.displayMetrics.density
        private fun dp(value: Float): Int = (value * density).roundToInt()
        private fun dpF(value: Float): Float = value * density

        private val cornerRadiusPx = dpF(18f)
        private val arrowHalfWidthPx = dpF(8.5f)
        private val arrowHeightPx = dpF(8.5f)
        private val shadowPadPx = dp(8f)

        private var arrowDirection: GuideArrowDirection = GuideArrowDirection.Bottom
        private var arrowOffsetPx: Float = 0f

        private val bubblePath = Path()
        private val bodyRect = RectF()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(1f)
        }

        private val contentContainer: LinearLayout
        private val titleView: TextView
        private val closeBtn: ImageButton
        private val messageView: TextView
        private val confirmBtn: TextView

        init {
            setWillNotDraw(false)
            clipChildren = false
            clipToPadding = false

            contentContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18f), dp(15f), dp(16f), dp(16f))
            }

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
            }
            closeBtn = ImageButton(context).apply {
                setImageResource(R.drawable.ic_close_24dp)
                background = null
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                contentDescription = context.getString(R.string.guide_action_close_desc)
                setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            }
            headerRow.addView(
                titleView,
                LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8f)
                },
            )
            headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(32f), dp(32f)))

            messageView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.35f)
            }

            confirmBtn = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(96f)
                minHeight = dp(38f)
                setPadding(dp(22f), dp(8f), dp(22f), dp(8f))
                isClickable = true
                isFocusable = true
            }

            contentContainer.addView(
                headerRow,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
            contentContainer.addView(
                messageView,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(7f)
                },
            )
            contentContainer.addView(
                confirmBtn,
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(14f)
                    gravity = Gravity.END
                },
            )

            addView(contentContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            refreshThemeColors()
            updateDirectionalPadding()
        }

        fun bind(
            title: CharSequence,
            message: CharSequence,
            confirmText: CharSequence?,
            showCloseButton: Boolean,
            onClose: () -> Unit,
            onConfirm: () -> Unit,
        ) {
            titleView.text = title
            messageView.text = message
            closeBtn.isVisible = showCloseButton
            closeBtn.setOnClickListener { onClose() }

            val btnLabel = confirmText?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.guide_action_confirm_default)
            confirmBtn.text = btnLabel
            confirmBtn.isVisible = true
            confirmBtn.setOnClickListener { onConfirm() }
        }

        fun setArrowConfig(direction: GuideArrowDirection, offsetPx: Float) {
            val dirChanged = arrowDirection != direction
            val offsetChanged = abs(arrowOffsetPx - offsetPx) > 0.5f
            arrowDirection = direction
            arrowOffsetPx = offsetPx
            if (dirChanged) {
                updateDirectionalPadding()
            }
            if (dirChanged || offsetChanged) {
                rebuildBubblePath()
                invalidate()
            }
        }

        fun refreshThemeColors() {
            val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            fillPaint.color = ContextCompat.getColor(context, R.color.pm_feature_guide_card_bg)
            fillPaint.setShadowLayer(
                dpF(10f),
                0f,
                dpF(3f),
                if (night) 0x66000000 else 0x260F172A,
            )
            strokePaint.color = ContextCompat.getColor(context, R.color.pm_feature_guide_card_stroke)
            titleView.setTextColor(ContextCompat.getColor(context, R.color.pm_feature_guide_title))
            messageView.setTextColor(ContextCompat.getColor(context, R.color.pm_feature_guide_message))
            closeBtn.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.pm_feature_guide_close_icon),
            )
            confirmBtn.setTextColor(ContextCompat.getColor(context, R.color.pm_feature_guide_confirm_text))
            confirmBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(19f)
                setColor(ContextCompat.getColor(context, R.color.pm_feature_guide_confirm_bg))
            }
            invalidate()
        }

        private fun updateDirectionalPadding() {
            val arrowExtra = arrowHeightPx.roundToInt()
            val padL = shadowPadPx + if (arrowDirection == GuideArrowDirection.Left) arrowExtra else 0
            val padT = shadowPadPx + if (arrowDirection == GuideArrowDirection.Top) arrowExtra else 0
            val padR = shadowPadPx + if (arrowDirection == GuideArrowDirection.Right) arrowExtra else 0
            val padB = shadowPadPx + if (arrowDirection == GuideArrowDirection.Bottom) arrowExtra else 0
            setPadding(padL, padT, padR, padB)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildBubblePath()
        }

        private fun rebuildBubblePath() {
            bubblePath.rewind()
            if (width <= 0 || height <= 0) return

            val l = paddingLeft.toFloat()
            val t = paddingTop.toFloat()
            val r = (width - paddingRight).toFloat()
            val b = (height - paddingBottom).toFloat()
            if (r <= l || b <= t) return

            bodyRect.set(l, t, r, b)
            bubblePath.addRoundRect(bodyRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

            val ah = arrowHeightPx
            val aw = arrowHalfWidthPx
            when (arrowDirection) {
                GuideArrowDirection.Bottom -> {
                    val cx = arrowOffsetPx.coerceIn(l + cornerRadiusPx + aw, r - cornerRadiusPx - aw)
                    val tipY = b + ah
                    val arrow = Path().apply {
                        moveTo(cx - aw, b - 1f)
                        lineTo(cx, tipY)
                        lineTo(cx + aw, b - 1f)
                        close()
                    }
                    bubblePath.op(arrow, Path.Op.UNION)
                }
                GuideArrowDirection.Top -> {
                    val cx = arrowOffsetPx.coerceIn(l + cornerRadiusPx + aw, r - cornerRadiusPx - aw)
                    val tipY = t - ah
                    val arrow = Path().apply {
                        moveTo(cx - aw, t + 1f)
                        lineTo(cx, tipY)
                        lineTo(cx + aw, t + 1f)
                        close()
                    }
                    bubblePath.op(arrow, Path.Op.UNION)
                }
                GuideArrowDirection.Left -> {
                    val cy = arrowOffsetPx.coerceIn(t + cornerRadiusPx + aw, b - cornerRadiusPx - aw)
                    val tipX = l - ah
                    val arrow = Path().apply {
                        moveTo(l + 1f, cy - aw)
                        lineTo(tipX, cy)
                        lineTo(l + 1f, cy + aw)
                        close()
                    }
                    bubblePath.op(arrow, Path.Op.UNION)
                }
                GuideArrowDirection.Right -> {
                    val cy = arrowOffsetPx.coerceIn(t + cornerRadiusPx + aw, b - cornerRadiusPx - aw)
                    val tipX = r + ah
                    val arrow = Path().apply {
                        moveTo(r - 1f, cy - aw)
                        lineTo(tipX, cy)
                        lineTo(r - 1f, cy + aw)
                        close()
                    }
                    bubblePath.op(arrow, Path.Op.UNION)
                }
                GuideArrowDirection.None -> Unit
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (bubblePath.isEmpty) return
            canvas.drawPath(bubblePath, fillPaint)
            canvas.drawPath(bubblePath, strokePaint)
        }
    }
}
