package cn.partialy.pm.service

import android.media.AudioAttributes
import android.media.AudioManager

internal data class PausedMediaEnvironment(
    val hasMediaItems: Boolean,
    val isPlaying: Boolean,
    val playWhenReady: Boolean,
    val isOtherMediaActive: Boolean,
    val isScreenInteractive: Boolean,
    val isBluetoothAudioConnected: Boolean,
    val isNotificationPosted: Boolean,
    val isChannelBlocked: Boolean,
)

internal enum class PausedMediaTrigger {
    STARTUP_QUEUE_READY,
    STATE_EVENT,
    SELF_PAUSE_GRACE_TIMER,
    PERIODIC_CHECK,
    OTHER_MEDIA_QUIET_TIMER,
    SCREEN_ON,
    SCREEN_OFF,
    APP_FOREGROUND,
}

internal enum class PausedMediaDecisionKind {
    NONE,
    BROADCAST_STARTUP,
    REBROADCAST_AFTER_OTHER_MEDIA,
    KEEP_ALIVE_REBROADCAST,
}

internal data class PausedMediaDecision(
    val kind: PausedMediaDecisionKind,
    val reason: String? = null,
    val nextCheckDelayMs: Long? = null,
    val nextCheckTrigger: PausedMediaTrigger? = null,
    val resetDismissedSession: Boolean = false,
) {
    val shouldBroadcast: Boolean
        get() = kind != PausedMediaDecisionKind.NONE
}

/**
 * 暂停态媒体通知保活与启动广播纯 Kotlin 策略机：
 * 1. 启动恢复队列非空时即广播一次原始媒体状态（空队列跳过）；
 * 2. 暂停后 1.5 秒宽限期内忽略本机 AudioTrack 排空拖尾，避免把自身刚停掉的音频误判为其他 App 占位；
 * 3. 暂停态下监听其他 App 媒体/通话活跃：对方活跃时不覆盖，停播后等待 15 秒安静期确认后再重新广播；
 * 4. 常规暂停态按 60 秒周期兜底保活（通过 AlarmManager 调度避免 HyperOS 后台挂起）；
 *    息屏时取消定时唤醒（蓝牙音频连接时保留），亮屏立即补检；
 * 5. 区分用户手动划掉（Option A）：手划后本轮暂停不再重弹，直至回到前台、切歌或再次播放时复位。
 */
