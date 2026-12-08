package cn.partialy.pm.ui.player.theme.render

import android.graphics.Bitmap
import java.util.LinkedHashMap

/**
 * 主题渲染资源缓存（离屏 Bitmap / 贴图）：
 * - 单主题字节上限 <= 16 MiB
 * - 全局总字节上限 <= 32 MiB
 * - LRU 自动驱逐，支持按主题清理与整池释放
 */
class RenderResourceCache(
    private val maxPerThemeBytes: Long = DEFAULT_MAX_PER_THEME_BYTES,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val onEvict: (Any) -> Unit = { value ->
        if (value is Bitmap && !value.isRecycled) {
            value.recycle()
        }
    },
) {
    private data class CacheKey(
        val themeId: String,
        val resourceKey: String,
    )

    private data class CacheEntry(
        val value: Any,
        val sizeBytes: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<CacheKey, CacheEntry>(32, 0.75f, true)
    private val themeBytes = hashMapOf<String, Long>()
    private var totalBytes: Long = 0L

    fun currentTotalBytes(): Long = synchronized(lock) { totalBytes }

    fun currentThemeBytes(themeId: String): Long = synchronized(lock) { themeBytes[themeId] ?: 0L }

    fun size(): Int = synchronized(lock) { entries.size }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(themeId: String, resourceKey: String): T? = synchronized(lock) {
        val key = CacheKey(themeId, resourceKey)
        val entry = entries[key] ?: return null
        if (entry.value is Bitmap && entry.value.isRecycled) {
            removeEntryLocked(key, notifyEvict = false)
            return null
        }
        entry.value as? T
    }

    fun getBitmap(themeId: String, resourceKey: String): Bitmap? = get(themeId, resourceKey)

    fun putBitmap(themeId: String, resourceKey: String, bitmap: Bitmap): Boolean {
        if (bitmap.isRecycled) return false
        val byteCount = runCatching { bitmap.allocationByteCount.toLong() }
            .getOrDefault(bitmap.width.toLong() * bitmap.height.toLong() * 4L)
            .coerceAtLeast(1L)
        return put(themeId, resourceKey, bitmap, byteCount)
    }

    /**
     * 写入带字节计量的缓存项；单条超过单主题上限时拒绝写入并立即回收避免 OOM。
     */
    fun put(themeId: String, resourceKey: String, value: Any, sizeBytes: Long): Boolean {
        val safeBytes = sizeBytes.coerceAtLeast(1L)
        if (safeBytes > maxPerThemeBytes || safeBytes > maxTotalBytes) {
            onEvict(value)
            return false
        }
        val evicted = mutableListOf<Any>()
        synchronized(lock) {
            val key = CacheKey(themeId, resourceKey)
            entries[key]?.let { existing ->
                if (existing.value !== value) {
                    evicted += existing.value
                }
                removeEntryLocked(key, notifyEvict = false)
            }
            entries[key] = CacheEntry(value, safeBytes)
            themeBytes[themeId] = (themeBytes[themeId] ?: 0L) + safeBytes
            totalBytes += safeBytes

            trimThemeLocked(themeId, excludedKey = key, evicted = evicted)
            trimTotalLocked(excludedKey = key, evicted = evicted)
        }
        evicted.forEach { runCatching { onEvict(it) } }
        return true
    }

    fun evictTheme(themeId: String) {
        val evicted = mutableListOf<Any>()
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val (key, entry) = iterator.next()
                if (key.themeId == themeId) {
                    iterator.remove()
                    totalBytes = (totalBytes - entry.sizeBytes).coerceAtLeast(0L)
                    evicted += entry.value
                }
            }
            themeBytes.remove(themeId)
        }
        evicted.forEach { runCatching { onEvict(it) } }
    }

    fun clear() {
        val evicted = mutableListOf<Any>()
        synchronized(lock) {
            entries.values.forEach { evicted += it.value }
            entries.clear()
            themeBytes.clear()
            totalBytes = 0L
        }
        evicted.forEach { runCatching { onEvict(it) } }
    }

    private fun trimThemeLocked(
        themeId: String,
        excludedKey: CacheKey,
        evicted: MutableList<Any>,
    ) {
        while ((themeBytes[themeId] ?: 0L) > maxPerThemeBytes) {
            val victim = entries.entries.firstOrNull { it.key.themeId == themeId && it.key != excludedKey }
                ?: break
            entries.remove(victim.key)
            val newThemeTotal = ((themeBytes[themeId] ?: 0L) - victim.value.sizeBytes).coerceAtLeast(0L)
            if (newThemeTotal == 0L) themeBytes.remove(themeId) else themeBytes[themeId] = newThemeTotal
            totalBytes = (totalBytes - victim.value.sizeBytes).coerceAtLeast(0L)
            evicted += victim.value.value
        }
    }

    private fun trimTotalLocked(
        excludedKey: CacheKey,
        evicted: MutableList<Any>,
    ) {
        while (totalBytes > maxTotalBytes) {
            val victim = entries.entries.firstOrNull { it.key != excludedKey } ?: break
            entries.remove(victim.key)
            val tId = victim.key.themeId
            val newThemeTotal = ((themeBytes[tId] ?: 0L) - victim.value.sizeBytes).coerceAtLeast(0L)
            if (newThemeTotal == 0L) themeBytes.remove(tId) else themeBytes[tId] = newThemeTotal
            totalBytes = (totalBytes - victim.value.sizeBytes).coerceAtLeast(0L)
            evicted += victim.value.value
        }
    }

    private fun removeEntryLocked(key: CacheKey, notifyEvict: Boolean) {
        val removed = entries.remove(key) ?: return
        val newThemeTotal = ((themeBytes[key.themeId] ?: 0L) - removed.sizeBytes).coerceAtLeast(0L)
        if (newThemeTotal == 0L) themeBytes.remove(key.themeId) else themeBytes[key.themeId] = newThemeTotal
        totalBytes = (totalBytes - removed.sizeBytes).coerceAtLeast(0L)
        if (notifyEvict) {
            runCatching { onEvict(removed.value) }
        }
    }

    companion object {
        const val DEFAULT_MAX_PER_THEME_BYTES: Long = 16L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 32L * 1024L * 1024L
    }
}
