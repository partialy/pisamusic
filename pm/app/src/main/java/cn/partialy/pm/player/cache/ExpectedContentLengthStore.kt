package cn.partialy.pm.player.cache

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 独立于 Media3 ContentMetadata 的可信资源总长度存储。
 *
 * 防止源站提前断开连接时 Media3 将截断后的读取偏移写死为资源总长。
 */
interface ExpectedContentLengthStore {
    fun get(cacheKey: String): Long?
    fun put(cacheKey: String, totalBytes: Long)
    fun remove(cacheKey: String)
    fun clear()
}

class InMemoryExpectedContentLengthStore : ExpectedContentLengthStore {
    private val lengths = ConcurrentHashMap<String, Long>()

    override fun get(cacheKey: String): Long? =
        lengths[cacheKey]?.takeIf { it > 0L }

    override fun put(cacheKey: String, totalBytes: Long) {
        if (cacheKey.isBlank() || totalBytes <= 0L) return
        lengths[cacheKey] = totalBytes
    }

    override fun remove(cacheKey: String) {
        lengths.remove(cacheKey)
    }

    override fun clear() {
        lengths.clear()
    }
}

@Singleton
class CatalogBackedExpectedContentLengthStore @Inject constructor(
    private val catalog: PlaybackCacheCatalog,
) : ExpectedContentLengthStore {
    private val memory = ConcurrentHashMap<String, Long>()

    override fun get(cacheKey: String): Long? {
        if (cacheKey.isBlank()) return null
        memory[cacheKey]?.takeIf { it > 0L }?.let { return it }
        val persisted = runCatching { catalog.getExpectedTotalBytes(cacheKey) }.getOrNull()
        if (persisted != null && persisted > 0L) {
            memory[cacheKey] = persisted
            return persisted
        }
        return null
    }

    override fun put(cacheKey: String, totalBytes: Long) {
        if (cacheKey.isBlank() || totalBytes <= 0L) return
        val previous = memory.put(cacheKey, totalBytes)
        if (previous != totalBytes) {
            runCatching { catalog.updateExpectedTotalBytes(cacheKey, totalBytes) }
        }
    }

    override fun remove(cacheKey: String) {
        if (cacheKey.isBlank()) return
        memory.remove(cacheKey)
        runCatching { catalog.updateExpectedTotalBytes(cacheKey, 0L) }
    }

    override fun clear() {
        memory.clear()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ExpectedContentLengthModule {
    @Binds
    @Singleton
    abstract fun bindExpectedContentLengthStore(
        implementation: CatalogBackedExpectedContentLengthStore,
    ): ExpectedContentLengthStore
}
