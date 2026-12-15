package cn.partialy.pm.network.credentialcontribution

import android.content.Context
import cn.partialy.pm.network.api.MusicCredentialDecision
import cn.partialy.pm.network.login.PrivateProxyLoginTransport
import cn.partialy.pm.network.login.ProxyLoginSource
import cn.partialy.pm.network.login.ProxyLoginState
import cn.partialy.pm.network.login.ProxySourceLoginProtocol
import cn.partialy.pm.network.login.ProxySourceSession
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import cn.partialy.pm.network.nativeapi.kg.KgCredential
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import cn.partialy.pm.network.nativeapi.kg.KgAccountDeviceStore
import cn.partialy.pm.network.nativeapi.kg.KgDeviceRegistration
import cn.partialy.pm.network.nativeapi.kg.KgNativeQrLogin
import cn.partialy.pm.network.nativeapi.kg.KgNativeSmsLogin
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import cn.partialy.pm.network.nativeapi.kg.KgQrPollOutcome
import cn.partialy.pm.network.nativeapi.kg.KgSmsSendOutcome
import cn.partialy.pm.network.nativeapi.kg.KgSmsVerifyOutcome
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal data class SavedResubmitResult(
    val success: Boolean,
    val status: SavedContributionStatus,
    val reason: String?,
    val decision: MusicCredentialDecision? = null,
)

/**
 * 萤火计划本地官方直连/代理登录引擎（KG / KL / WY / QQ）。
 * 会话状态仅存内存；投稿时按需求将脱敏凭据加密保存到 SavedContributionCredentialStore 供本机复用。
 */
