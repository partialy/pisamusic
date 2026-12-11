package cn.partialy.pm.player.cache

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import org.junit.Assert.*
import org.junit.Test

class PlaybackCacheFirstSelectorTest {
    private val original=SongInfo("origin",SongType.KG,"Song","Artist","")
    private val alternate=SongInfo("alternate",SongType.WY,"Song","Artist","")
    private fun row(song: SongInfo,key: String)=PlaybackCacheCatalogCandidate(
        song,CacheIdentity.create(song.type.toCanonicalSource(),song.id,key),100,100,PlaybackCacheStatus.READY,0,0,
    )

    @Test fun originalWinsBeforeAliasLookup() {
        val hit=PlaybackCacheFirstSelector.select(original,"kg:128",emptySet(),listOf(SongType.WY),
            allowed={_,_->true},ready={song,_->song==original},
            mappings={error("Must not query mappings")},variants={error("Must not query variants")})
        assertEquals(original,hit?.song)
        assertFalse(hit!!.mapped)
    }

    @Test fun persistedAlternateWorksWithoutNetworkOrMatchTtl() {
        val hit=PlaybackCacheFirstSelector.select(original,"kg:128",emptySet(),listOf(SongType.WY),
            allowed={_,_->true},ready={song,_->song==alternate},
            mappings={listOf(row(alternate,"wy-level:standard"))},variants={emptyList()})
        assertEquals(alternate,hit?.song)
        assertTrue(hit!!.mapped)
    }

    @Test fun excludedOrDisallowedTargetsDoNotHit() {
        fun select(excluded:Set<String>,targets:List<SongType>,allow:Boolean)=
            PlaybackCacheFirstSelector.select(original,"kg:128",excluded,targets,
                allowed={_,_->allow},ready={song,_->song==alternate},
                mappings={listOf(row(alternate,"wy-level:standard"))},variants={emptyList()})
        assertNull(select(setOf("wy_alternate"),listOf(SongType.WY),true))
        assertNull(select(emptySet(),emptyList(),true))
        assertNull(select(emptySet(),listOf(SongType.WY),false))
    }

    @Test fun autoFindsExistingActualQualityButNeverPreview() {
        val hit=PlaybackCacheFirstSelector.select(original,"auto|ms=test",emptySet(),emptyList(),
            allowed={_,_->true},ready={_,key->key!="auto|ms=test"},
            mappings={listOf(row(original,"kg:preview|ms=test"))},
            variants={listOf(row(original,"kg:128|ms=test"))})
        assertEquals("kg:128|ms=test",hit?.qualityKey)
    }

    @Test fun explicitQualityDoesNotGuessOtherVariants() {
        val hit=PlaybackCacheFirstSelector.select(original,"kg:320",emptySet(),emptyList(),
            allowed={_,_->true},ready={_,_->false},mappings={emptyList()},
            variants={error("Explicit quality must not guess")})
        assertNull(hit)
    }

    @Test fun partialOrEvictedAliasFallsThrough() {
        val hit=PlaybackCacheFirstSelector.select(original,"kg:128",emptySet(),listOf(SongType.WY),
            allowed={_,_->true},ready={_,_->false},
            mappings={listOf(row(alternate,"wy-level:standard"))},variants={emptyList()})
        assertNull(hit)
    }
}
