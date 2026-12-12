package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.CheckinCred
import cn.partialy.pm.conceptvip.api.CheckinSignType
import cn.partialy.pm.conceptvip.api.ConceptVipCheckinGateway
import cn.partialy.pm.conceptvip.api.ConceptVipCheckinProtocol
import cn.partialy.pm.conceptvip.auth.ConceptVipAccountAccess
import cn.partialy.pm.conceptvip.checkin.ClaimAttempt
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinRunner
import cn.partialy.pm.conceptvip.checkin.ConceptVipClaimJournal
import cn.partialy.pm.conceptvip.checkin.ConceptVipDailyRecord
import cn.partialy.pm.conceptvip.checkin.ConceptVipHistoryRepository
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.YearMonth

class ConceptVipCheckinRunnerTest {
    private val now = Instant.parse("2026-12-12T02:00:00Z").toEpochMilli() // 北京时间 2026-12-12 10:00
    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private class FakeAccounts(initial: ConceptVipAccount) : ConceptVipAccountAccess {
        var current: ConceptVipAccount = initial
        override fun read(): List<ConceptVipAccount> = listOf(current)
        override fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean {
            if (current.credentialRevision != expectedRevision) return false
            current = account.copy(credentialRevision = "rev-${System.nanoTime()}")
            return true
        }
        override fun commit(account: ConceptVipAccount, expectedRevision: String?): ConceptVipAccount? {
            if (!save(account, expectedRevision)) return null
            return current
        }
    }

    private class FakeHistory : ConceptVipHistoryRepository {
        val map = linkedMapOf<Pair<String, String>, ConceptVipDailyRecord>()
        override fun findDay(userid: String, day: String): ConceptVipDailyRecord? = map[userid to day]
        override fun queryMonth(userid: String, month: YearMonth): List<ConceptVipDailyRecord> =
            map.values.filter { it.userid == userid && it.day.startsWith("$month-") }.sortedBy { it.day }
        override fun upsert(record: ConceptVipDailyRecord) {
            map[record.userid to record.day] = record
        }
        override fun insertIfMissing(record: ConceptVipDailyRecord): Boolean {
            val key = record.userid to record.day
            if (map.containsKey(key)) return false
            map[key] = record
            return true
        }
        override fun deleteFuture(today: String) {
            map.keys.removeAll { it.second > today }
        }
        override fun deleteByUser(userid: String) {
            map.keys.removeAll { it.first == userid }
        }
        override fun firstDay(userid: String): String? =
            map.values.filter { it.userid == userid }.minOfOrNull { it.day }
    }

    private class FakeClaimJournal : ConceptVipClaimJournal {
        val records = mutableMapOf<Pair<String, String>, ClaimAttempt>()
        override fun read(userid: String, day: String): ClaimAttempt? = records[userid to day]
        override fun reserve(attempt: ClaimAttempt): Boolean =
            records.putIfAbsent(attempt.userid to attempt.day, attempt) == null
        override fun confirm(userid: String, day: String) {
            val key = userid to day
            records[key] = requireNotNull(records[key]).copy(confirmed = true)
        }
    }

    private inner class ScriptedGateway : ConceptVipCheckinGateway {
        val calls = mutableListOf<String>()
        var registerRes: JsonObject = json("""{"status":1,"data":{"dfid":"dfid12345678"}}""")
        var myInfoRes: JsonObject = json("""{"status":1,"data":{"nickname":"测试昵称"}}""")
        var listenRes: JsonObject = json("""{"status":1,"error_code":0}""")
        var adHandler: (Int) -> JsonObject = { json("""{"status":1,"error_code":0}""") }
        val vipResponses = ArrayDeque<JsonObject>()
        var receiveRes: JsonObject = json("""{"status":1,"error_code":0}""")
        var upgradeRes: JsonObject = json("""{"status":1,"error_code":0}""")
        var monthRecordRes: JsonObject = json("""{"status":1,"data":[]}""")
        private var adCount = 0

        override suspend fun registerDev(cred: CheckinCred): JsonObject {
            calls.add("registerDev")
            return registerRes
        }
        override suspend fun getMyInfo(cred: CheckinCred): JsonObject {
            calls.add("getMyInfo:${cred.dfid}")
            return myInfoRes
        }
        override suspend fun reportListenSong(cred: CheckinCred): JsonObject {
            calls.add("listen")
            return listenRes
        }
        override suspend fun adPlayReport(cred: CheckinCred): JsonObject {
            adCount++
            calls.add("ad#$adCount")
            return adHandler(adCount)
        }
        override suspend fun getUnionVip(cred: CheckinCred): JsonObject {
            calls.add("vip")
            return if (vipResponses.size > 1) vipResponses.removeFirst() else vipResponses.first()
        }
        override suspend fun receiveVipListenSong(cred: CheckinCred): JsonObject {
            calls.add("receive")
            return receiveRes
        }
        override suspend fun upgradeVipReward(cred: CheckinCred): JsonObject {
            calls.add("upgrade")
            return upgradeRes
        }
        override suspend fun getMonthVipRecord(cred: CheckinCred, month: String?): JsonObject {
            calls.add("month:${month ?: "current"}")
            return monthRecordRes
        }
    }

