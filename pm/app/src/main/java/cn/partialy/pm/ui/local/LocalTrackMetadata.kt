package cn.partialy.pm.ui.local

import android.content.Context
import android.content.ContentValues
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File
import javax.inject.Inject

enum class LocalAudioGrade(val label: String, val color: Int) {
    MP3("MP3", R.color.pm_local_badge_mp3),
    FLAC("FLAC", R.color.pm_local_badge_flac),
    HI_RES("Hi-Res", R.color.pm_local_badge_hires),
    BIT_32("32bit", R.color.pm_local_badge_32bit),
}

data class LocalTrackBadges(
    val grade: LocalAudioGrade?,
    val hasLyrics: Boolean,
    val readable: Boolean,
)

class LocalTrackMetadata @Inject constructor(@ApplicationContext private val context: Context) {
    data class Profile(val grade: LocalAudioGrade?, val readable: Boolean)
    private val db = LocalMusicDbOpenHelper.shared(context)
    private data class Fingerprint(val size: Long, val modified: Long)
    private data class AudioHead(val grade: LocalAudioGrade?, val cached: Boolean = false)

    fun read(track: LocalLibraryTrack): Profile {
        val fingerprint = readFingerprint(track.reference)
        val audioHead = runCatching {
            DownloadReadAccess.openInput(context, track.reference).use { input ->
                fingerprint?.let { readCached(track.reference, it) }?.let { return@use it }
                val bytes = ByteArray(4)
                val buffer = DataInputStream(BufferedInputStream(input))
                val grade = if (buffer.fill(bytes)) {
                    when (bytes.decodeToString()) {
                        "fLaC" -> readFlac(buffer)
                        "RIFF" -> readPcmWave(buffer)
                        else -> null
                    }
                } else null
                AudioHead(grade)
            }
        }
        if (audioHead.isFailure) return Profile(null, false)
        val head = audioHead.getOrThrow()
        if (head.cached) return Profile(head.grade, true)
        val grade = head.grade ?: when (readAudioMime(track.reference)) {
            "audio/mpeg" -> LocalAudioGrade.MP3
            "audio/flac" -> LocalAudioGrade.FLAC
            else -> null
        }
        fingerprint?.let { stamp ->
            runCatching {
                db.writableDatabase.insertWithOnConflict("local_music_audio_profiles", null, ContentValues().apply {
                    put("reference", track.reference)
                    put("size", stamp.size)
                    put("modified", stamp.modified)
                    put("grade", grade?.name.orEmpty())
                }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        return Profile(grade, true)
    }

    private fun readCached(reference: String, fingerprint: Fingerprint): AudioHead? = runCatching {
        db.readableDatabase.rawQuery(
            "SELECT grade FROM local_music_audio_profiles WHERE reference = ? AND size = ? AND modified = ?",
            arrayOf(reference, fingerprint.size.toString(), fingerprint.modified.toString()),
        ).use {
            if (it.moveToFirst()) AudioHead(LocalAudioGrade.entries.firstOrNull { grade -> grade.name == it.getString(0) }, true)
            else null
        }
    }.getOrNull()

    private fun readFingerprint(reference: String): Fingerprint? = runCatching {
        if (!DownloadReadAccess.isContent(reference)) {
            val file = File(reference)
            return@runCatching file.takeIf { it.isAbsolute && it.isFile }
                ?.let { Fingerprint(it.length(), it.lastModified()) }?.takeIf { it.modified > 0 }
        }
        val uri = Uri.parse(reference)
        val columns = when {
            DocumentsContract.isDocumentUri(context, uri) -> arrayOf(
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            uri.authority == MediaStore.AUTHORITY -> arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
            else -> return@runCatching null
        }
        context.contentResolver.query(uri, columns, null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0) && it.getLong(1) > 0L) Fingerprint(it.getLong(0), it.getLong(1))
            else null
        }
    }.getOrNull()

    private fun readAudioMime(reference: String): String? {
        val extractor = MediaExtractor()
        return try {
            if (DownloadReadAccess.isContent(reference)) extractor.setDataSource(context, Uri.parse(reference), null)
            else extractor.setDataSource(reference)
            (0 until extractor.trackCount).firstNotNullOfOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.takeIf { mime -> mime.startsWith("audio/") }
            }
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    private fun readFlac(input: DataInputStream): LocalAudioGrade? {
        val header = ByteArray(22)
        if (!input.fill(header) || (header[0].toInt() and 0x7f) != 0 ||
            header[1].toInt() != 0 || header[2].toInt() != 0 || header[3].toInt() != 34
        ) return null
        // STREAMINFO 的采样率与位深属于源文件，和解码器输出格式无关。
        val byte = { index: Int -> header[index].toInt() and 0xff }
        val rate = (byte(14) shl 12) or (byte(15) shl 4) or (byte(16) shr 4)
        val bits = (((byte(16) and 1) shl 4) or (byte(17) shr 4)) + 1
        if (rate == 0 || bits < 4) return null
        return losslessGrade(bits, rate) ?: LocalAudioGrade.FLAC
    }

    private fun readPcmWave(input: DataInputStream): LocalAudioGrade? {
        val start = ByteArray(8)
        if (!input.fill(start) || start.decodeToString(4, 8) != "WAVE") return null
        var remaining = 65_520
        val chunk = ByteArray(8)
        while (remaining >= chunk.size && input.fill(chunk)) {
            remaining -= chunk.size
            val size = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
            if (size < 0 || size > remaining) return null
            if (chunk.decodeToString(0, 4) == "fmt " && size >= 16) {
                val fmt = ByteArray(16)
                if (!input.fill(fmt)) return null
                val fields = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                if (fields.getShort(0).toInt() != 1) return null
                return losslessGrade(fields.getShort(14).toInt(), fields.getInt(4))
            }
            val paddedSize = size + (size and 1)
            if (paddedSize > remaining || input.skip(paddedSize.toLong()) != paddedSize.toLong()) return null
            remaining -= paddedSize
        }
        return null
    }

    private fun DataInputStream.fill(bytes: ByteArray): Boolean = try {
        readFully(bytes)
        true
    } catch (_: EOFException) {
        false
    }

    private fun losslessGrade(bits: Int, rate: Int): LocalAudioGrade? = when {
        bits == 32 && rate > 0 -> LocalAudioGrade.BIT_32
        bits in 24..31 && rate >= 48_000 -> LocalAudioGrade.HI_RES
        else -> null
    }
}
