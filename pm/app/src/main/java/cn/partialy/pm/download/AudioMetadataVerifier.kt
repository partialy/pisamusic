package cn.partialy.pm.download

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import cn.partialy.pm.utils.AudioMetadataEmbedder
import cn.partialy.pm.utils.AudioSourceTag
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.flac.FlacTag

object AudioMetadataVerifier {
    init {
        TagOptionSingleton.getInstance().isAndroid = true
    }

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
        TagOptionSingleton.getInstance().isAndroid = true
        val audio = AudioFileIO.read(file)
        val tag = audio.tag
        fun check(key: FieldKey, expected: String?): Boolean {
            val normalizedExpected = AudioMetadataEmbedder.sanitizeText(expected)
            if (normalizedExpected.isEmpty()) return true
            return AudioMetadataEmbedder.sanitizeText(tag?.getFirst(key)) == normalizedExpected
        }
        val expectedSource = AudioMetadataEmbedder.sanitizeText(expectedSourceInfo)
        file.length() > 0 && audio.audioHeader != null &&
            check(FieldKey.TITLE, title) &&
            check(FieldKey.ARTIST, artist) &&
            check(FieldKey.ALBUM, album) &&
            check(FieldKey.LYRICS, lyric) &&
            (!expectedCover || hasValidArtwork(tag)) &&
            (expectedSource.isEmpty() || AudioSourceTag.read(tag) == expectedSource)
    }.getOrDefault(false)

    private fun hasValidArtwork(tag: Tag?): Boolean {
        if (tag == null) return false
        if (runCatching { tag.firstArtwork?.binaryData?.isNotEmpty() == true }.getOrDefault(false)) {
            return true
        }
        val flacTag = tag as? FlacTag ?: return false
        return runCatching { flacTag.images.any { it.imageData?.isNotEmpty() == true } }.getOrDefault(false)
    }
}
