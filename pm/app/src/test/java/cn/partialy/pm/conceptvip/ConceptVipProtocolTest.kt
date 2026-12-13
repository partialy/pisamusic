package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.api.*
import cn.partialy.pm.conceptvip.auth.*
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ConceptVipProtocolTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val now = Instant.parse("2026-12-12T00:00:00Z").toEpochMilli()
    @Test fun officialQrEndpoints() {
        val device = ConceptVipProtocol.deviceFromGuid("test-installation-id")
        val url = ConceptVipProtocol.request(ConceptEndpoint.QR_KEY, device, now).url
        assertEquals("https", url.scheme)
        assertEquals("login-user.kugou.com", url.host)
        assertEquals("/v2/qrcode", url.encodedPath)
        assertEquals("1001", url.queryParameter("appid"))
        assertTrue(url.queryParameter("signature")!!.matches(Regex("[a-f0-9]{32}")))
        assertNull(url.queryParameter("token"))
        assertEquals("3116", ConceptVipProtocol.request(ConceptEndpoint.QR_POLL, device, now, "test-key").url.queryParameter("appid"))
    }
    @Test fun membershipUnknownIsNotNoVip() {
        val known = ConceptVipResponse.vip(json("""{"status":1,"data":{"busi_vip":[{"product_type":"svip","is_vip":1,"vip_end_time":"2026-12-13 08:00:00"}]}}"""), now)
        val entry = (known as ConceptVipResponse.VipSnapshot.Known).entries.single()
        assertTrue(entry.active)
        assertEquals(Instant.parse("2026-12-13T00:00:00Z").toEpochMilli(), entry.endAt)
        assertTrue(ConceptVipResponse.vip(json("""{"status":1,"data":{}}"""), now) is ConceptVipResponse.VipSnapshot.Unknown)
        assertTrue(ConceptVipResponse.vip(json("""{"status":1,"data":{"busi_vip":[]}}"""), now) is ConceptVipResponse.VipSnapshot.Known)
        assertNull(ConceptVipResponse.vipTime(JsonPrimitive("2026-02-30")))
    }
    @Test fun qrStateRequiresAuthorization() {
        val failure = json("""{"status":0,"data":{"status":4,"userid":123,"token":"test-token"}}""")
        assertEquals(ConceptVipResponse.QrPoll.Pending("unknown"), ConceptVipResponse.qrPoll(failure))
        val success = json("""{"status":1,"data":{"status":4,"userid":123,"token":"test-token"}}""")
        assertEquals("123", (ConceptVipResponse.qrPoll(success) as ConceptVipResponse.QrPoll.Authorized).userid)
    }
    @Test fun localLoginPollsAndStoresOnlyAfterScan() = runBlocking {
        var time = now
        var calls = 0
        var stored: ConceptVipAccount? = null
        val api = object : ConceptVipAccountApi {
            override suspend fun get(endpoint: ConceptEndpoint, device: DirectDevice, qrKey: String?, credential: DirectCredential?): JsonObject {
                calls++
                return if (endpoint == ConceptEndpoint.QR_KEY) json("""{"status":1,"data":{"qrcode":"test-key"}}""")
                else json("""{"status":1,"data":{"status":4,"userid":123,"token":"test-token","dfid":"test-dfid-123"}}""")
            }
        }
        val access = object : ConceptVipAccountAccess {
            override fun read() = listOfNotNull(stored)
            override fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean {
                stored = account
                return true
            }
        }
        val login = ConceptVipQrLogin(access, api) { time }
        val session = login.start()
        assertNull(stored)
        assertEquals("waiting", login.poll(session.id).state)
        assertEquals(1, calls)
        time += 5000
        val result = login.poll(session.id)
        assertEquals("completed", result.state)
        assertEquals("123", result.userid)
        assertEquals("test-dfid-123", stored?.dfid)
        assertFalse(result.toString().contains("test-token"))
    }
}
