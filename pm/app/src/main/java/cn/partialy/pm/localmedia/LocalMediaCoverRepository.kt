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
import kotlinx.coroutines.withContext

@Singleton
class LocalMediaCoverRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: LocalMediaIndexDbStore,
    private val store: LocalMediaCoverStore,
) {
    private val _versions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val versions = _versions.asStateFlow()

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

    suspend fun read(target: SongInfo): ByteArray? = withContext(Dispatchers.IO) { readBlocking(target) }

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
        if (saved) _versions.update { it + (target.id to ((it[target.id] ?: 0) + 1)) }
        return saved
    }
}