    @Test
    fun protocolMatchesStandardSignAndDeviceDerivation() {
        val cred = CheckinCred(userid = "12345", token = "tok_abc", dfid = "dfid_test_01")
        val req = ConceptVipCheckinProtocol.buildRequest(
            ConceptVipCheckinProtocol.Spec(
                method = "POST",
                baseUrl = ConceptVipCheckinProtocol.GATEWAY,
                path = "/youth/v1/recharge/receive_vip_listen_song",
                extraParams = mapOf("source_id" to ConceptVipCheckinProtocol.RECEIVE_VIP_SOURCE_ID),
                signType = CheckinSignType.ANDROID,
                cred = cred,
            ),
            nowMillis = now,
        )
        val url = req.url
        val expectedMd5 = ConceptVipCheckinProtocol.md5Hex("dfid_test_01")
        val expectedMid = expectedMd5 + expectedMd5.substring(0, 7)
        val expectedUuid = ConceptVipCheckinProtocol.md5Hex("dfid_test_01$expectedMid")
        assertEquals("https", url.scheme)
        assertEquals("gateway.kugou.com", url.host)
        assertEquals("1005", url.queryParameter("appid"))
        assertEquals("20489", url.queryParameter("clientver"))
        assertEquals("90137", url.queryParameter("source_id"))
        assertEquals(expectedMid, url.queryParameter("mid"))
        assertEquals(expectedUuid, url.queryParameter("uuid"))
        assertTrue(url.queryParameter("signature")!!.matches(Regex("[a-f0-9]{32}")))

        val rsaHex = ConceptVipCheckinProtocol.rsaEncryptNoPadding("""{"token":"tok_abc","clienttime":1797040800}""")
        assertEquals(256, rsaHex.length)
        assertTrue(rsaHex.matches(Regex("[a-f0-9]{256}")))

        val regSign = ConceptVipCheckinProtocol.signRegister(mapOf("b" to "2", "a" to "1"))
        assertEquals(ConceptVipCheckinProtocol.md5Hex("1014121014"), regSign)
    }

    @Test
    fun fullHappyPathExecutesAllStepsWithRandomAdDelays() = runBlocking {
        val accounts = FakeAccounts(ConceptVipAccount(userid = "12345", token = "tok_1", dfid = null, nickname = ""))
        val history = FakeHistory()
        val journal = FakeClaimJournal()
        val api = ScriptedGateway().apply {
            vipResponses.addLast(json("""{"status":1,"data":{"busi_vip":[]}}"""))
            vipResponses.addLast(json("""{"status":1,"data":{"busi_vip":[{"product_type":"svip","is_vip":1,"vip_end_time":"2026-12-15 10:00:00"}]}}"""))
        }
        val sleeps = mutableListOf<Long>()
        val logs = mutableListOf<ConceptVipLogEvent>()
        val fixedDelays = ArrayDeque(listOf(26, 28, 30, 32, 25, 34, 29))

        val runner = ConceptVipCheckinRunner(
            api = api,
            accounts = accounts,
            history = history,
            claimJournal = journal,
            clock = { now },
            sleeper = { sleeps.add(it) },
            randomDelaySec = { fixedDelays.removeFirst() },
        )

        val outcome = runner.runAccount("12345") { logs.add(it) }

        assertTrue(outcome.success)
        assertEquals("测试昵称", outcome.nickname)
        assertEquals("测试昵称", accounts.current.nickname)
        assertEquals("dfid12345678", accounts.current.dfid)
        assertEquals("成功", outcome.listenStatus)
        assertEquals(8, outcome.adClaimCount)
        assertEquals(8, outcome.adClaimTotal)
        assertEquals("成功", outcome.dayVipStatus)
        assertEquals("成功", outcome.upgradeStatus)
        assertEquals("2026-12-15 10:00:00", outcome.vipEndTime)
        assertEquals(3, outcome.vipRemainDays)
        assertEquals(listOf(26_000L, 28_000L, 30_000L, 32_000L, 25_000L, 34_000L, 29_000L), sleeps)
        assertEquals(
            listOf(
                "registerDev", "getMyInfo:dfid12345678", "listen",
                "ad#1", "ad#2", "ad#3", "ad#4", "ad#5", "ad#6", "ad#7", "ad#8",
                "vip", "receive", "upgrade", "vip",
            ),
            api.calls,
        )
        assertTrue(history.findDay("12345", "2026-12-12")?.success == true)
        assertTrue(journal.read("12345", "2026-12-12")?.confirmed == true)
        assertTrue(logs.isNotEmpty())
    }

