package cn.partialy.pm.ui.player.cdswitcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.player.CompactDiscRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 经典播放页底部 40% 卡片的圆形唱片轮播与上抛舞台：
 * - 固定预分配 5 个槽位视图（-2, -1, 0, +1, +2），绝不按队列长度创建 N 张唱片；
 * - 静止态仅绘制中间与左右错位 3 张可见唱片（±2 槽位保持 INVISIBLE 零绘制开销，仅后台预载封面与主色）；
 * - 全部唱片 0° 正向排布，不旋转也不倾斜；
 * - 支持横向首尾循环微阻尼滑动（跨曲轻触感、仅预览不切歌）与居中唱片纵向跟手拖拽（下拖/当前曲上拖回弹，其他曲上拖释放抛出）。
 */
internal class ClassicCoverCdDeckView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    enum class DragHintMode {
        HIDDEN,
        SWIPE_UP,
        RELEASE_READY,
        CURRENT_PLAYING,
    }

    enum class Orientation {
        HORIZONTAL,
        VERTICAL,
    }

    data class FlightLaunchInfo(
        val song: SongInfo,
        val queueIndex: Int,
        val centerXInAncestor: Float,
        val centerYInAncestor: Float,
        val visualDiameterPx: Float,
        val bitmap: Bitmap?,
        val tint: Int?,
    )

    var onFocusSongChanged: ((queueIndex: Int, song: SongInfo, total: Int) -> Unit)? = null
    var onDragHintChanged: ((mode: DragHintMode) -> Unit)? = null
    var onDeleteReadyChanged: ((ready: Boolean) -> Unit)? = null
    var onLaunchSwitchRequested: ((queueIndex: Int, song: SongInfo) -> Boolean)? = null
    var onDeleteSongRequested: ((queueIndex: Int, song: SongInfo) -> Boolean)? = null
    var onSwitchBlocked: (() -> Unit)? = null
    var onUpwardDragProgressChanged: ((Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val accelInterpolator = AccelerateInterpolator(1.8f)
    private val decelInterpolator = DecelerateInterpolator(2.6f)
    private val shiftInInterpolator = DecelerateInterpolator(2.2f)
    private val flingInterpolator = Interpolator { t -> ClassicCdDeckMath.evaluateFlingEasing(t) }
    private val bounceInterpolator = OvershootInterpolator(1.35f)

    private val slots: List<DiscSlotHolder>
    private var artworkLoader: ClassicCdArtworkLoader? = null
    private var scope: CoroutineScope? = null

    private var songs: List<SongInfo> = emptyList()
    private var playingIndex: Int = -1
    private var realisticPresentation = false
    private var orientation = Orientation.HORIZONTAL
    private var discStyle = CompactDiscRenderer.DiscStyle.COMPACT_DISC
    private var playbackPlaying: Boolean = false
    private var overlayVisible: Boolean = false
    private var localCoverVersions: Map<String, Long> = emptyMap()

    private var discSizePx: Int = (146f * density).roundToInt()
    private var spacingPx: Float = 148f * density
    private var bottomTravelExtensionPx: Int = (68f * density).roundToInt()

    private var deckPosition: Float = 0f
    private var lastReportedAnchorInt: Int = Int.MIN_VALUE
    private var centerDragY: Float = 0f
    private var rightShiftInOffset: Float = 0f
    private var hideCenterForFlight: Boolean = false
    private var interactionLocked: Boolean = false
    private var hapticReadyTriggered: Boolean = false
    private var deleteBottomReached: Boolean = false
    private var lastHapticTimeMs: Long = 0L

    private var deckAnimator: ValueAnimator? = null
    private var verticalAnimator: ValueAnimator? = null
    private var deleteFlyAnimator: ValueAnimator? = null
    private var shiftInAnimator: ValueAnimator? = null
    private var playingWaveAnimator: ValueAnimator? = null
    private var playingWaveProgress: Float = 0f

    // 手势状态
    private var gestureActive = false
    private var gestureAxis: Int = AXIS_NONE
    private var downX = 0f
    private var downY = 0f
    private var startDeckPos = 0f
    private var velocityTracker: VelocityTracker? = null

    init {
        clipChildren = false
        clipToPadding = false
        slots = SLOT_OFFSETS.map { offset ->
            val slotView = DiscSlotView(context)
            val lp = LayoutParams(discSizePx, discSizePx, Gravity.CENTER)
            addView(slotView, lp)
            DiscSlotHolder(slotOffset = offset, view = slotView)
        }
    }

    fun attachDependencies(loader: ClassicCdArtworkLoader, coroutineScope: CoroutineScope) {
        artworkLoader = loader
        scope = coroutineScope
    }

    fun setInteractionLocked(locked: Boolean) {
        interactionLocked = locked
        if (locked) {
            cancelActiveGesture()
        }
    }

    fun setRealisticPresentation(enabled: Boolean) {
        realisticPresentation = enabled
    }

    fun setOrientation(mode: Orientation) {
        if (orientation == mode) return
        orientation = mode
        if (width > 0 && height > 0) {
            updateLayoutMetrics(width, height)
        }
        updateSlotsVisual(emitHaptic = false)
    }

    fun setDiscStyle(style: CompactDiscRenderer.DiscStyle) {
        if (discStyle == style) return
        discStyle = style
        for (slot in slots) {
            slot.view.setDiscStyle(style)
        }
    }

    fun playRemoveAndShiftLeft(
        removedIndex: Int,
        updatedSongs: List<SongInfo>,
        onFinished: () -> Unit = {},
    ) {
        verticalAnimator?.cancel()
        verticalAnimator = null
        shiftInAnimator?.cancel()
        shiftInAnimator = null
        songs = updatedSongs
        playingIndex = -1
        centerDragY = 0f
        hideCenterForFlight = false
        onUpwardDragProgressChanged?.invoke(0f)
        if (songs.isEmpty()) {
            rightShiftInOffset = 0f
            hideAllSlots()
            onFinished()
            return
        }
        val nextFocus = ClassicCdDeckMath.wrapIndex(removedIndex, songs.size)
        deckPosition = nextFocus.toFloat()
        lastReportedAnchorInt = nextFocus
        notifyFocusSong()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            rightShiftInOffset = 0f
            updateSlotsVisual(emitHaptic = false)
            onFinished()
            return
        }
        rightShiftInOffset = 1f
        updateSlotsVisual(emitHaptic = false)
        shiftInAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = SHIFT_LEFT_DURATION_MS
            interpolator = shiftInInterpolator
            addUpdateListener {
                rightShiftInOffset = it.animatedValue as Float
                updateSlotsVisual(emitHaptic = false)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (shiftInAnimator === animation) shiftInAnimator = null
                    rightShiftInOffset = 0f
                    updateSlotsVisual(emitHaptic = false)
                    if (!cancelled) onFinished()
                }
            })
            start()
        }
    }

    fun setCenterSlotHiddenForFlight(hidden: Boolean) {
        if (hideCenterForFlight == hidden) return
        hideCenterForFlight = hidden
        updateSlotsVisual(emitHaptic = false)
    }

    fun setQueueState(
        newSongs: List<SongInfo>,
        newPlayingIndex: Int,
        resetFocusToPlaying: Boolean,
        focusIndex: Int = newPlayingIndex,
    ) {
        songs = newSongs
        playingIndex = newPlayingIndex
        if (songs.isEmpty()) {
            cancelAnimations()
            hideAllSlots()
            return
        }
        if (resetFocusToPlaying || lastReportedAnchorInt == Int.MIN_VALUE) {
            cancelAnimations()
            val target = focusIndex.coerceIn(0, songs.lastIndex)
            deckPosition = target.toFloat()
            lastReportedAnchorInt = target
            centerDragY = 0f
            hideCenterForFlight = false
            onDragHintChanged?.invoke(DragHintMode.HIDDEN)
        }
        updateSlotsVisual(emitHaptic = false)
        notifyFocusSong()
    }

    fun updatePlayingIndex(newPlayingIndex: Int) {
        playingIndex = newPlayingIndex
        updateSlotsVisual(emitHaptic = false)
        notifyFocusSong()
    }

    fun setPlaybackPlaying(isPlaying: Boolean) {
        if (playbackPlaying == isPlaying) return
        playbackPlaying = isPlaying
        updateSlotsVisual(emitHaptic = false)
    }

    fun setOverlayVisible(visible: Boolean) {
        if (overlayVisible == visible) return
        overlayVisible = visible
        synchronizePlayingWaveAnimator()
    }

    fun onLocalCoverVersionsChanged(versions: Map<String, Long>) {
        if (versions == localCoverVersions) return
        localCoverVersions = versions
        if (songs.isEmpty()) return
        for (slot in slots) {
            slot.boundCacheKey = null
        }
        updateSlotsVisual(emitHaptic = false)
    }

    fun currentFocusedIndex(): Int {
        if (songs.isEmpty()) return -1
        return ClassicCdDeckMath.wrapIndex(deckPosition.roundToInt(), songs.size)
    }

    fun captureCenterFlightLaunchInfo(ancestor: View): FlightLaunchInfo? {
        if (songs.isEmpty()) return null
        val queueIndex = currentFocusedIndex()
        if (queueIndex !in songs.indices) return null
        val song = songs[queueIndex]
        val centerHolder = slots.firstOrNull { it.slotOffset == 0 } ?: return null
        val centerView = centerHolder.view

        val viewLoc = IntArray(2)
        val ancestorLoc = IntArray(2)
        centerView.getLocationInWindow(viewLoc)
        ancestor.getLocationInWindow(ancestorLoc)

        val visualWidth = centerView.width * centerView.scaleX
        val visualHeight = centerView.height * centerView.scaleY
        val centerX = (viewLoc[0] - ancestorLoc[0]) + visualWidth * 0.5f
        val centerY = (viewLoc[1] - ancestorLoc[1]) + visualHeight * 0.5f

        val localVersion = if (song.type == SongType.LOCAL) (localCoverVersions[song.id] ?: 0L) else 0L
        val cached = artworkLoader?.getCached(song, localVersion)
        val bitmap = cached?.bitmap ?: centerHolder.currentBitmap ?: artworkLoader?.getFallback()?.bitmap
        val tint = cached?.tint ?: centerHolder.currentTint

        return FlightLaunchInfo(
            song = song,
            queueIndex = queueIndex,
            centerXInAncestor = centerX,
            centerYInAncestor = centerY,
            visualDiameterPx = visualWidth.coerceAtLeast(discSizePx.toFloat()),
            bitmap = bitmap,
            tint = tint,
        )
    }

    fun setBottomTravelExtensionPx(extensionPx: Int) {
        val safe = extensionPx.coerceAtLeast(0)
        if (bottomTravelExtensionPx == safe) return
        bottomTravelExtensionPx = safe
    }

    /** 计算居中唱片向删除侧拉到底部时的最大行程，横排为向下，竖排为向右。 */
    fun maxDownDragPx(): Float {
        return if (orientation == Orientation.VERTICAL) {
            val deckW = width.takeIf { it > 0 }?.toFloat() ?: (240f * density)
            val raw = (deckW - discSizePx) * 0.5f + 48f * density
            raw.coerceIn(66f * density, 148f * density)
        } else {
            val deckH = height.takeIf { it > 0 }?.toFloat() ?: (176f * density)
            val raw = (deckH - discSizePx) * 0.5f + bottomTravelExtensionPx - 6f * density
            raw.coerceIn(66f * density, 148f * density)
        }
    }

    /** 触底时红色删除叉号在舞台容器中的建议顶部 Y 坐标（紧贴下拉后 CD 上方）。 */
    fun computeDeleteBadgeTopY(badgeHeightPx: Int): Float {
        val deckH = height.takeIf { it > 0 }?.toFloat() ?: (176f * density)
        val scaledDiscRadius = discSizePx * 0.92f * 0.5f
        val pulledDiscTopY = deckH * 0.5f + maxDownDragPx() - scaledDiscRadius
        return (pulledDiscTopY - badgeHeightPx - 12f * density).coerceAtLeast(2f * density)
    }

    fun resetDragImmediate() {
        cancelActiveGesture()
        verticalAnimator?.cancel()
        verticalAnimator = null
        centerDragY = 0f
        onUpwardDragProgressChanged?.invoke(0f)
        if (deleteBottomReached) {
            deleteBottomReached = false
            onDeleteReadyChanged?.invoke(false)
        }
        onDragHintChanged?.invoke(DragHintMode.HIDDEN)
        updateSlotsVisual(emitHaptic = false)
    }

    fun release() {
        cancelActiveGesture()
        cancelAnimations()
        for (slot in slots) {
            slot.loadJob?.cancel()
            slot.loadJob = null
            slot.boundCacheKey = null
            slot.currentBitmap = null
            slot.currentTint = null
            slot.view.clearArtwork()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        updateLayoutMetrics(w, h)
        updateSlotsVisual(emitHaptic = false)
    }

    private fun updateLayoutMetrics(w: Int, h: Int) {
        val newDiscSize: Int
        if (orientation == Orientation.VERTICAL) {
            // 竖排选碟台：仅裁切上下边缘，左右留足向左抛入唱机与向右拖出删除的溢出空间
            val leftOverflowPx = (640f * density).roundToInt()
            val rightOverflowPx = (420f * density).roundToInt()
            clipBounds = Rect(-leftOverflowPx, 0, w + rightOverflowPx, h)

            val maxByWidth = (w - (24f * density)).roundToInt()
            val maxByHeight = (h * 0.39f).roundToInt()
            newDiscSize = min(maxByWidth, maxByHeight)
                .coerceIn((116f * density).roundToInt(), (168f * density).roundToInt())
            spacingPx = (h * 0.36f).coerceIn(newDiscSize * 0.92f, newDiscSize * 1.12f)
        } else {
            // 仅裁切左右边缘，上方和下方留足溢出空间让居中唱片可完全跟手上抛飞出或向下飞出屏幕外
            val topOverflowPx = (520f * density).roundToInt()
            val bottomOverflowPx = (420f * density).roundToInt()
            clipBounds = Rect(0, -topOverflowPx, w, h + bottomOverflowPx)

            val maxByHeight = (h - (22f * density)).roundToInt()
            val maxByWidth = (w * 0.39f).roundToInt()
            newDiscSize = min(maxByHeight, maxByWidth)
                .coerceIn((116f * density).roundToInt(), (158f * density).roundToInt())
            spacingPx = (w * 0.382f).coerceIn(newDiscSize * 0.94f, newDiscSize * 1.12f)
        }

        if (newDiscSize != discSizePx) {
            discSizePx = newDiscSize
            for (slot in slots) {
                val lp = slot.view.layoutParams as LayoutParams
                if (lp.width != discSizePx || lp.height != discSizePx) {
                    lp.width = discSizePx
                    lp.height = discSizePx
                    slot.view.layoutParams = lp
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (interactionLocked || songs.isEmpty()) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                deckAnimator?.cancel()
                deckAnimator = null
                verticalAnimator?.cancel()
                verticalAnimator = null

                gestureActive = true
                gestureAxis = AXIS_NONE
                downX = event.x
                downY = event.y
                startDeckPos = deckPosition
                hapticReadyTriggered = false
                if (deleteBottomReached) {
                    deleteBottomReached = false
                    onDeleteReadyChanged?.invoke(false)
                }

                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!gestureActive) return false
                velocityTracker?.addMovement(event)
                val dx = event.x - downX
                val dy = event.y - downY
                val isVertical = orientation == Orientation.VERTICAL
                val carouselDelta = if (isVertical) dy else dx
                val crossDelta = if (isVertical) dx else dy

                if (gestureAxis == AXIS_NONE) {
                    if (abs(carouselDelta) < touchSlop && abs(crossDelta) < touchSlop) return true
                    if (abs(crossDelta) > abs(carouselDelta) * 1.15f) {
                        gestureAxis = AXIS_VERTICAL
                        deckPosition = deckPosition.roundToInt().toFloat()
                    } else {
                        gestureAxis = AXIS_HORIZONTAL
                    }
                }

                if (gestureAxis == AXIS_HORIZONTAL) {
                    if (songs.size <= 1) {
                        // 单曲队列提供轻柔橡胶阻尼
                        deckPosition = (-carouselDelta / (spacingPx * 3.8f)).coerceIn(-0.22f, 0.22f)
                    } else {
                        val rawDelta = -carouselDelta / (spacingPx * 1.06f)
                        deckPosition = startDeckPos + ClassicCdDeckMath.applyHorizontalDamping(rawDelta)
                    }
                    updateSlotsVisual(emitHaptic = true)
                } else if (gestureAxis == AXIS_VERTICAL) {
                    val focusIdx = currentFocusedIndex()
                    val isCurrent = focusIdx == playingIndex
                    val maxDown = maxDownDragPx()
                    centerDragY = ClassicCdDeckMath.computeVerticalDragY(crossDelta, isCurrent, density, maxDown)
                    val upProgress = if (!isCurrent && centerDragY < 0f) {
                        (-centerDragY / (abs(ClassicCdDeckMath.THROW_TRIGGER_DP) * density)).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    onUpwardDragProgressChanged?.invoke(upProgress)

                    val atBottom = centerDragY > 0f &&
                        ClassicCdDeckMath.isAtBottomForDelete(centerDragY, maxDown, density)
                    if (atBottom != deleteBottomReached) {
                        deleteBottomReached = atBottom
                        if (atBottom) {
                            val haptic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                HapticFeedbackConstants.CONFIRM
                            } else {
                                HapticFeedbackConstants.LONG_PRESS
                            }
                            performHapticFeedback(haptic)
                        }
                        onDeleteReadyChanged?.invoke(atBottom)
                    }

                    val hintMode = when {
                        centerDragY >= -14f * density -> DragHintMode.HIDDEN
                        isCurrent -> DragHintMode.CURRENT_PLAYING
                        centerDragY <= ClassicCdDeckMath.THROW_TRIGGER_DP * density -> {
                            if (!hapticReadyTriggered) {
                                hapticReadyTriggered = true
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            DragHintMode.RELEASE_READY
                        }
                        else -> {
                            hapticReadyTriggered = false
                            DragHintMode.SWIPE_UP
                        }
                    }
                    onDragHintChanged?.invoke(hintMode)
                    updateSlotsVisual(emitHaptic = false)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!gestureActive) return false
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                val isVertical = orientation == Orientation.VERTICAL
                val carouselVel = if (isVertical) vy else vx
                val crossVel = if (isVertical) vx else vy
                velocityTracker?.recycle()
                velocityTracker = null
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)

                when (gestureAxis) {
                    AXIS_NONE -> {
                        if (!cancelled && songs.size > 1) {
                            val nearest = deckPosition.roundToInt()
                            if (abs(deckPosition - nearest) > 0.02f) {
                                // 惯性滚动中途按停后直接松手：就近稳稳吸附回当前张
                                animateDeckTo(nearest, durationMs = 220L, isFling = false)
                            } else {
                                handleSideDiscTap(if (isVertical) event.y else event.x)
                            }
                        }
                    }
                    AXIS_HORIZONTAL -> {
                        if (songs.size <= 1) {
                            animateDeckTo(0, durationMs = 240L, isFling = false)
                        } else if (cancelled) {
                            animateDeckTo(deckPosition.roundToInt(), durationMs = 240L, isFling = false)
                        } else {
                            val plan = ClassicCdDeckMath.planHorizontalSnap(
                                currentDeckPos = deckPosition,
                                startDeckPos = startDeckPos,
                                velocityPxPerSec = carouselVel,
                                density = density,
                                queueSize = songs.size,
                            )
                            animateDeckTo(
                                targetInt = plan.targetIndex,
                                durationMs = plan.durationMs,
                                isFling = plan.isFling,
                            )
                        }
                    }
                    AXIS_VERTICAL -> {
                        val focusIdx = currentFocusedIndex()
                        val isCurrent = focusIdx == playingIndex
                        val wasAtBottom = deleteBottomReached
                        if (deleteBottomReached) {
                            deleteBottomReached = false
                            onDeleteReadyChanged?.invoke(false)
                        }

                        if (!cancelled && wasAtBottom && focusIdx in songs.indices) {
                            onDragHintChanged?.invoke(DragHintMode.HIDDEN)
                            val accepted = onDeleteSongRequested?.invoke(focusIdx, songs[focusIdx]) == true
                            if (!accepted) {
                                onSwitchBlocked?.invoke()
                                animateVerticalBack(bounce = true)
                            }
                        } else {
                            val launch = !cancelled &&
                                focusIdx in songs.indices &&
                                ClassicCdDeckMath.shouldLaunchThrow(centerDragY, crossVel, isCurrent, density)

                            if (launch) {
                                val accepted = onLaunchSwitchRequested?.invoke(focusIdx, songs[focusIdx]) == true
                                if (!accepted) {
                                    onDragHintChanged?.invoke(DragHintMode.HIDDEN)
                                    onSwitchBlocked?.invoke()
                                    animateVerticalBack(bounce = true)
                                }
                            } else {
                                onDragHintChanged?.invoke(DragHintMode.HIDDEN)
                                val bounce = isCurrent && centerDragY < -12f * density
                                if (bounce) {
                                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                animateVerticalBack(bounce = bounce)
                            }
                        }
                    }
                }
                gestureAxis = AXIS_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleSideDiscTap(tapPos: Float) {
        val center = (if (orientation == Orientation.VERTICAL) height else width) * 0.5f
        val deadZone = discSizePx * 0.45f
        when {
            tapPos < center - deadZone -> animateDeckTo(deckPosition.roundToInt() - 1)
            tapPos > center + deadZone -> animateDeckTo(deckPosition.roundToInt() + 1)
        }
    }

    private fun animateDeckTo(
        targetInt: Int,
        durationMs: Long = 340L,
        isFling: Boolean = false,
    ) {
        deckAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            deckPosition = targetInt.toFloat()
            updateSlotsVisual(emitHaptic = true)
            return
        }
        val start = deckPosition
        deckAnimator = ValueAnimator.ofFloat(start, targetInt.toFloat()).apply {
            duration = durationMs
            interpolator = if (isFling) flingInterpolator else decelInterpolator
            addUpdateListener {
                deckPosition = it.animatedValue as Float
                updateSlotsVisual(emitHaptic = true)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (deckAnimator === animation) {
                        deckAnimator = null
                        deckPosition = targetInt.toFloat()
                        updateSlotsVisual(emitHaptic = false)
                    }
                }
            })
            start()
        }
    }

    /**
     * 下拉触底删除动画：
     * 1. 当前下拉到底部的 CD 顺势加速从底部飞出手机屏幕外；
     * 2. 飞出后回调 [onFlyOutFinished] 执行队列移除，并在本视图内立即将右侧替补 CD 平滑滑入居中（左侧 CD 保持不动）。
     */
    fun playDeleteAndShiftIn(
        deletedQueueIndex: Int,
        onFlyOutFinished: () -> Unit,
        onAllFinished: () -> Unit,
    ) {
        if (deletedQueueIndex !in songs.indices) {
            onAllFinished()
            return
        }
        interactionLocked = true
        cancelActiveGesture()
        verticalAnimator?.cancel()
        verticalAnimator = null
        deleteFlyAnimator?.cancel()
        deleteFlyAnimator = null
        shiftInAnimator?.cancel()
        shiftInAnimator = null

        val flyOutTarget = if (orientation == Orientation.VERTICAL) {
            (width.takeIf { it > 0 }?.toFloat() ?: (240f * density)) + discSizePx + 140f * density
        } else {
            (height.takeIf { it > 0 }?.toFloat() ?: (176f * density)) + discSizePx + 140f * density
        }

        fun finishFlyOutAndShift() {
            onFlyOutFinished()
            if (deletedQueueIndex in songs.indices) {
                val updated = songs.toMutableList().apply { removeAt(deletedQueueIndex) }
                playingIndex = when {
                    updated.isEmpty() -> -1
                    deletedQueueIndex == playingIndex -> ClassicCdDeckMath.wrapIndex(deletedQueueIndex, updated.size)
                    deletedQueueIndex < playingIndex -> playingIndex - 1
                    else -> playingIndex
                }
                songs = updated
            }
            centerDragY = 0f

            if (songs.isEmpty()) {
                rightShiftInOffset = 0f
                hideAllSlots()
                interactionLocked = false
                onAllFinished()
                return
            }

            val nextFocus = ClassicCdDeckMath.wrapIndex(deletedQueueIndex, songs.size)
            deckPosition = nextFocus.toFloat()
            lastReportedAnchorInt = nextFocus
            notifyFocusSong()

            if (!ValueAnimator.areAnimatorsEnabled()) {
                rightShiftInOffset = 0f
                interactionLocked = false
                updateSlotsVisual(emitHaptic = false)
                onAllFinished()
                return
            }

            // 右侧替补 CD 从 +1 位置平滑滑入 0 居中位，左侧 -1 位置保持静止
            rightShiftInOffset = 1f
            updateSlotsVisual(emitHaptic = false)
            shiftInAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = DELETE_SHIFT_IN_DURATION_MS
                interpolator = shiftInInterpolator
                addUpdateListener {
                    rightShiftInOffset = it.animatedValue as Float
                    updateSlotsVisual(emitHaptic = false)
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (shiftInAnimator === animation) shiftInAnimator = null
                        rightShiftInOffset = 0f
                        interactionLocked = false
                        updateSlotsVisual(emitHaptic = false)
                        if (!cancelled) {
                            onAllFinished()
                        }
                    }
                })
                start()
            }
        }

        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishFlyOutAndShift()
            return
        }

        val startY = centerDragY
        deleteFlyAnimator = ValueAnimator.ofFloat(startY, flyOutTarget).apply {
            duration = DELETE_FLY_OUT_DURATION_MS
            interpolator = accelInterpolator
            addUpdateListener {
                centerDragY = it.animatedValue as Float
                updateSlotsVisual(emitHaptic = false)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (deleteFlyAnimator === animation) deleteFlyAnimator = null
                    if (cancelled) {
                        centerDragY = 0f
                        rightShiftInOffset = 0f
                        interactionLocked = false
                        updateSlotsVisual(emitHaptic = false)
                        return
                    }
                    finishFlyOutAndShift()
                }
            })
            start()
        }
    }

    private fun animateVerticalBack(bounce: Boolean) {
        verticalAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            centerDragY = 0f
            onUpwardDragProgressChanged?.invoke(0f)
            updateSlotsVisual(emitHaptic = false)
            return
        }
        val startY = centerDragY
        verticalAnimator = ValueAnimator.ofFloat(startY, 0f).apply {
            duration = if (bounce) 340L else 260L
            interpolator = if (bounce) bounceInterpolator else decelInterpolator
            addUpdateListener {
                centerDragY = it.animatedValue as Float
                val upP = if (centerDragY < 0f) {
                    (-centerDragY / (abs(ClassicCdDeckMath.THROW_TRIGGER_DP) * density)).coerceIn(0f, 1f)
                } else {
                    0f
                }
                onUpwardDragProgressChanged?.invoke(upP)
                updateSlotsVisual(emitHaptic = false)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (verticalAnimator === animation) {
                        verticalAnimator = null
                        centerDragY = 0f
                        onUpwardDragProgressChanged?.invoke(0f)
                        updateSlotsVisual(emitHaptic = false)
                    }
                }
            })
            start()
        }
    }

    private fun updateSlotsVisual(emitHaptic: Boolean) {
        if (songs.isEmpty()) {
            hideAllSlots()
            return
        }

        val anchorInt = deckPosition.roundToInt()
        if (anchorInt != lastReportedAnchorInt) {
            lastReportedAnchorInt = anchorInt
            notifyFocusSong()
            if (emitHaptic && isShown) {
                val now = SystemClock.uptimeMillis()
                if (now - lastHapticTimeMs >= HAPTIC_MIN_INTERVAL_MS) {
                    lastHapticTimeMs = now
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

        val singleSong = songs.size == 1
        for (slot in slots) {
            val isCenter = slot.slotOffset == 0
            val duplicateSide = realisticPresentation && songs.size == 2 &&
                slot.slotOffset == if (deckPosition < anchorInt) 1 else -1
            if ((singleSong && !isCenter) || duplicateSide) {
                slot.view.visibility = INVISIBLE
                continue
            }

            val virtualIdx = anchorInt + slot.slotOffset
            val songIdx = ClassicCdDeckMath.wrapIndex(virtualIdx, songs.size)
            val song = songs[songIdx]
            val isCurrentPlaying = songIdx == playingIndex
            bindSlotArtworkIfNeeded(slot, song)
            slot.view.setPlayingOverlay(
                showOverlay = isCurrentPlaying,
                isPlaying = playbackPlaying,
                progress = playingWaveProgress,
            )

            if (isCenter && hideCenterForFlight) {
                slot.view.visibility = INVISIBLE
                continue
            }

            val shift = if (slot.slotOffset >= 0) rightShiftInOffset else 0f
            val rel = (virtualIdx - deckPosition) + shift
            val effectiveDragY = if (rightShiftInOffset > 0f) 0f else centerDragY
            val transform = ClassicCdDeckMath.computeSlotTransform(
                rel = rel,
                isCenterSlot = isCenter,
                centerDragY = effectiveDragY,
                spacingPx = spacingPx,
                density = density,
            )

            // 核心性能保证：±2 槽位静止时不可见直接设 INVISIBLE（零绘制开销），仅绘制 3 张可见唱片
            if (!transform.visible) {
                if (slot.view.visibility != INVISIBLE) {
                    slot.view.visibility = INVISIBLE
                }
                continue
            }

            if (slot.view.visibility != VISIBLE) {
                slot.view.visibility = VISIBLE
            }
            if (orientation == Orientation.VERTICAL) {
                slot.view.translationX = transform.translationY
                slot.view.translationY = transform.translationX
            } else {
                slot.view.translationX = transform.translationX
                slot.view.translationY = transform.translationY
            }
            slot.view.scaleX = transform.scale
            slot.view.scaleY = transform.scale
            slot.view.alpha = transform.alpha
            slot.view.translationZ = (if (isCenter) 14f else 4f + 6f * transform.elevationFactor) * density
            slot.view.elevation = (if (isCenter) 10f else 3f + 4f * transform.elevationFactor) * density
        }
        synchronizePlayingWaveAnimator()
    }

    private fun bindSlotArtworkIfNeeded(slot: DiscSlotHolder, song: SongInfo) {
        val loader = artworkLoader ?: return
        val localVersion = if (song.type == SongType.LOCAL) (localCoverVersions[song.id] ?: 0L) else 0L
        val key = loader.cacheKey(song, localVersion)
        if (slot.boundCacheKey == key) return

        slot.boundCacheKey = key
        slot.loadJob?.cancel()
        slot.loadJob = null

        val cached = loader.getCached(song, localVersion)
        if (cached != null) {
            slot.currentBitmap = cached.bitmap
            slot.currentTint = cached.tint
            slot.view.bindArtwork(cached.bitmap, cached.tint)
            return
        }

        // 先显示兜底盘面避免旧曲残影，再异步解码该槽位封面与主色
        val fallback = loader.getFallback()
        slot.currentBitmap = fallback.bitmap
        slot.currentTint = fallback.tint
        slot.view.bindArtwork(fallback.bitmap, fallback.tint)

        val coroutineScope = scope ?: return
        val token = ++slot.loadGeneration
        slot.loadJob = coroutineScope.launch {
            val loaded = try {
                loader.load(song, localVersion)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fallback
            }
            if (token != slot.loadGeneration || slot.boundCacheKey != key) return@launch
            slot.currentBitmap = loaded.bitmap
            slot.currentTint = loaded.tint
            slot.view.bindArtwork(loaded.bitmap, loaded.tint)
        }
    }

    private fun notifyFocusSong() {
        val idx = currentFocusedIndex()
        if (idx in songs.indices) {
            onFocusSongChanged?.invoke(idx, songs[idx], songs.size)
        }
    }

    private fun hideAllSlots() {
        for (slot in slots) {
            slot.view.setPlayingOverlay(showOverlay = false, isPlaying = false, progress = 0f)
            slot.view.visibility = INVISIBLE
        }
        synchronizePlayingWaveAnimator()
    }

    private fun synchronizePlayingWaveAnimator() {
        val hasVisiblePlayingSlot = slots.any {
            it.view.visibility == VISIBLE && it.view.isShowingPlayingOverlay()
        }
        val shouldRun = isAttachedToWindow &&
            overlayVisible &&
            playbackPlaying &&
            hasVisiblePlayingSlot &&
            ValueAnimator.areAnimatorsEnabled()

        if (!shouldRun) {
            playingWaveAnimator?.cancel()
            return
        }

        val anim = playingWaveAnimator ?: ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PLAYING_WAVE_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                playingWaveProgress = it.animatedValue as Float
                for (slot in slots) {
                    if (slot.view.visibility == VISIBLE && slot.view.isShowingPlayingOverlay()) {
                        slot.view.updateWaveProgress(playingWaveProgress)
                    }
                }
            }
            playingWaveAnimator = this
        }
        if (!anim.isRunning) {
            anim.start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        synchronizePlayingWaveAnimator()
    }

    override fun onDetachedFromWindow() {
        playingWaveAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun cancelActiveGesture() {
        gestureActive = false
        gestureAxis = AXIS_NONE
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun cancelAnimations() {
        deckAnimator?.cancel()
        deckAnimator = null
        verticalAnimator?.cancel()
        verticalAnimator = null
        deleteFlyAnimator?.cancel()
        deleteFlyAnimator = null
        shiftInAnimator?.cancel()
        shiftInAnimator = null
        rightShiftInOffset = 0f
        playingWaveAnimator?.cancel()
        playingWaveAnimator = null
    }

    private data class DiscSlotHolder(
        val slotOffset: Int,
        val view: DiscSlotView,
        var boundCacheKey: String? = null,
        var loadGeneration: Int = 0,
        var loadJob: Job? = null,
        var currentBitmap: Bitmap? = null,
        var currentTint: Int? = null,
    )

    /** 单个圆形唱片复用槽位视图：0° 正向绘制，直接复用 [CompactDiscRenderer]，并在正在播放曲目上叠加半透明蒙层与三线音乐波浪。 */
    private class DiscSlotView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val renderer = CompactDiscRenderer(density)
        private val overlayMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000 // 与播放队列列表封面蒙层 alpha="0.4" 对齐
            style = Paint.Style.FILL
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val barRect = RectF()

        private var showPlayingOverlay = false
        private var playing = false
        private var waveProgress = 0f

        init {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }

        fun isShowingPlayingOverlay(): Boolean = showPlayingOverlay

        fun setDiscStyle(style: CompactDiscRenderer.DiscStyle) {
            renderer.setStyle(style)
            invalidate()
        }

        fun bindArtwork(bitmap: Bitmap?, tint: Int?) {
            renderer.setArtwork(bitmap)
            renderer.setSurfaceTint(tint)
            invalidate()
        }

        fun clearArtwork() {
            renderer.setArtwork(null)
            renderer.setSurfaceTint(null)
            showPlayingOverlay = false
            playing = false
            invalidate()
        }

        fun setPlayingOverlay(showOverlay: Boolean, isPlaying: Boolean, progress: Float) {
            if (showPlayingOverlay == showOverlay && playing == isPlaying && (!showOverlay || waveProgress == progress)) {
                return
            }
            showPlayingOverlay = showOverlay
            playing = isPlaying
            waveProgress = progress
            invalidate()
        }

        fun updateWaveProgress(progress: Float) {
            waveProgress = progress
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            renderer.setSize(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // 卡片内唱片全部 0° 正向排布，不旋转、不改变角度
            renderer.draw(canvas, 0f)
            if (showPlayingOverlay && width > 0 && height > 0) {
                drawPlayingOverlay(canvas)
            }
        }

        private fun drawPlayingOverlay(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = (min(cx, cy) - density).coerceAtLeast(0f)
            if (radius <= 0f) return

            // 1. 40% 黑色圆形蒙层（对齐播放队列当前曲封面蒙层）
            canvas.drawCircle(cx, cy, radius, overlayMaskPaint)

            // 2. 居中三线音乐波浪（与 PlayingSpectrumView 相同的相位与静止比例）
            val scale = (radius / (73f * density)).coerceIn(0.75f, 1.25f)
            val barWidth = 3.4f * density * scale
            val barGap = 6.0f * density * scale
            val barRadius = barWidth * 0.5f
            val spectrumMaxH = 28f * density * scale
            val spectrumTotalW = barWidth * 3f + barGap * 2f
            val spectrumStartX = cx - spectrumTotalW * 0.5f

            for (index in 0 until 3) {
                val barHeight = if (!playing) {
                    spectrumMaxH * STATIC_BAR_RATIOS[index]
                } else {
                    val wave = ((sin((waveProgress + BAR_PHASES[index]) * 2.0 * PI) + 1.0) * 0.5).toFloat()
                    spectrumMaxH * (MIN_BAR_RATIO + (MAX_BAR_RATIO - MIN_BAR_RATIO) * wave)
                }
                val left = spectrumStartX + index * (barWidth + barGap)
                val top = cy - barHeight * 0.5f
                barRect.set(left, top, left + barWidth, top + barHeight)
                canvas.drawRoundRect(barRect, barRadius, barRadius, wavePaint)
            }
        }
    }

    companion object {
        private val SLOT_OFFSETS = intArrayOf(-2, -1, 0, 1, 2)
        private const val AXIS_NONE = 0
        private const val AXIS_HORIZONTAL = 1
        private const val AXIS_VERTICAL = 2
        private const val HAPTIC_MIN_INTERVAL_MS = 35L
        private const val DELETE_FLY_OUT_DURATION_MS = 220L
        private const val DELETE_SHIFT_IN_DURATION_MS = 300L
        private const val SHIFT_LEFT_DURATION_MS = 320L
        private const val PLAYING_WAVE_DURATION_MS = 700L
        private const val MIN_BAR_RATIO = 0.36f
        private const val MAX_BAR_RATIO = 0.88f
        private val BAR_PHASES = floatArrayOf(0f, 0.33f, 0.66f)
        private val STATIC_BAR_RATIOS = floatArrayOf(0.46f, 0.72f, 0.56f)
    }
}
