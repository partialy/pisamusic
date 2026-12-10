package cn.partialy.pm.player

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class BluetoothLyricSessionPlayerTest {
    @Test fun proxyDoesNotMutateRealMediaItemsOrPlaybackControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val player = ExoPlayer.Builder(instrumentation.targetContext).build()
            try {
                fun item(id: String, title: String) = MediaItem.Builder().setMediaId(id)
                    .setUri("https://example.invalid/" + id)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist("原歌手").setAlbumTitle("原专辑").build())
                    .build()
                player.setMediaItems(listOf(item("a", "歌曲 A"), item("b", "歌曲 B")))
                var plays = 0
                var pauses = 0
                val proxy = BluetoothLyricSessionPlayer(PlaybackIntentForwardingPlayer(player, { plays++ }, { pauses++ }))
                var metadataChanges = 0
                var transitions = 0
                proxy.addListener(object : Player.Listener {
                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { metadataChanges++ }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { transitions++ }
                })
                val timeline = player.currentTimeline
                val position = player.currentPosition
                assertTrue(proxy.updateOutput(BluetoothLyricOutput("a", "歌词 A", "歌词 B")))
                assertEquals("歌词 A", proxy.mediaMetadata.title.toString())
                assertEquals("歌词 B", proxy.mediaMetadata.artist.toString())
                assertEquals("原专辑", proxy.mediaMetadata.albumTitle.toString())
                assertEquals("歌曲 A", player.mediaMetadata.title.toString())
                assertEquals("歌曲 A", player.getMediaItemAt(0).mediaMetadata.title.toString())
                assertEquals(2, player.mediaItemCount)
                assertEquals(timeline, player.currentTimeline)
                assertEquals(position, player.currentPosition)
                assertEquals(0, transitions)
                assertTrue(metadataChanges > 0)
                assertTrue(proxy.updateOutput(null))
                assertEquals("歌曲 A", proxy.mediaMetadata.title.toString())
                assertFalse(proxy.updateOutput(BluetoothLyricOutput("b", "错误歌曲", null)))
                assertEquals("歌曲 A", proxy.mediaMetadata.title.toString())
                proxy.play()
                assertTrue(player.playWhenReady)
                assertEquals(1, plays)
                proxy.pause()
                assertFalse(player.playWhenReady)
                assertEquals(1, pauses)
                proxy.setPlaybackSpeed(1.5f)
                assertEquals(1f, player.playbackParameters.speed, 0.001f)
            } finally {
                player.release()
            }
        }
    }
}
