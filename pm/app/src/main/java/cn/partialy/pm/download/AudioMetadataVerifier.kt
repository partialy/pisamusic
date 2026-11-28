package cn.partialy.pm.download

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import cn.partialy.pm.utils.AudioSourceTag
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey

object AudioMetadataVerifier {
    @JvmStatic
    fun isReadable(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        if (runCatching { AudioFileIO.read(file).audioHeader != null }.getOrDefault(false)) return true
        if (file.extension.lowercase() !in setOf("aac", "opus", "m4a")) return false
        // 标签库无法识别部分音频容器时，仍要求存在可读音轨。
        return runCatching {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return@runCatching false
                extractor.selectTrack(track)
                extractor.sampleSize > 0
            } finally {
                extractor.release()
            }
        }.getOrDefault(false)
    }

    @JvmStatic
    @JvmOverloads
    fun verify(
        file: File,
        title: String?,
        artist: String?,
        album: String?,
        lyric: String?,
        expectedCover: Boolean,
        expectedSourceInfo: String? = null,
    ): Boolean = runCatching {
        val audio = AudioFileIO.read(file)
        val tag = audio.tag
        fun check(key: FieldKey, expected: String?): Boolean =
            expected.isNullOrBlank() || tag?.getFirst(key)?.trim() == expected.trim()
        file.length() > 0 && audio.audioHeader != null &&
            check(FieldKey.TITLE, title) &&
            check(FieldKey.ARTIST, artist) &&
            check(FieldKey.ALBUM, album) &&
            check(FieldKey.LYRICS, lyric) &&
            (!expectedCover || tag?.firstArtwork != null) &&
            (expectedSourceInfo.isNullOrBlank() || AudioSourceTag.read(tag) == expectedSourceInfo)
    }.getOrDefault(false)
}
