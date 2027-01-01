package cn.partialy.pm.ui.songdetail

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.localmedia.LocalFileSignature
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.localmedia.OfflineSongIndex
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalAudioSpecs
import cn.partialy.pm.ui.local.LocalTrackMetadata
import cn.partialy.pm.utils.LocalAudioMetadataReader
import cn.partialy.pm.utils.LocalLibraryTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/** 本地歌曲详情的文件可用状态；未知态不推断为可用。 */
internal enum class LocalDetailStatus {
    LOADING,
    AVAILABLE,
    MISSING,
    PERMISSION_DENIED,
    UNREADABLE,
    NOT_FOUND,
}

internal data class LocalEmbeddedTags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val hasLyrics: Boolean,
    val year: String?,
    val trackNumber: String?,
    val encoder: String?,
)

/** 由当前真实 LocalLibraryTrack 与实时文件探测组装的详情快照。 */
internal data class LocalSongDetailData(
    val track: LocalLibraryTrack,
    val status: LocalDetailStatus,
    val statusChanged: Boolean = false,
    val sizeBytes: Long? = null,
    val modifiedAt: Long? = null,
    val mimeLabel: String = "",
    val folderLabel: String = "",
    val specs: LocalAudioSpecs = LocalAudioSpecs(),
    val grade: LocalAudioGrade? = null,
    val embedded: LocalEmbeddedTags? = null,
    val coverBytes: ByteArray? = null,
    val coverMatched: Boolean = false,
    val linkedSource: cn.partialy.pm.model.SongType? = null,
    val matchedLyrics: Boolean = false,
) {
    val hasLyrics: Boolean get() = matchedLyrics || track.hasLyrics == 1 || embedded?.hasLyrics == true
}

/** 仅接受绝对文件路径或 content URI；绝不把任意字符串或分享内文当本机路径。 */
internal fun isUsableLocalReference(reference: String): Boolean {
    if (reference.isBlank()) return false
    if (reference.startsWith("content://")) {
        val uri = runCatching { Uri.parse(reference) }.getOrNull() ?: return false
        return uri.scheme == "content" && !uri.path.isNullOrBlank()
    }
    if (reference.startsWith("file://")) {
        return runCatching { Uri.parse(reference).path }.getOrNull()?.let { File(it).isAbsolute } == true
    }
    return File(reference).isAbsolute
}

internal fun referenceUri(context: Context, reference: String): Uri? = when {
    reference.startsWith("content://") || reference.startsWith("file://") ->
        runCatching { Uri.parse(reference) }.getOrNull()
    File(reference).isAbsolute -> Uri.fromFile(File(reference))
    else -> null
}

internal fun resolveFileName(context: Context, track: LocalLibraryTrack): String =
    track.displayName.ifBlank { DownloadReadAccess.displayName(context, track.reference).orEmpty() }

internal fun displayReference(context: Context, reference: String): String =
    formatReadableStoragePath(context, reference)

/**
 * 将 SAF content:// URI（含百分号编码与 tree/document 重复段）或绝对路径转为简洁可读路径，
 * 例如 `Download/Pisa Music/MIKS - Head In You.flac`。
 */
internal fun formatReadableStoragePath(context: Context, reference: String): String {
    if (reference.isBlank()) return ""
    if (DownloadReadAccess.isContent(reference)) {
        val uri = runCatching { Uri.parse(reference) }.getOrNull() ?: return Uri.decode(reference)
        val rawDocId = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri)
            else null
        }.getOrNull()
        val candidate = rawDocId?.takeIf(String::isNotBlank) ?: run {
            val decoded = Uri.decode(reference)
            when {
                "/document/" in decoded -> decoded.substringAfterLast("/document/")
                "/tree/" in decoded -> decoded.substringAfterLast("/tree/")
                else -> decoded
            }
        }
        return stripStorageVolumePrefix(Uri.decode(candidate))
    }
    val rawPath = if (reference.startsWith("file://")) {
        runCatching { Uri.parse(reference).path }.getOrNull().orEmpty()
    } else reference
    return if (rawPath.isNotBlank() && File(rawPath).isAbsolute) {
        stripStorageVolumePrefix(rawPath)
    } else ""
}

internal fun stripStorageVolumePrefix(raw: String): String {
    val normalized = raw.trim().replace('\\', '/')
    if (normalized.isEmpty()) return ""
    val withoutAndroidRoot = when {
        normalized.startsWith("/storage/emulated/0/") -> normalized.removePrefix("/storage/emulated/0/")
        normalized.startsWith("/sdcard/") -> normalized.removePrefix("/sdcard/")
        normalized.startsWith("primary:", ignoreCase = true) -> normalized.substringAfter(':')
        normalized.startsWith("home:", ignoreCase = true) -> "Documents/" + normalized.substringAfter(':').trimStart('/')
        normalized.startsWith("raw:", ignoreCase = true) -> {
            val inner = normalized.substringAfter(':')
            inner.removePrefix("/storage/emulated/0/").removePrefix("/sdcard/")
        }
        else -> {
            val colonIdx = normalized.indexOf(':')
            if (colonIdx in 1..24 && !normalized.startsWith("content://") && !normalized.startsWith("file://")) {
                normalized.substring(colonIdx + 1)
            } else normalized
        }
    }
    return withoutAndroidRoot.trimStart('/')
}

