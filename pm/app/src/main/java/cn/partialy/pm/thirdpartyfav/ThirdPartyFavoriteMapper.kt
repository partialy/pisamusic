package cn.partialy.pm.thirdpartyfav

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.musicservice.ThirdPartyFavoriteTrackDto
import cn.partialy.pm.network.qq.buildQqAlbumCoverUrl
import cn.partialy.pm.network.qq.isValidQqMediaMid
import cn.partialy.pm.network.qq.qqPlaybackFields
import cn.partialy.pm.utils.SongCoverUrl
import com.google.gson.JsonObject
import java.security.MessageDigest

internal data class IndexedFavoriteSong(
    val song: SongInfo,
    val sortOrder: Int,
    val fingerprint: String,
)

internal data class ThirdPartyFavoriteDiffPlan(
    val removedIds: Set<String>,
    val upsertedItems: List<IndexedFavoriteSong>,
    val addedCount: Int,
    val removedCount: Int,
    val updatedCount: Int,
    val totalCount: Int,
    val listHash: String,
) {
    val changed: Boolean
        get() = addedCount > 0 || removedCount > 0 || updatedCount > 0
}

/** 三方红心收藏纯函数映射、指纹与增量对比工具。 */
internal object ThirdPartyFavoriteMapper {
    const val REFRESH_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L

    private val audioExtensionRegex = Regex("\\.(mp3|flac|m4a|wav|ogg|ape)$", RegexOption.IGNORE_CASE)

    fun shouldAutoRefresh(
        lastRefreshedAt: Long,
        nowMs: Long,
        intervalMs: Long = REFRESH_INTERVAL_MS,
    ): Boolean = lastRefreshedAt <= 0L || (nowMs - lastRefreshedAt) >= intervalMs

    fun toSongInfo(
        source: ThirdPartyFavoriteSource,
        dto: ThirdPartyFavoriteTrackDto,
    ): SongInfo? {
        val songId = dto.id?.trim().orEmpty()
        if (songId.isEmpty()) return null

        val rawName = dto.name?.trim().orEmpty()
        val rawSinger = dto.singer?.trim().orEmpty()
        val (title, artist) = normalizeTitleAndArtist(source, rawName, rawSinger)
        val album = dto.album?.trim()?.takeIf { it.isNotEmpty() }

        val durationMs = dto.duration?.takeIf { it > 0L }
        val durationSec = durationMs?.let { (it / 1000L).toInt().coerceAtLeast(1) }

        val playback = dto.playback
        val kgMixSongId = if (source == ThirdPartyFavoriteSource.KG) {
            playback?.positiveLongString("album_audio_id")
        } else {
            null
        }

        val qqExtra = if (source == ThirdPartyFavoriteSource.QQ) {
            buildQqExtra(songId, playback)
        } else {
            null
        }

        val rawCover = normalizeRemoteCover(dto.cover)
        val coverUrl = if (rawCover.isNotBlank()) {
            rawCover
        } else if (source == ThirdPartyFavoriteSource.QQ) {
            val albumMid = qqExtra?.get("album_mid")?.takeIf(::isValidQqMediaMid)
            buildQqAlbumCoverUrl(albumMid, 300)
        } else {
            ""
        }

        return SongInfo(
            id = songId,
            type = source.songType,
            name = title.ifBlank { songId },
            artist = artist,
            coverUrl = coverUrl,
            album = album,
            lyric = null,
            duration = durationSec,
            playable = true,
            durationMs = durationMs,
            musicServiceExtra = qqExtra,
            kgMixSongId = kgMixSongId,
        )
    }

    private fun normalizeTitleAndArtist(
        source: ThirdPartyFavoriteSource,
        rawName: String,
        rawSinger: String,
    ): Pair<String, String> {
        if (source != ThirdPartyFavoriteSource.KG) {
            return rawName to rawSinger
        }
        val stripped = rawName.replace(audioExtensionRegex, "").trim()
        if (rawSinger.isNotEmpty()) {
            val cleanedTitle = if (stripped.contains(" - ")) {
                stripped.substringAfter(" - ").trim().ifEmpty { stripped }
            } else {
                stripped
            }
            return cleanedTitle to rawSinger
        }
        val parts = stripped.split(" - ", limit = 2)
        return if (parts.size == 2) {
            val parsedArtist = parts[0].trim()
            val parsedTitle = parts[1].trim()
            parsedTitle.ifEmpty { stripped } to parsedArtist
        } else {
            stripped to ""
        }
    }

