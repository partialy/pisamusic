package cn.partialy.pm.ui.player

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 播放页转场二级局部惯性追随器（纯 Kotlin，可单测）：
 * 卡片顶边始终 100% 紧跟主进度 p；本模块仅为底边拖尾、宽度呼吸、封面与歌名提供受限惯性，
 * 慢拖时保持克制稳定，快甩落位时保留约 80~140ms 的柔软下沿拖尾，最终精确归零。
 */
internal class PlayerMorphInertia {

    data class InertiaSnapshot(
        val bottomProgress: Float = 1f,
        val bottomTailPx: Float = 0f,
        val widthBreathScale: Float = 1f,
        val coverOffsetYPx: Float = 0f,
        val titleOffsetYPx: Float = 0f,
    )

    private var bottomPos = 1f
    private var bottomVel = 0f

    private var bottomTailPos = 0f
    private var bottomTailVel = 0f
    private var maxBottomTailPx = 0f

    private var coverLagPos = 1f
    private var coverLagVel = 0f

    private var titleLagPos = 1f
    private var titleLagVel = 0f

    private var widthScale = 1f
    private var widthVel = 0f

    private var lastTargetP = 1f
    private var smoothedTargetVel = 0f

    fun reset(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        bottomPos = p
        bottomVel = 0f
        bottomTailPos = 0f
        bottomTailVel = 0f
        maxBottomTailPx = 0f
        coverLagPos = p
        coverLagVel = 0f
        titleLagPos = p
        titleLagVel = 0f
        widthScale = 1f
        widthVel = 0f
        lastTargetP = p
        smoothedTargetVel = 0f
    }

    /**
     * 在向下收起松手时注入速度驱动的下沿收缩拖尾脉冲（0..0.10h），
     * 慢拖几乎为零，快甩可在 80~140ms 内自然收尾。
     */
    fun triggerBottomTailImpulse(
        downwardVelocityPxPerSec: Float,
        miniHeightPx: Float,
    ) {
        val safeMiniH = miniHeightPx.coerceAtLeast(1f)
        val cap = safeMiniH * MAX_BOTTOM_TAIL_FRACTION
        maxBottomTailPx = cap
        val normSpeed = ((downwardVelocityPxPerSec - TAIL_DEADZONE_PX_PER_SEC) /
            (TAIL_FULL_SPEED_PX_PER_SEC - TAIL_DEADZONE_PX_PER_SEC)).coerceIn(0f, 1f)
        if (normSpeed <= 0f) return
        val omega = sqrt(TAIL_STIFFNESS)
        // 临界附近脉冲响应峰值约 v0 / (e * omega)，换算到目标上限内。
        val impulseVel = normSpeed * cap * omega * TAIL_IMPULSE_GAIN
        bottomTailVel = maxOf(bottomTailVel, impulseVel)
    }

