package cn.partialy.pm.service

import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PausedMediaKeepAlivePolicyTest {

    private fun env(
        hasMediaItems: Boolean = true,
        isPlaying: Boolean = false,
        playWhenReady: Boolean = false,
        isOtherMediaActive: Boolean = false,
        isScreenInteractive: Boolean = true,
        isBluetoothAudioConnected: Boolean = false,
        isNotificationPosted: Boolean = false,
        isChannelBlocked: Boolean = false,
    ) = PausedMediaEnvironment(
        hasMediaItems = hasMediaItems,
        isPlaying = isPlaying,
        playWhenReady = playWhenReady,
        isOtherMediaActive = isOtherMediaActive,
        isScreenInteractive = isScreenInteractive,
        isBluetoothAudioConnected = isBluetoothAudioConnected,
        isNotificationPosted = isNotificationPosted,
        isChannelBlocked = isChannelBlocked,
    )

    @Test
    fun startupBroadcast_skipsEmptyQueue_andBroadcastsOnceWhenQueueReady() {
        val policy = PausedMediaKeepAlivePolicy()

        // 空队列不广播、不排闹钟
        val empty = policy.evaluate(env(hasMediaItems = false), PausedMediaTrigger.STARTUP_QUEUE_READY, nowMs = 1_000L)
        assertFalse(empty.shouldBroadcast)
        assertNull(empty.nextCheckDelayMs)
        assertFalse(policy.startupBroadcastDone)

        // 恢复队列非空 -> 立即广播一次并排 60s 周期闹钟
        val first = policy.evaluate(env(hasMediaItems = true), PausedMediaTrigger.STARTUP_QUEUE_READY, nowMs = 2_000L)
        assertEquals(PausedMediaDecisionKind.BROADCAST_STARTUP, first.kind)
        assertEquals("startup_media_broadcast", first.reason)
        assertEquals(60_000L, first.nextCheckDelayMs)
        assertEquals(PausedMediaTrigger.PERIODIC_CHECK, first.nextCheckTrigger)
        assertTrue(policy.startupBroadcastDone)

        // 短时间内重复事件不再重复触发，只保持剩余周期预约
        val duplicate = policy.evaluate(env(hasMediaItems = true, isNotificationPosted = true), PausedMediaTrigger.STATE_EVENT, nowMs = 4_000L)
        assertFalse(duplicate.shouldBroadcast)
        assertEquals(58_000L, duplicate.nextCheckDelayMs)
        assertEquals(PausedMediaTrigger.PERIODIC_CHECK, duplicate.nextCheckTrigger)
    }

    @Test
    fun selfPauseTailWithin1500ms_doesNotTriggerFalseOtherMediaQuietRebroadcast() {
        val policy = PausedMediaKeepAlivePolicy()
        // 正在播放 -> 取消暂停闹钟并刷新 lastActivePlaybackAtMs
        val playing = policy.evaluate(env(isPlaying = true, playWhenReady = true), PausedMediaTrigger.STATE_EVENT, nowMs = 10_000L)
        assertFalse(playing.shouldBroadcast)
        assertNull(playing.nextCheckDelayMs)

        // 刚点暂停 10ms，本机 AudioTrack 尚未排空，isOtherMediaActive 短暂为 true
        val pausedTail = policy.evaluate(
            env(isPlaying = false, playWhenReady = false, isOtherMediaActive = true, isNotificationPosted = true),
            PausedMediaTrigger.STATE_EVENT,
            nowMs = 10_010L,
        )
        assertFalse(pausedTail.shouldBroadcast)
        assertFalse(policy.isWaitingOtherMediaQuiet)
        assertEquals(PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER, pausedTail.nextCheckTrigger)
        assertEquals(1_490L, pausedTail.nextCheckDelayMs)

        // 200ms 后本机 AudioTrack 排空，音频变安静 -> 不得进入 15 秒安静期重发，直接排 60s 常规保活
        val drained = policy.evaluate(
            env(isPlaying = false, playWhenReady = false, isOtherMediaActive = false, isNotificationPosted = true),
            PausedMediaTrigger.STATE_EVENT,
            nowMs = 10_200L,
        )
        assertFalse(drained.shouldBroadcast)
        assertFalse(policy.isWaitingOtherMediaQuiet)
        assertEquals(PausedMediaTrigger.PERIODIC_CHECK, drained.nextCheckTrigger)
        assertEquals(59_800L, drained.nextCheckDelayMs)
    }

    @Test
    fun realOtherAppTakingOverRightOnPause_isDetectedAfterSelfPauseGraceExpires() {
        val policy = PausedMediaKeepAlivePolicy()
        policy.evaluate(env(isPlaying = true, playWhenReady = true), PausedMediaTrigger.STATE_EVENT, nowMs = 10_000L)

        // 刚被其他 App 抢焦暂停（+10ms）：先等待 1.5s 宽限期复核
        val initial = policy.evaluate(env(isOtherMediaActive = true), PausedMediaTrigger.STATE_EVENT, nowMs = 10_010L)
        assertEquals(PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER, initial.nextCheckTrigger)

        // 1.5s 复核时其他 App 仍在播放 -> 正式进入占位避让态
        val afterGrace = policy.evaluate(env(isOtherMediaActive = true), PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER, nowMs = 11_500L)
        assertFalse(afterGrace.shouldBroadcast)
        assertEquals(PausedMediaTrigger.PERIODIC_CHECK, afterGrace.nextCheckTrigger)

        // 对方停播 -> 启动 15s 安静期，满 15s 后重新广播
        val stopped = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.STATE_EVENT, nowMs = 20_000L)
        assertEquals(PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER, stopped.nextCheckTrigger)
        assertEquals(15_000L, stopped.nextCheckDelayMs)

        val rebroadcast = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER, nowMs = 35_000L)
        assertEquals(PausedMediaDecisionKind.REBROADCAST_AFTER_OTHER_MEDIA, rebroadcast.kind)
        assertEquals("paused_other_media_ended_rebroadcast", rebroadcast.reason)
        assertEquals(60_000L, rebroadcast.nextCheckDelayMs)
    }

    @Test
    fun otherMediaActive_yieldsAndRebroadcastsAfter15SecondQuietWindow() {
        val policy = PausedMediaKeepAlivePolicy()
        policy.evaluate(env(), PausedMediaTrigger.STARTUP_QUEUE_READY, nowMs = 1_000L)

        // 其他 App 播放中 -> 避让不覆盖
        val occupied = policy.evaluate(env(isOtherMediaActive = true), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 70_000L)
        assertFalse(occupied.shouldBroadcast)
        assertEquals(PausedMediaTrigger.PERIODIC_CHECK, occupied.nextCheckTrigger)

        // 其他 App 停播 -> 开启 15 秒安静期倒计时，不立即抢回
        val justStopped = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.STATE_EVENT, nowMs = 80_000L)
        assertFalse(justStopped.shouldBroadcast)
        assertEquals(15_000L, justStopped.nextCheckDelayMs)
        assertEquals(PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER, justStopped.nextCheckTrigger)
        assertTrue(policy.isWaitingOtherMediaQuiet)

        // 安静期中途（例如 10 秒时）还没满 -> 继续等待剩余 5 秒
        val midway = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 90_000L)
        assertFalse(midway.shouldBroadcast)
        assertEquals(5_000L, midway.nextCheckDelayMs)
        assertEquals(PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER, midway.nextCheckTrigger)

        // 刷到下一条短视频重新活跃 -> 取消本次安静期
        val resumedOther = policy.evaluate(env(isOtherMediaActive = true), PausedMediaTrigger.STATE_EVENT, nowMs = 92_000L)
        assertFalse(resumedOther.shouldBroadcast)
        assertFalse(policy.isWaitingOtherMediaQuiet)

        // 再次停播并满 15 秒 -> 自动重新广播媒体状态
        val stoppedAgain = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.STATE_EVENT, nowMs = 100_000L)
        assertEquals(15_000L, stoppedAgain.nextCheckDelayMs)

        val rebroadcast = policy.evaluate(env(isOtherMediaActive = false), PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER, nowMs = 115_000L)
        assertEquals(PausedMediaDecisionKind.REBROADCAST_AFTER_OTHER_MEDIA, rebroadcast.kind)
        assertEquals("paused_other_media_ended_rebroadcast", rebroadcast.reason)
        assertFalse(policy.isWaitingOtherMediaQuiet)
    }

    @Test
    fun periodic60sKeepAlive_cancelsAlarmWhenScreenOff_wakesOnScreenOn_andKeepsAliveForBluetooth() {
        val policy = PausedMediaKeepAlivePolicy()
        policy.evaluate(env(), PausedMediaTrigger.STARTUP_QUEUE_READY, nowMs = 1_000L)

        // 不足 60 秒不重复保活，仅排剩余时间
        val tooEarly = policy.evaluate(env(isNotificationPosted = true), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 31_000L)
        assertFalse(tooEarly.shouldBroadcast)
        assertEquals(30_000L, tooEarly.nextCheckDelayMs)

        // 满 60 秒且亮屏 -> 执行周期保活并续排下一次 60 秒
        val at60s = policy.evaluate(env(isNotificationPosted = true), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 61_000L)
        assertEquals(PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST, at60s.kind)
        assertEquals("paused_periodic_keep_alive", at60s.reason)
        assertEquals(60_000L, at60s.nextCheckDelayMs)

        // 息屏且未连蓝牙：取消周期闹钟（nextCheckDelayMs == null），若通知丢失记为唤醒后补发
        val screenOff = policy.evaluate(
            env(isScreenInteractive = false, isBluetoothAudioConnected = false, isNotificationPosted = false),
            PausedMediaTrigger.SCREEN_OFF,
            nowMs = 130_000L,
        )
        assertFalse(screenOff.shouldBroadcast)
        assertNull(screenOff.nextCheckDelayMs)

        // 亮屏立即补检恢复并重新武装 60s 闹钟
        val screenOn = policy.evaluate(
            env(isScreenInteractive = true, isBluetoothAudioConnected = false, isNotificationPosted = false),
            PausedMediaTrigger.SCREEN_ON,
            nowMs = 132_000L,
        )
        assertEquals(PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST, screenOn.kind)
        assertEquals("paused_screen_on_rebroadcast", screenOn.reason)
        assertEquals(60_000L, screenOn.nextCheckDelayMs)

        // 息屏但连接蓝牙音频设备 -> 保留 60 秒保活便于耳机/车机控制
        val btScreenOff = policy.evaluate(
            env(isScreenInteractive = false, isBluetoothAudioConnected = true, isNotificationPosted = false),
            PausedMediaTrigger.PERIODIC_CHECK,
            nowMs = 195_000L,
        )
        assertEquals(PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST, btScreenOff.kind)
        assertEquals("paused_missing_keep_alive", btScreenOff.reason)
        assertEquals(60_000L, btScreenOff.nextCheckDelayMs)
    }

    @Test
    fun userDismissed_suppressesRebroadcastAndCancelsAlarmUntilForegroundOrTrackChangeOrPlay() {
        val policy = PausedMediaKeepAlivePolicy()
        policy.onMediaItemChanged("WY_1")
        policy.evaluate(env(), PausedMediaTrigger.STARTUP_QUEUE_READY, nowMs = 1_000L)

        // 用户手动划掉通知 -> 本轮暂停不再重弹且不排闹钟
        policy.onUserDismissed()
        assertTrue(policy.isDismissedByUser)
        val dismissedPeriodic = policy.evaluate(env(), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 70_000L)
        assertFalse(dismissedPeriodic.shouldBroadcast)
        assertNull(dismissedPeriodic.nextCheckDelayMs)
        assertFalse(policy.evaluate(env(), PausedMediaTrigger.SCREEN_ON, nowMs = 75_000L).shouldBroadcast)

        // 回到 App 前台 -> 复位手划抑制并请求重置会话以恢复广播
        val fg = policy.evaluate(env(isNotificationPosted = false), PausedMediaTrigger.APP_FOREGROUND, nowMs = 80_000L)
        assertFalse(policy.isDismissedByUser)
        assertEquals(PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST, fg.kind)
        assertTrue(fg.resetDismissedSession)
        assertEquals(60_000L, fg.nextCheckDelayMs)

        // 再次手划后切歌 -> 切歌也会复位手划抑制
        policy.onUserDismissed()
        assertTrue(policy.isDismissedByUser)
        policy.onMediaItemChanged("WY_2")
        assertFalse(policy.isDismissedByUser)
        val afterTrackChange = policy.evaluate(env(), PausedMediaTrigger.PERIODIC_CHECK, nowMs = 150_000L)
        assertEquals(PausedMediaDecisionKind.KEEP_ALIVE_REBROADCAST, afterTrackChange.kind)
        assertTrue(afterTrackChange.resetDismissedSession)

        // 再次手划后点击播放 -> 播放直接清除抑制且取消暂停闹钟
        policy.onUserDismissed()
        assertTrue(policy.isDismissedByUser)
        val playDecision = policy.evaluate(env(isPlaying = true, playWhenReady = true), PausedMediaTrigger.STATE_EVENT, nowMs = 160_000L)
        assertFalse(policy.isDismissedByUser)
        assertNull(playDecision.nextCheckDelayMs)
    }

    @Test
    fun audioUsageAndCallModeClassifiers_filterSystemClickAndNotificationSounds() {
        assertTrue(PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(AudioAttributes.USAGE_MEDIA))
        assertTrue(PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(AudioAttributes.USAGE_GAME))
        assertTrue(PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION))
        assertFalse(PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(AudioAttributes.USAGE_NOTIFICATION))
        assertFalse(PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION))

        assertTrue(PausedMediaKeepAlivePolicy.isCallAudioMode(AudioManager.MODE_IN_CALL))
        assertTrue(PausedMediaKeepAlivePolicy.isCallAudioMode(AudioManager.MODE_IN_COMMUNICATION))
        assertFalse(PausedMediaKeepAlivePolicy.isCallAudioMode(AudioManager.MODE_NORMAL))
    }
}
