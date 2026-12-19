package cn.partialy.pm.ui.widget.anchoredmenu

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow
import cn.partialy.pm.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** 对外暴露的锚点弹窗句柄，供页面在 onDestroy / onDestroyView 等时机清理。 */
interface PmAnchoredPopupHandle {
    val isShowing: Boolean
    val isClosing: Boolean
    fun dismiss()
    fun dismissImmediate()
}

enum class PmAnchoredHorizontalAlign {
    START,
    END,
}

enum class PmAnchoredVerticalPlacement {
    AUTO,
    ABOVE,
    BELOW,
}

internal data class PmAnchoredPopupConfig(
    val minWidthDp: Int = 120,
    val maxWidthDp: Int = 248,
    val topOffsetDp: Int,
    val maxHeightDp: Int = 360,
    val horizontalAlign: PmAnchoredHorizontalAlign = PmAnchoredHorizontalAlign.END,
    val verticalPlacement: PmAnchoredVerticalPlacement = PmAnchoredVerticalPlacement.AUTO,
    val aboveGapDp: Int = 8,
    val pivotXFraction: Float = 0.90f,
    val pivotYFraction: Float = 0.04f,
    val onDismiss: (() -> Unit)? = null,
)

/**
 * 锚点弹层核心控制器：
 * 严格分离 expanded / mounted / closing 三态，单进度 p 驱动打开弹簧、收起曲线及阴影强度。
 */
