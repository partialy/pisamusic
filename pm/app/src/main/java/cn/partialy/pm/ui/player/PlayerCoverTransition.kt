package cn.partialy.pm.ui.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.core.view.doOnPreDraw
import cn.partialy.pm.databinding.ActivityPlayerBinding
import java.lang.ref.WeakReference
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 迷你播放器封面到播放页封面的屏幕坐标与状态快照，同时协调迷你播放器启动微动与收起单封面透明接棒。
 */
internal data class PlayerCoverTransitionSpec(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val rotation: Float,
) {
    fun writeToIntent(intent: Intent) {
        intent.putExtra(EXTRA_HAS_SPEC, true)
        intent.putExtra(EXTRA_LEFT, left)
        intent.putExtra(EXTRA_TOP, top)
        intent.putExtra(EXTRA_WIDTH, width)
        intent.putExtra(EXTRA_HEIGHT, height)
        intent.putExtra(EXTRA_ROTATION, rotation)
    }

    companion object {
        private const val EXTRA_HAS_SPEC = "cn.partialy.pm.extra.COVER_TRANSITION_HAS"
        private const val EXTRA_LEFT = "cn.partialy.pm.extra.COVER_TRANSITION_LEFT"
        private const val EXTRA_TOP = "cn.partialy.pm.extra.COVER_TRANSITION_TOP"
        private const val EXTRA_WIDTH = "cn.partialy.pm.extra.COVER_TRANSITION_WIDTH"
        private const val EXTRA_HEIGHT = "cn.partialy.pm.extra.COVER_TRANSITION_HEIGHT"
        private const val EXTRA_ROTATION = "cn.partialy.pm.extra.COVER_TRANSITION_ROTATION"
        private const val ARTWORK_TTL_MS = 2_000L

        private var pendingArtwork: Drawable? = null
        private var pendingArtworkAtMs: Long = 0L

        private var hostCoverRef: WeakReference<View>? = null
        private var hostCardRef: WeakReference<View>? = null
        private var hostDecorRefs: List<WeakReference<View>> = emptyList()
        private var hostCardBaseTranslationY: Float = 0f

        fun captureFrom(
            coverView: ImageView,
            miniCardView: View? = null,
            decorViews: List<View> = emptyList(),
        ): PlayerCoverTransitionSpec? {
            if (!coverView.isAttachedToWindow || coverView.width <= 0 || coverView.height <= 0) {
                return null
            }
            val (left, top) = (coverView.parent as? View)?.let { parent ->
                val parentLoc = IntArray(2)
                parent.getLocationOnScreen(parentLoc)
                (parentLoc[0] + coverView.left + coverView.translationX).roundToInt() to
                    (parentLoc[1] + coverView.top + coverView.translationY).roundToInt()
            } ?: IntArray(2).also { coverView.getLocationOnScreen(it) }.let { it[0] to it[1] }

            val drawable = coverView.drawable
            pendingArtwork = drawable?.constantState?.newDrawable(coverView.resources)?.mutate() ?: drawable
            pendingArtworkAtMs = SystemClock.uptimeMillis()

            hostCoverRef = WeakReference(coverView)
            hostCardRef = miniCardView?.let { WeakReference(it) }
            hostDecorRefs = decorViews.map { WeakReference(it) }
            hostCardBaseTranslationY = miniCardView?.translationY ?: 0f

            return PlayerCoverTransitionSpec(
                left = left,
                top = top,
                width = coverView.width,
                height = coverView.height,
                rotation = coverView.rotation,
            )
        }

        fun onMiniHostLiftOff(
            coverView: View,
            miniCardView: View?,
            decorViews: List<View> = emptyList(),
        ) {
            val density = coverView.resources.displayMetrics.density
            coverView.animate().cancel()
            coverView.scaleX = 1f
            coverView.scaleY = 1f
            coverView.alpha = 0f

            decorViews.forEach { decor ->
                decor.animate().cancel()
                decor.animate()
                    .alpha(0f)
                    .setDuration(80L)
                    .start()
            }

            if (miniCardView != null) {
                miniCardView.animate().cancel()
                miniCardView.animate()
                    .translationY(hostCardBaseTranslationY + 8f * density)
                    .alpha(0.35f)
                    .setDuration(260L)
                    .start()
            }
        }

        fun onMiniHostResetCardQuietly() {
            hostCardRef?.get()?.let { card ->
                card.animate().cancel()
                card.translationY = hostCardBaseTranslationY
                card.alpha = 1f
            }
        }

        fun onMiniHostFadeInCover() {
            val cover = hostCoverRef?.get() ?: return
            cover.animate().cancel()
            cover.scaleX = 1f
            cover.scaleY = 1f
            cover.animate()
                .alpha(1f)
                .setDuration(130L)
                .start()
            hostDecorRefs.forEach { ref ->
                ref.get()?.let { decor ->
                    decor.animate().cancel()
                    decor.animate()
                        .alpha(1f)
                        .setDuration(130L)
                        .start()
                }
            }
        }

        fun onMiniHostLanded() {
            hostCardRef?.get()?.let { card ->
                card.animate().cancel()
                card.translationY = hostCardBaseTranslationY
                card.alpha = 1f
            }
            hostCoverRef?.get()?.let { cover ->
                cover.animate().cancel()
                cover.scaleX = 1f
                cover.scaleY = 1f
                cover.alpha = 1f
            }
            hostDecorRefs.forEach { ref ->
                ref.get()?.let { decor ->
                    decor.animate().cancel()
                    decor.alpha = 1f
                }
            }
            hostCoverRef = null
            hostCardRef = null
            hostDecorRefs = emptyList()
        }

        fun restoreMiniHostIfIdle(
            coverView: View,
            miniCardView: View?,
            defaultOverlapPx: Float,
            decorViews: List<View> = emptyList(),
        ) {
            coverView.animate().cancel()
            coverView.alpha = 1f
            coverView.scaleX = 1f
            coverView.scaleY = 1f
            decorViews.forEach { decor ->
                decor.animate().cancel()
                decor.alpha = 1f
            }
            if (miniCardView != null) {
                miniCardView.animate().cancel()
                miniCardView.alpha = 1f
                miniCardView.translationY = defaultOverlapPx
            }
        }

        fun fromIntent(intent: Intent?): PlayerCoverTransitionSpec? {
            if (intent == null || !intent.getBooleanExtra(EXTRA_HAS_SPEC, false)) return null
            val width = intent.getIntExtra(EXTRA_WIDTH, 0)
            val height = intent.getIntExtra(EXTRA_HEIGHT, 0)
            if (width <= 0 || height <= 0) return null
            return PlayerCoverTransitionSpec(
                left = intent.getIntExtra(EXTRA_LEFT, 0),
                top = intent.getIntExtra(EXTRA_TOP, 0),
                width = width,
                height = height,
                rotation = intent.getFloatExtra(EXTRA_ROTATION, 0f),
            )
        }

        fun consumePendingArtwork(): Drawable? {
            val art = pendingArtwork
            val fresh = art != null && (SystemClock.uptimeMillis() - pendingArtworkAtMs) <= ARTWORK_TTL_MS
            pendingArtwork = null
            pendingArtworkAtMs = 0L
            return if (fresh) art else null
        }
    }
}

