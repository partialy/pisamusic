package cn.partialy.pm.conceptvip.api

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
    fun qrKey(raw: JsonObject): String {
        val key = text(data(raw)?.get("qrcode"))
        require(!key.isNullOrEmpty() && key.length <= 1024 && key.none { it.code <= 32 || it.code == 127 }) { "上游登录二维码无效" }
        return key
    }
    sealed interface QrPoll {
        data class Pending(val state: String) : QrPoll
        data class Authorized(val userid: String, val token: String, val nickname: String, val dfid: String?, val extraFields: Map<String, String>) : QrPoll {
            override fun toString() = "Authorized(redacted)"
        }
    }
    fun qrPoll(raw: JsonObject): QrPoll {
        val data = data(raw) ?: return QrPoll.Pending("unknown")
        return when (int(data["status"])) {
            0 -> QrPoll.Pending("expired")
            1 -> QrPoll.Pending("waiting")
            2 -> QrPoll.Pending("confirming")
            4 -> {
                val uid = primitive(data["userid"])?.contentOrNull.orEmpty()
                val token = text(data["token"])
                if (!uid.matches(Regex("[1-9][0-9]{0,29}")) || token == null || token.any { it.code !in 32..126 || it == ';' })
                    return QrPoll.Pending("unknown")
                val dfid = text(data["dfid"])?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{8,64}")) && it != "undefined" }
                val extras = listOf("vip_type", "vip_token", "t1").mapNotNull { key ->
                    val value = primitive(data[key])?.contentOrNull
                    if (value != null) key to value else null
                }.toMap()
                QrPoll.Authorized(uid, token, text(data["nickname"]).orEmpty(), dfid, extras)
            }
            else -> QrPoll.Pending("unknown")
        }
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
            val type = text(row["product_type"])?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,32}")) } ?: return VipSnapshot.Unknown(now)
            val active = when (primitive(row["is_vip"])?.contentOrNull) {
                "true", "1" -> true
                "false", "0" -> false
                else -> return VipSnapshot.Unknown(now)
            }
            val end = vipTime(row["vip_end_time"])
            if (active && end == null) return VipSnapshot.Unknown(now)
            entries.add(VipEntry(type, active && end != null && end > now, end))
        }
        return VipSnapshot.Known(entries, now)
    }
}