    fun step(
        targetProgress: Float,
        dtSec: Float,
        density: Float,
    ): InertiaSnapshot {
        val target = targetProgress.coerceIn(0f, 1f)
        val dt = dtSec.coerceIn(0.001f, MAX_DT_SEC)

        val instVel = (target - lastTargetP) / dt
        lastTargetP = target
        smoothedTargetVel += (instVel - smoothedTargetVel) * (dt * 14f).coerceIn(0f, 1f)

        // 1. 卡片底边轻微滞后（夹紧在 target ± 0.045）
        val (nextBottom, nextBottomVel) = stepSpring(
            pos = bottomPos,
            vel = bottomVel,
            target = target,
            stiffness = BOTTOM_STIFFNESS,
            dampingRatio = BOTTOM_DAMPING,
            dt = dt,
        )
        bottomPos = nextBottom.coerceIn(
            (target - MAX_BOTTOM_LAG).coerceAtLeast(0f),
            (target + MAX_BOTTOM_LAG).coerceAtMost(1f),
        )
        bottomVel = nextBottomVel

        // 2. 下沿收尾拖尾脉冲（仅在快甩收起时生效，约 80~140ms 归零）
        val tailCap = if (maxBottomTailPx > 0f) maxBottomTailPx else 52f * density * MAX_BOTTOM_TAIL_FRACTION
        val (nextTail, nextTailVel) = stepSpring(
            pos = bottomTailPos,
            vel = bottomTailVel,
            target = 0f,
            stiffness = TAIL_STIFFNESS,
            dampingRatio = TAIL_DAMPING,
            dt = dt,
        )
        bottomTailPos = nextTail.coerceIn(0f, tailCap)
        bottomTailVel = if (nextTail <= 0f && nextTailVel < 0f) 0f else nextTailVel

        // 3. 高速滑动时容器宽度约 ±1% 柔和呼吸
        val desiredWidthScale = (1f + (-smoothedTargetVel * 0.0032f))
            .coerceIn(1f - MAX_WIDTH_BREATH, 1f + MAX_WIDTH_BREATH)
        val (nextWidth, nextWidthVel) = stepSpring(
            pos = widthScale,
            vel = widthVel,
            target = desiredWidthScale,
            stiffness = WIDTH_STIFFNESS,
            dampingRatio = WIDTH_DAMPING,
            dt = dt,
        )
        widthScale = nextWidth.coerceIn(1f - MAX_WIDTH_BREATH, 1f + MAX_WIDTH_BREATH)
        widthVel = nextWidthVel

        // 4. 封面轻惯性（约 3~5dp）
        val (nextCover, nextCoverVel) = stepSpring(
            pos = coverLagPos,
            vel = coverLagVel,
            target = target,
            stiffness = COVER_STIFFNESS,
            dampingRatio = COVER_DAMPING,
            dt = dt,
        )
        coverLagPos = nextCover.coerceIn(0f, 1f)
        coverLagVel = nextCoverVel
        val maxCoverPx = MAX_COVER_OFFSET_DP * density
        val coverOffsetYPx = ((target - coverLagPos) * INERTIA_TO_PX_SCALE * density)
            .coerceIn(-maxCoverPx, maxCoverPx)

        // 5. 歌名比封面略晚稳定（约 2~3.5dp）
        val (nextTitle, nextTitleVel) = stepSpring(
            pos = titleLagPos,
            vel = titleLagVel,
            target = target,
            stiffness = TITLE_STIFFNESS,
            dampingRatio = TITLE_DAMPING,
            dt = dt,
        )
        titleLagPos = nextTitle.coerceIn(0f, 1f)
        titleLagVel = nextTitleVel
        val maxTitlePx = MAX_TITLE_OFFSET_DP * density
        val titleOffsetYPx = ((target - titleLagPos) * INERTIA_TO_PX_SCALE * density)
            .coerceIn(-maxTitlePx, maxTitlePx)

        return InertiaSnapshot(
            bottomProgress = bottomPos,
            bottomTailPx = bottomTailPos,
            widthBreathScale = widthScale,
            coverOffsetYPx = coverOffsetYPx,
            titleOffsetYPx = titleOffsetYPx,
        )
    }

    fun isSettled(targetProgress: Float): Boolean {
        val target = targetProgress.coerceIn(0f, 1f)
        return abs(bottomPos - target) < 0.0015f &&
            abs(bottomVel) < 0.01f &&
            abs(bottomTailPos) < 0.3f &&
            abs(bottomTailVel) < 4f &&
            abs(coverLagPos - target) < 0.0015f &&
            abs(coverLagVel) < 0.01f &&
            abs(titleLagPos - target) < 0.0015f &&
            abs(titleLagVel) < 0.01f &&
            abs(widthScale - 1f) < 0.0005f &&
            abs(widthVel) < 0.005f &&
            abs(smoothedTargetVel) < 0.01f
    }

    private fun stepSpring(
        pos: Float,
        vel: Float,
        target: Float,
        stiffness: Float,
        dampingRatio: Float,
        dt: Float,
    ): Pair<Float, Float> {
        val omega = sqrt(stiffness)
        val damping = 2f * dampingRatio * omega
        val subSteps = if (dt > 0.012f) 2 else 1
        val subDt = dt / subSteps
        var p = pos
        var v = vel
        repeat(subSteps) {
            val acc = -stiffness * (p - target) - damping * v
            v += acc * subDt
            p += v * subDt
        }
        return p to v
    }

    companion object {
        const val MAX_BOTTOM_TAIL_FRACTION = 0.10f

        private const val MAX_DT_SEC = 0.032f
        private const val BOTTOM_STIFFNESS = 340f
        private const val BOTTOM_DAMPING = 0.86f
        private const val MAX_BOTTOM_LAG = 0.045f

        private const val TAIL_STIFFNESS = 1100f
        private const val TAIL_DAMPING = 0.92f
        private const val TAIL_DEADZONE_PX_PER_SEC = 180f
        private const val TAIL_FULL_SPEED_PX_PER_SEC = 2200f
        private const val TAIL_IMPULSE_GAIN = 2.75f

        private const val WIDTH_STIFFNESS = 280f
        private const val WIDTH_DAMPING = 0.85f
        private const val MAX_WIDTH_BREATH = 0.011f

        private const val COVER_STIFFNESS = 380f
        private const val COVER_DAMPING = 0.84f
        private const val MAX_COVER_OFFSET_DP = 5f

        private const val TITLE_STIFFNESS = 310f
        private const val TITLE_DAMPING = 0.84f
        private const val MAX_TITLE_OFFSET_DP = 3.5f

        private const val INERTIA_TO_PX_SCALE = 110f
    }
}
