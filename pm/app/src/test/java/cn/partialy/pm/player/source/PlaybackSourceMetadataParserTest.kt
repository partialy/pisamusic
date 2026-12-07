package cn.partialy.pm.player.source

import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.SearchSongResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceMetadataParserTest {
    private val gson = Gson()
    private val normalizer = PlaybackSourceNormalizer(TraditionalToSimplifiedConverter { it })
    private val parser = PlaybackSourceMetadataParser(normalizer)

    private fun readResource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("playback-source/$name")) {
            "Missing test resource: $name"
        }.bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test
    fun `parses krm audio fixture and verifies multi quality hashes`() {
        val resp = gson.fromJson(readResource("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val result = parser.parseKrmAudio(
            response = resp,
            requestedMixSongId = "60576270",
            expectedHash = "e61d7b4f12b44fa6d5e4b7f9af340585",
        )
        assertTrue(result is MetadataParseResult.Success)
        val meta = (result as MetadataParseResult.Success).value
        assertEquals(MatchMetadataSource.KG_KRM, meta.provenance)
        assertTrue(meta.identityVerified)
        assertEquals("죽을 만큼 아파서", meta.primaryTitle)
        assertTrue("死一样的痛苦" in meta.titleAliases)
        assertEquals(269531L, meta.durationMs)
        assertEquals(2, meta.artists.size)
        assertEquals("17041", meta.artists[0].sourceArtistId)
        assertEquals("96582", meta.artists[1].sourceArtistId)
        assertTrue("멜로우" in meta.featuredArtists)
    }

    @Test
    fun `rejects krm response when mixSongId or hash mismatches`() {
        val resp = gson.fromJson(readResource("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val wrongId = parser.parseKrmAudio(resp, "99999999", "975683AC7C56CCE1467F8B5F018CE867")
        assertTrue(wrongId is MetadataParseResult.IdentityMismatch)

        val wrongHash = parser.parseKrmAudio(resp, "60576270", "00000000000000000000000000000000")
        assertTrue(wrongHash is MetadataParseResult.IdentityMismatch)
    }

    @Test
    fun `parses search exact hash fixture and rejects missing hash`() {
        val rawObj = JsonParser.parseString(readResource("kg-search-core.json")).asJsonObject
        val searchData = gson.fromJson(rawObj.getAsJsonObject("data"), SearchSongResponse::class.java)

        val hit = parser.parseSearchExactHash(
            items = searchData.lists,
            expectedHash = "4563F851C90BD26D19127542EEAD64A6",
        )
        assertTrue(hit is MetadataParseResult.Success)
        val meta = (hit as MetadataParseResult.Success).value
        assertEquals(MatchMetadataSource.KG_SEARCH_EXACT_HASH, meta.provenance)
        assertEquals("60576270", meta.kgMixSongId)
        assertEquals(269_000L, meta.durationMs)
        assertEquals("96582", meta.artists[1].sourceArtistId)

        val miss = parser.parseSearchExactHash(searchData.lists, "11111111111111111111111111111111")
        assertTrue(miss is MetadataParseResult.IdentityMismatch)
    }

    @Test
    fun `parses mellow artist detail aliases only from basic info lines`() {
        val resp = gson.fromJson(readResource("kg-artist-mellow.json"), KgArtistDetailResponse::class.java)
        val result = parser.parseArtistAliases(resp, requestedAuthorId = "96582", expectedAuthorName = "Mellow")
        assertTrue(result is MetadataParseResult.Success)
        val alias = (result as MetadataParseResult.Success).value
        assertTrue("멜로우" in alias.aliases)
        assertTrue("高敏爱" in alias.aliases)
        assertEquals("外文名：멜로우", alias.evidence["멜로우"])

        val idMismatch = parser.parseArtistAliases(resp, requestedAuthorId = "12345", expectedAuthorName = "Mellow")
        assertTrue(idMismatch is MetadataParseResult.IdentityMismatch)
    }
}
