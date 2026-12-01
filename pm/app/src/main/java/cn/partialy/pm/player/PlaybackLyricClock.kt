package cn.partialy.pm.player

import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 统一歌词平滑时钟：基于单调时钟外推并在 15ms 死区内匀速推进，
 * 超过死区且在硬同步阈值内采用软追赶，保证 60/90/120Hz 帧率下严格单调非递减；
 * Seek、切歌或大跨度偏差时立即硬同步。
 */
class PlaybackLyricClock(
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private var initialized: Boolean = false
    private var wasPlaying: Boolean = false
    private var smoothPositionMs: Double = 0.0
    private var lastOutputMs: Long = 0L
    private var lastClockMs: Long = 0L

    fun sample(
        rawPositionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float = 1f,
    ): Long {
        val safeRaw = rawPositionMs.coerceAtLeast(0L)
        val now = clockMs()
        val speed = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f

        if (!isPlaying) {
            hardSync(safeRaw, now, playing = false)
            return lastOutputMs
        }

        if (!initialized || !wasPlaying) {
            hardSync(safeRaw, now, playing = true)
            return lastOutputMs
        }

        val dt = (now - lastClockMs).coerceAtLeast(0L)
        if (dt > MAX_EXTRAPOLATION_STEP_MS) {
            hardSync(safeRaw, now, playing = true)
            return lastOutputMs
        }

        if (dt == 0L) {
            if (abs(safeRaw.toDouble() - smoothPositionMs) > HARD_RESYNC_THRESHOLD_MS) {
                hardSync(safeRaw, now, playing = true)
            }
            return lastOutputMs
        }

        lastClockMs = now
        val step = dt * speed.toDouble()
        val predicted = smoothPositionMs + step
        val drift = safeRaw.toDouble() - predicted

        if (abs(drift) > HARD_RESYNC_THRESHOLD_MS) {
            hardSync(safeRaw, now, playing = true)
            return lastOutputMs
        }

        smoothPositionMs = if (abs(drift) <= DRIFT_DEADBAND_MS) {
            predicted
        } else {
            val excess = abs(drift) - DRIFT_DEADBAND_MS
            val maxDelta = step * MAX_SPEED_ADJUST_RATIO
            val correction = (excess * CORRECTION_GAIN).coerceAtMost(maxDelta)
            if (drift > 0.0) {
                predicted + correction
            } else {
                (predicted - correction).coerceAtLeast(smoothPositionMs)
            }
        }

        val rounded = smoothPositionMs.roundToLong().coerceAtLeast(0L)
        lastOutputMs = maxOf(lastOutputMs, rounded)
        return lastOutputMs
    }

    /** 显式硬重置（Seek / 切歌 / 恢复位置 / 重建播放器），即使位移小于阈值也立即跳转。 */
    fun reset(positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        smoothPositionMs = safe.toDouble()
        lastOutputMs = safe
        lastClockMs = clockMs()
        initialized = true
    }

    /** 播放状态变化时同步基准位置与状态。 */
    fun onPlayingChanged(isPlaying: Boolean, positionMs: Long) {
        sample(rawPositionMs = positionMs, isPlaying = isPlaying)
    }

    /** 释放播放器时复位全部内部状态。 */
    fun clear() {
        initialized = false
        wasPlaying = false
        smoothPositionMs = 0.0
        lastOutputMs = 0L
        lastClockMs = 0L
    }

    private fun hardSync(positionMs: Long, nowMs: Long, playing: Boolean) {
        smoothPositionMs = positionMs.toDouble()
        lastOutputMs = positionMs
        lastClockMs = nowMs
        wasPlaying = playing
        initialized = true
    }

    private companion object {
        const val HARD_RESYNC_THRESHOLD_MS = 150.0
        const val DRIFT_DEADBAND_MS = 15.0
        const val CORRECTION_GAIN = 0.15
        const val MAX_SPEED_ADJUST_RATIO = 0.25
        const val MAX_EXTRAPOLATION_STEP_MS = 500L
    }
}
