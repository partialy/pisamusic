package cn.partialy.pm.ui.local.cloud

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.personalcloud.PersonalCloudFormatters
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudRepository
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.utils.LocalLibraryTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class UploadTaskStatus {
    QUEUED,
    UPLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

data class PersonalCloudUploadTask(
    val id: String,
    val platform: PersonalCloudPlatform,
    val title: String,
    val artist: String,
    val fileName: String,
    val ext: String,
    val sizeBytes: Long,
    val durationSec: Int,
    val uriString: String,
    val localCoverRef: String? = null,
    val audioGrade: LocalAudioGrade? = null,
    val status: UploadTaskStatus = UploadTaskStatus.QUEUED,
    val progress: Int = 0,
    val errorMessage: String? = null,
    val finishedAtMs: Long = 0L,
    val accountFingerprint: String = "",
)

@Singleton
class PersonalCloudUploadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PersonalCloudRepository,
    private val cookieManager: MusicCookieManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val taskList = mutableListOf<PersonalCloudUploadTask>()
    private val mutableTasks = MutableStateFlow<List<PersonalCloudUploadTask>>(emptyList())
    val tasks: StateFlow<List<PersonalCloudUploadTask>> = mutableTasks.asStateFlow()

    val activeCount: StateFlow<Int> = tasks
        .map { list -> list.count { !it.status.isTerminal } }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    private val mutableCompletedEvents = MutableSharedFlow<PersonalCloudPlatform>(extraBufferCapacity = 16)
    val completedPlatformEvents = mutableCompletedEvents.asSharedFlow()

    private var workerJob: Job? = null
    private var currentTaskId: String? = null
    private var currentCancelHook: (() -> Unit)? = null
    private var listVersions = mutableMapOf<PersonalCloudPlatform, Long>()

    init {
        scope.launch {
            cookieManager.changes.collectLatest {
                handleAccountChanges()
            }
        }
    }

    fun updateListVer(platform: PersonalCloudPlatform, listVer: Long?) {
        if (listVer != null && listVer > 0L) {
            synchronized(lock) { listVersions[platform] = listVer }
        }
    }

    fun enqueueLocalTracks(
        platform: PersonalCloudPlatform,
        tracks: List<LocalLibraryTrack>,
    ): Int {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD || tracks.isEmpty()) return 0
        val session = repository.sessionSnapshot(platform)
        val created = tracks.mapNotNull { track ->
            val ref = track.reference.trim()
            if (ref.isEmpty()) return@mapNotNull null
            val resolved = resolveUriInfo(
                uriString = ref,
                fallbackTitle = track.song.name,
                fallbackArtist = track.song.artist,
                fallbackDurationSec = track.song.duration ?: ((track.song.durationMs ?: 0L) / 1000L).toInt(),
            )
            PersonalCloudUploadTask(
                id = "up_${UUID.randomUUID()}",
                platform = platform,
                title = track.song.name.ifBlank { resolved.title },
                artist = track.song.artist.ifBlank { resolved.artist },
                fileName = resolved.fileName,
                ext = resolved.ext,
                sizeBytes = resolved.sizeBytes,
                durationSec = resolved.durationSec,
                uriString = ref,
                localCoverRef = ref,
                audioGrade = LocalAudioGrade.fromStorage(track.audioGrade)
                    ?: PersonalCloudFormatters.inferGradeFromExtension(resolved.ext),
                status = UploadTaskStatus.QUEUED,
                accountFingerprint = session.fingerprint,
            )
        }
        if (created.isEmpty()) return 0
        synchronized(lock) {
            taskList.addAll(0, created)
            publishLocked()
        }
        ensureWorkerRunning()
        return created.size
    }

    suspend fun enqueueDocumentUris(
        platform: PersonalCloudPlatform,
        uris: List<Uri>,
    ): Int = withContext(Dispatchers.IO) {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD || uris.isEmpty()) return@withContext 0
        val session = repository.sessionSnapshot(platform)
        val created = uris.mapNotNull { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val info = resolveUriInfo(uri.toString(), null, null, 0)
            if (info.sizeBytes <= 0L) return@mapNotNull null
            PersonalCloudUploadTask(
                id = "up_${UUID.randomUUID()}",
                platform = platform,
                title = info.title,
                artist = info.artist,
                fileName = info.fileName,
                ext = info.ext,
                sizeBytes = info.sizeBytes,
                durationSec = info.durationSec,
                uriString = uri.toString(),
                localCoverRef = uri.toString(),
                audioGrade = PersonalCloudFormatters.inferGradeFromExtension(info.ext),
                status = UploadTaskStatus.QUEUED,
                accountFingerprint = session.fingerprint,
            )
        }
        if (created.isEmpty()) return@withContext 0
        synchronized(lock) {
            taskList.addAll(0, created)
            publishLocked()
        }
        ensureWorkerRunning()
        created.size
    }

    fun pauseAll() {
        var hookToCancel: (() -> Unit)? = null
        synchronized(lock) {
            for (i in taskList.indices) {
                val t = taskList[i]
                if (t.status == UploadTaskStatus.UPLOADING || t.status == UploadTaskStatus.QUEUED) {
                    if (t.id == currentTaskId) hookToCancel = currentCancelHook
                    taskList[i] = t.copy(status = UploadTaskStatus.PAUSED)
                }
            }
            publishLocked()
        }
        hookToCancel?.invoke()
    }

    fun resumeAll() {
        var hasResumed = false
        synchronized(lock) {
            for (i in taskList.indices) {
                val t = taskList[i]
                if (t.status == UploadTaskStatus.PAUSED) {
                    taskList[i] = t.copy(status = UploadTaskStatus.QUEUED, errorMessage = null)
                    hasResumed = true
                }
            }
            if (hasResumed) publishLocked()
        }
        if (hasResumed) ensureWorkerRunning()
    }

    fun cancelTask(taskId: String) {
        var hookToCancel: (() -> Unit)? = null
        synchronized(lock) {
            val idx = taskList.indexOfFirst { it.id == taskId }
            if (idx < 0) return
            val t = taskList[idx]
            if (t.status.isTerminal) return
            if (t.id == currentTaskId) hookToCancel = currentCancelHook
            taskList[idx] = t.copy(
                status = UploadTaskStatus.CANCELLED,
                finishedAtMs = System.currentTimeMillis(),
            )
            publishLocked()
        }
        hookToCancel?.invoke()
        ensureWorkerRunning()
    }

    fun retryTask(taskId: String) {
        var shouldStart = false
        synchronized(lock) {
            val idx = taskList.indexOfFirst { it.id == taskId }
            if (idx < 0) return
            val t = taskList[idx]
            if (t.status != UploadTaskStatus.FAILED && t.status != UploadTaskStatus.CANCELLED) return
            val currentSession = repository.sessionSnapshot(t.platform)
            taskList[idx] = t.copy(
                status = UploadTaskStatus.QUEUED,
                progress = 0,
                errorMessage = null,
                finishedAtMs = 0L,
                accountFingerprint = currentSession.fingerprint,
            )
            publishLocked()
            shouldStart = true
        }
        if (shouldStart) ensureWorkerRunning()
    }

    fun removeTask(taskId: String) {
        synchronized(lock) {
            val idx = taskList.indexOfFirst { it.id == taskId }
            if (idx >= 0 && taskList[idx].status.isTerminal) {
                taskList.removeAt(idx)
                publishLocked()
            }
        }
    }

    fun clearActive() {
        var hookToCancel: (() -> Unit)? = null
        synchronized(lock) {
            if (taskList.any { !it.status.isTerminal && it.id == currentTaskId }) {
                hookToCancel = currentCancelHook
            }
            taskList.removeAll { !it.status.isTerminal }
            publishLocked()
        }
        hookToCancel?.invoke()
    }

    fun clearCompleted() {
        synchronized(lock) {
            taskList.removeAll { it.status.isTerminal }
            publishLocked()
        }
    }

    private fun handleAccountChanges() {
        val hooksToCancel = mutableListOf<() -> Unit>()
        synchronized(lock) {
            var changed = false
            val snapshots = PersonalCloudPlatform.entries.associateWith { repository.sessionSnapshot(it) }
            for (i in taskList.indices) {
                val t = taskList[i]
                if (t.status.isTerminal) continue
                val current = snapshots[t.platform] ?: continue
                val valid = repository.isLoggedIn(t.platform) && current.fingerprint == t.accountFingerprint
                if (!valid) {
                    if (t.id == currentTaskId) currentCancelHook?.let(hooksToCancel::add)
                    taskList[i] = t.copy(
                        status = UploadTaskStatus.CANCELLED,
                        errorMessage = "账号已切换或退出登录",
                        finishedAtMs = System.currentTimeMillis(),
                    )
                    changed = true
                }
            }
            if (changed) publishLocked()
        }
        hooksToCancel.forEach { it.invoke() }
    }

    private fun ensureWorkerRunning() {
        if (!ReleaseFeatures.PERSONAL_CLOUD_UPLOAD) return
        synchronized(lock) {
            if (workerJob != null) return
            workerJob = scope.launch { processQueue() }
        }
    }

    private suspend fun processQueue() {
        while (true) {
            val next = synchronized(lock) {
                val item = taskList.lastOrNull { it.status == UploadTaskStatus.QUEUED }
                if (item == null) {
                    workerJob = null
                    return@synchronized null
                }
                val idx = taskList.indexOfFirst { it.id == item.id }
                if (idx >= 0) {
                    val updated = item.copy(status = UploadTaskStatus.UPLOADING, progress = 0, errorMessage = null)
                    taskList[idx] = updated
                    currentTaskId = updated.id
                    currentCancelHook = null
                    publishLocked()
                    updated
                } else {
                    workerJob = null
                    null
                }
            } ?: break

            val session = repository.sessionSnapshot(next.platform)
            val listVer = synchronized(lock) { listVersions[next.platform] }
            if (!repository.isLoggedIn(next.platform) || session.fingerprint != next.accountFingerprint) {
                finishTask(next.id, UploadTaskStatus.CANCELLED, 0, "账号已变更或未登录")
                continue
            }

            val uploadResult = try {
                repository.uploadFile(
                    platform = next.platform,
                    uriString = next.uriString,
                    fileName = next.fileName,
                    ext = next.ext,
                    title = next.title,
                    artist = next.artist,
                    durationSec = next.durationSec,
                    sizeBytes = next.sizeBytes,
                    listVer = listVer,
                    session = session,
                    onProgress = { pct -> updateTaskProgress(next.id, pct) },
                    onCancelHook = { hook ->
                        synchronized(lock) {
                            if (currentTaskId == next.id) {
                                currentCancelHook = hook
                            }
                        }
                    },
                )
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (t: Throwable) {
                Result.failure(t)
            }

            val latestStatus = synchronized(lock) {
                currentTaskId = null
                currentCancelHook = null
                taskList.firstOrNull { it.id == next.id }?.status
            }
            if (latestStatus == UploadTaskStatus.PAUSED || latestStatus == UploadTaskStatus.CANCELLED) {
                continue
            }
            if (uploadResult.isSuccess) {
                finishTask(next.id, UploadTaskStatus.COMPLETED, 100, null)
                mutableCompletedEvents.tryEmit(next.platform)
            } else {
                val msg = uploadResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "上传失败"
                finishTask(next.id, UploadTaskStatus.FAILED, next.progress, msg)
            }
        }
    }

    private fun updateTaskProgress(taskId: String, progress: Int) {
        synchronized(lock) {
            val idx = taskList.indexOfFirst { it.id == taskId }
            if (idx < 0) return
            val t = taskList[idx]
            if (t.status == UploadTaskStatus.UPLOADING && t.progress != progress) {
                taskList[idx] = t.copy(progress = progress)
                publishLocked()
            }
        }
    }

    private fun finishTask(
        taskId: String,
        status: UploadTaskStatus,
        progress: Int,
        errorMessage: String?,
    ) {
        synchronized(lock) {
            val idx = taskList.indexOfFirst { it.id == taskId }
            if (idx < 0) return
            val t = taskList[idx]
            if (t.status == UploadTaskStatus.PAUSED || t.status == UploadTaskStatus.CANCELLED) return
            taskList[idx] = t.copy(
                status = status,
                progress = progress,
                errorMessage = errorMessage,
                finishedAtMs = System.currentTimeMillis(),
            )
            publishLocked()
        }
    }

    private fun publishLocked() {
        mutableTasks.value = taskList.toList()
    }

    private data class ResolvedUriMeta(
        val fileName: String,
        val ext: String,
        val title: String,
        val artist: String,
        val sizeBytes: Long,
        val durationSec: Int,
    )

    private fun resolveUriInfo(
        uriString: String,
        fallbackTitle: String?,
        fallbackArtist: String?,
        fallbackDurationSec: Int,
    ): ResolvedUriMeta {
        var displayName = ""
        var sizeBytes = 0L
        val trimmed = uriString.trim()
        if (trimmed.startsWith("/") || trimmed.startsWith("file://", ignoreCase = true)) {
            val file = if (trimmed.startsWith("/")) File(trimmed) else File(Uri.parse(trimmed).path.orEmpty())
            displayName = file.name
            sizeBytes = if (file.exists()) file.length() else 0L
        } else {
            val uri = Uri.parse(trimmed)
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) displayName = cursor.getString(nameIdx).orEmpty()
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
            if (sizeBytes <= 0L) {
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.length > 0L) sizeBytes = afd.length
                    }
                }
            }
        }

        var metaTitle = fallbackTitle.orEmpty()
        var metaArtist = fallbackArtist.orEmpty()
        var durationSec = fallbackDurationSec
        if (metaTitle.isBlank() || metaArtist.isBlank() || durationSec <= 0) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                if (trimmed.startsWith("/")) retriever.setDataSource(trimmed)
                else retriever.setDataSource(context, Uri.parse(trimmed))
                if (metaTitle.isBlank()) {
                    metaTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
                }
                if (metaArtist.isBlank()) {
                    metaArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
                }
                if (durationSec <= 0) {
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    durationSec = (durMs / 1000L).toInt().coerceAtLeast(0)
                }
            }
            runCatching { retriever.release() }
        }

        val cleanDisplayName = displayName.ifBlank { "audio_${System.currentTimeMillis()}.mp3" }
        val ext = cleanDisplayName.substringAfterLast('.', "").lowercase(Locale.ROOT).ifBlank { "mp3" }
        val cleanArtist = metaArtist.trim().ifBlank { "未知歌手" }
        val cleanTitle = metaTitle.trim().ifBlank {
            PersonalCloudFormatters.cleanKgDisplayTitle(cleanDisplayName, cleanArtist)
        }
        return ResolvedUriMeta(
            fileName = cleanDisplayName,
            ext = ext,
            title = cleanTitle,
            artist = cleanArtist,
            sizeBytes = sizeBytes,
            durationSec = durationSec,
        )
    }
}
