package cn.partialy.pm.player.source

import cn.partialy.pm.model.BootstrapPlaybackSourceFallback
import cn.partialy.pm.model.BootstrapPlaybackSourceFallbackRule
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourcePolicyTest {

    private fun validRule(
        enabled: Boolean = true,
        mode: String = "prefer",
        sources: List<String> = listOf("kw", "wy", "qq"),
        minMatchScore: Double = 0.85,
        maxDurationDiffSec: Int = 5,
        searchLimit: Int = 10,
        matchCacheTtlSec: Int = 604800,
        negativeCacheTtlSec: Int = 600,
    ) = BootstrapPlaybackSourceFallbackRule(
        enabled = enabled,
        mode = mode,
        sources = sources,
        minMatchScore = minMatchScore,
        maxDurationDiffSec = maxDurationDiffSec,
        searchLimit = searchLimit,
        matchCacheTtlSec = matchCacheTtlSec,
        negativeCacheTtlSec = negativeCacheTtlSec,
    )

    @Test
    fun `missing or unknown schema returns disabled policy`() {
        assertEquals(PlaybackSourcePolicySnapshot.DISABLED, PlaybackSourcePolicySnapshot.fromDto(null))

        val unknownSchema = BootstrapPlaybackSourceFallback(
            schemaVersion = 99,
            revision = 3,
            rules = mapOf("kg" to validRule()),
        )
        val snapshot = PlaybackSourcePolicySnapshot.fromDto(unknownSchema)
        assertFalse(snapshot.isEnabledFor(SongType.KG))
        assertEquals(listOf(SongType.KG), snapshot.buildOrder(SongType.KG))
    }

    @Test
    fun `prefer and failure modes produce expected source order`() {
        val preferDto = BootstrapPlaybackSourceFallback(
            schemaVersion = 1,
            revision = 2,
            rules = mapOf("kg" to validRule(enabled = true, mode = "prefer", sources = listOf("wy", "kw"))),
        )
        val prefer = PlaybackSourcePolicySnapshot.fromDto(preferDto)
        assertTrue(prefer.isEnabledFor(SongType.KG))
        assertEquals(listOf(SongType.WY, SongType.KW, SongType.KG), prefer.buildOrder(SongType.KG))

        val failureDto = BootstrapPlaybackSourceFallback(
            schemaVersion = 1,
            revision = 2,
            rules = mapOf("kg" to validRule(enabled = true, mode = "failure", sources = listOf("kw", "qq"))),
        )
        val failure = PlaybackSourcePolicySnapshot.fromDto(failureDto)
        assertEquals(listOf(SongType.KG, SongType.KW, SongType.QQ), failure.buildOrder(SongType.KG))
    }

    @Test
    fun `extended order tries KL first and returns to KG last`() {
        val rule = validRule().copy(sourcesWithKgLite = listOf("kg-lite", "kw", "wy", "qq"))
        val policy = PlaybackSourcePolicySnapshot.fromDto(BootstrapPlaybackSourceFallback(1, 2, mapOf("kg" to rule)))
        assertEquals(listOf(SongType.KGL, SongType.KW, SongType.WY, SongType.QQ, SongType.KG), policy.buildOrder(SongType.KG))
    }

    @Test
    fun `invalid rules are rejected safely without crashing`() {
        val invalidCases = listOf(
            validRule(mode = "off"),
            validRule(sources = listOf("kw", "kg")),
            validRule(sources = listOf("kw", "kw")),
            validRule(sources = listOf("soda")),
            validRule(enabled = true, sources = emptyList()),
            validRule(minMatchScore = 0.65),
            validRule(minMatchScore = Double.NaN),
            validRule(maxDurationDiffSec = 20),
            validRule(searchLimit = 0),
            validRule(matchCacheTtlSec = 10),
            validRule(negativeCacheTtlSec = 9999),
        )
        for (rule in invalidCases) {
            val snapshot = PlaybackSourcePolicySnapshot.fromDto(
                BootstrapPlaybackSourceFallback(
                    schemaVersion = 1,
                    revision = 5,
                    rules = mapOf("kg" to rule),
                ),
            )
            assertNull("Expected invalid rule to be rejected: $rule", snapshot.ruleFor(SongType.KG))
            assertFalse(snapshot.isEnabledFor(SongType.KG))
        }
    }

    @Test
    fun `disabled rule preserves parsing and produces distinct fingerprint`() {
        val enabledSnap = PlaybackSourcePolicySnapshot.fromDto(
            BootstrapPlaybackSourceFallback(1, 1, mapOf("kg" to validRule(enabled = true))),
        )
        val disabledSnap = PlaybackSourcePolicySnapshot.fromDto(
            BootstrapPlaybackSourceFallback(1, 1, mapOf("kg" to validRule(enabled = false))),
        )
        assertFalse(disabledSnap.isEnabledFor(SongType.KG))
        assertEquals(listOf(SongType.KG), disabledSnap.buildOrder(SongType.KG))
        assertNotEquals(
            enabledSnap.policyFingerprint(SongType.KG),
            disabledSnap.policyFingerprint(SongType.KG),
        )
    }
}
