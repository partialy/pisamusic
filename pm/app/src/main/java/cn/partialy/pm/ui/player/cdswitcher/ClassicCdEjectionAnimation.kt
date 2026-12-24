package cn.partialy.pm.ui.player.cdswitcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.updateLayoutParams

/** 旧唱片独立飞出与归位，封面吞入动画继续使用原有飞盘。 */
internal class ClassicCdEjectionAnimation(
    private val disc: ClassicCoverFlyingDiscView,
    private val root: View,
) {
    private val density = root.resources.displayMetrics.density
    private var animator: ValueAnimator? = null
    private var diameter = 0f

    fun eject(
        artwork: Pair<Bitmap?, Int>,
        cover: View,
        centerX: Float,
        centerY: Float,
        diameterPx: Int,
        onEnd: () -> Unit,
    ) {
        diameter = diameterPx.toFloat()
        val radius = diameter / 2f
        disc.updateLayoutParams {
            width = diameterPx
            height = diameterPx
        }
        disc.bindArtwork(artwork.first, artwork.second)
        disc.setOccluder(cover)
        disc.pivotX = radius
        disc.pivotY = radius
        disc.scaleX = 1f
        disc.scaleY = 1f
        disc.translationX = centerX - radius
        disc.translationY = centerY - radius
        disc.elevation = 0f
        disc.visibility = View.VISIBLE

        val endY = -radius - 32f * density
        animate(380L, PathInterpolator(0.42f, 0f, 0.65f, 1f), { progress ->
            disc.translationY = centerY + (endY - centerY) * progress - radius
            // 出封面之前由实际圆角遮罩裁切盘面，阴影也随露出进度渐显。
            disc.elevation = 14f * density * ((progress - 0.12f) / 0.28f).coerceIn(0f, 1f)
            disc.invalidate()
        }) {
            disc.visibility = View.INVISIBLE
            onEnd()
        }
    }

    fun returnToDeck(destination: ClassicCoverCdDeckView.FlightLaunchInfo, onEnd: () -> Unit) {
        val radius = diameter / 2f
        val targetScale = destination.visualDiameterPx / diameter
        val startY = root.height + radius + 32f * density
        disc.setOccluder(null)
        disc.translationX = destination.centerXInAncestor - radius
        disc.translationY = startY - radius
        disc.scaleX = 1f
        disc.scaleY = 1f
        disc.elevation = 26f * density
        disc.visibility = View.VISIBLE
        animate(620L, PathInterpolator(0.18f, 0.72f, 0.24f, 1f), { progress ->
            val scale = 1f + (targetScale - 1f) * progress
            disc.scaleX = scale
            disc.scaleY = scale
            disc.translationY = startY + (destination.centerYInAncestor - startY) * progress - radius
        }) {
            clear()
            onEnd()
        }
    }

    fun clear() {
        animator?.cancel()
        animator = null
        disc.visibility = View.GONE
        disc.clearArtwork()
    }

    private fun animate(
        durationMs: Long,
        interpolator: PathInterpolator,
        update: (Float) -> Unit,
        onEnd: () -> Unit,
    ) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            this.interpolator = interpolator
            addUpdateListener { update(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                    if (!cancelled) onEnd()
                }
            })
            start()
        }
    }
}
