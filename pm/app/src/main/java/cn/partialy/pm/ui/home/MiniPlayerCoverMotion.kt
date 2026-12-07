package cn.partialy.pm.ui.home

import android.animation.ValueAnimator
import android.view.Choreographer
import android.view.View
import kotlin.math.min

/**
 * 黑胶封面旋转纯状态机（20 秒/圈 = 18°/s，480ms 起转二次加速，380ms 连续减速停车）。
 * 可独立在 JVM 单元测试中验证无缝切歌、状态乱序、可见性停帧与角度连续性。
 */
internal class MiniPlayerCoverMotionState {
    enum class Phase {
        STOPPED,
        ACCELERATING,
        RUNNING,
        DECELERATING,
    }

    var phase: Phase = Phase.STOPPED
        private set
    var angleDeg: Float = 0f
        private set
    var angularVelocityDegPerSec: Float = 0f
        private set
    var currentSongKey: String? = null
        private set

    private var wantPlaying: Boolean = false
    private var animActive: Boolean = false

    fun reconcile(
        songKey: String?,
        isPlaying: Boolean,
        active: Boolean,
        reduceMotion: Boolean,
    ): Boolean {
        val songChanged = songKey != currentSongKey
        if (songChanged) {
            currentSongKey = songKey
            angleDeg = 0f
            angularVelocityDegPerSec = 0f
            phase = Phase.STOPPED
        }

        if (songKey == null) {
            wantPlaying = false
            animActive = false
            angleDeg = 0f
            angularVelocityDegPerSec = 0f
            phase = Phase.STOPPED
            return songChanged
        }

        wantPlaying = isPlaying
        animActive = active && !reduceMotion

        if (!animActive) {
            // 离屏、隐藏或禁动效时立即停帧，保留当前角度并清零角速度
            angularVelocityDegPerSec = 0f
            phase = Phase.STOPPED
            return songChanged
        }

        phase = if (wantPlaying) {
            if (angularVelocityDegPerSec >= TARGET_SPEED_DEG_PER_SEC - EPSILON) {
                angularVelocityDegPerSec = TARGET_SPEED_DEG_PER_SEC
                Phase.RUNNING
            } else {
                Phase.ACCELERATING
            }
        } else {
            if (angularVelocityDegPerSec <= EPSILON) {
                angularVelocityDegPerSec = 0f
                Phase.STOPPED
            } else {
                Phase.DECELERATING
            }
        }
        return songChanged
    }

    fun step(dtSec: Float): Boolean {
        if (!animActive || currentSongKey == null || dtSec <= 0f) return false
        val clampedDt = min(dtSec, MAX_DT_SEC)
        when (phase) {
            Phase.STOPPED -> return false
            Phase.ACCELERATING -> {
                val nextVel = (angularVelocityDegPerSec + ACCEL_DEG_PER_SEC2 * clampedDt)
                    .coerceAtMost(TARGET_SPEED_DEG_PER_SEC)
                val avgVel = (angularVelocityDegPerSec + nextVel) * 0.5f
                angleDeg = normalizeAngle(angleDeg + avgVel * clampedDt)
                angularVelocityDegPerSec = nextVel
                if (nextVel >= TARGET_SPEED_DEG_PER_SEC - EPSILON) {
                    angularVelocityDegPerSec = TARGET_SPEED_DEG_PER_SEC
                    phase = Phase.RUNNING
                }
                return true
            }
            Phase.RUNNING -> {
                angleDeg = normalizeAngle(angleDeg + TARGET_SPEED_DEG_PER_SEC * clampedDt)
                return true
            }
            Phase.DECELERATING -> {
                val nextVel = (angularVelocityDegPerSec - DECEL_DEG_PER_SEC2 * clampedDt)
                    .coerceAtLeast(0f)
                val avgVel = (angularVelocityDegPerSec + nextVel) * 0.5f
                angleDeg = normalizeAngle(angleDeg + avgVel * clampedDt)
                angularVelocityDegPerSec = nextVel
                if (nextVel <= EPSILON) {
                    angularVelocityDegPerSec = 0f
                    phase = Phase.STOPPED
                }
                return true
            }
        }
    }

    fun needsNextFrame(): Boolean = animActive && phase != Phase.STOPPED

    companion object {
        const val TARGET_SPEED_DEG_PER_SEC = 18f // 360° / 20s
        const val ACCEL_DURATION_SEC = 0.48f
        const val DECEL_DURATION_SEC = 0.38f
        const val ACCEL_DEG_PER_SEC2 = TARGET_SPEED_DEG_PER_SEC / ACCEL_DURATION_SEC // 37.5
        const val DECEL_DEG_PER_SEC2 = TARGET_SPEED_DEG_PER_SEC / DECEL_DURATION_SEC // ~47.368
        private const val MAX_DT_SEC = 0.05f
        private const val EPSILON = 0.001f

        private fun normalizeAngle(deg: Float): Float {
            val mod = deg % 360f
            return if (mod < 0f) mod + 360f else mod
        }
    }
}

/**
 * 单一所有者的黑胶封面旋转控制器：仅驱动传入 [coverView] 的 rotation。
 */
internal class MiniPlayerCoverMotion(
    private val coverView: View,
) {
    private val state = MiniPlayerCoverMotionState()
    private val choreographer = Choreographer.getInstance()
    private var frameScheduled = false
    private var lastFrameNanos = 0L

    private var latestSongKey: String? = null
    private var latestIsPlaying: Boolean = false
    private var hostActive: Boolean = false
    private var transitionPaused: Boolean = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!state.needsNextFrame()) {
                lastFrameNanos = 0L
                return
            }
            val dtSec = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceAtLeast(0f)
            }
            lastFrameNanos = frameTimeNanos
            if (state.step(dtSec)) {
                coverView.rotation = state.angleDeg
            }
            if (state.needsNextFrame()) {
                scheduleNextFrame()
            } else {
                lastFrameNanos = 0L
            }
        }
    }

    fun reconcile(songKey: String?, isPlaying: Boolean) {
        latestSongKey = songKey
        latestIsPlaying = isPlaying
        applyReconcile()
    }

    fun setActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        applyReconcile()
    }

    fun setTransitionPaused(paused: Boolean) {
        if (transitionPaused == paused) return
        transitionPaused = paused
        applyReconcile()
    }

    fun release() {
        hostActive = false
        transitionPaused = false
        stopFrameLoop()
        state.reconcile(songKey = null, isPlaying = false, active = false, reduceMotion = true)
        coverView.rotation = 0f
    }

    private fun applyReconcile() {
        val effectiveActive = hostActive && !transitionPaused && coverView.isAttachedToWindow && coverView.isShown
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        val resetAngle = state.reconcile(
            songKey = latestSongKey,
            isPlaying = latestIsPlaying,
            active = effectiveActive,
            reduceMotion = reduceMotion,
        )
        if (resetAngle) {
            coverView.rotation = state.angleDeg
        }
        if (state.needsNextFrame()) {
            scheduleNextFrame()
        } else {
            stopFrameLoop()
        }
    }

    private fun scheduleNextFrame() {
        if (frameScheduled) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(frameCallback)
        }
        lastFrameNanos = 0L
    }
}
