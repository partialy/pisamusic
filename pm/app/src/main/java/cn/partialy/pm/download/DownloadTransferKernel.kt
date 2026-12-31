package cn.partialy.pm.download

import android.content.Context
import android.os.Handler
import android.os.Looper
import cn.partialy.pm.R
import cn.partialy.pm.utils.AudioMediaScanner
import cn.partialy.pm.utils.AudioMetadataEmbedder
import okhttp3.Call
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.trace.LogTraceTag
import cn.partialy.pm.logging.trace.RequestTraceContext
import cn.partialy.pm.logging.trace.withDiagnosticTrace
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class DownloadErrorCode {
    HTTP_STATUS_ERROR,
    UNSUPPORTED_CONTENT_ENCODING,
    EMPTY_RESPONSE_BODY,
    NON_AUDIO_CONTENT_TYPE,
    RESUME_VALIDATION_FAILED,
    INVALID_HTTP_STATUS,
    CONTENT_LENGTH_EXCEEDED,
    PREMATURE_EOF,
    RESUME_RETRY_FAILED,
    INVALID_PATH,
    EXISTING_AUDIO_UNREADABLE,
    NON_AUDIO_PAYLOAD,
    AUDIO_UNREADABLE,
    METADATA_CORRUPTED_AUDIO,
    IO_ERROR,
}

