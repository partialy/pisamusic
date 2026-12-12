package cn.partialy.pm.conceptvip.auth

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder
import java.util.UUID

internal interface ConceptVipAccountAccess {
    fun read(): List<ConceptVipAccount>
    fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean
    fun commit(account:ConceptVipAccount,expectedRevision:String?):ConceptVipAccount? =
        if(save(account,expectedRevision))read().firstOrNull{it.userid==account.userid}else null
}

internal data class ConceptVipQrView(
    val id: String, val state: String, val qrUrl: String?, val expiresAt: Long, val nextPollAt: Long,
    val userid: String? = null, val hasDeviceBinding: Boolean = false, val committedRevision:String?=null,
) {
    override fun toString() = "ConceptVipQrView(state=$state)"
}

/** No token in view state; scan confirmation is required. The caller cancels the lifecycle coroutine on close. */
internal class ConceptVipQrLogin(
    private val accounts: ConceptVipAccountAccess,
    private val api: ConceptVipAccountApi = ConceptVipDirectClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var generation = 0L
    private var creating = false
    private var session: Session? = null
    private data class Session(
        val id: String, val key: String, val device: DirectDevice, val target: ConceptVipAccount?,
        val expiresAt: Long, var nextPollAt: Long, var state: String = "waiting", var busy: Boolean = false,
    )
    private fun view(s: Session) = ConceptVipQrView(
        s.id, s.state,
        if (s.state in setOf("waiting", "confirming", "unknown")) "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=" + URLEncoder.encode(s.key, "UTF-8") else null,
        s.expiresAt, s.nextPollAt,
    )

    suspend fun start(targetUserid: String? = null, expectedRevision:String?=null): ConceptVipQrView {
        val (attempt, target, device) = mutex.withLock {
            check(!creating && session == null) { "已有登录会话，请先取消" }
            val target = targetUserid?.let { uid -> accounts.read().firstOrNull { it.userid == uid } ?: error("账号不存在") }
            check(expectedRevision==null||target?.credentialRevision==expectedRevision){"本地账号已变更"}
            val fields = target?.extraCookieFields.orEmpty()
            val d = ConceptVipProtocol.deviceFromGuid(fields["KUGOU_API_GUID"] ?: UUID.randomUUID().toString())
            val device = d.copy(mid = fields["KUGOU_API_MID"] ?: target?.mid ?: d.mid, dfid = target?.dfid, dev = fields["KUGOU_API_DEV"])
            creating = true
            Triple(++generation, target, device)
        }
        try {
            val key = ConceptVipResponse.qrKey(api.get(ConceptEndpoint.QR_KEY, device))
            return mutex.withLock {
                check(attempt == generation) { "登录已取消" }
                val now = clock()
                val s = Session(UUID.randomUUID().toString(), key, device, target, now + TTL_MS, now + POLL_MS)
                session = s
                view(s)
            }
        } finally { withContext(NonCancellable) { mutex.withLock { if (generation == attempt) creating = false } } }
    }

    suspend fun cancel(id: String? = null) = mutex.withLock {
        if (id == null || session?.id == id) {
            generation++
            creating = false
            session = null
        }
    }

    suspend fun poll(id: String): ConceptVipQrView {
        val s = mutex.withLock {
            val s = session?.takeIf { it.id == id } ?: error("登录会话已结束")
            val now = clock()
            if (now >= s.expiresAt) { s.state = "expired"; session = null; return view(s) }
            if (s.busy || now < s.nextPollAt) return view(s)
            s.busy = true
            s.nextPollAt = now + POLL_MS
            s
        }
        try {
            val result = ConceptVipResponse.qrPoll(api.get(ConceptEndpoint.QR_POLL, s.device, qrKey = s.key))
            return mutex.withLock {
                check(session === s) { "登录已取消" }
                if (clock() >= s.expiresAt) { s.state = "expired"; session = null; return@withLock view(s) }
                when (result) {
                    is ConceptVipResponse.QrPoll.Pending -> {
                        s.state = result.state
                        if (s.state == "expired") session = null
                        view(s)
                    }
                    is ConceptVipResponse.QrPoll.Authorized -> {
                        val current = accounts.read().firstOrNull { it.userid == result.userid }
                        if ((s.target != null && (s.target.userid != result.userid || current?.credentialRevision != s.target.credentialRevision)) ||
                            (s.target == null && current != null)) {
                            session = null
                            error("账号已存在或已变更，请从对应账号重新登录")
                        }
                        val candidate = ConceptVipAccount(
                            userid = result.userid, token = result.token, dfid = result.dfid ?: s.target?.dfid,
                            mid = s.device.mid, uuid = s.target?.uuid, nickname = result.nickname.ifBlank { s.target?.nickname.orEmpty() },
                            extraCookieFields = result.extraFields + mapOf("KUGOU_API_GUID" to s.device.guid, "KUGOU_API_MID" to s.device.mid),
                            autoCheckinEnabled = s.target?.autoCheckinEnabled ?: false,
                        )
                        session = null
                        val committed=accounts.commit(candidate,s.target?.credentialRevision)?:error("账号已变更，请重新登录")
                        s.state = "completed"
                        view(s).copy(userid = result.userid, hasDeviceBinding = !committed.dfid.isNullOrBlank(),committedRevision=committed.credentialRevision)
                    }
                }
            }
        } finally { withContext(NonCancellable) { mutex.withLock { s.busy = false } } }
    }
    companion object { private const val POLL_MS = 5000L; private const val TTL_MS = 120000L }
}
