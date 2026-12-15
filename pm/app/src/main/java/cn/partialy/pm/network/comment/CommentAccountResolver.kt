package cn.partialy.pm.network.comment

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshStore
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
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
    private val thirdPartyAccounts: ThirdPartyAccountsRepository,
    @ApplicationContext context: Context,
) {
    private val liteAccounts = ConceptVipAccountStore(context, personal = true)

    private val liteRefresh = ConceptVipRefreshStore(java.io.File(context.applicationContext.noBackupFilesDir, "kl-personal-refresh-state.json"))
    private fun usableLiteAccount() = liteAccounts.read().firstOrNull()?.takeIf {
        liteRefresh.read(it.userid)?.needsRelogin != true
    }

    private fun isExpired(source: String, revision: String): Boolean = thirdPartyAccounts.states.value.any {
        it.source == source && it.sessionKey == revision && it.validity == ThirdPartyLoginValidity.EXPIRED
    }

    fun capture(source: SongType): CommentAccountSession? {
        return when (source) {
            SongType.KGL -> {
                usableLiteAccount()?.let {
                    CommentAccountSession(source, it.userid, ConceptVipCookie.build(it), it.credentialRevision)
                }
            }
            SongType.QQ -> {
                val (attempt, session) = qqStore.snapshot()
                session?.takeUnless { isExpired("qq", attempt.sessionKey) }?.let { CommentAccountSession(source, it.userId, it.cookie, attempt.sessionKey) }
            }
            SongType.KG, SongType.WY -> {
                val key = if (source == SongType.KG) MusicCookieManager.SOURCE_KG else MusicCookieManager.SOURCE_WY
                val snap = manager.snapshot(key)
                if (!ThirdPartyCookiePolicy.hasValidSessionCredentials(key, snap.cookie) || isExpired(key, snap.sessionKey)) null
                else {
                    val id = if (source == SongType.KG) snap.cookie.split(";").map { it.trim() }
                        .firstOrNull { it.startsWith("userid=") }?.substringAfter("=")?.takeIf(::isValidId).orEmpty()
                        else snap.profile?.userId.orEmpty()
                    CommentAccountSession(source, id, snap.cookie, snap.sessionKey)
                }
            }
            else -> null
        }
    }

    fun captureGeneral(source: SongType): CommentAccountSession? = capture(source)

    fun isCurrent(session: CommentAccountSession): Boolean {
        val latest = capture(session.source)
        return latest != null && latest.userId == session.userId && latest.revision == session.revision &&
            latest.cookie == session.cookie
    }
}
