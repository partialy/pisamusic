package cn.partialy.pm.ui.widget

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.drawable.AnimatedVectorDrawable
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import cn.partialy.pm.R

/** 统一渲染播放按钮：播放/暂停形变动画、缓冲旋转动画及其生命周期。 */
class PlaybackButtonStateRenderer(
    private val imageView: ImageView,
    private val animated: Boolean = true,
    private val bufferingStyle: BufferingStyle = BufferingStyle.ROTATING_ICON,
) {
    enum class BufferingStyle {
        ROTATING_ICON,
        EXTERNAL_RING,
    }

    private enum class State { PLAYING, PAUSED, BUFFERING }

    private var loadingAnimator: ObjectAnimator? = null
    private var currentState: State? = null

    fun render(
        playbackState: Int,
        isPlaying: Boolean,
        playWhenReady: Boolean = isPlaying,
        animateAllowed: Boolean = true,
    ) {
        val state = when {
            bufferingStyle == BufferingStyle.ROTATING_ICON && playbackState == Player.STATE_BUFFERING -> State.BUFFERING
            bufferingStyle == BufferingStyle.EXTERNAL_RING && playbackState == Player.STATE_BUFFERING ->
                if (playWhenReady) State.PLAYING else State.PAUSED
            isPlaying -> State.PLAYING
            else -> State.PAUSED
        }
        if (currentState == state) return
        val previous = currentState
        currentState = state
        val canAnimate = animated && animateAllowed && ValueAnimator.areAnimatorsEnabled()
        when (state) {
            State.BUFFERING -> showLoading()
            State.PLAYING -> setPlayState(animate = canAnimate && previous == State.PAUSED)
            State.PAUSED -> setPauseState(animate = canAnimate && previous == State.PLAYING)
        }
    }

    /** 仅停止运行中动画并清除状态缓存，便于宿主恢复可见时重新对齐最新状态。 */
    fun stopAnimationsAndResetCache() {
        stopLoading()
        stopPlayPauseAnimation()
        currentState = null
    }

    fun release() {
        stopAnimationsAndResetCache()
    }

    private fun setPlayState(animate: Boolean) {
        stopLoading()
        if (animated) {
            setPlayPauseDrawable(
                avdRes = R.drawable.avd_play_to_pause,
                staticRes = R.drawable.ic_play_pause_pause,
                animate = animate,
            )
        } else {
            setStaticIcon(R.drawable.ic_pause_anim_24)
        }
    }

    private fun setPauseState(animate: Boolean) {
        stopLoading()
        if (animated) {
            setPlayPauseDrawable(
                avdRes = R.drawable.avd_pause_to_play,
                staticRes = R.drawable.ic_play_pause_play,
                animate = animate,
            )
        } else {
            setStaticIcon(R.drawable.ic_play_anim_24)
        }
    }

    private fun setStaticIcon(iconRes: Int) {
        stopPlayPauseAnimation()
        imageView.setImageResource(iconRes)
    }

    private fun setPlayPauseDrawable(avdRes: Int, staticRes: Int, animate: Boolean) {
        stopPlayPauseAnimation()
        if (!animate) {
            // 未启动的形变动画显示的是切换前的图标。
            imageView.setImageResource(staticRes)
            return
        }
        val avd = ContextCompat.getDrawable(imageView.context, avdRes) as? AnimatedVectorDrawable
        if (avd == null) {
            imageView.setImageResource(staticRes)
            return
        }
        imageView.setImageDrawable(avd)
        avd.start()
    }

    private fun showLoading() {
        stopPlayPauseAnimation()
        imageView.setImageResource(R.drawable.ic_loading_loop_24)
        val animator = loadingAnimator ?: ObjectAnimator.ofFloat(
            imageView,
            View.ROTATION,
            0f,
            360f,
        ).apply {
            duration = 1_500L
            repeatCount = ObjectAnimator.INFINITE
            interpolator = LinearInterpolator()
        }.also { loadingAnimator = it }

        if (!animator.isStarted) animator.start()
    }

    private fun stopLoading() {
        loadingAnimator?.cancel()
        loadingAnimator = null
        imageView.rotation = 0f
    }

    private fun stopPlayPauseAnimation() {
        (imageView.drawable as? AnimatedVectorDrawable)?.stop()
    }
}
