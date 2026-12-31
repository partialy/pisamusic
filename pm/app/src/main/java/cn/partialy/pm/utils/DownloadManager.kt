package cn.partialy.pm.utils

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.DownloadResumeInfo
import cn.partialy.pm.download.DownloadTransferKernel
import cn.partialy.pm.download.LyricSidecarStatus
import cn.partialy.pm.download.LyricSidecarWriteResult
import cn.partialy.pm.download.LyricSidecarWriter
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.ResolvedDownloadLyrics
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.musicservice.musicServiceMediaHeaders
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

class DownloadManager private constructor(private val context: Context) {

    /**
     * 下载状态回调接口
     */
    interface DownloadCallback {
        fun onProgress(progress: Int, downloadedSize: Long, totalSize: Long)
        fun onProcessing(file: File) = Unit
        fun beginProcessing(file: File): Boolean { onProcessing(file); return true }
        fun beginProcessing(originalFile: File, effectiveFile: File): Boolean = beginProcessing(effectiveFile)
        fun onExtensionCorrected(expectedExt: String, sniffedExt: String, fileBytes: Long) = Unit
        fun onPaused(downloadedBytes: Long) = Unit
        fun onCheckpoint(etag: String?, modified: String?, total: Long, fileModified: Long) = Unit
        fun onProducedFiles(file: File, sidecarPaths: List<String>) = Unit
        fun onSuccess(file: File, lyricResult: LyricSidecarWriteResult, metadataResult: MetadataWriteResult)
        fun onCancelled() = Unit
        fun onFailure(e: Exception)
    }

