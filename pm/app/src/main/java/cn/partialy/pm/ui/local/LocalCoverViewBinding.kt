package cn.partialy.pm.ui.local

import android.view.View
import android.widget.ImageView
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import coil.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Shared row binding for ordinary song lists; detached/recycled rows never receive delayed art. */
internal object LocalCoverViewBinding {
    fun clear(view: ImageView) {
        (view.getTag(R.id.tag_local_media_cover_binding) as? Binding)?.dispose()
        view.setTag(R.id.tag_local_media_cover_binding,null)
    }
    fun bind(view: ImageView, reference: String) {
        clear(view)
        view.load(R.drawable.default_music_cover)
        val binding = Binding(view,reference)
        view.setTag(R.id.tag_local_media_cover_binding,binding)
        view.addOnAttachStateChangeListener(binding)
        if(view.isAttachedToWindow) binding.onViewAttachedToWindow(view)
    }
    private class Binding(private val view:ImageView,private val reference:String):View.OnAttachStateChangeListener {
        private var job:Job?=null
        override fun onViewAttachedToWindow(v:View){
            job?.cancel()
            val owner=view.findViewTreeLifecycleOwner() ?:return
            val repo=LocalMediaCoverRepository.from(view.context)
            job=owner.lifecycleScope.launch{
                owner.repeatOnLifecycle(Lifecycle.State.STARTED){
                    repo.observeVersion(reference).collectLatest {
                        val bytes=repo.readReference(reference)
                        if(view.getTag(R.id.tag_local_media_cover_binding)===this@Binding && view.isAttachedToWindow)
                            view.load(bytes ?: R.drawable.default_music_cover){crossfade(false)}
                    }
                }
            }
        }
        override fun onViewDetachedFromWindow(v:View){job?.cancel();job=null}
        fun dispose(){job?.cancel();job=null;view.removeOnAttachStateChangeListener(this)}
    }
}
