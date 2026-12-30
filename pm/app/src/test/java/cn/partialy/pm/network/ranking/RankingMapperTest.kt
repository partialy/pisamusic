package cn.partialy.pm.network.ranking

import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingSectionDisplayMode
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.network.cache.PublicCacheOperation
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingMapperTest {

    @Test
    fun kgHub_keepsAllClassify1RankingsAndReplacesCoverSizeWithHttps() {
        val items = (1..15).joinToString(",") { idx ->
            """
            {
              "rankid": ${8000 + idx},
              "rank_cid": ${240000 + idx},
              "rankname": "主榜$idx",
              "classify": 1,
              "new_cycle": ${if (idx == 1) 1800 else 86400},
              "update_frequency": "每天",
              "imgurl": "http://imge.kugou.com/mcommon/{size}/a.png",
              "img_9": "http://imge.kugou.com/mcommon/{size}/b.png",
              "isvol": 1,
              "play_times": 123456,
              "songinfo": [{"name": "歌$idx", "author": "歌手$idx"}]
            }
            """.trimIndent()
        }
        val raw = JsonParser.parseString("""{"status": 1, "data": {"info": [$items]}}""").asJsonObject

        val hub = RankingMapper.mapKgHub(raw)
        val main = hub.sections.first { it.key == "kg_main" }
        assertEquals(RankingSectionDisplayMode.WIDE_LIST, main.displayMode)
        assertEquals(15, main.items.size)
        assertEquals("每30分钟更新", main.items[0].updateText)
        assertEquals("每天", main.items[1].updateText)
        assertEquals("https://imge.kugou.com/mcommon/240/a.png", main.items[0].coverUrl)
        assertEquals("https://imge.kugou.com/mcommon/400/b.png", main.items[0].cardCoverUrl)
        assertTrue(main.items[0].supportsVol)
        assertEquals(RankingSectionDisplayMode.NEW_SONGS, hub.sections.last().displayMode)
    }

    @Test
    fun kgDetailPage_usesBusinessSortIncludingSkippedRanks() {
        val raw = JsonParser.parseString(
            """
            {
              "status": 1,
              "data": {
                "total": 500,
                "songlist": [
                  {
                    "album_audio_id": 1001,
                    "songname": "第一首",
                    "author_name": "甲",
                    "deprecated": {"hash": "HASH1"},
                    "business": {"sort": 1, "issue": "359", "rank_id_publish_date": "2026-12-25"},
                    "album_info": {"sizable_cover": "http://imge.kugou.com/stdmusic/{size}/1.jpg", "album_name": "A1"},
                    "audio_info": {"duration_128": 215000}
                  },
                  {
                    "album_audio_id": 1002,
                    "songname": "跳号歌曲",
                    "author_name": "乙",
                    "deprecated": {"hash": "HASH2"},
                    "business": {"sort": 4},
                    "trans_obj": {"rank_show_sort": 4},
                    "audio_info": {"duration_128": 180000}
                  }
                ]
              }
            }
            """.trimIndent(),
        ).asJsonObject

        val page = RankingMapper.mapKgDetailPage(raw, page = 1, pageSize = 30)
        assertEquals(500, page.total)
        assertTrue(page.hasMore)
        assertEquals("第359期", page.issueText)
        assertEquals(1, page.tracks[0].rank)
        assertEquals(4, page.tracks[1].rank)
        assertEquals("1001", page.tracks[0].song.kgMixSongId)
        assertEquals("https://imge.kugou.com/stdmusic/240/1.jpg", page.tracks[0].song.coverUrl)
        assertEquals(215000L, page.tracks[0].song.durationMs)
    }

    @Test
    fun kgNewSongs_returnsEmptyWhenDataIsEmptyObject() {
        val raw = JsonParser.parseString("""{"status": 1, "total": 0, "data": {}}""").asJsonObject
        val songs = RankingMapper.mapKgNewSongs(raw)
        assertTrue(songs.isEmpty())
    }

    @Test
    fun wyHub_filtersH5AndInvalidIdsAndSkipsOfficialInV2() {
        val detail = JsonParser.parseString(
            """
            {
              "code": 200,
              "list": [
                {
                  "id": 19723756,
                  "name": "飙升榜",
                  "updateFrequency": "刚刚更新",
                  "playCount": 120000000,
                  "trackCount": 100,
                  "coverImgUrl": "http://p3.music.126.net/a.jpg",
                  "tracks": [{"first": "歌1", "second": "人1"}]
                },
                {
                  "id": 999888,
                  "name": "未入v2榜单",
                  "updateFrequency": "每周更新",
                  "playCount": 50000,
                  "trackCount": 50,
                  "coverImgUrl": "http://p3.music.126.net/extra.jpg",
                  "tracks": []
                }
              ]
            }
            """.trimIndent(),
        ).asJsonObject
        val v2 = JsonParser.parseString(
            """
            {
              "code": 200,
              "data": [
                {
                  "name": "官方榜",
                  "categoryCode": "OFFICIAL",
                  "list": [{"id": 19723756, "name": "飙升榜", "targetType": "PLAYLIST", "songCoverImgUrl": "http://p3.music.126.net/song1.jpg"}]
                },
                {
                  "name": "精选榜",
                  "categoryCode": "FEATURE",
                  "list": [
                    {"id": 0, "name": "实体专辑榜", "targetType": "H5"},
                    {"id": -1, "name": "异常榜", "targetType": "PLAYLIST"},
                    {"id": 7785066739, "name": "黑胶VIP热歌榜", "targetType": "PLAYLIST", "coverUrl": "http://p3.music.126.net/b.jpg"}
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).asJsonObject

        val hub = RankingMapper.mapWyHub(detail, v2)
        assertEquals(4, hub.sections.size)
        assertEquals("wy_official", hub.sections[0].key)
        assertEquals("https://p3.music.126.net/song1.jpg", hub.sections[0].items[0].coverUrl)
        assertEquals("wy_derivative", hub.sections[1].key)
        val feature = hub.sections[2]
        assertEquals(1, feature.items.size)
        assertEquals("7785066739", feature.items[0].id)
        assertEquals("https://p3.music.126.net/b.jpg", feature.items[0].coverUrl)
        val more = hub.sections[3]
        assertEquals("wy_more_all", more.key)
        assertEquals(listOf("999888"), more.items.map { it.id })
    }

    @Test
    fun wyDetailPage_isFullListWithoutPagination() {
        val raw = JsonParser.parseString(
            """
            {
              "code": 200,
              "playlist": {
                "id": 19723756,
                "name": "飙升榜",
                "trackCount": 2,
                "updateFrequency": "刚刚更新",
                "playCount": 50000,
                "tracks": [
                  {"id": 101, "name": "S1", "ar": [{"id": 1, "name": "A1"}], "al": {"name": "AL1", "picUrl": "http://p.net/1.jpg"}, "dt": 200000},
                  {"id": 102, "name": "S2", "ar": [{"id": 2, "name": "A2"}], "al": {"name": "AL2", "picUrl": "http://p.net/2.jpg"}, "dt": 150000}
                ]
              }
            }
            """.trimIndent(),
        ).asJsonObject

        val page = RankingMapper.mapWyDetailPage(raw)
        assertFalse(page.hasMore)
        assertEquals(2, page.tracks.size)
        assertEquals(1, page.tracks[0].rank)
        assertEquals(2, page.tracks[1].rank)
        assertEquals(SongType.WY, page.tracks[0].song.type)
    }

    @Test
    fun qqHub_filtersAllZeroPreviewSongsAndMvCharts() {
        val raw = JsonParser.parseString(
            """
            {
              "code": 0,
              "data": {
                "group": [
                  {
                    "id": 0,
                    "name": "巅峰榜",
                    "toplist": [
                      {"id": 506, "name": "Global-K Chart", "songs": [{"id": 0, "name": "x"}, {"id": 0, "name": "y"}]},
                      {"id": 201, "name": "MV榜", "songs": [{"id": 123, "name": "z"}]},
                      {"id": 26, "name": "热歌榜", "listen_num": 19200000, "songs": [{"id": 759160631, "name": "热歌1", "singer_name": "歌手1", "rank": 1}]}
                    ]
                  }
                ]
              }
            }
            """.trimIndent(),
        ).asJsonObject

        val hub = RankingMapper.mapQqHub(raw)
        assertEquals(1, hub.sections.size)
        val peak = hub.sections[0]
        assertEquals(RankingSectionDisplayMode.WIDE_LIST, peak.displayMode)
        assertEquals(1, peak.items.size)
        assertEquals("26", peak.items[0].id)
        assertEquals("1920万", peak.items[0].playCountText)
    }

    @Test
    fun qqDetailPage_calculatesOffsetRankConvertsSecondsToMsBuildsCoverAndCleansIntro() {
        val raw = JsonParser.parseString(
            """
            {
              "code": 0,
              "data": {
                "info": {
                  "id": 26,
                  "title_detail": "热歌榜 第359天",
                  "total_num": 300,
                  "listen_num": 19200000,
                  "intro": "第一行<br>第二行<br/><b>加粗</b>",
                  "head_pic_url": "http://y.gtimg.cn/music/photo_new/T003R500x500M000test.jpg"
                },
                "songs": [
                  {
                    "id": 1251167,
                    "mid": "0029Zemv0kR1ur",
                    "name": "葡萄成熟时",
                    "interval": 277,
                    "type": 1,
                    "singer": [{"mid": "003Nz2So3XXYek", "name": "陈奕迅"}],
                    "album": {"mid": "003J6fvc0bVJon", "pmid": "003J6fvc0bVJon_5", "name": "U 87"},
                    "file": {"media_mid": "000mVAmc4SRnnN"}
                  }
                ]
              }
            }
            """.trimIndent(),
        ).asJsonObject

        val page = RankingMapper.mapQqDetailPage(raw, page = 2, pageSize = 30)
        assertEquals(31, page.tracks[0].rank)
        assertEquals(277000L, page.tracks[0].song.durationMs)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R300x300M000003J6fvc0bVJon_5.jpg", page.tracks[0].song.coverUrl)
        assertEquals("第一行\n第二行\n加粗", page.intro)
        assertEquals(SongType.QQ, page.tracks[0].song.type)
        assertEquals("0029Zemv0kR1ur", page.tracks[0].song.musicServiceExtra?.get("songmid"))
        assertEquals("000mVAmc4SRnnN", page.tracks[0].song.musicServiceExtra?.get("media_mid"))
    }

    @Test
    fun wyNewAlbumsCatalog_parsesWeekAndMonthDeduplicatesAndPreviews12() {
        val weekRows = (1..14).joinToString(",") { idx ->
            """
            {
              "id": ${100 + idx},
              "name": "本周专辑$idx",
              "picUrl": "http://p3.music.126.net/w$idx.jpg",
              "areaId": ${if (idx % 2 == 0) 7 else 96},
              "publishTime": 1735084800000,
              "type": "专辑",
              "artists": [{"name": "歌手$idx"}]
            }
            """.trimIndent()
        }
        val raw = JsonParser.parseString(
            """
            {
              "code": 200,
              "weekData": [$weekRows, {"id": 101, "name": "本周重复1", "picUrl": "http://p3.music.126.net/dup.jpg"}],
              "monthData": [
                {"id": 102, "name": "跨批重复2", "picUrl": "http://p3.music.126.net/dup2.jpg"},
                {"id": 201, "name": "本月专辑1", "picUrl": "http://p3.music.126.net/m1.jpg", "areaId": 8, "publishTime": 1733011200000, "type": "EP/Single", "artist": {"name": "日本歌手"}},
                {"id": 201, "name": "本月重复1", "picUrl": "http://p3.music.126.net/mdup.jpg"}
              ]
            }
            """.trimIndent(),
        ).asJsonObject

        val catalog = RankingMapper.mapWyNewAlbumsCatalog(raw)
        assertEquals(14, catalog.weekAlbums.size)
        assertEquals(1, catalog.monthAlbums.size)
        assertEquals(15, catalog.totalCount)
        assertEquals(96, catalog.weekAlbums[0].areaId)
        assertEquals(7, catalog.weekAlbums[1].areaId)
        assertEquals(1735084800000L, catalog.weekAlbums[0].publishTime)
        assertEquals("专辑", catalog.weekAlbums[0].albumType)
        assertEquals("https://p3.music.126.net/w1.jpg", catalog.weekAlbums[0].coverUrl)
        assertEquals("201", catalog.monthAlbums[0].id)
        assertEquals(8, catalog.monthAlbums[0].areaId)
        assertEquals("EP/Single", catalog.monthAlbums[0].albumType)
        assertEquals("日本歌手", catalog.monthAlbums[0].artist)
        assertEquals(12, catalog.preview(12).size)
        assertEquals(12, RankingMapper.mapWyNewAlbums(raw).size)
    }

    @Test
    fun wyNewAlbumsCatalog_fallsBackToAlbumsWhenWeekAndMonthEmpty() {
        val raw = JsonParser.parseString(
            """
            {
              "code": 200,
              "albums": [
                {"id": 301, "name": "兜底专辑", "blurPicUrl": "http://p3.music.126.net/fb.jpg", "areaId": 16, "artists": [{"name": "A"}, {"name": "B"}]}
              ]
            }
            """.trimIndent(),
        ).asJsonObject

        val catalog = RankingMapper.mapWyNewAlbumsCatalog(raw)
        assertEquals(1, catalog.weekAlbums.size)
        assertTrue(catalog.monthAlbums.isEmpty())
        assertEquals("A / B", catalog.weekAlbums[0].artist)
        assertEquals("https://p3.music.126.net/fb.jpg", catalog.weekAlbums[0].coverUrl)
        assertEquals(16, catalog.weekAlbums[0].areaId)
    }

    @Test
    fun resolveDetailCacheOperation_classifiesThreeTiersAcrossSources() {
        // KG
        assertEquals(
            PublicCacheOperation.RANKING_MEDIUM,
            RankingRepository.resolveDetailCacheOperation(RankingSource.KG, updateText = "每30分钟更新", updateCycleSec = 1800),
        )
        assertEquals(
            PublicCacheOperation.RANKING_FAST,
            RankingRepository.resolveDetailCacheOperation(RankingSource.KG, updateText = "每10分钟更新", updateCycleSec = 600),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.KG, updateText = "每30分钟更新", updateCycleSec = 1800, isHistoricalVol = true),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.KG, updateText = "每天", updateCycleSec = 0),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.KG, updateText = "每周四更新", updateCycleSec = 0),
        )

        // WY
        assertEquals(
            PublicCacheOperation.RANKING_FAST,
            RankingRepository.resolveDetailCacheOperation(RankingSource.WY, updateText = "刚刚更新"),
        )
        assertEquals(
            PublicCacheOperation.RANKING_FAST,
            RankingRepository.resolveDetailCacheOperation(RankingSource.WY, updateText = "更新16首"),
        )
        assertEquals(
            PublicCacheOperation.RANKING_FAST,
            RankingRepository.resolveDetailCacheOperation(RankingSource.WY, updateText = ""),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.WY, updateText = "每天更新"),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.WY, updateText = "每周四更新"),
        )

        // QQ
        assertEquals(
            PublicCacheOperation.RANKING_MEDIUM,
            RankingRepository.resolveDetailCacheOperation(RankingSource.QQ, updateText = "每小时更新"),
        )
        assertEquals(
            PublicCacheOperation.RANKING_MEDIUM,
            RankingRepository.resolveDetailCacheOperation(RankingSource.QQ, updateText = "2026-12-26 10:00"),
        )
        assertEquals(
            PublicCacheOperation.RANKING_SLOW,
            RankingRepository.resolveDetailCacheOperation(RankingSource.QQ, updateText = "2026-12-26"),
        )
    }
}
