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
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConceptVipTokenRefresherTest {

    private class FakeAccess(initial: List<ConceptVipAccount>) : ConceptVipAccountAccess {
        var accounts = initial
        var onCommitHook: (() -> Unit)? = null
        override fun read(): List<ConceptVipAccount> = accounts
        override fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean =
            commit(account, expectedRevision) != null

        override fun commit(account: ConceptVipAccount, expectedRevision: String?): ConceptVipAccount? {
            onCommitHook?.invoke()
            val current = accounts.firstOrNull { it.userid == account.userid }
            if (current?.credentialRevision != expectedRevision) return null
            val next = account.copy(
                dfid = current?.dfid ?: account.dfid,
                mid = current?.mid ?: account.mid,
                uuid = current?.uuid ?: account.uuid,
                credentialRevision = "rev-next-${accounts.size + 1}",
            )
            accounts = accounts.filterNot { it.userid == next.userid } + next
            return next
        }
    }

    private class InMemoryRefreshRepo : RefreshStateRepository {
        private val map = mutableMapOf<String, ConceptVipRefreshRecord>()
        override fun readAll() = map.values.toList()
        override fun read(userid: String) = map[userid]
        override fun recordSuccess(userid: String, unchanged: Boolean, nowMillis: Long) {
            val prev = map[userid] ?: ConceptVipRefreshRecord(userid)
            map[userid] = prev.copy(
                lastRefreshAt = nowMillis,
                lastRefreshWeekKey = ConceptVipRefreshPolicy.isoWeekKeyShanghai(nowMillis),
                lastResult = if (unchanged) "unchanged" else "refreshed",
                consecutiveFailures = 0,
                needsRelogin = false,
            )
        }
        override fun recordAuthExpired(userid: String, nowMillis: Long) {
            val prev = map[userid] ?: ConceptVipRefreshRecord(userid)
            map[userid] = prev.copy(
                lastResult = "auth_expired",
                consecutiveFailures = prev.consecutiveFailures + 1,
                needsRelogin = true,
            )
        }
        override fun recordTransientError(userid: String, nowMillis: Long) {
            val prev = map[userid] ?: ConceptVipRefreshRecord(userid)
            map[userid] = prev.copy(
                lastResult = "transient_error",
                consecutiveFailures = prev.consecutiveFailures + 1,
            )
        }
        override fun clearRelogin(userid: String) {
            map[userid]?.let { map[userid] = it.copy(consecutiveFailures = 0, needsRelogin = false) }
        }
        override fun canAutoHealToday(userid: String, nowMillis: Long): Boolean {
            val today = cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy.businessDay(nowMillis).toString()
            return map[userid]?.lastAutoHealDay != today
        }
        override fun markAutoHealAttempted(userid: String, nowMillis: Long) {
            val today = cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy.businessDay(nowMillis).toString()
            val prev = map[userid] ?: ConceptVipRefreshRecord(userid)
            map[userid] = prev.copy(lastAutoHealDay = today)
        }
        override fun remove(userid: String) {
            map.remove(userid)
        }
    }

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun baseAccount(): ConceptVipAccount {
        val dev = ConceptVipProtocol.deviceFromGuid("guid-fixed-01")
        return ConceptVipAccount(
            userid = "10086",
            token = "old-token",
            dfid = "dfid_fixed_001",
            mid = dev.mid,
            uuid = "uuid_fixed",
            nickname = "原昵称",
            extraCookieFields = mapOf(
                "KUGOU_API_GUID" to dev.guid,
                "KUGOU_API_MID" to dev.mid,
                "t1" to "old_t1",
            ),
            credentialRevision = "rev-1",
        )
    }

    @Test
    fun `refreshes token while preserving dfid mid and decrypting secu_params`() = runBlocking {
        val tempKey = "0123456789abcdef"
        val access = FakeAccess(listOf(baseAccount()))
        val repo = InMemoryRefreshRepo()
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
                assertEquals(ConceptEndpoint.TOKEN_REFRESH, endpoint)
                assertEquals("dfid_fixed_001", device.dfid)
                val secu = ConceptVipLiteCrypto.aesEncryptWithTempKey("""{"token":"new-token-xyz","t1":"new_t1"}""", tempKey)
                return DirectPostResult(
                    json("""{"status":1,"error_code":0,"data":{"userid":10086,"nickname":"新昵称","dfid":"fake-other-dfid","secu_params":"$secu"}}""")
                )
            }
        }
        val refresher = ConceptVipTokenRefresher(access, api, repo, clock = { 1_797_000_000_000L }, tempKeyProvider = { tempKey })
        val outcome = refresher.refresh("10086")
        assertTrue(outcome is TokenRefreshOutcome.Refreshed)
        val saved = access.accounts.single()
        assertEquals("new-token-xyz", saved.token)
        assertEquals("dfid_fixed_001", saved.dfid)
        assertEquals("uuid_fixed", saved.uuid)
        assertEquals("new_t1", saved.extraCookieFields["t1"])
        assertEquals("refreshed", repo.read("10086")?.lastResult)
    }

    @Test
    fun `rejects mismatched userid and handles CAS conflict`() = runBlocking {
        val access = FakeAccess(listOf(baseAccount()))
        val repo = InMemoryRefreshRepo()
        var mode = "mismatch"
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
            ): DirectPostResult = when (mode) {
                "mismatch" -> DirectPostResult(json("""{"status":1,"error_code":0,"data":{"userid":99999,"token":"hijack"}}"""))
                else -> DirectPostResult(json("""{"status":1,"error_code":0,"data":{"userid":10086,"token":"new-tok"}}"""))
            }
        }
        val refresher = ConceptVipTokenRefresher(access, api, repo, clock = { 1_797_000_000_000L })
        assertTrue(refresher.refresh("10086") is TokenRefreshOutcome.TransientError)
        assertEquals("old-token", access.accounts.single().token)

        mode = "cas"
        access.onCommitHook = {
            access.accounts = listOf(access.accounts.single().copy(credentialRevision = "rev-changed"))
        }
        assertTrue(refresher.refresh("10086") is TokenRefreshOutcome.Conflict)
    }

    @Test
    fun `classifies auth_expired vs transient_error and checks sunday plus 6-day policy`() = runBlocking {
        val access = FakeAccess(listOf(baseAccount()))
        val repo = InMemoryRefreshRepo()
        var mode = "network"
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
            ): DirectPostResult = when (mode) {
                "network" -> error("timeout")
                else -> DirectPostResult(json("""{"status":0,"error_code":20017,"msg":"token expired"}"""))
            }
        }
        val refresher = ConceptVipTokenRefresher(access, api, repo, clock = { 1_797_000_000_000L }, sleeper = {})
        assertTrue(refresher.refresh("10086") is TokenRefreshOutcome.TransientError)
        assertFalse(repo.read("10086")?.needsRelogin ?: true)

        mode = "expired"
        assertTrue(refresher.refresh("10086") is TokenRefreshOutcome.AuthExpired)
        assertTrue(repo.read("10086")?.needsRelogin == true)

        // 2026-12-13 10:00 +08:00 是周日
        val sundayMs = java.time.ZonedDateTime.of(2026, 12, 13, 10, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai"))
            .toInstant().toEpochMilli()
        val mondayMs = sundayMs + 86_400_000L
        assertTrue(ConceptVipRefreshPolicy.shouldAutoRefresh(null, sundayMs))
        assertFalse(ConceptVipRefreshPolicy.shouldAutoRefresh(null, mondayMs))
        val refreshedOnMon = ConceptVipRefreshRecord("1", lastRefreshAt = mondayMs, lastRefreshWeekKey = ConceptVipRefreshPolicy.isoWeekKeyShanghai(mondayMs))
        assertFalse(ConceptVipRefreshPolicy.shouldAutoRefresh(refreshedOnMon, mondayMs + 5 * 86_400_000L))
        assertTrue(ConceptVipRefreshPolicy.shouldAutoRefresh(refreshedOnMon, mondayMs + 6 * 86_400_000L + 1000L))
    }
}