internal fun statusLabel(context: Context, status: LocalDetailStatus, changed: Boolean = false): String =
    if (changed) context.getString(R.string.local_song_detail_status_changed)
    else when (status) {
        LocalDetailStatus.LOADING -> context.getString(R.string.local_song_detail_loading)
        LocalDetailStatus.AVAILABLE -> context.getString(R.string.local_song_detail_status_available)
        LocalDetailStatus.MISSING -> context.getString(R.string.local_song_detail_status_missing)
        LocalDetailStatus.PERMISSION_DENIED -> context.getString(R.string.local_song_detail_status_permission)
        LocalDetailStatus.UNREADABLE, LocalDetailStatus.NOT_FOUND -> context.getString(R.string.local_song_detail_status_unreadable)
    }

internal fun formatFileSize(context: Context, bytes: Long?): String {
    if (bytes == null || bytes < 0L) return context.getString(R.string.local_song_detail_unknown)
    val mb = bytes / (1024.0 * 1024.0)
    return when {
        mb >= 1.0 -> context.getString(R.string.local_song_detail_size_mb, mb)
        bytes >= 1024L -> context.getString(R.string.local_song_detail_size_kb, bytes / 1024.0)
        else -> context.getString(R.string.local_song_detail_size_bytes, bytes)
    }
}

internal fun formatDuration(context: Context, durationMs: Long?): String {
    val seconds = durationMs?.takeIf { it > 0L }?.div(1000L) ?: return context.getString(R.string.local_song_detail_unknown)
    return "%02d:%02d".format(Locale.ROOT, seconds / 60L, seconds % 60L)
}

internal fun formatSampleRate(context: Context, hz: Int): String =
    if (hz > 0) context.getString(R.string.local_song_detail_spec_khz, String.format(Locale.ROOT, "%.1f", hz / 1000.0))
    else context.getString(R.string.local_song_detail_unknown)

internal fun formatBitDepth(context: Context, bits: Int): String =
    if (bits > 0) context.getString(R.string.local_song_detail_spec_bit_value, bits.toString())
    else context.getString(R.string.local_song_detail_unknown)

internal fun formatBitrate(context: Context, kbps: Int): String =
    if (kbps > 0) context.getString(R.string.local_song_detail_spec_kbps, kbps.toString())
    else context.getString(R.string.local_song_detail_unknown)

internal fun formatChannels(context: Context, count: Int): String = when (count) {
    1 -> context.getString(R.string.local_song_detail_channel_mono, count)
    in 2..Int.MAX_VALUE -> context.getString(R.string.local_song_detail_channel_stereo, count)
    else -> context.getString(R.string.local_song_detail_unknown)
}

internal fun formatModified(context: Context, millis: Long?): String =
    if (millis != null && millis > 0L) context.getString(R.string.local_song_detail_modified_at, millis)
    else context.getString(R.string.local_song_detail_unknown)

