package cn.partialy.pm.ui.local

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.util.Log
import android.view.ViewTreeObserver
import android.widget.ImageView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import com.airbnb.lottie.LottieAnimationView

/**
 * 扫描歌曲专用 Lottie 动效容器（自动加载 res/raw 与 res/raw-night 透明双模 pm_scan_music.json）。
 *
 * - 初始引导态：以轻缓速率律动（0.35x），保持页面呼吸感。
 * - 扫描进行态：以标准全速循环（1.0x），与实时扫描遥测联动。
 * - 离屏、不可见或系统关闭动画时自动暂停，避免无效渲染开销。
 */
class LocalMusicScanAnimationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LottieAnimationView(context, attrs) {

    private var scanning = false
    private var loaded = false
    private var aggregatedVisible = false
    private var staticFrameShown = false
    private val visibleArea = Rect()
    private val checkViewport = ViewTreeObserver.OnPreDrawListener {
        updatePlayback()
        true
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
        repeatCount = ValueAnimator.INFINITE
        setFailureListener {
            Log.w("LocalMusicScanAnim", "扫描动效资源加载失败", it)
            val fallback = ContextCompat.getDrawable(context, R.drawable.ic_music_note_24)?.mutate()
            fallback?.setTint(ContextCompat.getColor(context, R.color.local_scan_fallback_icon))
            if (fallback != null) setImageDrawable(fallback)
        }
        addLottieOnCompositionLoadedListener { updatePlayback() }
    }

    fun setScanning(value: Boolean) {
        if (scanning == value && loaded) {
            updatePlayback()
            return
        }
        scanning = value
        speed = if (scanning) SCANNING_SPEED else IDLE_SPEED
        updatePlayback()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (aggregatedVisible != isVisible) {
            if (isVisible) viewTreeObserver.addOnPreDrawListener(checkViewport)
            else viewTreeObserver.removeOnPreDrawListener(checkViewport)
        }
        aggregatedVisible = isVisible
        updatePlayback()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(checkViewport)
        aggregatedVisible = false
        pauseAnimation()
        super.onDetachedFromWindow()
    }

    private fun updatePlayback() {
        if (!aggregatedVisible || !getGlobalVisibleRect(visibleArea)) {
            if (isAnimating) pauseAnimation()
            return
        }
        if (!loaded) {
            loaded = true
            staticFrameShown = false
            speed = if (scanning) SCANNING_SPEED else IDLE_SPEED
            setAnimation(R.raw.pm_scan_music)
            return
        }
        if (composition == null) return
        speed = if (scanning) SCANNING_SPEED else IDLE_SPEED
        if (ValueAnimator.areAnimatorsEnabled()) {
            staticFrameShown = false
            if (!isAnimating) resumeAnimation()
        } else if (!staticFrameShown) {
            staticFrameShown = true
            pauseAnimation()
            progress = 0.25f
        }
    }

    private companion object {
        const val IDLE_SPEED = 0.35f
        const val SCANNING_SPEED = 1.0f
    }
}
