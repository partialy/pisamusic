package cn.partialy.pm.model

import cn.partialy.pm.network.personalcloud.personalCloudPlaybackFields
import cn.partialy.pm.network.qq.qqPlaybackFields

/**
 * 与桌面端 Song 字段保持一致的歌曲快照。
 *
 * Android 现有播放链路仍使用 [SongInfo]，收藏、歌单和后续同步持久化优先写入本结构。
 */
data class CanonicalSong(
    val id: String,
    val source: String,
    val urlParam: String,
    val name: String,
    val singer: String,
    val album: String = "",
    val cover: String = "",
    val coverSize: CanonicalCoverSize? = null,
    val duration: Int = 0,
    val size: Map<String, Long>? = null,
    val vip: Boolean? = null,
    /** 网盘等自有来源的服务端可播放标记；缺失时兼容旧快照为可播放。 */
    val playable: Boolean? = true,
    /** 收藏关系创建时间，毫秒；普通歌单歌曲可省略。 */
    val favoritedAt: Long? = null,
    val durationMs: Long? = null,
    val localSyncId: String? = null,
    /** 咪咕重取链接使用的曲目字段。 */
    val musicServiceExtra: Map<String, String>? = null,
    val kgMixSongId: String? = null,
    val artists: List<ArtistRef>? = null,
)

data class CanonicalCoverSize(
    val s: String = "",
    val m: String = "",
    val l: String = "",
    val xl: String = "",
)

/**
 * 与桌面端 CommonPlaylist 字段保持一致的歌单快照。
 */
data class CanonicalPlaylist(
    val id: String,
    val source: String,
    val name: String,
    val desc: String = "",
    val cover: String = "",
    val coverSize: CanonicalCoverSize? = null,
    val tags: List<CanonicalPlaylistTag> = emptyList(),
    val song_count: Int = 0,
    val play_count: String = "",
    val collect_count: String = "",
    val coverResource: CanonicalCoverResource? = null,
    val coverPreset: String? = null,
    val coverResourcePresent: Boolean = false,
    val coverPresetPresent: Boolean = false,
    val favoritedAt: Long? = null,
)

data class CanonicalCoverResource(val resourceId: String)

data class CanonicalPlaylistTag(
    val name: String,
    val id: String,
)

fun SongType.toCanonicalSource(): String = when (this) {
    SongType.KG -> "kg"
    SongType.KGL -> "kg-lite"
    SongType.WY -> "wy"
    SongType.KW -> "kw"
    SongType.QQ -> "qq"
    SongType.SODA -> "soda"
    SongType.MIGU -> "migu"
    SongType.QIANQIAN -> "qianqian"
    SongType.FIVESING -> "fivesing"
    SongType.BILIBILI -> "bilibili"
    SongType.APPLE -> "apple"
    SongType.JAMENDO -> "jamendo"
    SongType.JOOX -> "joox"
    SongType.CLOUD -> "cloud"
    SongType.LOCAL -> "local"
}

/** 显式双向 wire 映射：未知源返回 null，避免误归类为 KG。 */
fun SongType.Companion.fromCanonicalSourceOrNull(source: String?): SongType? =
    when (source?.trim()?.lowercase()) {
        "kg" -> SongType.KG
        "kg-lite" -> SongType.KGL
        "wy" -> SongType.WY
        "kw" -> SongType.KW
        "qq" -> SongType.QQ
        "soda" -> SongType.SODA
        "migu" -> SongType.MIGU
        "qianqian" -> SongType.QIANQIAN
        "fivesing" -> SongType.FIVESING
        "bilibili" -> SongType.BILIBILI
        "apple" -> SongType.APPLE
        "jamendo" -> SongType.JAMENDO
        "joox" -> SongType.JOOX
        "cloud" -> SongType.CLOUD
        "local" -> SongType.LOCAL
        else -> null
    }

fun SongType.Companion.fromCanonicalSource(source: String): SongType =
    fromCanonicalSourceOrNull(source) ?: SongType.KG

fun CollectedPlaylistType.toCanonicalSource(): String =
    when (this) {
        CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> "wy"
        CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG -> "kg"
        CollectedPlaylistType.LOCAL -> "local"
        else -> name.lowercase(java.util.Locale.ROOT)
    }

