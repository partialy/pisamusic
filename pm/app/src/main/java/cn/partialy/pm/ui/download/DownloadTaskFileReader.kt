package cn.partialy.pm.ui.download

import android.content.Context
import android.net.Uri
import cn.partialy.pm.R
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadArtifactStat
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.LocalAudioMetadata
import cn.partialy.pm.utils.LocalAudioMetadataReader
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import java.io.File

/** File probe is read-only; a permission error is not evidence of a missing file. */
data class DownloadTaskFileInfo(
    val song: SongInfo,
    val readable: Boolean,
    val exists: Boolean,
    val sizeBytes: Long?,
    val durationMs: Long?,
    val error: String?,
    val availability: DownloadArtifactAvailability = DownloadArtifactAvailability.UNKNOWN,
    val metadata: LocalAudioMetadata? = null,
    val displayName: String? = null,
)

object DownloadTaskFileReader {
    suspend fun read(context: Context, task: DownloadTask): DownloadTaskFileInfo = withContext(Dispatchers.IO) {
        readBlocking(context, task)
    }

    /** Caller must run on IO. Staging files are never exposed as local songs. */
    fun readBlocking(context: Context, task: DownloadTask, withCover: Boolean = true): DownloadTaskFileInfo {
        val info = readOriginal(context, task, withCover)
        return info.copy(song = task.localDisplaySong(info.song))
    }

    internal fun readOriginal(context: Context, task: DownloadTask, withCover: Boolean): DownloadTaskFileInfo {
        val reference = task.finalReference
        val fallback = recordedSong(task)
        val historicalSize = task.totalBytes.takeIf { it > 0 }
        if (reference.isNullOrBlank()) {
            return DownloadTaskFileInfo(fallback, false, false, historicalSize, null,
                if (task.status == DownloadTaskStatus.COMPLETED) context.getString(R.string.download_details_file_unknown) else null)
        }
        val recordedStat = cn.partialy.pm.download.task.DownloadTaskAvailability.stat(context, task)
        return readReference(context, fallback, task.fileName, historicalSize, recordedStat, withCover)
    }

    internal fun recordedSong(task: DownloadTask) = SongInfo(
        id = task.finalReference.orEmpty(), type = SongType.LOCAL,
        name = task.title, artist = task.artist,
        coverUrl = SongCoverUrl.getRemoteCover(task.source.name.lowercase(), task.coverUrl, SongCoverUrl.SIZE_SMALL),
        album = task.album, durationMs = task.durationMs,
    )

    fun readScanned(context: Context, reference: String, name: String): SongInfo? {
        val parts = name.substringBeforeLast('.').split(" - ", limit = 2)
        val fallback = SongInfo(id = reference, type = SongType.LOCAL,
            name = parts.last(), artist = if (parts.size == 2) parts.first() else "",
            coverUrl = "", album = context.getString(R.string.download_unknown_album))
        return readReference(context, fallback, name, null).takeIf { it.readable }?.song
    }

    fun availability(context: Context, task: DownloadTask): DownloadArtifactAvailability =
        cn.partialy.pm.download.task.DownloadTaskAvailability.stat(context, task).availability

    private fun readReference(
        context: Context,
        fallback: SongInfo,
        displayName: String?,
        historicalSize: Long?,
        recordedStat: DownloadArtifactStat? = null,
        withCover: Boolean = true,
    ): DownloadTaskFileInfo {
        val reference = fallback.id
        fun unavailable(stat: DownloadArtifactStat): DownloadTaskFileInfo {
            val message = when (stat.availability) {
                DownloadArtifactAvailability.MISSING -> R.string.download_details_file_missing
                DownloadArtifactAvailability.PERMISSION_REQUIRED -> R.string.download_details_file_permission
                DownloadArtifactAvailability.VOLUME_UNAVAILABLE -> R.string.download_details_volume_unavailable
                DownloadArtifactAvailability.UNREADABLE -> R.string.download_details_file_unreadable
                else -> R.string.download_details_file_unknown
            }
            return DownloadTaskFileInfo(fallback, false, stat.availability == DownloadArtifactAvailability.UNREADABLE,
                stat.size ?: historicalSize, null, context.getString(message), stat.availability)
        }
        fun read(): DownloadTaskFileInfo {
            val stat = recordedStat ?: DownloadReadAccess.stat(context, reference)
            if (stat.availability != DownloadArtifactAvailability.AVAILABLE) return unavailable(stat)
            return try {
                val metadata: LocalAudioMetadata
                val cover: ByteArray?
                if (DownloadReadAccess.isContent(reference)) {
                    val uri = Uri.parse(reference)
                    val resolvedName = stat.displayName ?: displayName
                    metadata = LocalAudioMetadataReader.read(context, uri, resolvedName)
                    check(metadata.durationSeconds != null)
                    cover = if (withCover) AudioEmbeddedArtReader.readEmbeddedCoverBytes(context, uri, resolvedName) else null
                } else {
                    val file = File(reference)
                    val audio = runCatching { AudioFileIO.read(file) }.getOrNull()
                    metadata = LocalAudioMetadataReader.read(context, file)
                    check(audio?.audioHeader != null || metadata.durationSeconds != null)
                    cover = if (withCover) AudioEmbeddedArtReader.readEmbeddedCoverBytesWithTag(context, file, audio?.tag) else null
                }
                val seconds = metadata.durationSeconds
                val song = fallback.copy(name = metadata.title ?: fallback.name,
                    artist = metadata.artist ?: fallback.artist, album = metadata.album ?: fallback.album,
                    embeddedCoverArt = cover, duration = seconds, durationMs = metadata.durationMs ?: fallback.durationMs)
                DownloadTaskFileInfo(song, true, true, stat.size ?: historicalSize, song.durationMs, null,
                    DownloadArtifactAvailability.AVAILABLE, metadata, stat.displayName)
            } catch (_: Exception) {
                unavailable(stat.copy(availability = DownloadArtifactAvailability.UNREADABLE))
            }
        }
        return try {
            val lease = cn.partialy.pm.download.storage.DownloadReferenceLeases.read(context, reference)
                ?: return unavailable(DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN))
            lease.use {
                if (cn.partialy.pm.download.task.UriRepairJournal.hasUnresolved(context, reference)) {
                    return DownloadTaskFileInfo(fallback, false, true, historicalSize, null,
                        "文件存在待恢复的修复事务", DownloadArtifactAvailability.UNREADABLE)
                }
                if (DownloadReadAccess.isContent(reference)) read()
                else DownloadFileLocks.withFile(File(reference), ::read)
            }
        } catch (_: Exception) {
            unavailable(DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN))
        }
    }
}
