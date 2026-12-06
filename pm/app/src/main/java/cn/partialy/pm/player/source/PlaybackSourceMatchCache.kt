package cn.partialy.pm.player.source

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSource
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class PlaybackSourceMatchCacheEntry(
    val cacheKey: String,
    val originKey: String,
    val originMetaFingerprint: String,
    val targetSource: SongType,
    val routeFingerprint: String,
    val matcherVersion: Int,
    val paramsFingerprint: String,
    val isNegative: Boolean,
    val candidatePlayRef: String? = null,
    val candidateExtra: Map<String, String>? = null,
    val candidateTitle: String? = null,
    val candidateArtist: String? = null,
    val candidateDurationSec: Int? = null,
    val matchScore: Double? = null,
    val actualQualityKey: String? = null,
    val actualRouteIdentity: String? = null,
    val expiresAt: Long,
    val lastAccessedAt: Long,
    val updatedAt: Long,
) {
    fun toCandidate(): PlaybackMatchCandidate? {
        if (isNegative) return null
        val playRef = candidatePlayRef?.takeIf { it.isNotBlank() } ?: return null
        return PlaybackMatchCandidate(
            stableId = "${targetSource.toCanonicalSource()}_$playRef",
            source = targetSource,
            playRef = playRef,
            title = candidateTitle.orEmpty(),
            artist = candidateArtist.orEmpty(),
            durationSec = candidateDurationSec,
            musicServiceExtra = candidateExtra,
            routeIdentity = actualRouteIdentity.orEmpty(),
        )
    }
}

interface PlaybackSourceMatchCacheStore {
    fun get(cacheKey: String, nowMillis: Long): PlaybackSourceMatchCacheEntry?
    fun findPositiveByOrigin(originKey: String, nowMillis: Long): List<PlaybackSourceMatchCacheEntry>
    fun put(entry: PlaybackSourceMatchCacheEntry, maxEntries: Int)
    fun delete(cacheKey: String)
    fun clear()
}

class InMemoryPlaybackSourceMatchCacheStore : PlaybackSourceMatchCacheStore {
    private val entries = LinkedHashMap<String, PlaybackSourceMatchCacheEntry>(64, 0.75f, true)

    @Synchronized
    override fun get(cacheKey: String, nowMillis: Long): PlaybackSourceMatchCacheEntry? {
        val entry = entries[cacheKey] ?: return null
        if (entry.expiresAt <= nowMillis) {
            entries.remove(cacheKey)
            return null
        }
        val touched = entry.copy(lastAccessedAt = nowMillis)
        entries[cacheKey] = touched
        return touched
    }

    @Synchronized
    override fun findPositiveByOrigin(originKey: String, nowMillis: Long): List<PlaybackSourceMatchCacheEntry> {
        val expired = mutableListOf<String>()
        val matched = mutableListOf<PlaybackSourceMatchCacheEntry>()
        for ((key, entry) in entries) {
            if (entry.expiresAt <= nowMillis) {
                expired.add(key)
            } else if (entry.originKey == originKey && !entry.isNegative) {
                matched.add(entry)
            }
        }
        expired.forEach(entries::remove)
        return matched.sortedByDescending { it.updatedAt }
    }

    @Synchronized
    override fun put(entry: PlaybackSourceMatchCacheEntry, maxEntries: Int) {
        entries[entry.cacheKey] = entry
        while (entries.size > maxEntries) {
            val eldestKey = entries.keys.firstOrNull() ?: break
            entries.remove(eldestKey)
        }
    }

    @Synchronized
    override fun delete(cacheKey: String) {
        entries.remove(cacheKey)
    }

    @Synchronized
    override fun clear() {
        entries.clear()
    }
}

