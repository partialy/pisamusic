package cn.partialy.pm.ui.player.cdswitcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toBitmap
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import cn.partialy.pm.utils.SongCoverUrl
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 经典播放页唱片切歌卡片的轻量封面 + 主色取色加载器：
 * - 严格按需仅加载当前 5 个动态槽位所需曲目，不在队列规模大时批量解码；
 * - 复用 [LocalMediaCoverRepository]、[SongCoverUrl.getPlayerCoverCandidates] 与 [CoverFlowPaletteExtractor]，
 *   保证唱片盘面金属取色与现有右侧 [cn.partialy.pm.ui.player.CompactDiscView] 完全一致；
 * - 使用有界 LRU 内存缓存（最多 12 首，单张解码上限 320px），避免反复左右滑动时重复解码与取色。
 */
internal class ClassicCdArtworkLoader(
    private val context: Context,
    private val localMediaCovers: LocalMediaCoverRepository,
) {
    data class LoadedCdArtwork(
        val bitmap: Bitmap?,
        val tint: Int?,
        val isFallback: Boolean,
    )

    private val paletteExtractor = CoverFlowPaletteExtractor()
    private val cache = object : LruCache<String, LoadedCdArtwork>(MAX_CACHED_DISCS) {}
    private var fallbackArtwork: LoadedCdArtwork? = null

    fun cacheKey(song: SongInfo, localVersion: Long): String {
        val base = songIdentityKey(song)
        return if (song.type == SongType.LOCAL) "$base:v$localVersion" else base
    }

    fun getCached(song: SongInfo, localVersion: Long): LoadedCdArtwork? =
        cache.get(cacheKey(song, localVersion))

    fun getFallback(): LoadedCdArtwork {
        fallbackArtwork?.let { return it }
        val drawable = AppCompatResources.getDrawable(context, R.drawable.default_music_cover)
        val bmp = drawable?.let { extractBitmap(it) }
        val loaded = LoadedCdArtwork(bitmap = bmp, tint = null, isFallback = true)
        fallbackArtwork = loaded
        return loaded
    }

    suspend fun load(song: SongInfo, localVersion: Long): LoadedCdArtwork {
        val key = cacheKey(song, localVersion)
        cache.get(key)?.let { return it }

        val candidates: List<Any> = if (song.type == SongType.LOCAL && song.embeddedCoverArt == null) {
            buildList {
                if (song.id.isNotBlank()) add(SongCoverUrl.buildLocalCoverUrl(song.id, localVersion))
                SongCoverUrl.getRawRemoteCover(song.coverUrl).takeIf { it.isNotBlank() }?.let(::add)
            }
        } else {
            SongCoverUrl.getPlayerCoverCandidates(song)
        }

        val drawable = fetchFirstDrawable(candidates)
        if (drawable == null) {
            val fallback = getFallback()
            val tint = runCatching {
                fallback.bitmap?.let { bmp ->
                    paletteExtractor.extractColors(BitmapDrawable(context.resources, bmp)).firstOrNull()
                }
            }.getOrNull()
            val resolved = fallback.copy(tint = tint)
            cache.put(key, resolved)
            return resolved
        }

        val bitmap = withContext(Dispatchers.Default) { extractBitmap(drawable) }
        val tint = try {
            paletteExtractor.extractColors(drawable).firstOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val result = LoadedCdArtwork(bitmap = bitmap, tint = tint, isFallback = false)
        cache.put(key, result)
        return result
    }

    fun clear() {
        cache.evictAll()
        fallbackArtwork = null
    }

    private suspend fun fetchFirstDrawable(candidates: List<Any>): Drawable? {
        if (candidates.isEmpty()) return null
        val loader = context.imageLoader
        for (candidate in candidates) {
            val request = ImageRequest.Builder(context)
                .data(candidate)
                .size(DECODE_SIZE_PX, DECODE_SIZE_PX)
                .allowHardware(false)
                .build()
            val result = try {
                loader.execute(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (result is SuccessResult) {
                return result.drawable
            }
        }
        return null
    }

    private fun extractBitmap(drawable: Drawable): Bitmap =
        (drawable as? BitmapDrawable)?.bitmap
            ?: drawable.toBitmap(DECODE_SIZE_PX, DECODE_SIZE_PX)

    companion object {
        private const val MAX_CACHED_DISCS = 20
        private const val DECODE_SIZE_PX = 320
    }
}
