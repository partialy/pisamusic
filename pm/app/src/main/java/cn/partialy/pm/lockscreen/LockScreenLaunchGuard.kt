package cn.partialy.pm.lockscreen

/**
 * 锁屏歌词拉起与关闭决策状态机（纯逻辑，便于单元测试）：
 * - 息屏时若开启功能且处于播放中、非通话态、未处于本轮手动关闭冷却，则允许拉起；
 * - 亮屏时若息屏拉起未生效且仍处于锁屏态，允许兜底补拉一次；
 * - 用户手动滑走后在本轮亮屏周期内不再重复拉起，直到下一次息屏才重置；
 * - 解锁成功（ACTION_USER_PRESENT）后通知关闭活跃锁屏页。
 */
internal class LockScreenLaunchGuard(
    private val minLaunchIntervalMs: Long = 1_200L,
) {
    private var dismissedInCurrentLockCycle = false
    private var lastLaunchAtMs = Long.MIN_VALUE

    fun onScreenOff() {
        dismissedInCurrentLockCycle = false
    }

    fun onUserDismissed() {
        dismissedInCurrentLockCycle = true
    }

    fun onUserPresent() {
        dismissedInCurrentLockCycle = false
    }

    fun shouldLaunchOnScreenOff(
        enabled: Boolean,
        hasActivePlayback: Boolean,
        inCallOrRinging: Boolean,
        isActivityVisible: Boolean,
        nowElapsedMs: Long,
    ): Boolean {
        if (!enabled || !hasActivePlayback || inCallOrRinging || isActivityVisible) return false
        if (dismissedInCurrentLockCycle) return false
        if (lastLaunchAtMs != Long.MIN_VALUE && nowElapsedMs - lastLaunchAtMs < minLaunchIntervalMs) return false
        lastLaunchAtMs = nowElapsedMs
        return true
    }

    fun shouldLaunchOnScreenOnFallback(
        enabled: Boolean,
        hasActivePlayback: Boolean,
        isKeyguardLocked: Boolean,
        inCallOrRinging: Boolean,
        isActivityVisible: Boolean,
        nowElapsedMs: Long,
    ): Boolean {
        if (!isKeyguardLocked) return false
        return shouldLaunchOnScreenOff(
            enabled = enabled,
            hasActivePlayback = hasActivePlayback,
            inCallOrRinging = inCallOrRinging,
            isActivityVisible = isActivityVisible,
            nowElapsedMs = nowElapsedMs,
        )
    }
}
