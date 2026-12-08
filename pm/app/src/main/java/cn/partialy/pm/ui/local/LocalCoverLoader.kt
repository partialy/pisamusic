package cn.partialy.pm.ui.local

import android.content.Context
import android.widget.ImageView
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import coil.load
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal class LocalCoverLoader(context: Context, private val scope: CoroutineScope) {
    private val repository = LocalMediaCoverRepository.from(context)

    fun bind(view: ImageView, reference: String): Job {
        view.load(R.drawable.default_music_cover)
        return scope.launch {
            repository.observeVersion(reference).collectLatest {
                val bytes = repository.readReference(reference)
                view.load(bytes ?: R.drawable.default_music_cover) { crossfade(false) }
            }
        }
    }

    fun clear() = repository.clearReadCache()
    suspend fun cover(reference: String) = repository.readReference(reference)
}
