package cn.partialy.pm.localmedia

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.partialy.pm.player.LocalNotificationArtwork
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalNotificationArtworkTest {
    private val original = MediaItem.Builder().setMediaId("LOCAL_song")
        .setUri("file:///music/song.flac")
        .setMediaMetadata(MediaMetadata.Builder().setTitle("歌名").setArtist("歌手").build())
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(100).build())
        .build()

    @Test fun updateOnlyArtworkAndPreservePlaybackConfiguration() {
        val bytes = byteArrayOf(1, 2, 3)
        val updated = requireNotNull(LocalNotificationArtwork.replace(original, bytes))
        assertEquals(original.mediaId, updated.mediaId)
        assertEquals(original.localConfiguration, updated.localConfiguration)
        assertEquals(original.clippingConfiguration, updated.clippingConfiguration)
        assertEquals(original.mediaMetadata.title, updated.mediaMetadata.title)
        assertEquals(original.mediaMetadata.artist, updated.mediaMetadata.artist)
        assertArrayEquals(bytes, updated.mediaMetadata.artworkData)
        assertNull(LocalNotificationArtwork.replace(updated, bytes.copyOf()))
        val cleared = requireNotNull(LocalNotificationArtwork.replace(updated, null))
        assertNull(cleared.mediaMetadata.artworkData)
        assertEquals(original.localConfiguration, cleared.localConfiguration)
        assertNull(LocalNotificationArtwork.replace(cleared,null))
    }
}