    @Test
    fun invalidTokenAbortsBeforeClaimEndpoints() = runBlocking {
        val accounts = FakeAccounts(ConceptVipAccount(userid = "12345", token = "expired", dfid = "dfid12345678"))
        val history = FakeHistory()
        val api = ScriptedGateway().apply {
            myInfoRes = json("""{"status":0,"error_code":20018}""")
        }
        val runner = ConceptVipCheckinRunner(api, accounts, history, clock = { now }, sleeper = {})

        val outcome = runner.runAccount("12345") {}

        assertFalse(outcome.success)
        assertEquals("账号无效", outcome.listenStatus)
        assertEquals(listOf("getMyInfo:dfid12345678"), api.calls)
        assertFalse(history.findDay("12345", "2026-12-12")!!.success)
    }

    @Test
    fun alreadyClaimedAndActiveSvipAreIdempotentSuccess() = runBlocking {
        val accounts = FakeAccounts(ConceptVipAccount(userid = "12345", token = "tok_1", dfid = "dfid12345678"))
        val history = FakeHistory()
        val sleeps = mutableListOf<Long>()
        val api = ScriptedGateway().apply {
            listenRes = json("""{"status":0,"error_code":130012}""")
            adHandler = { attempt ->
                if (attempt == 1) json("""{"status":0,"error_code":30002}""") else json("""{"status":1}""")
            }
            vipResponses.addLast(json("""{"status":1,"data":{"busi_vip":[{"product_type":"svip","is_vip":1,"vip_end_time":"2026-12-20 10:00:00"}]}}"""))
        }
        val runner = ConceptVipCheckinRunner(api, accounts, history, clock = { now }, sleeper = { sleeps.add(it) })

        val outcome = runner.runAccount("12345") {}

        assertTrue(outcome.success)
        assertEquals("今日已领取", outcome.listenStatus)
        assertEquals(0, outcome.adClaimCount)
        assertEquals("超级VIP有效", outcome.dayVipStatus)
        assertEquals("超级VIP有效", outcome.upgradeStatus)
        assertTrue(sleeps.isEmpty())
        assertFalse("receive" in api.calls)
        assertFalse("upgrade" in api.calls)
    }

    @Test
    fun activeTvipSkipsDayVipAndAcceptsNoNeedUpgrade() = runBlocking {
        val accounts = FakeAccounts(ConceptVipAccount(userid = "12345", token = "tok_1", dfid = "dfid12345678"))
        val history = FakeHistory()
        val api = ScriptedGateway().apply {
            adHandler = { json("""{"status":0,"error_code":30002}""") }
            vipResponses.addLast(json("""{"status":1,"data":{"busi_vip":[{"product_type":"tvip","is_vip":1,"vip_end_time":"2026-12-13 10:00:00"}]}}"""))
            vipResponses.addLast(json("""{"status":1,"data":{"busi_vip":[{"product_type":"svip","is_vip":1,"vip_end_time":"2026-12-13 10:00:00"}]}}"""))
            upgradeRes = json("""{"status":0,"error_code":297000,"msg":"无需升级"}""")
        }
        val runner = ConceptVipCheckinRunner(api, accounts, history, clock = { now }, sleeper = {})

        val outcome = runner.runAccount("12345") {}

        assertTrue(outcome.success)
        assertEquals("畅听VIP有效", outcome.dayVipStatus)
        assertEquals("无需升级", outcome.upgradeStatus)
        assertFalse("receive" in api.calls)
        assertTrue("upgrade" in api.calls)
    }

    @Test
    fun syncServerRecordsFiltersFutureAndExplicitUnclaimedAndPreservesLocal() = runBlocking {
        val accounts = FakeAccounts(ConceptVipAccount(userid = "12345", token = "tok_1", dfid = "dfid12345678"))
        val history = FakeHistory().apply {
            upsert(ConceptVipDailyRecord("12345", "2026-12-01", true, "本地已签", now - 86_400_000L))
            upsert(ConceptVipDailyRecord("12345", "2026-12-20", true, "历史脏数据", now))
        }
        val api = ScriptedGateway().apply {
            monthRecordRes = json(
                """
                {
                  "status": 1,
                  "data": {
                    "list": [
                      {"day": "2026-12-01", "is_receive": 1},
                      {"day": "2026-12-05", "receive_time": "2026-12-05 09:00:00"},
                      {"day": "2026-12-06", "is_receive": 0},
                      {"day": "2026-12-13", "is_receive": 1},
                      {"vip_end_time": "2026-12-10 12:00:00"}
                    ]
                  }
                }
                """.trimIndent()
            )
        }
        val runner = ConceptVipCheckinRunner(api, accounts, history, clock = { now })

        val added = runner.syncServerRecords("12345", targetMonth = null)

        assertEquals(1, added)
        assertEquals("本地已签", history.findDay("12345", "2026-12-01")?.summary)
        assertNotNull(history.findDay("12345", "2026-12-05"))
        assertEquals(null, history.findDay("12345", "2026-12-06"))
        assertEquals(null, history.findDay("12345", "2026-12-13"))
        assertEquals(null, history.findDay("12345", "2026-12-10"))
        assertEquals(null, history.findDay("12345", "2026-12-20"))
    }
}
