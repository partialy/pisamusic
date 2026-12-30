package cn.partialy.pm.localmedia

import android.content.Context
import android.net.Uri
import cn.partialy.pm.utils.LocalAudioMetadataReader
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalSongStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalSourceTagResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val songs: LocalSongStore,
) {
    suspend fun resolve(track: LocalLibraryTrack): LocalSourceTag = withContext(Dispatchers.IO) {
        val fresh = read(track.reference, track.displayName, track.sourceTag)
        if (track.recordId.isNotBlank() && fresh != track.sourceTag) {
            songs.saveSourceTag(track.recordId, track.reference, fresh)
        }
        fresh
    }

    internal fun read(reference: String, displayName: String? = null, cached: LocalSourceTag = LocalSourceTag()): LocalSourceTag {
        val signature = LocalFileSignature.reference(context, reference)
        if (signature != null && signature == cached.signature &&
            cached.state in setOf(LocalSourceTagState.PRESENT, LocalSourceTagState.ABSENT, LocalSourceTagState.INVALID)) {
            return cached
        }
        val fresh = if (reference.startsWith("content:") || reference.startsWith("file:")) {
            LocalAudioMetadataReader.read(context, Uri.parse(reference), displayName).sourceTag
        } else LocalAudioMetadataReader.read(context, File(reference)).sourceTag
        val after = LocalFileSignature.reference(context, reference)
        if (signature != after || (fresh.signature != null && fresh.signature != after)) {
            return LocalSourceTag(LocalSourceTagState.UNREADABLE, checkedAt = System.currentTimeMillis())
        }
        return fresh
    }
}
