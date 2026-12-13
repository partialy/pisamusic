package cn.partialy.pm.network.nativeapi.kg

import java.math.BigInteger
import java.util.UUID

/** 酷狗直连设备上下文与标准化 Cookie 构造器。 */
internal data class KgDeviceContext(
    val guid: String,
    val mid: String,
    val dfid: String? = null,
    val dev: String? = null,
    val mac: String? = null,
) {
    override fun toString() = "KgDeviceContext(hasDfid=${!dfid.isNullOrBlank()})"

    companion object {
        private val DFID_REGEX = Regex("[a-zA-Z0-9_-]{8,64}")
        private val UID_REGEX = Regex("[1-9][0-9]{0,29}")
        private val INVALID_VALUES = setOf("null", "undefined")

        fun validDfid(value: String?): Boolean =
            value != null && DFID_REGEX.matches(value) && value !in INVALID_VALUES

        fun validToken(value: String?): Boolean =
            !value.isNullOrBlank() && value !in INVALID_VALUES && value.all { it.code in 32..126 && it != ';' }

        fun validCookieValue(value: String): Boolean =
            value.all { it.code in 32..126 && it != ';' }

        fun fromGuid(
            guid: String = UUID.randomUUID().toString(),
            dfid: String? = null,
            dev: String? = null,
            mac: String? = null,
        ): KgDeviceContext {
            val mid = BigInteger(1, KgProtocolCrypto.md5Bytes(guid)).toString()
            return KgDeviceContext(guid = guid, mid = mid, dfid = dfid, dev = dev, mac = mac)
        }

        /**
         * 构造供 Server 检验及后续刷新使用的标准 Cookie。
         * 必含 userid / token / dfid / KUGOU_API_GUID / KUGOU_API_MID，KL 附加 KUGOU_API_PLATFORM=lite。
         */
        fun buildContributionCookie(
            profile: KgProtocolProfile,
            userid: String,
            token: String,
            dfid: String,
            device: KgDeviceContext,
            extraFields: Map<String, String> = emptyMap(),
        ): String {
            require(UID_REGEX.matches(userid)) { "酷狗账号标识无效" }
            require(validToken(token)) { "酷狗凭据无效" }
            require(validDfid(dfid)) { "设备标识无效" }

            val fields = linkedMapOf(
                "userid" to userid,
                "token" to token,
                "dfid" to dfid,
                "KUGOU_API_GUID" to device.guid,
                "KUGOU_API_MID" to device.mid,
            )
            profile.platformCookie?.let { fields["KUGOU_API_PLATFORM"] = it }
            device.dev?.takeIf { it.isNotBlank() && validCookieValue(it) }?.let { fields["KUGOU_API_DEV"] = it }
            device.mac?.takeIf { it.isNotBlank() && validCookieValue(it) }?.let { fields["KUGOU_API_MAC"] = it }

            listOf("t1", "vip_type", "vip_token").forEach { key ->
                val value = extraFields[key]?.trim()
                if (!value.isNullOrBlank() && value !in INVALID_VALUES && validCookieValue(value)) {
                    fields[key] = value
                }
            }

            return fields.entries.joinToString("; ") { (k, v) -> "$k=$v" }.also {
                require(it.toByteArray(Charsets.UTF_8).size <= 16384) { "Cookie 过长" }
            }
        }
    }
}
