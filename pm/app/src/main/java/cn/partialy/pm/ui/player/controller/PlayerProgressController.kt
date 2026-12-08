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

/**
 * 进度条只读视觉状态快照，供主题渲染引擎与悬浮拖动气泡消费（严禁由此反向提交 Seek）。
 */
internal data class ProgressVisualState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val progressFraction: Float = 0f,
    val isSeekable: Boolean = false,
    val isPlaying: Boolean = false,
    val isScrubbing: Boolean = false,
    val scrubPositionMs: Long = 0L,
    val scrubFraction: Float = 0f,
)

/**
 * 拖动交互只读回调（仅通知视觉状态变化，实际 Seek 仍由本类唯一提交）。
 */
internal interface ProgressVisualObserver {
    fun onProgressVisualState(state: ProgressVisualState) {}
    fun onScrubStarted(fraction: Float, positionMs: Long) {}
    fun onScrubMoved(fraction: Float, positionMs: Long) {}
    fun onScrubEnded(fraction: Float, positionMs: Long) {}
    fun onScrubCancelled() {}
}

/** 主播放器进度。显示位置读取共享时钟，手势预览留在控件内。 */
internal class PlayerProgressController(
    private val binding: ActivityPlayerBinding,
    private val clock: StateFlow<PlaybackClockSnapshot>,
    private val requestSeek: (Long) -> Unit,
) {
    private class Drag(val mediaGeneration: Long, val durationMs: Long) {
        var cancelled = false
        var lastPositionMs: Long = 0L
        var lastFraction: Float = 0f

        fun matches(snapshot: PlaybackClockSnapshot): Boolean =
            !cancelled && mediaGeneration == snapshot.mediaGeneration && durationMs == snapshot.durationMs
    }

    private val progressBar = binding.progressBar
    private val choreographer = Choreographer.getInstance()
    private var active = false
    private var frameScheduled = false
    private var externalFrameDriving = false
    private var drag: Drag? = null
    private var currentSecond = -1L
    private var durationSecond = -1L

    var visualObserver: ProgressVisualObserver? = null

    var latestVisualState: ProgressVisualState = ProgressVisualState()
        private set

    private val frameCallback = Choreographer.FrameCallback {
        frameScheduled = false
        if (!externalFrameDriving && progressBar.windowVisibility == View.VISIBLE && progressBar.isShown) {
            render()
        }
    }

    fun setExternalFrameDriving(enabled: Boolean) {
        if (externalFrameDriving == enabled) return
        externalFrameDriving = enabled
        if (enabled) {
            cancelFrame()
        } else if (active) {
            render()
        }
    }

    fun isScrubbing(): Boolean = drag?.cancelled == false

    fun setup() {
        // 仍交给原生 SeekBar 处理触摸与无障碍操作，只记录系统中断手势。
        progressBar.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                val activeDrag = drag
                if (activeDrag != null && !activeDrag.cancelled) {
                    activeDrag.cancelled = true
                    visualObserver?.onScrubCancelled()
                }
            }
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
                val fraction = progressFraction(progress, seekBar.max)
                if (currentDrag != null) {
                    currentDrag.lastPositionMs = target
                    currentDrag.lastFraction = fraction
                    renderCurrentTime(target)
                    publishVisualState(
                        snapshot = snapshot,
                        positionMs = target,
                        fraction = fraction,
                        isScrubbing = true,
                        scrubPositionMs = target,
                        scrubFraction = fraction,
                    )
                    visualObserver?.onScrubMoved(fraction, target)
                } else {
                    // 键盘和 TalkBack 不会触发触摸追踪回调。
                    requestSeek(target)
                    render()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                val snapshot = clock.value
                val startPos = seekPosition(seekBar.progress, seekBar.max, snapshot.durationMs)
                val startFraction = progressFraction(seekBar.progress, seekBar.max)
                drag = Drag(snapshot.mediaGeneration, snapshot.durationMs).apply {
                    lastPositionMs = startPos
                    lastFraction = startFraction
                }
                cancelFrame()
                publishVisualState(
                    snapshot = snapshot,
                    positionMs = startPos,
                    fraction = startFraction,
                    isScrubbing = true,
                    scrubPositionMs = startPos,
                    scrubFraction = startFraction,
                )
                visualObserver?.onScrubStarted(startFraction, startPos)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val snapshot = clock.value
                val currentDrag = drag
                val shouldSeek = active && currentDrag?.matches(snapshot) == true &&
                    canSeek(snapshot) && seekBar.max == seekBarMax(snapshot.durationMs)
                val wasCancelled = currentDrag?.cancelled == true
                drag = null
                if (shouldSeek) {
                    val target = seekPosition(seekBar.progress, seekBar.max, snapshot.durationMs)
                    val fraction = progressFraction(seekBar.progress, seekBar.max)
                    requestSeek(target)
                    visualObserver?.onScrubEnded(fraction, target)
                } else if (!wasCancelled && currentDrag != null) {
                    visualObserver?.onScrubCancelled()
                }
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
            val activeDrag = drag
            if (activeDrag != null && !activeDrag.cancelled) {
                activeDrag.cancelled = true
                visualObserver?.onScrubCancelled()
            }
        }
    }

    /**
     * 同步一次进度显示；由外部统一帧调度器（ThemeFrameScheduler）或内部 Choreographer 驱动。
     */
    fun render(allowInternalSchedule: Boolean = !externalFrameDriving) {
        if (!active) return
        val snapshot = clock.value
        val seekable = canSeek(snapshot)
        if (progressBar.isEnabled != seekable) progressBar.isEnabled = seekable
        val totalSecond = snapshot.durationMs / 1000L
        if (totalSecond != durationSecond) {
            durationSecond = totalSecond
            binding.totalTimeTextView.text = formatPlayerTime(snapshot.durationMs)
        }
        val activeDrag = drag
        if (seekable && activeDrag?.matches(snapshot) == true) {
            publishVisualState(
                snapshot = snapshot,
                positionMs = activeDrag.lastPositionMs,
                fraction = activeDrag.lastFraction,
                isScrubbing = true,
                scrubPositionMs = activeDrag.lastPositionMs,
                scrubFraction = activeDrag.lastFraction,
            )
            return
        }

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

        val fraction = if (snapshot.durationMs <= 0L) 0f else (positionMs.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
        publishVisualState(
            snapshot = snapshot,
            positionMs = positionMs,
            fraction = fraction,
            isScrubbing = false,
            scrubPositionMs = positionMs,
            scrubFraction = fraction,
        )

        if (allowInternalSchedule && !externalFrameDriving &&
            snapshot.durationMs > 0L && snapshot.isAdvancingAt(nowMs) &&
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
        visualObserver = null
        progressBar.setOnSeekBarChangeListener(null)
        progressBar.setOnTouchListener(null)
    }

    private fun publishVisualState(
        snapshot: PlaybackClockSnapshot,
        positionMs: Long,
        fraction: Float,
        isScrubbing: Boolean,
        scrubPositionMs: Long,
        scrubFraction: Float,
    ) {
        val state = ProgressVisualState(
            positionMs = positionMs,
            durationMs = snapshot.durationMs,
            progressFraction = fraction.coerceIn(0f, 1f),
            isSeekable = canSeek(snapshot),
            isPlaying = snapshot.isPlaying,
            isScrubbing = isScrubbing,
            scrubPositionMs = scrubPositionMs,
            scrubFraction = scrubFraction.coerceIn(0f, 1f),
        )
        latestVisualState = state
        visualObserver?.onProgressVisualState(state)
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

    private fun progressFraction(progress: Int, max: Int): Float =
        if (max <= 0) 0f else (progress.toFloat() / max.toFloat()).coerceIn(0f, 1f)

    private fun seekPosition(progress: Int, max: Int, durationMs: Long): Long =
        if (durationMs == max.toLong()) progress.toLong() else
            (progress.toDouble() / max * durationMs).roundToLong()
}
