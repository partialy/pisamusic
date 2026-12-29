package cn.partialy.pm.player

import android.content.Context
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.miguPlaybackFields
import cn.partialy.pm.network.qq.qqPlaybackFields
import cn.partialy.pm.network.personalcloud.personalCloudPlaybackFields
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PlayerStateStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutationGeneration = AtomicLong(0L)
    private val writeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PM-PlayerStatePersist").apply { isDaemon = true }
    }

    fun load(): PersistedPlayerState? {
        val raw = prefs.getString(KEY_STATE, null) ?: return null
        return runCatching { json.decodeFromString(PersistedPlayerState.serializer(), raw) }.getOrNull()
    }

    fun save(state: PersistedPlayerState) {
        mutationGeneration.incrementAndGet()
        val raw = json.encodeToString(state)
        prefs.edit().putString(KEY_STATE, raw).apply()
    }

    fun saveAsync(stateProvider: () -> PersistedPlayerState) {
        val generation = mutationGeneration.incrementAndGet()
        writeExecutor.execute {
            if (mutationGeneration.get() != generation) return@execute
            val raw = runCatching { json.encodeToString(stateProvider()) }.getOrNull() ?: return@execute
            if (mutationGeneration.get() != generation) return@execute
            prefs.edit().putString(KEY_STATE, raw).apply()
        }
    }

    fun clear() {
        mutationGeneration.incrementAndGet()
        prefs.edit().remove(KEY_STATE).apply()
    }

    companion object {
        private const val PREFS = "player_state"
        private const val KEY_STATE = "state_json"
    }
}

@Serializable
data class PersistedPlayerState(
    val songs: List<PersistedSong>,
    val currentIndex: Int,
    val currentSongUrl: String? = null,
    val positionMs: Long,
    val durationMs: Long,
    val playWhenReady: Boolean,
    val playNextKeys: List<String> = emptyList(),
    val queueSessionId: String? = null,
    val queueOrigin: QueueOriginMetadata? = null,
    val queueCreatedAt: Long = 0L,
    val queueHistoryEligible: Boolean = true,
)

@Serializable
data class PersistedSong(
    val id: String,
    val type: String,
    val name: String,
    val artist: String,
    val coverUrl: String = "",
    val album: String? = null,
    val duration: Int? = null,
    val playable: Boolean = true,
    val musicServiceExtra: Map<String, String>? = null,
    val durationMs: Long? = null,
    val localSyncId: String? = null,
    val kgMixSongId: String? = null,
)

fun PersistedSong.toSongInfo(): SongInfo {
    val t = SongType.fromCanonicalSourceOrNull(type)
        ?: runCatching { SongType.valueOf(type) }.getOrDefault(SongType.LOCAL)
    return SongInfo(
        id = id,
        type = t,
        name = name,
        artist = artist,
        coverUrl = coverUrl,
        album = album,
        duration = duration,
        playable = playable,
        durationMs = durationMs,
        localSyncId = localSyncId,
        kgMixSongId = kgMixSongId?.takeIf { t == SongType.KG },
        musicServiceExtra = when (t) {
            SongType.KGL -> musicServiceExtra?.kglPlaybackFields()
            SongType.QQ -> musicServiceExtra?.qqPlaybackFields()
            SongType.MIGU -> musicServiceExtra?.miguPlaybackFields()
            SongType.KG, SongType.WY -> musicServiceExtra?.personalCloudPlaybackFields()
            else -> musicServiceExtra
        },
    )
}

fun SongInfo.toPersistedSong(): PersistedSong = PersistedSong(
    id = id,
    type = type.name,
    name = name,
    artist = artist,
    coverUrl = coverUrl,
    album = album,
    duration = duration,
    playable = playable,
    musicServiceExtra = musicServiceExtra,
    durationMs = durationMs,
    localSyncId = localSyncId,
    kgMixSongId = kgMixSongId,
)

