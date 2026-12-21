package cn.partialy.pm.ui.player.font

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.FontFamily
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.logging.network.diagnostic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class LyricFontManager private constructor(private val appContext: Context) {
    private val store = LyricFontStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val versionSeq = AtomicLong(1L)
    private val listeners = CopyOnWriteArraySet<(ActiveLyricTypeface) -> Unit>()
    private val inFlightDownloads = ConcurrentHashMap<String, Boolean>()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .diagnostic("lyric_font")
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _activeTypeface = MutableStateFlow(ActiveLyricTypeface.SYSTEM)
    val activeTypeface: StateFlow<ActiveLyricTypeface> = _activeTypeface.asStateFlow()

    private val _catalogState = MutableStateFlow(
        LyricFontCatalogState(
            remoteItems = store.readCatalogCache(),
            installedRecords = store.readInstalledRecords().associateBy { it.id },
            activeFontId = store.readActiveFontId(),
        ),
    )
    val catalogState: StateFlow<LyricFontCatalogState> = _catalogState.asStateFlow()

    init {
        val initialId = store.readActiveFontId()
        if (initialId.isNotEmpty()) {
            scope.launch {
                val record = store.readInstalledRecords().firstOrNull { it.id == initialId }
                if (record == null) {
                    resetToSystemFallback()
                } else {
                    val loaded = decodeActiveTypeface(record)
                    if (loaded == null) {
                        resetToSystemFallback()
                    } else {
                        publishActiveTypeface(loaded)
                    }
                }
            }
        }
    }

    fun currentActiveTypeface(): ActiveLyricTypeface = _activeTypeface.value

    fun addListener(listener: (ActiveLyricTypeface) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (ActiveLyricTypeface) -> Unit) {
        listeners.remove(listener)
    }

    suspend fun refreshCatalog() = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.SYSTEM_SERVICE_BASE_URL.trimEnd('/')
        if (baseUrl.isBlank()) return@withContext
        _catalogState.update { it.copy(isRefreshing = true, errorMessage = null) }

        val fullUrl = "$baseUrl/api/client/lyric-fonts/catalog?offset=0&limit=100"
        val request = Request.Builder().url(fullUrl).get().build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("获取字体列表失败（HTTP ${response.code}）")
                }
                val body = response.body?.string().orEmpty()
                val root = JSONObject(body)
                if (!root.optBoolean("success", false)) {
                    throw IOException(root.optString("msg").ifBlank { "获取字体列表失败" })
                }
                val listArr = root.optJSONObject("data")?.optJSONArray("list")
                val parsed = buildList {
                    if (listArr != null) {
                        for (i in 0 until listArr.length()) {
                            val obj = listArr.optJSONObject(i) ?: continue
                            val id = obj.optString("id").trim()
                            val reg = parseRemoteFile(baseUrl, obj.optJSONObject("regular")) ?: continue
                            if (id.isEmpty()) continue
                            add(
                                RemoteLyricFontDto(
                                    id = id,
                                    name = obj.optString("name", id),
                                    author = obj.optString("author"),
                                    license = obj.optString("license"),
                                    description = obj.optString("description"),
                                    previewText = obj.optString("previewText"),
                                    sortOrder = obj.optInt("sortOrder", 0),
                                    updatedAt = obj.optLong("updatedAt", 0L),
                                    regular = reg,
                                    bold = parseRemoteFile(baseUrl, obj.optJSONObject("bold")),
                                ),
                            )
                        }
                    }
                }
                store.writeCatalogCache(parsed)
                _catalogState.update { curr ->
                    curr.copy(
                        remoteItems = parsed,
                        installedRecords = store.readInstalledRecords().associateBy { it.id },
                        isRefreshing = false,
                        errorMessage = null,
                    )
                }
            }
        } catch (e: Exception) {
            _catalogState.update { curr ->
                curr.copy(
                    isRefreshing = false,
                    errorMessage = e.message ?: "刷新字体列表失败",
                )
            }
        }
    }

    suspend fun downloadFont(item: RemoteLyricFontDto): Result<InstalledLyricFontRecord> = withContext(Dispatchers.IO) {
        if (inFlightDownloads.putIfAbsent(item.id, true) != null) {
            return@withContext Result.failure(IllegalStateException("该字体正在下载中"))
        }
        val safeId = LyricFontStore.sanitizeId(item.id)
        val targetDir = store.fontDir(safeId).apply { mkdirs() }
        val regTmp = File(targetDir, "regular.${item.regular.format.ifBlank { "ttf" }}.part")
        val boldTmp = item.bold?.let { File(targetDir, "bold.${it.format.ifBlank { "ttf" }}.part") }
        try {
            val totalExpected = (item.regular.sizeBytes + (item.bold?.sizeBytes ?: 0L)).coerceAtLeast(1L)
            var completedBefore = 0L
            updateDownloadProgress(item.id, 0)

            val regSha = downloadFile(item.regular.url, regTmp, item.regular.sha256) { bytes ->
                val pct = (((completedBefore + bytes).toDouble() / totalExpected.toDouble()) * 100.0)
                    .roundToInt().coerceIn(0, 99)
                updateDownloadProgress(item.id, pct)
            }
            if (!LyricFontStore.verifyDecodableTypeface(regTmp)) {
                throw IOException("字体文件校验失败，系统无法解析")
            }
            completedBefore += regTmp.length()

            var boldSha: String? = null
            var boldFinalName: String? = null
            var boldSize = 0L
            if (item.bold != null && boldTmp != null) {
                boldSha = downloadFile(item.bold.url, boldTmp, item.bold.sha256) { bytes ->
                    val pct = (((completedBefore + bytes).toDouble() / totalExpected.toDouble()) * 100.0)
                        .roundToInt().coerceIn(0, 99)
                    updateDownloadProgress(item.id, pct)
                }
                if (!LyricFontStore.verifyDecodableTypeface(boldTmp)) {
                    throw IOException("粗体字体文件校验失败，系统无法解析")
                }
                boldFinalName = "bold.${item.bold.format.ifBlank { "ttf" }}"
                boldSize = boldTmp.length()
            }

            val regFinalName = "regular.${item.regular.format.ifBlank { "ttf" }}"
            val regFinal = File(targetDir, regFinalName)
            replaceFile(regTmp, regFinal)
            if (boldTmp != null && boldFinalName != null) {
                replaceFile(boldTmp, File(targetDir, boldFinalName))
            }

            val record = InstalledLyricFontRecord(
                id = safeId,
                name = item.name,
                author = item.author,
                license = item.license,
                description = item.description,
                previewText = item.previewText,
                source = LyricFontSource.REMOTE,
                regularFileName = regFinalName,
                regularSha256 = regSha,
                regularSizeBytes = regFinal.length(),
                boldFileName = boldFinalName,
                boldSha256 = boldSha,
                boldSizeBytes = boldSize,
                installedAt = System.currentTimeMillis(),
            )
            store.saveInstalledRecord(record)
            _catalogState.update { curr ->
                curr.copy(
                    installedRecords = store.readInstalledRecords().associateBy { it.id },
                    downloadProgress = curr.downloadProgress - item.id,
                )
            }
            Result.success(record)
        } catch (e: Exception) {
            regTmp.delete()
            boldTmp?.delete()
            _catalogState.update { curr ->
                curr.copy(downloadProgress = curr.downloadProgress - item.id)
            }
            Result.failure(e)
        } finally {
            inFlightDownloads.remove(item.id)
        }
    }

    suspend fun importLocalFont(uri: Uri): Result<InstalledLyricFontRecord> = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "本地字体.ttf"
        val lower = displayName.lowercase()
        val fontId = "local-${UUID.randomUUID().toString().take(8)}"
        val targetDir = store.fontDir(fontId).apply { mkdirs() }
        val tmpFile = File(targetDir, "import.part")
        try {
            val resolver = appContext.contentResolver
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > LyricFontStore.MAX_FONT_BYTES) {
                            throw IOException("字体文件超过 25 MiB 上限")
                        }
                        output.write(buf, 0, read)
                    }
                    if (total < 4L) {
                        throw IOException("文件内容为空或已损坏")
                    }
                }
            } ?: throw IOException("无法读取所选字体文件")

            val detected = LyricFontStore.detectFontFormat(tmpFile)
                ?: throw IOException("不支持的字体格式，请选择有效的 .ttf 或 .otf 文件")
            if (!LyricFontStore.verifyDecodableTypeface(tmpFile)) {
                throw IOException("系统无法解析该字体文件")
            }

            val finalName = "regular.$detected"
            val finalFile = File(targetDir, finalName)
            replaceFile(tmpFile, finalFile)
            val sha = LyricFontStore.computeSha256(finalFile)
            val cleanName = displayName
                .replace(Regex("\\.(ttf|otf)$", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { if (lower.endsWith(".otf")) "本地 OTF 字体" else "本地 TTF 字体" }

            val record = InstalledLyricFontRecord(
                id = fontId,
                name = cleanName,
                author = "本地导入",
                license = "个人本地文件",
                description = "从设备本地导入的字体文件",
                previewText = "",
                source = LyricFontSource.LOCAL_IMPORT,
                regularFileName = finalName,
                regularSha256 = sha,
                regularSizeBytes = finalFile.length(),
                boldFileName = null,
                boldSha256 = null,
                boldSizeBytes = 0L,
                installedAt = System.currentTimeMillis(),
            )
            store.saveInstalledRecord(record)
            _catalogState.update { curr ->
                curr.copy(installedRecords = store.readInstalledRecords().associateBy { it.id })
            }
            selectFont(record.id)
            Result.success(record)
        } catch (e: Exception) {
            tmpFile.delete()
            runCatching { targetDir.deleteRecursively() }
            Result.failure(e)
        }
    }

    fun selectFont(fontId: String) {
        val trimmed = fontId.trim()
        if (trimmed.isEmpty()) {
            store.writeActiveFontId("")
            _catalogState.update { it.copy(activeFontId = "") }
            publishActiveTypeface(ActiveLyricTypeface.SYSTEM.copy(version = versionSeq.incrementAndGet()))
            return
        }
        scope.launch {
            val record = store.readInstalledRecords().firstOrNull { it.id == trimmed }
            if (record == null) {
                resetToSystemFallback()
                return@launch
            }
            val loaded = decodeActiveTypeface(record)
            if (loaded == null) {
                resetToSystemFallback()
                return@launch
            }
            store.writeActiveFontId(record.id)
            _catalogState.update { it.copy(activeFontId = record.id) }
            publishActiveTypeface(loaded)
        }
    }

    fun deleteFont(fontId: String) {
        scope.launch {
            if (store.readActiveFontId() == fontId) {
                store.writeActiveFontId("")
                publishActiveTypeface(ActiveLyricTypeface.SYSTEM.copy(version = versionSeq.incrementAndGet()))
            }
            store.deleteInstalledRecord(fontId)
            _catalogState.update { curr ->
                curr.copy(
                    installedRecords = store.readInstalledRecords().associateBy { it.id },
                    activeFontId = store.readActiveFontId(),
                )
            }
        }
    }

    private fun resetToSystemFallback() {
        store.writeActiveFontId("")
        _catalogState.update { it.copy(activeFontId = "") }
        publishActiveTypeface(ActiveLyricTypeface.SYSTEM.copy(version = versionSeq.incrementAndGet()))
    }

    private fun decodeActiveTypeface(record: InstalledLyricFontRecord): ActiveLyricTypeface? = runCatching {
        val regFile = store.regularFile(record)
        if (!regFile.isFile) return null
        val regTf = Typeface.createFromFile(regFile) ?: return null
        val boldFile = store.boldFile(record)?.takeIf { it.isFile }
        val dedicatedBold = boldFile?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
        val boldTf = dedicatedBold ?: runCatching { Typeface.create(regTf, 700, false) }.getOrNull() ?: regTf
        ActiveLyricTypeface(
            fontId = record.id,
            displayName = record.name,
            regular = regTf,
            bold = boldTf,
            hasDedicatedBold = dedicatedBold != null,
            composeFontFamily = FontFamily(regTf),
            version = versionSeq.incrementAndGet(),
        )
    }.getOrNull()

    private fun publishActiveTypeface(font: ActiveLyricTypeface) {
        _activeTypeface.value = font
        mainHandler.post {
            listeners.forEach { it(font) }
        }
    }

    private fun updateDownloadProgress(fontId: String, percent: Int) {
        _catalogState.update { curr ->
            if (curr.downloadProgress[fontId] == percent) curr
            else curr.copy(downloadProgress = curr.downloadProgress + (fontId to percent))
        }
    }

    private fun downloadFile(
        url: String,
        dest: File,
        expectedSha256: String,
        onBytes: (Long) -> Unit,
    ): String {
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("下载字体失败（HTTP ${response.code}）")
            }
            val body = response.body ?: throw IOException("下载响应为空")
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(32 * 1024)
                var total = 0L
                var lastReport = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > LyricFontStore.MAX_FONT_BYTES) {
                            throw IOException("下载文件超过 25 MiB 上限")
                        }
                        output.write(buf, 0, read)
                        if (total - lastReport >= 64 * 1024) {
                            lastReport = total
                            onBytes(total)
                        }
                    }
                }
                onBytes(total)
            }
        }
        val detected = LyricFontStore.detectFontFormat(dest)
            ?: throw IOException("下载内容不是有效的 TTF/OTF 字体")
        if (detected.isBlank()) throw IOException("字体格式异常")
        val actualSha = LyricFontStore.computeSha256(dest)
        if (expectedSha256.isNotBlank() && !actualSha.equals(expectedSha256, ignoreCase = true)) {
            throw IOException("字体文件校验值不匹配，请重试")
        }
        return actualSha
    }

    private fun replaceFile(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun parseRemoteFile(baseUrl: String, obj: JSONObject?): RemoteLyricFontFile? {
        if (obj == null) return null
        val rawUrl = obj.optString("url").trim()
        if (rawUrl.isEmpty()) return null
        val resolvedUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            baseUrl + if (rawUrl.startsWith("/")) rawUrl else "/$rawUrl"
        }
        return RemoteLyricFontFile(
            url = resolvedUrl,
            sha256 = obj.optString("sha256").trim(),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            format = obj.optString("format", "ttf").trim().lowercase(),
        )
    }

    companion object {
        @Volatile
        private var instance: LyricFontManager? = null

        fun getInstance(context: Context): LyricFontManager {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: LyricFontManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
