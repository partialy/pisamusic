package cn.partialy.pm.conceptvip

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.api.ConceptEndpoint
import cn.partialy.pm.conceptvip.api.ConceptVipCheckinApi
import cn.partialy.pm.conceptvip.api.ConceptVipDirectClient
import cn.partialy.pm.conceptvip.api.ConceptVipHistory
import cn.partialy.pm.conceptvip.api.ConceptVipProtocol
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import cn.partialy.pm.conceptvip.api.DirectCredential
import cn.partialy.pm.conceptvip.auth.ConceptVipAccountAccess
import cn.partialy.pm.conceptvip.auth.ConceptVipDeviceBinding
import cn.partialy.pm.conceptvip.auth.ConceptVipDeviceRegistration
import cn.partialy.pm.conceptvip.auth.ConceptVipQrLogin
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshPolicy
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshRecord
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshStore
import cn.partialy.pm.conceptvip.auth.ConceptVipSmsLogin
import cn.partialy.pm.conceptvip.auth.ConceptVipTokenRefresher
import cn.partialy.pm.conceptvip.auth.DeviceBindingResult
import cn.partialy.pm.conceptvip.auth.SmsVerifyResult
import cn.partialy.pm.conceptvip.auth.TokenRefreshOutcome
import cn.partialy.pm.conceptvip.contribution.AutoRenewalPreflight
import cn.partialy.pm.conceptvip.contribution.ConceptContributionClient
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinRunner
import cn.partialy.pm.conceptvip.checkin.ConceptVipClaimStore
import cn.partialy.pm.conceptvip.checkin.ConceptVipDailyRecord
import cn.partialy.pm.conceptvip.checkin.ConceptVipHistoryStore
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.checkin.ConceptVipReceipt
import cn.partialy.pm.conceptvip.schedule.ConceptVipAlarmScheduler
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoConfigStore
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import cn.partialy.pm.conceptvip.schedule.ConceptVipMonitor
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

/** Device-local account service. Authenticated requests never enter the Pisa gateway. */
internal class ConceptVipService(context: Context) {
    private val appContext = context.applicationContext
    private val store = ConceptVipAccountStore(appContext)
    private val client = ConceptVipDirectClient()
    private val checkinApi = ConceptVipCheckinApi()
    private val autoConfigStore = ConceptVipAutoConfigStore(appContext)
    private val access = object : ConceptVipAccountAccess {
        override fun read() = store.read()
        override fun save(account: ConceptVipAccount, expectedRevision: String?) = store.update(account, expectedRevision)
        override fun commit(account: ConceptVipAccount, expectedRevision: String?) = store.commit(account, expectedRevision)
    }
    val qr = ConceptVipQrLogin(access, client)
    val sms = ConceptVipSmsLogin(access, client)
    private val refreshStore = ConceptVipRefreshStore(appContext)
    private val refresher = ConceptVipTokenRefresher(access, client, refreshStore)
    private val registration = ConceptVipDeviceRegistration(appContext)
    private val binding = ConceptVipDeviceBinding(access, registration::register)

    sealed interface RefreshFlowResult {
        data class Refreshed(val syncResult: String?) : RefreshFlowResult
        data class Unchanged(val syncResult: String?) : RefreshFlowResult
        data class Skipped(val reason: String, val needsConfirm: Boolean = false) : RefreshFlowResult
        data class AuthExpired(val reason: String) : RefreshFlowResult
        data class Failed(val reason: String) : RefreshFlowResult
    }

    suspend fun bindDevice(userid: String) = withContext(Dispatchers.IO) { binding.ensure(userid) }

    suspend fun sendSms(mobile: String, targetUserid: String? = null, expectedRevision: String? = null) =
        withContext(Dispatchers.IO) { sms.send(mobile, targetUserid, expectedRevision) }

