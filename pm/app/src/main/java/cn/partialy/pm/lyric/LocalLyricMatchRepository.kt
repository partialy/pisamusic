package cn.partialy.pm.lyric

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.localmedia.LocalMediaMatchMethod
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

data class LocalLyricMatchRecord(val sourceType: String, val sourceSongId: String, val sourceName: String,
    val sourceArtist: String, val durationMs: Long?, val raw: RawLyric,
    val method: LocalMediaMatchMethod = LocalMediaMatchMethod.MANUAL,
    val score: Double? = null, val fileSignature: String? = null)

internal fun validMatch(raw: RawLyric): LyricContent? {
    if (raw.format == LyricFormat.NONE || raw.text.isBlank()) return null
    if (listOfNotNull(raw.text, raw.translatedText, raw.romanText).sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() } > 4L * 1024 * 1024) return null
    return LyricParser.parseContent(raw).takeIf { it.hasLyrics && it.lines.any { line -> line.lineText.isNotBlank() } }
}

@Singleton
class LocalLyricMatchRepository @Inject constructor(private val db: LocalMediaIndexDbStore) {
    private val mutex = Mutex()
    private val _versions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val versions = _versions.asStateFlow()
    fun version(song: SongInfo?): Long = song?.takeIf { it.type == SongType.LOCAL }?.let { _versions.value[key(it)] } ?: 0L
    suspend fun get(song: SongInfo): LocalLyricMatchRecord? = withContext(Dispatchers.IO) {
        db.getLocalLyricMatch(song)?.takeIf { db.isCurrentLocalLyricMatch(song,it) }
    }
    internal suspend fun getStored(song: SongInfo): LocalLyricMatchRecord? = withContext(Dispatchers.IO) { db.getLocalLyricMatch(song) }
    suspend fun matchedKeys(keys: List<String>? = null): Set<String> = withContext(Dispatchers.IO) {
        if (keys == null) db.getAllLocalLyricMatchKeys()
        else keys.chunked(400).flatMapTo(hashSetOf()) { db.getAllLocalLyricMatchKeys(it) }
    }
    suspend fun save(target: SongInfo, source: SongInfo, raw: RawLyric) = mutate(target) {
        require(source.type != SongType.LOCAL && validMatch(raw) != null)
        db.upsertLocalLyricMatch(target, LocalLyricMatchRecord(source.type.name, source.id, source.name, source.artist, source.durationMs, raw))
    }
    suspend fun saveAutomatic(target: SongInfo, source: SongInfo, raw: RawLyric,
        method: LocalMediaMatchMethod, score: Double?, fileSignature: String, canCommit: () -> Boolean = { true }, onSaved: () -> Unit = {}): Boolean {
        require(target.type == SongType.LOCAL && source.type != SongType.LOCAL &&
            method != LocalMediaMatchMethod.MANUAL && fileSignature.isNotBlank() && validMatch(raw) != null)
        return withContext(Dispatchers.IO) { mutex.withLock {
            ensureActive()
            withContext(NonCancellable) {
                val saved = db.upsertLocalLyricMatch(target, LocalLyricMatchRecord(
                    source.type.name, source.id, source.name, source.artist, source.durationMs, raw,
                    method, score, fileSignature), canCommit, onSaved)
                if (saved) _versions.update { it + (key(target) to ((it[key(target)] ?: 0L) + 1)) }
                saved
            }
        } }
    }

    suspend fun saveConfirmed(target: SongInfo, source: SongInfo, raw: RawLyric,
        fileSignature: String, canCommit: () -> Boolean, onSaved: () -> Unit = {}): Boolean {
        require(target.type == SongType.LOCAL && source.type != SongType.LOCAL && validMatch(raw) != null)
        return withContext(Dispatchers.IO) { mutex.withLock {
            ensureActive()
            withContext(NonCancellable) {
                val saved = db.upsertLocalLyricMatch(target, LocalLyricMatchRecord(source.type.name,
                    source.id, source.name, source.artist, source.durationMs, raw,
                    LocalMediaMatchMethod.MANUAL, fileSignature = fileSignature), canCommit, onSaved, preserveManual = true)
                if (saved) _versions.update { it + (key(target) to ((it[key(target)] ?: 0L) + 1)) }
                saved
            }
        } }
    }

    internal fun invalidateKeys(keys: Set<String>) {
        if (keys.isEmpty()) return
        _versions.update { old -> old.toMutableMap().apply {
            keys.forEach { key -> put(key,(get(key) ?: 0L)+1L) }
        } }
    }

    suspend fun remove(target: SongInfo) = mutate(target) { db.removeLocalLyricMatch(target) }
    private suspend fun mutate(target: SongInfo, action: () -> Unit) {
        require(target.type == SongType.LOCAL)
        withContext(Dispatchers.IO) { mutex.withLock {
            ensureActive()
            withContext(NonCancellable) {
                action()
                _versions.update { it + (key(target) to ((it[key(target)] ?: 0L) + 1)) }
            }
        } }
    }
    private fun key(song: SongInfo) = LocalMediaIndexDbStore.mediaKey(song.type, song.id)
}
