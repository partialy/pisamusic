package cn.partialy.pm.lockscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.player.MusicController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

@UnstableApi
@Singleton
class LockScreenController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LockScreenPrefs,
    private val musicController: MusicController,
) {
    private val guard = LockScreenLaunchGuard()
    private val keyguardManager = context.getSystemService(KeyguardManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)

    @Volatile
    private var started = false

    @Volatile
    private var activeActivityRef: WeakReference<LockScreenActivity>? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> handleScreenOff()
                Intent.ACTION_SCREEN_ON -> handleScreenOn()
                Intent.ACTION_USER_PRESENT -> handleUserPresent()
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure {
            started = false
            Log.w(TAG, "Register lock screen receiver failed", it)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { context.unregisterReceiver(screenReceiver) }
    }

    fun hasOverlayPermission(): Boolean = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    internal fun attachActivity(activity: LockScreenActivity) {
        activeActivityRef = WeakReference(activity)
    }

    internal fun detachActivity(activity: LockScreenActivity) {
        if (activeActivityRef?.get() === activity) {
            activeActivityRef = null
        }
    }

    internal fun onUserDismissed() {
        guard.onUserDismissed()
    }

    private fun handleScreenOff() {
        guard.onScreenOff()
        activeActivityRef?.get()?.onSystemScreenOff()
        val cfg = prefs.current()
        if (!guard.shouldLaunchOnScreenOff(
                enabled = cfg.enabled,
                hasActivePlayback = hasEligiblePlayback(cfg.keepOnPaused),
                inCallOrRinging = isInCallOrRinging(),
                isActivityVisible = isActivityAlive(),
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )
        ) {
            return
        }
        launchLockScreen("screen_off")
    }

    private fun handleScreenOn() {
        val cfg = prefs.current()
        val locked = runCatching { keyguardManager?.isKeyguardLocked == true }.getOrDefault(false)
        if (!guard.shouldLaunchOnScreenOnFallback(
                enabled = cfg.enabled,
                hasActivePlayback = hasEligiblePlayback(cfg.keepOnPaused),
                isKeyguardLocked = locked,
                inCallOrRinging = isInCallOrRinging(),
                isActivityVisible = isActivityAlive(),
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )
        ) {
            return
        }
        launchLockScreen("screen_on_fallback")
    }

    private fun handleUserPresent() {
        guard.onUserPresent()
        activeActivityRef?.get()?.onSystemUserUnlocked()
    }

    private fun hasEligiblePlayback(keepOnPaused: Boolean): Boolean {
        val song = musicController.currentSong.value ?: return false
        if (song.id.isBlank()) return false
        return keepOnPaused || musicController.isPlaying.value || musicController.playWhenReady
    }

    private fun isInCallOrRinging(): Boolean {
        val mode = runCatching { audioManager?.mode ?: AudioManager.MODE_NORMAL }.getOrDefault(AudioManager.MODE_NORMAL)
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun isActivityAlive(): Boolean {
        val act = activeActivityRef?.get() ?: return false
        return !act.isFinishing && !act.isDestroyed
    }

    private fun launchLockScreen(reason: String) {
        val intent = LockScreenActivity.createIntent(context, preview = false)
        runCatching {
            context.startActivity(intent)
            Log.i(TAG, "LockScreenActivity launched reason=$reason")
        }.onFailure {
            Log.w(TAG, "Launch LockScreenActivity failed reason=$reason", it)
        }
    }

    private companion object {
        const val TAG = "LockScreenController"
    }
}
