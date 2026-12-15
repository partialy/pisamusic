package cn.partialy.pm.network.login

import android.content.Context
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import cn.partialy.pm.network.nativeapi.kg.KgCredential
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import cn.partialy.pm.network.nativeapi.kg.KgDeviceRegistration
import cn.partialy.pm.network.nativeapi.kg.KgNativeQrLogin
import cn.partialy.pm.network.nativeapi.kg.KgNativeSmsLogin
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import cn.partialy.pm.network.nativeapi.kg.KgQrPollOutcome
import cn.partialy.pm.network.nativeapi.kg.KgSmsSendOutcome
import cn.partialy.pm.network.nativeapi.kg.KgSmsVerifyOutcome
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class UnifiedLoginPurpose {
    THIRD_PARTY,
    FIREFLY_CONTRIBUTION,
}

enum class UnifiedLoginState {
    READY,
    WAIT_SCAN,
    WAIT_CONFIRM,
    SMS_SENT,
    SELECT_ACCOUNT,
    ACTION_REQUIRED,
    AUTHORIZED,
    EXPIRED,
    REJECTED,
    FAILED,
    CANCELLED,
}

data class PublicLoginSessionView(
    val sessionId: String,
    val purpose: UnifiedLoginPurpose,
    val source: String,
    val method: String,
    val state: UnifiedLoginState,
    val expiresAt: Long,
    val qrUrl: String? = null,
    val qrImage: String? = null,
    val candidates: List<SmsAccountCandidate> = emptyList(),
    val reason: String? = null,
    val cooldownUntil: Long? = null,
    val accountId: String? = null,
    val nickname: String? = null,
)

data class UnifiedAuthorizedCredential(
    val source: String,
    val accountId: String,
    val cookie: String,
    val nickname: String? = null,
    val avatar: String? = null,
    val token: String? = null,
    val dfid: String? = null,
    val mid: String? = null,
    val uuid: String? = null,
    val extraFields: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "UnifiedAuthorizedCredential(source=$source, accountId=$accountId)"
}

