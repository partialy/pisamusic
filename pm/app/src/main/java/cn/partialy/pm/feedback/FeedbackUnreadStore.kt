package cn.partialy.pm.feedback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 反馈未读回复的唯一数据源：
 * - 冷启动聚合写入 `total`；
 * - 进入记录页 / 标记已读成功后清空；
 * - 退出登录、切账号、进入本地模式时清空。
 */
object FeedbackUnreadStore {
    private val _total = MutableStateFlow(0)
    val total: StateFlow<Int> = _total.asStateFlow()

    val count: Int
        get() = _total.value

    fun update(value: Int) {
        _total.value = value.coerceAtLeast(0)
    }

    fun clear() {
        _total.value = 0
    }
}
