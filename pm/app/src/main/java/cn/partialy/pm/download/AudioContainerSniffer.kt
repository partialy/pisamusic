package cn.partialy.pm.download

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

data class SniffedAudioContainer(
    val extension: String?,
    val isNonAudioPayload: Boolean,
    val headHex: String,
    val fileSize: Long,
)

/**
 * 纯 JVM 音频容器魔数与载荷嗅探器：
 * 用于识别真实容器类型、拦截 HTML/JSON/XML 等非音频错误页，并为日志提供脱敏文件头摘要。
 */
object AudioContainerSniffer {
    val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "aiff", "nac",
    )

    val CORRECTABLE_AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "flac", "m4a", "ogg", "opus", "wav", "aiff", "aac", "wma", "ape",
    )

    private val NON_AUDIO_MEDIA_TYPES = setOf(
        "application/json",
        "application/problem+json",
        "application/xml",
        "application/xhtml+xml",
        "application/javascript",
        "application/x-javascript",
    )

    private val ASF_GUID = byteArrayOf(
        0x30, 0x26, 0xB2.toByte(), 0x75, 0x8E.toByte(), 0x66, 0xCF.toByte(), 0x11,
        0xA6.toByte(), 0xD9.toByte(), 0x00, 0xAA.toByte(), 0x00, 0x62, 0xCE.toByte(), 0x6C,
    )

    private val MPEG1_L1_KBPS = intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448, 0)
    private val MPEG1_L2_KBPS = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 0)
    private val MPEG1_L3_KBPS = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val MPEG2_L1_KBPS = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256, 0)
    private val MPEG2_L23_KBPS = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)

    private val MPEG1_RATES = intArrayOf(44100, 48000, 32000)
    private val MPEG2_RATES = intArrayOf(22050, 24000, 16000)
    private val MPEG25_RATES = intArrayOf(11025, 12000, 8000)

    fun isNonAudioContentType(contentType: String?): Boolean {
        val mediaType = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() } ?: return false
        return mediaType.startsWith("text/") ||
            mediaType.startsWith("image/") ||
            mediaType in NON_AUDIO_MEDIA_TYPES
    }

    fun sniff(file: File): SniffedAudioContainer {
        if (!file.isFile) {
            return SniffedAudioContainer(null, false, "", 0L)
        }
        val fileSize = file.length()
        if (fileSize <= 0L) {
            return SniffedAudioContainer(null, false, "", 0L)
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val headLen = minOf(fileSize, 4096L).toInt()
                val buf = ByteArray(headLen)
                val read = raf.read(buf).coerceAtLeast(0)
                val head = if (read == buf.size) buf else buf.copyOf(read)
                sniffCore(head, fileSize) { offset, len ->
                    if (offset < 0L || offset >= fileSize || len <= 0) null
                    else {
                        val avail = minOf(len.toLong(), fileSize - offset).toInt()
                        val slice = ByteArray(avail)
                        raf.seek(offset)
                        val count = raf.read(slice)
                        if (count <= 0) null else if (count == slice.size) slice else slice.copyOf(count)
                    }
                }
            }
        }.getOrElse {
            SniffedAudioContainer(null, false, "", fileSize)
        }
    }

    internal fun sniffBytes(bytes: ByteArray, totalSize: Long = bytes.size.toLong()): SniffedAudioContainer {
        if (bytes.isEmpty() || totalSize <= 0L) {
            return SniffedAudioContainer(null, false, "", maxOf(0L, totalSize))
        }
        return sniffCore(bytes, totalSize) { offset, len ->
            if (offset < 0L || offset >= bytes.size.toLong() || len <= 0) null
            else {
                val start = offset.toInt()
                val end = minOf(bytes.size, start + len)
                bytes.copyOfRange(start, end)
            }
        }
    }

    private fun sniffCore(
        head: ByteArray,
        fileSize: Long,
        peekAt: (offset: Long, length: Int) -> ByteArray?,
    ): SniffedAudioContainer {
        val headHex = toHex(head, minOf(12, head.size))
        if (looksLikeNonAudioText(head)) {
            return SniffedAudioContainer(null, true, headHex, fileSize)
        }
        val detected = detectContainer(head, fileSize, peekAt)
        return SniffedAudioContainer(detected, false, headHex, fileSize)
    }

    private fun detectContainer(
        head: ByteArray,
        fileSize: Long,
        peekAt: (offset: Long, length: Int) -> ByteArray?,
    ): String? {
        if (matchesAscii(head, 0, "fLaC")) return "flac"
        if (head.size >= 12 && matchesAscii(head, 4, "ftyp")) return "m4a"
        if (matchesAscii(head, 0, "OggS")) {
            return if (head.size >= 36 && matchesAscii(head, 28, "OpusHead")) "opus" else "ogg"
        }
        if (head.size >= 12 && matchesAscii(head, 0, "RIFF") && matchesAscii(head, 8, "WAVE")) return "wav"
        if (head.size >= 12 && matchesAscii(head, 0, "FORM") &&
            (matchesAscii(head, 8, "AIFF") || matchesAscii(head, 8, "AIFC"))
        ) return "aiff"
        if (head.size >= ASF_GUID.size && ASF_GUID.indices.all { head[it] == ASF_GUID[it] }) return "wma"
        if (matchesAscii(head, 0, "MAC ")) return "ape"

        if (head.size >= 10 && matchesAscii(head, 0, "ID3") &&
            (head[3].toInt() and 0xFF) < 0xFF && (head[4].toInt() and 0xFF) < 0xFF &&
            (6..9).all { (head[it].toInt() and 0x80) == 0 }
        ) {
            val tagBodySize = ((head[6].toInt() and 0x7F) shl 21) or
                ((head[7].toInt() and 0x7F) shl 14) or
                ((head[8].toInt() and 0x7F) shl 7) or
                (head[9].toInt() and 0x7F)
            val footer = if ((head[5].toInt() and 0x10) != 0) 10L else 0L
            val payloadOffset = 10L + tagBodySize.toLong() + footer
            val afterTag = if (payloadOffset in 10L until head.size.toLong()) {
                head.copyOfRange(payloadOffset.toInt(), minOf(head.size, payloadOffset.toInt() + 16))
            } else {
                peekAt(payloadOffset, 16)
            }
            if (afterTag != null) {
                if (matchesAscii(afterTag, 0, "fLaC")) return "flac"
                if (isAdtsHeader(afterTag)) return "aac"
            }
            return "mp3"
        }

        if (isAdtsHeader(head)) return "aac"
        if (isMpegAudioFrame(head, fileSize, peekAt)) return "mp3"
        return null
    }

    private fun isAdtsHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 7) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 != 0xFF || (b1 and 0xF6) != 0xF0) return false
        val b2 = bytes[2].toInt() and 0xFF
        val samplingFreqIndex = (b2 ushr 2) and 0x0F
        if (samplingFreqIndex == 15) return false
        val frameLength = ((bytes[3].toInt() and 0x03) shl 11) or
            ((bytes[4].toInt() and 0xFF) shl 3) or
            ((bytes[5].toInt() and 0xE0) ushr 5)
        return frameLength >= 7
    }

    private fun isMpegAudioFrame(
        head: ByteArray,
        fileSize: Long,
        peekAt: (offset: Long, length: Int) -> ByteArray?,
    ): Boolean {
        val frameSize = parseMpegFrameSize(head) ?: return false
        if (frameSize.toLong() + 4L <= fileSize) {
            val next = if (frameSize + 4 <= head.size) {
                head.copyOfRange(frameSize, frameSize + 4)
            } else {
                peekAt(frameSize.toLong(), 4)
            } ?: return false
            return parseMpegFrameSize(next) != null
        }
        val layer = (head[1].toInt() ushr 1) and 0x03
        return layer == 1
    }

    private fun parseMpegFrameSize(bytes: ByteArray): Int? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null
        val version = (b1 ushr 3) and 0x03
        val layer = (b1 ushr 1) and 0x03
        val bitrateIdx = (b2 ushr 4) and 0x0F
        val sampleRateIdx = (b2 ushr 2) and 0x03
        val padding = (b2 ushr 1) and 0x01
        if (version == 1 || layer == 0 || bitrateIdx == 0 || bitrateIdx == 15 || sampleRateIdx == 3) return null

        val sampleRate = when (version) {
            3 -> MPEG1_RATES[sampleRateIdx]
            2 -> MPEG2_RATES[sampleRateIdx]
            0 -> MPEG25_RATES[sampleRateIdx]
            else -> return null
        }
        val kbps = when {
            version == 3 && layer == 3 -> MPEG1_L1_KBPS[bitrateIdx]
            version == 3 && layer == 2 -> MPEG1_L2_KBPS[bitrateIdx]
            version == 3 && layer == 1 -> MPEG1_L3_KBPS[bitrateIdx]
            layer == 3 -> MPEG2_L1_KBPS[bitrateIdx]
            else -> MPEG2_L23_KBPS[bitrateIdx]
        }
        if (kbps <= 0) return null
        val size = when {
            layer == 3 -> ((12 * kbps * 1000) / sampleRate + padding) * 4
            version == 3 || layer == 2 -> (144 * kbps * 1000) / sampleRate + padding
            else -> (72 * kbps * 1000) / sampleRate + padding
        }
        return size.takeIf { it >= 24 }
    }

    private fun looksLikeNonAudioText(head: ByteArray): Boolean {
        var i = 0
        if (head.size >= 3 &&
            (head[0].toInt() and 0xFF) == 0xEF &&
            (head[1].toInt() and 0xFF) == 0xBB &&
            (head[2].toInt() and 0xFF) == 0xBF
        ) {
            i = 3
        }
        while (i < head.size && head[i].toInt().let { it == 0x20 || it == 0x09 || it == 0x0A || it == 0x0D }) {
            i++
        }
        if (i >= head.size) return false
        val sampleLen = minOf(head.size - i, 128)
        val prefix = String(head, i, sampleLen, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
        if (prefix.startsWith("<!doctype") ||
            prefix.startsWith("<html") ||
            prefix.startsWith("<?xml") ||
            prefix.startsWith("<error") ||
            prefix.startsWith("<head") ||
            prefix.startsWith("<body") ||
            prefix.startsWith("<script")
        ) {
            return true
        }
        val first = head[i].toInt() and 0xFF
        if (first == '{'.code || first == '['.code) {
            val checkEnd = minOf(head.size, i + 64)
            for (idx in i until checkEnd) {
                val c = head[idx].toInt() and 0xFF
                if (c == 0 || (c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0D)) return false
            }
            return true
        }
        return false
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, text: String): Boolean {
        if (offset < 0 || bytes.size < offset + text.length) return false
        for (i in text.indices) {
            if ((bytes[offset + i].toInt() and 0xFF) != text[i].code) return false
        }
        return true
    }

    private fun toHex(bytes: ByteArray, length: Int): String {
        val sb = StringBuilder(length * 2)
        for (i in 0 until length) {
            val v = bytes[i].toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4]).append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
