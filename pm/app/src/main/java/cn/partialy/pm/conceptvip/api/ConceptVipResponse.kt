package cn.partialy.pm.conceptvip.api

import cn.partialy.pm.network.nativeapi.kg.KgNativeQrLogin
import cn.partialy.pm.network.nativeapi.kg.KgQrPollOutcome
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal object ConceptVipResponse {
    private fun primitive(value: JsonElement?) = value as? JsonPrimitive
    private fun int(value: JsonElement?) = primitive(value)?.contentOrNull?.toIntOrNull()
    private fun text(value: JsonElement?) = primitive(value)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun data(raw: JsonObject): JsonObject? {
        if (int(raw["status"]) != 1 || (raw["error_code"] != null && raw["error_code"] != JsonNull && int(raw["error_code"]) != 0)) return null
        return raw["data"] as? JsonObject
    }
    fun qrKey(raw: JsonObject): String = KgNativeQrLogin.parseQrKey(raw)
    sealed interface QrPoll {
        data class Pending(val state: String) : QrPoll
        data class Authorized(val userid: String, val token: String, val nickname: String, val dfid: String?, val extraFields: Map<String, String>) : QrPoll {
            override fun toString() = "Authorized(redacted)"
        }
    }
    fun qrPoll(raw: JsonObject): QrPoll = when (val outcome = KgNativeQrLogin.parseQrPoll(raw)) {
        is KgQrPollOutcome.Pending -> QrPoll.Pending(outcome.state)
        is KgQrPollOutcome.Authorized -> QrPoll.Authorized(
            outcome.userid, outcome.token, outcome.nickname, outcome.dfid, outcome.extraFields,
        )
    }
    data class VipEntry(val productType: String, val active: Boolean, val endAt: Long?)
    sealed interface VipSnapshot {
        val checkedAt: Long
        data class Known(val entries: List<VipEntry>, override val checkedAt: Long) : VipSnapshot
        data class Unknown(override val checkedAt: Long) : VipSnapshot
    }
    fun vipTime(value: JsonElement?): Long? {
        val raw = primitive(value)?.contentOrNull ?: return null
        if (raw.matches(Regex("[0-9]{10,13}"))) {
            val n = raw.toLongOrNull() ?: return null
            return if (n < 1_000_000_000_000) n * 1000 else n
        }
        val zone = ZoneId.of("Asia/Shanghai")
        return runCatching {
            if (raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) LocalDate.parse(raw).atStartOfDay(zone).toInstant().toEpochMilli()
            else if (raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}[ T][0-9]{2}:[0-9]{2}:[0-9]{2}")))
                LocalDateTime.parse(raw.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli()
            else null
        }.getOrNull()
    }
    fun vip(raw: JsonObject, now: Long): VipSnapshot {
        val list = data(raw)?.get("busi_vip") as? JsonArray ?: return VipSnapshot.Unknown(now)
        val entries = mutableListOf<VipEntry>()
        for (element in list) {
            val row = element as? JsonObject ?: return VipSnapshot.Unknown(now)
            if (text(row["busi_type"])?.let { it != "concept" } == true) continue
            val type = text(row["product_type"])?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,32}")) } ?: return VipSnapshot.Unknown(now)
            val active = when (primitive(row["is_vip"])?.contentOrNull) {
                "true", "1" -> true
                "false", "0" -> false
                else -> return VipSnapshot.Unknown(now)
            }
            val end = vipTime(row["vip_end_time"])
            if ((active && (end == null || end <= now)) || (!active && end != null && end > now)) return VipSnapshot.Unknown(now)
            entries.add(VipEntry(type, active && end != null && end > now, end))
        }
        return VipSnapshot.Known(entries, now)
    }
}
