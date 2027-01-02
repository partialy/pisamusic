package cn.partialy.pm.utils.imagecache

import android.content.Context
import cn.partialy.pm.logging.network.imageDiagnosticClient
import cn.partialy.pm.utils.AppStorageInspector
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.buffer
import okio.sink
import okio.source

/**
 * 通用 URL 图片缓存器：
 * - 统一托管 512 MB LRU 磁盘缓存（`cacheDir/pm_image_cache`）与全局共享 Coil `ImageLoader`；
 * - 关闭 HTTP Cache-Control 协商（`respectCacheHeaders(false)`），同一 URL 命中本地缓存直接复用，
 *   未命中再请求网络并写入本地缓存；
 * - 同时对外提供按 URL 读/写/拉取/失效的通用接口，供非 UI 业务复用同一份磁盘缓存。
 */
@OptIn(ExperimentalCoilApi::class)
object PmImageCache {

    const val MAX_DISK_CACHE_BYTES: Long = 512L * 1024L * 1024L
    private const val DISK_CACHE_DIR_NAME = "pm_image_cache"
    private const val LEGACY_COIL_CACHE_DIR_NAME = "image_cache"
    private const val MEMORY_CACHE_PERCENT = 0.25

    data class ImageCacheSnapshot(
        val usedBytes: Long,
        val maxBytes: Long = MAX_DISK_CACHE_BYTES,
    )

    @Volatile
    private var sharedDiskCache: DiskCache? = null

    @Volatile
    private var sharedImageLoader: ImageLoader? = null

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, DISK_CACHE_DIR_NAME)

    private fun legacyCacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, LEGACY_COIL_CACHE_DIR_NAME)

    fun diskCache(context: Context): DiskCache {
        return sharedDiskCache ?: synchronized(this) {
            sharedDiskCache ?: DiskCache.Builder()
                .directory(cacheDir(context))
                .maxSizeBytes(MAX_DISK_CACHE_BYTES)
                .build()
                .also { sharedDiskCache = it }
        }
    }

    /** 全局共享 ImageLoader：所有普通图片与 SVG 统一复用同一份 512 MB 磁盘缓存与内存缓存。 */
    fun imageLoader(context: Context): ImageLoader {
        return sharedImageLoader ?: synchronized(this) {
            sharedImageLoader ?: buildImageLoader(context.applicationContext)
                .also { sharedImageLoader = it }
        }
    }

    private fun buildImageLoader(appContext: Context): ImageLoader {
        val disk = diskCache(appContext)
        return ImageLoader.Builder(appContext)
            .okHttpClient(imageDiagnosticClient)
            .diskCache { disk }
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(MEMORY_CACHE_PERCENT)
                    .build()
            }
            .components {
                add(SvgDecoder.Factory())
                add(PmLocalCoverKeyer(appContext))
                add(PmLocalCoverFetcher.Factory(appContext))
            }
            .respectCacheHeaders(false)
            .build()
    }

    /** 按 URL 直接读取本地缓存字节；未命中或 URL 无效返回 null。 */
    fun readCachedBytes(context: Context, url: String): ByteArray? {
        val key = normalizeUrlKey(url) ?: return null
        return runCatching {
            diskCache(context).openSnapshot(key)?.use { snapshot ->
                snapshot.data.toFile().source().buffer().use { it.readByteArray() }
            }
        }.getOrNull()
    }

    /** 检查指定 URL 是否已有本地缓存。 */
    fun isCached(context: Context, url: String): Boolean {
        val key = normalizeUrlKey(url) ?: return false
        return runCatching {
            diskCache(context).openSnapshot(key)?.use { true } ?: false
        }.getOrDefault(false)
    }

    /**
     * 通用 URL 读取入口：先查本地缓存，命中直接返回；未命中则从网络请求并写入本地缓存。
     */
    suspend fun getOrFetchBytes(
        context: Context,
        url: String,
        forceRefresh: Boolean = false,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val key = normalizeUrlKey(url) ?: return@withContext null
        if (!forceRefresh) {
            readCachedBytes(context, key)?.let { return@withContext it }
        }
        val request = runCatching { Request.Builder().url(key).get().build() }.getOrNull()
            ?: return@withContext null
        val bytes = runCatching {
            imageDiagnosticClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.bytes()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull() ?: return@withContext null
        putBytes(context, key, bytes)
        bytes
    }

    /** 将图片字节按 URL 原子写入本地磁盘缓存。 */
    fun putBytes(context: Context, url: String, bytes: ByteArray): Boolean {
        val key = normalizeUrlKey(url) ?: return false
        if (bytes.isEmpty()) return false
        val editor = runCatching { diskCache(context).openEditor(key) }.getOrNull() ?: return false
        return try {
            editor.data.toFile().sink().buffer().use { sink ->
                sink.write(bytes)
            }
            editor.commit()
            true
        } catch (_: Throwable) {
            runCatching { editor.abort() }
            false
        }
    }

    /** 按 URL 精准失效内存与磁盘缓存（例如头像更新后强制刷新）。 */
    fun evict(context: Context, url: String) {
        val key = normalizeUrlKey(url) ?: return
        runCatching { sharedDiskCache?.remove(key) }
        runCatching { sharedImageLoader?.memoryCache?.remove(MemoryCache.Key(key)) }
    }

    /** 在 IO 线程统计现存文件，避免磁盘缓存索引仍计入已被系统清理的条目。 */
    fun snapshot(context: Context): ImageCacheSnapshot {
        return ImageCacheSnapshot(
            usedBytes = AppStorageInspector.directorySize(cacheDir(context)) +
                AppStorageInspector.directorySize(legacyCacheDir(context)),
            maxBytes = MAX_DISK_CACHE_BYTES,
        )
    }

    /** 清空所有图片内存与磁盘缓存（同步清理旧版默认缓存目录）。 */
    fun clear(context: Context) {
        runCatching { sharedImageLoader?.memoryCache?.clear() }
        val disk = sharedDiskCache
        if (disk != null) {
            runCatching { disk.clear() }
        } else {
            runCatching { cacheDir(context).deleteRecursively() }
        }
        runCatching { legacyCacheDir(context).deleteRecursively() }
    }

    internal fun normalizeUrlKey(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return trimmed
    }
}

/** 私有附件仅随当前视图持有，禁止按公开 URL 跨账号命中共享缓存。 */
internal fun ImageRequest.Builder.disableSharedImageCache() = apply {
    memoryCachePolicy(CachePolicy.DISABLED)
    diskCachePolicy(CachePolicy.DISABLED)
}
