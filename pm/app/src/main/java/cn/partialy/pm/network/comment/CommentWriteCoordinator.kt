package cn.partialy.pm.network.comment

import cn.partialy.pm.BuildConfig
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.nativeapi.CommentWriteAction
import cn.partialy.pm.network.nativeapi.NativeCommentRequests
import cn.partialy.pm.network.nativeapi.NativeCommentResult
import cn.partialy.pm.network.nativeapi.NativeCommentTarget
import cn.partialy.pm.network.nativeapi.NativeCommentWriteClient
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Write targets and ownership are derived exclusively from the trusted native-read index. */
@Singleton
internal class CommentWriteCoordinator @Inject constructor(
    private val accounts: CommentAccountResolver,
    private val client: NativeCommentWriteClient,
    private val evidence: CommentEvidence,
) {
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    suspend fun write(session: CommentAccountSession, songId: String, action: CommentWriteAction,
        rootId: String?, commentId: String?, content: String?): NativeCommentResult {
        if (!BuildConfig.DEBUG) return NativeCommentResult("UNSUPPORTED")
        if (!isValidId(songId)) return NativeCommentResult("INVALID_TARGET")
        val source = when (session.source) {
            SongType.KG -> "kg"
            SongType.KGL -> "kg-lite"
            SongType.WY -> "wy"
            SongType.QQ -> "qq"
            else -> return NativeCommentResult("UNSUPPORTED")
        }
        if (!MusicSourceRuntime.can(session.source, MusicCapability.PLAY)) return NativeCommentResult("UNSUPPORTED")
        val like = action == CommentWriteAction.LIKE || action == CommentWriteAction.UNLIKE
        if (like && source != "wy") return NativeCommentResult("UNSUPPORTED")
        if (!accounts.isCurrent(session)) return NativeCommentResult("ACCOUNT_CHANGED")
        val kg = source == "kg" || source == "kg-lite"
        val target = if (action == CommentWriteAction.SEND) {
            if (rootId != null || commentId != null) return NativeCommentResult("INVALID_TARGET")
            val special = evidence.rootResource(session, songId)
            if (special == null || (kg && !isValidId(special))) return NativeCommentResult("INVALID_TARGET")
            NativeCommentTarget(songId, special.takeIf { kg })
        } else {
            if (commentId == null) return NativeCommentResult("INVALID_TARGET")
            evidence.verifiedTarget(session, songId, rootId, commentId, action == CommentWriteAction.DELETE, like)
                ?: return NativeCommentResult(if (action == CommentWriteAction.DELETE) "PERMISSION_DENIED" else "INVALID_TARGET")
        }
        val key = "$source|"+session.revision+"|"+songId
        if (!inFlight.add(key)) return NativeCommentResult("BUSY")
        var dispatched = false
        var invalidated = false
        try {
            val request = try {
                when (source) {
                    "kg", "kg-lite" -> NativeCommentRequests.kg(
                        KgProtocolProfile.fromSource(source), session.cookie, target, action, content, System.currentTimeMillis()/1000
                    )
                    "wy" -> NativeCommentRequests.wy(session.cookie, target, action, content)
                    else -> NativeCommentRequests.qq(session.cookie, target, action, content)
                }
            } catch (_: IllegalArgumentException) { return NativeCommentResult("VALIDATION_ERROR") }
            catch (_: IllegalStateException) { return NativeCommentResult("VALIDATION_ERROR") }
            if (!accounts.isCurrent(session)) return NativeCommentResult("ACCOUNT_CHANGED")
            dispatched = true
            val result = client.execute(source, action, request)
            if (result.status == "SUCCESS" || result.status == "UNKNOWN_OUTCOME") {
                evidence.invalidate(session.source, songId)
                invalidated = true
            }
            dispatched = false
            return if (accounts.isCurrent(session)) result else NativeCommentResult("ACCOUNT_CHANGED")
        } finally {
            if (dispatched && !invalidated) evidence.invalidate(session.source, songId)
            inFlight.remove(key)
        }
    }
}