class DownloadKernelException(
    val errorCode: DownloadErrorCode,
    val userMessage: String,
    val httpCode: Int? = null,
    val diagnostics: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : IOException(userMessage, cause)

data class DownloadResumeInfo(
    val etag: String?,
    val modified: String?,
    val total: Long,
    val bytes: Long,
    val fileModified: Long,
)

/**
 * Kotlin 下载传输与本地校验内核（替代原 JDownloadManager）：
 * - 严格 HTTP Range/If-Range 断点续传校验与非音频 Content-Type 拦截
 * - 落盘前音频容器嗅探与同目录同 basename 原子后缀纠偏
 * - 音频完整性校验（jaudiotagger + MediaExtractor 分级兜底）与脱敏诊断上下文
 */
object DownloadTransferKernel {
    private val executorService = Executors.newFixedThreadPool(3)
    private val client = OkHttpClient.Builder().build()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val pausedTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val processingTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val resumeInfoMap = ConcurrentHashMap<String, DownloadResumeInfo>()
    private val cancelledTaskIds = ConcurrentHashMap.newKeySet<String>()

    interface Callback {
        fun onProgress(progress: Int, downloadedBytes: Long, totalBytes: Long)
        fun onSuccess(filePath: String, metadataStatus: String?, metadataWarning: String?)
        fun onError(error: Exception)
        fun onCancelled()
        fun onPaused(bytes: Long) = Unit
        fun onProcessing(originalFile: File, effectiveFile: File): Boolean = true
        fun onCheckpoint(etag: String?, modified: String?, total: Long, fileModified: Long) = Unit
        fun onExtensionCorrected(expectedExt: String, sniffedExt: String, fileBytes: Long) = Unit
    }

    private data class TransferMeta(
        val httpCode: Int,
        val contentType: String?,
        val contentLength: Long,
        val bytesWritten: Long,
    )

    private class DownloadPausedException : Exception()
    private class DownloadCancelledException : Exception()

    fun setResumeInfo(taskId: String, info: DownloadResumeInfo) {
        resumeInfoMap[taskId] = info
    }

    fun isProcessing(taskId: String): Boolean = taskId in processingTaskIds

    fun pause(taskId: String) {
        if (taskId in processingTaskIds) return
        pausedTaskIds.add(taskId)
        activeCalls[taskId]?.cancel()
    }

    fun cancel(taskId: String) {
        if (taskId in processingTaskIds) return
        cancelledTaskIds.add(taskId)
        activeCalls[taskId]?.cancel()
    }

    fun download(
        taskId: String,
        context: Context,
        url: String,
        fileName: String,
        targetDirectory: String,
        coverCandidates: List<String>,
        embedMetadata: Boolean,
        title: String,
        artist: String,
        album: String,
        lyric: String,
        sourceInfo: String?,
        qualityInfo: String? = null,
        requestHeaders: Map<String, String>,
        callback: Callback,
        localAllowed: (() -> Boolean)? = null,
    ) {
        val diagnosticParent = RequestTraceContext.snapshot()
        executorService.execute {
            if (isCancelled(taskId)) {
                finishCancelled(taskId, callback)
                return@execute
            }
            val downloadDir = File(targetDirectory)
            val targetFile = File(downloadDir, fileName)
            val fileLock = DownloadFileLocks.lockFor(targetFile)
            synchronized(fileLock) {
                try {
                    downloadLocked(
                        context = context,
                        taskId = taskId,
                        url = url,
                        fileName = fileName,
                        coverCandidates = coverCandidates,
                        embedMetadata = embedMetadata,
                        title = title,
                        artist = artist,
                        album = album,
                        lyric = lyric,
                        sourceInfo = sourceInfo,
                        qualityInfo = qualityInfo,
                        requestHeaders = requestHeaders,
                        downloadDir = downloadDir,
                        file = targetFile,
                        callback = callback,
                        diagnosticParent = diagnosticParent,
                        localAllowed = localAllowed,
                    )
                } finally {
                    processingTaskIds.remove(taskId)
                    pausedTaskIds.remove(taskId)
                    resumeInfoMap.remove(taskId)
                    activeCalls.remove(taskId)
                    cancelledTaskIds.remove(taskId)
                }
            }
        }
    }

    private fun downloadLocked(
        context: Context,
        taskId: String,
        url: String,
        fileName: String,
        coverCandidates: List<String>,
        embedMetadata: Boolean,
        title: String,
        artist: String,
        album: String,
        lyric: String,
        sourceInfo: String?,
        qualityInfo: String?,
        requestHeaders: Map<String, String>,
        downloadDir: File,
        file: File,
        callback: Callback,
        diagnosticParent: LogTraceTag?,
        localAllowed: (() -> Boolean)?,
    ) {
        val expectedExt = getFileExtension(fileName).lowercase(Locale.ROOT)
        val partialFile = File(downloadDir, "$fileName.part")
        var activeFile = file
        var activeStaged = File(downloadDir, "$fileName.stage.${getFileExtension(fileName)}")
        var enteredProcessing = false
        val fileAlreadyExisted = file.exists()

        try {
            if (isCancelled(taskId)) {
                finishCancelled(taskId, callback)
                return
            }
            if (!downloadDir.exists()) {
                downloadDir.mkdirs()
            }
            if (partialFile.canonicalPath != partialFile.absolutePath ||
                activeStaged.canonicalPath != activeStaged.absolutePath ||
                file.canonicalPath != file.absolutePath
            ) {
                throw DownloadKernelException(
                    errorCode = DownloadErrorCode.INVALID_PATH,
                    userMessage = "下载路径包含符号链接或非规范路径",
                )
            }
            if (partialFile.exists() && !partialFile.isFile) {
                throw DownloadKernelException(
                    errorCode = DownloadErrorCode.INVALID_PATH,
                    userMessage = "临时路径不是普通文件",
                )
            }
            if (file.exists()) {
                val existingInspection = AudioMetadataVerifier.inspect(file)
                if (!existingInspection.readable) {
                    throw DownloadKernelException(
                        errorCode = DownloadErrorCode.EXISTING_AUDIO_UNREADABLE,
                        userMessage = "已有音频不可读取",
                        diagnostics = buildInspectionDiagnostics(expectedExt, existingInspection, null),
                    )
                }
                if (!callback.onProcessing(file, file)) throw DownloadPausedException()
                enteredProcessing = true
                processingTaskIds.add(taskId)
                mainHandler.post { callback.onSuccess(file.path, "SKIPPED", null) }
                return
            }

            val transferMeta = transfer(taskId, url, partialFile, expectedExt, requestHeaders, callback, diagnosticParent,localAllowed)
            if (isCancelled(taskId)) throw DownloadCancelledException()
            if (taskId in pausedTaskIds) throw DownloadPausedException()

            // 落盘前先嗅探真实容器，拦截 HTML/JSON 错误页并在安全边界内纠偏错误后缀。
            val sniffed = AudioContainerSniffer.sniff(partialFile)
            if (sniffed.isNonAudioPayload) {
                partialFile.delete()
                throw DownloadKernelException(
                    errorCode = DownloadErrorCode.NON_AUDIO_PAYLOAD,
                    userMessage = "下载内容不是有效音频",
                    httpCode = transferMeta.httpCode,
                    diagnostics = buildTransferDiagnostics(expectedExt, transferMeta, sniffed),
                )
            }

            val correctedFile = resolveCorrectedTarget(downloadDir, file, sniffed.extension)
            activeFile = correctedFile
            val activeExt = getFileExtension(activeFile.name).lowercase(Locale.ROOT)
            activeStaged = File(downloadDir, "${activeFile.name}.stage.$activeExt")
            if (activeStaged.canonicalPath != activeStaged.absolutePath) {
                throw DownloadKernelException(
                    errorCode = DownloadErrorCode.INVALID_PATH,
                    userMessage = "下载路径包含符号链接或非规范路径",
                )
            }

            val runPostTransfer: () -> Unit = {
                // 用真实音频扩展名命名临时文件，供 jaudiotagger / MediaExtractor 校验。
                Files.move(partialFile.toPath(), activeStaged.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val inspection = AudioMetadataVerifier.inspect(activeStaged)
                if (!inspection.readable) {
                    activeStaged.delete()
                    throw DownloadKernelException(
                        errorCode = DownloadErrorCode.AUDIO_UNREADABLE,
                        userMessage = "音频完整性校验失败",
                        httpCode = transferMeta.httpCode,
                        diagnostics = buildInspectionDiagnostics(expectedExt, inspection, transferMeta) +
                            mapOf("effective_ext" to activeExt),
                    )
                }

                // 在进入不可取消的 PROCESSING 前最后确认暂停/取消态；暂停时回滚为 .part 保留续传。
                if (isCancelled(taskId)) {
                    activeStaged.delete()
                    throw DownloadCancelledException()
                }
                if (taskId in pausedTaskIds) {
                    rollbackStagedToPartial(activeStaged, partialFile)
                    throw DownloadPausedException()
                }

                // 同步提交 PROCESSING（及纠偏后的目标文件名）后，处理阶段不可再暂停或取消。
                if (!callback.onProcessing(file, activeFile)) {
                    if (isCancelled(taskId)) {
                        activeStaged.delete()
                        throw DownloadCancelledException()
                    }
                    rollbackStagedToPartial(activeStaged, partialFile)
                    throw DownloadPausedException()
                }
                enteredProcessing = true
                processingTaskIds.add(taskId)

                if (activeFile != file) {
                    callback.onExtensionCorrected(expectedExt, activeExt, activeStaged.length())
                }

                var metadataStatus = "SKIPPED"
                var metadataWarning: String? = null
                if (embedMetadata && isSupportedFormat(activeExt)) {
                    val coverSupported = activeExt in setOf("mp3", "flac", "m4a", "ogg")
                    val cover = if (coverSupported) DownloadCoverFetcher.fetch(client, coverCandidates, strict = false, diagnosticParent = diagnosticParent) else null
                    if (isCancelled(taskId)) throw DownloadCancelledException()
                    val coverMissing = coverSupported && coverCandidates.isNotEmpty() && (cover == null || cover.isEmpty())
                    val coverWarning = when {
                        !coverSupported && coverCandidates.isNotEmpty() -> "当前格式不支持内嵌封面"
                        coverMissing -> "封面获取失败"
                        else -> null
                    }
                    try {
                        if (title.isBlank() && artist.isBlank() && album.isBlank() &&
                            lyric.isBlank() && (cover == null || cover.isEmpty()) &&
                            sourceInfo.isNullOrBlank() && qualityInfo.isNullOrBlank()
                        ) {
                            metadataStatus = if (coverWarning != null) "PARTIAL" else "SKIPPED"
                            metadataWarning = coverWarning
                        } else {
                            val sourceWarning = AudioMetadataEmbedder.embedSafely(
                                activeStaged, title, artist, album, lyric, cover, sourceInfo, qualityInfo,
                            )
                            metadataStatus = if (coverWarning != null || sourceWarning != null) "PARTIAL" else "SUCCESS"
                            metadataWarning = listOfNotNull(coverWarning, sourceWarning)
                                .takeIf { it.isNotEmpty() }?.joinToString("；")
                        }
                    } catch (error: Throwable) {
                        if (error is Error && error !is LinkageError) throw error
                        // 音频本身仍有效时降级为“已下载，附加信息失败”。
                        val postCheck = AudioMetadataVerifier.inspect(activeStaged)
                        if (!postCheck.readable) {
                            throw DownloadKernelException(
                                errorCode = DownloadErrorCode.METADATA_CORRUPTED_AUDIO,
                                userMessage = "标签处理后音频不可读取",
                                diagnostics = buildInspectionDiagnostics(expectedExt, postCheck, transferMeta) +
                                    mapOf("effective_ext" to activeExt),
                                cause = error,
                            )
                        }
                        metadataStatus = "FAILED"
                        metadataWarning = "歌曲标签处理失败：${error.message ?: "未知错误"}"
                    }
                } else if (embedMetadata) {
                    metadataStatus = "PARTIAL"
                    metadataWarning = "当前格式不支持内嵌标签及来源字段"
                }

                if (isCancelled(taskId)) throw DownloadCancelledException()
                Files.move(activeStaged.toPath(), activeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                // App-owned staging directories are never added to the media library.
                if (!File(downloadDir, ".nomedia").isFile) {
                    AudioMediaScanner.refresh(context, activeFile)
                }
                val finalPath = activeFile.path
                val outcome = metadataStatus
                val warning = metadataWarning
                mainHandler.post { callback.onSuccess(finalPath, outcome, warning) }
            }

            if (activeFile != file) {
                synchronized(DownloadFileLocks.lockFor(activeFile)) { runPostTransfer() }
            } else {
                runPostTransfer()
            }
        } catch (e: Exception) {
            if (!isCancelled(taskId) && (taskId in pausedTaskIds || e is DownloadPausedException)) {
                callback.onPaused(partialFile.length())
                return
            }
            // 进入 PROCESSING 后的私有 staging 产物保留用于本地恢复；校验未通过或未进入 PROCESSING 的残留一律清理。
            if (activeStaged.exists() &&
                (!File(downloadDir, ".nomedia").isFile || isCancelled(taskId) || !enteredProcessing)
            ) {
                activeStaged.delete()
            }
            if (isCancelled(taskId) || e is DownloadCancelledException) {
                if (partialFile.exists()) partialFile.delete()
                if (!fileAlreadyExisted && activeFile.exists()) {
                    activeFile.delete()
                }
                finishCancelled(taskId, callback)
                return
            }
            val formatted = context.getString(R.string.download_error_detail, e.message ?: "未知错误")
            val reported = if (e is DownloadKernelException) {
                DownloadKernelException(
                    errorCode = e.errorCode,
                    userMessage = formatted,
                    httpCode = e.httpCode,
                    diagnostics = e.diagnostics,
                    cause = e,
                )
            } else {
                DownloadKernelException(
                    errorCode = DownloadErrorCode.IO_ERROR,
                    userMessage = formatted,
                    diagnostics = mapOf("expected_ext" to expectedExt, "cause_type" to e::class.java.simpleName),
                    cause = e,
                )
            }
            mainHandler.post { callback.onError(reported) }
        }
    }

    private fun transfer(
        id: String,
        url: String,
        part: File,
        expectedExt: String,
        requestHeaders: Map<String, String>,
        callback: Callback,
        diagnosticParent: LogTraceTag?,
        localAllowed: (() -> Boolean)?,
    ): TransferMeta {
        val saved = resumeInfoMap[id]
        val offset = if (part.isFile) part.length() else 0L
        val validator = saved?.let { DownloadResumePolicy.ifRangeValidator(it.etag, it.modified) }
        var canResume = localAllowed==null && offset > 0 && saved != null && saved.bytes == offset &&
            saved.fileModified == part.lastModified() && saved.total >= offset && validator != null

        for (attempt in 0 until 2) {
            if (isCancelled(id)) throw DownloadCancelledException()
            if (id in pausedTaskIds) throw DownloadPausedException()
            val builder = Request.Builder().url(url)
            requestHeaders.forEach { (k, v) -> builder.header(k, v) }
            builder.header("Accept-Encoding", "identity")
            if (canResume && validator != null) {
                builder.header("Range", "bytes=$offset-").header("If-Range", validator)
            }
            if(localAllowed!=null&&!localAllowed())throw IOException("ACCESS_DENIED")
            val call = if(localAllowed==null)client.newCall(builder.build().withDiagnosticTrace(diagnosticParent))
                else cn.partialy.pm.customsource.security.CustomMediaTransport.newFullDownloadCall(url)
            activeCalls[id] = call
            try {
                call.execute().use { response ->
                    val code = response.code
                    val contentType = response.header("Content-Type")
                    if (code == 416 && canResume) {
                        // 长度相等不足以证明音频完整，受控重启完整请求。
                        canResume = false
                        continue
                    }
                    if (!response.isSuccessful) {
                        throw DownloadKernelException(
                            errorCode = DownloadErrorCode.HTTP_STATUS_ERROR,
                            userMessage = "HTTP $code",
                            httpCode = code,
                            diagnostics = mapOf(
                                "expected_ext" to expectedExt,
                                "http_code" to code,
                                "content_type" to sanitizeContentType(contentType),
                            ),
                        )
                    }
                    val encoding = response.header("Content-Encoding")
                    if (encoding != null && !encoding.equals("identity", ignoreCase = true)) {
                        throw DownloadKernelException(
                            errorCode = DownloadErrorCode.UNSUPPORTED_CONTENT_ENCODING,
                            userMessage = "不支持的内容编码",
                            httpCode = code,
                            diagnostics = mapOf(
                                "expected_ext" to expectedExt,
                                "http_code" to code,
                                "content_encoding" to encoding.take(32),
                            ),
                        )
                    }
                    if (AudioContainerSniffer.isNonAudioContentType(contentType)) {
                        throw DownloadKernelException(
                            errorCode = DownloadErrorCode.NON_AUDIO_CONTENT_TYPE,
                            userMessage = "服务器返回非音频内容",
                            httpCode = code,
                            diagnostics = mapOf(
                                "expected_ext" to expectedExt,
                                "http_code" to code,
                                "content_type" to sanitizeContentType(contentType),
                            ),
                        )
                    }
                    val body = response.body ?: throw DownloadKernelException(
                        errorCode = DownloadErrorCode.EMPTY_RESPONSE_BODY,
                        userMessage = "下载响应为空",
                        httpCode = code,
                        diagnostics = mapOf("expected_ext" to expectedExt, "http_code" to code),
                    )
                    val append = code == 206
                    var total = body.contentLength()
                    if (append) {
                        val validatorMatches = canResume && saved != null && DownloadResumePolicy.responseValidatorMatches(
                            saved.etag, saved.modified, response.header("ETag"), response.header("Last-Modified"),
                        )
                        total = if (canResume && saved != null) {
                            DownloadResumePolicy.validatedTotal(
                                response.header("Content-Range"), offset, saved.total, body.contentLength(), validatorMatches,
                            )
                        } else -1L
                        if (total < 0L) {
                            // 206 校验失败时禁止追加旧文件；改发无 Range 的完整请求，保守回退重下。
                            if (canResume && attempt == 0) {
                                canResume = false
                                continue
                            }
                            throw DownloadKernelException(
                                errorCode = DownloadErrorCode.RESUME_VALIDATION_FAILED,
                                userMessage = "续传资源校验失败",
                                httpCode = code,
                                diagnostics = mapOf("expected_ext" to expectedExt, "http_code" to code),
                            )
                        }
                    } else if (code != 200) {
                        throw DownloadKernelException(
                            errorCode = DownloadErrorCode.INVALID_HTTP_STATUS,
                            userMessage = "下载状态无效",
                            httpCode = code,
                            diagnostics = mapOf("expected_ext" to expectedExt, "http_code" to code),
                        )
                    }

                    val etag = response.header("ETag")
                    val modified = response.header("Last-Modified")
                    var count = if (append) offset else 0L
                    try {
                        body.byteStream().use { input ->
                            FileOutputStream(part, append).use { output ->
                                callback.onCheckpoint(etag, modified, total, part.lastModified())
                                val buffer = ByteArray(32768)
                                while (true) {
                                    if(localAllowed!=null&&!localAllowed())throw IOException("ACCESS_DENIED")
                                    val size = input.read(buffer)
                                    if(localAllowed!=null&&!localAllowed())throw IOException("ACCESS_DENIED")
                                    if (size == -1) break
                                    if (isCancelled(id)) throw DownloadCancelledException()
                                    if (id in pausedTaskIds) throw DownloadPausedException()
                                    output.write(buffer, 0, size)
                                    count += size
                                    if (total >= 0L && count > total) {
                                        throw DownloadKernelException(
                                            errorCode = DownloadErrorCode.CONTENT_LENGTH_EXCEEDED,
                                            userMessage = "下载长度超出预期",
                                            httpCode = code,
                                            diagnostics = mapOf(
                                                "expected_ext" to expectedExt,
                                                "http_code" to code,
                                                "file_bytes" to count,
                                                "content_length" to total,
                                            ),
                                        )
                                    }
                                    val progress = if (total > 0L) minOf(100L, count * 100L / total).toInt() else 0
                                    callback.onProgress(progress, count, maxOf(0L, total))
                                }
                                output.flush()
                                output.fd.sync()
                                if (total >= 0L && count != total) {
                                    throw DownloadKernelException(
                                        errorCode = DownloadErrorCode.PREMATURE_EOF,
                                        userMessage = "下载未完成",
                                        httpCode = code,
                                        diagnostics = mapOf(
                                            "expected_ext" to expectedExt,
                                            "http_code" to code,
                                            "file_bytes" to count,
                                            "content_length" to total,
                                        ),
                                    )
                                }
                            }
                        }
                    } finally {
                        callback.onCheckpoint(etag, modified, total, part.lastModified())
                    }
                    return TransferMeta(code, contentType, total, count)
                }
            } finally {
                activeCalls.remove(id, call)
            }
        }
        throw DownloadKernelException(
            errorCode = DownloadErrorCode.RESUME_RETRY_FAILED,
            userMessage = "续传重试失败",
            diagnostics = mapOf("expected_ext" to expectedExt),
        )
    }

    /**
     * 策略 1：当嗅探到的真实容器属于受支持音频且与预留扩展名不一致时，
     * 仅允许在同目录、同 basename 且无任何同名冲突文件的前提下纠偏后缀。
     */
    internal fun resolveCorrectedTarget(downloadDir: File, originalFile: File, sniffedExt: String?): File {
        val targetExt = sniffedExt?.lowercase(Locale.ROOT) ?: return originalFile
        val currentExt = getFileExtension(originalFile.name).lowercase(Locale.ROOT)
        if (targetExt == currentExt || targetExt !in AudioContainerSniffer.CORRECTABLE_AUDIO_EXTENSIONS) {
            return originalFile
        }
        val base = originalFile.nameWithoutExtension
        if (base.isBlank()) return originalFile
        val candidateName = "$base.$targetExt"
        if (candidateName.any { it == '/' || it == '\\' || it.isISOControl() }) return originalFile
        val candidate = File(downloadDir, candidateName)
        val canonicalDir = runCatching { downloadDir.canonicalFile }.getOrNull() ?: return originalFile
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return originalFile
        if (canonicalCandidate.parentFile != canonicalDir ||
            canonicalCandidate.name != candidateName ||
            Files.isSymbolicLink(candidate.toPath())
        ) {
            return originalFile
        }
        val candidatePart = File(downloadDir, "${candidate.name}.part")
        val candidateStage = File(downloadDir, "${candidate.name}.stage.$targetExt")
        if (candidate.exists() || candidatePart.exists() || candidateStage.exists()) {
            return originalFile
        }
        return candidate
    }

    private fun rollbackStagedToPartial(staged: File, partial: File) {
        if (staged.isFile && !partial.exists()) {
            runCatching { Files.move(staged.toPath(), partial.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
    }

    private fun buildTransferDiagnostics(
        expectedExt: String,
        meta: TransferMeta,
        sniffed: SniffedAudioContainer,
    ): Map<String, Any?> = linkedMapOf(
        "expected_ext" to expectedExt,
        "sniffed_ext" to sniffed.extension,
        "http_code" to meta.httpCode,
        "content_type" to sanitizeContentType(meta.contentType),
        "content_length" to meta.contentLength,
        "file_bytes" to sniffed.fileSize,
        "head_hex" to sniffed.headHex,
    )

    private fun buildInspectionDiagnostics(
        expectedExt: String,
        inspection: AudioInspectionResult,
        meta: TransferMeta?,
    ): Map<String, Any?> = linkedMapOf<String, Any?>(
        "expected_ext" to expectedExt,
        "sniffed_ext" to inspection.sniffed.extension,
        "file_bytes" to inspection.sniffed.fileSize,
        "head_hex" to inspection.sniffed.headHex,
        "failure_reason" to inspection.failureReason,
        "jaudiotagger_error" to inspection.jaudiotaggerError,
        "extractor_error" to inspection.extractorError,
    ).apply {
        if (meta != null) {
            put("http_code", meta.httpCode)
            put("content_type", sanitizeContentType(meta.contentType))
            put("content_length", meta.contentLength)
        }
    }

    private fun sanitizeContentType(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.take(64)?.takeIf { it.isNotEmpty() }

    private fun isCancelled(taskId: String): Boolean = taskId in cancelledTaskIds

    private fun finishCancelled(taskId: String, callback: Callback) {
        cancelledTaskIds.remove(taskId)
        activeCalls.remove(taskId)
        mainHandler.post { callback.onCancelled() }
    }

    private fun isSupportedFormat(extension: String): Boolean = extension in setOf(
        "mp3", "flac", "ogg", "wav", "wma", "m4a", "aiff",
    )

    private fun getFileExtension(fileName: String): String {
        val i = fileName.lastIndexOf('.')
        return if (i > 0) fileName.substring(i + 1) else ""
    }
}
