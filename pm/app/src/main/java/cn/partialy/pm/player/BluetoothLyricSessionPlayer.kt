package cn.partialy.pm.player

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.bluetoothlyric.BluetoothLyricMetadataMapper
import cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput

/** 只改变 Session 的当前元数据，保留真实 Timeline 与所有播放控制。 */
@UnstableApi
internal class BluetoothLyricSessionPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {
    private var output: BluetoothLyricOutput? = null
    private var windowUid: Any? = null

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
        val state = super.getState()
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
