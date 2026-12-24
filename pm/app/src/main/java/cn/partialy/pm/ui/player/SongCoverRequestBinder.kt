package cn.partialy.pm.ui.player

import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    private var activePreviewTransition: TransitionDrawable? = null
    private var activePreviewEndAtMs: Long = 0L

    /**
     * 供唱片抛飞切歌在吞入完成后先用已解码的预览图做平滑淡入：
     * - 使用不透明叠层淡入（isCrossFadeEnabled = false），避免切换中露出暗底闪黑；
     * - 后续 Coil 高清封面回调到达时若淡入尚未结束，等待淡入结束后无缝替换为高清图，避免中途重启过渡导致闪烁。
     */
    fun crossfadePreview(drawable: Drawable, durationMs: Long = 340L) {
        if (disposed) return
        val token = ++generation
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        val previous = artwork ?: view.drawable
        artwork = drawable
        if (previous != null && view.isShown && durationMs > 0L) {
            val transition = TransitionDrawable(arrayOf(previous, drawable)).apply {
                isCrossFadeEnabled = false
            }
            activePreviewTransition = transition
            activePreviewEndAtMs = SystemClock.uptimeMillis() + durationMs
            view.setImageDrawable(transition)
            transition.startTransition(durationMs.toInt())
            handler.postDelayed({
                if (!disposed && token == generation && view.drawable === transition) {
                    activePreviewTransition = null
                    activePreviewEndAtMs = 0L
                    view.setImageDrawable(artwork ?: drawable)
                }
            }, durationMs + 20L)
        } else {
            activePreviewTransition = null
            activePreviewEndAtMs = 0L
            view.setImageDrawable(drawable)
        }
    }

    fun bind(song: SongInfo?, crossfade: Boolean) {
        if (disposed) return
        val token = ++generation
        handler.removeCallbacksAndMessages(null)
        request?.dispose()
        if (activePreviewTransition != null && SystemClock.uptimeMillis() >= activePreviewEndAtMs) {
            activePreviewTransition = null
            activePreviewEndAtMs = 0L
        }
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
        val previewTransition = activePreviewTransition
        val remainingPreviewMs = activePreviewEndAtMs - SystemClock.uptimeMillis()
        if (previewTransition != null && view.drawable === previewTransition && drawable != null) {
            artwork = drawable
            onArtworkChanged(drawable)
            if (remainingPreviewMs > 0L) {
                handler.postDelayed({
                    if (!disposed && token == generation) {
                        activePreviewTransition = null
                        activePreviewEndAtMs = 0L
                        view.setImageDrawable(drawable)
                    }
                }, remainingPreviewMs + 16L)
            } else {
                activePreviewTransition = null
                activePreviewEndAtMs = 0L
                view.setImageDrawable(drawable)
            }
            return
        }
        activePreviewTransition = null
        activePreviewEndAtMs = 0L

        val previous = artwork ?: view.drawable
        artwork = drawable
        if (crossfade && previous != null && drawable != null && view.isShown) {
            val transition = TransitionDrawable(arrayOf(previous, drawable)).apply {
                isCrossFadeEnabled = false
            }
            view.setImageDrawable(transition)
            transition.startTransition(260)
            handler.postDelayed({
                if (!disposed && token == generation && view.drawable === transition) {
                    view.setImageDrawable(drawable)
                }
            }, 280)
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
        activePreviewTransition = null
        activePreviewEndAtMs = 0L
    }
}
