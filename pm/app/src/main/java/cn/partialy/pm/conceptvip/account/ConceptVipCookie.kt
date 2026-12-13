package cn.partialy.pm.conceptvip.account

import java.util.Locale

/** Canonical header representation; never log the returned value. */
internal object ConceptVipCookie {
    private val names = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private val deviceNames = setOf("kugou_api_mid", "kugou_api_guid", "kugou_api_dev", "kugou_api_mac")
    private val reserved = setOf("token", "userid", "dfid", "mid", "uuid", "kugou_api_platform")
    private fun canonical(name: String) = if (name.startsWith("kugou_api_", true)) name.uppercase(Locale.ROOT) else name.lowercase(Locale.ROOT)
    fun stableDeviceField(old: String?, incoming: String?): String? {
        val existing = old?.takeIf { it.isNotBlank() }
        val candidate = incoming?.takeIf { it.isNotBlank() }
        require(existing == null || candidate == null || existing == candidate) { "设备绑定已存在，不允许自动替换" }
        return existing ?: candidate
    }
    fun mergeExtras(old: Map<String, String>, incoming: Map<String, String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for ((name, value) in old) {
            val key = canonical(name)
            require(!result.containsKey(key) || result[key] == value) { "Cookie 字段冲突" }
            result[key] = value
        }
        val seen = mutableMapOf<String, String>()
        for ((name, value) in incoming) {
            val key = canonical(name)
            require(!seen.containsKey(key) || seen[key] == value) { "Cookie 字段冲突" }
            seen[key] = value
            result[key] = if (key.lowercase(Locale.ROOT) in deviceNames) stableDeviceField(result[key], value) ?: "" else value
        }
        return result
    }
    fun build(account: ConceptVipAccount): String {
        require(account.userid.matches(Regex("[1-9][0-9]{0,29}")) && account.token.isNotBlank() && account.token !in setOf("null","undefined"))
        val fields = linkedMapOf("userid" to account.userid, "token" to account.token, "KUGOU_API_PLATFORM" to "lite")
        account.dfid?.takeIf { it.isNotBlank() }?.let {
            require(it.matches(Regex("[a-zA-Z0-9_-]{8,64}")) && it != "undefined") { "DFID 格式无效" }
            fields["dfid"] = it
        }
        account.mid?.takeIf { it.isNotBlank() }?.let { fields["mid"] = it }
        account.uuid?.takeIf { it.isNotBlank() }?.let { fields["uuid"] = it }
        for ((name, value) in mergeExtras(emptyMap(), account.extraCookieFields)) {
            if (name.lowercase(Locale.ROOT) in reserved) require(fields[name] == value) { "Cookie 字段冲突" }
            else fields[name] = value
        }
        for ((name, value) in fields) {
            require(names.matches(name) && value.all { it.code in 32..126 && it != ';' }) { "Cookie 格式无效" }
        }
        return fields.entries.joinToString("; ") { (name, value) -> "$name=$value" }.also {
            require(it.toByteArray(Charsets.UTF_8).size <= 16384) { "Cookie 过长" }
        }
    }
}
