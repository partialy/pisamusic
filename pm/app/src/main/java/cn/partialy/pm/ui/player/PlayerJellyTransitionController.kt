package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.widget.MiniPlayerCardView
import cn.partialy.pm.ui.widget.MiniPlayerFadingTitleView
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.PmHorizontalFadeLinearLayout
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 单组件双布局连续形变控制器：
 * - 形变期间由 overlay 独占可见性（真实迷你条 View.INVISIBLE 暂停旋转，morphContainer.alpha 恒为 1f）；
 * - 封面中心基于不旋转的 miniPlayerVinylHost 测量，仅内部 coverImage 旋转至真实静止角；
 * - 单一主歌名与行内歌手后缀全程可见，按混合背景亮度保持可读对比，并使用 GPU clipBounds 零布局抖动裁切；
 * - 高度比驱动单行收拢与右侧控件锚定顶边，终点同帧切换显示权，杜绝重影与闪烁。
 */
internal class PlayerJellyTransitionController(
    private val overlayRoot: ViewGroup,
    private val scrimView: View,
    private val morphContainer: View,
    private val backdropView: View,
    private val contentView: View,
    private val morphGlassSurface: PmFeatheredGlassView,
    private val miniSurfaceView: View,
    private val miniControlsView: ImageView,
    private val titleGroup: ViewGroup,
    private val inlineTitleRow: PmHorizontalFadeLinearLayout,
    private val titleView: TextView,
    private val artistSuffixView: TextView,
    private val artistView: TextView,
    private val vinylRingView: View,
    private val coverCard: ViewGroup,
    private val coverImage: ImageView,
    private val anchorViewProvider: () -> View?,
    private val currentSongProvider: () -> SongInfo?,
    private val playbackBadgeKeyProvider: () -> String,
    private val targetSnapshotProvider: () -> PlayerTargetSnapshot?,
    private val onApplyMorphFrame: (PlayerJellySpringMath.MorphFrame, Float, Float) -> Unit,
    private val onMorphActiveChanged: (Boolean) -> Unit,
    private val onSystemBarsDarkChanged: (Boolean) -> Unit,
) {
    private val density = overlayRoot.resources.displayMetrics.density
    private val minValidTravelPx = MIN_VALID_TRAVEL_DP * density
    private val maxCollapseOvershootPx = MAX_COLLAPSE_OVERSHOOT_DP * density
    private val collisionBufferPx = TITLE_COLLISION_BUFFER_DP * density
    private val coverTitleGapPx = COVER_TITLE_GAP_DP * density
    private val controlsSlideDistancePx = CONTROLS_SLIDE_DISTANCE_DP * density
    private val miniSurfaceDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
    }
    private val inertia = PlayerMorphInertia()
    private var lastInertiaFrameMs = 0L
    private var inertiaLoopRunning = false

    private var currentMorphBounds: PlayerJellySpringMath.RectBounds? = null
    private var currentCardCornerRadiusPx = 0f
    private var currentCoverCornerRadiusPx = 0f
    private var currentCoverScale = 1f

    private var progress = 0f
    private var progressVelocity = 0f

    private var springRunning = false
    private var interactiveDragging = false
    private var morphSessionActive = false
    private var sessionToken = 0L
    private var expandingPressLiftActive = false

    private var springStartValue = 0f
    private var springTarget = 1f
    private var springInitVelocity = 0f
    private var springStartTimeMs = 0L
    private var springParams = PlayerJellySpringMath.EXPAND_SPRING
    private var activeSpringToken = -1L
    private var onSettledCallback: (() -> Unit)? = null

    private var anchorSnapshot: PlayerAnchorSnapshot? = null
    private var targetSnapshot: PlayerTargetSnapshot? = null
    private var activeAnchorRef: WeakReference<View>? = null
    private var hiddenTargetCoverRef: WeakReference<View>? = null
    private var hiddenTargetTitleRef: WeakReference<View>? = null

    private var reusableControlsBitmap: Bitmap? = null
    private var controlsCacheKey: String? = null
    private var controlsWidthPx = 0
    private var controlsHeightPx = 0

    private var screenCornerRadiusPx = 36f * density
    private var activeFullRect = fullScreenRect()
    private var sharedCoverConfigured = false
    private var sharedTitleConfigured = false
    private var miniControlsConfigured = false
    private var vinylRingConfigured = false
    private var morphActiveNotified = false
    private var lastDarkSystemBarsApplied: Boolean? = null
    private var prewarmPosted = false
    private var released = false

    val isAnimating: Boolean get() = springRunning || interactiveDragging
    val isSpringRunning: Boolean get() = springRunning
    val currentProgress: Float get() = progress.coerceIn(0f, 1f)

    private val morphOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val bounds = currentMorphBounds
            if (bounds == null) {
                outline.setRect(0, 0, view.width, view.height)
                return
            }
            val r = currentCardCornerRadiusPx.coerceAtLeast(0f)
            if (r <= 0.5f) {
                outline.setRect(
                    bounds.left.roundToInt(),
                    bounds.top.roundToInt(),
                    bounds.right.roundToInt(),
                    bounds.bottom.roundToInt(),
                )
            } else {
                outline.setRoundRect(
                    bounds.left.roundToInt(),
                    bounds.top.roundToInt(),
                    bounds.right.roundToInt(),
                    bounds.bottom.roundToInt(),
                    r,
                )
            }
        }
    }

    private val coverOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return
            val unscaledRadius = (currentCoverCornerRadiusPx / currentCoverScale.coerceAtLeast(0.05f))
                .coerceIn(0f, minOf(w, h) * 0.5f)
            if (unscaledRadius <= 0.5f) {
                outline.setRect(0, 0, w, h)
            } else {
                outline.setRoundRect(0, 0, w, h, unscaledRadius)
            }
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!springRunning || released || activeSpringToken != sessionToken) return
            val nowMs = SystemClock.uptimeMillis()
            val elapsedSec = ((nowMs - springStartTimeMs).coerceAtLeast(0L)) / 1000f
            val dtSec = resolveDtSec(nowMs)
            val state = PlayerJellySpringMath.sampleSpring(
                start = springStartValue,
                target = springTarget,
                initialVelocity = springInitVelocity,
                timeSec = elapsedSec,
                params = springParams,
            )
            val rawValue = state.value
            val clamped = rawValue.coerceIn(0f, 1f)
            progress = clamped
            progressVelocity = state.velocity
            val collapseOvershootYPx = if (springTarget < 0.5f && rawValue < 0f) {
                PlayerJellySpringMath.computeCollapseOvershootYPx(
                    rawProgress = rawValue,
                    travelDistancePx = resolveTravelDistancePx(),
                    maxOvershootPx = maxCollapseOvershootPx,
                )
            } else {
                0f
            }
            val snap = inertia.step(clamped, dtSec, density)
            applyCurrentProgress(clamped, snap, collapseOvershootYPx)

            // 使用未夹紧值判稳，避免在下探最低点（velocity == 0, clamped == 0）误判已停稳而截断回弹。
            val mainSettled = abs(rawValue - springTarget) < SETTLE_POSITION_EPS &&
                abs(state.velocity) < SETTLE_VELOCITY_EPS
            val inertiaSettled = inertia.isSettled(springTarget)
            val timedOut = elapsedSec >= MAX_SPRING_DURATION_SEC
            if ((mainSettled && inertiaSettled) || timedOut) {
                finishSpring(activeSpringToken)
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private val dragInertiaCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!interactiveDragging || springRunning || released) {
                inertiaLoopRunning = false
                return
            }
            val nowMs = SystemClock.uptimeMillis()
            val dtSec = resolveDtSec(nowMs)
            val snap = inertia.step(progress, dtSec, density)
            applyCurrentProgress(progress, snap)
            if (inertia.isSettled(progress)) {
                inertiaLoopRunning = false
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        scrimView.visibility = View.GONE
        scrimView.alpha = 0f
        miniSurfaceView.background = miniSurfaceDrawable
        morphContainer.outlineProvider = morphOutlineProvider
        morphContainer.clipToOutline = true
        coverCard.outlineProvider = coverOutlineProvider
        coverCard.clipToOutline = true
    }

    fun resolveTravelDistancePx(): Float {
        val fullTop = activeFullRect.top
        val miniTop = anchorSnapshot?.containerBounds?.top
            ?: anchorViewProvider()?.takeIf {
                it.isAttachedToWindow && it.visibility != View.GONE && it.width > 0 && it.height > 0
            }?.let { unscaledBoundsInRoot(it).top }
            ?: fallbackAnchorRect().top
        return PlayerJellySpringMath.computeTravelDistancePx(
            fullTopPx = fullTop,
            miniTopPx = miniTop,
            containerHeightPx = activeFullRect.height,
            minValidTravelPx = minValidTravelPx,
        )
    }

    fun startExpand(onSettled: () -> Unit = {}) {
        if (released) return
        val token = nextSessionToken()
        stopInertiaLoop()
        expandingPressLiftActive = true
        if (!morphSessionActive) {
            progress = 0f
            progressVelocity = 0f
            inertia.reset(0f)
            beginMorphSession(allowPrepareControls = true, isExpanding = true)
        }

        overlayRoot.visibility = View.VISIBLE
        if (!ValueAnimator.areAnimatorsEnabled()) {
            snapToExpanded()
            onSettled()
            return
        }

        interactiveDragging = false
        springStartValue = progress.coerceIn(0f, 0.995f)
        springTarget = 1f
        springInitVelocity = progressVelocity.coerceAtLeast(0f)
        springParams = PlayerJellySpringMath.EXPAND_SPRING
        springStartTimeMs = SystemClock.uptimeMillis()
        lastInertiaFrameMs = springStartTimeMs
        activeSpringToken = token
        onSettledCallback = onSettled

        applyCurrentProgress(springStartValue, inertia.step(springStartValue, 0.008f, density))
        hideNonMiniPlayerAnchor()
        startChoreographer()
    }

    fun startCollapse(onSettled: () -> Unit) {
        if (released) {
            onSettled()
            return
        }
        val token = nextSessionToken()
        stopInertiaLoop()
        expandingPressLiftActive = false
        if (!morphSessionActive) {
            progress = 1f
            progressVelocity = 0f
            inertia.reset(1f)
            beginMorphSession(allowPrepareControls = true, isExpanding = false)
        }

        overlayRoot.visibility = View.VISIBLE
        if (!ValueAnimator.areAnimatorsEnabled()) {
            snapToCollapsed()
            onSettled()
            return
        }

        interactiveDragging = false
        springStartValue = progress.coerceIn(0.005f, 1f)
        springTarget = 0f
        springInitVelocity = progressVelocity.coerceAtMost(0f)
        springParams = PlayerJellySpringMath.COLLAPSE_SPRING
        springStartTimeMs = SystemClock.uptimeMillis()
        lastInertiaFrameMs = springStartTimeMs
        activeSpringToken = token
        onSettledCallback = onSettled

        applyCurrentProgress(springStartValue, inertia.step(springStartValue, 0.008f, density))
        hideNonMiniPlayerAnchor()
        startChoreographer()
    }

    fun beginInteractiveDrag(fromInterrupt: Boolean) {
        if (released) return
        nextSessionToken()
        stopSpring()
        onSettledCallback = null
        expandingPressLiftActive = false
        if (!fromInterrupt || !morphSessionActive) {
            progress = 1f
            progressVelocity = 0f
            inertia.reset(1f)
            beginMorphSession(allowPrepareControls = true, isExpanding = false)
        }
        interactiveDragging = true
        lastInertiaFrameMs = SystemClock.uptimeMillis()
        overlayRoot.visibility = View.VISIBLE
        applyCurrentProgress(progress, inertia.step(progress, 0.008f, density))
        hideNonMiniPlayerAnchor()
        ensureDragInertiaLoop()
    }

    fun updateInteractiveDrag(nextProgress: Float) {
        if (released || !interactiveDragging) return
        val nowMs = SystemClock.uptimeMillis()
        val dtSec = resolveDtSec(nowMs)
        val p = nextProgress.coerceIn(0f, 1f)
        progress = p
        progressVelocity = 0f
        val snap = inertia.step(p, dtSec, density)
        applyCurrentProgress(p, snap)
        ensureDragInertiaLoop()
    }

    fun finishInteractiveDrag(
        targetProgress: Float,
        velocityYPxPerSec: Float,
        onCollapsed: () -> Unit,
        onRestored: () -> Unit,
    ) {
        if (released) {
            if (targetProgress < 0.5f) onCollapsed() else onRestored()
            return
        }
        val token = nextSessionToken()
        interactiveDragging = false
        stopInertiaLoop()
        val target = if (targetProgress < 0.5f) 0f else 1f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            if (target < 0.5f) {
                snapToCollapsed()
                onCollapsed()
            } else {
                snapToExpanded()
                onRestored()
            }
            return
        }

        val travel = resolveTravelDistancePx()
        val initVel = PlayerJellySpringMath.velocityToProgressVelocity(velocityYPxPerSec, travel)
        if (target < 0.5f) {
            expandingPressLiftActive = false
            val miniH = anchorSnapshot?.containerBounds?.height ?: (52f * density)
            inertia.triggerBottomTailImpulse(
                downwardVelocityPxPerSec = velocityYPxPerSec,
                miniHeightPx = miniH,
            )
        }

        springStartValue = progress.coerceIn(0f, 1f)
        springTarget = target
        springInitVelocity = initVel
        springParams = if (target < 0.5f) {
            PlayerJellySpringMath.COLLAPSE_SPRING
        } else {
            PlayerJellySpringMath.RESTORE_SPRING
        }
        springStartTimeMs = SystemClock.uptimeMillis()
        lastInertiaFrameMs = springStartTimeMs
        activeSpringToken = token
        onSettledCallback = if (target < 0.5f) onCollapsed else onRestored

        applyCurrentProgress(springStartValue, inertia.step(springStartValue, 0.008f, density))
        hideNonMiniPlayerAnchor()
        startChoreographer()
    }

    fun handleDragCancelled(
        currentProgress: Float,
        onCollapsed: () -> Unit,
        onRestored: () -> Unit,
    ) {
        val target = if (currentProgress < 0.5f) 0f else 1f
        finishInteractiveDrag(
            targetProgress = target,
            velocityYPxPerSec = 0f,
            onCollapsed = onCollapsed,
            onRestored = onRestored,
        )
    }

    fun snapToExpanded() {
        nextSessionToken()
        stopSpring()
        stopInertiaLoop()
        interactiveDragging = false
        morphSessionActive = false
        expandingPressLiftActive = false
        onSettledCallback = null
        progress = 1f
        progressVelocity = 0f
        inertia.reset(1f)

        resetMorphLayers()
        restoreTargetViews()
        restoreAnchorView()
        notifyMorphActive(false)
        ensureContentViewIdentity()

        currentMorphBounds = null
        currentCardCornerRadiusPx = 0f
        resetMorphContainerTransform()
        overlayRoot.visibility = View.VISIBLE
        notifySystemBarsDark(true)
        clearSnapshots()
        scheduleControlsPrewarm()
    }

    fun snapToCollapsed() {
        nextSessionToken()
        stopSpring()
        stopInertiaLoop()
        interactiveDragging = false
        morphSessionActive = false
        expandingPressLiftActive = false
        onSettledCallback = null
        progress = 0f
        progressVelocity = 0f
        inertia.reset(0f)

        // 同帧撤下转场层，再把显示权交还给锚点。
        overlayRoot.visibility = View.GONE
        restoreAnchorView()
        resetMorphLayers()
        restoreTargetViews()
        notifyMorphActive(false)
        ensureContentViewIdentity()

        currentMorphBounds = null
        currentCardCornerRadiusPx = 0f
        resetMorphContainerTransform()
        lastDarkSystemBarsApplied = null
        clearSnapshots()
    }

    /** 曲目或容器尺寸变更时作废静止缓存，避免下次收起飞向旧位置。 */
    fun invalidateEndpointsForStateChange() {
        if (springRunning || interactiveDragging || morphSessionActive) return
        controlsCacheKey = null
        clearSnapshots()
        if (overlayRoot.visibility == View.VISIBLE && progress >= 0.99f) {
            scheduleControlsPrewarm()
        }
    }

    fun release() {
        released = true
        nextSessionToken()
        stopSpring()
        stopInertiaLoop()
        interactiveDragging = false
        morphSessionActive = false
        expandingPressLiftActive = false
        onSettledCallback = null
        resetMorphLayers()
        restoreTargetViews()
        restoreAnchorView()
        notifyMorphActive(false)
        ensureContentViewIdentity()
        resetMorphContainerTransform()
        clearSnapshots()
        recycleControlsBitmap()
    }

    private fun nextSessionToken(): Long {
        sessionToken += 1L
        return sessionToken
    }

    private fun resolveDtSec(nowMs: Long): Float {
        val raw = if (lastInertiaFrameMs > 0L) (nowMs - lastInertiaFrameMs).coerceAtLeast(1L) else 8L
        lastInertiaFrameMs = nowMs
        return (raw / 1000f).coerceIn(0.001f, 0.032f)
    }

    private fun ensureDragInertiaLoop() {
        if (inertiaLoopRunning || !interactiveDragging || springRunning || released) return
        inertiaLoopRunning = true
        Choreographer.getInstance().postFrameCallback(dragInertiaCallback)
    }

    private fun stopInertiaLoop() {
        inertiaLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(dragInertiaCallback)
    }

    private fun resetMorphContainerTransform() {
        morphContainer.alpha = 1f
        morphContainer.scaleX = 1f
        morphContainer.scaleY = 1f
        morphContainer.translationX = 0f
        morphContainer.translationY = 0f
        morphContainer.rotation = 0f
        morphContainer.elevation = 0f
        morphContainer.clipToOutline = false
        morphContainer.invalidateOutline()
    }

    private fun beginMorphSession(allowPrepareControls: Boolean, isExpanding: Boolean) {
        activeFullRect = fullScreenRect()
        screenCornerRadiusPx = resolveScreenCornerRadiusPx()
        ensureContentViewIdentity()

        val anchor = captureAnchorSnapshot(allowPrepareControls, isExpanding)
        val target = targetSnapshotProvider()
        anchorSnapshot = anchor
        targetSnapshot = target
        morphSessionActive = true
        val anchorView = anchor.anchorView?.takeIf { it.isAttachedToWindow }
        if (activeAnchorRef?.get() !== anchorView) restoreAnchorView()
        activeAnchorRef = anchorView?.let(::WeakReference)
        (anchorView as? MiniPlayerCardView)?.setMorphAnchorHidden(true)

        backdropView.setBackgroundColor(target?.backdropColor ?: PlayerTargetSnapshot.DEFAULT_BACKDROP_COLOR)
        backdropView.alpha = 1f
        backdropView.visibility = View.VISIBLE

        val liveGlassSource = anchor.glassSourceView
        if (anchor.useLiveGlassBackdrop && liveGlassSource != null) {
            miniSurfaceView.visibility = View.GONE
            val initW = anchor.containerBounds.width.roundToInt().coerceAtLeast(1)
            val initH = anchor.containerBounds.height.roundToInt().coerceAtLeast(1)
            morphGlassSurface.layoutParams?.let { lp ->
                lp.width = initW
                lp.height = initH
            }
            morphGlassSurface.measure(
                View.MeasureSpec.makeMeasureSpec(initW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(initH, View.MeasureSpec.EXACTLY),
            )
            morphGlassSurface.layout(0, 0, initW, initH)
            morphGlassSurface.sampleAtVisualPosition = true
            morphGlassSurface.syncMaterialFrom(liveGlassSource)
            morphGlassSurface.glassProgress = 1f
            morphGlassSurface.alpha = 1f
            // 使用 INVISIBLE 避免后续切到 VISIBLE 时触发父容器重排清零尺寸
            morphGlassSurface.visibility = View.INVISIBLE
        } else {
            morphGlassSurface.visibility = View.GONE
            morphGlassSurface.bindBackdropSource(null, null)
            miniSurfaceDrawable.setColor(anchor.miniSurfaceColor)
            if (anchor.miniSurfaceStrokeColor != 0) {
                miniSurfaceDrawable.setStroke(
                    (1f * density).roundToInt().coerceAtLeast(1),
                    anchor.miniSurfaceStrokeColor,
                )
            } else {
                miniSurfaceDrawable.setStroke(0, Color.TRANSPARENT)
            }
            miniSurfaceView.visibility = View.VISIBLE
        }

        configureMiniControlsLayer(anchor)
        configureVinylRingLayer(anchor)
        configureSharedCoverLayer(anchor, target)
        configureSharedTitleLayer(anchor, target)

        hideTargetViews(target)
        morphContainer.alpha = 1f
        morphContainer.clipToOutline = true
        notifyMorphActive(true)
    }

    private fun hideNonMiniPlayerAnchor() {
        val anchor = activeAnchorRef?.get() ?: return
        if (anchor !is MiniPlayerCardView && anchor.isAttachedToWindow) {
            anchor.visibility = View.INVISIBLE
        }
    }

    private fun configureMiniControlsLayer(anchor: PlayerAnchorSnapshot) {
        val bmp = anchor.controlsBitmap
        if (anchor.isFullMiniPlayer && bmp != null && !bmp.isRecycled &&
            anchor.controlsWidthPx > 0 && anchor.controlsHeightPx > 0
        ) {
            miniControlsView.setImageBitmap(bmp)
            val w = anchor.controlsWidthPx
            val h = anchor.controlsHeightPx
            if (miniControlsView.layoutParams.width != w || miniControlsView.layoutParams.height != h) {
                miniControlsView.layoutParams = miniControlsView.layoutParams.apply {
                    width = w
                    height = h
                }
            }
            miniControlsView.scaleX = 1f
            miniControlsView.scaleY = 1f
            miniControlsView.pivotX = w.toFloat()
            miniControlsView.pivotY = h * 0.5f
            miniControlsView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            miniControlsView.visibility = View.VISIBLE
            miniControlsConfigured = true
        } else {
            miniControlsView.setImageDrawable(null)
            miniControlsView.visibility = View.GONE
            miniControlsConfigured = false
        }
    }

    private fun configureVinylRingLayer(anchor: PlayerAnchorSnapshot) {
        val vb = anchor.vinylBounds
        if (vb != null && vb.width > 1f && vb.height > 1f) {
            val w = vb.width.roundToInt().coerceAtLeast(1)
            val h = vb.height.roundToInt().coerceAtLeast(1)
            if (vinylRingView.layoutParams.width != w || vinylRingView.layoutParams.height != h) {
                vinylRingView.layoutParams = vinylRingView.layoutParams.apply {
                    width = w
                    height = h
                }
            }
            vinylRingView.pivotX = w * 0.5f
            vinylRingView.pivotY = h * 0.5f
            vinylRingView.rotation = 0f
            vinylRingView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            vinylRingView.visibility = View.VISIBLE
            vinylRingConfigured = true
        } else {
            vinylRingView.visibility = View.GONE
            vinylRingConfigured = false
        }
    }

    private fun configureSharedCoverLayer(
        anchor: PlayerAnchorSnapshot,
        target: PlayerTargetSnapshot?,
    ) {
        val miniRect = anchor.coverBounds
        val playerRect = target?.coverBounds
        val drawable = target?.coverDrawable ?: anchor.coverDrawable
        if (miniRect != null && playerRect != null && drawable != null) {
            val cloned = drawable.constantState?.newDrawable(overlayRoot.resources)?.mutate() ?: drawable
            coverImage.setImageDrawable(cloned)
            val targetW = playerRect.width.roundToInt().coerceAtLeast(1)
            val targetH = playerRect.height.roundToInt().coerceAtLeast(1)
            if (coverCard.layoutParams.width != targetW || coverCard.layoutParams.height != targetH) {
                coverCard.layoutParams = coverCard.layoutParams.apply {
                    width = targetW
                    height = targetH
                }
            }
            coverCard.pivotX = 0f
            coverCard.pivotY = 0f
            coverCard.rotation = 0f
            coverImage.pivotX = targetW * 0.5f
            coverImage.pivotY = targetH * 0.5f
            coverImage.rotation = 0f
            coverCard.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            coverCard.visibility = View.VISIBLE
            sharedCoverConfigured = true
        } else {
            coverCard.visibility = View.GONE
            coverImage.setImageDrawable(null)
            coverImage.rotation = 0f
            sharedCoverConfigured = false
        }
    }

    private fun configureSharedTitleLayer(
        anchor: PlayerAnchorSnapshot,
        target: PlayerTargetSnapshot?,
    ) {
        val miniTitle = anchor.titleBounds
        val playerTitle = target?.titleBounds
        if (miniTitle != null && playerTitle != null && anchor.songTitle.isNotBlank() &&
            target.titleTextSizePx > 1f && anchor.titleTextSizePx > 1f
        ) {
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, target.titleTextSizePx)
            titleView.setTextColor(Color.WHITE)
            titleView.text = anchor.songTitle
            artistSuffixView.setTextSize(TypedValue.COMPLEX_UNIT_PX, target.titleTextSizePx)
            artistSuffixView.text = if (anchor.artistName.isNotBlank()) " - ${anchor.artistName}" else ""
            artistSuffixView.visibility = if (anchor.artistName.isBlank()) View.GONE else View.VISIBLE
            artistSuffixView.alpha = 0f

            artistView.text = anchor.artistName
            artistView.visibility = if (anchor.artistName.isBlank()) View.GONE else View.VISIBLE
            val gravity = if (target.titleCentered) Gravity.CENTER_HORIZONTAL else Gravity.START
            artistView.gravity = gravity
            (titleGroup as? LinearLayout)?.gravity = Gravity.START
            titleView.gravity = Gravity.START
            artistSuffixView.gravity = Gravity.START

            titleGroup.layoutParams = titleGroup.layoutParams.apply {
                width = ViewGroup.LayoutParams.WRAP_CONTENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            inlineTitleRow.layoutParams = inlineTitleRow.layoutParams.apply {
                width = ViewGroup.LayoutParams.WRAP_CONTENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            // 使用软件层避免 HW FBO 与 clipBounds 的跨版本裁切差异。
            titleGroup.setLayerType(View.LAYER_TYPE_NONE, null)
            titleGroup.pivotX = 0f
            titleGroup.pivotY = 0f
            titleGroup.visibility = View.VISIBLE
            sharedTitleConfigured = true
        } else {
            titleGroup.visibility = View.GONE
            inlineTitleRow.clearDynamicRightFade()
            sharedTitleConfigured = false
        }
    }

    private fun applyCurrentProgress(
        p: Float,
        inertiaSnap: PlayerMorphInertia.InertiaSnapshot,
        collapseOvershootYPx: Float = 0f,
    ) {
        val anchor = anchorSnapshot ?: return
        val target = targetSnapshot
        val full = activeFullRect
        val dragElevationPx = maxOf(anchor.miniCardElevationPx, 10f * density)

        val frame = PlayerJellySpringMath.evaluateMorphFrame(
            progress = p,
            fullRect = full,
            miniRect = anchor.containerBounds,
            screenCornerRadiusPx = screenCornerRadiusPx,
            miniCornerRadiusPx = anchor.cornerRadiusPx,
            playerCoverRect = if (sharedCoverConfigured) target?.coverBounds else null,
            miniCoverRect = if (sharedCoverConfigured) anchor.coverBounds else null,
            playerCoverRadiusPx = target?.coverCornerRadiusPx ?: 0f,
            miniCoverRadiusPx = anchor.coverCornerRadiusPx,
            miniCoverRotationDeg = anchor.coverRotationDeg,
            initialPressScale = if (expandingPressLiftActive) anchor.initialPressScale else 1f,
            miniCardElevationPx = anchor.miniCardElevationPx,
            dragElevationPx = dragElevationPx,
            miniSurfaceAlphaFraction = anchor.miniSurfaceAlphaFraction,
            playerTitleRect = if (sharedTitleConfigured) target?.titleBounds else null,
            miniTitleRect = if (sharedTitleConfigured) anchor.titleBounds else null,
            playerTitleBaselineY = target?.titleBaselineY ?: 0f,
            miniTitleBaselineY = anchor.titleBaselineY,
            playerTitleTextSizePx = target?.titleTextSizePx ?: 0f,
            miniTitleTextSizePx = anchor.titleTextSizePx,
            playerTitleCentered = target?.titleCentered == true,
            collisionBufferPx = collisionBufferPx,
            coverTitleGapPx = coverTitleGapPx,
            controlsWidthPx = if (miniControlsConfigured) controlsWidthPx.toFloat() else 0f,
            controlsRightInsetPx = anchor.controlsRightInsetPx,
            controlsTopLocalY = anchor.controlsTopLocalY,
            controlsGapToTitlePx = anchor.controlsGapToTitlePx,
            controlsSlideDistancePx = controlsSlideDistancePx,
            bottomProgress = inertiaSnap.bottomProgress,
            bottomTailPx = inertiaSnap.bottomTailPx,
            widthBreathScale = inertiaSnap.widthBreathScale,
            coverInertiaOffsetYPx = inertiaSnap.coverOffsetYPx,
            titleInertiaOffsetYPx = inertiaSnap.titleOffsetYPx,
            useLiveGlassBackdrop = anchor.useLiveGlassBackdrop,
        )

        // 1. 独占渲染容器：alpha 恒为 1f；收起下探与回弹全程保持 1:1 刚性比例，仅施加纵向位移。
        morphContainer.alpha = 1f
        morphContainer.pivotX = frame.cardBounds.centerX
        morphContainer.pivotY = frame.cardBounds.centerY
        morphContainer.scaleX = frame.pressLiftScale
        morphContainer.scaleY = frame.pressLiftScale
        morphContainer.translationX = 0f
        morphContainer.translationY = collapseOvershootYPx
        morphContainer.rotation = 0f
        morphContainer.elevation = frame.cardElevationPx

        // 2. 外框圆角矩形（GPU Outline 裁切，绝不缩放 contentView）。
        currentMorphBounds = frame.cardBounds
        currentCardCornerRadiusPx = frame.cardCornerRadiusPx
        morphContainer.clipToOutline = true
        morphContainer.invalidateOutline()

        // 3. 单一连续表面混合：实时玻璃模式下背景平滑淡出露出下层真玻璃，实底模式维持纯色混合。
        backdropView.alpha = frame.playerBackgroundAlpha
        if (anchor.useLiveGlassBackdrop) {
            miniSurfaceView.visibility = View.GONE
            if (frame.dockProgress > 0.005f) {
                val targetW = frame.cardBounds.width.roundToInt().coerceAtLeast(1)
                val targetH = frame.cardBounds.height.roundToInt().coerceAtLeast(1)
                if (morphGlassSurface.visibility != View.VISIBLE) {
                    morphGlassSurface.visibility = View.VISIBLE
                }
                morphGlassSurface.layoutParams?.let { lp ->
                    lp.width = targetW
                    lp.height = targetH
                }
                if (morphGlassSurface.width != targetW || morphGlassSurface.height != targetH) {
                    morphGlassSurface.measure(
                        View.MeasureSpec.makeMeasureSpec(targetW, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(targetH, View.MeasureSpec.EXACTLY),
                    )
                    morphGlassSurface.layout(0, 0, targetW, targetH)
                }
                morphGlassSurface.translationX = frame.cardBounds.left
                morphGlassSurface.translationY = frame.cardBounds.top
                morphGlassSurface.samplingVisualScale = frame.pressLiftScale
                morphGlassSurface.liquidCornerRadiusPx = frame.cardCornerRadiusPx
                morphGlassSurface.notifyBackdropChanged()
            } else if (morphGlassSurface.visibility != View.INVISIBLE) {
                morphGlassSurface.visibility = View.INVISIBLE
            }
        } else {
            miniSurfaceDrawable.cornerRadius = frame.cardCornerRadiusPx
            miniSurfaceView.alpha = frame.surfaceBlend
        }

        // 4. 播放页主体整体下沉与分段退场。
        val coverDeltaY = if (frame.coverBounds != null && target?.coverBounds != null) {
            frame.coverBounds.top - target.coverBounds.top
        } else {
            frame.cardBounds.top
        }
        val titleDeltaY = if (frame.hasSharedTitle && target?.titleBaselineY != null && target.titleBaselineY > 0f) {
            frame.titleBaselineY - target.titleBaselineY
        } else {
            frame.cardBounds.top
        }
        onApplyMorphFrame(frame, coverDeltaY, titleDeltaY)

        // 5. 右侧迷你控件锚定 cardTop，随单行收拢滑入且保持 1:1 比例。
        if (miniControlsConfigured && miniControlsView.visibility == View.VISIBLE) {
            val left = frame.cardBounds.right - anchor.controlsRightInsetPx - controlsWidthPx + frame.controlsOffsetX
            miniControlsView.translationX = left
            miniControlsView.translationY = frame.controlsTopY
            miniControlsView.scaleX = frame.controlsScale
            miniControlsView.scaleY = frame.controlsScale
            miniControlsView.alpha = frame.controlsAlpha
        }

        // 6. 黑胶外圈始终保持 0° 不旋转，跟随共享封面中心。
        val cb = frame.coverBounds
        if (vinylRingConfigured && cb != null && vinylRingView.visibility == View.VISIBLE) {
            val vbW = vinylRingView.layoutParams.width.coerceAtLeast(1).toFloat()
            val vbH = vinylRingView.layoutParams.height.coerceAtLeast(1).toFloat()
            val miniCoverW = (anchor.coverBounds?.width ?: 1f).coerceAtLeast(1f)
            val ringScale = (cb.width / miniCoverW).coerceIn(1f, 1.18f)
            vinylRingView.translationX = cb.centerX - vbW * 0.5f
            vinylRingView.translationY = cb.centerY - vbH * 0.5f
            vinylRingView.scaleX = ringScale
            vinylRingView.scaleY = ringScale
            vinylRingView.alpha = frame.vinylRingAlpha
        }

        // 7. 外框圆角裁切保持正置，仅内部 coverImage 旋转至真实静止角度。
        if (sharedCoverConfigured && cb != null && coverCard.visibility == View.VISIBLE) {
            coverCard.translationX = cb.left
            coverCard.translationY = cb.top
            coverCard.scaleX = frame.coverScale
            coverCard.scaleY = frame.coverScale
            coverImage.rotation = frame.coverRotationDeg
            currentCoverScale = frame.coverScale
            currentCoverCornerRadiusPx = frame.coverCornerRadiusPx
            coverCard.invalidateOutline()
        }

        // 8. 单一主歌名全程可见 + 亮度自适应高对比色彩 + GPU clipBounds 杜绝入侵播放按钮。
        if (sharedTitleConfigured && frame.hasSharedTitle && titleGroup.visibility == View.VISIBLE) {
            val baseColor = target?.backdropColor ?: PlayerTargetSnapshot.DEFAULT_BACKDROP_COLOR
            val blendedSurface = ColorUtils.blendARGB(baseColor, anchor.miniSurfaceColor, frame.surfaceBlend)
            val blendedLum = ColorUtils.calculateLuminance(blendedSurface).toFloat()
            val textDarkT = smoothStepRange(blendedLum, 0.30f, 0.48f)
            val titleColor = if (ColorUtils.calculateLuminance(anchor.titleTextColor) < 0.5) {
                ColorUtils.blendARGB(Color.WHITE, anchor.titleTextColor, textDarkT)
            } else {
                ColorUtils.blendARGB(Color.WHITE, anchor.titleTextColor, frame.surfaceBlend)
            }
            val suffixColor = if (ColorUtils.calculateLuminance(anchor.subtitleTextColor) < 0.5) {
                ColorUtils.blendARGB(0xB8FFFFFF.toInt(), anchor.subtitleTextColor, textDarkT)
            } else {
                ColorUtils.blendARGB(0xB8FFFFFF.toInt(), anchor.subtitleTextColor, frame.surfaceBlend)
            }

            titleView.setTextColor(titleColor)
            titleView.alpha = frame.fullTitleAlpha
            artistSuffixView.setTextColor(suffixColor)
            artistSuffixView.alpha = frame.artistSuffixAlpha
            artistView.setTextColor(suffixColor)
            artistView.alpha = frame.artistSubtitleAlpha

            val rowBaseline = inlineTitleRow.baseline.takeIf { it > 0 }
                ?: titleView.baseline.takeIf { it > 0 }
                ?: (-titleView.paint.ascent()).roundToInt()
            val scaledBaseline = rowBaseline * frame.titleScale
            titleGroup.translationX = frame.titleLeft
            titleGroup.translationY = frame.titleBaselineY - scaledBaseline
            titleGroup.scaleX = frame.titleScale
            titleGroup.scaleY = frame.titleScale

            if (frame.availableTitleWidthPx > 0f && frame.titleScale > 0.05f) {
                inlineTitleRow.setDynamicRightFade(
                    clipRightPx = frame.availableTitleWidthPx / frame.titleScale,
                    fadeWidthPx = (MiniPlayerFadingTitleView.DEFAULT_FADE_WIDTH_DP * density) / frame.titleScale,
                )
            } else {
                inlineTitleRow.clearDynamicRightFade()
            }
        }

        notifySystemBarsDark(p >= 0.5f)
    }

    private fun ensureContentViewIdentity() {
        contentView.scaleX = 1f
        contentView.scaleY = 1f
        contentView.translationX = 0f
        contentView.translationY = 0f
        contentView.alpha = 1f
    }

    private fun startChoreographer() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        springRunning = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopSpring() {
        springRunning = false
        activeSpringToken = -1L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun finishSpring(token: Long) {
        if (token != sessionToken) return
        stopSpring()
        val cb = onSettledCallback
        onSettledCallback = null
        if (springTarget >= 0.5f) {
            snapToExpanded()
            cb?.invoke()
        } else {
            snapToCollapsed()
            cb?.invoke()
        }
    }

    private fun resetMorphLayers() {
        backdropView.alpha = 0f
        backdropView.visibility = View.GONE

        morphGlassSurface.visibility = View.GONE
        morphGlassSurface.translationX = 0f
        morphGlassSurface.translationY = 0f
        morphGlassSurface.samplingVisualScale = 1f
        morphGlassSurface.bindBackdropSource(null, null)

        miniSurfaceView.alpha = 0f
        miniSurfaceView.visibility = View.GONE

        miniControlsView.setLayerType(View.LAYER_TYPE_NONE, null)
        miniControlsView.visibility = View.GONE
        miniControlsView.alpha = 1f
        miniControlsView.scaleX = 1f
        miniControlsView.scaleY = 1f
        miniControlsView.translationX = 0f
        miniControlsView.translationY = 0f
        miniControlsView.setImageDrawable(null)

        vinylRingView.setLayerType(View.LAYER_TYPE_NONE, null)
        vinylRingView.visibility = View.GONE
        vinylRingView.alpha = 0f
        vinylRingView.scaleX = 1f
        vinylRingView.scaleY = 1f
        vinylRingView.translationX = 0f
        vinylRingView.translationY = 0f

        coverCard.setLayerType(View.LAYER_TYPE_NONE, null)
        coverCard.visibility = View.GONE
        coverCard.scaleX = 1f
        coverCard.scaleY = 1f
        coverCard.translationX = 0f
        coverCard.translationY = 0f
        coverImage.rotation = 0f
        coverImage.setImageDrawable(null)

        inlineTitleRow.clearDynamicRightFade()
        titleGroup.setLayerType(View.LAYER_TYPE_NONE, null)
        titleGroup.visibility = View.GONE
        titleGroup.scaleX = 1f
        titleGroup.scaleY = 1f
        titleGroup.translationX = 0f
        titleGroup.translationY = 0f
        artistSuffixView.alpha = 0f

        sharedCoverConfigured = false
        sharedTitleConfigured = false
        miniControlsConfigured = false
        vinylRingConfigured = false
    }

    private fun clearSnapshots() {
        anchorSnapshot = null
        targetSnapshot = null
    }

    private fun recycleControlsBitmap() {
        val old = reusableControlsBitmap
        reusableControlsBitmap = null
        controlsCacheKey = null
        controlsWidthPx = 0
        controlsHeightPx = 0
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
    }

    private fun notifyMorphActive(active: Boolean) {
        if (morphActiveNotified == active) return
        morphActiveNotified = active
        onMorphActiveChanged(active)
    }

    private fun notifySystemBarsDark(darkIconsOff: Boolean) {
        if (lastDarkSystemBarsApplied == darkIconsOff) return
        lastDarkSystemBarsApplied = darkIconsOff
        onSystemBarsDarkChanged(darkIconsOff)
    }

    private fun restoreAnchorView() {
        val anchor = activeAnchorRef?.get() ?: return
        activeAnchorRef = null
        if (anchor is MiniPlayerCardView) {
            anchor.setMorphAnchorHidden(false)
            if (anchor.isShown) {
                anchor.findViewById<PmFeatheredGlassView>(R.id.miniPlayerGlassView)
                    ?.takeIf { it.visibility == View.VISIBLE }
                    ?.notifyBackdropChanged()
            }
        } else {
            anchor.alpha = 1f
            anchor.visibility = View.VISIBLE
        }
    }

    private fun hideTargetViews(target: PlayerTargetSnapshot?) {
        if (sharedCoverConfigured && target?.isGalleryCenterCover != true) {
            target?.coverView?.takeIf { it.visibility == View.VISIBLE }?.let { v ->
                hiddenTargetCoverRef = WeakReference(v)
                v.alpha = 0f
            }
        }
        if (sharedTitleConfigured) {
            target?.titleView?.takeIf { it.visibility == View.VISIBLE }?.let { v ->
                hiddenTargetTitleRef = WeakReference(v)
                v.alpha = 0f
            }
        }
    }

    private fun restoreTargetViews() {
        hiddenTargetCoverRef?.get()?.alpha = 1f
        hiddenTargetCoverRef = null
        hiddenTargetTitleRef?.get()?.alpha = 1f
        hiddenTargetTitleRef = null
    }

    private fun scheduleControlsPrewarm() {
        if (prewarmPosted || released) return
        prewarmPosted = true
        overlayRoot.post {
            prewarmPosted = false
            if (released || morphSessionActive || springRunning || interactiveDragging) return@post
            val card = anchorViewProvider() as? MiniPlayerCardView ?: return@post
            if (!card.isAttachedToWindow || card.visibility == View.GONE || card.width <= 0 || card.height <= 0) {
                return@post
            }
            val visibleW = card.visibleWidthPx().takeIf { it > 0 } ?: card.width
            if (visibleW <= card.height + (24f * density).roundToInt()) return@post
            getOrCaptureMiniControls(card)
        }
    }

    private fun captureAnchorSnapshot(
        allowPrepareControls: Boolean,
        isExpanding: Boolean,
    ): PlayerAnchorSnapshot {
        val song = currentSongProvider()
        val anchor = anchorViewProvider()?.takeIf {
            it.isAttachedToWindow && it.visibility != View.GONE && it.width > 0 && it.height > 0
        }
        if (anchor is MiniPlayerCardView) {
            return captureMiniPlayerSnapshot(anchor, song, allowPrepareControls, isExpanding)
        }
        if (anchor != null) {
            val navCover = findFloatingNavCoverView(anchor)
            val bounds = unscaledBoundsInRoot(anchor)
            val corner = (minOf(bounds.width, bounds.height) * 0.5f).coerceAtMost(28f * density)
            val coverBounds = navCover?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
                ?.let(::unscaledBoundsInRoot)
            return PlayerAnchorSnapshot(
                anchorView = anchor,
                containerBounds = bounds,
                cornerRadiusPx = corner,
                coverView = navCover,
                coverBounds = coverBounds,
                coverCornerRadiusPx = coverBounds?.let { minOf(it.width, it.height) * 0.5f } ?: corner,
                coverRotationDeg = navCover?.rotation ?: 0f,
                coverDrawable = navCover?.drawable,
                initialPressScale = if (isExpanding) anchor.scaleX.coerceIn(0.90f, 1f) else 1f,
                songTitle = song?.name.orEmpty(),
                artistName = song?.artist.orEmpty(),
                isFullMiniPlayer = false,
                miniSurfaceColor = resolveFallbackMiniSurfaceColor(),
                miniSurfaceAlphaFraction = 1f,
            )
        }
        val fallback = fallbackAnchorRect()
        return PlayerAnchorSnapshot(
            anchorView = null,
            containerBounds = fallback,
            cornerRadiusPx = fallback.height * 0.5f,
            songTitle = song?.name.orEmpty(),
            artistName = song?.artist.orEmpty(),
            isFullMiniPlayer = false,
            miniSurfaceColor = resolveFallbackMiniSurfaceColor(),
            miniSurfaceAlphaFraction = 1f,
        )
    }

    private fun captureMiniPlayerSnapshot(
        card: MiniPlayerCardView,
        song: SongInfo?,
        allowPrepareControls: Boolean,
        isExpanding: Boolean,
    ): PlayerAnchorSnapshot {
        val fullBounds = unscaledBoundsInRoot(card)
        val visibleW = card.visibleWidthPx().takeIf { it > 0 } ?: card.width
        val cardBounds = PlayerJellySpringMath.RectBounds(
            left = fullBounds.left,
            top = fullBounds.top,
            right = fullBounds.left + visibleW.toFloat(),
            bottom = fullBounds.bottom,
        )
        val cornerRadius = (minOf(cardBounds.width, cardBounds.height) * 0.5f).coerceAtLeast(16f * density)
        val isFullMini = visibleW > card.height + (24f * density).roundToInt()

        // 封面中心必须取自不旋转的唱盘宿主，避免旋转角度导致的 ~155px 坐标漂移。
        val miniCover = card.findViewById<ImageView>(R.id.miniPlayerCover)
        val vinylHost = card.findViewById<View>(R.id.miniPlayerVinylHost)
        val vinylDisc = card.findViewById<View>(R.id.miniPlayerVinylDisc)
        val unrotatedHost = vinylHost?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
            ?: vinylDisc?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
        val coverBounds = if (miniCover != null && miniCover.isAttachedToWindow &&
            miniCover.width > 0 && miniCover.height > 0
        ) {
            if (unrotatedHost != null) {
                val hb = unscaledBoundsInRoot(unrotatedHost)
                val rw = miniCover.width.toFloat()
                val rh = miniCover.height.toFloat()
                PlayerJellySpringMath.RectBounds(
                    left = hb.centerX - rw * 0.5f,
                    top = hb.centerY - rh * 0.5f,
                    right = hb.centerX + rw * 0.5f,
                    bottom = hb.centerY + rh * 0.5f,
                )
            } else {
                unscaledBoundsInRoot(miniCover)
            }
        } else {
            null
        }
        val coverRotationDeg = miniCover?.rotation ?: 0f
        val coverCorner = coverBounds?.let { minOf(it.width, it.height) * 0.5f } ?: 0f
        val vinylBounds = vinylDisc?.takeIf {
            it.isAttachedToWindow && it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
        }?.let(::unscaledBoundsInRoot)

        val miniTitle = if (isFullMini) card.findViewById<TextView>(R.id.miniPlayerSongTitle) else null
        val titleBounds = miniTitle?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
            ?.let(::unscaledBoundsInRoot)
        val titleBaselineY = if (miniTitle != null && titleBounds != null && miniTitle.baseline > 0) {
            titleBounds.top + miniTitle.baseline
        } else if (titleBounds != null) {
            titleBounds.bottom
        } else {
            0f
        }
        val titleTextColor = ContextCompat.getColor(overlayRoot.context, R.color.home_mini_player_title)
        val subtitleTextColor = ContextCompat.getColor(overlayRoot.context, R.color.home_mini_player_subtitle)
        val titleTextSizePx = miniTitle?.textSize ?: 0f
        val miniFormatted = miniTitle?.text
        val fallbackTitle = miniFormatted?.toString()?.substringBefore(" - ").orEmpty()
        val resolvedTitle = song?.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val resolvedArtist = song?.artist.orEmpty()

        val controlsCapture = if (isFullMini && allowPrepareControls) {
            getOrCaptureMiniControls(card)
        } else {
            null
        }
        val titleLeftLocalX = titleBounds?.let { it.left - cardBounds.left } ?: 0f
        val titleBaselineLocalY = if (titleBounds != null) titleBaselineY - cardBounds.top else 0f
        val controlsGapToTitlePx = if (controlsCapture != null && titleBounds != null) {
            val titleRightLocal = titleBounds.right - cardBounds.left
            (controlsCapture.minLeftLocalX - titleRightLocal).coerceAtLeast(0f)
        } else {
            4f * density
        }

        val miniGlass = card.findViewById<PmFeatheredGlassView>(R.id.miniPlayerGlassView)
            ?.takeIf { it.visibility == View.VISIBLE && it.frostedGlassEnabled }
        val useLiveGlass = miniGlass != null
        val (surfaceColor, surfaceAlphaFraction) = resolveMiniSurfaceColor(card)
        val isNight = (overlayRoot.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val strokeColor = if (isNight) 0x22FFFFFF else 0x14000000
        val initialPressScale = if (isExpanding) card.scaleX.coerceIn(0.90f, 1f) else 1f

        return PlayerAnchorSnapshot(
            anchorView = card,
            containerBounds = cardBounds,
            cornerRadiusPx = cornerRadius,
            coverView = miniCover,
            coverBounds = coverBounds,
            coverCornerRadiusPx = coverCorner,
            coverRotationDeg = coverRotationDeg,
            coverDrawable = miniCover?.drawable,
            initialPressScale = initialPressScale,
            titleView = miniTitle,
            titleBounds = titleBounds,
            titleBaselineY = titleBaselineY,
            titleTextSizePx = titleTextSizePx,
            titleTextColor = titleTextColor,
            subtitleTextColor = subtitleTextColor,
            titleLeftLocalX = titleLeftLocalX,
            titleBaselineLocalY = titleBaselineLocalY,
            titleWidthPx = titleBounds?.width ?: 0f,
            miniFormattedTitle = miniFormatted,
            songTitle = resolvedTitle,
            artistName = resolvedArtist,
            isFullMiniPlayer = isFullMini,
            miniSurfaceColor = surfaceColor,
            miniSurfaceAlphaFraction = surfaceAlphaFraction,
            miniSurfaceStrokeColor = strokeColor,
            miniCardElevationPx = card.cardElevation,
            vinylBounds = vinylBounds,
            controlsWidthPx = controlsCapture?.width ?: 0,
            controlsHeightPx = controlsCapture?.height ?: 0,
            controlsRightInsetPx = controlsCapture?.rightInsetPx ?: 0f,
            controlsTopLocalY = controlsCapture?.topLocalY ?: 0f,
            controlsGapToTitlePx = controlsGapToTitlePx,
            controlsBitmap = controlsCapture?.bitmap,
            glassSourceView = miniGlass,
            useLiveGlassBackdrop = useLiveGlass,
        )
    }

    private data class ControlsCapture(
        val bitmap: Bitmap,
        val width: Int,
        val height: Int,
        val minLeftLocalX: Float,
        val rightInsetPx: Float,
        val topLocalY: Float,
    )

    private fun getOrCaptureMiniControls(card: MiniPlayerCardView): ControlsCapture? {
        val hosts = listOf(
            card.findViewById<View>(R.id.miniPlayerPlayHost),
            card.findViewById<View>(R.id.miniPlayerQueueHost),
            card.findViewById<View>(R.id.miniPlayerCollapseHost),
        ).filterNotNull().filter { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
        if (hosts.isEmpty()) return null

        val cardBounds = unscaledBoundsInRoot(card)
        val visibleW = card.visibleWidthPx().takeIf { it > 0 } ?: card.width
        var minLeft = Float.MAX_VALUE
        var maxRight = 0f
        var minTop = Float.MAX_VALUE
        var maxBottom = 0f
        val hostRects = hosts.map { v ->
            val hb = unscaledBoundsInRoot(v)
            val l = hb.left - cardBounds.left
            val t = hb.top - cardBounds.top
            val r = hb.right - cardBounds.left
            val b = hb.bottom - cardBounds.top
            if (l < minLeft) minLeft = l
            if (r > maxRight) maxRight = r
            if (t < minTop) minTop = t
            if (b > maxBottom) maxBottom = b
            Triple(v, l, t)
        }
        val regionW = (maxRight - minLeft).roundToInt().coerceAtLeast(1)
        val regionH = (maxBottom - minTop).roundToInt().coerceAtLeast(1)
        val rightInsetPx = (visibleW - maxRight).coerceAtLeast(0f)
        val isNight = (overlayRoot.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val key = "${System.identityHashCode(card)}:${regionW}x$regionH:${playbackBadgeKeyProvider()}:$isNight:${hosts.size}"

        val existing = reusableControlsBitmap
        if (existing != null && !existing.isRecycled && controlsCacheKey == key &&
            existing.width == regionW && existing.height == regionH
        ) {
            return ControlsCapture(existing, regionW, regionH, minLeft, rightInsetPx, minTop)
        }

        val targetBitmap = if (existing != null && !existing.isRecycled &&
            existing.width == regionW && existing.height == regionH
        ) {
            existing.eraseColor(Color.TRANSPARENT)
            existing
        } else {
            recycleControlsBitmap()
            try {
                Bitmap.createBitmap(regionW, regionH, Bitmap.Config.ARGB_8888)
            } catch (_: Throwable) {
                return null
            }
        }

        return try {
            val canvas = Canvas(targetBitmap)
            for ((view, l, t) in hostRects) {
                canvas.save()
                canvas.translate(l - minLeft, t - minTop)
                view.draw(canvas)
                canvas.restore()
            }
            reusableControlsBitmap = targetBitmap
            controlsCacheKey = key
            controlsWidthPx = regionW
            controlsHeightPx = regionH
            ControlsCapture(targetBitmap, regionW, regionH, minLeft, rightInsetPx, minTop)
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveMiniSurfaceColor(card: MiniPlayerCardView): Pair<Int, Float> {
        val waterVisible = card.findViewById<View>(R.id.miniPlayerWaterView)?.visibility == View.VISIBLE
        val glassVisible = card.findViewById<View>(R.id.miniPlayerGlassView)?.visibility == View.VISIBLE
        val bgRes = when {
            waterVisible -> R.color.mini_player_water_glass_surface
            glassVisible -> R.color.mini_player_glass_surface
            else -> R.color.home_mini_player_bg
        }
        val rawColor = ContextCompat.getColor(overlayRoot.context, bgRes)
        val alphaFraction = (Color.alpha(rawColor) / 255f).coerceIn(0f, 1f)
        val solidBase = ContextCompat.getColor(overlayRoot.context, R.color.home_mini_player_bg)
        return ColorUtils.compositeColors(rawColor, solidBase) to alphaFraction
    }

    private fun resolveFallbackMiniSurfaceColor(): Int =
        (miniSurfaceView.background as? ColorDrawable)?.color
            ?: ContextCompat.getColor(overlayRoot.context, R.color.home_mini_player_bg)

    private fun findFloatingNavCoverView(anchor: View): ImageView? {
        var current: View? = anchor
        var depth = 0
        while (current != null && depth < 4) {
            if (current is PmFloatingBottomNavView) {
                return current.resolvePlayerCoverView()
            }
            current = current.parent as? View
            depth++
        }
        return anchor as? ImageView
    }

    /** 数学还原祖先缩放影响，确保在迷你条按压态下仍采得 1.0x 精确静止边界。 */
    private fun unscaledBoundsInRoot(view: View): PlayerJellySpringMath.RectBounds {
        val rootLoc = IntArray(2)
        val viewLoc = IntArray(2)
        overlayRoot.getLocationInWindow(rootLoc)
        view.getLocationInWindow(viewLoc)

        var totalScaleX = view.scaleX
        var totalScaleY = view.scaleY
        var p = view.parent
        while (p is View && p !== overlayRoot) {
            totalScaleX *= p.scaleX
            totalScaleY *= p.scaleY
            p = p.parent
        }
        val renderedW = view.width * totalScaleX
        val renderedH = view.height * totalScaleY
        val restW = view.width.toFloat()
        val restH = view.height.toFloat()
        val centerX = (viewLoc[0] - rootLoc[0]) + renderedW * 0.5f
        val centerY = (viewLoc[1] - rootLoc[1]) + renderedH * 0.5f
        return PlayerJellySpringMath.RectBounds(
            left = centerX - restW * 0.5f,
            top = centerY - restH * 0.5f,
            right = centerX + restW * 0.5f,
            bottom = centerY + restH * 0.5f,
        )
    }

    private fun resolveScreenCornerRadiusPx(): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radius = overlayRoot.rootWindowInsets
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
                ?.radius
                ?.toFloat()
            if (radius != null && radius > 0f) {
                return radius.coerceAtMost(48f * density)
            }
        }
        return 36f * density
    }

    private fun fullScreenRect(): PlayerJellySpringMath.RectBounds {
        val w = (overlayRoot.width.takeIf { it > 0 } ?: overlayRoot.resources.displayMetrics.widthPixels).toFloat()
        val h = (overlayRoot.height.takeIf { it > 0 } ?: overlayRoot.resources.displayMetrics.heightPixels).toFloat()
        return PlayerJellySpringMath.RectBounds(0f, 0f, w, h)
    }

    private fun fallbackAnchorRect(): PlayerJellySpringMath.RectBounds {
        val full = fullScreenRect()
        val maxW = overlayRoot.resources.getDimensionPixelSize(R.dimen.pm_bottom_chrome_max_width).toFloat()
        val cardW = (full.width - 32f * density).coerceAtMost(maxW).coerceAtLeast(120f * density)
        val cardH = 52f * density
        val left = (full.width - cardW) * 0.5f
        val bottom = full.height - 24f * density
        return PlayerJellySpringMath.RectBounds(left, bottom - cardH, left + cardW, bottom)
    }

    private fun smoothStepRange(value: Float, start: Float, end: Float): Float {
        val t = if (end <= start) {
            if (value >= end) 1f else 0f
        } else {
            ((value - start) / (end - start)).coerceIn(0f, 1f)
        }
        return t * t * (3f - 2f * t)
    }

    private companion object {
        const val MIN_VALID_TRAVEL_DP = 120f
        const val MAX_COLLAPSE_OVERSHOOT_DP = 14f
        const val TITLE_COLLISION_BUFFER_DP = 18f
        const val COVER_TITLE_GAP_DP = 10f
        const val CONTROLS_SLIDE_DISTANCE_DP = 14f
        const val MAX_SPRING_DURATION_SEC = 0.78f
        const val SETTLE_POSITION_EPS = 0.002f
        const val SETTLE_VELOCITY_EPS = 0.02f
    }
}
