package cn.partialy.pm.conceptvip.checkin

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.CheckinCred
import cn.partialy.pm.conceptvip.api.ConceptVipCheckinGateway
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import cn.partialy.pm.conceptvip.auth.ConceptVipAccountAccess
import cn.partialy.pm.conceptvip.auth.DeviceRegistrationProtocol
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.random.Random

internal data class ConceptVipActiveEntry(
    val productType: String,
    val endTime: String,
    val endAtMillis: Long,
    val remainDays: Int,
) {
    val displayName: String
        get() = when (productType) {
            "svip" -> "超级会员"
            "tvip" -> "畅听会员"
            else -> "${productType.uppercase()} 会员"
        }
}

internal data class ConceptVipCheckinOutcome(
    val userid: String,
    val nickname: String,
    val success: Boolean,
    val listenStatus: String,
    val adClaimCount: Int,
    val adClaimTotal: Int,
    val dayVipStatus: String,
    val upgradeStatus: String,
    val vipEndTime: String,
    val vipType: String,
    val vipRemainDays: Int,
    val vipList: List<ConceptVipActiveEntry> = emptyList(),
    val error: String = "",
)

/**
 * 概念会员完整领取执行器：
 * 完整复刻 KGAutoCheckin-Android 的直连官方链路：
 * 设备指纹补齐 → get_my_info 校验登录态 → 听歌上报 → 最多 8 次广告上报（每次成功随机延迟 25~34 秒）
 * → 查 VIP 状态决策（svip 有效跳过；tvip 有效直升级；否则领一天 VIP + 升级 SVIP）→ 刷新 VIP 权益并落库。
 */