internal class PmAnchoredPopupController(
    private val anchor: View,
    private val config: PmAnchoredPopupConfig,
    private val arrowView: ImageView? = null,
    private val buildItems: (PmAnchoredPopupController, ViewGroup) -> Unit,
) : PmAnchoredPopupHandle {

    private val context: Context = anchor.context
    private val density: Float = anchor.resources.displayMetrics.density
    private val reduceMotion: Boolean = AnchoredMenuMotion.isReduceMotionEnabled(context)

    private val shadowLayout = AnchoredPopupShadowLayout(context)
    private val rootContainer = object : FrameLayout(context) {
        private val hitRect = Rect()

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                shadowLayout.panelContainer.getHitRect(hitRect)
                hitRect.offset(shadowLayout.left, shadowLayout.top)
                if (!hitRect.contains(event.x.roundToInt(), event.y.roundToInt())) {
                    requestClose()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private var popupWindow: AnimatedPopupWindow? = null

    // 严格分离的三大状态
    var expanded: Boolean = false
        private set
    var mounted: Boolean = false
        private set
    var closing: Boolean = false
        private set

    override val isShowing: Boolean
        get() = mounted && !closing

    override val isClosing: Boolean
        get() = closing

    private var progress: Float = 0f
    private var resolvedPlaceAbove: Boolean = false
    private var dismissNotified: Boolean = false
    private var pendingPostDismissAction: (() -> Unit)? = null
    private var actionDispatched: Boolean = false
    private var allowSuperDismiss: Boolean = false
    private var pendingMountFrame: Boolean = false

    private val openSpring = Spring1D(
        initialValue = 0f,
        dampingRatio = 0.71f,
        stiffness = 350f,
        threshold = 0.0002f,
        onUpdate = { p -> applyProgress(p) },
    )

    private var valueAnimator: ValueAnimator? = null
    private val closeInterpolator = PathInterpolator(0.30f, 0f, 0.26f, 1f)
    private val linearInterpolator = LinearInterpolator()

    private val mountRunnable = Runnable {
        if (!mounted || closing || !expanded) return@Runnable
        pendingMountFrame = false
        startOpenAnimation()
    }

    init {
        rootContainer.clipChildren = false
        rootContainer.clipToPadding = false
        rootContainer.addView(
            shadowLayout,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    fun showOrToggle() {
        if (!anchor.isAttachedToWindow || isHostDestroyed()) return

        // 收起中快速重开：直接从当前进度反向弹回 1
        if (mounted && closing) {
            cancelRunningAnimations()
            closing = false
            expanded = true
            pendingPostDismissAction = null
            actionDispatched = false
            arrowView?.setImageResource(R.drawable.ic_chevron_up_24)
            startOpenAnimation()
            return
        }

        // 已展开：切换为收起
        if (mounted && expanded) {
            requestClose()
            return
        }

        mountAndOpen()
    }

    private fun mountAndOpen() {
        shadowLayout.itemsContainer.removeAllViews()
        buildItems(this, shadowLayout.itemsContainer)

        val displayMetrics = anchor.resources.displayMetrics
        val windowWidth = displayMetrics.widthPixels
        val windowHeight = displayMetrics.heightPixels
        val maxAllowedWidthPx = min(
            (config.maxWidthDp * density).roundToInt(),
            windowWidth - (16f * density).roundToInt(),
        ).coerceAtLeast((72f * density).roundToInt())
        val minAllowedWidthPx = min(
            (config.minWidthDp * density).roundToInt(),
            maxAllowedWidthPx,
        )

        // 第一阶段：按内容自然宽度（AT_MOST maxAllowedWidthPx）测量，避免固定巨宽
        shadowLayout.itemsContainer.measure(
            View.MeasureSpec.makeMeasureSpec(maxAllowedWidthPx, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val panelWidthPx = shadowLayout.itemsContainer.measuredWidth
            .coerceIn(minAllowedWidthPx, maxAllowedWidthPx)

        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val anchorX = loc[0]
        val anchorY = loc[1]

        val minHorizontalMargin = (8f * density).roundToInt()
        val rawLeft = when (config.horizontalAlign) {
            PmAnchoredHorizontalAlign.END -> anchorX + anchor.width - panelWidthPx
            PmAnchoredHorizontalAlign.START -> anchorX
        }
        val panelLeft = rawLeft.coerceIn(
            minHorizontalMargin,
            max(minHorizontalMargin, windowWidth - minHorizontalMargin - panelWidthPx),
        )

        val topOffsetPx = (config.topOffsetDp * density).roundToInt()
        val aboveGapPx = (config.aboveGapDp * density).roundToInt()
        val bottomSafetyPx = (16f * density).roundToInt()
        val belowTop = anchorY + topOffsetPx
        val availableBelow = (windowHeight - belowTop - bottomSafetyPx).coerceAtLeast(0)
        val availableAbove = (anchorY - aboveGapPx - (8f * density).roundToInt()).coerceAtLeast(0)
        val minPreferredBelowPx = (140f * density).roundToInt()
        val placeAbove = resolvePlaceAbove(
            verticalPlacement = config.verticalPlacement,
            availableBelowPx = availableBelow,
            availableAbovePx = availableAbove,
            minPreferredBelowPx = minPreferredBelowPx,
        )
        resolvedPlaceAbove = placeAbove

        val maxPanelHeightPx = (config.maxHeightDp * density).roundToInt()
            .coerceAtMost(if (placeAbove) availableAbove else availableBelow)
            .coerceAtLeast((84f * density).roundToInt())

        // 第二阶段：以最终宽度 EXACTLY 测量高度，确保每行背景和点击区域撑满整张卡片
        shadowLayout.itemsContainer.measure(
            View.MeasureSpec.makeMeasureSpec(panelWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxPanelHeightPx, View.MeasureSpec.AT_MOST),
        )
        val desiredPanelHeight = shadowLayout.itemsContainer.measuredHeight.coerceAtMost(maxPanelHeightPx)
        shadowLayout.scrollView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            desiredPanelHeight,
        )

        val popupWidthPx = panelWidthPx + shadowLayout.padHorizontalPx * 2
        val popupHeightPx = desiredPanelHeight + shadowLayout.padTopPx + shadowLayout.padBottomPx

        val panelTop = if (placeAbove) {
            (anchorY - desiredPanelHeight - aboveGapPx)
                .coerceAtLeast((8f * density).roundToInt())
        } else {
            belowTop
        }

        val resolvedPivotY = if (placeAbove) 1f - config.pivotYFraction else config.pivotYFraction
        shadowLayout.setTransformPivotFractions(config.pivotXFraction, resolvedPivotY)

        val window = AnimatedPopupWindow(
            contentView = rootContainer,
            width = popupWidthPx,
            height = popupHeightPx,
        )
        popupWindow = window
        anchor.setTag(R.id.tag_pm_anchored_popup, this)

        mounted = true
        expanded = true
        closing = false
        dismissNotified = false
        actionDispatched = false
        pendingPostDismissAction = null
        allowSuperDismiss = false

        // 首次挂载先设为 0 不可见态，等一帧再从 0 弹开
        progress = 0f
        applyProgress(0f)

        window.showAtLocation(
            anchor,
            Gravity.NO_GRAVITY,
            panelLeft - shadowLayout.padHorizontalPx,
            panelTop - shadowLayout.padTopPx,
        )

        arrowView?.setImageResource(R.drawable.ic_chevron_up_24)
        pendingMountFrame = true
        shadowLayout.postOnAnimation(mountRunnable)
    }

    private fun startOpenAnimation() {
        if (reduceMotion) {
            valueAnimator?.cancel()
            val q = progress.coerceIn(0f, 1f)
            val duration = (95f * (1f - q)).roundToInt().coerceAtLeast(16)
            valueAnimator = ValueAnimator.ofFloat(progress, 1f).apply {
                this.duration = duration.toLong()
                interpolator = linearInterpolator
                addUpdateListener { anim ->
                    applyProgress(anim.animatedValue as Float)
                }
                start()
            }
        } else {
            openSpring.snapTo(progress)
            openSpring.animateTo(1f, dampingRatio = 0.71f, stiffness = 350f, threshold = 0.0002f)
        }
    }

    fun requestClose(postDismissAction: (() -> Unit)? = null) {
        if (!mounted || closing) return
        if (postDismissAction != null && !actionDispatched) {
            actionDispatched = true
            pendingPostDismissAction = postDismissAction
        }

        expanded = false
        closing = true
        cancelRunningAnimations()

        arrowView?.setImageResource(R.drawable.ic_chevron_down_24)

        val q = progress.coerceIn(0f, 1f)
        if (q <= 0.001f) {
            applyProgress(0f)
            finishUnmount()
            return
        }

        val durationMs = if (reduceMotion) {
            (85f * q).roundToInt().coerceAtLeast(16)
        } else {
            (200f * q).roundToInt().coerceIn(115, 200)
        }

        valueAnimator = ValueAnimator.ofFloat(progress, 0f).apply {
            duration = durationMs.toLong()
            interpolator = if (reduceMotion) linearInterpolator else closeInterpolator
            addUpdateListener { anim ->
                applyProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && closing) {
                        finishUnmount()
                    }
                }
            })
            start()
        }
    }

    override fun dismiss() {
        requestClose()
    }

    override fun dismissImmediate() {
        val wasMounted = mounted
        pendingPostDismissAction = null
        actionDispatched = false
        cancelRunningAnimations()
        arrowView?.setImageResource(R.drawable.ic_chevron_down_24)
        if (wasMounted) {
            forceDismissWindow()
        }
        expanded = false
        mounted = false
        closing = false
        progress = 0f
        if (wasMounted) notifyDismissOnce()
    }

    private fun finishUnmount() {
        val action = pendingPostDismissAction
        pendingPostDismissAction = null
        forceDismissWindow()
        expanded = false
        mounted = false
        closing = false
        progress = 0f
        notifyDismissOnce()
        if (action != null && !isHostDestroyed()) {
            action.invoke()
        }
    }

    private fun notifyDismissOnce() {
        if (dismissNotified) return
        dismissNotified = true
        if (!isHostDestroyed()) {
            config.onDismiss?.invoke()
        }
    }

    private fun forceDismissWindow() {
        if (anchor.getTag(R.id.tag_pm_anchored_popup) === this) {
            anchor.setTag(R.id.tag_pm_anchored_popup, null)
        }
        val window = popupWindow ?: return
        popupWindow = null
        allowSuperDismiss = true
        runCatching {
            if (window.isShowing) {
                window.dismiss()
            }
        }
        allowSuperDismiss = false
    }

    private fun cancelRunningAnimations() {
        if (pendingMountFrame) {
            pendingMountFrame = false
            shadowLayout.removeCallbacks(mountRunnable)
        }
        openSpring.stop()
        valueAnimator?.cancel()
        valueAnimator = null
    }

    private fun applyProgress(p: Float) {
        progress = p
        val q = p.coerceIn(0f, 1f)
        if (reduceMotion) {
            shadowLayout.scaleX = 1f
            shadowLayout.scaleY = 1f
            shadowLayout.translationY = 0f
            shadowLayout.panelContainer.alpha = q
            shadowLayout.shadowStrength = q.pow(1.35f)
            return
        }

        val scale = min(1.035f, 0.86f + 0.14f * q + 0.45f * max(p - 1f, 0f))
        val transY = resolveTranslationY(resolvedPlaceAbove, density, p)
        val panelAlpha = min(1f, 1.65f * q)
        val shadowStrength = q.pow(1.35f)

        shadowLayout.updateTransformPivot()
        shadowLayout.scaleX = scale
        shadowLayout.scaleY = scale
        shadowLayout.translationY = transY
        shadowLayout.panelContainer.alpha = panelAlpha
        shadowLayout.shadowStrength = shadowStrength
    }

    private fun isHostDestroyed(): Boolean {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is Activity) {
                return cur.isFinishing || cur.isDestroyed
            }
            cur = cur.baseContext
        }
        return false
    }

    private inner class AnimatedPopupWindow(
        contentView: View,
        width: Int,
        height: Int,
    ) : PopupWindow(contentView, width, height, true) {

        init {
            isOutsideTouchable = true
            isTouchable = true
            isClippingEnabled = false
            animationStyle = 0
            elevation = 0f
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        override fun dismiss() {
            if (allowSuperDismiss) {
                super.dismiss()
            } else {
                requestClose()
            }
        }
    }

    companion object {
        internal fun resolvePlaceAbove(
            verticalPlacement: PmAnchoredVerticalPlacement,
            availableBelowPx: Int,
            availableAbovePx: Int,
            minPreferredBelowPx: Int,
        ): Boolean = when (verticalPlacement) {
            PmAnchoredVerticalPlacement.ABOVE -> true
            PmAnchoredVerticalPlacement.BELOW -> false
            PmAnchoredVerticalPlacement.AUTO ->
                availableBelowPx < minPreferredBelowPx && availableAbovePx > availableBelowPx
        }

        internal fun resolveTranslationY(
            placeAbove: Boolean,
            density: Float,
            progress: Float,
        ): Float {
            val direction = if (placeAbove) 10f else -10f
            return direction * density * (1f - progress)
        }

        fun showOrToggle(
            anchor: View,
            config: PmAnchoredPopupConfig,
            arrowView: ImageView? = null,
            buildItems: (PmAnchoredPopupController, ViewGroup) -> Unit,
        ): PmAnchoredPopupHandle {
            val existing = anchor.getTag(R.id.tag_pm_anchored_popup) as? PmAnchoredPopupController
            if (existing != null && existing.mounted) {
                existing.showOrToggle()
                return existing
            }
            val controller = PmAnchoredPopupController(anchor, config, arrowView, buildItems)
            controller.showOrToggle()
            return controller
        }
    }
}
