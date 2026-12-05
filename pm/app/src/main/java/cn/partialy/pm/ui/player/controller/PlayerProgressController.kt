package cn.partialy.pm.ui.player.controller

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.player.PlaybackClockSnapshot
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToLong

/** 主播放器进度。显示位置读取共享时钟，手势预览留在控件内。 */
internal class PlayerProgressController(
    private val binding: ActivityPlayerBinding,
    private val clock: StateFlow<PlaybackClockSnapshot>,
    private val requestSeek: (Long) -> Unit,
) {
    private class Drag(val mediaGeneration: Long, val durationMs: Long) {
        var cancelled = false

        fun matches(snapshot: PlaybackClockSnapshot): Boolean =
            !cancelled && mediaGeneration == snapshot.mediaGeneration && durationMs == snapshot.durationMs
    }

    private val progressBar = binding.progressBar
    private val choreographer = Choreographer.getInstance()
    private var active = false
    private var frameScheduled = false
    private var drag: Drag? = null
    private var currentSecond = -1L
    private var durationSecond = -1L
    private val frameCallback = Choreographer.FrameCallback {
        frameScheduled = false
        if (progressBar.windowVisibility == View.VISIBLE && progressBar.isShown) render()
    }

    fun setup() {
        // 仍交给原生 SeekBar 处理触摸与无障碍操作，只记录系统中断手势。
        progressBar.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) drag?.cancelled = true
            false
        }
        progressBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || !active || !seekBar.isEnabled) return
                val snapshot = clock.value
                val currentDrag = drag
                if (!canSeek(snapshot) || currentDrag?.matches(snapshot) == false) {
                    render()
                    return
                }
                val target = seekPosition(progress, seekBar.max, snapshot.durationMs)
                if (currentDrag != null) {
                    renderCurrentTime(target)
                } else {
                    // 键盘和 TalkBack 不会触发触摸追踪回调。
                    requestSeek(target)
                    render()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                val snapshot = clock.value
                drag = Drag(snapshot.mediaGeneration, snapshot.durationMs)
                cancelFrame()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val snapshot = clock.value
                val shouldSeek = active && drag?.matches(snapshot) == true &&
                    canSeek(snapshot) && seekBar.max == seekBarMax(snapshot.durationMs)
                drag = null
                if (shouldSeek) requestSeek(seekPosition(seekBar.progress, seekBar.max, snapshot.durationMs))
                render()
            }
        })
    }

    fun setActive(active: Boolean) {
        this.active = active
        if (active) {
            render()
        } else {
            cancelFrame()
            drag?.cancelled = true
        }
    }

    fun render() {
        if (!active) return
        val snapshot = clock.value
        val seekable = canSeek(snapshot)
        if (progressBar.isEnabled != seekable) progressBar.isEnabled = seekable
        val totalSecond = snapshot.durationMs / 1000L
        if (totalSecond != durationSecond) {
            durationSecond = totalSecond
            binding.totalTimeTextView.text = formatPlayerTime(snapshot.durationMs)
        }
        if (seekable && drag?.matches(snapshot) == true) return

        val nowMs = SystemClock.elapsedRealtime()
        val positionMs = snapshot.positionAt(nowMs)
        val max = seekBarMax(snapshot.durationMs)
        if (progressBar.max != max) progressBar.max = max
        val progress = when {
            snapshot.durationMs == 0L -> 0
            snapshot.durationMs == max.toLong() -> positionMs.toInt()
            else -> (positionMs.toDouble() / snapshot.durationMs * max).roundToLong().toInt()
        }
        if (progressBar.progress != progress) progressBar.progress = progress
        renderCurrentTime(positionMs)

        if (snapshot.durationMs > 0L && snapshot.isAdvancingAt(nowMs) &&
            ValueAnimator.areAnimatorsEnabled() && progressBar.windowVisibility == View.VISIBLE &&
            progressBar.isShown && !frameScheduled
        ) {
            frameScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    fun release() {
        setActive(false)
        drag = null
        progressBar.setOnSeekBarChangeListener(null)
        progressBar.setOnTouchListener(null)
    }

    private fun renderCurrentTime(positionMs: Long) {
        val second = positionMs / 1000L
        if (second == currentSecond) return
        currentSecond = second
        binding.currentTimeTextView.text = formatPlayerTime(positionMs)
    }

    private fun cancelFrame() {
        if (!frameScheduled) return
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled = false
    }

    private fun canSeek(snapshot: PlaybackClockSnapshot): Boolean =
        snapshot.isSeekable && snapshot.durationMs > 0L

    private fun seekBarMax(durationMs: Long): Int =
        durationMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

    private fun seekPosition(progress: Int, max: Int, durationMs: Long): Long =
        if (durationMs == max.toLong()) progress.toLong() else
            (progress.toDouble() / max * durationMs).roundToLong()
}
