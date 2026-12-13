package cn.partialy.pm.logging

import android.content.Context
import cn.partialy.pm.network.auth.AccountSessionStore
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

/**
 * 供少量非 Hilt 静态入口（GlobalExceptionHandler、CookieRequest 等）安全访问 PmLogger，
 * 未绑定前全部调用为静默 no-op。
 */
object PmLoggerRuntime {
    private val ref = AtomicReference<PmLogger?>(null)

    @Volatile private var appContext: Context? = null

    fun bind(logger: PmLogger, context: Context? = null) {
        appContext = context?.applicationContext
        ref.set(logger)
    }

    fun currentAccountScopeOrGuest(): String = appContext?.let(::currentAccountScope) ?: LogEvent.ACCOUNT_SCOPE_GUEST

    fun getOrNull(): PmLogger? = ref.get()

    /**
     * 计算本地不透明账号 Scope（访客固定为 `"guest"`，已登录返回截断 SHA-256，不存储明文用户 ID）。
     */
    fun currentAccountScope(context: Context): String {
        val session = runCatching { AccountSessionStore.read(context) }.getOrNull()
        if (session == null || !session.loggedIn || session.user.id.isBlank()) {
            return LogEvent.ACCOUNT_SCOPE_GUEST
        }
        val raw = session.user.id.trim()
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            "u_" + digest.take(8).joinToString("") { "%02x".format(it) }
        }.getOrDefault(LogEvent.ACCOUNT_SCOPE_GUEST)
    }
}