@Singleton
class UnifiedLoginEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transport: PrivateProxyLoginTransport,
) {
    private class InternalSession(
        val sessionId: String,
        val purpose: UnifiedLoginPurpose,
        val source: String,
        val method: String,
        val generation: Long,
        var expiresAt: Long,
        var state: UnifiedLoginState = UnifiedLoginState.READY,
        var qrUrl: String? = null,
        var qrImage: String? = null,
        var candidates: List<SmsAccountCandidate> = emptyList(),
        var reason: String? = null,
        var cooldownUntil: Long? = null,
        var authorized: UnifiedAuthorizedCredential? = null,
        // KG/KL native fields (in-memory only)
        val kgProfile: KgProtocolProfile? = null,
        var kgDevice: KgDeviceContext? = null,
        var kgQrKey: String? = null,
        var pendingPhone: String? = null,
        var pendingCode: String? = null,
        // WY/QQ proxy fields (in-memory only)
        var proxySession: ProxySourceSession? = null,
    ) {
        val mutex = Mutex()
        @Volatile
        var cancelled = false

        fun clearSecrets() {
            cancelled = true
            qrUrl = null
            qrImage = null
            candidates = emptyList()
            kgQrKey = null
            pendingPhone = null
            pendingCode = null
            authorized = null
            proxySession?.clearSecrets()
        }

        fun toView(): PublicLoginSessionView {
            val showQr = state == UnifiedLoginState.WAIT_SCAN || state == UnifiedLoginState.WAIT_CONFIRM
            return PublicLoginSessionView(
                sessionId = sessionId,
                purpose = purpose,
                source = source,
                method = method,
                state = state,
                expiresAt = expiresAt,
                qrUrl = if (showQr) qrUrl else null,
                qrImage = if (showQr) qrImage else null,
                candidates = if (state == UnifiedLoginState.SELECT_ACCOUNT) candidates else emptyList(),
                reason = reason,
                cooldownUntil = cooldownUntil,
                accountId = if (state == UnifiedLoginState.AUTHORIZED) authorized?.accountId else null,
                nickname = if (state == UnifiedLoginState.AUTHORIZED) authorized?.nickname else null,
            )
        }
    }

    private val sessions = ConcurrentHashMap<String, InternalSession>()
    private val kgQr = KgNativeQrLogin()
    private val kgSms = KgNativeSmsLogin()
    private val kgDeviceReg by lazy { KgDeviceRegistration(context) }

    @Volatile
    private var generationCounter = 0L

    private fun isLive(s: InternalSession, expectedGen: Long): Boolean =
        sessions[s.sessionId] === s && !s.cancelled && s.generation == expectedGen && System.currentTimeMillis() < s.expiresAt

    private fun assertLive(s: InternalSession, expectedGen: Long) {
        if (!isLive(s, expectedGen)) throw IllegalStateException("登录会话已过期或已取消")
    }

    fun cancelByPurpose(purpose: UnifiedLoginPurpose) {
        val iter = sessions.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.purpose == purpose) {
                entry.value.state = UnifiedLoginState.CANCELLED
                entry.value.clearSecrets()
                iter.remove()
            }
        }
    }

    fun cancel(sessionId: String) {
        sessions.remove(sessionId)?.let {
            it.state = UnifiedLoginState.CANCELLED
            it.clearSecrets()
        }
    }

    suspend fun start(purpose: UnifiedLoginPurpose, source: String, method: String): PublicLoginSessionView {
        cancelByPurpose(purpose)
        val gen = ++generationCounter
        val sessionId = UUID.randomUUID().toString()
        val ttl = if (method == "qr") 180_000L else 300_000L
        val expiresAt = System.currentTimeMillis() + ttl

        val kgProfile = when (source) {
            "kg" -> KgProtocolProfile.KG
            "kg-lite" -> KgProtocolProfile.KL
            else -> null
        }
        val proxySession = if (kgProfile == null) {
            val proxySource = ProxyLoginSource.fromId(source)
                ?: throw IllegalArgumentException("不支持的登录源: $source")
            val endpoint = transport.resolveEndpoint(proxySource)
            ProxySourceSession(
                source = proxySource,
                method = method,
                endpoint = endpoint,
                expiresAt = expiresAt,
            )
        } else {
            null
        }

        val session = InternalSession(
            sessionId = sessionId,
            purpose = purpose,
            source = source,
            method = method,
            generation = gen,
            expiresAt = expiresAt,
            kgProfile = kgProfile,
            kgDevice = if (kgProfile != null) KgDeviceContext.fromGuid(UUID.randomUUID().toString()) else null,
            proxySession = proxySession,
        )
        sessions[sessionId] = session

        return try {
            session.mutex.withLock {
                if (method == "qr") {
                    if (kgProfile != null) {
                        val started = kgQr.create(kgProfile, session.kgDevice!!)
                        assertLive(session, gen)
                        session.kgDevice = started.device
                        session.kgQrKey = started.qrKey
                        session.qrUrl = started.qrUrl
                        session.expiresAt = minOf(session.expiresAt, started.expiresAt)
                        session.state = UnifiedLoginState.WAIT_SCAN
                    } else {
                        val p = session.proxySession!!
                        ProxySourceLoginProtocol.startQr(transport, p)
                        assertLive(session, gen)
                        session.qrImage = p.qrImage
                        session.qrUrl = p.qrUrl
                        session.state = UnifiedLoginState.WAIT_SCAN
                    }
                }
                session.toView()
            }
        } catch (e: Exception) {
            session.clearSecrets()
            sessions.remove(sessionId)
            throw e
        }
    }

    suspend fun poll(sessionId: String): PublicLoginSessionView {
        val session = sessions[sessionId] ?: throw IllegalStateException("登录会话不存在或已结束")
        if (System.currentTimeMillis() >= session.expiresAt && session.state != UnifiedLoginState.AUTHORIZED) {
            session.state = UnifiedLoginState.EXPIRED
            session.clearSecrets()
            return session.toView()
        }
        if (session.state in setOf(
                UnifiedLoginState.AUTHORIZED,
                UnifiedLoginState.EXPIRED,
                UnifiedLoginState.REJECTED,
                UnifiedLoginState.FAILED,
                UnifiedLoginState.CANCELLED,
            )
        ) {
            return session.toView()
        }
        val gen = session.generation
        return session.mutex.withLock {
            if (session.kgProfile != null) {
                val qrKey = session.kgQrKey ?: throw IllegalStateException("二维码会话 key 缺失")
                when (val outcome = kgQr.poll(session.kgProfile, session.kgDevice!!, qrKey)) {
                    is KgQrPollOutcome.Pending -> {
                        assertLive(session, gen)
                        when (outcome.state) {
                            "expired" -> {
                                session.state = UnifiedLoginState.EXPIRED
                                session.clearSecrets()
                            }
                            "confirming" -> session.state = UnifiedLoginState.WAIT_CONFIRM
                            else -> session.state = UnifiedLoginState.WAIT_SCAN
                        }
                    }
                    is KgQrPollOutcome.Authorized -> {
                        assertLive(session, gen)
                        val bound = kgDeviceReg.registerBinding(
                            profile = session.kgProfile,
                            device = session.kgDevice!!,
                            credential = KgCredential(userid = outcome.userid, token = outcome.token),
                        )
                        assertLive(session, gen)
                        val extra = outcome.extraFields.toMutableMap().apply {
                            put("KUGOU_API_GUID", bound.guid)
                            put("KUGOU_API_MID", bound.mid)
                        }
                        val cookie = buildKgCookie(outcome.userid, outcome.token, bound, extra)
                        session.authorized = UnifiedAuthorizedCredential(
                            source = session.source,
                            accountId = outcome.userid,
                            cookie = cookie,
                            nickname = outcome.nickname,
                            token = outcome.token,
                            dfid = bound.dfid,
                            mid = bound.mid,
                            uuid = bound.guid,
                            extraFields = extra,
                        )
                        session.state = UnifiedLoginState.AUTHORIZED
                    }
                }
            } else {
                val p = session.proxySession!!
                ProxySourceLoginProtocol.pollQr(transport, p)
                assertLive(session, gen)
                session.state = UnifiedLoginState.valueOf(p.state.name)
                session.reason = p.reason
                if (p.state == ProxyLoginState.AUTHORIZED && p.authorized != null) {
                    val auth = p.authorized!!
                    session.authorized = UnifiedAuthorizedCredential(
                        source = session.source,
                        accountId = auth.accountId,
                        cookie = auth.cookie,
                        nickname = auth.nickname,
                        avatar = auth.avatar,
                    )
                } else if (p.state in setOf(ProxyLoginState.EXPIRED, ProxyLoginState.REJECTED, ProxyLoginState.FAILED)) {
                    session.clearSecrets()
                }
            }
            session.toView()
        }
    }

    suspend fun sendSms(sessionId: String, phone: String): PublicLoginSessionView {
        val session = sessions[sessionId] ?: throw IllegalStateException("登录会话不存在或已结束")
        val gen = session.generation
        assertLive(session, gen)
        return session.mutex.withLock {
            assertLive(session, gen)
            if (session.kgProfile != null) {
                val outcome = kgSms.sendCode(session.kgProfile, session.kgDevice!!, phone, session.cooldownUntil ?: 0L)
                assertLive(session, gen)
                when (outcome) {
                    is KgSmsSendOutcome.Sent -> {
                        session.pendingPhone = phone.trim()
                        session.cooldownUntil = outcome.cooldownUntil
                        session.state = UnifiedLoginState.SMS_SENT
                        session.reason = null
                    }
                    is KgSmsSendOutcome.RiskControl -> {
                        session.state = UnifiedLoginState.ACTION_REQUIRED
                        session.reason = outcome.message
                    }
                }
            } else {
                val p = session.proxySession!!
                ProxySourceLoginProtocol.sendSms(transport, p, phone.trim())
                assertLive(session, gen)
                session.state = UnifiedLoginState.valueOf(p.state.name)
                session.cooldownUntil = p.cooldownUntil
                session.reason = p.reason
            }
            session.toView()
        }
    }

    suspend fun verifySms(sessionId: String, code: String, selectedUserid: String? = null): PublicLoginSessionView {
        val session = sessions[sessionId] ?: throw IllegalStateException("登录会话不存在或已结束")
        val gen = session.generation
        assertLive(session, gen)
        return session.mutex.withLock {
            assertLive(session, gen)
            if (session.kgProfile != null) {
                val phone = session.pendingPhone ?: throw IllegalStateException("请先发送短信验证码")
                val effectiveCode = code.trim().ifEmpty { session.pendingCode.orEmpty() }
                when (val outcome = kgSms.verifyCode(session.kgProfile, session.kgDevice!!, phone, effectiveCode, selectedUserid)) {
                    is KgSmsVerifyOutcome.SelectAccount -> {
                        assertLive(session, gen)
                        session.pendingCode = effectiveCode
                        session.candidates = outcome.candidates
                        session.state = UnifiedLoginState.SELECT_ACCOUNT
                        session.reason = null
                    }
                    is KgSmsVerifyOutcome.Authorized -> {
                        assertLive(session, gen)
                        val bound = kgDeviceReg.registerBinding(
                            profile = session.kgProfile,
                            device = session.kgDevice!!,
                            credential = KgCredential(userid = outcome.userid, token = outcome.token),
                        )
                        assertLive(session, gen)
                        val extra = outcome.extraFields.toMutableMap().apply {
                            put("KUGOU_API_GUID", bound.guid)
                            put("KUGOU_API_MID", bound.mid)
                        }
                        val cookie = buildKgCookie(outcome.userid, outcome.token, bound, extra)
                        session.authorized = UnifiedAuthorizedCredential(
                            source = session.source,
                            accountId = outcome.userid,
                            cookie = cookie,
                            nickname = outcome.nickname,
                            token = outcome.token,
                            dfid = bound.dfid,
                            mid = bound.mid,
                            uuid = bound.guid,
                            extraFields = extra,
                        )
                        session.pendingPhone = null
                        session.pendingCode = null
                        session.candidates = emptyList()
                        session.state = UnifiedLoginState.AUTHORIZED
                        session.reason = null
                    }
                    is KgSmsVerifyOutcome.RiskControl -> {
                        assertLive(session, gen)
                        session.pendingPhone = null
                        session.pendingCode = null
                        session.state = UnifiedLoginState.ACTION_REQUIRED
                        session.reason = outcome.message
                    }
                }
            } else {
                val p = session.proxySession!!
                try {
                    ProxySourceLoginProtocol.verifySms(transport, p, code.trim())
                    assertLive(session, gen)
                    session.state = UnifiedLoginState.valueOf(p.state.name)
                    session.reason = p.reason
                    if (p.state == ProxyLoginState.AUTHORIZED && p.authorized != null) {
                        val auth = p.authorized!!
                        session.authorized = UnifiedAuthorizedCredential(
                            source = session.source,
                            accountId = auth.accountId,
                            cookie = auth.cookie,
                            nickname = auth.nickname,
                            avatar = auth.avatar,
                        )
                    }
                } catch (e: Exception) {
                    session.state = UnifiedLoginState.valueOf(p.state.name)
                    session.reason = p.reason
                    throw e
                }
            }
            session.toView()
        }
    }

    fun consumeAuthorized(sessionId: String): UnifiedAuthorizedCredential {
        val session = sessions.remove(sessionId)
            ?: throw IllegalStateException("登录会话不存在")
        val auth = session.authorized
        if (session.state != UnifiedLoginState.AUTHORIZED || auth == null) {
            session.clearSecrets()
            throw IllegalStateException("登录尚未授权完成")
        }
        session.clearSecrets()
        return auth
    }

    private fun buildKgCookie(
        userid: String,
        token: String,
        device: KgDeviceContext,
        extra: Map<String, String>,
    ): String {
        val map = linkedMapOf<String, String>()
        map["userid"] = userid
        map["token"] = token
        device.dfid?.let { map["dfid"] = it }
        map["mid"] = device.mid
        map["uuid"] = device.guid
        map["KUGOU_API_GUID"] = device.guid
        map["KUGOU_API_MID"] = device.mid
        for ((k, v) in extra) {
            if (v.isNotEmpty() && !map.containsKey(k)) {
                map[k] = v
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}
