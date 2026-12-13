package cn.partialy.pm.network.nativeapi.auth

/** 通用原生登录临时会话元数据（仅存内存，不持久化）。 */
internal data class NativeAuthSessionMeta(
    val sessionId: String,
    val source: String,
    val createdAt: Long,
    val expiresAt: Long,
) {
    fun isExpired(now: Long): Boolean = now >= expiresAt
}
