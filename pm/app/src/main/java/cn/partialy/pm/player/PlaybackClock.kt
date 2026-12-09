package cn.partialy.pm.player

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToLong

/** 播放器最近一次校准的快照，可在绘制帧中按需读时。时长未知时为 0。 */
class PlaybackClockSnapshot internal constructor(
    val mediaGeneration: Long = 0L,
    val sampledAtElapsedMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1f,
    val isSeekable: Boolean = false,
    internal val rawPositionMs: Long = 0L,
    private val anchorPositionMs: Double = 0.0,
    private val displaySpeed: Double = 0.0,
    private val extrapolationLimitMs: Double = 0.0,
    val discontinuityGeneration: Long = 0L,
) {
    fun positionAt(elapsedRealtimeMs: Long = SystemClock.elapsedRealtime()): Long =
        projectedPositionAt(elapsedRealtimeMs).roundToLong()

    fun isAdvancingAt(elapsedRealtimeMs: Long): Boolean =
        isPlaying && projectedPositionAt(elapsedRealtimeMs) < extrapolationLimitMs

    internal fun projectedPositionAt(elapsedRealtimeMs: Long): Double {
        val elapsedMs = (elapsedRealtimeMs - sampledAtElapsedMs).coerceAtLeast(0L)
        return (anchorPositionMs + elapsedMs * displaySpeed).coerceAtMost(extrapolationLimitMs)
    }
}

/** 只由 PlayerEngine 在播放器线程写入。读取快照不会采样 ExoPlayer 或推进时钟状态。 */
internal class PlaybackClock {
    private val _snapshot = MutableStateFlow(PlaybackClockSnapshot())
    val snapshot = _snapshot.asStateFlow()

    fun update(
        positionMs: Long,
        nowMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        isSeekable: Boolean,
        resetPosition: Boolean = false,
        newMedia: Boolean = false,
    ) {
        val previous = _snapshot.value
        if (nowMs < previous.sampledAtElapsedMs) return

        val duration = durationMs.coerceAtLeast(0L)
        val maxPositionMs = duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val raw = positionMs.coerceIn(0L, maxPositionMs)
        val speed = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val reanchor = resetPosition || newMedia || !isPlaying ||
            !previous.isPlaying || speed != previous.playbackSpeed
        val accepted = if (reanchor) raw else maxOf(raw, previous.rawPositionMs).coerceAtMost(maxPositionMs)
        if (!resetPosition && !newMedia && accepted == previous.rawPositionMs &&
            duration == previous.durationMs && isPlaying == previous.isPlaying &&
            speed == previous.playbackSpeed && isSeekable == previous.isSeekable
        ) return

        val budgetMs = MAX_EXTRAPOLATION_MS * speed.toDouble()
        val projected = previous.projectedPositionAt(nowMs).coerceAtMost(maxPositionMs.toDouble())
        val drift = accepted - projected
        val anchor = when {
            reanchor -> accepted.toDouble()
            drift > budgetMs -> accepted.toDouble()
            else -> projected
        }
        val correction = when {
            anchor == accepted.toDouble() -> 0.0
            drift > DRIFT_DEADBAND_MS -> (drift - DRIFT_DEADBAND_MS) / CORRECTION_WINDOW_MS
            drift < -DRIFT_DEADBAND_MS -> (drift + DRIFT_DEADBAND_MS) / CORRECTION_WINDOW_MS
            else -> 0.0
        }.coerceIn(-speed * MAX_SPEED_ADJUST_RATIO, speed * MAX_SPEED_ADJUST_RATIO)

        // 重复或落后的采样不能延长外推窗口。长期停滞时等新样本后再继续。
        val limit = if (isPlaying) (accepted + budgetMs).coerceAtMost(maxPositionMs.toDouble()) else anchor
        _snapshot.value = PlaybackClockSnapshot(
            mediaGeneration = if (newMedia) previous.mediaGeneration + 1 else previous.mediaGeneration,
            discontinuityGeneration = previous.discontinuityGeneration + if (resetPosition || newMedia) 1L else 0L,
            sampledAtElapsedMs = nowMs,
            durationMs = duration,
            isPlaying = isPlaying,
            playbackSpeed = speed,
            isSeekable = isSeekable,
            rawPositionMs = accepted,
            anchorPositionMs = anchor,
            displaySpeed = if (isPlaying) speed + correction else 0.0,
            extrapolationLimitMs = limit,
        )
    }

    fun clear() {
        _snapshot.value = PlaybackClockSnapshot(mediaGeneration = _snapshot.value.mediaGeneration + 1,
            discontinuityGeneration = _snapshot.value.discontinuityGeneration + 1)
    }

    private companion object {
        const val DRIFT_DEADBAND_MS = 15.0
        const val CORRECTION_WINDOW_MS = 240.0
        const val MAX_SPEED_ADJUST_RATIO = 0.25
        const val MAX_EXTRAPOLATION_MS = 320L
    }
}
