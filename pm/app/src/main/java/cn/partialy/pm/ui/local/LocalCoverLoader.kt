package cn.partialy.pm.ui.local

import android.content.Context
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import coil.load
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class LocalCoverLoader(private val context: Context, private val scope: CoroutineScope) {
    private val cache = object : LruCache<String, ByteArray>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size.coerceAtLeast(32)
    }
    private val io = Dispatchers.IO.limitedParallelism(2)

    fun bind(view: ImageView, reference: String): Job? {
        cache.get(reference)?.let { bytes ->
            view.load(bytes.takeIf { it.isNotEmpty() } ?: R.drawable.default_music_cover)
            return null
        }
        view.load(R.drawable.default_music_cover)
        return scope.launch {
            val bytes = withContext(io) {
                val art = if (DownloadReadAccess.isContent(reference)) {
                    AudioEmbeddedArtReader.readEmbeddedCoverBytes(context, Uri.parse(reference))
                } else if (File(reference).isAbsolute) {
                    AudioEmbeddedArtReader.readEmbeddedCoverBytes(context, File(reference))
                } else null
                art?.takeIf { it.size <= 2 * 1024 * 1024 } ?: ByteArray(0)
            }
            cache.put(reference, bytes)
            view.load(bytes.takeIf { it.isNotEmpty() } ?: R.drawable.default_music_cover)
        }
    }

    fun clear() = cache.evictAll()

    fun cover(reference: String) = cache.get(reference)?.takeIf { it.isNotEmpty() }
}
