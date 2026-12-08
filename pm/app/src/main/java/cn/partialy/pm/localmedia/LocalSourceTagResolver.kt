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
        val signature = LocalFileSignature.reference(context, track.reference)
        val cached = track.sourceTag
        if (signature != null && signature == cached.signature &&
            cached.state in setOf(LocalSourceTagState.PRESENT, LocalSourceTagState.ABSENT, LocalSourceTagState.INVALID)) {
            return@withContext cached
        }
        val fresh = if (track.reference.startsWith("content:") || track.reference.startsWith("file:")) {
            LocalAudioMetadataReader.read(context, Uri.parse(track.reference), track.displayName).sourceTag
        } else LocalAudioMetadataReader.read(context, File(track.reference)).sourceTag
        val after = LocalFileSignature.reference(context, track.reference)
        if (signature != after || (fresh.signature != null && fresh.signature != after)) {
            return@withContext LocalSourceTag(LocalSourceTagState.UNREADABLE, checkedAt = System.currentTimeMillis())
        }
        if (track.recordId.isNotBlank()) songs.saveSourceTag(track.recordId, track.reference, fresh)
        fresh
    }
}
