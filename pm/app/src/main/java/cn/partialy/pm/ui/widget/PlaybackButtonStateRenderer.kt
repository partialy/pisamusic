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
    private var customPlayDrawable: android.graphics.drawable.Drawable? = null
    private var customPauseDrawable: android.graphics.drawable.Drawable? = null
    private var lastPlaybackState: Int = Player.STATE_IDLE
    private var lastIsPlaying: Boolean = false
    private var lastPlayWhenReady: Boolean = false

    fun render(
        playbackState: Int,
        isPlaying: Boolean,
        playWhenReady: Boolean = isPlaying,
        animateAllowed: Boolean = true,
    ) {
        lastPlaybackState = playbackState
        lastIsPlaying = isPlaying
        lastPlayWhenReady = playWhenReady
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

    /**
     * 供播放器主题引擎注入或清除自定义播放/暂停双态图标；
     * 传 null 恢复经典 500ms AVD 形变动画，非空时切换静态双态并附带轻盈按压弹性缩放。
     */
    fun setCustomIcons(
        playDrawable: android.graphics.drawable.Drawable?,
        pauseDrawable: android.graphics.drawable.Drawable?,
    ) {
        if (customPlayDrawable === playDrawable && customPauseDrawable === pauseDrawable) return
        customPlayDrawable = playDrawable
        customPauseDrawable = pauseDrawable
        val prevState = currentState
        currentState = null
        if (prevState != null) {
            render(
                playbackState = lastPlaybackState,
                isPlaying = lastIsPlaying,
                playWhenReady = lastPlayWhenReady,
                animateAllowed = false,
            )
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
        customPlayDrawable = null
        customPauseDrawable = null
    }

    private fun setPlayState(animate: Boolean) {
        stopLoading()
        val customPause = customPauseDrawable
        if (customPause != null) {
            stopPlayPauseAnimation()
            imageView.setImageDrawable(customPause)
            if (animate) playSpringPulse()
            return
        }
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
        val customPlay = customPlayDrawable
        if (customPlay != null) {
            stopPlayPauseAnimation()
            imageView.setImageDrawable(customPlay)
            if (animate) playSpringPulse()
            return
        }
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

    private fun playSpringPulse() {
        imageView.animate().cancel()
        imageView.scaleX = 0.88f
        imageView.scaleY = 0.88f
        imageView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .start()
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
