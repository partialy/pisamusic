package cn.partialy.pm.notification

import cn.partialy.pm.network.auth.AccountSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 站内通知中心账号级未读数存储，账号切换或进入本地模式时自动清零。 */
object NotificationUnreadStore {
    private val _unreadCount = MutableStateFlow(0)
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    private val _latestAt = MutableStateFlow<Long?>(null)
    val latestAt: StateFlow<Long?> = _latestAt.asStateFlow()

    val count: Int get() = _unreadCount.value

    init {
        AccountSessionStore.onLibraryAccountChanged { clear() }
    }

    @Synchronized
    fun update(unreadCount: Int, latestAt: Long? = _latestAt.value) {
        _unreadCount.value = unreadCount.coerceAtLeast(0)
        _latestAt.value = latestAt
    }

    @Synchronized
    fun decrement() {
        _unreadCount.value = (_unreadCount.value - 1).coerceAtLeast(0)
    }

    @Synchronized
    fun clear() {
        _unreadCount.value = 0
        _latestAt.value = null
    }
}