fun CollectedPlaylistType.Companion.fromCanonicalSource(source: String): CollectedPlaylistType =
    when (source.trim().lowercase()) {
        "wy" -> CollectedPlaylistType.WY
        "local" -> CollectedPlaylistType.LOCAL
        else -> CollectedPlaylistType.entries.firstOrNull { it.name.equals(source.trim(), ignoreCase = true) } ?: CollectedPlaylistType.KG
    }

fun SongInfo.toCanonicalSong(): CanonicalSong =
    CanonicalSong(
        id = id,
        source = type.toCanonicalSource(),
        urlParam = id,
        name = name,
        singer = artist,
        album = album.orEmpty(),
        cover = coverUrl,
        duration = duration ?: 0,
        playable = playable,
        durationMs = durationMs,
        localSyncId = localSyncId,
        musicServiceExtra = when (type) {
            SongType.KGL -> musicServiceExtra?.kglPlaybackFields()
            SongType.QQ -> musicServiceExtra?.qqPlaybackFields()
            SongType.MIGU -> musicServiceExtra?.miguPlaybackFields()
            SongType.KG, SongType.WY -> musicServiceExtra?.personalCloudPlaybackFields()
            else -> null
        },
        kgMixSongId = kgMixSongId?.takeIf { type == SongType.KG },
        artists = artists?.filter { it.key.source == type }?.distinctBy { it.key },
    )

fun CanonicalSong.toSongInfo(): SongInfo =
    SongInfo(
        id = id,
        type = SongType.fromCanonicalSource(source),
        name = name,
        artist = singer,
        coverUrl = cover,
        album = album,
        duration = duration,
        playable = if (source == "local" && cn.partialy.pm.sync.LocalSyncTrackStore.isSyncId(id)) false else playable ?: true,
        durationMs = durationMs,
        localSyncId = localSyncId,
        musicServiceExtra = when (source.trim().lowercase()) {
            "kg-lite" -> musicServiceExtra?.kglPlaybackFields()
            "qq" -> musicServiceExtra?.qqPlaybackFields()
            "migu" -> musicServiceExtra?.miguPlaybackFields()
            "kg", "wy" -> musicServiceExtra?.personalCloudPlaybackFields()
            else -> null
        },
        kgMixSongId = kgMixSongId?.takeIf { source == "kg" },
        artists = artists?.filter { it.key.source == SongType.fromCanonicalSource(source) }?.distinctBy { it.key },
    )

internal val kglPlaybackFieldNames = setOf("album_id", "album_audio_id")
private val kglPlaybackFieldValue = Regex("[a-zA-Z0-9_-]{1,64}")

internal fun Map<String, String>.kglPlaybackFields(): Map<String, String>? =
    entries.mapNotNull { (key, rawValue) ->
        if (key !in kglPlaybackFieldNames) return@mapNotNull null
        val cleaned = rawValue.trim()
        if (cleaned.isEmpty() || !kglPlaybackFieldValue.matches(cleaned)) return@mapNotNull null
        key to cleaned
    }.toMap().takeIf { it.isNotEmpty() }

internal val miguPlaybackFieldNames = setOf("content_id", "resource_type", "format_type", "copyright_id", "song_id", "album_id")
private val miguPlaybackFieldValue = Regex("[a-zA-Z0-9_-]{1,191}")

internal fun Map<String, String>.miguPlaybackFields(): Map<String, String>? =
    filter { (key, value) -> key in miguPlaybackFieldNames && miguPlaybackFieldValue.matches(value) }
        .takeIf { it.isNotEmpty() }

fun CollectedPlaylist.toCanonicalPlaylist(): CanonicalPlaylist =
    CanonicalPlaylist(
        id = id,
        source = type.toCanonicalSource(),
        name = name,
        desc = intro,
        cover = cover,
        song_count = count,
        coverResource = coverResource, coverPreset = coverPreset,
        coverResourcePresent = coverResourcePresent, coverPresetPresent = coverPresetPresent,
        favoritedAt = favoritedAt,
    )

fun CanonicalPlaylist.toCollectedPlaylist(): CollectedPlaylist =
    CollectedPlaylist(
        type = CollectedPlaylistType.fromCanonicalSource(source),
        id = id,
        name = name,
        intro = desc,
        cover = cover,
        count = song_count,
        coverResource = coverResource, coverPreset = coverPreset,
        coverResourcePresent = coverResourcePresent, coverPresetPresent = coverPresetPresent,
        favoritedAt = favoritedAt,
    )
