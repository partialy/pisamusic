package cn.partialy.pm.network.comment

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.nativeapi.CommentWriteAction
import cn.partialy.pm.network.nativeapi.NativeCommentRequests
import cn.partialy.pm.network.nativeapi.NativeCommentResult
import cn.partialy.pm.network.nativeapi.NativeCommentTarget
import cn.partialy.pm.network.nativeapi.NativeCommentWriteClient
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Internal protocol coordinator. The caller must supply the actual resolved target from
 * a same-account direct read. Do not wire UI until trusted ownership/target evidence is available.
 */
@Singleton
internal class CommentWriteCoordinator @Inject constructor(
    private val accounts: CommentAccountResolver,
    private val client: NativeCommentWriteClient,
) {
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    suspend fun write(
        session: CommentAccountSession,
        action: CommentWriteAction,
        target: NativeCommentTarget,
        content: String?,
        verifiedOwnComment: Boolean = false,
    ): NativeCommentResult {
        if (action == CommentWriteAction.DELETE && !verifiedOwnComment) return NativeCommentResult("PERMISSION_DENIED")
        val source = when (session.source) {
            SongType.KG -> "kg"
            SongType.KGL -> "kg-lite"
            SongType.WY -> "wy"
            SongType.QQ -> "qq"
            else -> return NativeCommentResult("UNSUPPORTED")
        }
        if ((action == CommentWriteAction.LIKE || action == CommentWriteAction.UNLIKE) && source != "wy") {
            return NativeCommentResult("UNSUPPORTED")
        }
        if (!accounts.isCurrent(session)) return NativeCommentResult("ACCOUNT_CHANGED")
        val key = "$source|"+session.revision+"|"+target.songId
        if (!inFlight.add(key)) return NativeCommentResult("BUSY")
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
            val result = client.execute(source, action, request)
            return if (accounts.isCurrent(session)) result else NativeCommentResult("ACCOUNT_CHANGED")
        } finally {
            inFlight.remove(key)
        }
    }
}