@Singleton
class SqlitePlaybackSourceMatchCacheStore @Inject constructor(
    @ApplicationContext context: Context,
) : PlaybackSourceMatchCacheStore {
    private val helper = LocalMusicDbOpenHelper.shared(context)
    private val gson = Gson()
    private val mapType = object : TypeToken<Map<String, String>>() {}.type

    override fun get(cacheKey: String, nowMillis: Long): PlaybackSourceMatchCacheEntry? {
        val db = helper.readableDatabase
        val entry = db.query(
            TABLE,
            null,
            "cache_key = ?",
            arrayOf(cacheKey),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.toEntryOrNull() else null
        } ?: return null

        if (entry.expiresAt <= nowMillis) {
            delete(cacheKey)
            return null
        }
        helper.writableDatabase.update(
            TABLE,
            ContentValues().apply { put("last_accessed_at", nowMillis) },
            "cache_key = ?",
            arrayOf(cacheKey),
        )
        return entry.copy(lastAccessedAt = nowMillis)
    }

    override fun findPositiveByOrigin(originKey: String, nowMillis: Long): List<PlaybackSourceMatchCacheEntry> {
        val list = mutableListOf<PlaybackSourceMatchCacheEntry>()
        helper.readableDatabase.query(
            TABLE,
            null,
            "origin_key = ? AND is_negative = 0 AND expires_at > ?",
            arrayOf(originKey, nowMillis.toString()),
            null,
            null,
            "updated_at DESC",
            "16",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.toEntryOrNull()?.let(list::add)
            }
        }
        return list
    }

    override fun put(entry: PlaybackSourceMatchCacheEntry, maxEntries: Int) {
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("cache_key", entry.cacheKey)
            put("origin_key", entry.originKey)
            put("origin_meta_fp", entry.originMetaFingerprint)
            put("target_source", entry.targetSource.toCanonicalSource())
            put("route_fp", entry.routeFingerprint)
            put("matcher_version", entry.matcherVersion)
            put("params_fp", entry.paramsFingerprint)
            put("is_negative", if (entry.isNegative) 1 else 0)
            put("candidate_play_ref", entry.candidatePlayRef)
            put("candidate_extra_json", entry.candidateExtra?.let(gson::toJson))
            put("candidate_title", entry.candidateTitle)
            put("candidate_artist", entry.candidateArtist)
            put("candidate_duration_sec", entry.candidateDurationSec)
            put("match_score", entry.matchScore)
            put("actual_quality_key", entry.actualQualityKey)
            put("actual_route_identity", entry.actualRouteIdentity)
            put("expires_at", entry.expiresAt)
            put("last_accessed_at", entry.lastAccessedAt)
            put("updated_at", entry.updatedAt)
        }
        db.beginTransaction()
        try {
            db.insertWithOnConflict(TABLE, null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            trimLruIfNeeded(db, maxEntries)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun delete(cacheKey: String) {
        helper.writableDatabase.delete(TABLE, "cache_key = ?", arrayOf(cacheKey))
    }

    override fun clear() {
        helper.writableDatabase.delete(TABLE, null, null)
    }

    private fun trimLruIfNeeded(db: android.database.sqlite.SQLiteDatabase, maxEntries: Int) {
        val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        if (count <= maxEntries) return
        val overflow = count - maxEntries
        db.execSQL(
            """
            DELETE FROM $TABLE
            WHERE cache_key IN (
                SELECT cache_key FROM $TABLE ORDER BY last_accessed_at ASC LIMIT ?
            )
            """.trimIndent(),
            arrayOf(overflow),
        )
    }

    private fun Cursor.toEntryOrNull(): PlaybackSourceMatchCacheEntry? {
        val cacheKey = getString(getColumnIndexOrThrow("cache_key"))
        val originKey = getString(getColumnIndexOrThrow("origin_key"))
        val originMetaFp = getString(getColumnIndexOrThrow("origin_meta_fp"))
        val targetSourceStr = getString(getColumnIndexOrThrow("target_source"))
        val targetSource = runCatching { SongType.fromCanonicalSource(targetSourceStr) }.getOrNull() ?: return null
        val extraJson = getStringOrNull("candidate_extra_json")
        val extra: Map<String, String>? = extraJson?.let {
            runCatching { gson.fromJson<Map<String, String>>(it, mapType) }.getOrNull()
        }
        return PlaybackSourceMatchCacheEntry(
            cacheKey = cacheKey,
            originKey = originKey,
            originMetaFingerprint = originMetaFp,
            targetSource = targetSource,
            routeFingerprint = getString(getColumnIndexOrThrow("route_fp")),
            matcherVersion = getInt(getColumnIndexOrThrow("matcher_version")),
            paramsFingerprint = getString(getColumnIndexOrThrow("params_fp")),
            isNegative = getInt(getColumnIndexOrThrow("is_negative")) != 0,
            candidatePlayRef = getStringOrNull("candidate_play_ref"),
            candidateExtra = extra,
            candidateTitle = getStringOrNull("candidate_title"),
            candidateArtist = getStringOrNull("candidate_artist"),
            candidateDurationSec = getIntOrNull("candidate_duration_sec"),
            matchScore = getDoubleOrNull("match_score"),
            actualQualityKey = getStringOrNull("actual_quality_key"),
            actualRouteIdentity = getStringOrNull("actual_route_identity"),
            expiresAt = getLong(getColumnIndexOrThrow("expires_at")),
            lastAccessedAt = getLong(getColumnIndexOrThrow("last_accessed_at")),
            updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
        )
    }

    private fun Cursor.getStringOrNull(col: String): String? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getString(idx)
    }

    private fun Cursor.getIntOrNull(col: String): Int? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getInt(idx)
    }

    private fun Cursor.getDoubleOrNull(col: String): Double? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getDouble(idx)
    }

    companion object {
        private const val TABLE = "playback_source_match_cache"
    }
}

