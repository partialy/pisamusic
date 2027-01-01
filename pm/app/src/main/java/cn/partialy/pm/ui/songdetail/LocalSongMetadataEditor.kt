package cn.partialy.pm.ui.songdetail

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.util.Log
import cn.partialy.pm.R
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.download.AudioMetadataVerifier
import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.UriRepairJournal
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import cn.partialy.pm.sync.LocalSyncTrackStore
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.AudioMediaScanner
import cn.partialy.pm.utils.AudioMetadataEmbedder
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 预留：后续更换内嵌封面时的候选封面模型与查询策略接口。
 * 1. 有 PM info（关联音源）时优先按 PM info 查询候选封面；
 * 2. 无 PM info 时按歌名 + 歌手搜索找图；
 * 3. 用户也可自行上传本地图片，最终通过 [LocalSongMetadataEditRequest.coverBytes] 写回。
 */
internal data class LocalCoverCandidate(
    val id: String,
    val previewUrl: String,
    val sourceLabel: String,
    val width: Int = 0,
    val height: Int = 0,
)

internal interface LocalCoverCandidateResolver {
    suspend fun resolveCandidates(
        track: LocalLibraryTrack,
        title: String,
        artist: String,
    ): List<LocalCoverCandidate>
}

internal data class LocalSongMetadataEditRequest(
    val track: LocalLibraryTrack,
    val title: String,
    val artist: String,
    val album: String,
    val writeToAudioFile: Boolean = true,
    /** 更换内嵌封面时传入的新封面字节。 */
    val coverBytes: ByteArray? = null,
    /** 是否清除已有内嵌封面。 */
    val clearEmbeddedCover: Boolean = false,
    /** 内嵌封面最大边长（256 / 512 / 1024 / 1600）。 */
    val maxCoverDimension: Int = 1024,
)

internal sealed class LocalSongWriteCapability {
    data object Writable : LocalSongWriteCapability()
    data class NeedsMediaStoreConsent(val mediaUri: Uri) : LocalSongWriteCapability()
    data object UnsupportedFormat : LocalSongWriteCapability()
    data object ReadOnlySaf : LocalSongWriteCapability()
}

internal data class LocalSongMetadataEditEvent(
    val referenceKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val fileWritten: Boolean,
    val fallbackReason: String? = null,
)

/**
 * 本地歌曲元数据编辑后台协调器：
 * - 挂载 Application 级 IO 作用域，用户离开详情页不会中断文件写回与红心/歌单同步；
 * - 优先安全写回原音频文件（临时副本 + 校验 + 原子/描述符写回），格式不支持或只读权限自动降级为仅更新 PM 曲库；
 * - 红心收藏与自建歌单联动在后台异步完成，不阻塞主线程。
 */