    /**
     * 开始下载
     * @param url 下载地址
     * @param fileName 保存的文件名
     * @param songInfo 歌曲信息
     * @param callback 下载回调
     */
    fun startDownload(
        taskId: String,
        url: String,
        fileName: String,
        songInfo: SongInfo,
        resolvedLyrics: ResolvedDownloadLyrics = ResolvedDownloadLyrics.NONE,
        targetDirectory: String = DownloadPathManager.getDownloadPath(context),
        callback: DownloadCallback,
        resumeInfo: DownloadResumeInfo? = null,
        downloadSource: SongType = songInfo.type,
        qualityKey: String? = null,
        localAllowed: (() -> Boolean)? = null,
    ) {
        if (resumeInfo != null) DownloadTransferKernel.setResumeInfo(taskId, resumeInfo)
        val embedMetadata = songInfo.type != SongType.LOCAL
        val coverCandidates = if (embedMetadata && SettingsPrefs.isWriteCoverEnabled(context)) {
            DownloadCoverFetcher.candidates(songInfo)
        } else {
            emptyList()
        }
        val sourceInfo = AudioSourceTag.value(songInfo.type, songInfo.id)
        val qualityInfo = AudioQualityTag.fromDownloadQualityKey(qualityKey)
        val title = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) songInfo.name else ""
        val artist = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) songInfo.artist else ""
        val album = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) (songInfo.album ?: "") else ""
        val lyric = if (embedMetadata && SettingsPrefs.isWriteLyricsEnabled(context)) {
            resolvedLyrics.embeddedText
        } else {
            ""
        }

        val kernelCallback = object : DownloadTransferKernel.Callback {
            private var lastUpdateTime = 0L
            private var lastProgress = -1

            override fun onProgress(progress: Int, downloadedBytes: Long, totalBytes: Long) {
                val currentTime = System.currentTimeMillis()
                // 控制更新频率：每200ms或进度变化超过1%时更新
                if (currentTime - lastUpdateTime > 200 || abs(progress - lastProgress) > 1) {
                    lastProgress = progress
                    lastUpdateTime = currentTime
                    mainHandler.post {
                        callback.onProgress(
                            progress = progress,
                            downloadedSize = downloadedBytes,
                            totalSize = totalBytes,
                        )
                    }
                }
            }

            override fun onPaused(bytes: Long) = callback.onPaused(bytes)

            override fun onCheckpoint(etag: String?, modified: String?, total: Long, fileModified: Long) =
                callback.onCheckpoint(etag, modified, total, fileModified)

            override fun onProcessing(originalFile: File, effectiveFile: File): Boolean = synchronized(stateLock) {
                val accepted = callback.beginProcessing(originalFile, effectiveFile)
                if (accepted) postTransferTaskIds.add(taskId)
                accepted
            }

            override fun onExtensionCorrected(expectedExt: String, sniffedExt: String, fileBytes: Long) {
                callback.onExtensionCorrected(expectedExt, sniffedExt, fileBytes)
            }

            override fun onSuccess(filePath: String, metadataStatus: String?, metadataWarning: String?) {
                val file = File(filePath)
                if (taskId in cancelledTaskIds) {
                    finishCancelled(taskId, callback)
                    return
                }

                sidecarExecutor.execute {
                    if (taskId in cancelledTaskIds) {
                        finishCancelled(taskId, callback)
                        return@execute
                    }
                    val lyricResult = DownloadFileLocks.withFile(file) { LyricSidecarWriter.write(file, resolvedLyrics) }
                    mainHandler.post {
                        callback.onProducedFiles(file, lyricResult.savedPaths)
                        if (cancelledTaskIds.remove(taskId)) {
                            postTransferTaskIds.remove(taskId)
                            callback.onCancelled()
                            return@post
                        }
                        callback.onProgress(100, file.length(), file.length())
                        val initial = MetadataWriteResult.fromRaw(metadataStatus, metadataWarning)
                        val outcome = if (lyricResult.status == LyricSidecarStatus.FAILED) {
                            MetadataWriteResult(
                                if (initial.status == MetadataWriteStatus.SUCCESS) MetadataWriteStatus.PARTIAL else MetadataWriteStatus.FAILED,
                                listOfNotNull(initial.warning, "独立歌词文件保存失败").joinToString("；"),
                            )
                        } else initial
                        postTransferTaskIds.remove(taskId)
                        callback.onSuccess(file, lyricResult, outcome)
                    }
                }
            }

            override fun onError(error: Exception) {
                mainHandler.post {
                    cancelledTaskIds.remove(taskId)
                    postTransferTaskIds.remove(taskId)
                    callback.onFailure(error)
                }
            }

            override fun onCancelled() {
                finishCancelled(taskId, callback)
            }
        }

        DownloadTransferKernel.download(
            taskId = taskId,
            context = context,
            url = url,
            fileName = fileName,
            targetDirectory = targetDirectory,
            coverCandidates = coverCandidates,
            embedMetadata = embedMetadata || sourceInfo != null || qualityInfo != null,
            title = title,
            artist = artist,
            album = album,
            lyric = lyric,
            sourceInfo = sourceInfo,
            qualityInfo = qualityInfo,
            requestHeaders = if(localAllowed==null)musicServiceMediaHeaders(downloadSource,url)else emptyMap(),
            localAllowed = localAllowed,
            callback = kernelCallback,
        )
    }

    fun pause(taskId: String) = DownloadTransferKernel.pause(taskId)

    fun cancel(taskId: String) {
        synchronized(stateLock) {
            if (taskId in postTransferTaskIds || DownloadTransferKernel.isProcessing(taskId)) return
            cancelledTaskIds += taskId
            DownloadTransferKernel.cancel(taskId)
        }
    }

    private fun finishCancelled(taskId: String, callback: DownloadCallback) {
        cancelledTaskIds.remove(taskId)
        postTransferTaskIds.remove(taskId)
        mainHandler.post { callback.onCancelled() }
    }

    companion object {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val sidecarExecutor = Executors.newSingleThreadExecutor()
        private val stateLock = Any()
        private val postTransferTaskIds = ConcurrentHashMap.newKeySet<String>()
        private val cancelledTaskIds = ConcurrentHashMap.newKeySet<String>()

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: DownloadManager? = null

        fun getInstance(context: Context): DownloadManager {
            return instance ?: synchronized(this) {
                instance ?: DownloadManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
