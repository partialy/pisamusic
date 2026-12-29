package cn.partialy.pm.ui.local

import android.view.View
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.utils.SongCoverUrl
import coil.dispose
import coil.load
import coil.request.CachePolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** 本地封面随歌曲行绑定，统一经由 `pm-local-cover://` 走 Coil 内存与磁盘缓存。 */
internal object LocalCoverViewBinding {
    fun clear(view: ImageView) {
        (view.getTag(R.id.tag_local_media_cover_binding) as? Binding)?.dispose()
        view.setTag(R.id.tag_local_media_cover_binding, null)
    }

    fun bind(view: ImageView, reference: String, fallbackData: Any? = null) {
        val previous = view.getTag(R.id.tag_local_media_cover_binding) as? Binding
        if (previous?.matches(reference, fallbackData) == true) return
        clear(view)
        view.dispose()
        view.setImageResource(R.drawable.default_music_cover)
        val binding = Binding(view, reference, fallbackData)
        view.setTag(R.id.tag_local_media_cover_binding, binding)
        view.addOnAttachStateChangeListener(binding)
        if (view.isAttachedToWindow) binding.onViewAttachedToWindow(view)
    }

    private class Binding(
        private val view: ImageView,
        private val reference: String,
        private val fallbackData: Any?,
    ) : View.OnAttachStateChangeListener {
        private var job: Job? = null

        fun matches(reference: String, fallbackData: Any?): Boolean =
            this.reference == reference && this.fallbackData == fallbackData

        override fun onViewAttachedToWindow(v: View) {
            job?.cancel()
            val owner = view.findViewTreeLifecycleOwner() ?: return
            val repository = LocalMediaCoverRepository.from(view.context)
            job = owner.lifecycleScope.launch {
                owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    repository.observeVersion(reference).collectLatest { (version, _) ->
                        if (view.getTag(R.id.tag_local_media_cover_binding) !== this@Binding || !view.isAttachedToWindow) {
                            return@collectLatest
                        }
                        val localUri = SongCoverUrl.buildLocalCoverUrl(reference, version)
                        view.load(localUri) {
                            networkCachePolicy(CachePolicy.DISABLED)
                            placeholder(view.drawable ?: view.context.getDrawable(R.drawable.default_music_cover))
                            error(R.drawable.default_music_cover)
                            fallback(R.drawable.default_music_cover)
                            crossfade(false)
                            if (fallbackData != null) {
                                listener(onError = { _, _ ->
                                    if (view.getTag(R.id.tag_local_media_cover_binding) === this@Binding && view.isAttachedToWindow) {
                                        view.post {
                                            if (view.getTag(R.id.tag_local_media_cover_binding) === this@Binding && view.isAttachedToWindow) {
                                                view.load(fallbackData) {
                                                    placeholder(R.drawable.default_music_cover)
                                                    error(R.drawable.default_music_cover)
                                                    fallback(R.drawable.default_music_cover)
                                                    crossfade(false)
                                                }
                                            }
                                        }
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }

        override fun onViewDetachedFromWindow(v: View) {
            job?.cancel()
            job = null
        }

        fun dispose() {
            onViewDetachedFromWindow(view)
            view.removeOnAttachStateChangeListener(this)
        }
    }
}