    private fun buildQqExtra(songId: String, playback: JsonObject?): Map<String, String>? {
        val raw = LinkedHashMap<String, String>(5)
        playback?.scalar("mid")?.takeIf { it.isNotEmpty() }?.let { raw["songmid"] = it }
        playback?.scalar("song_id")?.takeIf { it.isNotEmpty() }?.let { raw["song_id"] = it }
        playback?.scalar("media_mid")?.takeIf { it.isNotEmpty() }?.let { raw["media_mid"] = it }
        playback?.scalar("song_type")?.takeIf { it.isNotEmpty() }?.let { raw["song_type"] = it }
        playback?.scalar("album_mid")?.takeIf { it.isNotEmpty() }?.let { raw["album_mid"] = it }
        if (!raw.containsKey("songmid") && isValidQqMediaMid(songId)) {
            raw["songmid"] = songId
        }
        return raw.qqPlaybackFields()
    }

    private fun normalizeRemoteCover(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        return SongCoverUrl.getRawRemoteCover(withScheme)
    }

    fun songContentFingerprint(song: SongInfo, sortOrder: Int): String {
        val extra = song.musicServiceExtra
            ?.entries
            ?.sortedBy { it.key }
            ?.joinToString("&") { "${it.key}=${it.value}" }
            .orEmpty()
        val payload = buildString {
            append(song.id).append('|')
            append(song.name).append('|')
            append(song.artist).append('|')
            append(song.album.orEmpty()).append('|')
            append(song.coverUrl).append('|')
            append(song.duration?.toString().orEmpty()).append('|')
            append(song.durationMs?.toString().orEmpty()).append('|')
            append(song.kgMixSongId.orEmpty()).append('|')
            append(extra).append('|')
            append(sortOrder)
        }
        return sha256(payload)
    }

    fun listHash(songs: List<SongInfo>): String {
        val sb = StringBuilder(songs.size * 72)
        songs.forEachIndexed { index, song ->
            sb.append(song.id)
                .append(':')
                .append(songContentFingerprint(song, index))
                .append('\n')
        }
        return sha256(sb.toString())
    }

    fun computeDiff(
        oldSongs: List<SongInfo>,
        newSongs: List<SongInfo>,
    ): ThirdPartyFavoriteDiffPlan {
        val oldFingerprints = LinkedHashMap<String, String>(oldSongs.size)
        oldSongs.forEachIndexed { index, song ->
            oldFingerprints[song.id] = songContentFingerprint(song, index)
        }

        val newIds = HashSet<String>(newSongs.size)
        val upserted = ArrayList<IndexedFavoriteSong>()
        var added = 0
        var updated = 0

        newSongs.forEachIndexed { index, song ->
            newIds.add(song.id)
            val newFp = songContentFingerprint(song, index)
            val oldFp = oldFingerprints[song.id]
            when {
                oldFp == null -> {
                    added++
                    upserted.add(IndexedFavoriteSong(song, index, newFp))
                }
                oldFp != newFp -> {
                    updated++
                    upserted.add(IndexedFavoriteSong(song, index, newFp))
                }
            }
        }

        val removedIds = LinkedHashSet<String>()
        for (oldId in oldFingerprints.keys) {
            if (oldId !in newIds) {
                removedIds.add(oldId)
            }
        }

        return ThirdPartyFavoriteDiffPlan(
            removedIds = removedIds,
            upsertedItems = upserted,
            addedCount = added,
            removedCount = removedIds.size,
            updatedCount = updated,
            totalCount = newSongs.size,
            listHash = listHash(newSongs),
        )
    }

    private fun JsonObject.scalar(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

    private fun JsonObject.positiveLongString(key: String): String? {
        val primitive = get(key)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
        val parsed = runCatching { primitive.asLong }.getOrNull() ?: return null
        return parsed.takeIf { it > 0L }?.toString()
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val hex = (b.toInt() and 0xff).toString(16)
                if (hex.length == 1) append('0')
                append(hex)
            }
        }
    }
}
