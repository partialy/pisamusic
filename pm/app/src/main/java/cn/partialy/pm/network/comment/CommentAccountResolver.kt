package cn.partialy.pm.network.comment

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

internal data class CommentAccountChoice(val id: String, val nickname: String)
internal class CommentAccountSession(
    val source: SongType,
    val userId: String,
    val cookie: String,
    val revision: String,
) {
    override fun toString() = "CommentAccountSession(redacted)"
}

/** Only user-owned local accounts are eligible. No credential pool or gateway fallback. */
@Singleton
internal class CommentAccountResolver @Inject constructor(
    private val manager: MusicCookieManager,
    private val qqStore: QqMusicSessionStore,
    @ApplicationContext context: Context,
) {
    private val liteAccounts = ConceptVipAccountStore(context)

    fun liteChoices(): List<CommentAccountChoice> =
        liteAccounts.read().map { CommentAccountChoice(it.userid, it.nickname) }

    fun capture(source: SongType, selectedLiteId: String? = null): CommentAccountSession? {
        return when (source) {
            SongType.KGL -> {
                val accounts = liteAccounts.read()
                val account = if (selectedLiteId == null) accounts.singleOrNull()
                    else accounts.singleOrNull { it.userid == selectedLiteId }
                account?.let {
                    CommentAccountSession(source, it.userid, ConceptVipCookie.build(it), it.credentialRevision)
                }
            }
            SongType.QQ -> {
                val (attempt, session) = qqStore.snapshot()
                session?.let { CommentAccountSession(source, it.userId, it.cookie, attempt.sessionKey) }
            }
            SongType.KG, SongType.WY -> {
                val key = if (source == SongType.KG) MusicCookieManager.SOURCE_KG else MusicCookieManager.SOURCE_WY
                val snap = manager.snapshot(key)
                if (snap.cookie.isBlank()) null
                else CommentAccountSession(source, snap.profile?.userId.orEmpty(), snap.cookie, snap.sessionKey)
            }
            else -> null
        }
    }

    fun isCurrent(session: CommentAccountSession): Boolean {
        val latest = capture(session.source, session.userId.takeIf { session.source == SongType.KGL })
        return latest != null && latest.userId == session.userId && latest.revision == session.revision &&
            latest.cookie == session.cookie
    }
}
