package cn.partialy.pm.player.source

import cn.partialy.pm.model.BootstrapPlaybackSourceFallback
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import java.security.MessageDigest
import java.util.Locale

enum class PlaybackSourceFallbackMode(val wireValue: String) {
    PREFER("prefer"),
    FAILURE("failure");

    companion object {
        fun fromWire(value: String?): PlaybackSourceFallbackMode? = when (value?.trim()?.lowercase(Locale.ROOT)) {
            "prefer" -> PREFER
            "failure" -> FAILURE
            else -> null
        }
    }
}

data class PlaybackSourceFallbackRuleSnapshot(
    val origin: SongType,
    val enabled: Boolean,
    val mode: PlaybackSourceFallbackMode,
    val sources: List<SongType>,
    val minMatchScore: Double,
    val maxDurationDiffSec: Int,
    val searchLimit: Int,
    val matchCacheTtlSec: Int,
    val negativeCacheTtlSec: Int,
) {
    fun buildOrder(): List<SongType> {
        if (!enabled) return listOf(origin)
        val raw = when (mode) {
            PlaybackSourceFallbackMode.PREFER -> sources + origin
            PlaybackSourceFallbackMode.FAILURE -> listOf(origin) + sources
        }
        return raw.distinct()
    }

    fun matchParamsFingerprint(): String {
        val raw = listOf(
            origin.toCanonicalSource(),
            minMatchScore.toString(),
            maxDurationDiffSec.toString(),
            searchLimit.toString(),
        ).joinToString("|")
        return sha256Hex(raw)
    }

    fun policyFingerprint(): String {
        val raw = listOf(
            origin.toCanonicalSource(),
            enabled.toString(),
            mode.wireValue,
            sources.joinToString(",") { it.toCanonicalSource() },
            minMatchScore.toString(),
            maxDurationDiffSec.toString(),
            searchLimit.toString(),
            matchCacheTtlSec.toString(),
            negativeCacheTtlSec.toString(),
        ).joinToString("|")
        return sha256Hex(raw)
    }
}

data class PlaybackSourcePolicySnapshot(
    val schemaVersion: Int,
    val revision: Int,
    val rules: Map<SongType, PlaybackSourceFallbackRuleSnapshot>,
) {
    fun ruleFor(origin: SongType): PlaybackSourceFallbackRuleSnapshot? = rules[origin]

    fun isEnabledFor(origin: SongType): Boolean = rules[origin]?.enabled == true

    fun buildOrder(origin: SongType): List<SongType> =
        rules[origin]?.buildOrder() ?: listOf(origin)

    fun matchParamsFingerprint(origin: SongType): String =
        rules[origin]?.matchParamsFingerprint() ?: "disabled"

    fun policyFingerprint(origin: SongType): String =
        rules[origin]?.policyFingerprint() ?: "disabled"

    companion object {
        private const val SUPPORTED_SCHEMA_VERSION = 1
        private val ALLOWED_CANDIDATE_KEYS = mapOf(
            "kg-lite" to SongType.KGL,
            "kw" to SongType.KW,
            "wy" to SongType.WY,
            "qq" to SongType.QQ,
        )

        val DISABLED = PlaybackSourcePolicySnapshot(
            schemaVersion = SUPPORTED_SCHEMA_VERSION,
            revision = 0,
            rules = emptyMap(),
        )

        fun fromDto(dto: BootstrapPlaybackSourceFallback?): PlaybackSourcePolicySnapshot {
            if (dto == null || dto.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
                return DISABLED
            }
            val revision = dto.revision?.takeIf { it > 0 } ?: 1
            val rawKgRule = dto.rules?.get("kg") ?: return DISABLED
            val parsedKg = parseKgRule(rawKgRule) ?: return PlaybackSourcePolicySnapshot(
                schemaVersion = SUPPORTED_SCHEMA_VERSION,
                revision = revision,
                rules = emptyMap(),
            )
            return PlaybackSourcePolicySnapshot(
                schemaVersion = SUPPORTED_SCHEMA_VERSION,
                revision = revision,
                rules = mapOf(SongType.KG to parsedKg),
            )
        }

        private fun parseKgRule(raw: cn.partialy.pm.model.BootstrapPlaybackSourceFallbackRule): PlaybackSourceFallbackRuleSnapshot? {
            val enabled = raw.enabled ?: return null
            val mode = PlaybackSourceFallbackMode.fromWire(raw.mode) ?: return null
            val rawSources = raw.sourcesWithKgLite ?: raw.sources ?: return null
            val candidates = ArrayList<SongType>(rawSources.size)
            val seen = HashSet<SongType>()
            for (item in rawSources) {
                val key = item.trim().lowercase(Locale.ROOT)
                if (key == "kg") return null
                val mapped = ALLOWED_CANDIDATE_KEYS[key] ?: return null
                if (!seen.add(mapped)) return null
                candidates.add(mapped)
            }
            if (enabled && candidates.isEmpty()) return null
            val score = raw.minMatchScore ?: return null
            if (!score.isFinite() || score < 0.70 || score > 1.00) return null
            val maxDiff = raw.maxDurationDiffSec ?: return null
            if (maxDiff !in 0..15) return null
            val searchLimit = raw.searchLimit ?: return null
            if (searchLimit !in 1..20) return null
            val matchTtl = raw.matchCacheTtlSec ?: return null
            if (matchTtl !in 60..604800) return null
            val negTtl = raw.negativeCacheTtlSec ?: return null
            if (negTtl !in 0..3600) return null

            return PlaybackSourceFallbackRuleSnapshot(
                origin = SongType.KG,
                enabled = enabled,
                mode = mode,
                sources = candidates,
                minMatchScore = Math.round(score * 10000.0) / 10000.0,
                maxDurationDiffSec = maxDiff,
                searchLimit = searchLimit,
                matchCacheTtlSec = matchTtl,
                negativeCacheTtlSec = negTtl,
            )
        }
    }
}

internal fun sha256Hex(raw: String): String = MessageDigest
    .getInstance("SHA-256")
    .digest(raw.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