@Singleton
internal class LocalContributionLoginEngine internal constructor(
    private val qrLogin: KgNativeQrLogin,
    private val smsLogin: KgNativeSmsLogin,
    private val deviceRegistrar: suspend (KgProtocolProfile, KgDeviceContext, KgCredential) -> String,
    private val submitGateway: ContributionSubmitGateway,
    private val clock: () -> Long = System::currentTimeMillis,
    private val boundDevice: (KgProtocolProfile, String) -> KgDeviceContext? = { _, _ -> null },
    private val proxyTransport: PrivateProxyLoginTransport? = null,
    private val savedStore: SavedContributionCredentialStore? = null,
) : ContributionLoginEngine {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        submitRepo: ContributionSubmitRepository,
        proxyTransport: PrivateProxyLoginTransport,
        savedStore: SavedContributionCredentialStore,
    ) : this(
        qrLogin = KgNativeQrLogin(),
        smsLogin = KgNativeSmsLogin(),
        deviceRegistrar = KgDeviceRegistration(context)::register,
        submitGateway = submitRepo,
        boundDevice = KgAccountDeviceStore(context)::find,
        proxyTransport = proxyTransport,
        savedStore = savedStore,
    )

    private data class AuthorizedPayload(
        val userid: String,
        val token: String,
        val extraFields: Map<String, String>,
        var dfid: String?,
        val authorizedUntil: Long,
        var proxyCookie: String? = null,
        val nickname: String = "",
        val avatarUrl: String = "",
    ) {
        fun clear() {
            dfid = null
            proxyCookie = null
        }
    }

    private class LocalSession(
        val id: String,
        val owner: ContributionLoginRepository.Owner,
        val source: String,
        val profile: KgProtocolProfile?,
        val method: String,
        val consentVersion: String,
        val updateCredentialId: String?,
        val device: KgDeviceContext,
        val expiresAt: Long,
        var state: String,
        var qrKey: String? = null,
        var qrUrl: String? = null,
        var phone: String = "",
        var lastCode: String = "",
        var cooldownUntil: Long = 0L,
        var candidates: List<SmsAccountCandidate> = emptyList(),
        var authorized: AuthorizedPayload? = null,
        var result: MusicCredentialDecision? = null,
        var reason: String? = null,
        var busy: Boolean = false,
        var proxySession: ProxySourceSession? = null,
    ) {
        fun clearSecrets() {
            phone = ""
            lastCode = ""
            qrKey = null
            qrUrl = null
            candidates = emptyList()
            authorized?.clear()
            authorized = null
            proxySession?.clearSecrets()
        }

        fun toDto(): ContributionLoginSession = ContributionLoginSession(
            sessionId = id,
            source = source,
            method = method,
            loginMode = "local",
            state = state,
            expiresAt = expiresAt,
            qrImage = if (state in setOf("WAIT_SCAN", "WAIT_CONFIRM")) proxySession?.qrImage else null,
            qrUrl = if (state in setOf("WAIT_SCAN", "WAIT_CONFIRM")) qrUrl else null,
            result = result,
            reason = reason,
            smsCandidates = if (state == "SELECT_ACCOUNT") candidates else emptyList(),
            cooldownUntil = cooldownUntil,
            canRetryDevice = state == "DEVICE_REGISTRATION_FAILED",
            canRetrySubmit = state == "SUBMISSION_FAILED",
        )
    }

    private val mutex = Mutex()
    private var activeSession: LocalSession? = null

    private fun resolveKgProfile(source: String): KgProtocolProfile? = when (source) {
        "kg" -> KgProtocolProfile.KG
        "kg-lite" -> KgProtocolProfile.KL
        "wy", "qq" -> null
        else -> error("本地登录暂不支持该音源")
    }

    private suspend fun getSession(owner: ContributionLoginRepository.Owner, sessionId: String): LocalSession =
        mutex.withLock {
            val s = activeSession
            check(s != null && s.id == sessionId && s.owner == owner) { "登录会话不存在或已过期" }
            s
        }

    override suspend fun start(
        owner: ContributionLoginRepository.Owner,
        input: ContributionLoginStart,
    ): ContributionLoginSession {
        val profile = resolveKgProfile(input.source)
        require(input.method == "qr" || input.method == "sms") { "登录方式无效" }
        require(input.consentAccepted && input.consentVersion.isNotBlank()) { "请阅读并同意最新授权说明" }

        val sessionId = UUID.randomUUID().toString()
        val device = KgDeviceContext.fromGuid()
        val now = clock()
        val ttl = if (input.method == "qr") KgNativeQrLogin.DEFAULT_TTL_MS else 300_000L

        if (profile == null) {
            val transport = proxyTransport ?: error("代理登录服务未就绪")
            val proxySource = ProxyLoginSource.fromId(input.source) ?: error("不支持的代理登录源")
            val endpoint = transport.resolveEndpoint(proxySource)
            val proxySession = ProxySourceSession(
                source = proxySource,
                method = input.method,
                endpoint = endpoint,
                expiresAt = now + ttl,
            )
            if (input.method == "qr") {
                ProxySourceLoginProtocol.startQr(transport, proxySession)
            }
            val created = LocalSession(
                id = sessionId,
                owner = owner,
                source = input.source,
                profile = null,
                method = input.method,
                consentVersion = input.consentVersion,
                updateCredentialId = input.updateCredentialId,
                device = device,
                expiresAt = now + ttl,
                state = if (input.method == "qr") "WAIT_SCAN" else "READY",
                qrUrl = proxySession.qrUrl,
                proxySession = proxySession,
            )
            mutex.withLock {
                activeSession?.clearSecrets()
                activeSession = created
            }
            return created.toDto()
        }

        if (input.method == "sms") {
            val created = LocalSession(
                id = sessionId,
                owner = owner,
                source = input.source,
                profile = profile,
                method = "sms",
                consentVersion = input.consentVersion,
                updateCredentialId = input.updateCredentialId,
                device = device,
                expiresAt = now + ttl,
                state = "READY",
            )
            mutex.withLock {
                activeSession?.clearSecrets()
                activeSession = created
            }
            return created.toDto()
        }

        val qrStart = qrLogin.create(profile, device)
        val created = LocalSession(
            id = sessionId,
            owner = owner,
            source = input.source,
            profile = profile,
            method = "qr",
            consentVersion = input.consentVersion,
            updateCredentialId = input.updateCredentialId,
            device = qrStart.device,
            expiresAt = qrStart.expiresAt,
            state = "WAIT_SCAN",
            qrKey = qrStart.qrKey,
            qrUrl = qrStart.qrUrl,
        )
        mutex.withLock {
            activeSession?.clearSecrets()
            activeSession = created
        }
        return created.toDto()
    }

    override suspend fun poll(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession {
        val s = getSession(owner, sessionId)
        val (qrKey, shouldPoll) = mutex.withLock {
            if (s.state in setOf("COMPLETED", "EXPIRED", "FAILED", "ACTION_REQUIRED", "DEVICE_REGISTRATION_FAILED", "SUBMISSION_FAILED")) {
                return s.toDto()
            }
            if (clock() >= s.expiresAt) {
                s.state = "EXPIRED"
                s.reason = "二维码已过期，请重新获取"
                s.clearSecrets()
                return s.toDto()
            }
            if (s.busy || s.method != "qr" || s.state !in setOf("WAIT_SCAN", "WAIT_CONFIRM")) {
                return s.toDto()
            }
            s.busy = true
            s.qrKey to true
        }
        if (!shouldPoll) return s.toDto()
        if (s.profile != null && qrKey == null) return s.toDto()

        return try {
            var authorized = false
            if (s.profile != null) {
                val outcome = qrLogin.poll(s.profile, s.device, qrKey!!)
                mutex.withLock {
                    if (activeSession !== s) return s.toDto()
                    if (clock() >= s.expiresAt) {
                        s.state = "EXPIRED"
                        s.reason = "二维码已过期，请重新获取"
                        s.clearSecrets()
                        return s.toDto()
                    }
                    when (outcome) {
                        is KgQrPollOutcome.Pending -> {
                            when (outcome.state) {
                                "expired" -> {
                                    s.state = "EXPIRED"
                                    s.reason = "二维码已过期，请重新获取"
                                    s.clearSecrets()
                                }
                                "confirming" -> s.state = "WAIT_CONFIRM"
                                "waiting" -> s.state = "WAIT_SCAN"
                            }
                        }
                        is KgQrPollOutcome.Authorized -> {
                            s.authorized = AuthorizedPayload(
                                userid = outcome.userid,
                                token = outcome.token,
                                extraFields = outcome.extraFields,
                                dfid = outcome.dfid,
                                authorizedUntil = clock() + AUTHORIZED_TTL_MS,
                                nickname = outcome.nickname,
                            )
                            s.state = "REGISTERING_DEVICE"
                            s.reason = null
                            authorized = true
                        }
                    }
                }
            } else {
                val transport = proxyTransport ?: error("代理登录服务未就绪")
                val p = s.proxySession ?: error("代理会话缺失")
                ProxySourceLoginProtocol.pollQr(transport, p)
                mutex.withLock {
                    if (activeSession !== s) return s.toDto()
                    if (clock() >= s.expiresAt && p.state != ProxyLoginState.AUTHORIZED) {
                        s.state = "EXPIRED"
                        s.reason = "二维码已过期，请重新获取"
                        s.clearSecrets()
                        return s.toDto()
                    }
                    when (p.state) {
                        ProxyLoginState.AUTHORIZED -> {
                            val auth = p.authorized ?: error("缺少授权凭据")
                            s.authorized = AuthorizedPayload(
                                userid = auth.accountId,
                                token = "",
                                extraFields = emptyMap(),
                                dfid = null,
                                authorizedUntil = clock() + AUTHORIZED_TTL_MS,
                                proxyCookie = auth.cookie,
                                nickname = auth.nickname.orEmpty(),
                                avatarUrl = auth.avatar.orEmpty(),
                            )
                            s.state = "SUBMITTING"
                            s.reason = null
                            authorized = true
                        }
                        ProxyLoginState.EXPIRED, ProxyLoginState.REJECTED, ProxyLoginState.FAILED -> {
                            s.state = p.state.name
                            s.reason = p.reason
                            s.clearSecrets()
                        }
                        ProxyLoginState.WAIT_CONFIRM -> s.state = "WAIT_CONFIRM"
                        else -> s.state = "WAIT_SCAN"
                    }
                }
            }
            if (authorized) {
                completeDeviceAndSubmit(s)
            } else {
                mutex.withLock { s.toDto() }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mutex.withLock {
                if (activeSession === s) {
                    s.reason = e.message ?: "扫码状态查询失败"
                }
                s.toDto()
            }
        } finally {
            mutex.withLock { s.busy = false }
        }
    }

    override suspend fun sendSms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        phone: String,
    ): ContributionLoginSession {
        val s = getSession(owner, sessionId)
        val cooldown = mutex.withLock {
            check(s.method == "sms" && s.state in setOf("READY", "SMS_SENT", "SELECT_ACCOUNT")) { "当前状态不支持发送短信" }
            check(!s.busy) { "操作进行中" }
            val now = clock()
            if (s.cooldownUntil > now) {
                val left = ((s.cooldownUntil - now + 999L) / 1000L).coerceAtLeast(1L)
                error("请等待 ${left} 秒后再重新获取验证码")
            }
            s.busy = true
            s.cooldownUntil
        }
        return try {
            val profile = s.profile
            if (profile != null) {
                when (val res = smsLogin.sendCode(profile, s.device, phone, cooldown)) {
                    is KgSmsSendOutcome.Sent -> mutex.withLock {
                        if (activeSession === s) {
                            s.phone = phone.trim()
                            s.cooldownUntil = res.cooldownUntil
                            s.state = "SMS_SENT"
                            s.candidates = emptyList()
                            s.reason = "验证码已发送至 ${res.maskedMobile}"
                        }
                        s.toDto()
                    }
                    is KgSmsSendOutcome.RiskControl -> mutex.withLock {
                        if (activeSession === s) {
                            s.state = "ACTION_REQUIRED"
                            s.reason = res.message
                            s.clearSecrets()
                        }
                        s.toDto()
                    }
                }
            } else {
                val transport = proxyTransport ?: error("代理登录服务未就绪")
                val p = s.proxySession ?: error("代理会话缺失")
                ProxySourceLoginProtocol.sendSms(transport, p, phone.trim())
                mutex.withLock {
                    if (activeSession === s) {
                        if (p.state == ProxyLoginState.SMS_SENT) {
                            s.phone = phone.trim()
                            s.cooldownUntil = p.cooldownUntil ?: (clock() + 60_000L)
                            s.state = "SMS_SENT"
                            s.candidates = emptyList()
                            s.reason = null
                        } else {
                            s.state = p.state.name
                            s.reason = p.reason
                            s.clearSecrets()
                        }
                    }
                    s.toDto()
                }
            }
        } finally {
            mutex.withLock { s.busy = false }
        }
    }

    override suspend fun verifySms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        code: String,
        selectedUserid: String?,
    ): ContributionLoginSession {
        val s = getSession(owner, sessionId)
        val phone = mutex.withLock {
            check(s.method == "sms" && s.state in setOf("SMS_SENT", "SELECT_ACCOUNT")) { "请先获取短信验证码" }
            check(!s.busy) { "操作进行中" }
            s.busy = true
            if (selectedUserid == null) s.lastCode = code.trim()
            s.phone
        }
        val effectiveCode = code.ifBlank { mutex.withLock { s.lastCode } }
        var authorized = false
        try {
            val profile = s.profile
            if (profile != null) {
                when (val res = smsLogin.verifyCode(profile, s.device, phone, effectiveCode, selectedUserid)) {
                    is KgSmsVerifyOutcome.RiskControl -> mutex.withLock {
                        if (activeSession === s) {
                            s.state = "ACTION_REQUIRED"
                            s.reason = res.message
                            s.clearSecrets()
                        }
                        return s.toDto()
                    }
                    is KgSmsVerifyOutcome.SelectAccount -> mutex.withLock {
                        if (activeSession === s) {
                            s.candidates = res.candidates
                            s.state = "SELECT_ACCOUNT"
                            s.reason = "该手机号绑定了多个账号，请选择要授权的账号"
                        }
                        return s.toDto()
                    }
                    is KgSmsVerifyOutcome.Authorized -> mutex.withLock {
                        if (activeSession !== s) return s.toDto()
                        s.authorized = AuthorizedPayload(
                            userid = res.userid,
                            token = res.token,
                            extraFields = res.extraFields,
                            dfid = res.dfid,
                            authorizedUntil = clock() + AUTHORIZED_TTL_MS,
                            nickname = res.nickname,
                        )
                        s.phone = ""
                        s.lastCode = ""
                        s.candidates = emptyList()
                        s.state = "REGISTERING_DEVICE"
                        s.reason = null
                        authorized = true
                    }
                }
            } else {
                val transport = proxyTransport ?: error("代理登录服务未就绪")
                val p = s.proxySession ?: error("代理会话缺失")
                try {
                    ProxySourceLoginProtocol.verifySms(transport, p, effectiveCode)
                    mutex.withLock {
                        if (activeSession !== s) return s.toDto()
                        val auth = p.authorized ?: error("缺少授权凭据")
                        s.authorized = AuthorizedPayload(
                            userid = auth.accountId,
                            token = "",
                            extraFields = emptyMap(),
                            dfid = null,
                            authorizedUntil = clock() + AUTHORIZED_TTL_MS,
                            proxyCookie = auth.cookie,
                            nickname = auth.nickname.orEmpty(),
                            avatarUrl = auth.avatar.orEmpty(),
                        )
                        s.phone = ""
                        s.lastCode = ""
                        s.state = "SUBMITTING"
                        s.reason = null
                        authorized = true
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    mutex.withLock {
                        if (activeSession === s) {
                            s.state = p.state.name
                            s.reason = p.reason ?: e.message
                            if (p.state == ProxyLoginState.FAILED) s.clearSecrets()
                        }
                        return s.toDto()
                    }
                }
            }
        } finally {
            mutex.withLock { if (!authorized) s.busy = false }
        }
        return try {
            completeDeviceAndSubmit(s)
        } finally {
            mutex.withLock { s.busy = false }
        }
    }

    override suspend fun retryDeviceRegistration(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession {
        val s = getSession(owner, sessionId)
        mutex.withLock {
            check(!s.busy) { "操作进行中" }
            val auth = s.authorized
            if (auth == null || clock() >= auth.authorizedUntil) {
                s.state = "EXPIRED"
                s.reason = "临时授权已过期，请重新登录"
                s.clearSecrets()
                return s.toDto()
            }
            s.busy = true
            s.state = "REGISTERING_DEVICE"
            s.reason = null
        }
        return try {
            completeDeviceAndSubmit(s)
        } finally {
            mutex.withLock { s.busy = false }
        }
    }

    override suspend fun retrySubmit(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession {
        val s = getSession(owner, sessionId)
        mutex.withLock {
            check(!s.busy) { "操作进行中" }
            val auth = s.authorized
            if (auth == null || clock() >= auth.authorizedUntil) {
                s.state = "EXPIRED"
                s.reason = "临时授权已过期，请重新登录"
                s.clearSecrets()
                return s.toDto()
            }
            s.busy = true
            s.state = "SUBMITTING"
            s.reason = null
        }
        return try {
            val existing = submitGateway.querySubmission(s.owner, s.id)
            if (existing != null) {
                mutex.withLock {
                    if (activeSession === s) {
                        s.result = existing
                        s.state = "COMPLETED"
                        s.reason = existing.reason
                        s.clearSecrets()
                    }
                    return s.toDto()
                }
            }
            completeDeviceAndSubmit(s)
        } finally {
            mutex.withLock { s.busy = false }
        }
    }

    private suspend fun completeDeviceAndSubmit(s: LocalSession): ContributionLoginSession {
        val auth = mutex.withLock { s.authorized } ?: return mutex.withLock { s.toDto() }
        if (clock() >= auth.authorizedUntil) {
            return mutex.withLock {
                if (activeSession === s) {
                    s.state = "EXPIRED"
                    s.reason = "临时授权已过期，请重新登录"
                    s.clearSecrets()
                }
                s.toDto()
            }
        }

        val cookie = if (s.profile != null) {
            val dfid = auth.dfid?.takeIf { KgDeviceContext.validDfid(it) } ?: try {
                deviceRegistrar(s.profile, s.device.copy(dfid = auth.dfid), KgCredential(auth.userid, auth.token))
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                return mutex.withLock {
                    if (activeSession === s) {
                        s.state = "DEVICE_REGISTRATION_FAILED"
                        s.reason = e.message ?: "设备注册失败，请重试"
                    }
                    s.toDto()
                }
            }

            mutex.withLock {
                if (activeSession !== s) return s.toDto()
                auth.dfid = dfid
                s.state = "SUBMITTING"
                s.reason = null
            }

            KgDeviceContext.buildContributionCookie(
                profile = s.profile,
                userid = auth.userid,
                token = auth.token,
                dfid = dfid,
                device = boundDevice(s.profile, auth.userid) ?: s.device,
                extraFields = auth.extraFields,
            )
        } else {
            mutex.withLock {
                if (activeSession !== s) return s.toDto()
                s.state = "SUBMITTING"
                s.reason = null
            }
            auth.proxyCookie ?: error("代理授权凭据缺失")
        }

        val decision = try {
            submitGateway.submit(
                owner = s.owner,
                source = s.source,
                cookie = cookie,
                consentVersion = s.consentVersion,
                idempotencyKey = s.id,
                updateCredentialId = s.updateCredentialId,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: SubmissionUncertainException) {
            savedStore?.upsert(
                source = s.source,
                accountId = auth.userid,
                nickname = auth.nickname,
                avatarUrl = auth.avatarUrl,
                cookie = cookie,
                status = SavedContributionStatus.UNKNOWN,
                lastReason = e.message ?: "提交结果未知",
                now = clock(),
            )
            return mutex.withLock {
                if (activeSession === s) {
                    s.state = "SUBMISSION_FAILED"
                    s.reason = e.message ?: "投稿失败，请重试"
                }
                s.toDto()
            }
        } catch (e: Exception) {
            savedStore?.upsert(
                source = s.source,
                accountId = auth.userid,
                nickname = auth.nickname,
                avatarUrl = auth.avatarUrl,
                cookie = cookie,
                status = SavedContributionStatus.UNKNOWN,
                lastReason = e.message ?: "投稿失败",
                now = clock(),
            )
            return mutex.withLock {
                if (activeSession === s) {
                    s.state = "SUBMISSION_FAILED"
                    s.reason = e.message ?: "投稿失败，请重试"
                }
                s.toDto()
            }
        }

        val savedStatus = if (decision.decision in setOf("approved", "pending")) {
            SavedContributionStatus.SUBMITTED
        } else {
            SavedContributionStatus.FAILED
        }
        savedStore?.upsert(
            source = s.source,
            accountId = auth.userid,
            nickname = auth.nickname,
            avatarUrl = auth.avatarUrl,
            cookie = cookie,
            status = savedStatus,
            lastReason = decision.reason,
            now = clock(),
        )

        return mutex.withLock {
            if (activeSession === s) {
                s.result = decision
                s.state = "COMPLETED"
                s.reason = decision.reason
                s.clearSecrets()
            }
            s.toDto()
        }
    }

    suspend fun resubmitSaved(
        owner: ContributionLoginRepository.Owner,
        savedId: String,
        consentVersion: String,
    ): SavedResubmitResult {
        val store = savedStore ?: error("本地凭据存储未就绪")
        val record = store.readRecord(savedId) ?: error("已保存的凭据不存在")
        return try {
            val decision = submitGateway.submit(
                owner = owner,
                source = record.source,
                cookie = record.cookie,
                consentVersion = consentVersion,
                idempotencyKey = UUID.randomUUID().toString(),
                updateCredentialId = null,
            )
            val status = if (decision.decision in setOf("approved", "pending")) {
                SavedContributionStatus.SUBMITTED
            } else {
                SavedContributionStatus.FAILED
            }
            store.updateStatus(savedId, status, decision.reason, clock())
            SavedResubmitResult(
                success = status == SavedContributionStatus.SUBMITTED,
                status = status,
                reason = decision.reason,
                decision = decision,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val reason = e.message ?: "重新投稿失败"
            store.updateStatus(savedId, SavedContributionStatus.UNKNOWN, reason, clock())
            SavedResubmitResult(
                success = false,
                status = SavedContributionStatus.UNKNOWN,
                reason = reason,
                decision = null,
            )
        }
    }

    override suspend fun cancel(owner: ContributionLoginRepository.Owner, sessionId: String) {
        mutex.withLock {
            val s = activeSession
            if (s != null && (s.id == sessionId || s.owner == owner)) {
                s.clearSecrets()
                activeSession = null
            }
        }
    }

    companion object {
        private const val AUTHORIZED_TTL_MS = 300_000L
    }
}
