package cn.partialy.pm.localmedia

import android.content.Context
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.EntryPointAccessors
import android.util.LruCache
import kotlinx.coroutines.withContext

@Singleton
class LocalMediaCoverRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: LocalMediaIndexDbStore,
    private val store: LocalMediaCoverStore,
) {
    private val _versions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val versions = _versions.asStateFlow()
    private data class CacheKey(val reference: String, val signature: String, val version: Long)
    private val cache = object : LruCache<CacheKey, ByteArray>(6 * 1024 * 1024) {
        override fun sizeOf(key: CacheKey, value: ByteArray) = value.size.coerceAtLeast(32)
    }
    private val io = Dispatchers.IO.limitedParallelism(2)
    fun version(reference: String): Long = versions.value[reference] ?: 0L
    private val readEpoch = MutableStateFlow(0L)
    fun observeVersion(reference: String) = combine(versions,readEpoch) { versions,epoch ->
        (versions[reference] ?: 0L) to epoch
    }.distinctUntilChanged()
    suspend fun readReference(reference: String): ByteArray? = read(SongInfo(reference,SongType.LOCAL,"","",""))
    internal fun invalidateReferences(references: Set<String>) {
        if (references.isEmpty()) return
        cache.snapshot().keys.filter { it.reference in references }.forEach(cache::remove)
        _versions.update { old -> old.toMutableMap().apply {
            references.forEach { ref -> put(ref,(get(ref) ?: 0L)+1L) }
        } }
    }

    internal fun clearReadCache() { cache.evictAll(); readEpoch.update { it + 1 } }
    /** MediaSession artworkData must remain bounded for Binder transactions. */
    suspend fun notificationArt(song: SongInfo): ByteArray? = withContext(io) {
        val bytes = readCachedBlocking(song) ?: return@withContext null
        if (bytes.size <= 200 * 1024) bytes else store.encode(bytes)
    }

    @EntryPoint @InstallIn(SingletonComponent::class)
    interface Dependencies { fun localMediaCoverRepository(): LocalMediaCoverRepository }
    companion object {
        fun from(context: Context): LocalMediaCoverRepository =
            EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java).localMediaCoverRepository()
    }

    /** 持久图必须与当前实际文件身份一致，不让旧映射串到替换后的音频。 */
    internal fun matched(target: SongInfo): LocalMediaIndexDbStore.CoverIndex? {
        if (target.type != SongType.LOCAL) return null
        val index = db.getCover(target) ?: return null
        if (index.method == null || index.fileSignature == null ||
            index.fileSignature != LocalFileSignature.reference(context, target.id)) return null
        return index.takeIf { store.resolve(it.value) != null }
    }

    suspend fun needsCover(target: SongInfo, refreshAuto: Boolean): Boolean = withContext(Dispatchers.IO) {
        val index = matched(target)
        if (db.getCover(target)?.method == LocalMediaMatchMethod.MANUAL) return@withContext false
        if (embedded(target) != null) return@withContext false
        index == null || store.read(index.value) == null || refreshAuto
    }

    suspend fun read(target: SongInfo): ByteArray? = withContext(io) { readCachedBlocking(target) }

    internal fun readCachedBlocking(target: SongInfo): ByteArray? {
        if (target.type != SongType.LOCAL) return null
        val signature = LocalFileSignature.reference(context,target.id)
        val version = version(target.id)
        val key = signature?.let { CacheKey(target.id,it,version) }
        key?.let { cache.get(it) }?.let { return it.takeIf(ByteArray::isNotEmpty) }
        val bytes = readBlocking(target)
        if (signature != LocalFileSignature.reference(context,target.id)) return null
        if (key != null && version == version(target.id)) {
            cache.put(key,bytes ?: ByteArray(0))
        }
        return bytes
    }

    /** 统一读取顺序：手动图、内嵌图、自动图。仅 IO 调用。 */
    internal fun readBlocking(target: SongInfo): ByteArray? {
        if (target.type != SongType.LOCAL) return null
        val index = matched(target)
        fun stored() = index?.let { store.read(it.value) }
        if (index?.method == LocalMediaMatchMethod.MANUAL) stored()?.let { return it }
        embedded(target)?.let { return it }
        return stored()
    }

    private fun embedded(target: SongInfo): ByteArray? =
        AudioEmbeddedArtReader.readEmbeddedCoverBytes(context, target.id)?.takeIf(DownloadCoverFetcher::isValidImage)

    internal fun save(target: SongInfo, source: SongInfo, path: String, method: LocalMediaMatchMethod,
        signature: String, canCommit: () -> Boolean, onSaved: () -> Unit = {}): Boolean {
        check(store.resolve(path) != null)
        val saved = db.upsertLocalCoverMatch(target, source, path, method, signature, canCommit = {
            canCommit() && LocalFileSignature.reference(context, target.id) == signature
        }, onSaved = onSaved)
        if (saved) {
            cache.snapshot().keys.filter { it.reference == target.id }.forEach(cache::remove)
            _versions.update { it + (target.id to ((it[target.id] ?: 0) + 1)) }
        }
        return saved
    }
}