@Singleton
class PlaybackSourceMatchCache internal constructor(
    private val store: PlaybackSourceMatchCacheStore,
    private val nowMillis: () -> Long,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    @Inject
    constructor(store: PlaybackSourceMatchCacheStore) : this(store, System::currentTimeMillis, MAX_ENTRIES)

    fun originKey(song: SongInfo): String = "${song.type.toCanonicalSource()}_${song.id.trim()}"

    fun originMetadataFingerprint(song: SongInfo): String {
        val dur = song.duration?.toString().orEmpty()
        val raw = listOf(
            song.name.trim(),
            song.artist.trim(),
            song.album.orEmpty().trim(),
            dur,
        ).joinToString("|")
        return sha256Hex(raw)
    }

    fun buildKey(
        originSong: SongInfo,
        targetSource: SongType,
        routeFingerprint: String,
        paramsFingerprint: String,
    ): String {
        val raw = listOf(
            originKey(originSong),
            originMetadataFingerprint(originSong),
            targetSource.toCanonicalSource(),
            routeFingerprint,
            PlaybackSourceMatcher.MATCHER_VERSION.toString(),
            paramsFingerprint,
        ).joinToString("|")
        return sha256Hex(raw)
    }

    fun read(
        originSong: SongInfo,
        targetSource: SongType,
        routeFingerprint: String,
        paramsFingerprint: String,
    ): PlaybackSourceMatchCacheEntry? {
        val key = buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint)
        return store.get(key, nowMillis())
    }

    fun findValidPositiveMappings(
        originSong: SongInfo,
        paramsFingerprint: String,
        routeFingerprintOf: (SongType) -> String,
    ): List<PlaybackSourceMatchCacheEntry> {
        val originKey = originKey(originSong)
        val originMetaFp = originMetadataFingerprint(originSong)
        return store.findPositiveByOrigin(originKey, nowMillis()).filter { entry ->
            entry.originMetaFingerprint == originMetaFp &&
                entry.matcherVersion == PlaybackSourceMatcher.MATCHER_VERSION &&
                entry.paramsFingerprint == paramsFingerprint &&
                entry.routeFingerprint == routeFingerprintOf(entry.targetSource)
        }
    }

    fun writePositive(
        originSong: SongInfo,
        scored: ScoredMatchCandidate,
        routeFingerprint: String,
        paramsFingerprint: String,
        ttlSec: Int,
        actualQualityKey: String? = null,
        actualRouteIdentity: String? = null,
    ) {
        if (ttlSec <= 0) return
        val now = nowMillis()
        val candidate = scored.candidate
        val key = buildKey(originSong, candidate.source, routeFingerprint, paramsFingerprint)
        store.put(
            PlaybackSourceMatchCacheEntry(
                cacheKey = key,
                originKey = originKey(originSong),
                originMetaFingerprint = originMetadataFingerprint(originSong),
                targetSource = candidate.source,
                routeFingerprint = routeFingerprint,
                matcherVersion = PlaybackSourceMatcher.MATCHER_VERSION,
                paramsFingerprint = paramsFingerprint,
                isNegative = false,
                candidatePlayRef = candidate.playRef,
                candidateExtra = candidate.musicServiceExtra,
                candidateTitle = candidate.title,
                candidateArtist = candidate.artist,
                candidateDurationSec = candidate.durationSec,
                matchScore = scored.score,
                actualQualityKey = actualQualityKey,
                actualRouteIdentity = actualRouteIdentity,
                expiresAt = now + ttlSec * 1000L,
                lastAccessedAt = now,
                updatedAt = now,
            ),
            maxEntries,
        )
    }

    fun writeNegative(
        originSong: SongInfo,
        targetSource: SongType,
        routeFingerprint: String,
        paramsFingerprint: String,
        ttlSec: Int,
    ) {
        if (ttlSec <= 0) return
        val now = nowMillis()
        val key = buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint)
        store.put(
            PlaybackSourceMatchCacheEntry(
                cacheKey = key,
                originKey = originKey(originSong),
                originMetaFingerprint = originMetadataFingerprint(originSong),
                targetSource = targetSource,
                routeFingerprint = routeFingerprint,
                matcherVersion = PlaybackSourceMatcher.MATCHER_VERSION,
                paramsFingerprint = paramsFingerprint,
                isNegative = true,
                expiresAt = now + ttlSec * 1000L,
                lastAccessedAt = now,
                updatedAt = now,
            ),
            maxEntries,
        )
    }

    fun invalidate(
        originSong: SongInfo,
        targetSource: SongType,
        routeFingerprint: String,
        paramsFingerprint: String,
    ) {
        val key = buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint)
        store.delete(key)
    }

    companion object {
        const val MAX_ENTRIES = 2000
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackSourceMatchCacheModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackSourceMatchCacheStore(
        impl: SqlitePlaybackSourceMatchCacheStore,
    ): PlaybackSourceMatchCacheStore
}
