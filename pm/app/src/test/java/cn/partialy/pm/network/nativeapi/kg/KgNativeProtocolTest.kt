package cn.partialy.pm.network.nativeapi.kg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KgNativeProtocolTest {
    private val now = 1_765_497_600_000L

    @Test
    fun kgAndKlProfilesAreIsolated() {
        assertEquals("1005", KgProtocolProfile.KG.appid)
        assertEquals("20489", KgProtocolProfile.KG.clientver)
        assertFalse(KgProtocolProfile.KG.isLite)
        assertNull(KgProtocolProfile.KG.platformCookie)

        assertEquals("3116", KgProtocolProfile.KL.appid)
        assertEquals("11440", KgProtocolProfile.KL.clientver)
        assertTrue(KgProtocolProfile.KL.isLite)
        assertEquals("lite", KgProtocolProfile.KL.platformCookie)

        assertNotEquals(KgProtocolProfile.KG.androidSalt, KgProtocolProfile.KL.androidSalt)
        assertNotEquals(KgProtocolProfile.KG.rsaPublicKeyB64, KgProtocolProfile.KL.rsaPublicKeyB64)
    }

    @Test
    fun qrRequestsSwitchAppIdByProfile() {
        val device = KgDeviceContext.fromGuid("test-guid-1234")
        val kgQrKey = KgNativeLoginClient.buildGetRequest(KgProtocolProfile.KG, KgAuthEndpoint.QR_KEY, device, now).url
        val klQrKey = KgNativeLoginClient.buildGetRequest(KgProtocolProfile.KL, KgAuthEndpoint.QR_KEY, device, now).url
        assertEquals("1001", kgQrKey.queryParameter("appid"))
        assertTrue(kgQrKey.queryParameter("qrcode_txt")!!.contains("appid=1005"))
        assertTrue(klQrKey.queryParameter("qrcode_txt")!!.contains("appid=3116"))

        val kgPoll = KgNativeLoginClient.buildGetRequest(KgProtocolProfile.KG, KgAuthEndpoint.QR_POLL, device, now, qrKey = "k").url
        val klPoll = KgNativeLoginClient.buildGetRequest(KgProtocolProfile.KL, KgAuthEndpoint.QR_POLL, device, now, qrKey = "k").url
        assertEquals("1005", kgPoll.queryParameter("appid"))
        assertEquals("3116", klPoll.queryParameter("appid"))
    }

    @Test
    fun contributionCookieIncludesRequiredFieldsAndPlatform() {
        val device = KgDeviceContext.fromGuid("guid-abc", dfid = "dfid_12345678")
        val kgCookie = KgDeviceContext.buildContributionCookie(
            profile = KgProtocolProfile.KG,
            userid = "123456",
            token = "tok_abc",
            dfid = "dfid_12345678",
            device = device,
            extraFields = mapOf("vip_type" to "6", "vip_token" to "vt", "t1" to "t1val"),
        )
        assertTrue(kgCookie.contains("userid=123456"))
        assertTrue(kgCookie.contains("token=tok_abc"))
        assertTrue(kgCookie.contains("dfid=dfid_12345678"))
        assertTrue(kgCookie.contains("KUGOU_API_GUID=guid-abc"))
        assertTrue(kgCookie.contains("KUGOU_API_MID=${device.mid}"))
        assertFalse(kgCookie.contains("KUGOU_API_PLATFORM=lite"))

        val klCookie = KgDeviceContext.buildContributionCookie(
            profile = KgProtocolProfile.KL,
            userid = "123456",
            token = "tok_abc",
            dfid = "dfid_12345678",
            device = device,
        )
        assertTrue(klCookie.contains("KUGOU_API_PLATFORM=lite"))
    }

    @Test
    fun playlistAesAndSecuParamsRoundTrip() {
        val key = "abc123"
        val plain = """{"status":1,"data":{"dfid":"dfid_987654321"}}"""
        val enc = KgProtocolCrypto.playlistAesEncrypt(plain, key)
        val dec = KgProtocolCrypto.playlistAesDecrypt(java.util.Base64.getDecoder().decode(enc), key)
        assertEquals("dfid_987654321", KgDeviceRegistration.readDfid(dec))

        val tempKey = "0123456789abcdef"
        val secuHex = KgProtocolCrypto.aesEncryptWithTempKey("""{"token":"new_tok","userid":999}""", tempKey)
        val merged = KgProtocolCrypto.mergeSecuParams(
            buildJsonObject { put("secu_params", secuHex) },
            tempKey,
        )
        assertEquals("new_tok", merged["token"]?.jsonPrimitive?.content)
        assertEquals("999", merged["userid"]?.jsonPrimitive?.content)
    }

    @Test
    fun kgAndKlSmsBodiesMatchProtocolExpectations() {
        var kgBody: JsonObject? = null
        var klBody: JsonObject? = null
        val api = object : KgNativeApi {
            override suspend fun get(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, qrKey: String?, credential: KgCredential?) =
                error("unused")

            override suspend fun post(profile: KgProtocolProfile, endpoint: KgAuthEndpoint, device: KgDeviceContext, jsonBody: String, credential: KgCredential?, extraHeaders: Map<String, String>): cn.partialy.pm.network.nativeapi.auth.NativeAuthJsonReply {
                val parsed = Json.parseToJsonElement(jsonBody).jsonObject
                if (profile == KgProtocolProfile.KG) kgBody = parsed else klBody = parsed
                return cn.partialy.pm.network.nativeapi.auth.NativeAuthJsonReply(
                    Json.parseToJsonElement("""{"status":1,"error_code":0,"data":{"userid":"888","token":"tok_ok"}}""").jsonObject,
                )
            }

            override suspend fun registerDevice(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential, encryptedFactsBase64: String, pHex: String) =
                byteArrayOf()
        }

        val sms = KgNativeSmsLogin(api = api, clock = { 1700000000000L }, tempKeyProvider = { "0123456789abcdef" })
        val device = KgDeviceContext.fromGuid("guid-sms", dev = "DEV1", mac = "MAC1")
        kotlinx.coroutines.runBlocking {
            sms.verifyCode(KgProtocolProfile.KG, device, "13800138000", "123456")
            sms.verifyCode(KgProtocolProfile.KL, device, "13800138000", "123456")
        }

        val kg = requireNotNull(kgBody)
        val kl = requireNotNull(klBody)
        assertEquals("0", kg["t1"]?.jsonPrimitive?.content)
        assertEquals("0", kg["t2"]?.jsonPrimitive?.content)
        assertEquals("MCwwLDAsMCwwLDAsMCwwLDA=", kg["t3"]?.jsonPrimitive?.content)
        assertNull(kg["gitversion"])

        assertTrue(kl["t1"]?.jsonPrimitive?.content!!.length > 10)
        assertTrue(kl["t2"]?.jsonPrimitive?.content!!.length > 10)
        assertEquals("5f0b7c4", kl["gitversion"]?.jsonPrimitive?.content)
        assertNull(kl["t3"])
    }
}
