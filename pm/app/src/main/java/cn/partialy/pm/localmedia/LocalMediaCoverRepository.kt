package cn.partialy.pm.localmedia

import android.content.Context
import android.util.LruCache
import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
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
    private data class ResolvedCoverEntry(val path: String?, val signature: String, val version: Long)

    private val cache = object : LruCache<CacheKey, ByteArray>(6 * 1024 * 1024) {
        override fun sizeOf(key: CacheKey, value: ByteArray) = value.size.coerceAtLeast(32)
    }
    private val resolvedPathCache = LruCache<String, ResolvedCoverEntry>(512)
    private val io = Dispatchers.IO.limitedParallelism(2)
    private val readIo = Dispatchers.IO.limitedParallelism(4)

    fun version(reference: String): Long = versions.value[reference] ?: 0L
    private val readEpoch = MutableStateFlow(0L)
    internal val cacheEpoch: Long get() = readEpoch.value

    fun observeVersion(reference: String) = combine(versions, readEpoch) { versions, epoch ->
        (versions[reference] ?: 0L) to epoch
    }.distinctUntilChanged()

    suspend fun readReference(reference: String): ByteArray? = read(SongInfo(reference, SongType.LOCAL, "", "", ""))

    internal fun invalidateReferences(references: Set<String>) {
        if (references.isEmpty()) return
        references.forEach(resolvedPathCache::remove)
        cache.snapshot().keys.filter { it.reference in references }.forEach(cache::remove)
        _versions.update { old ->
            old.toMutableMap().apply {
                references.forEach { ref -> put(ref, (get(ref) ?: 0L) + 1L) }
            }
        }
    }

    internal fun clearReadCache() {
        resolvedPathCache.evictAll()
        cache.evictAll()
        readEpoch.update { it + 1 }
    }

    /** MediaSession artworkData must remain bounded for Binder transactions. */
    suspend fun notificationArt(song: SongInfo): ByteArray? = withContext(io) {
        val bytes = readCachedBlocking(song) ?: return@withContext null
        if (bytes.size <= 200 * 1024) bytes else store.encode(bytes)
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun localMediaCoverRepository(): LocalMediaCoverRepository
    }

    companion object {
        fun from(context: Context): LocalMediaCoverRepository =
            EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)
                .localMediaCoverRepository()
    }

    /** 持久图必须与当前实际文件身份一致，不让旧映射串到替换后的音频。 */
    internal fun matched(target: SongInfo): LocalMediaIndexDbStore.CoverIndex? {
        if (target.type != SongType.LOCAL) return null
        val index = db.getCover(target) ?: return null
        if (index.method == null || index.fileSignature == null ||
            index.fileSignature != LocalFileSignature.reference(context, target.id)
        ) return null
        return index.takeIf { store.resolve(it.value) != null }
    }

    suspend fun needsCover(target: SongInfo, refreshAuto: Boolean): Boolean = withContext(Dispatchers.IO) {
        val signature = LocalFileSignature.reference(context, target.id)
        val index = db.getCover(target)
        if (index?.method != null && signature != null && index.fileSignature == signature &&
            store.resolve(index.value) != null
        ) {
            return@withContext index.method != LocalMediaMatchMethod.MANUAL && refreshAuto
        }
        resolveCoverFileBlocking(target.id, signature) == null
    }

    /**
     * 解析本地歌曲最终展示封面文件（顺序：词图匹配手动/自动 → 已落盘内嵌WebP → 懒抽取内嵌并持久化）。
     * 使用当前文件签名校验索引，命中后复用已落盘图。
     */
    internal suspend fun resolveCoverFile(reference: String, cachedOnly: Boolean = false): File? =
        withContext(readIo) {
            val signature = LocalFileSignature.reference(context, reference)
            resolveCoverFileBlocking(reference, signature, cachedOnly)
        }

    private fun resolveCoverFileBlocking(reference: String, signature: String?, cachedOnly: Boolean = false): File? {
        if (reference.isBlank()) return null
        val currentVersion = version(reference)
        resolvedPathCache.get(reference)?.let { entry ->
            if (entry.version == currentVersion && entry.signature == signature) {
                val path = entry.path ?: return null
                store.resolve(path)?.let { return it }
                resolvedPathCache.remove(reference)
            }
        }

        val target = SongInfo(reference, SongType.LOCAL, "", "", "")
        val index = if (signature == null) null else db.getCover(target)?.takeIf { it.fileSignature == signature }
        if (index != null) {
            if (index.method != null &&
                (index.source == "local_manual_match" || index.source == "local_auto_match")
            ) {
                val resolved = store.resolve(index.value)
                if (resolved != null) {
                    resolvedPathCache.put(reference, ResolvedCoverEntry(index.value, checkNotNull(signature), currentVersion))
                    return resolved
                }
            } else if (index.source == LocalMediaIndexDbStore.COVER_SOURCE_LOCAL_EMBEDDED) {
                if (index.value == LocalMediaIndexDbStore.COVER_VALUE_NONE) {
                    resolvedPathCache.put(reference, ResolvedCoverEntry(null, checkNotNull(signature), currentVersion))
                    return null
                }
                val resolved = store.resolve(index.value)
                if (resolved != null) {
                    resolvedPathCache.put(reference, ResolvedCoverEntry(index.value, checkNotNull(signature), currentVersion))
                    return resolved
                }
            }
        }

        return if (cachedOnly) null else extractAndCacheEmbeddedCoverBlocking(reference, signature)
    }

    /** 扫描、导入或下载完成时调用：若已有有效缓存记录直接跳过，否则一次性抽取落盘入库。 */
    fun warmEmbeddedCoverBlocking(reference: String) {
        if (reference.isBlank()) return
        resolveCoverFileBlocking(reference, LocalFileSignature.reference(context, reference))
    }

    private fun extractAndCacheEmbeddedCoverBlocking(reference: String, signature: String?): File? {
        if (reference.isBlank()) return null
        val target = SongInfo(reference, SongType.LOCAL, "", "", "")
        val currentVersion = version(reference)
        val rawBytes = AudioEmbeddedArtReader.readEmbeddedCoverBytes(context, reference)
            ?.takeIf(DownloadCoverFetcher::isValidImage)

        if (rawBytes == null) {
            if (signature == null || signature != LocalFileSignature.reference(context, reference)) return null
            val saved = db.upsertLocalEmbeddedCover(target, LocalMediaIndexDbStore.COVER_VALUE_NONE, signature)
            if (!saved) return db.getCover(target)?.takeIf { it.fileSignature == signature }?.let { store.resolve(it.value) }
            resolvedPathCache.put(reference, ResolvedCoverEntry(null, signature, currentVersion))
            return null
        }

        val encoded = store.encode(rawBytes) ?: return null
        val savedPath = store.withPublicationLock {
            if (signature != LocalFileSignature.reference(context, reference)) return@withPublicationLock null
            val path = store.writeEmbedded(encoded)
            if (signature == null || db.upsertLocalEmbeddedCover(target, path, signature)) path
            else db.getCover(target)?.takeIf { it.fileSignature == signature }?.value
        } ?: return null

        val resolved = store.resolve(savedPath) ?: return null
        if (signature != null) resolvedPathCache.put(reference, ResolvedCoverEntry(savedPath, signature, currentVersion))
        return resolved
    }

    suspend fun read(target: SongInfo): ByteArray? = withContext(io) { readCachedBlocking(target) }

    internal fun readCachedBlocking(target: SongInfo): ByteArray? {
        if (target.type != SongType.LOCAL) return null
        val signature = LocalFileSignature.reference(context, target.id)
        val version = version(target.id)
        val key = signature?.let { CacheKey(target.id, it, version) }
        key?.let { cache.get(it) }?.let { return it.takeIf(ByteArray::isNotEmpty) }
        val bytes = readBlocking(target, signature)
        if (signature != LocalFileSignature.reference(context, target.id)) return null
        if (key != null && version == version(target.id)) {
            cache.put(key, bytes ?: ByteArray(0))
        }
        return bytes
    }

    /** 统一读取顺序：词图匹配图 → 已落盘内嵌缓存图 → 一次性抽取内嵌图。仅 IO 调用。 */
    internal fun readBlocking(target: SongInfo): ByteArray? =
        readBlocking(target, LocalFileSignature.reference(context, target.id))

    private fun readBlocking(target: SongInfo, signature: String?): ByteArray? {
        if (target.type != SongType.LOCAL) return null
        val file = resolveCoverFileBlocking(target.id, signature) ?: return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf(DownloadCoverFetcher::isValidImage)
    }

    internal fun save(
        target: SongInfo,
        source: SongInfo,
        path: String,
        method: LocalMediaMatchMethod,
        signature: String,
        canCommit: () -> Boolean,
        onSaved: () -> Unit = {},
        overwriteManual: Boolean = false,
    ): Boolean {
        check(store.resolve(path) != null)
        val saved = db.upsertLocalCoverMatch(
            target,
            source,
            path,
            method,
            signature,
            canCommit = {
                canCommit() && LocalFileSignature.reference(context, target.id) == signature
            },
            onSaved = onSaved,
            overwriteManual = overwriteManual,
        )
        if (saved) {
            resolvedPathCache.remove(target.id)
            cache.snapshot().keys.filter { it.reference == target.id }.forEach(cache::remove)
            _versions.update { it + (target.id to ((it[target.id] ?: 0L) + 1)) }
        }
        return saved
    }

    /** 手动更换封面写回原文件不可用时的降级保存：允许覆盖既有手动/自动匹配记录并立即刷新版本。 */
    internal fun saveManualCoverBytes(
        target: SongInfo,
        rawBytes: ByteArray,
        source: SongInfo?,
    ): Boolean {
        val signature = LocalFileSignature.reference(context, target.id) ?: return false
        val encoded = store.encode(rawBytes) ?: return false
        return store.withPublicationLock {
            if (LocalFileSignature.reference(context, target.id) != signature) return@withPublicationLock false
            val effectiveSource = source?.takeIf { it.type != SongType.LOCAL }
            val path = if (effectiveSource != null) store.write(effectiveSource.type, encoded) else store.writeEmbedded(encoded)
            if (effectiveSource != null) {
                save(
                    target = target,
                    source = effectiveSource,
                    path = path,
                    method = LocalMediaMatchMethod.MANUAL,
                    signature = signature,
                    canCommit = { true },
                    overwriteManual = true,
                )
            } else {
                db.upsertLocalEmbeddedCover(target, path, signature, overwriteMatched = true).also { ok ->
                    if (ok) invalidateReferences(setOf(target.id))
                }
            }
        }
    }
}
