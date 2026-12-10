package cn.partialy.pm.feedback

import cn.partialy.pm.network.auth.AccountSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 仅在服务端确认后逐条更新；世代变化与快照更新使旧对账失效。 */
object FeedbackUnreadStore {
    private val _total = MutableStateFlow(0)
    val total: StateFlow<Int> = _total.asStateFlow()
    private val _confirmed = MutableStateFlow<Map<String, String?>>(emptyMap())
    val confirmed = _confirmed.asStateFlow()
    private var unreadIds = mutableSetOf<String>()
    @Volatile var revision = 0L
        private set
    val count: Int get() = _total.value

    init { AccountSessionStore.onLibraryAccountChanged { clear() } }

    @Synchronized fun replaceIfCurrent(expected: Long, value: Int, ids: Set<String>) {
        if (expected != revision) return
        unreadIds = ids.toMutableSet()
        _total.value = value.coerceAtLeast(0)
        revision++
    }

    @Synchronized fun confirm(id: String, repliedAt: String?, marked: Boolean) {
        if (_confirmed.value.containsKey(id) && _confirmed.value[id] == repliedAt) return
        val truncated = count > unreadIds.size
        val known = unreadIds.remove(id)
        if (known || (marked && truncated)) _total.value = (count - 1).coerceAtLeast(0)
        _confirmed.value = _confirmed.value + (id to repliedAt)
        revision++
    }

    fun applyConfirmed(item: FeedbackHistoryItemDto): FeedbackHistoryItemDto =
        if (_confirmed.value.containsKey(item.id) && _confirmed.value[item.id] == item.repliedAt)
            item.copy(replyRead = true) else item

    @Synchronized fun clear() {
        unreadIds.clear()
        _total.value = 0
        _confirmed.value = emptyMap()
        revision++
    }
}
