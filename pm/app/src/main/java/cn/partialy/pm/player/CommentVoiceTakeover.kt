package cn.partialy.pm.player

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** Main-thread temporary audio ownership. No UI or secondary player references beyond cancellation. */
@UnstableApi
internal class CommentVoiceTakeover {
    internal class Token(
        val revision: Long,
        val player: ExoPlayer?,
        val songKey: String?,
        val mediaId: String?,
        val wasPlaying: Boolean,
        val cancel: () -> Unit,
    )

    private var revision = 0L
    private var token: Token? = null
    val active get() = token != null

    fun begin(player: ExoPlayer?, songKey: String?, pending: Boolean, cancel: () -> Unit): Token? {
        if (token != null || pending || player?.playbackState == Player.STATE_BUFFERING ||
            player?.let { it.playWhenReady && !it.isPlaying } == true) return null
        return Token(++revision, player, songKey, player?.currentMediaItem?.mediaId,
            player?.isPlaying == true, cancel).also { token = it }
    }

    fun invalidate() {
        revision++
        val old = token
        token = null
        old?.cancel?.invoke()
    }

    fun end(captured: Token, player: ExoPlayer?, songKey: String?, restore: Boolean): Boolean {
        if (token !== captured) return false
        token = null
        return restore && captured.wasPlaying && revision == captured.revision &&
            player != null && captured.player === player && captured.songKey == songKey &&
            captured.mediaId == player.currentMediaItem?.mediaId && player.playbackState == Player.STATE_READY &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
    }
}
