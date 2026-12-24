package cn.partialy.pm.ui.player.apple

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 类 Apple Music 播放页 / 锁屏页标题与歌手区交互及切歌动效控制器：
 * - 大封面态支持左右滑动标题+歌手区切歌（非线性橡皮筋阻尼，过 30% 切换，否则回弹）；
 * - 其他切歌途径（上下首按钮、3D 画廊、播放队列、自动切歌等）自动播放「真·滚筒交接」动效：
 *   旧文字快照顺滑移出淡出 + 新文字反方向移入淡入，带上下首方向感知与歌名/歌手 40ms 错峰，
 *   并在水平滑动切歌时自动抑制避免双重动画。
 */
internal class AppleTitleSwipeSwitchController(
    private val container: ViewGroup,
    private val isEnabled: () -> Boolean,
    private val canSwitch: (direction: Direction) -> Boolean,
    private val onSwitch: (direction: Direction) -> Unit,
    private val onDragStateChanged: (dragging: Boolean) -> Unit = {},
) {
    enum class Direction {
        PREVIOUS,
        NEXT,
    }

    enum class RollDirection {
        /** 下一首 / 顺向：旧字上出，新字下进 */
        UP,
        /** 上一首 / 逆向：旧字下出，新字上进 */
        DOWN,
    }

    private data class SnapshotLayer(
        val child: View,
        val drawable: BitmapDrawable,
        val bitmap: Bitmap,
        val baseBounds: Rect,
    )

    private val density = container.resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(container.context).scaledTouchSlop.toFloat()
    private val minSpanPx = MIN_SWIPE_SPAN_DP * density
    private val screenLoc = IntArray(2)

    private val reboundInterpolator = PathInterpolator(0.22f, 1.12f, 0.36f, 1f)
    private val exitInterpolator = PathInterpolator(0.40f, 0f, 1f, 1f)
    private val enterInterpolator = PathInterpolator(0.18f, 0.92f, 0.28f, 1f)
    private val rollOutInterpolator = PathInterpolator(0.32f, 0f, 0.65f, 1f)
    private val rollInInterpolator = PathInterpolator(0.18f, 0.90f, 0.28f, 1f)

    private var tracking = false
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStartRawX = 0f
    private var lastRawDragDx = 0f
    private var currentVisualTx = 0f
    private var currentVisualAlpha = 1f
    private var crossedThresholdHaptic = false
    private var suppressRollUntilElapsedMs = 0L
    private var hintedRollDirection: RollDirection? = null
    private var hintedRollUntilElapsedMs = 0L

    private var activeAnimator: ValueAnimator? = null
    private var pendingEnterAnimator: ValueAnimator? = null
    private var rollAnimator: ValueAnimator? = null
    private var rollTargetContainer: ViewGroup? = null
    private var rollOverlayHost: ViewGroup? = null
    private var rollTargetPrevClipChildren: Boolean = true
    private var rollTargetPrevClipToPadding: Boolean = true
    private val rollSnapshots = mutableListOf<SnapshotLayer>()

    val isDragging: Boolean get() = dragging

    init {
        container.clipChildren = true
        container.clipToPadding = true
    }

    fun onDispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled()) {
            if (tracking || dragging) {
                cancelAndRebound()
            }
            return false
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracking()
                if (!isPointInContainer(ev.rawX, ev.rawY)) return false
                tracking = true
                downRawX = ev.rawX
                downRawY = ev.rawY
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging) {
                    if (abs(dy) > touchSlopPx && abs(dy) >= abs(dx)) {
                        resetTracking()
                        return false
                    }
                    if (abs(dx) > touchSlopPx && abs(dx) > abs(dy) * HORIZONTAL_SLOPE_RATIO) {
                        dragging = true
                        cancelAnimators()
                        dragStartRawX = ev.rawX
                        lastRawDragDx = 0f
                        crossedThresholdHaptic = false
                        sendCancelToContainer()
                        onDragStateChanged(true)
                        updateDragVisual(ev.rawX - dragStartRawX)
                        return true
                    }
                    return false
                }
                updateDragVisual(ev.rawX - dragStartRawX)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    resetTracking()
                    return false
                }
                val isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL
                val finalRawDx = if (isCancel) lastRawDragDx else (ev.rawX - dragStartRawX)
                val spanPx = resolveSpanPx()
                resetTracking()
                onDragStateChanged(false)

                val direction = if (finalRawDx < 0f) Direction.NEXT else Direction.PREVIOUS
                val triggered = !isCancel &&
                    shouldTriggerSwitch(finalRawDx, spanPx) &&
                    canSwitch(direction)
                if (triggered) {
                    animateSwitchTransition(direction, spanPx)
                } else {
                    animateRebound()
                }
                return true
            }
        }
        return false
    }

    /** 显式提示下一次外部切歌的滚筒方向（如点击上一首/下一首按钮）。 */
    fun hintSongChangeDirection(direction: RollDirection) {
        hintedRollDirection = direction
        hintedRollUntilElapsedMs = SystemClock.elapsedRealtime() + DIRECTION_HINT_WINDOW_MS
    }

    /**
     * 真·滚筒交接更新歌名与歌手文字：
     * - 在 [applyNewContent] 改写 TextView 之前先抓拍旧文字快照，交由父级 ViewOverlay 顺滑退场；
     * - 再写入新文字从反方向错峰滑入，歌名先动、歌手行延迟 ~40ms 跟进，彻底无原位闪暗感；
     * - 若本次切歌源自本控制器的水平滑动切歌，则自动消费抑制标记并仅静默执行 [applyNewContent]。
     */
    fun transitionSongText(
        secondaryContainer: ViewGroup? = null,
        fallbackDirection: RollDirection = RollDirection.UP,
        applyNewContent: () -> Unit,
    ) {
        val now = SystemClock.elapsedRealtime()
        val fromSwipe = dragging ||
            activeAnimator != null ||
            pendingEnterAnimator != null ||
            now < suppressRollUntilElapsedMs
        suppressRollUntilElapsedMs = 0L

        val direction = if (now < hintedRollUntilElapsedMs && hintedRollDirection != null) {
            hintedRollDirection!!
        } else {
            fallbackDirection
        }
        hintedRollDirection = null
        hintedRollUntilElapsedMs = 0L

        if (fromSwipe || !ValueAnimator.areAnimatorsEnabled()) {
            applyNewContent()
            return
        }

        val target = when {
            container.isShown && container.width > 0 && container.height > 0 -> container
            secondaryContainer != null && secondaryContainer.isShown &&
                secondaryContainer.width > 0 && secondaryContainer.height > 0 -> secondaryContainer
            else -> {
                applyNewContent()
                return
            }
        }
        val overlayHost = target.parent as? ViewGroup ?: run {
            applyNewContent()
            return
        }

        cancelRollAnimator()

        val captured = captureSnapshots(target, overlayHost)
        // 先抓取旧文字快照，再写入新歌文案
        applyNewContent()

        if (captured.isEmpty()) return

        rollTargetContainer = target
        rollOverlayHost = overlayHost
        rollTargetPrevClipChildren = target.clipChildren
        rollTargetPrevClipToPadding = target.clipToPadding
        target.clipChildren = false
        target.clipToPadding = false

        rollSnapshots.addAll(captured)
        captured.forEach { layer ->
            layer.drawable.bounds = Rect(layer.baseBounds)
            layer.drawable.alpha = 255
            overlayHost.overlay.add(layer.drawable)
            layer.child.translationY = 0f
            layer.child.alpha = 0f
        }

        // UP（下一首）：旧字向上移出(-1)，新字从下方移入(+1)；DOWN（上一首）相反
        val dirSign = if (direction == RollDirection.UP) 1f else -1f
        val distancePx = ROLL_DISTANCE_DP * density

        val applyFrame: (Float) -> Unit = { globalP ->
            for (index in rollSnapshots.indices) {
                val layer = rollSnapshots[index]
                val rowP = computeStaggeredRowProgress(globalP, index)
                val outRaw = (rowP / ROLL_OUT_END_FRACTION).coerceIn(0f, 1f)
                val outEased = rollOutInterpolator.getInterpolation(outRaw)
                val outOffsetY = (-dirSign * distancePx * outEased).roundToInt()
                layer.drawable.setBounds(
                    layer.baseBounds.left,
                    layer.baseBounds.top + outOffsetY,
                    layer.baseBounds.right,
                    layer.baseBounds.bottom + outOffsetY,
                )
                layer.drawable.alpha = ((1f - outEased) * 255f).roundToInt().coerceIn(0, 255)

                val inRaw = ((rowP - ROLL_IN_START_FRACTION) / (1f - ROLL_IN_START_FRACTION)).coerceIn(0f, 1f)
                val inEased = rollInInterpolator.getInterpolation(inRaw)
                layer.child.translationY = dirSign * distancePx * (1f - inEased)
                layer.child.alpha = inEased
            }
        }

        applyFrame(0f)

        rollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ROLL_TOTAL_DURATION_MS
            addUpdateListener { anim ->
                applyFrame(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    rollAnimator = null
                    if (!cancelled) {
                        clearRollState()
                    }
                }
            })
            start()
        }
    }

    /** 立即复位（用于竖屏封面→歌词飞行转场前或布局切换）。 */
    fun resetImmediate() {
        val wasDragging = dragging
        resetTracking()
        cancelAnimators()
        applyChildrenTransform(tx = 0f, alpha = 1f)
        if (wasDragging) {
            onDragStateChanged(false)
        }
    }

    fun release() {
        resetImmediate()
    }

    private fun captureSnapshots(target: ViewGroup, overlayHost: ViewGroup): List<SnapshotLayer> {
        val result = mutableListOf<SnapshotLayer>()
        val targetLeft = target.left
        val targetTop = target.top
        for (i in 0 until target.childCount) {
            val child = target.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width <= 0 || child.height <= 0) continue
            val bmp = runCatching {
                Bitmap.createBitmap(child.width, child.height, Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: continue
            val canvas = Canvas(bmp)
            child.draw(canvas)
            val drawable = BitmapDrawable(overlayHost.resources, bmp)
            val bounds = Rect(
                targetLeft + child.left,
                targetTop + child.top,
                targetLeft + child.right,
                targetTop + child.bottom,
            )
            result += SnapshotLayer(
                child = child,
                drawable = drawable,
                bitmap = bmp,
                baseBounds = bounds,
            )
        }
        return result
    }

    private fun clearRollState() {
        val overlayHost = rollOverlayHost
        val target = rollTargetContainer
        for (layer in rollSnapshots) {
            overlayHost?.overlay?.remove(layer.drawable)
            if (!layer.bitmap.isRecycled) {
                layer.bitmap.recycle()
            }
            layer.child.translationY = 0f
            layer.child.alpha = 1f
        }
        rollSnapshots.clear()
        if (target != null) {
            target.clipChildren = if (target === container) true else rollTargetPrevClipChildren
            target.clipToPadding = if (target === container) true else rollTargetPrevClipToPadding
        }
        rollTargetContainer = null
        rollOverlayHost = null
    }

    private fun cancelRollAnimator() {
        rollAnimator?.cancel()
        rollAnimator = null
        clearRollState()
    }

    private fun cancelAndRebound() {
        resetTracking()
        onDragStateChanged(false)
        animateRebound()
    }

    private fun updateDragVisual(rawDragDx: Float) {
        lastRawDragDx = rawDragDx
        val spanPx = resolveSpanPx()
        val dampedTx = computeRubberBandOffsetPx(rawDragDx, spanPx)
        val alpha = computeDragAlpha(dampedTx, spanPx)
        applyChildrenTransform(tx = dampedTx, alpha = alpha)

        val direction = if (rawDragDx < 0f) Direction.NEXT else Direction.PREVIOUS
        val crossed = shouldTriggerSwitch(rawDragDx, spanPx) && canSwitch(direction)
        if (crossed && !crossedThresholdHaptic) {
            crossedThresholdHaptic = true
            container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (!crossed && crossedThresholdHaptic) {
            crossedThresholdHaptic = false
        }
    }

    private fun animateRebound() {
        cancelAnimators()
        val startTx = currentVisualTx
        val startAlpha = currentVisualAlpha
        if (!ValueAnimator.areAnimatorsEnabled() || (abs(startTx) < 0.5f && abs(1f - startAlpha) < 0.01f)) {
            applyChildrenTransform(tx = 0f, alpha = 1f)
            return
        }
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = REBOUND_DURATION_MS
            interpolator = reboundInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = startTx * (1f - v)
                val alpha = (startAlpha + (1f - startAlpha) * v).coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    activeAnimator = null
                    if (!cancelled) {
                        applyChildrenTransform(tx = 0f, alpha = 1f)
                    }
                }
            })
            start()
        }
    }

    private fun animateSwitchTransition(direction: Direction, spanPx: Float) {
        cancelAnimators()
        suppressRollUntilElapsedMs = SystemClock.elapsedRealtime() + SWIPE_ROLL_SUPPRESS_WINDOW_MS
        // 立即触发切歌，减少音频响应延迟
        onSwitch(direction)

        if (!ValueAnimator.areAnimatorsEnabled()) {
            applyChildrenTransform(tx = 0f, alpha = 1f)
            return
        }

        val exitSign = if (direction == Direction.NEXT) -1f else 1f
        val startTx = currentVisualTx
        val startAlpha = currentVisualAlpha
        val exitTargetTx = exitSign * spanPx * EXIT_DISTANCE_FRACTION
        val enterStartTx = -exitSign * spanPx * ENTER_DISTANCE_FRACTION

        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EXIT_DURATION_MS
            interpolator = exitInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = startTx + (exitTargetTx - startTx) * v
                val alpha = (startAlpha * (1f - v)).coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    activeAnimator = null
                    if (cancelled) return
                    startEnterAnimator(enterStartTx)
                }
            })
            start()
        }
    }

    private fun startEnterAnimator(enterStartTx: Float) {
        applyChildrenTransform(tx = enterStartTx, alpha = 0f)
        pendingEnterAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = enterInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = enterStartTx * (1f - v)
                val alpha = v.coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    pendingEnterAnimator = null
                    if (!cancelled) {
                        applyChildrenTransform(tx = 0f, alpha = 1f)
                    }
                }
            })
            start()
        }
    }

    private fun applyChildrenTransform(tx: Float, alpha: Float) {
        currentVisualTx = tx
        currentVisualAlpha = alpha
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.translationX = tx
            child.translationY = 0f
            child.alpha = alpha
        }
    }

    private fun isPointInContainer(rawX: Float, rawY: Float): Boolean {
        if (!container.isShown || container.width <= 0 || container.height <= 0) return false
        container.getLocationOnScreen(screenLoc)
        return rawX >= screenLoc[0] && rawX <= screenLoc[0] + container.width &&
            rawY >= screenLoc[1] && rawY <= screenLoc[1] + container.height
    }

    private fun sendCancelToContainer() {
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        container.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun resolveSpanPx(): Float =
        container.width.toFloat().coerceAtLeast(minSpanPx)

    private fun cancelAnimators() {
        activeAnimator?.cancel()
        activeAnimator = null
        pendingEnterAnimator?.cancel()
        pendingEnterAnimator = null
        cancelRollAnimator()
    }

    private fun resetTracking() {
        tracking = false
        dragging = false
        crossedThresholdHaptic = false
    }

    companion object {
        internal const val SWITCH_THRESHOLD_FRACTION = 0.30f
        private const val MIN_SWIPE_SPAN_DP = 180f
        private const val HORIZONTAL_SLOPE_RATIO = 1.2f
        private const val MAX_VISUAL_PULL_FRACTION = 0.42f
        private const val RUBBER_BAND_STIFFNESS = 0.85f
        private const val EXIT_DISTANCE_FRACTION = 0.50f
        private const val ENTER_DISTANCE_FRACTION = 0.28f
        private const val REBOUND_DURATION_MS = 320L
        private const val EXIT_DURATION_MS = 150L
        private const val ENTER_DURATION_MS = 260L

        private const val ROLL_DISTANCE_DP = 13f
        private const val ROLL_TOTAL_DURATION_MS = 360L
        private const val ROLL_ROW_STAGGER_FRACTION = 0.11f
        private const val ROLL_ROW_WINDOW_FRACTION = 0.89f
        private const val ROLL_OUT_END_FRACTION = 0.56f
        private const val ROLL_IN_START_FRACTION = 0.14f
        private const val SWIPE_ROLL_SUPPRESS_WINDOW_MS = 1200L
        private const val DIRECTION_HINT_WINDOW_MS = 1500L

        /**
         * 计算错峰行的局部进度：
         * - 第 0 行（歌名）：0.00 -> 0.89；
         * - 第 1 行（歌手）：0.11 -> 1.00（延迟 ~40ms 跟进）。
         */
        internal fun computeStaggeredRowProgress(globalProgress: Float, rowIndex: Int): Float {
            val delay = if (rowIndex <= 0) 0f else ROLL_ROW_STAGGER_FRACTION
            return ((globalProgress - delay) / ROLL_ROW_WINDOW_FRACTION).coerceIn(0f, 1f)
        }

        /** 根据切歌前后队列索引推断滚筒方向（含列表首尾循环边界）。 */
        internal fun resolveRollDirection(
            previousIndex: Int,
            currentIndex: Int,
            totalCount: Int,
        ): RollDirection {
            if (previousIndex < 0 || currentIndex < 0 || previousIndex == currentIndex) {
                return RollDirection.UP
            }
            if (totalCount > 2) {
                if (previousIndex == totalCount - 1 && currentIndex == 0) return RollDirection.UP
                if (previousIndex == 0 && currentIndex == totalCount - 1) return RollDirection.DOWN
            }
            return if (currentIndex < previousIndex) RollDirection.DOWN else RollDirection.UP
        }

        /**
         * iOS 风格渐进橡皮筋阻尼映射：
         * - 初始阶段高跟手度，随拉扯距离增大阻力平滑递增，始终有清晰张力且不飞出边界。
         */
        internal fun computeRubberBandOffsetPx(rawDragDx: Float, spanPx: Float): Float {
            if (rawDragDx == 0f || spanPx <= 0f) return 0f
            val maxVisual = spanPx * MAX_VISUAL_PULL_FRACTION
            val absDx = abs(rawDragDx)
            val damped = maxVisual * (1f - 1f / (1f + (absDx / maxVisual) * RUBBER_BAND_STIFFNESS))
            return sign(rawDragDx) * damped
        }

        internal fun computeDragAlpha(dampedTx: Float, spanPx: Float): Float {
            if (spanPx <= 0f) return 1f
            val ratio = (abs(dampedTx) / (spanPx * 0.85f)).coerceIn(0f, 0.32f)
            return (1f - ratio).coerceIn(0.68f, 1f)
        }

        internal fun shouldTriggerSwitch(rawDragDx: Float, spanPx: Float): Boolean {
            if (spanPx <= 0f) return false
            return abs(rawDragDx) / spanPx >= SWITCH_THRESHOLD_FRACTION
        }
    }
}
