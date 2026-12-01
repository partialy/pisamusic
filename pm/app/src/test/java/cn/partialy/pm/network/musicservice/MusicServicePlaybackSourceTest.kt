package cn.partialy.pm.network.musicservice

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicServicePlaybackQuality
import cn.partialy.pm.model.SongType
import cn.partialy.pm.download.downloadQualityCandidates
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.downloadOptionsForSongType
import cn.partialy.pm.sync.SyncPayloads
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.player.PersistedSong
import cn.partialy.pm.player.cache.CacheIdentity
import cn.partialy.pm.player.toPersistedSong
import cn.partialy.pm.player.toSongInfo
import cn.partialy.pm.utils.SongCoverUrl
import com.google.gson.Gson
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicServicePlaybackSourceTest {
    private val gson = Gson()

    @Test
    fun sodaKeepsCoverCdnTransformAndLongTrackIdAcrossPlayback() {
        val dto = gson.fromJson(
            """
            {
              "id": "7676337516358617115",
              "source": "soda",
              "name": "晴天",
              "artist": "晚风纯音",
              "album": "晴天",
              "duration": 237,
              "cover": "//p3-luna.douyinpic.com/img/tos-cn-v-2774c002/item~tplv-b829550vbb-resize:960:960.png?x=1",
              "extra": {"track_id": "7676337516358617115"}
            }
            """.trimIndent(),
            MusicServiceSong::class.java,
        )
        val song = requireNotNull(dto.toSearchTrackRow(MusicServiceSource.SODA)).toSongInfo()
        val cover = "https://p3-luna.douyinpic.com/img/tos-cn-v-2774c002/item~tplv-b829550vbb-resize:960:960.png?x=1"

        assertEquals(SongType.SODA, song.type)
        assertEquals("7676337516358617115", song.id)
        assertEquals(237_000L, song.durationMs)
        assertEquals(cover, SongCoverUrl.getSongCover(song, SongCoverUrl.SIZE_SMALL))
        assertEquals(listOf(cover), SongCoverUrl.getPlayerCoverCandidates(song))
    }

    @Test
    fun miguKeepsOriginalWebpAndReplayFieldsAcrossQueueSerialization() {
        val cover = "https://d.musicapp.migu.cn/data/oss/resource/00/4t/9y/cover.webp?token=a%2Bb"
        val id = "600902000006889366|E|SQ"
        val dto = gson.fromJson(
            """
            {
              "id": "$id",
              "source": "migu",
              "name": "晴天",
              "cover": "$cover",
              "album_id": "1138997327",
              "extra": {
                "content_id": "600902000006889366", "resource_type": "E", "format_type": "SQ",
                "copyright_id": "60054701923", "song_id": "1234", "ignored": "other"
              }
            }
            """.trimIndent(),
            MusicServiceSong::class.java,
        )
        val song = requireNotNull(dto.toSearchTrackRow(MusicServiceSource.MIGU)).toSongInfo()
        val snapshot = Json.encodeToString(PersistedSong.serializer(), song.toPersistedSong())
        val restored = Json.decodeFromString(PersistedSong.serializer(), snapshot).toSongInfo()

        assertEquals(id, restored.id)
        assertEquals(id, CacheIdentity.create("migu", restored.id, "migu:standard").songId)
        assertEquals(cover, SongCoverUrl.getSongCover(restored, SongCoverUrl.SIZE_SMALL))
        assertEquals(listOf(cover), SongCoverUrl.getPlayerCoverCandidates(restored))
        val favorite = requireNotNull(SyncPayloads.parseSong(SyncPayloads.songPayload(song, 1234L), SyncPayloads.songKey(song)))
        assertEquals(restored.musicServiceExtra, favorite.musicServiceExtra)
        assertEquals(id, favorite.id)
        assertEquals(cover, favorite.cover)
        assertEquals(1234L, favorite.favoritedAt)
        assertEquals(
            mapOf(
                "content_id" to "600902000006889366",
                "resource_type" to "E",
                "format_type" to "SQ",
                "copyright_id" to "60054701923",
                "song_id" to "1234",
                "album_id" to "1138997327",
            ),
            restored.musicServiceExtra,
        )
        assertEquals("placeholder", SongCoverUrl.getSongCover(restored.copy(coverUrl = ""), fallback = "placeholder"))
    }

    @Test
    fun qianqianKeepsTsidCaseAndOriginalCover() {
        val cover = "https://img01.dmhmusic.com/0513/cover.jpg?img=a%2Bb"
        val dto = gson.fromJson(
            """
            {
              "id": "T10062522426",
              "source": "qianqian",
              "name": "带我去找夜生活",
              "album": "带我去找夜生活",
              "cover": "$cover",
              "extra": {"tsid": "T10062522426"}
            }
            """.trimIndent(),
            MusicServiceSong::class.java,
        )
        val song = requireNotNull(dto.toSearchTrackRow(MusicServiceSource.QIANQIAN)).toSongInfo()
        assertEquals("T10062522426", song.id)
        assertEquals(song.id, CacheIdentity.create("qianqian", song.id, "qianqian:standard").songId)
        assertEquals(cover, SongCoverUrl.getSongCover(song, SongCoverUrl.SIZE_SMALL))
        assertEquals(listOf(cover), SongCoverUrl.getPlayerCoverCandidates(song))
    }

    @Test
    fun fivesingPreservesDistinctSongKindsAcrossQueueSerialization() {
        val cover = "https://wsingbssdl.kugou.com/cover.jpg"
        val dto = MusicServiceSong("15209868|fc", "fivesing", "晴天", null, null, cover, null, null)
        val coverVersion = requireNotNull(dto.toSearchTrackRow(MusicServiceSource.FIVESING))
        val backingTrack = requireNotNull(dto.copy(id = "15209868|bz").toSearchTrackRow(MusicServiceSource.FIVESING))
        val restored = coverVersion.toSongInfo().toPersistedSong().toSongInfo()

        assertEquals("fivesing_15209868|fc", coverVersion.stableId)
        assertEquals("fivesing_15209868|bz", backingTrack.stableId)
        assertEquals("15209868|fc", restored.id)
        assertEquals(mapOf("songid" to "15209868", "songtype" to "fc"), restored.musicServiceExtra)
        assertEquals(listOf(cover), SongCoverUrl.getPlayerCoverCandidates(restored))
        assertNull(dto.copy(id = "15209868").toSearchTrackRow(MusicServiceSource.FIVESING))
    }

    @Test
    fun bilibiliRetainsPartIdentityAndUsesRefererOnlyForItsMediaCdn() {
        val id = "BV1xJ411u76b|118609878"
        val cover = "https://i0.hdslb.com/bfs/archive/cover.jpg"
        val item = MusicServiceSong(id, "bilibili", "风居住的街道", "钢琴演奏者", null, cover, 263, null)
        val song = requireNotNull(item.toSearchTrackRow(MusicServiceSource.BILIBILI)).toSongInfo()
        val favorite = requireNotNull(SyncPayloads.parseSong(SyncPayloads.songPayload(song)))
        assertEquals(id, favorite.id)
        assertEquals(cover, favorite.cover)
        assertEquals(mapOf("bvid" to "BV1xJ411u76b", "cid" to "118609878"), bilibiliSongFields(favorite.id))
        assertNull(item.copy(id = "BV1xJ411u76b").toSearchTrackRow(MusicServiceSource.BILIBILI))
        assertEquals(mapOf("Referer" to "https://www.bilibili.com/"),
            musicServiceMediaHeaders(SongType.BILIBILI, "https://upos-sz-mirrorcos.bilivideo.com/audio.m4s"))
        assertTrue(musicServiceMediaHeaders(SongType.BILIBILI, "https://not-bilivideo.com/audio.m4s").isEmpty())
        assertEquals(listOf("bilibili:low", "bilibili:standard", "bilibili:high"),
            downloadOptionsForSongType(song.type).map { it.choice.toPlaybackQualityKey() })
    }

    @Test
    fun appleKeepsOriginalCoverAndOffersOnlyPreview() {
        val cover = "https://is1-ssl.mzstatic.com/image/thumb/Music/cover.jpg/600x600bb.jpg"
        val item = MusicServiceSong("443010651", "apple", "Steep Hills of Vicodin Tears", "A Winged Victory for the Sullen",
            null, cover, 266, mapOf("isrc" to "TESTISRC01"))
        val song = requireNotNull(item.toSearchTrackRow(MusicServiceSource.APPLE)).toSongInfo()
        val favorite = requireNotNull(SyncPayloads.parseSong(SyncPayloads.songPayload(song)))
        assertEquals("apple", favorite.source)
        assertEquals("443010651", favorite.id)
        assertEquals(cover, favorite.cover)
        assertEquals(listOf(cover), SongCoverUrl.getPlayerCoverCandidates(song))
        val preview = DownloadQualityChoice.MusicService(SongType.APPLE, MusicServicePlaybackQuality.PREVIEW)
        assertEquals(preview, playbackQualityChoiceFromKey("apple:preview"))
        assertEquals(listOf(MusicServicePlaybackQuality.PREVIEW), MusicServicePlaybackQuality.catalog(song.type))
        assertTrue(downloadOptionsForSongType(song.type).isEmpty())
    }

    @Test
    fun fullPlaybackTiersCanBeDownloadedWithoutAccountQualityRestrictions() {
        val soda = MusicServicePlaybackQuality.catalog(SongType.SODA)
        val migu = MusicServicePlaybackQuality.catalog(SongType.MIGU)
        assertEquals(listOf("standard", "higher", "high", "spatial", "lossless", "hires", "preview"), soda.map { it.wireValue })
        assertEquals(listOf("low", "standard", "high", "lossless", "hires", "spatial", "master"), migu.map { it.wireValue })
        val choice = DownloadQualityChoice.MusicService(SongType.MIGU, MusicServicePlaybackQuality.HIRES)
        assertEquals(choice, playbackQualityChoiceFromKey(choice.toPlaybackQualityKey()))
        assertNull(playbackQualityChoiceFromKey("migu:preview"))
        assertFalse(MusicServicePlaybackQuality.PREVIEW in MusicServicePlaybackQuality.autoOrder(SongType.SODA))
        val guest = MusicQualityAccessState(loggedIn = false, vipActive = false)
        val sodaStandard = DownloadQualityChoice.MusicService(SongType.SODA, MusicServicePlaybackQuality.STANDARD)
        assertEquals(listOf(sodaStandard), downloadQualityCandidates(SongType.SODA, sodaStandard, guest))
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 0), soda.map { MusicServicePlaybackQuality.rank(SongType.SODA, it.wireValue) })
        assertEquals((0..6).toList(), migu.map { MusicServicePlaybackQuality.rank(SongType.MIGU, it.wireValue) })
        assertEquals(-1, MusicServicePlaybackQuality.rank(SongType.SODA, "unknown"))
        assertEquals(listOf("migu:hires", "migu:lossless", "migu:high", "migu:standard", "migu:low"),
            downloadQualityCandidates(SongType.MIGU, choice, guest).map { it.toPlaybackQualityKey() })
        assertTrue(downloadOptionsForSongType(SongType.MIGU).any { it.choice == choice })
        assertEquals(listOf("qq:standard"), downloadOptionsForSongType(SongType.QQ).map { it.choice.toPlaybackQualityKey() })
        val newCatalogs = mapOf(
            SongType.SODA to soda.filterNot { it == MusicServicePlaybackQuality.PREVIEW }.map { it.wireValue },
            SongType.MIGU to migu.map { it.wireValue },
            SongType.QIANQIAN to listOf("low", "standard", "high", "lossless"),
            SongType.FIVESING to listOf("standard", "higher", "high"),
        )
        for ((type, tiers) in newCatalogs) {
            assertEquals(tiers.map { "${type.name.lowercase()}:$it" },
                downloadOptionsForSongType(type).map { it.choice.toPlaybackQualityKey() })
            assertEquals(MusicServicePlaybackQuality.STANDARD, MusicServicePlaybackQuality.autoOrder(type).first())
            val standard = DownloadQualityChoice.MusicService(type, MusicServicePlaybackQuality.STANDARD)
            assertEquals(standard, playbackQualityChoiceFromKey(standard.toPlaybackQualityKey()))
        }
    }
}
