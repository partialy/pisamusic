package cn.partialy.pm.download.task

import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.download.storage.DownloadArtifactRef
import org.json.JSONArray
import org.json.JSONObject

enum class DownloadTaskStatus {
    QUEUED,
    PREPARING,
    DOWNLOADING,
    PAUSING,
    PAUSED,
    PROCESSING,
    SAVE_QUEUED,
    SAVING,
    SAVE_FAILED,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean
        get() = !isTerminal
    val isTerminal get() = this == COMPLETED || this == FAILED || this == CANCELLED
    val canPause get() = this in setOf(QUEUED, PREPARING, DOWNLOADING)
    val canResume get() = this == PAUSED
    val ownsWorker get() = this in setOf(PREPARING, DOWNLOADING, PAUSING, PROCESSING, SAVING)
    val isSavePhase get() = this in setOf(SAVE_QUEUED, SAVING, SAVE_FAILED)
    val hasUnfinishedIntent get() = !isTerminal
}

data class DownloadTask(
    val id: String,
    val songId: String,
    val source: SongType,
    val title: String,
    val artist: String,
    val album: String?,
    val coverUrl: String,
    val qualityKey: String,
    val fileName: String?,
    val targetPath: String?,
    val sidecarPaths: List<String>,
    val status: DownloadTaskStatus,
    val progress: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
    val metadataStatus: cn.partialy.pm.download.MetadataWriteStatus = cn.partialy.pm.download.MetadataWriteStatus.UNKNOWN,
    val metadataWarning: String? = null,
    val attemptGeneration: Long = 0,
    val resumeEtag: String? = null,
    val resumeLastModified: String? = null,
    val resumeTotalBytes: Long? = null,
    val resumeQualityKey: String? = null,
    val resumeResourceIdentity: String? = null,
    val resumeFileModified: Long? = null,
    val pauseReason: String? = null,
    val musicServiceExtra: Map<String, String>? = null,
    val serverDownloadBatchId: String? = null,
    val destinationSnapshotJson: String? = null,
    val stagingPath: String? = null,
    val stagingManifestJson: String? = null,
    val finalRefJson: String? = null,
    val finalSidecarRefsJson: String? = null,
    val saveError: String? = null,
    val rowRevision: Long = 0,
    val downloadProtocolVersion: Int = 2,
    val actualDownloadSource: SongType? = null,
    val actualDownloadSongId: String? = null,
    val actualDownloadQualityKey: String? = null,
    val downloadResourceIdentity: String? = null,
    val downloadDowngraded: Boolean = false,
    val durationMs: Long? = null,
    val localMetadataJson: String? = null,
) {
    val usesStaging: Boolean get() = destinationSnapshotJson != null
    val workPath: String? get() = if (usesStaging) stagingPath else targetPath
    val finalArtifact: DownloadArtifactRef? get() = finalRefJson?.let { runCatching { DownloadArtifactRef.decode(it) }.getOrNull() }
    val finalReference: String? get() = if (usesStaging) finalArtifact?.reference else targetPath

    internal fun localDisplaySong(song: SongInfo): SongInfo {
        val raw = localMetadataJson ?: return song
        return runCatching {
            val fields = JSONObject(raw)
            if (fields.getLong("generation") != attemptGeneration || fields.getString("reference") != finalReference) {
                return song
            }
            song.copy(name = fields.getString("title"), artist = fields.getString("artist"), album = fields.getString("album"))
        }.getOrDefault(song)
    }
    val finalSidecars: List<DownloadArtifactRef> get() = finalSidecarRefsJson?.let { raw ->
        runCatching { val array = JSONArray(raw); List(array.length()) { DownloadArtifactRef.decode(array.getJSONObject(it).toString()) } }.getOrNull()
    }.orEmpty()
}

data class DownloadTaskRemovalResult(
    val removedCount: Int,
    val failedPaths: List<String>,
    val deletedFileCount: Int = 0,
    val sharedFileCount: Int = 0,
    val skippedInUseCount: Int = 0,
    val failedCount: Int = 0,
)
