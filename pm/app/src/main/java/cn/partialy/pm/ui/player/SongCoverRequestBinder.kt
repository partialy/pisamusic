package cn.partialy.pm.ui.player

import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.utils.SongCoverUrl
import coil.imageLoader
import coil.request.Disposable
import coil.request.ImageRequest
import kotlin.math.roundToInt

/** 封面请求独立于经典舞台的可见性与测量；所有舞台共享最终原图。 */
internal class SongCoverRequestBinder(
    private val view: ImageView,
    private val onArtworkChanged: (Drawable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var request: Disposable? = null
    private var generation = 0
    private var disposed = false
    private var artwork: Drawable? = null

    fun bind(song: SongInfo?, crossfade: Boolean) {
        if (disposed) return
        val token = ++generation
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        val candidates = song?.let(SongCoverUrl::getPlayerCoverCandidates).orEmpty()
        if (candidates.isEmpty()) {
            showFallback(token)
        } else {
            if (view.drawable == null) showFallback(token)
            load(candidates, 0, token, crossfade)
        }
    }

    private fun load(candidates: List<Any>, index: Int, token: Int, crossfade: Boolean) {
        if (disposed || token != generation) return
        val metrics = view.resources.displayMetrics
        val size = maxOf(view.width, view.height, (286f * metrics.density).roundToInt())
            .coerceIn(256, 1024)
        val imageRequest = ImageRequest.Builder(view.context)
            .data(candidates[index])
            .size(size, size)
            .allowHardware(false)
            .target(
                onSuccess = { drawable ->
                    if (!disposed && token == generation) publish(drawable, crossfade, token)
                },
                onError = {
                    if (!disposed && token == generation) {
                        if (index + 1 < candidates.size) {
                            handler.post { load(candidates, index + 1, token, crossfade) }
                        } else {
                            showFallback(token)
                        }
                    }
                },
            )
            .build()
        request = view.context.imageLoader.enqueue(imageRequest)
    }

    private fun publish(drawable: Drawable?, crossfade: Boolean, token: Int) {
        val previous = artwork ?: view.drawable
        artwork = drawable
        if (crossfade && previous != null && drawable != null && view.isShown) {
            val transition = TransitionDrawable(arrayOf(previous, drawable)).apply {
                isCrossFadeEnabled = true
            }
            view.setImageDrawable(transition)
            transition.startTransition(200)
            handler.postDelayed({
                if (!disposed && token == generation && view.drawable === transition) {
                    view.setImageDrawable(drawable)
                }
            }, 220)
        } else {
            view.setImageDrawable(drawable)
        }
        onArtworkChanged(drawable)
    }

    private fun showFallback(token: Int) {
        if (disposed || token != generation) return
        publish(AppCompatResources.getDrawable(view.context, R.drawable.default_music_cover), false, token)
    }

    fun dispose() {
        disposed = true
        generation++
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        request = null
        artwork = null
    }
}
