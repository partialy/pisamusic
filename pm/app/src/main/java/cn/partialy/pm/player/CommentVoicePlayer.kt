package cn.partialy.pm.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import cn.partialy.pm.network.comment.CommentMedia
import cn.partialy.pm.network.comment.SongComment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class CommentVoiceState { IDLE, LOADING, PLAYING, PAUSED, ERROR }

/** Page-owned secondary player; the shared engine owns the main-song takeover token. */
@UnstableApi
class CommentVoicePlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val music: MusicController,
    private val inRoom: () -> Boolean,
    private val onState: () -> Unit,
    private val onBlocked: (String) -> Unit,
) {
    private var generation = 0L
    private var currentId: String? = null
    private var state = CommentVoiceState.IDLE
    private var token: CommentVoiceTakeover.Token? = null
    private var player: ExoPlayer? = null
    private var loadJob: Job? = null
    private var timeout: Job? = null
    private var released = false
    private var requestedPlay = false

    fun stateFor(comment: SongComment) = if (comment.id == currentId) state else CommentVoiceState.IDLE

    fun toggle(comment: SongComment) {
        if (released) return
        val url = comment.audioUrl ?: return
        if (inRoom()) {
            onBlocked("一起听期间暂不支持播放语音评论")
            return
        }
        if (currentId == comment.id) when (state) {
            CommentVoiceState.LOADING -> { stop(); return }
            CommentVoiceState.PLAYING -> {
                requestedPlay = false
                player?.pause()
                update(CommentVoiceState.PAUSED)
                return
            }
            CommentVoiceState.PAUSED -> { requestStart(generation); return }
            else -> Unit
        }
        if (token == null) {
            token = music.beginVoiceTakeover { finish(false) }
            if (token == null) {
                onBlocked("歌曲加载中或音频暂不可用，请稍后再试")
                return
            }
        }
        clearMedia()
        currentId = comment.id
        update(CommentVoiceState.LOADING)
        val g = generation
        startTimeout(g)
        loadJob = scope.launch {
            try {
                val bytes = CommentMedia.loadVoice(url)
                if (g != generation || token == null || released) return@launch
                val next = ExoPlayer.Builder(context.applicationContext).build()
                player = next
                next.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
                next.setHandleAudioBecomingNoisy(true)
                next.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (g != generation || player !== next) return
                        if (isPlaying) {
                            if (!requestedPlay) { next.pause(); return }
                            timeout?.cancel()
                            timeout = null
                            update(CommentVoiceState.PLAYING)
                        }
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (g == generation && player === next && playbackState == Player.STATE_ENDED) stop()
                    }
                    override fun onPlayerError(error: PlaybackException) { fail(g) }
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (g == generation && !playWhenReady &&
                            (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) finish(false)
                    }
                    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                        if (g == generation && playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) finish(false)
                    }
                })
                val source = ProgressiveMediaSource.Factory(DataSource.Factory { ByteArrayDataSource(bytes) })
                    .createMediaSource(MediaItem.Builder().setUri("memory://comment-voice.m4a").setMimeType(MimeTypes.AUDIO_MP4).build())
                next.setMediaSource(source)
                next.prepare()
                requestStart(g)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                fail(g)
            }
        }
    }

    private fun requestStart(g: Long) {
        val next = player ?: return
        if (g != generation) return
        requestedPlay = true
        update(CommentVoiceState.LOADING)
        startTimeout(g)
        try { next.play() } catch (_: Exception) { fail(g) }
    }

    private fun startTimeout(g: Long) {
        timeout?.cancel()
        timeout = scope.launch { delay(15_000); fail(g) }
    }

    private fun fail(g: Long) {
        if (g == generation) finish(true, error = true)
    }

    private fun update(value: CommentVoiceState) {
        state = value
        onState()
    }

    private fun clearMedia() {
        generation++
        requestedPlay = false
        loadJob?.cancel()
        loadJob = null
        timeout?.cancel()
        timeout = null
        val old = player
        player = null
        old?.release()
    }

    private fun finish(restore: Boolean, error: Boolean = false) {
        clearMedia()
        val captured = token
        token = null
        if (captured != null) music.endVoiceTakeover(captured, restore && !inRoom())
        if (!error) currentId = null
        update(if (error) CommentVoiceState.ERROR else CommentVoiceState.IDLE)
    }

    fun stop(restore: Boolean = true) { finish(restore) }
    fun release(restore: Boolean = true) {
        if (released) return
        released = true
        finish(restore)
    }
}
