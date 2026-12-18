package cn.partialy.pm.network.credentialcontribution

import cn.partialy.pm.network.api.MusicCredentialDecision
import cn.partialy.pm.network.nativeapi.auth.NativeAuthJsonReply
import cn.partialy.pm.network.nativeapi.kg.KgAuthEndpoint
import cn.partialy.pm.network.nativeapi.kg.KgCredential
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import cn.partialy.pm.network.nativeapi.kg.KgNativeApi
import cn.partialy.pm.network.nativeapi.kg.KgNativeQrLogin
import cn.partialy.pm.network.nativeapi.kg.KgNativeSmsLogin
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalContributionLoginEngineTest {
    private val owner = ContributionLoginRepository.Owner("u1", 1L)

    @Test
    fun qrFlowRegistersDeviceAndSubmitsStandardCookie() = runBlocking {
        var submittedSource: String? = null
        var submittedCookie: String? = null
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?): JsonObject {
                val raw = when (endpoint) {
                    KgAuthEndpoint.QR_KEY -> """{"status":1,"error_code":0,"data":{"qrcode":"qr_key_kg"}}"""
                    KgAuthEndpoint.QR_POLL -> """{"status":1,"error_code":0,"data":{"status":4,"userid":10001,"token":"tok_kg","vip_type":"6"}}"""
                    else -> error("unused")
                }
                return Json.parseToJsonElement(raw) as JsonObject
            }

            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>) =
                error("unused")

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }
        val gateway = object : ContributionSubmitGateway {
            override suspend fun submit(owner: ContributionLoginRepository.Owner, source: String, cookie: String, consentVersion: String, idempotencyKey: String, updateCredentialId: String?): MusicCredentialDecision {
                submittedSource = source
                submittedCookie = cookie
                return MusicCredentialDecision(decision = "approved", credentialId = "cred-1", enabled = true)
            }

            override suspend fun querySubmission(owner: ContributionLoginRepository.Owner, id: String) = null
        }

        val engine = LocalContributionLoginEngine(
            qrLogin = KgNativeQrLogin(api = api, clock = { 1000L }),
            smsLogin = KgNativeSmsLogin(api = api, clock = { 1000L }),
            deviceRegistrar = { _, _, _ -> "dfid_registered_1234" },
            submitGateway = gateway,
            clock = { 1000L },
        )

        val start = engine.start(owner, ContributionLoginStart("kg", "qr", "v1", true))
        assertEquals("WAIT_SCAN", start.state)
        assertTrue(start.qrUrl!!.contains("qr_key_kg"))

        val done = engine.poll(owner, start.sessionId)
        assertEquals("COMPLETED", done.state)
        assertEquals("approved", done.result?.decision)
        assertEquals("kg", submittedSource)
        val cookie = requireNotNull(submittedCookie)
        assertTrue(cookie.contains("userid=10001"))
        assertTrue(cookie.contains("dfid=dfid_registered_1234"))
        assertTrue(cookie.contains("KUGOU_API_GUID="))
        assertTrue(cookie.contains("KUGOU_API_MID="))
    }

    @Test
    fun deviceFailureStopsSubmissionAndAllowsRetry() = runBlocking {
        var regAttempts = 0
        var submitCalls = 0
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?): JsonObject {
                val raw = when (endpoint) {
                    KgAuthEndpoint.QR_KEY -> """{"status":1,"error_code":0,"data":{"qrcode":"qr_key_kl"}}"""
                    KgAuthEndpoint.QR_POLL -> """{"status":1,"error_code":0,"data":{"status":4,"userid":20002,"token":"tok_kl"}}"""
                    else -> error("unused")
                }
                return Json.parseToJsonElement(raw) as JsonObject
            }

            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>) =
                error("unused")

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }
        val gateway = object : ContributionSubmitGateway {
            override suspend fun submit(owner: ContributionLoginRepository.Owner, source: String, cookie: String, consentVersion: String, idempotencyKey: String, updateCredentialId: String?): MusicCredentialDecision {
                submitCalls++
                return MusicCredentialDecision(decision = "pending", submissionId = "sub-1")
            }

            override suspend fun querySubmission(owner: ContributionLoginRepository.Owner, id: String) = null
        }

        val engine = LocalContributionLoginEngine(
            qrLogin = KgNativeQrLogin(api = api, clock = { 1000L }),
            smsLogin = KgNativeSmsLogin(api = api, clock = { 1000L }),
            deviceRegistrar = { _, _, _ ->
                regAttempts++
                if (regAttempts == 1) error("注册失败") else "dfid_retry_123456"
            },
            submitGateway = gateway,
            clock = { 1000L },
        )

        val start = engine.start(owner, ContributionLoginStart("kg-lite", "qr", "v1", true))
        val failed = engine.poll(owner, start.sessionId)
        assertEquals("DEVICE_REGISTRATION_FAILED", failed.state)
        assertTrue(failed.canRetryDevice)
        assertEquals(0, submitCalls)

        val retried = engine.retryDeviceRegistration(owner, start.sessionId)
        assertEquals("COMPLETED", retried.state)
        assertEquals("pending", retried.result?.decision)
        assertEquals(1, submitCalls)
    }

    @Test
    fun smsMultiAccountAndSubmitRecoveryWork() = runBlocking {
        var verifyStep = 0
        var queryCalls = 0
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?) =
                error("unused")

            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>): NativeAuthJsonReply {
                val raw = when (endpoint) {
                    KgAuthEndpoint.SMS_SEND -> """{"status":1,"error_code":0}"""
                    KgAuthEndpoint.SMS_LOGIN -> {
                        verifyStep++
                        if (verifyStep == 1) {
                            """{"status":0,"error_code":34175,"data":{"userid_list":[{"userid":111,"nickname":"大号"},{"userid":222,"nickname":"小号"}]}}"""
                        } else {
                            """{"status":1,"error_code":0,"data":{"userid":"222","token":"tok_222","dfid":"dfid_sms_123456"}}"""
                        }
                    }
                    else -> error("unused")
                }
                return NativeAuthJsonReply(Json.parseToJsonElement(raw) as JsonObject)
            }

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }
        val gateway = object : ContributionSubmitGateway {
            override suspend fun submit(owner: ContributionLoginRepository.Owner, source: String, cookie: String, consentVersion: String, idempotencyKey: String, updateCredentialId: String?): MusicCredentialDecision {
                throw SubmissionUncertainException("网络超时")
            }

            override suspend fun querySubmission(owner: ContributionLoginRepository.Owner, id: String): MusicCredentialDecision? {
                queryCalls++
                return MusicCredentialDecision(decision = "approved", credentialId = "cred-222", enabled = true)
            }
        }

        val engine = LocalContributionLoginEngine(
            qrLogin = KgNativeQrLogin(api = api, clock = { 1000L }),
            smsLogin = KgNativeSmsLogin(api = api, clock = { 1000L }, tempKeyProvider = { "0123456789abcdef" }),
            deviceRegistrar = { _, _, _ -> error("should use dfid from sms") },
            submitGateway = gateway,
            clock = { 1000L },
        )

        val ready = engine.start(owner, ContributionLoginStart("kg", "sms", "v1", true))
        val sent = engine.sendSms(owner, ready.sessionId, "13800138000")
        assertEquals("SMS_SENT", sent.state)

        val select = engine.verifySms(owner, ready.sessionId, "123456")
        assertEquals("SELECT_ACCOUNT", select.state)
        assertEquals(2, select.smsCandidates.size)

        val submitFailed = engine.verifySms(owner, ready.sessionId, "", selectedUserid = "222")
        assertEquals("SUBMISSION_FAILED", submitFailed.state)
        assertTrue(submitFailed.canRetrySubmit)

        val recovered = engine.retrySubmit(owner, ready.sessionId)
        assertEquals("COMPLETED", recovered.state)
        assertEquals(1, queryCalls)
        assertNotNull(recovered.result)
        assertNull(recovered.qrUrl)
    }

    @Test
    fun wyAndQqSmsStartUsesProxyPathInsteadOfRejectingSource() = runBlocking {
        val dummyApi = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?) = error("unused")
            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>) = error("unused")
            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) = byteArrayOf()
        }
        val dummyGateway = object : ContributionSubmitGateway {
            override suspend fun submit(owner: ContributionLoginRepository.Owner, source: String, cookie: String, consentVersion: String, idempotencyKey: String, updateCredentialId: String?) = error("unused")
            override suspend fun querySubmission(owner: ContributionLoginRepository.Owner, id: String) = null
        }
        val engine = LocalContributionLoginEngine(
            qrLogin = KgNativeQrLogin(api = dummyApi, clock = { 1000L }),
            smsLogin = KgNativeSmsLogin(api = dummyApi, clock = { 1000L }),
            deviceRegistrar = { _, _, _ -> "" },
            submitGateway = dummyGateway,
            proxyTransport = null,
        )

        for (source in listOf("wy", "qq")) {
            val err = runCatching {
                engine.start(owner, ContributionLoginStart(source, "sms", "v1", true))
            }.exceptionOrNull()
            assertNotNull(err)
            assertEquals("代理登录服务未就绪", err!!.message)
        }
    }
}