internal class PausedMediaKeepAlivePolicy(
    private val keepAliveIntervalMs: Long = KEEP_ALIVE_INTERVAL_MS,
    private val otherMediaQuietMs: Long = OTHER_MEDIA_QUIET_MS,
    private val minRebroadcastGapMs: Long = MIN_REBROADCAST_GAP_MS,
    private val selfPauseGraceMs: Long = SELF_PAUSE_GRACE_MS,
) {
    var startupBroadcastDone: Boolean = false
        private set
    var isDismissedByUser: Boolean = false
        private set
    var isWaitingOtherMediaQuiet: Boolean = false
        private set

    private var otherMediaWasActive: Boolean = false
    private var otherMediaStoppedAtMs: Long? = null
    private var pendingRebroadcastOnWake: Boolean = false
    private var needsSessionResetAfterDismissal: Boolean = false
    private var lastActivePlaybackAtMs: Long = 0L
    private var lastBroadcastAtMs: Long = 0L
    private var lastMediaKey: String? = null

    fun onUserDismissed() {
        isDismissedByUser = true
        needsSessionResetAfterDismissal = true
        otherMediaWasActive = false
        otherMediaStoppedAtMs = null
        isWaitingOtherMediaQuiet = false
        pendingRebroadcastOnWake = false
    }

    fun onAppForeground() {
        isDismissedByUser = false
    }

    fun onMediaItemChanged(mediaKey: String?) {
        if (mediaKey.isNullOrBlank()) {
            lastMediaKey = null
            return
        }
        if (lastMediaKey != null && lastMediaKey != mediaKey) {
            // 实际切歌后复位本轮手划抑制
            isDismissedByUser = false
        }
        lastMediaKey = mediaKey
    }

    fun isWithinSelfPauseGrace(nowMs: Long): Boolean =
        lastActivePlaybackAtMs > 0L && (nowMs - lastActivePlaybackAtMs) in 0L until selfPauseGraceMs

    fun evaluate(
        env: PausedMediaEnvironment,
        trigger: PausedMediaTrigger,
        nowMs: Long,
    ): PausedMediaDecision {
        // 1. 空队列绝不广播
        if (!env.hasMediaItems) {
            otherMediaWasActive = false
            otherMediaStoppedAtMs = null
            isWaitingOtherMediaQuiet = false
            pendingRebroadcastOnWake = false
            return PausedMediaDecision(PausedMediaDecisionKind.NONE)
        }

        // 2. 正在播放或具备播放意图：由活跃播放与 MediaSessionWatchdog 托管，同步刷新基线
        if (env.isPlaying || env.playWhenReady) {
            isDismissedByUser = false
            needsSessionResetAfterDismissal = false
            startupBroadcastDone = true
            otherMediaWasActive = false
            otherMediaStoppedAtMs = null
            isWaitingOtherMediaQuiet = false
            pendingRebroadcastOnWake = false
            lastActivePlaybackAtMs = nowMs
            lastBroadcastAtMs = nowMs
            return PausedMediaDecision(PausedMediaDecisionKind.NONE)
        }

        if (trigger == PausedMediaTrigger.APP_FOREGROUND) {
            isDismissedByUser = false
        }

        if (env.isChannelBlocked) {
            return PausedMediaDecision(PausedMediaDecisionKind.NONE)
        }

        val canSchedulePeriodic = env.isScreenInteractive || env.isBluetoothAudioConnected

        // 3. 监测其他 App 媒体/通话活动：过滤暂停后 1.5s 内的自身 AudioTrack 排空拖尾；对方活跃时不抢占，停播后等待 15 秒安静期
        if (env.isOtherMediaActive) {
            if (!otherMediaWasActive && isWithinSelfPauseGrace(nowMs)) {
                val remainingGrace = (selfPauseGraceMs - (nowMs - lastActivePlaybackAtMs)).coerceAtLeast(MIN_GRACE_RECHECK_MS)
                return PausedMediaDecision(
                    kind = PausedMediaDecisionKind.NONE,
                    nextCheckDelayMs = remainingGrace,
                    nextCheckTrigger = PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER,
                )
            }
            otherMediaWasActive = true
            otherMediaStoppedAtMs = null
            isWaitingOtherMediaQuiet = false
            return PausedMediaDecision(
                kind = PausedMediaDecisionKind.NONE,
                nextCheckDelayMs = if (canSchedulePeriodic) keepAliveIntervalMs else null,
                nextCheckTrigger = if (canSchedulePeriodic) PausedMediaTrigger.PERIODIC_CHECK else null,
            )
        }

        if (otherMediaWasActive) {
            val stoppedAt = otherMediaStoppedAtMs
            if (stoppedAt == null) {
                otherMediaStoppedAtMs = nowMs
                isWaitingOtherMediaQuiet = true
                return PausedMediaDecision(
                    kind = PausedMediaDecisionKind.NONE,
                    nextCheckDelayMs = otherMediaQuietMs,
                    nextCheckTrigger = PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER,
                )
            }
            val elapsed = (nowMs - stoppedAt).coerceAtLeast(0L)
            if (elapsed < otherMediaQuietMs) {
                isWaitingOtherMediaQuiet = true
                return PausedMediaDecision(
                    kind = PausedMediaDecisionKind.NONE,
                    nextCheckDelayMs = otherMediaQuietMs - elapsed,
                    nextCheckTrigger = PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER,
                )
            }
            // 安静期已满：清理占位等待态
            otherMediaWasActive = false
            otherMediaStoppedAtMs = null
            isWaitingOtherMediaQuiet = false

            if (isDismissedByUser) {
                return PausedMediaDecision(PausedMediaDecisionKind.NONE)
            }
            if (!canSchedulePeriodic) {
                pendingRebroadcastOnWake = true
                return PausedMediaDecision(PausedMediaDecisionKind.NONE)
            }
            return recordBroadcast(
                kind = PausedMediaDecisionKind.REBROADCAST_AFTER_OTHER_MEDIA,
                reason = "paused_other_media_ended_rebroadcast",
                nowMs = nowMs,
                canSchedulePeriodic = true,
            )
        }

        // 4. 尊重用户手动划掉
        if (isDismissedByUser) {
            return PausedMediaDecision(PausedMediaDecisionKind.NONE)
        }

        // 5. 启动首次广播（只要有上次队列且无其他媒体占位，启动即广播一次）
        if (!startupBroadcastDone) {
            return recordBroadcast(
                kind = PausedMediaDecisionKind.BROADCAST_STARTUP,
                reason = "startup_media_broadcast",
                nowMs = nowMs,
                canSchedulePeriodic = canSchedulePeriodic,
            )
        }

        // 6. 息屏降频（蓝牙连接态保持保活，方便耳机/车机拉起）
        if (!canSchedulePeriodic) {
            if (!env.isNotificationPosted) {
                pendingRebroadcastOnWake = true
            }
            return PausedMediaDecision(PausedMediaDecisionKind.NONE)
        }

        val elapsedSinceLast = if (lastBroadcastAtMs == 0L) Long.MAX_VALUE else (nowMs - lastBroadcastAtMs).coerceAtLeast(0L)

        // 7. 亮屏或回到前台立即补检
        if (trigger == PausedMediaTrigger.SCREEN_ON || trigger == PausedMediaTrigger.APP_FOREGROUND) {
            val needRestore = !env.isNotificationPosted ||
                pendingRebroadcastOnWake ||
                needsSessionResetAfterDismissal ||
                elapsedSinceLast >= keepAliveIntervalMs
            if (needRestore && elapsedSinceLast >= minRebroadcastGapMs) {
                val reason = if (trigger == PausedMediaTrigger.SCREEN_ON) {
                    "paused_screen_on_rebroadcast"
                } else {
                    "paused_foreground_rebroadcast"
                }
                return recordBroadcast(
                    kind = PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST,
                    reason = reason,
                    nowMs = nowMs,
                    canSchedulePeriodic = true,
                )
            }
            return scheduleNextPeriodic(elapsedSinceLast)
        }

        // 8. 60 秒周期保活检查
        if (trigger == PausedMediaTrigger.PERIODIC_CHECK && elapsedSinceLast >= keepAliveIntervalMs) {
            val reason = if (env.isNotificationPosted) {
                "paused_periodic_keep_alive"
            } else {
                "paused_missing_keep_alive"
            }
            return recordBroadcast(
                kind = PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST,
                reason = reason,
                nowMs = nowMs,
                canSchedulePeriodic = true,
            )
        }

        return scheduleNextPeriodic(elapsedSinceLast)
    }

    private fun scheduleNextPeriodic(elapsedSinceLast: Long): PausedMediaDecision {
        val remaining = if (elapsedSinceLast >= keepAliveIntervalMs) {
            minRebroadcastGapMs
        } else {
            (keepAliveIntervalMs - elapsedSinceLast).coerceIn(minRebroadcastGapMs, keepAliveIntervalMs)
        }
        return PausedMediaDecision(
            kind = PausedMediaDecisionKind.NONE,
            nextCheckDelayMs = remaining,
            nextCheckTrigger = PausedMediaTrigger.PERIODIC_CHECK,
        )
    }

    private fun recordBroadcast(
        kind: PausedMediaDecisionKind,
        reason: String,
        nowMs: Long,
        canSchedulePeriodic: Boolean,
    ): PausedMediaDecision {
        val resetSession = needsSessionResetAfterDismissal
        needsSessionResetAfterDismissal = false
        startupBroadcastDone = true
        pendingRebroadcastOnWake = false
        lastBroadcastAtMs = nowMs
        return PausedMediaDecision(
            kind = kind,
            reason = reason,
            nextCheckDelayMs = if (canSchedulePeriodic) keepAliveIntervalMs else null,
            nextCheckTrigger = if (canSchedulePeriodic) PausedMediaTrigger.PERIODIC_CHECK else null,
            resetDismissedSession = resetSession,
        )
    }

    companion object {
        const val KEEP_ALIVE_INTERVAL_MS = 60_000L
        const val OTHER_MEDIA_QUIET_MS = 15_000L
        const val MIN_REBROADCAST_GAP_MS = 5_000L
        const val SELF_PAUSE_GRACE_MS = 1_500L
        private const val MIN_GRACE_RECHECK_MS = 250L

        /** 识别可能占用系统媒体卡片或音频通道的其他应用音频用途，排除按键音/普通通知音误报。 */
        fun isBlockingOtherAudioUsage(usage: Int): Boolean = when (usage) {
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_VOICE_COMMUNICATION,
            AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
            AudioAttributes.USAGE_ASSISTANT,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            AudioAttributes.USAGE_ALARM -> true
            else -> false
        }

        fun isCallAudioMode(mode: Int): Boolean = when (mode) {
            AudioManager.MODE_RINGTONE,
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_CALL_SCREENING -> true
            else -> false
        }
    }
}
