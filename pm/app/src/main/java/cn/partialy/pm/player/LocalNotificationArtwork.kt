package cn.partialy.pm.player

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

internal object LocalNotificationArtwork {
    /** Never replace audio configuration or an identical artwork. */
    fun replace(item: MediaItem, bytes: ByteArray?): MediaItem? {
        val current = item.mediaMetadata
        val same = if (bytes == null) current.artworkData == null else current.artworkData?.contentEquals(bytes) == true
        if (same && current.artworkUri == null) return null
        val metadata = current.buildUpon().setArtworkUri(null)
            .setArtworkData(bytes, if (bytes == null) null else MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
        return item.buildUpon().setMediaMetadata(metadata).build()
    }
}