/**
 * 负责播放页从迷你播放器封面放大归位进场与反向缩回退场的纯视觉转场控制器。
 */
internal class PlayerCoverTransitionController(
    private val binding: ActivityPlayerBinding,
    private val pages: PlayerPagesController,
    private val spec: PlayerCoverTransitionSpec?,
) {
    var isEnterAnimating: Boolean = false
        private set
    var isExitAnimating: Boolean = false
        private set

    private var exitCompleted: Boolean = false
    private var activeAnimator: ValueAnimator? = null
    private var ghostCover: ImageView? = null
    private var cachedInitialArtwork: Drawable? = PlayerCoverTransitionSpec.consumePendingArtwork()

    private val density = binding.root.resources.displayMetrics.density
    private val endCornerPx = 12f * density
    private val enterInterpolator = PathInterpolator(0.33f, 0.05f, 0.35f, 1f)
    private val exitInterpolator = PathInterpolator(0.33f, 0.05f, 0.35f, 1f)

    fun playEnterIfEligible(savedInstanceState: Bundle?): Boolean {
        val currentSpec = spec
        if (savedInstanceState != null || currentSpec == null || !ValueAnimator.areAnimatorsEnabled()) {
            cachedInitialArtwork = null
            return false
        }

        isEnterAnimating = true
        setBackgroundAlpha(0f)
        setChromeAlphaAndShift(alpha = 0f, translationYPx = 24f * density)
        pages.cover.compactDisc.alpha = 0f
        pages.cover.coverImage.visibility = View.INVISIBLE

        binding.playerRoot.doOnPreDraw {
            if (!isEnterAnimating || isExitAnimating) return@doOnPreDraw
            startEnterAnimator(currentSpec)
        }
        return true
    }

    fun playExitIfEligible(
        onBeforeStart: () -> Unit,
        onComplete: () -> Unit,
    ): Boolean {
        if (exitCompleted) return false
        if (isExitAnimating) return true

        val currentSpec = spec
        val targetCover = pages.cover.coverImage
        if (currentSpec == null ||
            pages.currentPage != 0 ||
            !ValueAnimator.areAnimatorsEnabled() ||
            targetCover.width <= 0 ||
            targetCover.height <= 0 ||
            !targetCover.isShown
        ) {
            return false
        }

        activeAnimator?.cancel()
        activeAnimator = null
        removeGhostCover()
        isEnterAnimating = false
        isExitAnimating = true

        onBeforeStart()
        PlayerCoverTransitionSpec.onMiniHostResetCardQuietly()

        val rootLoc = IntArray(2).also { binding.playerRoot.getLocationOnScreen(it) }
        val targetLoc = IntArray(2).also { targetCover.getLocationOnScreen(it) }
        val startW = targetCover.width.toFloat()
        val startH = targetCover.height.toFloat()
        val startCenterX = (targetLoc[0] - rootLoc[0]) + startW / 2f
        val startCenterY = (targetLoc[1] - rootLoc[1]) + startH / 2f

        val endW = currentSpec.width.toFloat()
        val endH = currentSpec.height.toFloat()
        val endCenterX = (currentSpec.left - rootLoc[0]) + endW / 2f
        val endCenterY = (currentSpec.top - rootLoc[1]) + endH / 2f

        val minStartDim = min(startW, startH)
        val startCornerRatio = (endCornerPx / minStartDim).coerceIn(0f, 0.5f)
        var cornerPx = minStartDim * startCornerRatio

        val ghost = createGhostCover(
            width = targetCover.width,
            height = targetCover.height,
            drawable = targetCover.drawable,
            cornerRadiusProvider = { cornerPx },
        )
        ghostCover = ghost
        binding.playerRoot.addView(ghost)
        targetCover.visibility = View.INVISIBLE

        val disc = pages.cover.compactDisc
        val discHiddenOffsetX = (targetCover.left + targetCover.width / 2f) - (disc.left + disc.width / 2f)
        val uiShiftMax = 18f * density
        var coverFadeStarted = false

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = exitInterpolator
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val sx = lerp(1f, endW / startW, t)
                val sy = lerp(1f, endH / startH, t)
                val cx = lerp(startCenterX, endCenterX, t)
                val cy = lerp(startCenterY, endCenterY, t)

                ghost.translationX = cx - startW / 2f
                ghost.translationY = cy - startH / 2f
                ghost.scaleX = sx
                ghost.scaleY = sy

                cornerPx = minStartDim * lerp(startCornerRatio, 0.5f, t)
                ghost.invalidateOutline()

                if (!coverFadeStarted && t >= 0.72f) {
                    coverFadeStarted = true
                    PlayerCoverTransitionSpec.onMiniHostFadeInCover()
                }
                ghost.alpha = if (t <= 0.84f) 1f else (1f - (t - 0.84f) / 0.16f).coerceIn(0f, 1f)

                setBackgroundAlpha((1f - t).coerceIn(0f, 1f))
                val uiOut = (1f - t / 0.55f).coerceIn(0f, 1f)
                setChromeAlphaAndShift(alpha = uiOut, translationYPx = (1f - uiOut) * uiShiftMax)

                val discOut = (1f - t / 0.50f).coerceIn(0f, 1f)
                disc.alpha = discOut
                disc.translationX = discHiddenOffsetX * (1f - discOut)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimator === animation) activeAnimator = null
                    if (!cancelled) {
                        PlayerCoverTransitionSpec.onMiniHostLanded()
                    }
                    removeGhostCover()
                    isExitAnimating = false
                    if (!cancelled) {
                        exitCompleted = true
                        onComplete()
                    }
                }
            })
        }
        activeAnimator = animator
        animator.start()
        return true
    }

    fun cancel() {
        activeAnimator?.cancel()
        activeAnimator = null
        removeGhostCover()
        cachedInitialArtwork = null
        isEnterAnimating = false
        isExitAnimating = false
        restoreEndState()
    }

    private fun startEnterAnimator(currentSpec: PlayerCoverTransitionSpec) {
        val targetCover = pages.cover.coverImage
        if (targetCover.width <= 0 || targetCover.height <= 0) {
            cachedInitialArtwork = null
            isEnterAnimating = false
            restoreEndState()
            return
        }

        val rootLoc = IntArray(2).also { binding.playerRoot.getLocationOnScreen(it) }
        val targetLoc = IntArray(2).also { targetCover.getLocationOnScreen(it) }
        val endW = targetCover.width.toFloat()
        val endH = targetCover.height.toFloat()
        val endCenterX = (targetLoc[0] - rootLoc[0]) + endW / 2f
        val endCenterY = (targetLoc[1] - rootLoc[1]) + endH / 2f

        val startW = currentSpec.width.toFloat()
        val startH = currentSpec.height.toFloat()
        val startCenterX = (currentSpec.left - rootLoc[0]) + startW / 2f
        val startCenterY = (currentSpec.top - rootLoc[1]) + startH / 2f

        var startRot = currentSpec.rotation % 360f
        if (startRot > 180f) startRot -= 360f
        if (startRot < -180f) startRot += 360f

        val minEndDim = min(endW, endH)
        val targetCornerRatio = (endCornerPx / minEndDim).coerceIn(0f, 0.5f)
        var cornerPx = minEndDim * 0.5f
        val artwork = cachedInitialArtwork ?: targetCover.drawable
        cachedInitialArtwork = null

        val ghost = createGhostCover(
            width = targetCover.width,
            height = targetCover.height,
            drawable = artwork,
            cornerRadiusProvider = { cornerPx },
        )
        ghost.translationX = startCenterX - endW / 2f
        ghost.translationY = startCenterY - endH / 2f
        ghost.scaleX = startW / endW
        ghost.scaleY = startH / endH
        ghost.rotation = startRot
        ghost.invalidateOutline()

        ghostCover = ghost
        binding.playerRoot.addView(ghost)

        val disc = pages.cover.compactDisc
        val discHiddenOffsetX = (targetCover.left + targetCover.width / 2f) - (disc.left + disc.width / 2f)
        disc.translationX = discHiddenOffsetX

        val uiShiftMax = 24f * density

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = enterInterpolator
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val sx = lerp(startW / endW, 1f, t)
                val sy = lerp(startH / endH, 1f, t)
                val cx = lerp(startCenterX, endCenterX, t)
                val cy = lerp(startCenterY, endCenterY, t)

                ghost.translationX = cx - endW / 2f
                ghost.translationY = cy - endH / 2f
                ghost.scaleX = sx
                ghost.scaleY = sy
                ghost.rotation = startRot * (1f - t)

                cornerPx = minEndDim * lerp(0.5f, targetCornerRatio, t)
                ghost.invalidateOutline()

                setBackgroundAlpha((t / 0.80f).coerceIn(0f, 1f))
                val uiT = ((t - 0.15f) / 0.85f).coerceIn(0f, 1f)
                setChromeAlphaAndShift(alpha = uiT, translationYPx = (1f - uiT) * uiShiftMax)

                val discT = ((t - 0.38f) / 0.62f).coerceIn(0f, 1f)
                disc.alpha = discT
                disc.translationX = discHiddenOffsetX * (1f - discT)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimator === animation) activeAnimator = null
                    PlayerCoverTransitionSpec.onMiniHostResetCardQuietly()
                    removeGhostCover()
                    restoreEndState()
                    isEnterAnimating = false
                }
            })
        }
        activeAnimator = animator
        animator.start()
    }

    private fun createGhostCover(
        width: Int,
        height: Int,
        drawable: Drawable?,
        cornerRadiusProvider: () -> Float,
    ): ImageView {
        return ImageView(binding.playerRoot.context).apply {
            layoutParams = ViewGroup.LayoutParams(width, height)
            scaleType = ImageView.ScaleType.CENTER_CROP
            elevation = 16f * density
            setImageDrawable(drawable)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusProvider())
                }
            }
            clipToOutline = true
        }
    }

    private fun removeGhostCover() {
        ghostCover?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        }
        ghostCover = null
    }

    private fun setBackgroundAlpha(alpha: Float) {
        binding.flowingCoverBackgroundView.alpha = alpha
        binding.blurredBgImageView.alpha = alpha
        binding.themeBackgroundView.alpha = alpha
        binding.themeEffectView.alpha = alpha
        binding.themeForegroundEffectView.alpha = alpha
        binding.bgScrim.alpha = alpha
    }

    private fun setChromeAlphaAndShift(alpha: Float, translationYPx: Float) {
        for (i in 0 until binding.contentLayout.childCount) {
            val child = binding.contentLayout.getChildAt(i)
            if (child === binding.lyricsContainer) continue
            child.alpha = alpha
            child.translationY = translationYPx
        }
        pages.cover.coverSongInfo.alpha = alpha
        pages.cover.coverSongInfo.translationY = translationYPx
        pages.cover.compactLyrics.alpha = alpha
        pages.cover.compactLyrics.translationY = translationYPx
        binding.listenTogetherChip.alpha = alpha
        binding.listenTogetherChip.translationY = translationYPx
    }

    private fun restoreEndState() {
        pages.cover.coverImage.visibility = View.VISIBLE
        pages.cover.compactDisc.alpha = 1f
        pages.cover.compactDisc.translationX = 0f
        setBackgroundAlpha(1f)
        setChromeAlphaAndShift(alpha = 1f, translationYPx = 0f)
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}
