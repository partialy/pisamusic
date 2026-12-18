package cn.partialy.pm.network.cookie

import java.time.LocalDateTime
import java.time.ZoneId

/** 会员类型、等级和登录状态均不能作为在期会员的依据。 */
internal object MusicMembershipPolicy {
    fun flag(value: String?): Boolean? = when (value) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }
    fun expiry(value: String?): Long? {
        val raw = value?.trim().orEmpty()
        if (raw.matches(Regex("[0-9]{10,13}"))) {
            val n = raw.toLongOrNull() ?: return null
            return if (n < 1_000_000_000_000) n * 1000 else n
        }
        return runCatching { LocalDateTime.parse(raw.replace(' ', 'T')).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() }.getOrNull()
    }
    fun flagWithExpiry(value: String?, end: String?, now: Long = System.currentTimeMillis()): Boolean? {
        val active = flag(value) ?: return null
        val expires = expiry(end)
        if (expires == null && !end.isNullOrBlank() && end !in setOf("0", "null")) return null
        if (expires != null && (active != (expires > now))) return null
        return active
    }
}
