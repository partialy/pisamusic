package cn.partialy.pm.conceptvip.auth

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.ConceptEndpoint
import cn.partialy.pm.conceptvip.api.ConceptVipAccountApi
import cn.partialy.pm.conceptvip.api.ConceptVipLiteCrypto
import cn.partialy.pm.conceptvip.api.ConceptVipProtocol
import cn.partialy.pm.conceptvip.api.DirectCredential
import cn.partialy.pm.conceptvip.api.DirectDevice
import cn.partialy.pm.conceptvip.api.DirectPostResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConceptVipSmsLoginTest {

    private class FakeAccess(initial: List<ConceptVipAccount> = emptyList()) : ConceptVipAccountAccess {
        var accounts = initial
        override fun read(): List<ConceptVipAccount> = accounts
        override fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean =
            commit(account, expectedRevision) != null

        override fun commit(account: ConceptVipAccount, expectedRevision: String?): ConceptVipAccount? {
            val current = accounts.firstOrNull { it.userid == account.userid }
            if (current?.credentialRevision != expectedRevision) return null
            val next = account.copy(
                dfid = current?.dfid ?: account.dfid,
                mid = current?.mid ?: account.mid,
                uuid = current?.uuid ?: account.uuid,
                extraCookieFields = (current?.extraCookieFields ?: emptyMap()) + account.extraCookieFields,
                credentialRevision = "rev-${accounts.size + 1}",
            )
            accounts = accounts.filterNot { it.userid == next.userid } + next
            return next
        }
    }

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `send enforces 60s cooldown and verify decrypts secu_params and commits`() = runBlocking {
        var now = 1_700_000_000_000L
        val fixedKey = "abcdefghijklmnop"
        val access = FakeAccess()
        val capturedPosts = mutableListOf<Pair<ConceptEndpoint, String>>()

        val api = object : ConceptVipAccountApi {
            override suspend fun get(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                qrKey: String?,
                credential: DirectCredential?,
            ): JsonObject = error("not used")

            override suspend fun post(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                jsonBody: String,
                credential: DirectCredential?,
                extraHeaders: Map<String, String>,
            ): DirectPostResult {
                capturedPosts += endpoint to jsonBody
                return when (endpoint) {
                    ConceptEndpoint.SMS_SEND -> DirectPostResult(json("""{"status":1,"error_code":0}"""))
                    ConceptEndpoint.SMS_LOGIN -> {
                        val secu = ConceptVipLiteCrypto.aesEncryptWithTempKey(
                            """{"token":"tok_abc123","t1":"t1_val"}""",
                            fixedKey,
                        )
                        DirectPostResult(
                            json(
                                """{"status":1,"error_code":0,"data":{"userid":888001,"nickname":"概念玩家","dfid":"dfid_12345678","secu_params":"$secu","vip_type":1,"vip_token":"vt_1"}}"""
                            )
                        )
                    }
                    else -> error("unexpected")
                }
            }
        }

        val sms = ConceptVipSmsLogin(access, api, clock = { now }, tempKeyProvider = { fixedKey })
        val sent = sms.send("13800138000")
        assertTrue(sent is SmsSendResult.Sent)
        assertEquals("138****8000", (sent as SmsSendResult.Sent).maskedMobile)

        // 冷却期内再次发送被拦截，且异常不含手机号
        val cooldownErr = runCatching { sms.send("13800138000") }.exceptionOrNull()
        assertNotNull(cooldownErr)
        assertFalse(cooldownErr!!.message.orEmpty().contains("13800138000"))

        now += 10_000L
        val verified = sms.verify("123456")
        assertTrue(verified is SmsVerifyResult.Completed)
        val completed = verified as SmsVerifyResult.Completed
        assertEquals("888001", completed.userid)
        assertTrue(completed.hasDeviceBinding)
        assertEquals("tok_abc123", access.accounts.single().token)
        assertEquals("t1_val", access.accounts.single().extraCookieFields["t1"])

        // 验证签名与请求体脱敏字段
        val loginBody = Json.parseToJsonElement(capturedPosts[1].second).jsonObject
        assertEquals("13*****0", loginBody["mobile"]?.jsonPrimitive?.contentOrNull)
        val postReq = ConceptVipProtocol.postRequest(
            ConceptEndpoint.SMS_SEND,
            ConceptVipProtocol.deviceFromGuid("guid-1"),
            now,
            capturedPosts[0].second,
        )
        assertTrue(postReq.url.queryParameter("signature")?.length == 32)
        assertEquals("3116", postReq.url.queryParameter("appid"))
    }

    @Test
    fun `relogin rejects mismatched target userid without overwriting`() = runBlocking {
        val device = ConceptVipProtocol.deviceFromGuid("fixed-guid-1")
        val existing = ConceptVipAccount(
            userid = "10001",
            token = "old-token",
            dfid = "dfid_keep_001",
            mid = device.mid,
            extraCookieFields = mapOf("KUGOU_API_GUID" to device.guid, "KUGOU_API_MID" to device.mid),
            credentialRevision = "rev-keep",
        )
        val access = FakeAccess(listOf(existing))
        val api = object : ConceptVipAccountApi {
            override suspend fun get(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                qrKey: String?,
                credential: DirectCredential?,
            ): JsonObject = error("not used")

            override suspend fun post(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                jsonBody: String,
                credential: DirectCredential?,
                extraHeaders: Map<String, String>,
            ): DirectPostResult = when (endpoint) {
                ConceptEndpoint.SMS_SEND -> DirectPostResult(json("""{"status":1,"error_code":0}"""))
                ConceptEndpoint.SMS_LOGIN -> DirectPostResult(
                    json("""{"status":1,"error_code":0,"data":{"userid":99999,"token":"wrong-user-token"}}""")
                )
                else -> error("unexpected")
            }
        }
        val sms = ConceptVipSmsLogin(access, api, clock = { 1_700_000_000_000L })
        sms.send("13900139000", targetUserid = "10001", expectedRevision = "rev-keep")
        val err = runCatching { sms.verify("654321") }.exceptionOrNull()
        assertNotNull(err)
        assertEquals("old-token", access.accounts.single().token)
        assertEquals("rev-keep", access.accounts.single().credentialRevision)
    }

    @Test
    fun `risk control and multi account selection are surfaced cleanly`() = runBlocking {
        val access = FakeAccess()
        var mode = "risk"
        val api = object : ConceptVipAccountApi {
            override suspend fun get(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                qrKey: String?,
                credential: DirectCredential?,
            ): JsonObject = error("not used")

            override suspend fun post(
                endpoint: ConceptEndpoint,
                device: DirectDevice,
                jsonBody: String,
                credential: DirectCredential?,
                extraHeaders: Map<String, String>,
            ): DirectPostResult = when (endpoint) {
                ConceptEndpoint.SMS_SEND -> {
                    if (mode == "risk") DirectPostResult(buildJsonObject { put("status", 0) }, ssaCode = "1001")
                    else DirectPostResult(json("""{"status":1,"error_code":0}"""))
                }
                ConceptEndpoint.SMS_LOGIN -> {
                    if (mode == "multi") {
                        DirectPostResult(
                            json("""{"status":0,"error_code":34175,"data":{"userid_list":[{"userid":"111","nickname":"号A"},{"userid":"222","nickname":"号B"}]}}""")
                        )
                    } else {
                        DirectPostResult(json("""{"status":1,"error_code":0,"data":{"userid":222,"token":"tok_222"}}"""))
                    }
                }
                else -> error("unexpected")
            }
        }
        val sms = ConceptVipSmsLogin(access, api, clock = { 1_700_000_000_000L })
        val risk = sms.send("13700137000")
        assertTrue(risk is SmsSendResult.RiskControl)

        mode = "multi"
        assertTrue(sms.send("13700137000") is SmsSendResult.Sent)
        val select = sms.verify("123456")
        assertTrue(select is SmsVerifyResult.SelectAccount)
        assertEquals(2, (select as SmsVerifyResult.SelectAccount).candidates.size)

        mode = "done"
        val done = sms.verify("123456", selectedUserid = "222")
        assertTrue(done is SmsVerifyResult.Completed)
        assertEquals("222", (done as SmsVerifyResult.Completed).userid)
    }
}
