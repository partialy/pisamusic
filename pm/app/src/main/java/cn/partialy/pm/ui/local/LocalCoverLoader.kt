package cn.partialy.pm.ui.local

import android.content.Context
import android.graphics.Color
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.imagecache.PmImageCache
import cn.partialy.pm.utils.imagecache.PmLocalCoverFetcher
import coil.dispose
import coil.load
import coil.request.ImageRequest
import coil.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal fun ImageView.showLocalFolderCover() {
    dispose()
    setBackgroundResource(R.drawable.bg_pm_local_music_gradient_pill)
    scaleType = ImageView.ScaleType.CENTER
    val icon = AppCompatResources.getDrawable(context, R.drawable.ic_local_music_folder)?.mutate()
    icon?.setTint(Color.WHITE)
    setImageDrawable(icon)
}

internal class LocalCoverLoader(context: Context, private val scope: CoroutineScope) {
    private val repository = LocalMediaCoverRepository.from(context)
    private val imageLoader = PmImageCache.imageLoader(context)

    fun bind(view: ImageView, reference: String, thumbnailSizePx: Int? = null): Job {
        loadInto(
            view = view,
            reference = reference,
            version = repository.version(reference),
            thumbnailSizePx = thumbnailSizePx,
            keepExisting = false,
        )
        return scope.launch {
            repository.observeVersion(reference)
                .drop(1)
                .collectLatest { (version, _) ->
                    loadInto(
                        view = view,
                        reference = reference,
                        version = version,
                        thumbnailSizePx = thumbnailSizePx,
                        keepExisting = true,
                    )
                }
        }
    }

    private fun loadInto(
        view: ImageView,
        reference: String,
        version: Long,
        thumbnailSizePx: Int?,
        keepExisting: Boolean,
    ) {
        view.load(SongCoverUrl.buildLocalCoverUrl(reference, version), imageLoader) {
            if (keepExisting && view.drawable != null) {
                placeholder(view.drawable)
            } else {
                placeholder(R.drawable.default_music_cover)
            }
            error(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
            crossfade(false)
            if (thumbnailSizePx != null) {
                size(thumbnailSizePx)
                scale(Scale.FILL)
            }
        }
    }

    fun clear() = repository.clearReadCache()
    suspend fun cover(reference: String) = repository.readReference(reference)

    companion object {
        const val SONG_ROW_HEIGHT_DP = 60
        private const val SONG_COVER_SIZE_DP = 46
        private const val MAX_FIRST_SCREEN_ROWS = 18

        fun songCoverSizePx(context: Context): Int =
            (SONG_COVER_SIZE_DP * context.resources.displayMetrics.density + 0.5f).toInt()

        suspend fun preloadFirstScreen(context: Context, references: List<String>) = coroutineScope {
            val app = context.applicationContext
            val repository = LocalMediaCoverRepository.from(app)
            val loader = PmImageCache.imageLoader(app)
            val sizePx = songCoverSizePx(context)
            val screenHeight = context.resources.configuration.screenHeightDp
            val rows = (screenHeight / SONG_ROW_HEIGHT_DP + 1).coerceIn(1, MAX_FIRST_SCREEN_ROWS)
            references.take(rows).distinct().map { reference ->
                async {
                    val version = repository.version(reference)
                    loader.execute(
                        ImageRequest.Builder(app)
                            .data(SongCoverUrl.buildLocalCoverUrl(reference, version))
                            .size(sizePx)
                            .scale(Scale.FILL)
                            .setParameter(PmLocalCoverFetcher.PARAM_CACHED_ONLY, true, memoryCacheKey = null)
                            .build(),
                    )
                }
            }.awaitAll()
            Unit
        }
    }
}
