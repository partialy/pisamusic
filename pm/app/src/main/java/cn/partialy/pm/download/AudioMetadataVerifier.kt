package cn.partialy.pm.download

import android.media.MediaExtractor
import android.media.MediaFormat
import cn.partialy.pm.utils.AudioMetadataEmbedder
import cn.partialy.pm.utils.AudioQualityTag
import cn.partialy.pm.utils.AudioSourceTag
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.flac.FlacTag
import java.io.File
import java.util.Locale

data class AudioInspectionResult(
    val readable: Boolean,
    val verifiedBy: String,
    val sniffed: SniffedAudioContainer,
    val jaudiotaggerError: String? = null,
    val extractorError: String? = null,
    val failureReason: String? = null,
)

object AudioMetadataVerifier {
    private val EXTRACTOR_FALLBACK_EXTENSIONS =
        AudioContainerSniffer.SUPPORTED_AUDIO_EXTENSIONS + "mp4"

    init {
        TagOptionSingleton.getInstance().isAndroid = true
    }

    @JvmStatic
    fun isReadable(file: File): Boolean = inspect(file).readable

    fun inspect(file: File): AudioInspectionResult {
        if (!file.isFile || file.length() == 0L) {
            return AudioInspectionResult(
                readable = false,
                verifiedBy = "none",
                sniffed = SniffedAudioContainer(null, false, "", if (file.isFile) file.length() else 0L),
                failureReason = "empty_or_missing",
            )
        }
        val sniffed = AudioContainerSniffer.sniff(file)
        if (sniffed.isNonAudioPayload) {
            return AudioInspectionResult(
                readable = false,
                verifiedBy = "none",
                sniffed = sniffed,
                failureReason = "non_audio_payload",
            )
        }

        var jaudiotaggerError: String? = null
        val tagReadable = try {
            AudioFileIO.read(file).audioHeader != null
        } catch (t: Throwable) {
            jaudiotaggerError = formatError(t)
            false
        }
        if (tagReadable) {
            return AudioInspectionResult(
                readable = true,
                verifiedBy = "jaudiotagger",
                sniffed = sniffed,
            )
        }

        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in EXTRACTOR_FALLBACK_EXTENSIONS) {
            return AudioInspectionResult(
                readable = false,
                verifiedBy = "none",
                sniffed = sniffed,
                jaudiotaggerError = jaudiotaggerError ?: "null_audio_header",
                failureReason = "unsupported_extension",
            )
        }

        // 标签库无法识别部分容器或非标准头时，回退 MediaExtractor 校验存在可读音轨。
        var extractorError: String? = null
        val extractorReadable = try {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
                if (track == null) {
                    extractorError = "no_audio_track(tracks=${extractor.trackCount})"
                    false
                } else {
                    extractor.selectTrack(track)
                    if (extractor.sampleSize > 0) {
                        true
                    } else {
                        extractorError = "empty_audio_sample"
                        false
                    }
                }
            } finally {
                runCatching { extractor.release() }
            }
        } catch (t: Throwable) {
            extractorError = formatError(t)
            false
        }

        return if (extractorReadable) {
            AudioInspectionResult(
                readable = true,
                verifiedBy = "media_extractor",
                sniffed = sniffed,
                jaudiotaggerError = jaudiotaggerError,
            )
        } else {
            AudioInspectionResult(
                readable = false,
                verifiedBy = "none",
                sniffed = sniffed,
                jaudiotaggerError = jaudiotaggerError ?: "null_audio_header",
                extractorError = extractorError,
                failureReason = "unreadable_audio",
            )
        }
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
        expectedQualityInfo: String? = null,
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
        val expectedQuality = AudioQualityTag.normalize(AudioMetadataEmbedder.sanitizeText(expectedQualityInfo))
        file.length() > 0 && audio.audioHeader != null &&
            check(FieldKey.TITLE, title) &&
            check(FieldKey.ARTIST, artist) &&
            check(FieldKey.ALBUM, album) &&
            check(FieldKey.LYRICS, lyric) &&
            (!expectedCover || hasValidArtwork(tag)) &&
            (expectedSource.isEmpty() || AudioSourceTag.read(tag) == expectedSource) &&
            (expectedQuality == null || AudioQualityTag.read(tag) == expectedQuality)
    }.getOrDefault(false)

    private fun hasValidArtwork(tag: Tag?): Boolean {
        if (tag == null) return false
        if (runCatching { tag.firstArtwork?.binaryData?.isNotEmpty() == true }.getOrDefault(false)) {
            return true
        }
        val flacTag = tag as? FlacTag ?: return false
        return runCatching { flacTag.images.any { it.imageData?.isNotEmpty() == true } }.getOrDefault(false)
    }

    private fun formatError(t: Throwable): String {
        val name = t::class.java.simpleName.ifBlank { "Throwable" }
        val msg = t.message?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.take(120).orEmpty()
        return if (msg.isEmpty()) name else "$name: $msg"
    }
}