internal class ConceptVipCheckinRunner(
    private val api: ConceptVipCheckinGateway,
    private val accounts: ConceptVipAccountAccess,
    private val history: ConceptVipHistoryRepository,
    private val claimJournal: ConceptVipClaimJournal? = null,
    private val v3BindDevice: (suspend (String) -> Boolean)? = null,
    private val tryHealExpiredToken: (suspend (String, (ConceptVipLogEvent) -> Unit) -> ConceptVipAccount?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val randomDelaySec: () -> Int = { 25 + Random.nextInt(10) },
) {

    private fun JsonObject.statusInt(): Int =
        this["status"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0

    private fun JsonObject.errorCodeInt(): Int =
        this["error_code"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0

    private fun JsonObject.strMsg(): String {
        val direct = this["msg"]?.jsonPrimitive?.contentOrNull
            ?: this["error_msg"]?.jsonPrimitive?.contentOrNull
        if (!direct.isNullOrEmpty()) return direct
        val data = this["data"]
        if (data != null) {
            val obj = runCatching { data.jsonObject }.getOrNull()
            obj?.get("msg")?.jsonPrimitive?.contentOrNull?.let { if (it.isNotEmpty()) return it }
            (data as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotEmpty()) return it }
        }
        return ""
    }

    private fun JsonObject.bizErr(): String {
        val parts = mutableListOf<String>()
        strMsg().takeIf { it.isNotEmpty() }?.let { parts.add("msg=$it") }
        val code = this["error_code"]?.jsonPrimitive?.contentOrNull
            ?: this["status"]?.jsonPrimitive?.contentOrNull
            ?: "未知"
        parts.add("error_code=$code")
        return parts.joinToString(", ")
    }

    private fun buildCred(account: ConceptVipAccount): CheckinCred {
        val mid = account.extraCookieFields["KUGOU_API_MID"]?.takeIf { it.isNotBlank() }
            ?: account.mid?.takeIf { it.isNotBlank() }
            ?: account.extraCookieFields["KUGOU_API_GUID"]?.takeIf { it.isNotBlank() }
                ?.let { KgDeviceContext.fromGuid(it).mid }
            ?: ""
        return CheckinCred(
            userid = account.userid,
            token = account.token,
            dfid = account.dfid.orEmpty(),
            mid = mid,
        )
    }

    private fun isMyInfoValid(detail: JsonObject): Boolean =
        detail.statusInt() == 1 && detail.errorCodeInt() == 0 && detail["data"] is JsonObject

    private fun extractNickname(detail: JsonObject): String? {
        val data = detail["data"] as? JsonObject ?: return null
        return data["nickname"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            ?: data["username"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun displayName(account: ConceptVipAccount): String = when {
        account.nickname.isNotBlank() -> account.nickname
        account.userid.length > 4 -> "用户 ${account.userid.take(3)}***${account.userid.takeLast(2)}"
        else -> "用户 ${account.userid}"
    }

    private fun parseActiveEntries(body: JsonObject, nowMillis: Long): List<ConceptVipActiveEntry> {
        check(ConceptVipResponse.vip(body, nowMillis) is ConceptVipResponse.VipSnapshot.Known) { "会员状态暂无法确认" }
        val arr = body["data"]!!.jsonObject["busi_vip"]!!.jsonArray
        return arr.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            if (obj["busi_type"]?.jsonPrimitive?.contentOrNull?.let { it != "concept" } == true) return@mapNotNull null
            val flag = obj["is_vip"] as? JsonPrimitive
            val isVip = flag?.contentOrNull == "1" || flag?.booleanOrNull == true
            val type = obj["product_type"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val rawEnd = obj["vip_end_time"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val endAt = ConceptVipResponse.vipTime(obj["vip_end_time"]) ?: return@mapNotNull null
            if (!isVip || endAt <= nowMillis) return@mapNotNull null
            val remainDays = ceil((endAt - nowMillis) / 86_400_000.0).toInt().coerceAtLeast(1)
            ConceptVipActiveEntry(type, rawEnd, endAt, remainDays)
        }.sortedByDescending { it.productType == "svip" }
    }

    suspend fun runAccount(
        userid: String,
        log: (ConceptVipLogEvent) -> Unit,
    ): ConceptVipCheckinOutcome {
        var account = accounts.read().firstOrNull { it.userid == userid }
            ?: run {
                log(ConceptVipLogEvent.error("账号 $userid 不存在，跳过", clock()))
                return ConceptVipCheckinOutcome(
                    userid = userid,
                    nickname = "用户 $userid",
                    success = false,
                    listenStatus = "账号不存在",
                    adClaimCount = 0,
                    adClaimTotal = 0,
                    dayVipStatus = "-",
                    upgradeStatus = "-",
                    vipEndTime = "",
                    vipType = "",
                    vipRemainDays = -1,
                    error = "账号不存在",
                )
            }
        return try {
            doCheckin(account, log)
        } catch (cancelled: CancellationException) {
            log(ConceptVipLogEvent.warn("领取已取消", clock()))
            throw cancelled
        } catch (e: Exception) {
            val err = e.message?.takeIf { it.isNotBlank() } ?: "未知异常"
            log(ConceptVipLogEvent.error("账号处理异常：$err", clock()))
            val now = clock()
            val today = ConceptVipSchedulePolicy.businessDay(now).toString()
            runCatching {
                history.upsert(ConceptVipDailyRecord(account.userid, today, false, "执行异常：$err", now))
            }
            ConceptVipCheckinOutcome(
                userid = account.userid,
                nickname = displayName(account),
                success = false,
                listenStatus = "异常",
                adClaimCount = 0,
                adClaimTotal = 0,
                dayVipStatus = "-",
                upgradeStatus = "-",
                vipEndTime = "",
                vipType = "",
                vipRemainDays = -1,
                error = err,
            )
        }
    }

    private suspend fun doCheckin(
        initialAccount: ConceptVipAccount,
        log: (ConceptVipLogEvent) -> Unit,
    ): ConceptVipCheckinOutcome {
        var account = initialAccount
        var hasError = false
        log(ConceptVipLogEvent.account("账号 ${displayName(account)} 开始执行 KLAUTO 领取...", clock()))

        // 0. 设备指纹 dfid（优先复用已有绑定；缺失时先试 V3 绑定，再兜底官方 V1 注册）
        if (account.dfid.isNullOrBlank()) {
            log(ConceptVipLogEvent.step("正在获取设备指纹 dfid ...", clock()))
            var bound = false
            val v3Binder = v3BindDevice
            if (v3Binder != null) {
                bound = runCatching { v3Binder.invoke(account.userid) }.getOrDefault(false)
                if (bound) {
                    accounts.read().firstOrNull { it.userid == account.userid }?.let { account = it }
                }
            }
            if (!bound && account.dfid.isNullOrBlank()) {
                val res = runCatching {
                    api.registerDev(buildCred(account).copy(dfid = ""))
                }.getOrNull()
                val dfid = res?.get("data")?.let { runCatching { it.jsonObject }.getOrNull() }
                    ?.get("dfid")?.jsonPrimitive?.contentOrNull
                if (res != null && res.statusInt() == 1 && DeviceRegistrationProtocol.validDfid(dfid)) {
                    val updated = runCatching {
                        accounts.commit(account.copy(dfid = dfid), account.credentialRevision)
                    }.getOrNull()
                    if (updated != null) {
                        account = updated
                        bound = true
                    } else {
                        // 仅在本次执行上下文使用该 dfid，不强覆盖已变更的本地版本
                        account = account.copy(dfid = dfid)
                        bound = true
                    }
                }
            }
            if (bound) {
                log(ConceptVipLogEvent.success("dfid 获取成功", clock()))
            } else {
                log(ConceptVipLogEvent.warn("dfid 获取失败（领取 VIP 类接口可能异常）", clock()))
            }
        }

        var cred = buildCred(account)

        // 1. 校验 token：取用户详情（失效时允许当日最多 1 次自愈续票）
        log(ConceptVipLogEvent.step("校验登录状态 ...", clock()))
        var detail = api.getMyInfo(cred)
        var valid = isMyInfoValid(detail)
        val healer = tryHealExpiredToken
        if (!valid && healer != null) {
            log(ConceptVipLogEvent.warn("登录态疑似失效（${detail.bizErr()}），尝试自愈续票...", clock()))
            val healed = runCatching { healer.invoke(account.userid, log) }.getOrNull()
            if (healed != null) {
                account = healed
                cred = buildCred(account)
                detail = api.getMyInfo(cred)
                valid = isMyInfoValid(detail)
            }
        }
        if (!valid) {
            log(ConceptVipLogEvent.error("token 过期或账号不存在（${detail.bizErr()}），请重新登录", clock()))
            return finishOutcome(
                account = account,
                success = false,
                listenStatus = "账号无效",
                adCount = 0,
                adTotal = 0,
                dayVipStatus = "-",
                upgradeStatus = "-",
                vipList = emptyList(),
                error = "token 过期或账号不存在",
                log = log,
            )
        }
        val nickname = extractNickname(detail)
        if (nickname != null && nickname != account.nickname) {
            runCatching {
                accounts.commit(account.copy(nickname = nickname), account.credentialRevision)
            }.getOrNull()?.let { account = it }
        }
        log(ConceptVipLogEvent.success("登录有效：${nickname ?: displayName(account)}", clock()))

        // 2. 听歌上报领取
        log(ConceptVipLogEvent.step("开始听歌领取 VIP ...", clock()))
        val listenStatus: String
        val listen = api.reportListenSong(cred)
        when {
            listen.statusInt() == 1 -> {
                log(ConceptVipLogEvent.success("听歌领取成功", clock()))
                listenStatus = "成功"
            }
            listen.errorCodeInt() == 130012 -> {
                log(ConceptVipLogEvent.success("听歌领取：今日已领取", clock()))
                listenStatus = "今日已领取"
            }
            else -> {
                log(ConceptVipLogEvent.error("听歌领取失败（${listen.bizErr()}）", clock()))
                listenStatus = "失败"
                hasError = true
            }
        }

        // 3. 广告播放上报领取（最多 8 次，成功后随机延迟 25~34 秒）
        log(ConceptVipLogEvent.step("开始广告领取 VIP ...", clock()))
        var adCount = 0
        var adTotal = 0
        for (i in 1..8) {
            adTotal = i
            val ad = api.adPlayReport(cred)
            if (ad.statusInt() == 1) {
                adCount++
                log(ConceptVipLogEvent.success("第 ${i} 次领取成功", clock()))
                if (i != 8) {
                    val waitSec = randomDelaySec().coerceAtLeast(0)
                    log(ConceptVipLogEvent.info("等待 $waitSec 秒后继续 ...", clock()))
                    if (waitSec > 0) sleeper(waitSec * 1000L)
                }
            } else if (ad.errorCodeInt() == 30002) {
                log(ConceptVipLogEvent.success("广告领取：今日次数已用光", clock()))
                break
            } else {
                log(ConceptVipLogEvent.error("第 ${i} 次领取失败（${ad.bizErr()}）", clock()))
                hasError = true
                break
            }
        }

        // 4. 查询 VIP 状态并决策（svip 有效→跳过；tvip 有效→跳过一天 VIP 直接升级；否则领一天 VIP + 升级 SVIP）
        log(ConceptVipLogEvent.step("查询 VIP 状态 ...", clock()))
        val preVipBody = api.getUnionVip(cred)
        val preEntries = parseActiveEntries(preVipBody, clock())
        val activeSvip = preEntries.firstOrNull { it.productType == "svip" }
        val activeTvip = preEntries.firstOrNull { it.productType == "tvip" }

        var dayVipStatus = "-"
        var upgradeStatus = "-"
        if (activeSvip != null) {
            log(ConceptVipLogEvent.success("超级 VIP 有效期内（至 ${activeSvip.endTime}），无需领取与升级", clock()))
            dayVipStatus = "超级VIP有效"
            upgradeStatus = "超级VIP有效"
        } else {
            var gotToday = false
            if (activeTvip != null) {
                log(ConceptVipLogEvent.warn("畅听 VIP(tvip) 有效，跳过领取直接升级", clock()))
                dayVipStatus = "畅听VIP有效"
                gotToday = true
            } else {
                log(ConceptVipLogEvent.step("领取一天概念 VIP ...", clock()))
                val receive = api.receiveVipListenSong(cred)
                when {
                    receive.statusInt() == 1 -> {
                        log(ConceptVipLogEvent.success("一天概念 VIP 领取成功", clock()))
                        dayVipStatus = "成功"
                        gotToday = true
                    }
                    receive.errorCodeInt() == 131001 -> {
                        log(ConceptVipLogEvent.success("一天概念 VIP：今日已领取", clock()))
                        dayVipStatus = "今日已领取"
                        gotToday = true
                    }
                    else -> {
                        log(ConceptVipLogEvent.error("一天概念 VIP 领取失败（${receive.bizErr()}）", clock()))
                        dayVipStatus = "失败"
                        hasError = true
                    }
                }
            }

            if (gotToday) {
                log(ConceptVipLogEvent.step("升级超级 VIP ...", clock()))
                val upgrade = api.upgradeVipReward(cred)
                val msg = upgrade.strMsg()
                when {
                    upgrade.statusInt() == 1 -> {
                        log(ConceptVipLogEvent.success("升级超级 VIP 成功", clock()))
                        upgradeStatus = "成功"
                    }
                    upgrade.errorCodeInt() == 297000 ||
                        upgrade.errorCodeInt() == 297002 ||
                        UPGRADE_NO_NEED_REGEX.containsMatchIn(msg) -> {
                        log(ConceptVipLogEvent.success("升级超级 VIP：${msg.ifBlank { "无需升级" }}", clock()))
                        upgradeStatus = "无需升级"
                    }
                    else -> {
                        log(ConceptVipLogEvent.error("升级超级 VIP 失败（${upgrade.bizErr()}）", clock()))
                        upgradeStatus = "失败"
                        hasError = true
                    }
                }
            } else {
                upgradeStatus = "跳过"
            }
        }

        // 5. 刷新最新 VIP 权益列表与到期时间
        val finalEntries = try {
            parseActiveEntries(api.getUnionVip(cred), clock())
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            log(ConceptVipLogEvent.warn("最新会员状态暂无法确认", clock()))
            hasError = true
            emptyList()
        }
        val mainVip = finalEntries.firstOrNull()
        val today = ConceptVipSchedulePolicy.businessDay(clock()).toString()
        if (mainVip != null) {
            log(
                ConceptVipLogEvent.datetime(
                    "今天是：$today\nVIP 到期时间：${mainVip.endTime}（还剩 ${mainVip.remainDays} 天）",
                    clock(),
                )
            )
        } else {
            log(ConceptVipLogEvent.error("VIP 到期时间获取失败", clock()))
            hasError = true
        }

        return finishOutcome(
            account = account,
            success = !hasError,
            listenStatus = listenStatus,
            adCount = adCount,
            adTotal = adTotal,
            dayVipStatus = dayVipStatus,
            upgradeStatus = upgradeStatus,
            vipList = finalEntries,
            error = "",
            log = log,
        )
    }

    private fun finishOutcome(
        account: ConceptVipAccount,
        success: Boolean,
        listenStatus: String,
        adCount: Int,
        adTotal: Int,
        dayVipStatus: String,
        upgradeStatus: String,
        vipList: List<ConceptVipActiveEntry>,
        error: String,
        log: (ConceptVipLogEvent) -> Unit,
    ): ConceptVipCheckinOutcome {
        val now = clock()
        val today = ConceptVipSchedulePolicy.businessDay(now).toString()
        val summary = "听歌 $listenStatus；广告 $adCount/$adTotal；VIP $dayVipStatus；升级 $upgradeStatus"
        runCatching {
            history.upsert(ConceptVipDailyRecord(account.userid, today, success, summary, now))
        }
        val journal = claimJournal
        if (success && journal != null) {
            runCatching {
                val existing = journal.read(account.userid, today)
                if (existing == null) {
                    journal.reserve(ClaimAttempt(account.userid, today, now, confirmed = true))
                } else if (!existing.confirmed) {
                    journal.confirm(account.userid, today)
                }
            }
        }
        val main = vipList.firstOrNull()
        log(
            if (success) ConceptVipLogEvent.success("领取完成", now)
            else ConceptVipLogEvent.error("领取未完全成功", now)
        )
        return ConceptVipCheckinOutcome(
            userid = account.userid,
            nickname = displayName(account),
            success = success,
            listenStatus = listenStatus,
            adClaimCount = adCount,
            adClaimTotal = adTotal,
            dayVipStatus = dayVipStatus,
            upgradeStatus = upgradeStatus,
            vipEndTime = main?.endTime.orEmpty(),
            vipType = main?.productType.orEmpty(),
            vipRemainDays = main?.remainDays ?: -1,
            vipList = vipList,
            error = error,
        )
    }

    /**
     * 同步官方月度领取记录到本地历史库（只补缺，不覆盖本地已有记录，过滤未来日期）。
     */
    suspend fun syncServerRecords(userid: String, targetMonth: YearMonth? = null): Int {
        val account = accounts.read().firstOrNull { it.userid == userid } ?: return 0
        val now = clock()
        val today = ConceptVipSchedulePolicy.businessDay(now)
        runCatching { history.deleteFuture(today.toString()) }

        val cred = buildCred(account)
        val monthParam = targetMonth?.let { "%04d-%02d".format(it.year, it.monthValue) }
        val body = runCatching { api.getMonthVipRecord(cred, monthParam) }.getOrNull() ?: return 0
        if (body.statusInt() != 1) return 0

        val dates = collectRecordDates(body, today)
            .distinct()
            .filter { !it.isAfter(today) && (targetMonth == null || YearMonth.from(it) == targetMonth) }

        var added = 0
        for (date in dates) {
            val dayStr = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val inserted = history.insertIfMissing(
                ConceptVipDailyRecord(
                    userid = account.userid,
                    day = dayStr,
                    success = true,
                    summary = "服务器同步",
                    updatedAt = now,
                )
            )
            if (inserted) added++
        }
        return added
    }

    private fun collectRecordDates(element: JsonElement, today: LocalDate, depth: Int = 0): List<LocalDate> {
        if (depth > 6) return emptyList()
        return when (element) {
            is JsonArray -> element.flatMap { collectRecordDates(it, today, depth + 1) }
            is JsonObject -> {
                val date = extractRecordDate(element, today)
                when {
                    date != null && !isExplicitNotReceived(element) -> listOf(date)
                    date != null -> emptyList()
                    else -> element.values.flatMap { collectRecordDates(it, today, depth + 1) }
                }
            }
            else -> emptyList()
        }
    }

    private fun extractRecordDate(obj: JsonObject, today: LocalDate): LocalDate? {
        for ((key, value) in obj) {
            val lower = key.lowercase()
            if (lower.contains("birth") || lower.contains("expire") || lower.contains("end_time")) continue
            if (!lower.contains("date") && !lower.contains("day") && !lower.contains("time")) continue
            val text = (value as? JsonPrimitive)?.contentOrNull ?: continue
            FULL_DATE_REGEX.find(text)?.let { m ->
                val d = runCatching {
                    LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                }.getOrNull()
                if (d != null && !d.isBefore(MIN_RECORD_DATE)) return d
            }
            SHORT_DATE_REGEX.find(text.trim())?.let { m ->
                val d = runCatching {
                    LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                }.getOrNull()
                if (d != null && !d.isAfter(today)) return d
            }
        }
        return null
    }

    private fun isExplicitNotReceived(obj: JsonObject): Boolean {
        for ((key, value) in obj) {
            val lower = key.lowercase()
            if (lower == "is_receive" || lower == "received" || lower == "is_get") {
                val text = (value as? JsonPrimitive)?.contentOrNull
                if (text == "0" || text == "false" || text.isNullOrBlank()) return true
            }
        }
        return false
    }

    companion object {
        private val UPGRADE_NO_NEED_REGEX = Regex("已(经)?领取|无需|不能升级")
        private val FULL_DATE_REGEX = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
        private val SHORT_DATE_REGEX = Regex("^(\\d{1,2})-(\\d{1,2})$")
        private val MIN_RECORD_DATE: LocalDate = LocalDate.of(2020, 1, 1)
    }
}