@Singleton
internal class LocalSongMetadataEditCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val songStore: LocalSongStore,
    private val librarySource: LocalMusicLibrarySource,
    private val coverRepository: LocalMediaCoverRepository,
    private val loveManager: LoveManager,
    private val playlistCollectionManager: PlaylistCollectionManager,
    private val musicController: MusicController,
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val coverClient = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
    private val mutableEvents = MutableSharedFlow<LocalSongMetadataEditEvent>(extraBufferCapacity = 16)
    val editEvents: SharedFlow<LocalSongMetadataEditEvent> = mutableEvents.asSharedFlow()

    fun isTrackCurrentlyPlaying(reference: String): Boolean {
        if (reference.isBlank()) return false
        val current = musicController.currentLocalPlaybackReference ?: return false
        return DownloadReferenceLeases.overlaps(context, current, reference)
    }

    fun checkWriteCapability(track: LocalLibraryTrack): LocalSongWriteCapability {
        val ext = resolveExtension(track)
        if (ext !in WRITABLE_EXTENSIONS) return LocalSongWriteCapability.UnsupportedFormat
        val reference = track.reference
        if (!DownloadReadAccess.isContent(reference)) {
            val file = File(if (reference.startsWith("file://")) Uri.parse(reference).path.orEmpty() else reference)
            return if (file.isAbsolute && file.isFile && file.canWrite()) {
                LocalSongWriteCapability.Writable
            } else {
                LocalSongWriteCapability.ReadOnlySaf
            }
        }
        val uri = runCatching { Uri.parse(reference) }.getOrNull() ?: return LocalSongWriteCapability.ReadOnlySaf
        if (uri.authority == MediaStore.AUTHORITY) {
            if (isOwnedMediaStoreUri(uri)) return LocalSongWriteCapability.Writable
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                LocalSongWriteCapability.NeedsMediaStoreConsent(uri)
            } else {
                LocalSongWriteCapability.Writable
            }
        }
        if (DocumentsContract.isDocumentUri(context, uri)) {
            val writable = hasSafWritePermission(uri)
            return if (writable) LocalSongWriteCapability.Writable else LocalSongWriteCapability.ReadOnlySaf
        }
        return LocalSongWriteCapability.ReadOnlySaf
    }

    /** 提交后台编辑任务；立即返回，脱离页面生命周期执行。 */
    fun submit(request: LocalSongMetadataEditRequest) {
        val cleanTitle = AudioMetadataEmbedder.sanitizeText(request.title)
        if (cleanTitle.isEmpty()) return
        val cleanArtist = AudioMetadataEmbedder.sanitizeText(request.artist)
        val cleanAlbum = AudioMetadataEmbedder.sanitizeText(request.album)
        val sanitized = request.copy(title = cleanTitle, artist = cleanArtist, album = cleanAlbum)

        appScope.launch {
            executeInBackground(sanitized)
        }
    }

    /** 后台下载候选封面（按清晰度逐级回退）并写回内嵌封面；不可写时降级保存到本地封面缓存。 */
    fun submitRemoteCoverReplace(
        track: LocalLibraryTrack,
        sourceSong: SongInfo,
        resolution: CoverResolution,
        writeToAudioFile: Boolean = true,
    ) {
        PmMessage.info(R.string.local_song_detail_cover_applying)
        appScope.launch {
            val urls = buildCoverSizeCandidates(sourceSong.type, sourceSong.coverUrl, resolution.px)
            val bytes = if (urls.isNotEmpty()) DownloadCoverFetcher.fetch(coverClient, urls) else null
            if (bytes == null || bytes.isEmpty()) {
                PmMessage.warning(R.string.local_song_detail_cover_download_failed)
                return@launch
            }
            applyCoverBytesInBackground(track, bytes, sourceSong, resolution.px, writeToAudioFile)
        }
    }

    /** 后台读取本地裁剪后的图片并写回内嵌封面；不可写时降级保存到本地封面缓存。 */
    fun submitLocalImageCoverReplace(
        track: LocalLibraryTrack,
        imageUri: Uri,
        resolution: CoverResolution,
        writeToAudioFile: Boolean = true,
    ) {
        PmMessage.info(R.string.local_song_detail_cover_applying)
        appScope.launch {
            val bytes = runCatching {
                context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
            }.getOrNull()?.takeIf { DownloadCoverFetcher.isValidImage(it) }
            if (bytes == null) {
                PmMessage.warning(R.string.local_song_detail_cover_read_failed)
                return@launch
            }
            applyCoverBytesInBackground(track, bytes, null, resolution.px, writeToAudioFile)
        }
    }

    private suspend fun applyCoverBytesInBackground(
        track: LocalLibraryTrack,
        coverBytes: ByteArray,
        sourceSong: SongInfo?,
        maxDimension: Int,
        writeToAudioFile: Boolean,
    ) {
        val reference = track.reference
        var fileWritten = false
        var fallbackReason: String? = null

        if (writeToAudioFile) {
            val ext = resolveExtension(track)
            if (ext !in COVER_WRITABLE_EXTENSIONS) {
                fallbackReason = context.getString(R.string.local_song_detail_edit_reason_unsupported)
            } else {
                when (val outcome = writeCoverOnlyToAudioFile(track, coverBytes, maxDimension)) {
                    is FileWriteOutcome.Written -> fileWritten = true
                    is FileWriteOutcome.Fallback -> fallbackReason = outcome.reason
                }
            }
        }

        if (fileWritten) {
            runCatching {
                coverRepository.invalidateReferences(setOf(reference))
                coverRepository.warmEmbeddedCoverBlocking(reference)
            }.onFailure { Log.w(TAG, "refresh embedded cover cache failed", it) }
        } else {
            val cached = runCatching {
                coverRepository.saveManualCoverBytes(track.song, coverBytes, sourceSong)
            }.getOrDefault(false)
            if (!cached) {
                PmMessage.warning(R.string.local_song_detail_cover_save_failed)
                return
            }
        }

        val refKey = DownloadReadAccess.referenceKey(context, reference)
        mutableEvents.tryEmit(
            LocalSongMetadataEditEvent(
                referenceKey = refKey,
                title = track.song.name,
                artist = track.song.artist,
                album = track.song.album.orEmpty(),
                fileWritten = fileWritten,
                fallbackReason = fallbackReason,
            ),
        )

        when {
            fileWritten -> PmMessage.success(R.string.local_song_detail_cover_saved_file)
            writeToAudioFile && !fallbackReason.isNullOrBlank() ->
                PmMessage.info(context.getString(R.string.local_song_detail_cover_saved_cache_fallback, fallbackReason))
            else -> PmMessage.success(R.string.local_song_detail_cover_saved_cache)
        }
    }

    private fun writeCoverOnlyToAudioFile(
        track: LocalLibraryTrack,
        coverBytes: ByteArray,
        maxDimension: Int,
    ): FileWriteOutcome {
        val reference = track.reference
        val ext = resolveExtension(track)
        if (ext !in COVER_WRITABLE_EXTENSIONS) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_unsupported))
        }
        if (isTrackCurrentlyPlaying(reference) || UriRepairJournal.hasUnresolved(context, reference)) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        }
        val lease = DownloadReferenceLeases.exclusive(context, listOf(reference))
            ?: return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        return lease.use {
            if (isTrackCurrentlyPlaying(reference)) {
                return@use FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
            }
            val transform: (File) -> Unit = { stage ->
                val warning = AudioMetadataEmbedder.embed(
                    file = stage,
                    title = "",
                    artist = "",
                    album = null,
                    lyric = null,
                    coverBytes = coverBytes,
                    maxCoverDimension = maxDimension,
                )
                if (!warning.isNullOrBlank()) error(warning)
            }
            val verify: (File) -> Boolean = { candidate ->
                AudioMetadataVerifier.isReadable(candidate) && runCatching {
                    AudioFileIO.read(candidate).tag?.firstArtwork != null
                }.getOrDefault(false)
            }
            if (!DownloadReadAccess.isContent(reference)) {
                val rawPath = if (reference.startsWith("file://")) Uri.parse(reference).path.orEmpty() else reference
                val file = File(rawPath)
                if (!file.isAbsolute || !file.isFile || !file.canWrite()) {
                    return@use FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
                }
                if (DownloadFileLocks.isPlaybackReserved(file)) {
                    return@use FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
                }
                runCatching {
                    AudioFileTransaction.replace(file, transform, verify)
                    runCatching { AudioMediaScanner.refresh(context, file) }
                    FileWriteOutcome.Written
                }.getOrElse { error ->
                    Log.w(TAG, "write absolute cover failed", error)
                    FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
                }
            } else {
                writeContentUriWithTransform(Uri.parse(reference), ext, transform, verify)
            }
        }
    }

    private fun writeContentUriWithTransform(
        uri: Uri,
        ext: String,
        transform: (File) -> Unit,
        verify: (File) -> Boolean,
    ): FileWriteOutcome {
        val stageDir = File(context.cacheDir, "local_tag_edit").apply { mkdirs() }
        val stage = File(stageDir, "cover_${UUID.randomUUID().toString().replace("-", "")}.$ext")
        return try {
            DownloadReadAccess.openInput(context, uri.toString()).use { input ->
                FileOutputStream(stage).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (!AudioMetadataVerifier.isReadable(stage)) {
                return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
            }
            transform(stage)
            if (!verify(stage)) {
                return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
            }
            val written = writeStageBackToUri(uri, stage)
            if (written) FileWriteOutcome.Written
            else FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
        } catch (error: SecurityException) {
            Log.w(TAG, "write content uri cover permission denied", error)
            FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
        } catch (error: Exception) {
            Log.w(TAG, "write content uri cover failed", error)
            FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
        } finally {
            runCatching { stage.delete() }
        }
    }

    private suspend fun executeInBackground(request: LocalSongMetadataEditRequest) {
        val track = request.track
        val reference = track.reference
        var fileWritten = false
        var fallbackReason: String? = null

        if (request.writeToAudioFile) {
            when (val writeOutcome = writeMetadataToAudioFile(request)) {
                is FileWriteOutcome.Written -> fileWritten = true
                is FileWriteOutcome.Fallback -> fallbackReason = writeOutcome.reason
            }
        }

        // 阶段 2：立即更新本地曲库并通知列表/分组/详情页刷新
        runCatching {
            songStore.updateSongMetadata(
                recordId = track.recordId,
                reference = reference,
                title = request.title,
                artist = request.artist,
                album = request.album,
            )
            librarySource.invalidatePreparedFirstPage()
        }.onFailure {
            Log.w(TAG, "update local song store failed", it)
        }

        val refKey = DownloadReadAccess.referenceKey(context, reference)
        mutableEvents.tryEmit(
            LocalSongMetadataEditEvent(
                referenceKey = refKey,
                title = request.title,
                artist = request.artist,
                album = request.album,
                fileWritten = fileWritten,
                fallbackReason = fallbackReason,
            ),
        )

        // 全局轻提示（离开页面也可正常展示）
        when {
            fileWritten -> PmMessage.success(R.string.local_song_detail_edit_saved_file)
            request.writeToAudioFile && !fallbackReason.isNullOrBlank() ->
                PmMessage.info(context.getString(R.string.local_song_detail_edit_saved_library_fallback, fallbackReason))
            else -> PmMessage.success(R.string.local_song_detail_edit_saved_library)
        }

        // 阶段 3：后台异步联动红心收藏与本地自建歌单（不占主线程、不阻塞反馈）
        syncFavoritesAndPlaylists(track, request.title, request.artist, request.album)
    }

    private fun syncFavoritesAndPlaylists(
        track: LocalLibraryTrack,
        title: String,
        artist: String,
        album: String,
    ) {
        val candidateIds = buildSet {
            add(track.reference)
            add(track.song.id)
            track.song.localSyncId?.takeIf(String::isNotBlank)?.let(::add)
            runCatching {
                LocalSyncTrackStore(context).bind(track.song).let { bound ->
                    bound.id.takeIf(String::isNotBlank)?.let(::add)
                    bound.localSyncId?.takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
        runCatching {
            loveManager.updateLocalSongMetadata(candidateIds, title, artist, album)
        }.onFailure {
            Log.w(TAG, "sync favorites metadata failed", it)
        }
        runCatching {
            playlistCollectionManager.updateLocalSongMetadata(candidateIds, title, artist, album)
        }.onFailure {
            Log.w(TAG, "sync local playlists metadata failed", it)
        }
    }

    private sealed class FileWriteOutcome {
        data object Written : FileWriteOutcome()
        data class Fallback(val reason: String) : FileWriteOutcome()
    }

    private fun writeMetadataToAudioFile(request: LocalSongMetadataEditRequest): FileWriteOutcome {
        val track = request.track
        val reference = track.reference
        val ext = resolveExtension(track)
        if (ext !in WRITABLE_EXTENSIONS) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_unsupported))
        }
        if (isTrackCurrentlyPlaying(reference)) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        }
        if (UriRepairJournal.hasUnresolved(context, reference)) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        }
        val lease = DownloadReferenceLeases.exclusive(context, listOf(reference))
            ?: return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        return lease.use {
            if (isTrackCurrentlyPlaying(reference)) {
                return@use FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
            }
            if (!DownloadReadAccess.isContent(reference)) {
                writeAbsoluteFile(reference, request)
            } else {
                writeContentUri(Uri.parse(reference), ext, request)
            }
        }
    }

    private fun writeAbsoluteFile(reference: String, request: LocalSongMetadataEditRequest): FileWriteOutcome {
        val rawPath = if (reference.startsWith("file://")) Uri.parse(reference).path.orEmpty() else reference
        val file = File(rawPath)
        if (!file.isAbsolute || !file.isFile || !file.canWrite()) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
        }
        if (DownloadFileLocks.isPlaybackReserved(file)) {
            return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_in_use))
        }
        return runCatching {
            AudioFileTransaction.replace(
                original = file,
                transform = { stage -> applyEditableTags(stage, request) },
                verify = { candidate -> verifyEditedTags(candidate, request) },
            )
            runCatching { AudioMediaScanner.refresh(context, file) }
            FileWriteOutcome.Written
        }.getOrElse { error ->
            Log.w(TAG, "write absolute audio metadata failed", error)
            FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
        }
    }

    private fun writeContentUri(
        uri: Uri,
        ext: String,
        request: LocalSongMetadataEditRequest,
    ): FileWriteOutcome {
        val stageDir = File(context.cacheDir, "local_tag_edit").apply { mkdirs() }
        val stage = File(stageDir, "edit_${UUID.randomUUID().toString().replace("-", "")}.$ext")
        return try {
            DownloadReadAccess.openInput(context, uri.toString()).use { input ->
                FileOutputStream(stage).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (!AudioMetadataVerifier.isReadable(stage)) {
                return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
            }
            applyEditableTags(stage, request)
            if (!verifyEditedTags(stage, request)) {
                return FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
            }
            val written = writeStageBackToUri(uri, stage)
            if (written) FileWriteOutcome.Written
            else FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
        } catch (error: SecurityException) {
            Log.w(TAG, "write content uri permission denied", error)
            FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_readonly))
        } catch (error: Exception) {
            Log.w(TAG, "write content uri metadata failed", error)
            FileWriteOutcome.Fallback(context.getString(R.string.local_song_detail_edit_reason_write_failed))
        } finally {
            runCatching { stage.delete() }
        }
    }

    private fun writeStageBackToUri(uri: Uri, stage: File): Boolean {
        val resolver = context.contentResolver
        // 优先使用 "rw" 描述符 + Os.ftruncate + Os.fsync 确保内容完整落盘
        val fdWritten = runCatching {
            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val fd = pfd.fileDescriptor
                Os.lseek(fd, 0L, android.system.OsConstants.SEEK_SET)
                Os.ftruncate(fd, 0L)
                val buffer = ByteArray(64 * 1024)
                stage.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        var offset = 0
                        while (offset < read) {
                            val written = Os.write(fd, buffer, offset, read - offset)
                            check(written > 0)
                            offset += written
                        }
                    }
                }
                Os.fsync(fd)
                true
            } ?: false
        }.getOrDefault(false)
        if (fdWritten) return true

        // 部分 SAF 提供方仅支持 "wt" 输出流
        return runCatching {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                stage.inputStream().use { input -> input.copyTo(out) }
                out.flush()
                true
            } ?: false
        }.getOrDefault(false)
    }

    private fun applyEditableTags(file: File, request: LocalSongMetadataEditRequest) {
        TagOptionSingleton.getInstance().isAndroid = true
        val audioFile = AudioFileIO.read(file)
        val originalTag = audioFile.tagOrCreateDefault
        val tag = when {
            audioFile is MP3File && !audioFile.hasID3v2Tag() ->
                audioFile.getID3v1Tag()?.let { ID3v23Tag(it) } ?: ID3v23Tag()
            originalTag is ID3v22Tag -> ID3v23Tag(originalTag)
            audioFile is MP3File && originalTag is ID3v24Tag -> ID3v23Tag(originalTag)
            else -> originalTag
        }
        audioFile.tag = tag

        tag.setField(FieldKey.TITLE, request.title)
        if (request.artist.isNotEmpty()) tag.setField(FieldKey.ARTIST, request.artist)
        else runCatching { tag.deleteField(FieldKey.ARTIST) }
        if (request.album.isNotEmpty()) tag.setField(FieldKey.ALBUM, request.album)
        else runCatching { tag.deleteField(FieldKey.ALBUM) }

        if (request.clearEmbeddedCover) {
            runCatching { tag.deleteArtworkField() }
        }
        audioFile.commit()

        // 若传入新封面字节，复用 AudioMetadataEmbedder 统一编码与落盘
        val coverBytes = request.coverBytes
        if (coverBytes != null && coverBytes.isNotEmpty()) {
            AudioMetadataEmbedder.embed(
                file = file,
                title = request.title,
                artist = request.artist,
                album = request.album,
                lyric = null,
                coverBytes = coverBytes,
                maxCoverDimension = request.maxCoverDimension,
            )
        }
    }

    private fun verifyEditedTags(file: File, request: LocalSongMetadataEditRequest): Boolean {
        if (!AudioMetadataVerifier.isReadable(file)) return false
        return runCatching {
            val tag = AudioFileIO.read(file).tag ?: return false
            val actualTitle = AudioMetadataEmbedder.sanitizeText(tag.getFirst(FieldKey.TITLE))
            actualTitle == request.title
        }.getOrDefault(false)
    }

    private fun resolveExtension(track: LocalLibraryTrack): String {
        val name = resolveFileName(context, track)
        val fromName = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (fromName.isNotBlank() && fromName != name.lowercase(Locale.ROOT)) return fromName
        return track.reference.substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    private fun isOwnedMediaStoreUri(uri: Uri): Boolean = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == context.packageName
        } == true
    }.getOrDefault(false)

    private fun hasSafWritePermission(uri: Uri): Boolean = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return@use false
            val flags = cursor.getInt(0)
            (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
        } == true
    }.getOrDefault(false)

    private companion object {
        private const val TAG = "LocalTagEditor"
        private val WRITABLE_EXTENSIONS = setOf("mp3", "flac", "ogg", "wav", "m4a", "wma", "aiff")
        private val COVER_WRITABLE_EXTENSIONS = setOf("mp3", "flac", "ogg", "m4a", "mp4")
    }
}
