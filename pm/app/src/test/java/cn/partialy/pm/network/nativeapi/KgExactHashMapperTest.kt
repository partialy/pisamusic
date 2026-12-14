package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SongType
import org.junit.Assert.*
import org.junit.Test

class KgExactHashMapperTest {
    private val hash = "8909e1809908cd8e3bf6cf85d98b93f0"
    private val sample = SearchSongInfo(mixSongId = "32042828", albumId = "960399",
        fileHash = hash.uppercase(), songName = "稻香", singerName = "周杰伦", albumName = "魔杰座", duration = 223)

    @Test fun preservesSourceHashAndMetadata() {
        val kg = KgExactHashMapper.resolve(SongType.KG, hash, listOf(sample), 223503)
        assertEquals(hash, kg.id)
        assertEquals("32042828", kg.kgMixSongId)
        assertEquals(223503L, kg.durationMs)
        val kl = KgExactHashMapper.resolve(SongType.KGL, hash, listOf(sample), 223503)
        assertEquals(SongType.KGL, kl.type)
        assertEquals(hash, kl.id)
        assertEquals("960399", kl.musicServiceExtra?.get("album_id"))
        assertEquals("32042828", kl.musicServiceExtra?.get("album_audio_id"))
        assertNull(kl.kgMixSongId)
    }
    @Test fun rejectsWrongOrAmbiguousIdentity() {
        assertTrue(runCatching { KgExactHashMapper.resolve(SongType.KG, hash, listOf(sample.copy(fileHash = "other")), null) }.isFailure)
        assertTrue(runCatching { KgExactHashMapper.resolve(SongType.KG, hash, listOf(sample, sample.copy(mixSongId = "42")), null) }.isFailure)
    }
    @Test fun acceptsExactQualityVariantWithoutChangingHash() {
        val song = KgExactHashMapper.resolve(SongType.KG, hash, listOf(sample.copy(fileHash = "other", sqFileHash = hash)), null)
        assertEquals(hash, song.id)
    }
}
