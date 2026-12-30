package cn.partialy.pm.utils.imagecache

import android.content.Context
import android.net.Uri
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.utils.SongCoverUrl
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import java.io.FileNotFoundException
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * 纯内存生成本地封面 Coil `MemoryCache.Key`（零 IO），
 * 匹配 Coil 2.x 内置 `StringMapper` 转换后的 `Uri`，恢复主线程同步命中内存 Bitmap 的能力；
 * 文件签名核验延后至缓存未命中进入 [PmLocalCoverFetcher] 时执行。
 */
internal class PmLocalCoverKeyer(private val appContext: Context) : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? {
        if (!data.scheme.equals(SongCoverUrl.LOCAL_COVER_SCHEME, ignoreCase = true)) return null
        val reference = SongCoverUrl.parseLocalCoverReference(data.toString()) ?: return null
        val repo = LocalMediaCoverRepository.from(appContext)
        return "pm-local-cover:$reference:v${repo.version(reference)}:e${repo.cacheEpoch}"
    }
}

/**
 * 本地歌曲统一封面 URI 的 Coil Fetcher：
 * 优先命中进程内存路径索引 → `cover_index` 已落盘 WebP（词图匹配图 / 内嵌图缓存），
 * 仅首次未命中且非 [PARAM_CACHED_ONLY] 时一次性抽取并持久化；无图时抛 [FileNotFoundException] 交由 Coil 走 error/fallback。
 */
internal class PmLocalCoverFetcher(
    private val appContext: Context,
    private val reference: String,
    private val cachedOnly: Boolean,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val file = LocalMediaCoverRepository.from(appContext)
            .resolveCoverFile(reference, cachedOnly)
            ?: throw FileNotFoundException("No local cover")
        return SourceResult(
            source = ImageSource(file = file.toOkioPath(), fileSystem = FileSystem.SYSTEM),
            mimeType = "image/webp",
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val appContext: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (!data.scheme.equals(SongCoverUrl.LOCAL_COVER_SCHEME, ignoreCase = true)) return null
            val reference = SongCoverUrl.parseLocalCoverReference(data.toString()) ?: return null
            val cachedOnly = options.parameters.value<Boolean>(PARAM_CACHED_ONLY) == true
            return PmLocalCoverFetcher(appContext, reference, cachedOnly)
        }
    }

    companion object {
        const val PARAM_CACHED_ONLY = "pm_local_cover_cached_only"
    }
}
