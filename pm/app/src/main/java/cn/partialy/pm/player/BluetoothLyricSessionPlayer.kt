package cn.partialy.pm.player

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.bluetoothlyric.BluetoothLyricMetadataMapper
import cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput

/** 保留真实 Timeline，为 Session 提供蓝牙歌词元数据和应用的手动切歌能力。 */
@UnstableApi
internal class BluetoothLyricSessionPlayer(
    player: Player,
    private val playbackContextModeProvider: () -> PlaybackContextMode = { PlaybackContextMode.NORMAL },
) : ForwardingSimpleBasePlayer(player) {
    private var output: BluetoothLyricOutput? = null
    private var windowUid: Any? = null

    /** 播放场景切换（如进入/退出网易 FM）时通知 MediaSession 刷新可用控制命令。 */
    fun notifyPlaybackContextModeChanged() {
        invalidateState()
    }

    private fun currentUid(): Any? {
        val player = getPlayer()
        val timeline = player.currentTimeline
        val index = player.currentMediaItemIndex
        return if (index in 0 until timeline.windowCount)
            timeline.getWindow(index, androidx.media3.common.Timeline.Window()).uid else null
    }

    fun updateOutput(next: BluetoothLyricOutput?): Boolean {
        val uid = if (next != null) currentUid() else null
        val valid = next == null || (uid != null && getPlayer().currentMediaItem?.mediaId == next.mediaId)
        val accepted = next.takeIf { valid }
        val targetUid = uid.takeIf { accepted != null }
        if (output != accepted || windowUid != targetUid) {
            output = accepted
            windowUid = targetUid
            invalidateState()
        }
        return valid
    }

    /** 暂停保活或启动广播时强制清除歌词覆写并刷新会话原始元数据状态。 */
    fun restoreOriginalMetadata(forceInvalidate: Boolean = true) {
        val hadOverride = output != null || windowUid != null
        output = null
        windowUid = null
        if (hadOverride || forceInvalidate) {
            invalidateState()
        }
    }

    override fun getState(): State {
        var state = super.getState()
        val commands = state.availableCommands
        if (!state.timeline.isEmpty && !getPlayer().isPlayingAd) {
            val isWyFm = playbackContextModeProvider() == PlaybackContextMode.FM_WY
            val needNext = !commands.contains(Player.COMMAND_SEEK_TO_NEXT) ||
                !commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            val needPrevious = isWyFm && (!commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS) ||
                !commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
            // MediaSession 的下一曲命令始终由 PlayerEngine 处理；网易 FM 单曲流时同时强制放开上一曲命令。
            if (needNext || needPrevious) {
                val builder = commands.buildUpon()
                if (needNext) {
                    builder.add(Player.COMMAND_SEEK_TO_NEXT)
                        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
                if (needPrevious) {
                    builder.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                }
                state = state.buildUpon().setAvailableCommands(builder.build()).build()
            }
        }
        val value = output ?: return state
        if (getPlayer().currentMediaItem?.mediaId != value.mediaId || windowUid != currentUid()) {
            // 真实媒体项已切换，不允许旧输出在切回原曲时复活。
            output = null
            windowUid = null
            return state
        }
        return state.buildUpon().setPlaylist(
            state.timeline, state.currentTracks, BluetoothLyricMetadataMapper.apply(state.currentMetadata, value)
        ).build()
    }
}
