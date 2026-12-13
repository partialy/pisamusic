package cn.partialy.pm.network.nativeapi.kg

import cn.partialy.pm.network.nativeapi.auth.NativeAuthJsonReply
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KgNativeAuthFlowTest {
    @Test
    fun smsHandlesMultiAccount34175Selection() = runBlocking {
        var lastPostBody = ""
        var callCount = 0
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?) =
                error("unused")

            override suspend fun post(
                profile: KgProtocolProfile,
                endpoint: KgAuthEndpoint,
                device: KgDeviceContext,
                jsonBody: String,
                credential: KgCredential?,
                extraHeaders: Map<String, String>,
            ): NativeAuthJsonReply {
                lastPostBody = jsonBody
                callCount++
                val body = if (callCount == 1) {
                    """{"status":0,"error_code":34175,"data":{"userid_list":[{"userid":101,"nickname":"主号"},{"userid":202,"nickname":"小号"}]}}"""
                } else {
                    """{"status":1,"error_code":0,"data":{"userid":"202","token":"tok_202","vip_type":"6"}}"""
                }
                return NativeAuthJsonReply(Json.parseToJsonElement(body) as JsonObject)
            }

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }

        val sms = KgNativeSmsLogin(api = api, clock = { 1700000000000L }, tempKeyProvider = { "0123456789abcdef" })
        val device = KgDeviceContext.fromGuid("guid-multi")
        val first = sms.verifyCode(KgProtocolProfile.KG, device, "13800138000", "123456")
        assertTrue(first is KgSmsVerifyOutcome.SelectAccount)
        val candidates = (first as KgSmsVerifyOutcome.SelectAccount).candidates
        assertEquals(2, candidates.size)
        assertEquals("101", candidates[0].userid)
        assertEquals("主号", candidates[0].nickname)

        val second = sms.verifyCode(KgProtocolProfile.KG, device, "13800138000", "123456", selectedUserid = "202")
        assertTrue(second is KgSmsVerifyOutcome.Authorized)
        assertTrue(lastPostBody.contains("\"userid\":\"202\""))
        assertEquals("202", (second as KgSmsVerifyOutcome.Authorized).userid)
    }

    @Test
    fun qrFlowCreatesAndPollsAuthorized() = runBlocking {
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?): JsonObject {
                val raw = when (endpoint) {
                    KgAuthEndpoint.QR_KEY -> """{"status":1,"error_code":0,"data":{"qrcode":"qr_key_123"}}"""
                    KgAuthEndpoint.QR_POLL -> """{"status":1,"error_code":0,"data":{"status":4,"userid":777,"token":"tok_qr","dfid":"dfid_from_qr"}}"""
                    else -> error("unexpected")
                }
                return Json.parseToJsonElement(raw) as JsonObject
            }

            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>) =
                error("unused")

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }

        val qr = KgNativeQrLogin(api = api, clock = { 1000L })
        val start = qr.create(KgProtocolProfile.KG)
        assertEquals("qr_key_123", start.qrKey)
        assertTrue(start.qrUrl.contains("qr_key_123"))

        val poll = qr.poll(KgProtocolProfile.KG, start.device, start.qrKey)
        assertTrue(poll is KgQrPollOutcome.Authorized)
        val auth = poll as KgQrPollOutcome.Authorized
        assertEquals("777", auth.userid)
        assertEquals("tok_qr", auth.token)
        assertEquals("dfid_from_qr", auth.dfid)
    }
}
