package cn.partialy.pm.im

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import cn.partialy.pm.network.cloudmusic.CloudMusicUploadRequestBody
import cn.partialy.pm.network.storage.storageUploadRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ImPreparedAttachment(
    val kind: String,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val ext: String,
    val fileSize: Long,
    val preparedBytes: ByteArray? = null,
    val width: Int? = null,
    val height: Int? = null,
    val isOriginal: Boolean? = null,
)

/**
 * 联系作者 IM 附件预处理与 R2/七牛公开桶直传上传器：
 * - 图片默认按 WebP 90% 质量 + 最长边 1920px 压缩，GIF / SVG / <300KB 或勾选原图自动跳过压缩；
 * - 文件支持流式读取与 R2 MULTIPART 分片直传（单分片失败自动重试 3 次，大文件不占整包内存）。
 */
@Singleton
class ImAttachmentUploader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ImRepository,
    @Named("cloud_asset_okhttp") private val uploadClient: OkHttpClient,
) {
    private val contentResolver = context.contentResolver

    suspend fun inspectAndPrepare(
        uri: Uri,
        kind: String,
        sendOriginal: Boolean,
        policy: ImAttachmentPolicyDto,
    ): ImPreparedAttachment = withContext(Dispatchers.IO) {
        val meta = queryUriMeta(uri, kind)
        val preError = ImAttachmentHelper.validateAttachment(
            kind = kind,
            fileName = meta.fileName,
            mimeType = meta.mimeType,
            fileSize = meta.fileSize,
            policy = policy,
        )
        if (preError != null) {
            throw ImApiException(httpStatus = 400, errorCode = ImErrorCodes.IM_INVALID_PARAM, message = preError)
        }

        if (kind == ImMessageType.FILE) {
            return@withContext ImPreparedAttachment(
                kind = ImMessageType.FILE,
                uri = uri,
                displayName = meta.fileName,
                mimeType = meta.mimeType.ifBlank { "application/octet-stream" },
                ext = meta.ext,
                fileSize = meta.fileSize,
                preparedBytes = null,
                width = null,
                height = null,
                isOriginal = null,
            )
        }

        val skipCompress = ImAttachmentHelper.shouldSkipImageCompression(
            ext = meta.ext,
            mimeType = meta.mimeType,
            fileSize = meta.fileSize,
            sendOriginal = sendOriginal,
            policy = policy,
        )

        if (skipCompress) {
            val dims = readImageDimensions(uri)
            return@withContext ImPreparedAttachment(
                kind = ImMessageType.IMAGE,
                uri = uri,
                displayName = meta.fileName,
                mimeType = meta.mimeType.ifBlank { mimeForImageExt(meta.ext) },
                ext = meta.ext,
                fileSize = meta.fileSize,
                preparedBytes = null,
                width = dims.first,
                height = dims.second,
                isOriginal = true,
            )
        }

        val compressed = runInterruptible(Dispatchers.IO) {
            compressImageToWebp(uri, meta.fileName, meta.fileSize)
        }
        if (compressed != null) {
            val postErr = ImAttachmentHelper.validateAttachment(
                kind = ImMessageType.IMAGE,
                fileName = compressed.displayName,
                mimeType = compressed.mimeType,
                fileSize = compressed.fileSize,
                policy = policy,
            )
            if (postErr != null) {
                throw ImApiException(httpStatus = 400, errorCode = ImErrorCodes.IM_INVALID_PARAM, message = postErr)
            }
            return@withContext compressed
        }

        val dims = readImageDimensions(uri)
        ImPreparedAttachment(
            kind = ImMessageType.IMAGE,
            uri = uri,
            displayName = meta.fileName,
            mimeType = meta.mimeType.ifBlank { mimeForImageExt(meta.ext) },
            ext = meta.ext,
            fileSize = meta.fileSize,
            preparedBytes = null,
            width = dims.first,
            height = dims.second,
            isOriginal = true,
        )
    }

    suspend fun upload(
        conversationId: String,
        prepared: ImPreparedAttachment,
        onProgress: (Int) -> Unit,
    ): ImAttachmentCompleteDto {
        onProgress(0)
        val token = repository.createAttachmentToken(
            conversationId = conversationId,
            kind = prepared.kind,
            fileName = prepared.displayName,
            fileSize = prepared.fileSize,
            mimeType = prepared.mimeType,
        )
        val sessionId = token.sessionId?.trim().orEmpty()
        require(sessionId.isNotEmpty()) { "缺少上传会话标识" }

        try {
            if (token.method == "MULTIPART") {
                uploadMultipart(token, sessionId, prepared, onProgress)
            } else {
                uploadSingle(token, sessionId, prepared, onProgress)
            }
        } catch (err: Exception) {
            repository.abortStorageUpload(sessionId)
            throw err
        }

        onProgress(99)
        val completed = repository.completeAttachmentUpload(
            conversationId = conversationId,
            kind = prepared.kind,
            sessionId = sessionId,
            fileName = prepared.displayName,
            width = prepared.width,
            height = prepared.height,
            isOriginal = prepared.isOriginal,
        )
        onProgress(100)
        return completed
    }

    private suspend fun uploadSingle(
        initialTicket: ImAttachmentTokenDto,
        sessionId: String,
        prepared: ImPreparedAttachment,
        onProgress: (Int) -> Unit,
    ) {
        var ticket = initialTicket
        var lastError: Exception? = null
        val maxAttempts = if (ticket.method == "PUT") 3 else 1
        for (attempt in 1..maxAttempts) {
            if (attempt > 1 || (ticket.expiresAt != null && ticket.expiresAt!! < System.currentTimeMillis() + 5_000L)) {
                if (ticket.method == "PUT") {
                    ticket = repository.renewStorageUpload(sessionId)
                }
            }
            try {
                executeUploadRequest(
                    ticket = ticket,
                    prepared = prepared,
                    offset = 0L,
                    size = prepared.fileSize,
                    wholeObject = true,
                ) { pct ->
                    onProgress((pct * 98 / 100).coerceIn(0, 98))
                }
                return
            } catch (err: IOException) {
                lastError = err
            }
        }
        throw lastError ?: IOException("对象上传失败")
    }

    private suspend fun uploadMultipart(
        ticket: ImAttachmentTokenDto,
        sessionId: String,
        prepared: ImPreparedAttachment,
        onProgress: (Int) -> Unit,
    ) {
        val partSize = checkNotNull(ticket.partSize).also { check(it > 0L) { "分片大小无效" } }
        val partCount = checkNotNull(ticket.partCount).also {
            check(it in 1..10_000 && (prepared.fileSize + partSize - 1L) / partSize == it.toLong()) { "分片数量声明无效" }
        }

        for (part in 1..partCount) {
            val offset = (part - 1).toLong() * partSize
            val size = minOf(partSize, prepared.fileSize - offset)
            var failure: Exception? = null
            for (attempt in 1..3) {
                val signed = repository.storageUploadParts(sessionId, listOf(part))
                    .single { it.partNumber == part }
                try {
                    executeUploadRequest(
                        ticket = ticket.copy(method = "PUT", uploadUrl = signed.uploadUrl, headers = null),
                        prepared = prepared,
                        offset = offset,
                        size = size,
                        wholeObject = false,
                    ) { partPct ->
                        val uploadedBytes = offset + size * partPct / 100L
                        val overall = ((uploadedBytes * 98L) / prepared.fileSize).toInt().coerceIn(0, 98)
                        onProgress(overall)
                    }
                    failure = null
                    break
                } catch (err: IOException) {
                    failure = err
                }
            }
            failure?.let { throw it }
        }
    }

    private suspend fun executeUploadRequest(
        ticket: ImAttachmentTokenDto,
        prepared: ImPreparedAttachment,
        offset: Long,
        size: Long,
        wholeObject: Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val callRef = AtomicReference<Call?>()
        val requestBody = CloudMusicUploadRequestBody(
            contentResolver = contentResolver,
            uri = prepared.uri,
            size = size,
            mediaType = if (ticket.method == "PUT") {
                ticket.headers?.get("Content-Type")?.toMediaTypeOrNull()
            } else {
                prepared.mimeType.toMediaTypeOrNull()
            },
            isCallCanceled = { callRef.get()?.isCanceled() == true },
            onProgress = onProgress,
            offset = offset,
            checkEndOfFile = wholeObject,
            preparedBytes = prepared.preparedBytes,
        )
        val request = storageUploadRequest(
            uploadUrl = ticket.uploadUrl,
            method = ticket.method,
            headers = ticket.headers,
            uploadToken = ticket.uploadToken,
            key = ticket.key,
            fileName = prepared.displayName,
            body = requestBody,
        )

        suspendCancellableCoroutine<Unit> { cont ->
            val call = uploadClient.newCall(request)
            callRef.set(call)
            cont.invokeOnCancellation {
                requestBody.cancel()
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            IOException(if (call.isCanceled()) "上传已取消" else "上传网络异常：${e.message.orEmpty()}", e),
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!cont.isActive) return
                        if (response.isSuccessful || (ticket.method == "PUT" && wholeObject && response.code == 412)) {
                            cont.resume(Unit)
                            return
                        }
                        val rawBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        val providerMsg = runCatching { JSONObject(rawBody).optString("error") }.getOrDefault("").trim()
                        cont.resumeWithException(
                            IOException(providerMsg.ifBlank { "文件上传失败（HTTP ${response.code}）" }),
                        )
                    }
                }
            })
        }
    }

    private data class UriMeta(
        val fileName: String,
        val mimeType: String,
        val ext: String,
        val fileSize: Long,
    )

    private fun queryUriMeta(uri: Uri, kind: String): UriMeta {
        var displayName = ""
        var reportedSize = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx).orEmpty().trim()
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) reportedSize = cursor.getLong(sizeIdx)
            }
        }
        val mime = contentResolver.getType(uri).orEmpty().trim()
        if (displayName.isEmpty()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
        }
        val ext = ImAttachmentHelper.extractExtension(displayName, mime)
        val safeName = displayName.ifBlank {
            if (kind == ImMessageType.IMAGE) "image.${ext.ifBlank { "jpg" }}" else "file${if (ext.isNotEmpty()) ".$ext" else ""}"
        }
        val finalSize = if (reportedSize > 0L) {
            reportedSize
        } else {
            runCatching {
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L).takeIf { it > 0L } ?: measureStreamSize(uri)
        }
        return UriMeta(
            fileName = safeName,
            mimeType = mime.ifBlank { if (kind == ImMessageType.IMAGE) mimeForImageExt(ext) else "application/octet-stream" },
            ext = ext,
            fileSize = finalSize,
        )
    }

    private fun measureStreamSize(uri: Uri): Long {
        var total = 0L
        val buf = ByteArray(32 * 1024)
        contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
            }
        }
        return total
    }

    private fun readImageDimensions(uri: Uri): Pair<Int?, Int?> {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val rawW = opts.outWidth.takeIf { it > 0 } ?: return@runCatching null to null
            val rawH = opts.outHeight.takeIf { it > 0 } ?: return@runCatching null to null
            val rotated = runCatching {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val orientation = ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                    orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                        orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                        orientation == ExifInterface.ORIENTATION_TRANSVERSE
                } ?: false
            }.getOrDefault(false)
            if (rotated) rawH to rawW else rawW to rawH
        }.getOrDefault(null to null)
    }

    private fun compressImageToWebp(uri: Uri, originalName: String, originalSize: Long): ImPreparedAttachment? {
        return runCatching {
            val source = ImageDecoder.createSource(contentResolver, uri)
            var targetW = 0
            var targetH = 0
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val origW = info.size.width.coerceAtLeast(1)
                val origH = info.size.height.coerceAtLeast(1)
                val longEdge = max(origW, origH)
                if (longEdge > ImAttachmentHelper.IMAGE_COMPRESS_MAX_EDGE) {
                    val ratio = ImAttachmentHelper.IMAGE_COMPRESS_MAX_EDGE.toFloat() / longEdge.toFloat()
                    targetW = max(1, (origW * ratio).roundToInt())
                    targetH = max(1, (origH * ratio).roundToInt())
                    decoder.setTargetSize(targetW, targetH)
                } else {
                    targetW = origW
                    targetH = origH
                }
            }
            try {
                val out = ByteArrayOutputStream()
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                val encoded = bitmap.compress(format, ImAttachmentHelper.IMAGE_COMPRESS_QUALITY, out)
                if (!encoded) return@runCatching null
                val bytes = out.toByteArray()
                if (bytes.isEmpty() || bytes.size.toLong() >= originalSize) return@runCatching null
                val baseName = originalName.substringBeforeLast('.', originalName).ifBlank { "image" }
                ImPreparedAttachment(
                    kind = ImMessageType.IMAGE,
                    uri = uri,
                    displayName = "$baseName.webp",
                    mimeType = "image/webp",
                    ext = "webp",
                    fileSize = bytes.size.toLong(),
                    preparedBytes = bytes,
                    width = bitmap.width.takeIf { it > 0 } ?: targetW.takeIf { it > 0 },
                    height = bitmap.height.takeIf { it > 0 } ?: targetH.takeIf { it > 0 },
                    isOriginal = false,
                )
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    private fun mimeForImageExt(ext: String): String = when (ext.lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "svg" -> "image/svg+xml"
        else -> "image/webp"
    }
}
