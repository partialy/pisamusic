package cn.partialy.pm.bluetoothlyric

import androidx.media3.common.MediaMetadata

internal object BluetoothLyricMetadataMapper {
    fun output(id: String, frame: BluetoothLyricFrame, config: BluetoothLyricConfig, songName: String, artist: String): BluetoothLyricOutput? {
        val text = frame.line ?: return null
        return when (config.displayMode) {
            DisplayMode.TITLE -> BluetoothLyricOutput(id, text, listOf(songName, artist).filter { it.isNotBlank() }.joinToString(" · "))
            DisplayMode.ARTIST -> BluetoothLyricOutput(id, null, text)
            DisplayMode.DUAL -> BluetoothLyricOutput(id, text, (if (config.dualLineMode == DualLineMode.TRANSLATION) frame.translation else null) ?: frame.next ?: artist)
        }
    }

    fun apply(original: MediaMetadata, output: BluetoothLyricOutput): MediaMetadata =
        original.buildUpon().apply {
            output.title?.let { setTitle(it); setDisplayTitle(it) }
            output.artist?.let { setArtist(it) }
        }.build()
}
