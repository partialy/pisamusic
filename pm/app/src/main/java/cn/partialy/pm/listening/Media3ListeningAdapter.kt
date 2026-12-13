package cn.partialy.pm.listening

import androidx.media3.common.Player
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton
import java.security.MessageDigest

data class PlaybackObservation(
    val track: ListeningTrack?,
    val isPlaying: Boolean,
    val terminalReason: String?,
)

@Singleton
class Media3ListeningAdapter @Inject constructor(
    private val musicController: MusicController,
) {
    val observations: Flow<PlaybackObservation> = combine(
        musicController.currentSong,
        musicController.isPlaying,
        musicController.playbackState,
    ) { song, playing, state ->
        val track = song?.takeUnless { it.type.isPlaybackTrial }?.toListeningTrack()
        PlaybackObservation(track, playing, if (state == Player.STATE_ENDED) "natural_end" else null)
    }.distinctUntilChanged()

    private fun SongInfo.toListeningTrack(): ListeningTrack = ListeningTrack(
        source = type.toCanonicalSource(),
        songId = if (type == SongType.LOCAL) opaqueLocalId(id) else id,
        title = name,
        artist = artist,
        album = album,
        coverUrl = normalizeListeningCover(type.toCanonicalSource(), SongCoverUrl.getSongCover(this, SongCoverUrl.SIZE_MEDIUM)),
        trackDurationMs = durationMs?.takeIf { it > 0 } ?: duration?.toLong()?.takeIf { it > 0 }?.let { it * 1000L },
    )

    private fun opaqueLocalId(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return "local-" + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
