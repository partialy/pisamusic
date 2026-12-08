package cn.partialy.pm.utils

import android.annotation.SuppressLint
import android.content.Context
import cn.partialy.pm.network.musicservice.musicServiceMediaHeaders
import android.os.Handler
import android.os.Looper
import cn.partialy.pm.download.LyricSidecarWriteResult
import cn.partialy.pm.download.LyricSidecarWriter
import cn.partialy.pm.download.ResolvedDownloadLyrics
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.LyricSidecarStatus
import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.JavaUtils.JDownloadManager
import cn.partialy.pm.utils.SettingsPrefs
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class DownloadManager private constructor(private val context: Context) {

    /**
     * 下载状态回调接口
     */
    interface DownloadCallback {
        fun onProgress(progress: Int, downloadedSize: Long, totalSize: Long)
        fun onProcessing(file: File) = Unit
        fun beginProcessing(file: File): Boolean { onProcessing(file); return true }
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
     * @return 下载任务的唯一标识
     */
    fun startDownload(
        taskId: String,
        url: String,
        fileName: String,
        songInfo: SongInfo,
        resolvedLyrics: ResolvedDownloadLyrics = ResolvedDownloadLyrics.NONE,
        targetDirectory: String = DownloadPathManager.getDownloadPath(context),
        callback: DownloadCallback,
        resumeInfo: JDownloadManager.ResumeInfo? = null,
    ) {
        if (resumeInfo != null) JDownloadManager.setResumeInfo(taskId, resumeInfo)
        val embedMetadata = songInfo.type != SongType.LOCAL
        val coverCandidates = if (embedMetadata && SettingsPrefs.isWriteCoverEnabled(context)) {
            DownloadCoverFetcher.candidates(songInfo)
        } else {
            emptyList()
        }
        val sourceInfo = AudioSourceTag.value(songInfo.type, songInfo.id)
        val title = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) songInfo.name else ""
        val artist = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) songInfo.artist else ""
        val album = if (embedMetadata && SettingsPrefs.isWriteTagsEnabled(context)) (songInfo.album ?: "") else ""
        val lyric = if (embedMetadata && SettingsPrefs.isWriteLyricsEnabled(context)) {
            resolvedLyrics.embeddedText
        } else {
            ""
        }

        // 创建 Java 回调适配器
        val javaCallback = object : JDownloadManager.DownloadCallback {
            private var lastUpdateTime = 0L
            private var lastProgress = -1

            override fun onProgress(progress: Int, downloadedBytes: Long, totalBytes: Long) {
                val currentTime = System.currentTimeMillis()
                // 控制更新频率：每200ms或进度变化超过1%时更新
                if (currentTime - lastUpdateTime > 200 || abs(progress - lastProgress) > 1) {
                    lastProgress = progress
                    lastUpdateTime = currentTime
                    Handler(Looper.getMainLooper()).post {
                        callback.onProgress(
                            progress = progress,
                            downloadedSize = downloadedBytes,
                            totalSize = totalBytes
                        )
                    }
                }
            }

            override fun onPaused(bytes: Long) = callback.onPaused(bytes)
            override fun onCheckpoint(etag: String?, modified: String?, total: Long, fileModified: Long) = callback.onCheckpoint(etag, modified, total, fileModified)
            override fun onProcessing(): Boolean = synchronized(processingTaskIds) {
                val accepted = callback.beginProcessing(File(targetDirectory, fileName))
                if (accepted) processingTaskIds.add(taskId)
                accepted
            }

            override fun onSuccess(filePath: String, metadataStatus: String?, metadataWarning: String?) {
                val file = File(filePath)
                if (cancelledTaskIds.contains(taskId)) {
                    finishCancelled(taskId, callback)
                    return
                }

                sidecarExecutor.execute {
                    if (cancelledTaskIds.contains(taskId)) {
                        finishCancelled(taskId, callback)
                        return@execute
                    }
                    val lyricResult = cn.partialy.pm.download.DownloadFileLocks.withFile(file) { LyricSidecarWriter.write(file, resolvedLyrics) }
                    mainHandler.post {
                        callback.onProducedFiles(file, lyricResult.savedPaths)
                        if (cancelledTaskIds.remove(taskId)) {
                            callback.onCancelled()
                            return@post
                        }
                        // 确保最终进度为100%
                        callback.onProgress(100, file.length(), file.length())
                        val initial = MetadataWriteResult.fromRaw(metadataStatus, metadataWarning)
                        val outcome = if (lyricResult.status == LyricSidecarStatus.FAILED) {
                            MetadataWriteResult(
                                if (initial.status == MetadataWriteStatus.SUCCESS) MetadataWriteStatus.PARTIAL else MetadataWriteStatus.FAILED,
                                listOfNotNull(initial.warning, "独立歌词文件保存失败").joinToString("；"),
                            )
                        } else initial
                        processingTaskIds.remove(taskId)
                        callback.onSuccess(file, lyricResult, outcome)
                    }
                }
            }

            override fun onError(error: String) {
                Handler(Looper.getMainLooper()).post {
                    cancelledTaskIds.remove(taskId)
                    processingTaskIds.remove(taskId)
                    callback.onFailure(Exception(error))
                }
            }

            override fun onCancelled() {
                finishCancelled(taskId, callback)
            }
        }

        JDownloadManager.download(
            taskId,
            context,
            url,
            fileName,
            targetDirectory,
            coverCandidates,
            embedMetadata || sourceInfo != null,
            title,
            artist,
            album,
            lyric,
            sourceInfo,
            musicServiceMediaHeaders(songInfo.type, url),
            javaCallback,
        )
    }

    fun pause(taskId: String) = JDownloadManager.pause(taskId)

    fun cancel(taskId: String) {
        synchronized(processingTaskIds) {
            if (taskId in processingTaskIds) return
            cancelledTaskIds += taskId
            JDownloadManager.cancel(taskId)
        }
    }

    private fun finishCancelled(taskId: String, callback: DownloadCallback) {
        cancelledTaskIds.remove(taskId)
        mainHandler.post { callback.onCancelled() }
    }

    companion object {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val sidecarExecutor = Executors.newSingleThreadExecutor()
        private val processingTaskIds = ConcurrentHashMap.newKeySet<String>()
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
