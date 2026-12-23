package cn.partialy.pm.lockscreen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenLaunchGuardTest {

    @Test
    fun `launches on screen off only when enabled playing and not in call`() {
        val guard = LockScreenLaunchGuard(minLaunchIntervalMs = 1_000L)

        assertFalse(
            guard.shouldLaunchOnScreenOff(
                enabled = false,
                hasActivePlayback = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = false,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = true,
                inCallOrRinging = true,
                isActivityVisible = false,
                nowElapsedMs = 10_000L,
            ),
        )
        assertTrue(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 10_000L,
            ),
        )
        // Debounce within minLaunchIntervalMs
        assertFalse(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 10_500L,
            ),
        )
    }

    @Test
    fun `user dismissal suppresses relaunch until next screen off`() {
        val guard = LockScreenLaunchGuard(minLaunchIntervalMs = 500L)

        assertTrue(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 1_000L,
            ),
        )
        guard.onUserDismissed()

        assertFalse(
            guard.shouldLaunchOnScreenOnFallback(
                enabled = true,
                hasActivePlayback = true,
                isKeyguardLocked = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 3_000L,
            ),
        )

        guard.onScreenOff()
        assertTrue(
            guard.shouldLaunchOnScreenOff(
                enabled = true,
                hasActivePlayback = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 5_000L,
            ),
        )
    }

    @Test
    fun `screen on fallback requires keyguard locked`() {
        val guard = LockScreenLaunchGuard(minLaunchIntervalMs = 500L)

        assertFalse(
            guard.shouldLaunchOnScreenOnFallback(
                enabled = true,
                hasActivePlayback = true,
                isKeyguardLocked = false,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 2_000L,
            ),
        )
        assertTrue(
            guard.shouldLaunchOnScreenOnFallback(
                enabled = true,
                hasActivePlayback = true,
                isKeyguardLocked = true,
                inCallOrRinging = false,
                isActivityVisible = false,
                nowElapsedMs = 2_000L,
            ),
        )
    }
}
