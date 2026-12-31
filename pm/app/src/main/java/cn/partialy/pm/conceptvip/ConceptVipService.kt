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
internal class ConceptVipService(context: Context, private val personal: Boolean = false) {
    private val appContext = context.applicationContext
    private val store = ConceptVipAccountStore(appContext, personal)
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
    private val refreshStore = refreshStore(personal)
    private val refresher = ConceptVipTokenRefresher(access, client, refreshStore)
    private val registration = ConceptVipDeviceRegistration(appContext)
    private val binding = ConceptVipDeviceBinding(access, registration::register,
        boundDevice = { uid -> cn.partialy.pm.network.nativeapi.kg.KgAccountDeviceStore(appContext)
            .find(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KL, uid) })

    private fun refreshStore(personal: Boolean) = ConceptVipRefreshStore(java.io.File(appContext.noBackupFilesDir,
        if (personal) "kl-personal-refresh-state.json" else "concept-vip-refresh-state.json"))
    internal data class TransferChoice(val userid: String, val nickname: String, val sourceRevision: String, val targetRevision: String?)
    suspend fun transferChoices(): List<TransferChoice> = withContext(Dispatchers.IO) {
        val other = ConceptVipAccountStore(appContext, !personal)
        val otherState = refreshStore(!personal)
        if (personal) {
            val currentRevision = store.read().firstOrNull()?.credentialRevision
            return@withContext other.read().filter { otherState.read(it.userid)?.needsRelogin != true }.map {
                TransferChoice(it.userid, it.nickname, it.credentialRevision, currentRevision)
            }
        }
        val target = store.read().associateBy { it.userid }
        other.read().filter { otherState.read(it.userid)?.needsRelogin != true }.map {
            TransferChoice(it.userid, it.nickname, it.credentialRevision, target[it.userid]?.credentialRevision)
        }
    }
    suspend fun importAccount(choice: TransferChoice): Boolean = withContext(Dispatchers.IO) {
        if (!personal && cn.partialy.pm.conceptvip.checkin.ConceptVipRunLock.running.value) return@withContext false
        val other = ConceptVipAccountStore(appContext, !personal)
        if (refreshStore(!personal).read(choice.userid)?.needsRelogin == true) return@withContext false
        val previousPersonalUid = if (personal) store.read().firstOrNull()?.userid else null
        val ok = store.importFrom(other, choice.userid, choice.sourceRevision, choice.targetRevision)
        if (ok) {
            if (previousPersonalUid != null && previousPersonalUid != choice.userid) {
                refreshStore.remove(previousPersonalUid)
            }
            refreshStore.clearRelogin(choice.userid)
        }
        ok
    }

    sealed interface RefreshFlowResult {
        data object Refreshed : RefreshFlowResult
        data object Unchanged : RefreshFlowResult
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
        if (personal) {
            check(store.remove(userid, a.credentialRevision)) { "账号已变更" }
            refreshStore.remove(userid)
            return@withContext true
        }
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

    suspend fun refreshToken(
        userid: String,
        log: (ConceptVipLogEvent) -> Unit = {},
    ): RefreshFlowResult = withContext(Dispatchers.IO) {
        val acc = store.read().firstOrNull { it.userid == userid }
            ?: return@withContext RefreshFlowResult.Failed("账号不存在")
        val label = acc.nickname.ifBlank { acc.userid }
        log(ConceptVipLogEvent.step("正在续票：$label ..."))
        when (val outcome = refresher.refresh(userid)) {
            is TokenRefreshOutcome.Refreshed -> {
                log(ConceptVipLogEvent.success("Token 续票成功"))
                RefreshFlowResult.Refreshed
            }
            is TokenRefreshOutcome.Unchanged -> {
                log(ConceptVipLogEvent.success("Token 续票检查完成（凭据保持有效）"))
                RefreshFlowResult.Unchanged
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
                            when (refreshToken(uid, healLog)) {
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

    companion object {
        /** 仅在服务端明确返回 kl_auto == false 时调用：停止后台任务、撤销闹钟并清空 auto 作用域账号与历史。 */
        fun purgeAutoData(context: Context) {
            val app = context.applicationContext
            runCatching { cn.partialy.pm.conceptvip.schedule.ConceptVipCheckinService.stop(app) }
            runCatching { ConceptVipAlarmScheduler.cancel(app) }
            runCatching { ConceptVipAutoConfigStore(app).save(ConceptVipAutoSettings()) }
            val removed = runCatching { ConceptVipAccountStore(app, personal = false).clearAuto() }.getOrDefault(emptyList())
            val refresh = ConceptVipRefreshStore(java.io.File(app.noBackupFilesDir, "concept-vip-refresh-state.json"))
            runCatching {
                ConceptVipHistoryStore(app).use { history ->
                    removed.forEach { uid ->
                        runCatching { history.deleteByUser(uid) }
                        runCatching { refresh.remove(uid) }
                    }
                }
            }
            runCatching {
                cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus.clearDay(
                    cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive(app),
                )
            }
        }
    }
}