    suspend fun verifySms(code: String, selectedUserid: String? = null): SmsVerifyResult = withContext(Dispatchers.IO) {
        val result = sms.verify(code, selectedUserid)
        if (result is SmsVerifyResult.Completed) {
            refreshStore.clearRelogin(result.userid)
            if (!result.hasDeviceBinding) {
                val bound = binding.ensure(result.userid)
                return@withContext result.copy(
                    hasDeviceBinding = bound == DeviceBindingResult.BOUND || bound == DeviceBindingResult.ALREADY_BOUND
                )
            }
        }
        result
    }

    suspend fun cancelSms() = withContext(Dispatchers.IO) { sms.cancel() }

    suspend fun pollQr(id: String) = withContext(Dispatchers.IO) {
        val result = qr.poll(id)
        val uid = result.userid
        if (result.state == "completed" && uid != null) {
            refreshStore.clearRelogin(uid)
            if (!result.hasDeviceBinding) {
                val bound = binding.ensure(uid)
                return@withContext result.copy(hasDeviceBinding = bound == DeviceBindingResult.BOUND || bound == DeviceBindingResult.ALREADY_BOUND)
            }
        }
        result
    }

    fun listBlocking(): List<ConceptVipAccountView> = store.read().map { it.publicView() }

    suspend fun list(): List<ConceptVipAccountView> = withContext(Dispatchers.IO) { listBlocking() }

    private fun account(userid: String) = store.read().firstOrNull { it.userid == userid } ?: error("账号不存在")

    suspend fun remove(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        ConceptVipHistoryStore(appContext).use { it.deleteByUser(userid) }
        refreshStore.remove(userid)
        val nextAuto = autoConfigStore.removeAccount(userid)
        if (!nextAuto.autoEnabled) ConceptVipAlarmScheduler.cancel(appContext)
        ConceptVipMonitor.remove(appContext, userid) { store.remove(userid, a.credentialRevision) }
    }

    suspend fun refreshStates(): Map<String, ConceptVipRefreshRecord> = withContext(Dispatchers.IO) {
        refreshStore.readAll().associateBy { it.userid }
    }

    fun shouldAutoRefresh(userid: String, nowMillis: Long = System.currentTimeMillis()): Boolean =
        ConceptVipRefreshPolicy.shouldAutoRefresh(refreshStore.read(userid), nowMillis)

