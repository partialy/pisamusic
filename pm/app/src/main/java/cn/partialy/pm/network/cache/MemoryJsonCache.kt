package cn.partialy.pm.network.cache

import java.util.LinkedHashMap

/**
 * 内存与 SQLite 共享的不可变 JSON 缓存条目。
 * [byteSize] 在构造时一次性计算，避免 L1 热路径重复编码。
 */
internal data class CachedJsonEntry(
    val key: String,
    val opKey: String,
    val source: String,
    val payload: String,
    val byteSize: Int,
    val createdAt: Long,
    val expiresAt: Long,
    val staleUntil: Long,
    val preloadable: Boolean,
    var lastAccessedAt: Long = createdAt,
    var pendingHits: Int = 0,
)

internal data class CacheTouchUpdate(
    val key: String,
    val lastAccessedAt: Long,
    val hitDelta: Int,
)

/**
 * L1 内存 LRU JSON 缓存。
 * 使用独立细粒度 synchronized 锁，绝不与 SQLite I/O 共享大锁。
 */
internal class MemoryJsonCache(
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val lock = Any()
    private val map = LinkedHashMap<String, CachedJsonEntry>(32, 0.75f, true)
    private var currentBytes = 0L

    fun get(key: String, nowMs: Long): CachedJsonEntry? = synchronized(lock) {
        val entry = map[key] ?: return@synchronized null
        entry.lastAccessedAt = nowMs
        entry.pendingHits += 1
        entry
    }

    fun put(entry: CachedJsonEntry) = synchronized(lock) {
        map.remove(entry.key)?.let { currentBytes -= it.byteSize }
        map[entry.key] = entry
        currentBytes += entry.byteSize
        trimLocked()
    }

    /** 仅当 L1 尚不存在该 key 时写入（用于启动热点预热，不覆盖运行期新数据）。 */
    fun putIfAbsent(entry: CachedJsonEntry): Boolean = synchronized(lock) {
        if (map.containsKey(entry.key)) return@synchronized false
        map[entry.key] = entry
        currentBytes += entry.byteSize
        trimLocked()
        true
    }

    fun remove(key: String): CachedJsonEntry? = synchronized(lock) {
        map.remove(key)?.also { currentBytes -= it.byteSize }
    }

    fun removeByOperation(opKey: String): Int = synchronized(lock) {
        var removed = 0
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            if (item.value.opKey == opKey) {
                currentBytes -= item.value.byteSize
                iter.remove()
                removed++
            }
        }
        removed
    }

    /**
     * 清理 L1 中已超过 staleUntil（或不允许 stale 且已过 expiresAt）的过期条目。
     */
    fun evictExpired(nowMs: Long, staleAllowedForOp: (String) -> Boolean): Int = synchronized(lock) {
        var removed = 0
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            val dead = if (staleAllowedForOp(entry.opKey)) {
                entry.staleUntil <= nowMs
            } else {
                entry.expiresAt <= nowMs
            }
            if (dead) {
                currentBytes -= entry.byteSize
                iter.remove()
                removed++
            }
        }
        removed
    }

    fun clear() = synchronized(lock) {
        map.clear()
        currentBytes = 0L
    }

    fun snapshotAndResetTouches(): List<CacheTouchUpdate> = synchronized(lock) {
        val updates = ArrayList<CacheTouchUpdate>()
        for (entry in map.values) {
            if (entry.pendingHits > 0) {
                updates.add(CacheTouchUpdate(entry.key, entry.lastAccessedAt, entry.pendingHits))
                entry.pendingHits = 0
            }
        }
        updates
    }

    fun size(): Int = synchronized(lock) { map.size }
    fun bytes(): Long = synchronized(lock) { currentBytes }

    private fun trimLocked() {
        val iter = map.entries.iterator()
        while ((currentBytes > maxBytes || map.size > maxEntries) && iter.hasNext()) {
            val oldest = iter.next()
            currentBytes -= oldest.value.byteSize
            iter.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 8L * 1024L * 1024L
        const val DEFAULT_MAX_ENTRIES = 5000
    }
}
