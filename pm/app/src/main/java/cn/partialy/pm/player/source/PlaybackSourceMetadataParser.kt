package cn.partialy.pm.player.source

import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioItem
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.SearchSongInfo
import java.util.Locale

sealed interface MetadataParseResult<out T> {
    data class Success<T>(val value: T) : MetadataParseResult<T>
    data class IdentityMismatch(val reason: String) : MetadataParseResult<Nothing>
    data class EmptyOrInvalid(val reason: String) : MetadataParseResult<Nothing>
}

class PlaybackSourceMetadataParser(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
) {
    fun parseKrmAudio(
        response: KgKrmAudioResponse,
        requestedMixSongId: String,
        expectedHash: String,
    ): MetadataParseResult<TrackMatchMetadata> {
        if (response.status != 1 || response.errorCode != 0) {
            return MetadataParseResult.EmptyOrInvalid("krm_status_invalid:${response.status}/${response.errorCode}")
        }
        val expectedId = requestedMixSongId.trim()
        val normalizedExpectedHash = normalizeHex32(expectedHash)
            ?: return MetadataParseResult.IdentityMismatch("expected_hash_invalid")

        val items = response.data.orEmpty()
        if (items.isEmpty()) {
            return MetadataParseResult.EmptyOrInvalid("krm_empty_data")
        }

        val matchingItems = items.filter { item ->
            item.itemStatus == 1 &&
                item.base?.albumAudioId?.trim() == expectedId
        }
        if (matchingItems.isEmpty()) {
            return MetadataParseResult.IdentityMismatch("krm_mixsongid_mismatch")
        }

        val verifiedMatches = matchingItems.mapNotNull { item ->
            val hashes = extractVerifiedHashes(item)
            if (hashes.isEmpty()) {
                null
            } else {
                item to hashes
            }
        }
        if (verifiedMatches.isEmpty()) {
            return MetadataParseResult.IdentityMismatch("krm_no_verifiable_hash")
        }

        val exactMatches = verifiedMatches.filter { (_, hashes) -> normalizedExpectedHash in hashes }
        if (exactMatches.size != 1) {
            return MetadataParseResult.IdentityMismatch(
                if (exactMatches.isEmpty()) "krm_hash_mismatch" else "krm_ambiguous_records",
            )
        }

        val (item, verifiedHashes) = exactMatches.first()
        val base = item.base ?: return MetadataParseResult.EmptyOrInvalid("krm_missing_base")
        val extra = item.extra

        val rawTitle = base.songname?.trim()?.takeIf { it.isNotEmpty() }
            ?: extra?.oriAudioName?.trim()?.takeIf { it.isNotEmpty() }
            ?: return MetadataParseResult.EmptyOrInvalid("krm_missing_title")

        val primaryTitle = extra?.oriAudioName?.trim()?.takeIf { it.isNotEmpty() }
            ?: normalizer.normalizeTitle(rawTitle).baseTitle.takeIf { it.isNotEmpty() }
            ?: rawTitle

        val titleAliases = LinkedHashSet<String>()
        extra?.translatedName?.trim()?.takeIf { it.isNotEmpty() && it != primaryTitle }?.let {
            titleAliases.add(it)
        }

        val suffix = extra?.suffixAudioName?.trim()?.takeIf { it.isNotEmpty() }
        val featuredArtists = LinkedHashSet<String>()
        featuredArtists.addAll(normalizer.extractFeaturedArtistsFromSuffix(suffix))
        featuredArtists.addAll(normalizer.normalizeTitle(rawTitle).featuredArtists)

        val artists = buildMatchArtists(
            structured = item.authors.orEmpty().mapNotNull { author ->
                val b = author.base ?: return@mapNotNull null
                val name = b.authorName?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val id = b.authorId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
                MatchArtist(name = name, sourceArtistId = id)
            },
            fallbackArtistString = base.authorName,
        )

        val durationMs = item.audioInfo?.timelength?.takeIf { it > 0L }
        val durationSec = durationMs?.let { ((it + 500L) / 1000L).toInt().coerceAtLeast(1) }

        val versionTokens = LinkedHashSet<VersionToken>()
        versionTokens.addAll(normalizer.detectVersionTokens(rawTitle))
        if (suffix != null) versionTokens.addAll(normalizer.detectVersionTokens(suffix))
        val partTokens = LinkedHashSet<String>()
        partTokens.addAll(normalizer.extractPartTokens(rawTitle))
        if (suffix != null) partTokens.addAll(normalizer.extractPartTokens(suffix))

        return MetadataParseResult.Success(
            TrackMatchMetadata(
                primaryTitle = primaryTitle,
                rawTitle = rawTitle,
                titleAliases = titleAliases,
                suffix = suffix,
                artists = artists,
                featuredArtists = featuredArtists,
                versionTokens = versionTokens,
                partNumberTokens = partTokens,
                album = base.albumName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: item.albumInfo?.albumName?.trim()?.takeIf { it.isNotEmpty() },
                durationMs = durationMs,
                durationSec = durationSec,
                kgMixSongId = expectedId,
                verifiedHashes = verifiedHashes,
                provenance = MatchMetadataSource.KG_KRM,
                identityVerified = true,
            ),
        )
    }

    fun parseSearchExactHash(
        items: List<SearchSongInfo>,
        expectedHash: String,
    ): MetadataParseResult<TrackMatchMetadata> {
        val normalizedExpectedHash = normalizeHex32(expectedHash)
            ?: return MetadataParseResult.IdentityMismatch("expected_hash_invalid")

        if (items.isEmpty()) {
            return MetadataParseResult.EmptyOrInvalid("search_empty_lists")
        }

        val matched = items.mapNotNull { item ->
            val hashes = extractVerifiedHashes(item)
            if (normalizedExpectedHash in hashes) item to hashes else null
        }
        if (matched.isEmpty()) {
            return MetadataParseResult.IdentityMismatch("search_exact_hash_not_found")
        }

        if (matched.size > 1) {
            val distinctVersions = matched.map { (item, _) ->
                val core = normalizer.normalizeText(item.oriSongName?.takeIf { it.isNotBlank() } ?: item.songName)
                "$core|${item.duration}"
            }.toSet()
            if (distinctVersions.size > 1) {
                return MetadataParseResult.IdentityMismatch("search_exact_hash_ambiguous")
            }
        }

        val (item, verifiedHashes) = matched.first()
        val rawTitle = item.displayTitle().trim().ifBlank { item.songName.trim() }
        if (rawTitle.isEmpty()) {
            return MetadataParseResult.EmptyOrInvalid("search_missing_title")
        }

        val primaryTitle = item.oriSongName?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.songName.trim().takeIf { it.isNotEmpty() }
            ?: rawTitle

        val suffix = listOfNotNull(
            item.suffix?.trim()?.takeIf { it.isNotEmpty() },
            item.oriOtherName?.trim()?.takeIf { it.isNotEmpty() },
            item.songnameSuffix?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" ").trim().takeIf { it.isNotEmpty() }

        val featuredArtists = LinkedHashSet<String>()
        featuredArtists.addAll(normalizer.extractFeaturedArtistsFromSuffix(item.oriOtherName))
        featuredArtists.addAll(normalizer.extractFeaturedArtistsFromSuffix(item.suffix))
        featuredArtists.addAll(normalizer.normalizeTitle(rawTitle).featuredArtists)

        val artists = buildMatchArtists(
            structured = item.singers.orEmpty().mapNotNull { singer ->
                val name = singer.name.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val id = singer.id?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
                MatchArtist(name = name, sourceArtistId = id)
            },
            fallbackArtistString = item.singerName,
        )

        val durationSec = item.duration.takeIf { it > 0 }
        val durationMs = durationSec?.toLong()?.times(1000L)

        val versionTokens = LinkedHashSet<VersionToken>()
        versionTokens.addAll(normalizer.detectVersionTokens(rawTitle))
        if (suffix != null) versionTokens.addAll(normalizer.detectVersionTokens(suffix))
        val partTokens = LinkedHashSet<String>()
        partTokens.addAll(normalizer.extractPartTokens(rawTitle))
        if (suffix != null) partTokens.addAll(normalizer.extractPartTokens(suffix))

        return MetadataParseResult.Success(
            TrackMatchMetadata(
                primaryTitle = primaryTitle,
                rawTitle = rawTitle,
                titleAliases = emptySet(),
                suffix = suffix,
                artists = artists,
                featuredArtists = featuredArtists,
                versionTokens = versionTokens,
                partNumberTokens = partTokens,
                album = item.albumName?.trim()?.takeIf { it.isNotEmpty() },
                durationMs = durationMs,
                durationSec = durationSec,
                kgMixSongId = item.mixSongId?.trim()?.takeIf { it.isNotEmpty() },
                verifiedHashes = verifiedHashes,
                provenance = MatchMetadataSource.KG_SEARCH_EXACT_HASH,
                identityVerified = true,
            ),
        )
    }

    fun parseArtistAliases(
        response: KgArtistDetailResponse,
        requestedAuthorId: String,
        expectedAuthorName: String?,
    ): MetadataParseResult<ArtistAliasResult> {
        if (response.status != 1 || response.errorCode != 0) {
            return MetadataParseResult.EmptyOrInvalid("artist_status_invalid:${response.status}/${response.errorCode}")
        }
        val data = response.data ?: return MetadataParseResult.EmptyOrInvalid("artist_missing_data")
        val actualId = data.authorId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return MetadataParseResult.IdentityMismatch("artist_missing_id")
        if (actualId != requestedAuthorId.trim()) {
            return MetadataParseResult.IdentityMismatch("artist_id_mismatch")
        }
        val actualName = data.authorName?.trim()?.takeIf { it.isNotEmpty() }
            ?: return MetadataParseResult.IdentityMismatch("artist_missing_name")

        if (!expectedAuthorName.isNullOrBlank()) {
            val expectedNorm = normalizer.normalizeText(expectedAuthorName)
            val actualNorm = normalizer.normalizeText(actualName)
            if (normalizer.compactKey(expectedNorm) != normalizer.compactKey(actualNorm)) {
                return MetadataParseResult.IdentityMismatch("artist_name_mismatch")
            }
        }

        val basicSection = data.longIntro.orEmpty()
            .firstOrNull { it.title?.trim() == "基本资料" }
            ?.content
            .orEmpty()

        val aliases = LinkedHashSet<String>()
        val evidence = LinkedHashMap<String, String>()
        if (basicSection.isNotBlank()) {
            val lines = basicSection.split('\n', '\r')
            for (rawLine in lines) {
                if (aliases.size >= MAX_ALIASES_PER_ARTIST) break
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val sepIdx = line.indexOfFirst { it == '：' || it == ':' }
                if (sepIdx <= 0) continue
                val key = line.substring(0, sepIdx).trim()
                val rawValue = line.substring(sepIdx + 1).trim()
                if (key !in ALLOWED_ALIAS_FIELDS) continue
                val candidates = splitAliasValues(rawValue)
                for (candidate in candidates) {
                    if (aliases.size >= MAX_ALIASES_PER_ARTIST) break
                    if (!isValidAliasToken(candidate)) continue
                    val norm = normalizer.normalizeText(candidate)
                    if (norm == normalizer.normalizeText(actualName)) continue
                    if (aliases.add(candidate)) {
                        evidence[norm] = "$key：$candidate"
                    }
                }
            }
        }

        return MetadataParseResult.Success(
            ArtistAliasResult(
                authorId = actualId,
                authorName = actualName,
                aliases = aliases,
                evidence = evidence,
            ),
        )
    }

    private fun buildMatchArtists(
        structured: List<MatchArtist>,
        fallbackArtistString: String?,
    ): List<MatchArtist> {
        if (structured.isNotEmpty()) {
            val seen = LinkedHashSet<String>()
            val deduped = ArrayList<MatchArtist>(structured.size)
            for (artist in structured) {
                val key = normalizer.compactKey(normalizer.normalizeText(artist.name))
                if (key.isNotEmpty() && seen.add(key)) {
                    deduped.add(artist)
                }
            }
            if (deduped.isNotEmpty()) return deduped
        }
        val raw = fallbackArtistString?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        return normalizer.normalizeArtists(raw).map { MatchArtist(name = it) }
    }

    private fun extractVerifiedHashes(item: KgKrmAudioItem): Set<String> {
        val info = item.audioInfo ?: return emptySet()
        return listOf(info.hash, info.hash320, info.hashFlac, info.hashHigh, info.hashSuper)
            .mapNotNull(::normalizeHex32)
            .toSet()
    }

    private fun extractVerifiedHashes(item: SearchSongInfo): Set<String> =
        listOf(item.fileHash, item.hqFileHash, item.sqFileHash, item.resFileHash, item.superFileHash)
            .mapNotNull(::normalizeHex32)
            .toSet()

    private fun splitAliasValues(rawValue: String): List<String> =
        rawValue.split('/', '、', ',', '，', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun isValidAliasToken(value: String): Boolean {
        if (value.isBlank() || value.length > MAX_ALIAS_LENGTH) return false
        if (value.contains("http://", ignoreCase = true) || value.contains("https://", ignoreCase = true)) return false
        if (value.any { it.isISOControl() }) return false
        return true
    }

    companion object {
        private const val MAX_ALIAS_LENGTH = 40
        private const val MAX_ALIASES_PER_ARTIST = 8
        private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")
        private val ALLOWED_ALIAS_FIELDS = setOf(
            "外文名",
            "英文名",
            "韩文名",
            "日文名",
            "艺名",
            "别名",
            "中文名",
        )

        fun normalizeHex32(raw: String?): String? {
            val cleaned = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return cleaned.takeIf { HEX32_REGEX.matches(it) }
        }
    }
}
