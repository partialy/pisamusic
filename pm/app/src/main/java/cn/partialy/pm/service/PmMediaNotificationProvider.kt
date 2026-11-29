package cn.partialy.pm.service

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import cn.partialy.pm.R
import com.google.common.collect.ImmutableList

/**
 * 媒体通知只渲染 PlayerEngine 下发的五个自定义按钮。
 *
 * [DefaultMediaNotificationProvider.getMediaButtons] 会先按 playerCommands 生成默认的
 * 上一曲 / 播放暂停 / 下一曲，再追加 mediaButtonPreferences；若两者同时存在，通知 action
 * 会超过系统显示上限，排在末尾的状态栏歌词按钮会被截断且无法点击。playerCommands 仍保留给
 * 耳机、锁屏等其他控制器使用。
 */
@UnstableApi
class PmMediaNotificationProvider(
    context: Context,
    notificationId: Int,
    channelId: String,
) : DefaultMediaNotificationProvider(
    context,
    NotificationIdProvider { notificationId },
    channelId,
    R.string.app_name,
) {

    override fun getMediaButtons(
        session: MediaSession,
        playerCommands: Player.Commands,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        showPauseButton: Boolean,
    ): ImmutableList<CommandButton> =
        mediaButtonPreferences.takeIf { it.isNotEmpty() }
            ?: super.getMediaButtons(session, playerCommands, mediaButtonPreferences, showPauseButton)
}