    suspend fun refreshTokenWithContribution(
        userid: String,
        contribution: ConceptContributionClient?,
        forceLocal: Boolean = false,
        log: (ConceptVipLogEvent) -> Unit = {},
    ): RefreshFlowResult = withContext(Dispatchers.IO) {
        val acc = store.read().firstOrNull { it.userid == userid }
            ?: return@withContext RefreshFlowResult.Failed("账号不存在")
        val label = acc.nickname.ifBlank { acc.userid }
        val preflight = if (contribution != null) {
            runCatching { contribution.beginAutoRenewal(userid) }
                .getOrElse { AutoRenewalPreflight.Unverifiable(it.message ?: "同步状态不可验证") }
        } else {
            AutoRenewalPreflight.NotContributed
        }

        val renewalCtx = when (preflight) {
            is AutoRenewalPreflight.NotContributed -> null
            is AutoRenewalPreflight.Ready -> preflight.context
            is AutoRenewalPreflight.ServerOwned -> {
                if (!forceLocal) {
                    val reason = "账号「$label」由萤火 Server 维护刷新，已跳过本地续票（可在凭据同步开启本机接管）"
                    log(ConceptVipLogEvent.warn(reason))
                    return@withContext RefreshFlowResult.Skipped(reason, needsConfirm = true)
                }
                null
            }
            is AutoRenewalPreflight.BlockedPending -> {
                if (!forceLocal) {
                    val reason = "账号「$label」存在未确认或已停用的同步任务，已跳过本地续票"
                    log(ConceptVipLogEvent.warn(reason))
                    return@withContext RefreshFlowResult.Skipped(reason, needsConfirm = true)
                }
                null
            }
            is AutoRenewalPreflight.Unverifiable -> {
                if (!forceLocal) {
                    val reason = "账号「$label」无法核实萤火同步责任方（${preflight.reason}），保守跳过续票"
                    log(ConceptVipLogEvent.warn(reason))
                    return@withContext RefreshFlowResult.Skipped(reason, needsConfirm = true)
                }
                null
            }
        }

        log(ConceptVipLogEvent.step("正在续票：$label ..."))
        when (val outcome = refresher.refresh(userid)) {
            is TokenRefreshOutcome.Refreshed -> {
                var syncResult: String? = null
                if (renewalCtx != null && contribution != null) {
                    syncResult = runCatching {
                        contribution.finishRenewal(renewalCtx, outcome.account.credentialRevision)
                    }.getOrElse { "unconfirmed" }
                    log(
                        when (syncResult) {
                            "synced" -> ConceptVipLogEvent.success("续票成功并已同步至萤火 Server")
                            "conflict" -> ConceptVipLogEvent.warn("续票成功，但萤火同步发生版本冲突已停止")
                            else -> ConceptVipLogEvent.warn("续票成功，萤火同步结果待确认")
                        }
                    )
                } else {
                    log(ConceptVipLogEvent.success("Token 续票成功"))
                }
                RefreshFlowResult.Refreshed(syncResult)
            }
            is TokenRefreshOutcome.Unchanged -> {
                log(ConceptVipLogEvent.success("Token 续票检查完成（凭据保持有效）"))
                RefreshFlowResult.Unchanged(null)
            }
            is TokenRefreshOutcome.AuthExpired -> {
                log(ConceptVipLogEvent.error("账号「$label」凭据已失效，请重新登录"))
                RefreshFlowResult.AuthExpired(outcome.reason)
            }
            is TokenRefreshOutcome.TransientError -> {
                log(ConceptVipLogEvent.warn("账号「$label」续票暂未成功：${outcome.reason}"))
                RefreshFlowResult.Failed(outcome.reason)
            }
            is TokenRefreshOutcome.Conflict -> {
                log(ConceptVipLogEvent.warn("账号「$label」续票跳过：${outcome.reason}"))
                RefreshFlowResult.Failed(outcome.reason)
            }
        }
    }

    suspend fun history(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        val guid = a.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
        val mid = a.extraCookieFields["KUGOU_API_MID"] ?: a.mid ?: error("设备信息缺失")
        check(!a.dfid.isNullOrBlank()) { "请先绑定设备" }
        val device = ConceptVipProtocol.deviceFromGuid(guid).copy(mid = mid, dfid = a.dfid)
        val response = client.get(ConceptEndpoint.HISTORY, device, credential = DirectCredential(a.userid, a.token))
        check(account(userid).credentialRevision == a.credentialRevision) { "账号已变更，请重新查询" }
        ConceptVipHistory.read(response, System.currentTimeMillis())
    }

    suspend fun verifyReceipt(userid: String) = withContext(Dispatchers.IO) {
        val before = account(userid)
        val day = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
        val result = history(userid)
        check(account(userid).credentialRevision == before.credentialRevision) { "账号已变更，请重新查询" }
        ConceptVipClaimStore(appContext).use { ConceptVipReceipt.reconcile(userid, day, result, it, System.currentTimeMillis()) }
    }

    suspend fun vip(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        val guid = a.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失，请重新登录")
        val mid = a.extraCookieFields["KUGOU_API_MID"] ?: a.mid ?: error("设备信息缺失，请重新登录")
        val device = ConceptVipProtocol.deviceFromGuid(guid).copy(mid = mid, dfid = a.dfid)
        val response = client.get(ConceptEndpoint.UNION_VIP, device, credential = DirectCredential(a.userid, a.token))
        check(account(userid).credentialRevision == a.credentialRevision) { "账号已变更，请重新查询" }
        ConceptVipResponse.vip(response, System.currentTimeMillis())
    }

