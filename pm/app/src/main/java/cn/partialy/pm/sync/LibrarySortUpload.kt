package cn.partialy.pm.sync

import cn.partialy.pm.model.SyncChangeInput
import cn.partialy.pm.model.SyncPushResult

private const val SORT_PART_SIZE = 1000

/** 分块沿用原 opId，只有最终请求的确认信息可以移除本地待同步记录。 */
internal suspend fun pushWithSortParts(
    changes: List<SyncChangeInput>,
    send: suspend (List<SyncChangeInput>) -> SyncPushResult,
): SyncPushResult {
    val final = changes.map { change ->
        if (change.itemType != "library_sort" || change.action != "upsert") return@map change
        val payload = change.payload as? Map<*, *> ?: return@map change
        val keys = payload["orderedKeys"] as? List<*> ?: return@map change
        if (keys.size <= SORT_PART_SIZE) return@map change
        val parts = keys.chunked(SORT_PART_SIZE)
        parts.forEachIndexed { index, part ->
            send(listOf(change.copy(
                itemType = "library_sort_part",
                payload = mapOf("index" to index, "orderedKeys" to part),
            )))
        }
        change.copy(payload = mapOf("mode" to payload["mode"], "partCount" to parts.size))
    }
    return send(final)
}
