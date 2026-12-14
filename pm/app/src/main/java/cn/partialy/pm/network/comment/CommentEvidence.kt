package cn.partialy.pm.network.comment

import android.content.Context
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.nativeapi.NativeCommentTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Only direct-read results may populate this bounded, process-local authorization index. */
@Singleton
internal class CommentEvidence internal constructor(
    private val readEpoch: (String) -> String,
    private val writeEpoch: (String, String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        { key -> context.getSharedPreferences("comment_resource_epoch_v1", Context.MODE_PRIVATE).getString(key, "0") ?: "0" },
        { key, value -> context.getSharedPreferences("comment_resource_epoch_v1", Context.MODE_PRIVATE).edit().putString(key, value).apply() },
    )
    private data class Key(val source: SongType, val song: String, val revision: String, val root: String?, val id: String)
    private data class Entry(val target: NativeCommentTarget, val own: Boolean, val liked: Boolean?, val expires: Long)
    private val entries = LinkedHashMap<Key, Entry>(16, 0.75f, true)
    private val resourceIds = LinkedHashMap<String, Pair<String, Long>>(16, 0.75f, true)
    private fun group(source: SongType, song: String) = (if (source == SongType.KGL) SongType.KG else source).name + ":" + song
    private fun resourceKey(session: CommentAccountSession, song: String) =
        "${session.source}|$song|${session.revision}"
    @Synchronized fun epoch(source: SongType, song: String): String = readEpoch(group(source, song))
    @Synchronized fun invalidate(source: SongType, song: String) {
        // Persist the song-level epoch; KG/KL share a public comment pool.
        val resourceGroup = group(source, song)
        writeEpoch(resourceGroup, UUID.randomUUID().toString())
        entries.keys.removeAll { group(it.source, it.song) == resourceGroup }
        resourceIds.keys.removeAll { it.startsWith("${source}|$song|") || ((source == SongType.KG || source == SongType.KGL) && (it.startsWith("KG|$song|") || it.startsWith("KGL|$song|"))) }
    }
    @Synchronized fun record(session: CommentAccountSession, song: String, parent: SongComment?, page: CommentPage, expectedEpoch: String): Boolean {
        if (epoch(session.source, song) != expectedEpoch) return false
        val expires = clock() + 10 * 60_000L
        val kg = session.source == SongType.KG || session.source == SongType.KGL
        val root = parent?.let { entries[Key(session.source, song, session.revision, null, it.id)] }
        if (parent != null && (root == null || root.expires < clock() || (kg && root.target.specialId != parent.specialId))) return true
        if (parent == null) {
            val resolved = if (kg) page.resourceId?.takeIf(::isValidId) else ""
            resolved?.let { resourceIds[resourceKey(session, song)] = it to expires }
        }
        page.items.forEach { comment ->
            val special = if (kg) (root?.target?.specialId ?: page.resourceId ?: comment.specialId).takeIf(::isValidId) else null
            if (kg && (special == null || (comment.specialId.isNotBlank() && comment.specialId != special))) return@forEach
            val target = NativeCommentTarget(songId = song, specialId = special,
                rootId = parent?.id ?: comment.id, commentId = comment.id,
                replyUser = comment.author, replyContent = comment.content)
            entries[Key(session.source, song, session.revision, parent?.id, comment.id)] =
                Entry(target, comment.ownedByMe == true, comment.likedByMe, expires)
        }
        while (entries.size > 2500) entries.remove(entries.keys.first())
        while (resourceIds.size > 256) resourceIds.remove(resourceIds.keys.first())
        return true
    }
    @Synchronized fun rootResource(session: CommentAccountSession, song: String): String? =
        resourceIds[resourceKey(session, song)]?.takeIf { it.second >= clock() }?.first
    @Synchronized fun verifiedTarget(session: CommentAccountSession, song: String, root: String?, id: String,
        requireOwn: Boolean, requireLikeState: Boolean): NativeCommentTarget? {
        val entry = entries[Key(session.source, song, session.revision, root?.takeUnless { it == id }, id)] ?: return null
        return entry.target.takeIf {
            entry.expires >= clock() && (!requireOwn || entry.own) && (!requireLikeState || entry.liked != null)
        }
    }
}
