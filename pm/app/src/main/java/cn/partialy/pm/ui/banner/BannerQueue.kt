package cn.partialy.pm.ui.banner

/** 单卡片调度；被打断的卡片单独挂起，避免相互抢占无限循环。 */
internal class BannerQueue<T>(private val specOf: (T) -> BannerSpec) {
    private val pending = mutableListOf<T>()
    private val suspended = mutableListOf<T>()

    fun add(item: T) {
        remove(specOf(item).id)
        pending.add(item)
    }

    fun suspendEntry(item: T) {
        remove(specOf(item).id)
        suspended.add(item)
    }

    fun remove(id: String): T? {
        for (items in listOf(pending, suspended)) {
            val index = items.indexOfFirst { specOf(it).id == id }
            if (index >= 0) return items.removeAt(index)
        }
        return null
    }

    fun find(id: String): T? =
        pending.firstOrNull { specOf(it).id == id } ?: suspended.firstOrNull { specOf(it).id == id }

    fun next(): T? = if (suspended.isNotEmpty()) suspended.removeAt(suspended.lastIndex)
        else takePending { true }

    fun preempting(current: BannerSpec): T? =
        takePending { incoming ->
            incoming.priority > current.priority ||
                (current.durationMs == null && incoming.durationMs != null)
        }

    private fun takePending(eligible: (BannerSpec) -> Boolean): T? {
        val index = pending.indices.filter { eligible(specOf(pending[it])) }.maxWithOrNull(
            compareBy<Int> { specOf(pending[it]).priority.ordinal }.thenBy { -it },
        ) ?: return null
        return pending.removeAt(index)
    }

    fun drain(): List<T> = (pending + suspended).also { pending.clear(); suspended.clear() }
}
