package cn.partialy.pm.ui.home

import cn.partialy.pm.utils.SettingsPrefs

/**
 * 悬浮导航栏（单岛 / 双岛）封面点击交互纯状态机：
 * - 常驻模式：单击直接打开全屏播放页。
 * - 非常驻 + 双击打开播放界面：单击挂起 240ms 等待双击窗口；240ms 内双击则拦截单击，直达全屏播放页。
 * - 非常驻 + 关闭/长按打开播放界面：单击零延迟即时响应弹出/收起迷你播放器（长按由独立 300ms 计时器触发）。
 */
internal class FloatingNavCoverTapStateMachine(
    private val doubleTapWindowMs: Long = DEFAULT_DOUBLE_TAP_WINDOW_MS,
) {
    enum class Decision {
        /** 等待双击窗口结束再确认单击。 */
        SCHEDULE_SINGLE_TAP,
        /** 关闭双击手势（关闭或长按模式）时立即触发单击，无等待延迟。 */
        IMMEDIATE_SINGLE_TAP,
        /** 命中双击，立即打开播放页并取消待定单击。 */
        OPEN_PLAYER_DOUBLE_TAP,
        /** 常驻模式下单击，直接打开播放页。 */
        OPEN_PLAYER_PERSISTENT_TAP,
    }

    private var pendingFirstTapAtMs: Long = -1L

    fun onTap(
        nowMs: Long,
        persistent: Boolean,
        openPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress,
    ): Decision {
        if (persistent) {
            pendingFirstTapAtMs = -1L
            return Decision.OPEN_PLAYER_PERSISTENT_TAP
        }
        if (openPlayerMode != SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap) {
            pendingFirstTapAtMs = -1L
            return Decision.IMMEDIATE_SINGLE_TAP
        }
        val prev = pendingFirstTapAtMs
        if (prev >= 0L && nowMs - prev in 0L..doubleTapWindowMs) {
            pendingFirstTapAtMs = -1L
            return Decision.OPEN_PLAYER_DOUBLE_TAP
        }
        pendingFirstTapAtMs = nowMs
        return Decision.SCHEDULE_SINGLE_TAP
    }

    /** 双击窗口到期后调用，返回 true 表示本次单击有效。 */
    fun confirmPendingSingleTap(nowMs: Long): Boolean {
        val prev = pendingFirstTapAtMs
        if (prev < 0L) return false
        if (nowMs - prev >= doubleTapWindowMs) {
            pendingFirstTapAtMs = -1L
            return true
        }
        return false
    }

    fun reset() {
        pendingFirstTapAtMs = -1L
    }

    companion object {
        const val DEFAULT_DOUBLE_TAP_WINDOW_MS = 240L
    }
}

/**
 * 悬浮导航栏联动动效规范（类 macOS Dock 流体质感，舒缓从容、无过冲）。
 */
internal object FloatingBottomNavMotionSpec {
    const val EXPAND_DURATION_MS = 460L
    const val COLLAPSE_DURATION_MS = 400L
    const val INDICATOR_SLIDE_DURATION_MS = 380L
    const val TAB_LIFT_DURATION_MS = 320L
    const val AUTO_COLLAPSE_DURATION_MS = 5_000L

    fun miniPlayerAlpha(progress: Float): Float = progress.coerceIn(0f, 1f)

    fun miniPlayerTranslationY(progress: Float, riseDistancePx: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return riseDistancePx * (1f - p)
    }

    fun miniPlayerScaleX(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return 0.78f + 0.22f * p
    }

    fun miniPlayerScaleY(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return 0.84f + 0.16f * p
    }

    fun singleCenterSlotWidth(progress: Float, expandedWidthPx: Int): Int {
        val p = progress.coerceIn(0f, 1f)
        return (expandedWidthPx * (1f - p)).toInt().coerceAtLeast(0)
    }

    fun singleCenterCoverAlpha(progress: Float): Float = (1f - progress.coerceIn(0f, 1f))

    fun dualOrbCoverAlpha(progress: Float): Float = (1f - progress.coerceIn(0f, 1f))

    fun dualOrbAltAlpha(progress: Float): Float = progress.coerceIn(0f, 1f)
}