    /** 完整官方直连领取（听歌上报 + 8 次广告随机间隔 + 查 VIP + 领一天 VIP + 升级超级 VIP + 刷新落库）。 */
    suspend fun runCheckinForAccount(
        userid: String,
        contribution: ConceptContributionClient? = null,
        log: (ConceptVipLogEvent) -> Unit,
    ): ConceptVipCheckinOutcome = withContext(Dispatchers.IO) {
        ConceptVipHistoryStore(appContext).use { historyStore ->
            ConceptVipClaimStore(appContext).use { claimStore ->
                val runner = ConceptVipCheckinRunner(
                    api = checkinApi,
                    accounts = access,
                    history = historyStore,
                    claimJournal = claimStore,
                    v3BindDevice = { uid ->
                        val res = binding.ensure(uid)
                        res == DeviceBindingResult.BOUND || res == DeviceBindingResult.ALREADY_BOUND
                    },
                    tryHealExpiredToken = { uid, healLog ->
                        val now = System.currentTimeMillis()
                        if (!refreshStore.canAutoHealToday(uid, now)) {
                            healLog(ConceptVipLogEvent.warn("今日已尝试过自愈续票，请重新登录"))
                            null
                        } else {
                            refreshStore.markAutoHealAttempted(uid, now)
                            when (refreshTokenWithContribution(uid, contribution, forceLocal = false, log = healLog)) {
                                is RefreshFlowResult.Refreshed,
                                is RefreshFlowResult.Unchanged -> store.read().firstOrNull { it.userid == uid }
                                else -> null
                            }
                        }
                    },
                )
                runner.runAccount(userid, log)
            }
        }
    }

    /** 同步官方月度领取记录到本地日历库（只补缺不覆盖）。 */
    suspend fun syncMonthRecords(userid: String, targetMonth: YearMonth? = null): Int = withContext(Dispatchers.IO) {
        ConceptVipHistoryStore(appContext).use { historyStore ->
            val runner = ConceptVipCheckinRunner(
                api = checkinApi,
                accounts = access,
                history = historyStore,
            )
            runner.syncServerRecords(userid, targetMonth)
        }
    }

    fun findDayRecord(userid: String, day: String): ConceptVipDailyRecord? =
        ConceptVipHistoryStore(appContext).use { it.findDay(userid, day) }

    suspend fun queryMonthRecords(userid: String, month: YearMonth): List<ConceptVipDailyRecord> = withContext(Dispatchers.IO) {
        ConceptVipHistoryStore(appContext).use { it.queryMonth(userid, month) }
    }

    suspend fun firstRecordDay(userid: String): String? = withContext(Dispatchers.IO) {
        ConceptVipHistoryStore(appContext).use { it.firstDay(userid) }
    }

    suspend fun readAutoSettings(): ConceptVipAutoSettings = withContext(Dispatchers.IO) {
        autoConfigStore.read()
    }

    suspend fun saveAutoSettings(settings: ConceptVipAutoSettings): ConceptVipAutoSettings = withContext(Dispatchers.IO) {
        settings.validate()
        val existingUids = store.read().map { it.userid }.toSet()
        check(settings.accounts.all { it in existingUids }) { "请选择有效的本地账号" }
        val prev = autoConfigStore.read()
        val windowChanged = prev.mode != settings.mode ||
            prev.startMinute != settings.startMinute ||
            prev.endMinute != settings.endMinute
        val toSave = if (windowChanged || !settings.autoEnabled) {
            settings.copy(nextPickEpochMillis = 0L)
        } else {
            settings
        }
        autoConfigStore.save(toSave)
        // 同步刷新每个账号的 autoCheckinEnabled 展示标记
        val selectedSet = toSave.accounts.toSet()
        store.read().forEach { acc ->
            val targetEnabled = acc.userid in selectedSet
            if (acc.autoCheckinEnabled != targetEnabled) {
                runCatching { store.commit(acc.copy(autoCheckinEnabled = targetEnabled), acc.credentialRevision) }
            }
        }
        if (toSave.autoEnabled) {
            ConceptVipAlarmScheduler.ensureArmed(appContext, allowToday = true)
        } else {
            ConceptVipAlarmScheduler.cancel(appContext)
        }
        autoConfigStore.read()
    }
}