/** 在 IO 线程完成真实文件探测、签名校验与已有元数据合并；任何失败都不猜测规格。 */
internal suspend fun loadLocalSongDetail(
    context: Context,
    track: LocalLibraryTrack,
): LocalSongDetailData = withContext(Dispatchers.IO) {
    val coroutine = currentCoroutineContext()
    val reference = track.reference
    val before = LocalFileSignature.reference(context, reference)
    val stat = DownloadReadAccess.stat(context, reference)
    var status = when {
        !isUsableLocalReference(reference) -> LocalDetailStatus.MISSING
        cn.partialy.pm.download.task.UriRepairJournal.hasUnresolved(context, reference) -> LocalDetailStatus.UNREADABLE
        stat.availability == DownloadArtifactAvailability.PERMISSION_REQUIRED -> LocalDetailStatus.PERMISSION_DENIED
        stat.availability == DownloadArtifactAvailability.MISSING -> LocalDetailStatus.MISSING
        stat.availability != DownloadArtifactAvailability.AVAILABLE -> LocalDetailStatus.UNREADABLE
        else -> try {
            if (DownloadReadAccess.openInput(context, reference).use { it.read() >= 0 }) {
                LocalDetailStatus.AVAILABLE
            } else LocalDetailStatus.UNREADABLE
        } catch (_: SecurityException) {
            LocalDetailStatus.PERMISSION_DENIED
        } catch (_: FileNotFoundException) {
            LocalDetailStatus.MISSING
        } catch (_: Exception) {
            LocalDetailStatus.UNREADABLE
        }
    }
    val afterProbe = LocalFileSignature.reference(context, reference)
    var changed = before != null && afterProbe != null && before != afterProbe
    if (status == LocalDetailStatus.AVAILABLE && changed) status = LocalDetailStatus.UNREADABLE

    val available = status == LocalDetailStatus.AVAILABLE
    coroutine.ensureActive()

    var specs = track.specs
    var grade = LocalAudioGrade.fromStorage(track.audioGrade)
    var embedded: LocalEmbeddedTags? = null
    var coverBytes: ByteArray? = null
    var coverMatched = false
    var linkedSource: cn.partialy.pm.model.SongType? = null

    if (available) {
        val probeNeeded = specs.gradeVersion < LocalAudioSpecs.CURRENT_GRADE_VERSION ||
            specs.audioCodec.isBlank() || specs.sampleRateHz <= 0
        if (probeNeeded) {
            val signatureBeforeProbe = LocalFileSignature.reference(context, reference)
            val profile = LocalTrackMetadata.probeGrade(
                context = context,
                reference = reference,
                mimeTypeHint = track.mimeType,
                pmQualityHint = specs.pmQuality,
                bitrateKbpsHint = specs.bitrateKbps,
                sampleRateHint = specs.sampleRateHz,
                bitDepthHint = specs.bitDepth,
                channelCountHint = specs.channelCount,
            )
            if (LocalFileSignature.reference(context, reference) == signatureBeforeProbe) {
                specs = profile.specs
                if (grade == null) grade = profile.grade
            } else changed = true
        }
        if (grade == null) grade = LocalAudioGrade.fromPmQuality(specs.pmQuality)
        coroutine.ensureActive()

        val uri = referenceUri(context, reference)
        if (uri != null) {
            val signatureBeforeTags = LocalFileSignature.reference(context, reference)
            val meta = runCatching {
                LocalAudioMetadataReader.read(context, uri, resolveFileName(context, track))
            }.getOrNull()
            if (LocalFileSignature.reference(context, reference) == signatureBeforeTags && meta != null) {
                embedded = LocalEmbeddedTags(meta.title, meta.artist, meta.album, meta.hasEmbeddedLyrics, meta.year, meta.trackNumber, meta.encoder)
            } else if (meta != null) changed = true
        }
        coroutine.ensureActive()

        val signatureBeforeCover = LocalFileSignature.reference(context, reference)
        val covers = LocalMediaCoverRepository.from(context)
        val matched = covers.matched(track.song) != null
        val bytes = covers.read(track.song)
        if (LocalFileSignature.reference(context, reference) == signatureBeforeCover) {
            coverBytes = bytes
            coverMatched = matched
        } else changed = true
        coroutine.ensureActive()

        if (!MusicSourceRuntime.isLocalMode()) {
            val source = OfflineSongIndex.from(context).observeLinkedSource(track.song).firstOrNull()
            if (source != null && MusicSourceRuntime.can(source, MusicCapability.PLAY)) {
                linkedSource = source
            }
        }
    }

    val mime = track.mimeType.ifBlank {
        val uri = referenceUri(context, reference)
        when {
            uri != null && DownloadReadAccess.isContent(reference) ->
                runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            else -> resolveFileName(context, track).substringAfterLast('.', "")
                .takeIf(String::isNotBlank)
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.lowercase(Locale.ROOT)) }
                .orEmpty()
        }
    }
    val mimeLabel = buildList {
        if (mime.isNotBlank()) add(mime)
        if (specs.audioCodec.isNotBlank()) add(specs.audioCodec)
    }.joinToString(" · ")

    val folderLabel = when {
        !DownloadReadAccess.isContent(reference) && !reference.startsWith("file://") ->
            stripStorageVolumePrefix(track.parentPath.orEmpty())
        else -> {
            val rawFolder = track.folders.firstOrNull()?.path?.takeIf(String::isNotBlank)
                ?: track.folders.firstOrNull()?.name?.takeIf(String::isNotBlank)
                ?: track.downloadFolder?.path.orEmpty()
            stripStorageVolumePrefix(Uri.decode(rawFolder))
        }
    }

    val modifiedAt = if (!DownloadReadAccess.isContent(reference) && !reference.startsWith("file://") &&
        File(reference).isAbsolute
    ) {
        runCatching { File(reference).lastModified() }.getOrNull()?.takeIf { it > 0L }
    } else {
        val uri = referenceUri(context, reference)
        if (uri != null && DocumentsContract.isDocumentUri(context, uri)) {
            runCatching {
                context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null }
            }.getOrNull()
        } else null
    }

    if (changed) status = LocalDetailStatus.UNREADABLE
    LocalSongDetailData(
        track = track,
        status = status,
        statusChanged = changed,
        sizeBytes = stat.size,
        modifiedAt = modifiedAt,
        mimeLabel = mimeLabel,
        folderLabel = folderLabel,
        specs = specs,
        grade = grade,
        embedded = embedded,
        coverBytes = coverBytes,
        coverMatched = coverMatched,
        linkedSource = linkedSource,
    )
}
