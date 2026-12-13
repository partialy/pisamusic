package cn.partialy.pm.model

import java.text.Normalizer
import java.util.Locale

val SongType.supportsArtistProfile: Boolean
    get() = this == SongType.KG || this == SongType.WY || this == SongType.QQ

internal val SongType.artistLookupSource: SongType
    get() = if (this == SongType.KGL) SongType.KG else this

data class ArtistKey(val source: SongType, val artistId: String) {
    init {
        require(source.supportsArtistProfile)
        require(isValidId(source, artistId))
    }
    companion object {
        fun isValidId(source: SongType, id: String): Boolean = when (source) {
            SongType.KG, SongType.WY -> id.matches(Regex("[1-9][0-9]{0,19}"))
            SongType.QQ -> id.matches(Regex("[A-Za-z0-9]{10,32}")) && id.any(Char::isLetter)
            else -> false
        }
        fun create(source: SongType, id: String?): ArtistKey? =
            id?.trim()?.takeIf { isValidId(source, it) }?.let { ArtistKey(source, it) }
    }
}

data class ArtistRef(val key: ArtistKey, val name: String, val avatarUrl: String? = null) {
    companion object {
        fun create(source: SongType, id: String?, name: String?, avatar: String? = null): ArtistRef? {
            val key = ArtistKey.create(source, id) ?: return null
            val title = name?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return ArtistRef(key, title, avatar?.takeIf(String::isNotBlank))
        }
    }
}

fun normalizeArtistName(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFKC).trim()
        .replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

data class ArtistStats(
    val songCount: Long? = null,
    val albumCount: Long? = null,
    val fanCount: Long? = null,
)

data class ArtistSummary(
    val ref: ArtistRef,
    val aliases: List<String> = emptyList(),
    val stats: ArtistStats = ArtistStats(),
    val heat: Long? = null,
)

enum class ArtistRole(val title: String, val qqPath: String) {
    SING("演唱", "song"), COMPOSER("作曲", "composer"), LYRICIST("作词", "lyricist"),
    ARRANGER("编曲", "arranger"), PRODUCER("制作", "producer"), MUSICIAN("音乐人", "musician"),
}

enum class ArtistSongSort { HOT, LATEST }

data class ArtistCapabilities(
    val roles: Set<ArtistRole> = setOf(ArtistRole.SING),
    val honours: Boolean = false,
    val similar: Boolean = false,
)

data class ArtistDetail(
    val summary: ArtistSummary,
    val coverUrl: String? = null,
    val birthday: String? = null,
    val region: String? = null,
    val intro: String? = null,
    val sections: List<ArtistBiographySection> = emptyList(),
    val capabilities: ArtistCapabilities = ArtistCapabilities(),
)

data class ArtistBiographySection(val title: String?, val text: String)
data class ArtistAttribute(val label: String, val value: String)
data class ArtistBiography(
    val summary: String? = null,
    val attributes: List<ArtistAttribute> = emptyList(),
    val sections: List<ArtistBiographySection> = emptyList(),
    val honours: List<String> = emptyList(),
    val similarArtists: List<ArtistSummary> = emptyList(),
)

data class ArtistAlbumKey(val source: SongType, val albumId: String) {
    init {
        require(source.supportsArtistProfile && albumId.matches(Regex("[A-Za-z0-9_-]{1,64}")) && albumId != "0")
    }
}

data class ArtistAlbum(
    val key: ArtistAlbumKey,
    val title: String,
    val coverUrl: String? = null,
    val releaseDate: String? = null,
    val trackCount: Long? = null,
    val artists: List<ArtistRef> = emptyList(),
)

data class ArtistAlbumDetail(val album: ArtistAlbum, val description: String? = null)

data class ArtistPage<T>(
    val items: List<T>,
    val total: Long?,
    val hasMore: Boolean,
    val nextKey: String?,
) {
    init { require(!hasMore || !nextKey.isNullOrBlank()) }
}

data class FavoriteArtist(val ref: ArtistRef, val createdAt: Long, val updatedAt: Long)
