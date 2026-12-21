package cn.partialy.pm.ui.player.controller

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.databinding.BottomSheetPlaylistBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.player.queue.QueuePanelController
import cn.partialy.pm.utils.loveUtil.LoveManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keeps the original embedded sheet/side-sheet host & animation, delegates contents to the common panel. */
internal class PlayerQueueSheetController(
    private val activity: ComponentActivity,
    private val standardBottomSheet: FrameLayout,
    private val dimOverlay: View,
    private val playlistBottomSheet: BottomSheetPlaylistBinding,
    private val musicController: MusicController,
    private val loveManager: LoveManager,
    private val listenTogetherManager: ListenTogetherManager,
    private val onVisibilityChanged: (Boolean) -> Unit = {},
) {
    constructor(
        activity: ComponentActivity,
        binding: ActivityPlayerBinding,
        musicController: MusicController,
        loveManager: LoveManager,
        listenTogetherManager: ListenTogetherManager,
        onVisibilityChanged: (Boolean) -> Unit = {},
    ) : this(
        activity = activity,
        standardBottomSheet = binding.standardBottomSheet,
        dimOverlay = binding.dimOverlay,
        playlistBottomSheet = binding.playlistBottomSheet,
        musicController = musicController,
        loveManager = loveManager,
        listenTogetherManager = listenTogetherManager,
        onVisibilityChanged = onVisibilityChanged,
    )

    private val isLandscape = PmAdaptiveMetrics.isLandscape(activity)
    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private lateinit var behavior: BottomSheetBehavior<FrameLayout>
    private lateinit var panel: QueuePanelController

    private var sideSheetOpen = false
    private var sideSheetAnimating = false
    private var sideSheetWidthPx = 0

    val isOpen: Boolean
        get() = if (isLandscape) {
            sideSheetOpen || sideSheetAnimating || standardBottomSheet.isVisible
        } else {
            ::behavior.isInitialized && behavior.state != BottomSheetBehavior.STATE_HIDDEN
        }

    fun setup() {
        val sheet = standardBottomSheet
        val dm = activity.resources.displayMetrics
        if (isLandscape) {
            setupLandscapeSideSheet(sheet, dm.widthPixels, dm.density)
        } else {
            setupPortraitBottomSheet(sheet, dm.heightPixels, dm.widthPixels, dm.density)
        }
    }

    private fun setupPortraitBottomSheet(
        sheet: FrameLayout,
        heightPixels: Int,
        widthPixels: Int,
        density: Float,
    ) {
        val height = (heightPixels * 0.7f).toInt()
        val maxSheetWidth = PmAdaptiveMetrics.computeBottomSheetMaxWidthPx(widthPixels, heightPixels, density)
        (sheet.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            this.height = height
        }
        behavior = BottomSheetBehavior.from(sheet).apply {
            maxHeight = height
            if (maxSheetWidth > 0) {
                maxWidth = maxSheetWidth
            }
            isFitToContents = true
            isHideable = true
            state = BottomSheetBehavior.STATE_HIDDEN
            peekHeight = (heightPixels * .4f).toInt()
        }
        panel = QueuePanelController(
            activity = activity,
            binding = playlistBottomSheet,
            music = musicController,
            together = listenTogetherManager,
            loveManager = loveManager,
            close = { behavior.state = BottomSheetBehavior.STATE_HIDDEN },
            onDragging = { behavior.isDraggable = !it },
        )
        panel.setup()
        dimOverlay.setOnClickListener { behavior.state = BottomSheetBehavior.STATE_HIDDEN }
        playlistBottomSheet.root.setOnClickListener { }
        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                    panel.hidden()
                    onVisibilityChanged(false)
                    dimOverlay.animate().alpha(0f).setDuration(200)
                        .withEndAction { dimOverlay.visibility = View.GONE }
                } else {
                    onVisibilityChanged(true)
                    if (dimOverlay.visibility == View.GONE) {
                        dimOverlay.alpha = 0f
                        dimOverlay.visibility = View.VISIBLE
                        dimOverlay.animate().alpha(1f).setDuration(200)
                    }
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                if (slideOffset >= 0) {
                    dimOverlay.visibility = View.VISIBLE
                    dimOverlay.alpha = slideOffset
                } else dimOverlay.visibility = View.GONE
            }
        })
    }

    private fun setupLandscapeSideSheet(
        sheet: FrameLayout,
        widthPixels: Int,
        density: Float,
    ) {
        sideSheetWidthPx = PmAdaptiveMetrics.computeSideSheetWidthPx(widthPixels, density)
        sheet.updateLayoutParams {
            width = sideSheetWidthPx
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        sheet.findViewById<View>(R.id.pmSheetDragHandle)?.visibility = View.GONE
        sheet.translationX = sideSheetWidthPx.toFloat()
        sheet.visibility = View.GONE

        ViewCompat.setOnApplyWindowInsetsListener(sheet) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val topSafe = maxOf(bars.top, cutout.top) + (12f * density).roundToInt()
            val rightSafe = maxOf(bars.right, cutout.right)
            val bottomSafe = maxOf(bars.bottom, ime.bottom)
            if (view.paddingTop != topSafe || view.paddingRight != rightSafe || view.paddingBottom != bottomSafe) {
                view.updatePadding(left = 0, top = topSafe, right = rightSafe, bottom = bottomSafe)
            }
            insets
        }
        ViewCompat.requestApplyInsets(sheet)

        var panelDragging = false
        panel = QueuePanelController(
            activity = activity,
            binding = playlistBottomSheet,
            music = musicController,
            together = listenTogetherManager,
            loveManager = loveManager,
            close = { closeLandscapeSideSheet() },
            onDragging = { panelDragging = it },
        )
        panel.setup()
        attachLandscapeSwipeDismiss(sheet) { panelDragging }

        dimOverlay.setOnClickListener { closeLandscapeSideSheet() }
        playlistBottomSheet.root.setOnClickListener { }
    }

    private fun attachLandscapeSwipeDismiss(
        sheet: FrameLayout,
        isPanelDragging: () -> Boolean,
    ) {
        val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var dragging = false
        var velocityTracker: VelocityTracker? = null

        sheet.setOnTouchListener { v, event ->
            if (!sideSheetOpen || isPanelDragging()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && dx > touchSlop && dx > abs(dy) * 1.35f &&
                        !hasHorizontalScrollableUnder(v, event.rawX, event.rawY)
                    ) {
                        dragging = true
                        v.animate().cancel()
                    }
                    if (dragging) {
                        val tx = dx.coerceAtLeast(0f)
                        v.translationX = tx
                        val progress = (tx / v.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        dimOverlay.visibility = View.VISIBLE
                        dimOverlay.alpha = 1f - progress
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) {
                        velocityTracker?.recycle()
                        velocityTracker = null
                        return@setOnTouchListener false
                    }
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    dragging = false
                    val widthF = v.width.coerceAtLeast(1).toFloat()
                    val shouldClose = event.actionMasked == MotionEvent.ACTION_UP &&
                        (v.translationX > widthF * 0.28f || vx > 900f)
                    if (shouldClose) {
                        closeLandscapeSideSheet()
                    } else {
                        v.animate()
                            .translationX(0f)
                            .setDuration(200L)
                            .setInterpolator(interpolator)
                            .start()
                        dimOverlay.animate()
                            .alpha(1f)
                            .setDuration(180L)
                            .setInterpolator(interpolator)
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun hasHorizontalScrollableUnder(view: View, rawX: Float, rawY: Float): Boolean {
        if (view !== standardBottomSheet) {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            if (rawX < loc[0] || rawX > loc[0] + view.width || rawY < loc[1] || rawY > loc[1] + view.height) {
                return false
            }
            if (view is SeekBar || view is HorizontalScrollView || view.canScrollHorizontally(-1)) {
                return true
            }
        }
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility == View.VISIBLE && hasHorizontalScrollableUnder(child, rawX, rawY)) {
                    return true
                }
            }
        }
        return false
    }

    fun open() {
        if (!::panel.isInitialized) return
        if (isLandscape) {
            openLandscapeSideSheet()
        } else {
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            panel.open()
        }
    }

    private fun openLandscapeSideSheet() {
        val sheet = standardBottomSheet
        val widthPx = PmAdaptiveMetrics.computeSideSheetWidthPx(
            activity.resources.displayMetrics.widthPixels,
            activity.resources.displayMetrics.density,
        ).takeIf { it > 0 } ?: sideSheetWidthPx
        if (sheet.width != widthPx) {
            sheet.updateLayoutParams { width = widthPx }
        }
        sideSheetOpen = true
        sideSheetAnimating = true
        onVisibilityChanged(true)
        panel.open()

        sheet.animate().cancel()
        dimOverlay.animate().cancel()
        sheet.visibility = View.VISIBLE
        sheet.translationX = widthPx.toFloat()
        dimOverlay.visibility = View.VISIBLE
        dimOverlay.alpha = 0f

        val canAnimate = ValueAnimator.areAnimatorsEnabled()
        val duration = if (canAnimate) 300L else 0L
        dimOverlay.animate()
            .alpha(1f)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .start()
        sheet.animate()
            .translationX(0f)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction {
                sideSheetAnimating = false
            }
            .start()
    }

    private fun closeLandscapeSideSheet() {
        val sheet = standardBottomSheet
        if (!sideSheetOpen && !sheet.isVisible) return
        sideSheetOpen = false
        sideSheetAnimating = true
        panel.hidden()
        onVisibilityChanged(false)

        val exitX = (sheet.width.takeIf { it > 0 } ?: sideSheetWidthPx).toFloat()
        sheet.animate().cancel()
        dimOverlay.animate().cancel()

        val canAnimate = ValueAnimator.areAnimatorsEnabled()
        val duration = if (canAnimate) 220L else 0L
        dimOverlay.animate()
            .alpha(0f)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction {
                if (!sideSheetOpen) {
                    dimOverlay.visibility = View.GONE
                }
            }
            .start()
        sheet.animate()
            .translationX(exitX)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction {
                sideSheetAnimating = false
                if (!sideSheetOpen) {
                    sheet.visibility = View.GONE
                }
            }
            .start()
    }

    fun refreshQueue() { if (::panel.isInitialized) panel.refresh() }
    fun setCurrentPlayingSong(song: SongInfo?) { if (::panel.isInitialized) panel.setCurrent(song) }

    fun handleBackPressed(): Boolean {
        if (isLandscape) {
            if (!isOpen) return false
            closeLandscapeSideSheet()
            return true
        }
        if (!::behavior.isInitialized || behavior.state == BottomSheetBehavior.STATE_HIDDEN) return false
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
        return true
    }

    fun release() { if (::panel.isInitialized) panel.dispose() }
}
