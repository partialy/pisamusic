package cn.partialy.pm.player.queue

enum class QueueMoveResult { Applied, Unchanged, Stale, Invalid, Busy, RoomActive }

internal fun <T> moveByKey(
    items: List<T>, key: String, targetIndex: Int, keyOf: (T) -> String,
): List<T>? {
    val from = items.indexOfFirst { keyOf(it) == key }
    if (from < 0 || targetIndex !in items.indices) return null
    if (from == targetIndex) return items
    return items.toMutableList().apply { add(targetIndex, removeAt(from)) }
}
