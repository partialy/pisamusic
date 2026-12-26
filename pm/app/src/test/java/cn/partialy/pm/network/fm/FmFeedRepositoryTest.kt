package cn.partialy.pm.network.fm

import cn.partialy.pm.model.KgKrmAlbumInfo
import cn.partialy.pm.model.KgKrmAudioBase
import cn.partialy.pm.model.KgKrmAudioInfo
import cn.partialy.pm.model.KgKrmAudioItem
import cn.partialy.pm.model.KgKrmAuthorBase
import cn.partialy.pm.model.KgKrmAuthorItem
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.qq.QqAlbumDto
import cn.partialy.pm.network.qq.QqSingerDto
import cn.partialy.pm.network.qq.QqSongDto
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmFeedRepositoryTest {

    @Test
    fun `dailyStyle 网易每日风格先设置分类和标签再取歌并校验返回标签`() {
        val tag = WyDailyStyleTag(10009, "古典", 1000)
        val calls = mutableListOf<Pair<String, Map<String, String?>>>()
        val response = JsonParser.parseString(
            """{"code":200,"data":{"tags":{"categoryId":1000,"tagVOList":[{"tagId":10009}]},"dailySongs":[{"id":101,"name":"曲目一"},{"id":102,"name":"曲目二"}]}}""",
        ).asJsonObject
        val page = requestWyDailyStylePage(tag) { path, params ->
            calls += path to params
            if (path == "recommend/category/set") JsonParser.parseString("""{"code":200}""").asJsonObject else response
        }

        assertEquals(listOf(
            "recommend/category/set" to mapOf("category" to "1000", "tags" to "10009"),
            "recommend/category/songs" to emptyMap(),
        ), calls)
        assertEquals(listOf("101", "102"), page?.songs?.map { it.id })
        assertEquals(false, page?.hasMore)

        val oldStyleResponse = response.deepCopy().apply {
            getAsJsonObject("data").getAsJsonObject("tags").getAsJsonArray("tagVOList")
                .get(0).asJsonObject.addProperty("tagId", 10004)
        }
        assertNull(requestWyDailyStylePage(tag) { _, _ -> oldStyleResponse })
    }

    @Test
    fun `dailyStyle 网易每日风格路由保留分类 ID 和标签 ID`() = runBlocking {
        val fake = FakeFmFeedDataSource()
        val repo = FmFeedRepository(fake, Dispatchers.Unconfined)
        val tag = WyDailyStyleTag(50002, "助眠", 5000)

        repo.fetchPage(FmFetchSpec.WyDailyStyle(tag))

        assertEquals(listOf(tag), fake.wyDailyStyleRequests)
    }

    @Test
    fun `KG 负值 tagId 路由私人 FM，正值路由概念场景`() = runBlocking {
        val fake = FakeFmFeedDataSource()
        val repo = FmFeedRepository(fake, Dispatchers.Unconfined)

        repo.fetchPage(FmFetchSpec.KgScene(KgConceptScene("red_heart_radio", "红心", -1, 88.8f)))
        repo.fetchPage(FmFetchSpec.KgScene(KgConceptScene("niche_radio", "小众", -2, 91.2f)))
        repo.fetchPage(FmFetchSpec.KgScene(KgConceptScene("focus", "专注", 112807, 96.4f)))

        assertEquals(listOf(-1, -2, 112807), fake.kgSceneTagIds)
    }

    @Test
    fun `KG 电台曲目合并 KRM 详情保留 size 封面模板与 kgMixSongId`() {
        val rawJson = JsonParser.parseString(
            """
            {
              "data": [{
                "offset": 20,
                "songs": [{
                  "hash": "RAW_HASH_1",
                  "name": "Idealism - ikigai",
                  "album_audio_id": 55139190,
                  "album_id": 9577849,
                  "time": 149655,
                  "trans_param": {
                    "union_cover": "http://imge.kugou.com/stdmusic/{size}/20210114/union.jpg"
                  }
                }]
              }]
            }
            """.trimIndent(),
        ).asJsonObject
        val rawBatch = parseKgFmStationSongsRaw(rawJson)
        val krmItem = KgKrmAudioItem(
            base = KgKrmAudioBase(
                albumAudioId = "55139190",
                songname = "ikigai",
                authorName = "Idealism、Lassi Kotamäki",
                albumName = "hiraeth",
            ),
            albumInfo = KgKrmAlbumInfo(
                albumId = "9577849",
                albumName = "hiraeth",
                sizableCover = "http://imge.kugou.com/stdmusic/{size}/20210114/krm.jpg",
            ),
            audioInfo = KgKrmAudioInfo(
                timelength = 149655L,
                hash = "KRM_HASH_1",
            ),
            authors = listOf(
                KgKrmAuthorItem(KgKrmAuthorBase(authorId = "746727", authorName = "Idealism")),
            ),
        )

        val merged = mergeKgFmStationSongsWithKrm(rawBatch.songs, listOf(krmItem))
        assertEquals(20, rawBatch.nextOffset)
        assertEquals(1, merged.size)
        val song = merged.first()
        assertEquals("KRM_HASH_1", song.id)
        assertEquals("ikigai", song.name)
        assertEquals("Idealism、Lassi Kotamäki", song.artist)
        assertEquals("http://imge.kugou.com/stdmusic/{size}/20210114/krm.jpg", song.coverUrl)
        assertEquals("55139190", song.kgMixSongId)
    }

    @Test
    fun `WY 解析同时兼容 v1 artists-album 与 v2 ar-al-dt 结构`() {
        val v1Json = JsonParser.parseString(
            """
            {
              "code": 200,
              "data": [{
                "id": 1398283848,
                "name": "你能感受到我的心吗",
                "duration": 222000,
                "artists": [{"id": 827615, "name": "王博文"}],
                "album": {"id": 82595937, "name": "初恋那件小事", "picUrl": "http://p4.music.126.net/a.jpg"}
              }]
            }
            """.trimIndent(),
        ).asJsonObject
        val v2Json = JsonParser.parseString(
            """
            {
              "code": 200,
              "data": {
                "dailySongs": [{
                  "id": 25639286,
                  "name": "想你的夜",
                  "dt": 268186,
                  "ar": [{"id": 2868, "name": "关喆"}],
                  "al": {"id": 2261203, "name": "身边的故事", "picUrl": "http://p3.music.126.net/b.jpg"}
                }]
              }
            }
            """.trimIndent(),
        ).asJsonObject

        val s1 = parseWyFmSongs(v1Json).first()
        assertEquals("https://p4.music.126.net/a.jpg", s1.coverUrl)
        assertEquals("王博文", s1.artist)
        assertEquals(222, s1.duration)

        val s2 = parseWyFmSongs(v2Json).first()
        assertEquals("https://p3.music.126.net/b.jpg", s2.coverUrl)
        assertEquals("关喆", s2.artist)
        assertEquals(268, s2.duration)
    }

    @Test
    fun `QQ 相似歌曲解析支持歌手封面回退、推荐理由合成与去除三方中文平台名`() {
        val seed = SongInfo("002seed", SongType.QQ, "小美满", "周深", "")
        val data = QqSimilarSongsData(
            tag = listOf(
                QqSimilarTagDto(tag = "QQ音乐巅峰榜获奖"),
                QqSimilarTagDto(tag = "收藏200w+"),
            ),
            song = listOf(
                QqSimilarGroupDto(
                    titleTemplate = "听「{String}」的也在听",
                    titleContent = "周深",
                    song = listOf(
                        QqSongDto(
                            id = 1001L,
                            mid = "003abcDEF123",
                            name = "相似曲",
                            singer = listOf(QqSingerDto(mid = "002singerMid", name = "周深")),
                            album = QqAlbumDto(mid = "", pmid = "", name = ""),
                            interval = 180,
                        ),
                    ),
                ),
            ),
        )

        val bundle = parseQqSimilarBundle(seed, data)
        assertEquals("听「周深」的也在听", bundle.reasonTitle)
        assertTrue(bundle.tags.none { it.contains("QQ") })
        assertFalse(bundle.tags.isEmpty())
        assertEquals("巅峰榜获奖", bundle.tags.first())
        assertEquals(
            "https://y.gtimg.cn/music/photo_new/T001R300x300M000002singerMid.jpg",
            bundle.songs.first().coverUrl,
        )
    }

    @Test
    fun `KG 目录走 24 小时缓存，QQ 猜你喜欢与相似歌曲永不缓存`() = runBlocking {
        val fake = FakeFmFeedDataSource()
        val cache = FakeFmCatalogCache()
        val repo = FmFeedRepository(fake, cache, Dispatchers.Unconfined)

        // KG 目录：首次回源并写入缓存，第二次命中缓存不再请求上游
        val k1 = repo.getKgCatalog()
        val k2 = repo.getKgCatalog()
        assertTrue(k1.isSuccess && k2.isSuccess)
        assertEquals(1, fake.kgCatalogCalls)
        assertEquals(2, cache.kgLoads)

        // 强制刷新：跳过缓存回源
        repo.getKgCatalog(forceRefresh = true)
        assertEquals(2, fake.kgCatalogCalls)

        // QQ：严格不缓存，连续调用每次都直连上游
        repo.getQqGuessSeeds()
        repo.getQqGuessSeeds()
        assertEquals(2, fake.qqGuessCalls)

        val seed = SongInfo("001seed", SongType.QQ, "Seed", "Artist", "")
        repo.getQqSimilarBundle(seed)
        repo.getQqSimilarBundle(seed)
        assertEquals(2, fake.qqSimilarCalls)
        assertEquals(0, cache.wyLoads)
    }

    @Test
    fun `WY 每日风格上游失败返回失败且不污染缓存，静态兜底含全部 5 组维度`() = runBlocking {
        val fake = FakeFmFeedDataSource(wyStyleFail = true)
        val cache = FakeFmCatalogCache()
        val repo = FmFeedRepository(fake, cache, Dispatchers.Unconfined)

        val res = repo.getWyDailyStyleDimensions()
        assertTrue(res.isFailure)
        assertTrue(cache.wyCached == null)
        assertEquals(5, WyDailyStyleDimension.FALLBACK_DIMENSIONS.size)
        assertTrue(WyDailyStyleDimension.FALLBACK_DIMENSIONS.all { it.tags.isNotEmpty() })
    }

    private class FakeFmCatalogCache : FmCatalogCache {
        var kgLoads = 0
        var wyLoads = 0
        var kgCached: KgFmCatalog? = null
        var wyCached: List<WyDailyStyleDimension>? = null

        override suspend fun loadKgCatalog(
            namespace: String,
            forceRefresh: Boolean,
            loader: suspend () -> KgFmCatalog,
        ): KgFmCatalog {
            kgLoads++
            if (!forceRefresh && kgCached != null) return kgCached!!
            return loader().also {
                if (it.scenes.isNotEmpty() && (it.recommended.isNotEmpty() || it.categories.isNotEmpty())) {
                    kgCached = it
                }
            }
        }

        override suspend fun loadWyStyleDimensions(
            namespace: String,
            forceRefresh: Boolean,
            loader: suspend () -> List<WyDailyStyleDimension>,
        ): List<WyDailyStyleDimension> {
            wyLoads++
            if (!forceRefresh && wyCached != null) return wyCached!!
            return loader().also { if (it.isNotEmpty()) wyCached = it }
        }
    }

    private class FakeFmFeedDataSource(
        private val wyStyleFail: Boolean = false,
    ) : FmFeedDataSource {
        val kgSceneTagIds = mutableListOf<Int>()
        val wyDailyStyleRequests = mutableListOf<WyDailyStyleTag>()
        var kgCatalogCalls = 0
        var qqGuessCalls = 0
        var qqSimilarCalls = 0
        override fun isLocalMode(): Boolean = false
        override fun canUseSource(source: FmSource): Boolean = true
        override suspend fun fetchKgCatalog(): Result<KgFmCatalog> {
            kgCatalogCalls++
            val sampleStation = KgFmStation("430", 2, "慢摇", "热门", null, null)
            return Result.success(KgFmCatalog(KgConceptScene.FALLBACK_SCENES, listOf(sampleStation), emptyList()))
        }
        override suspend fun fetchKgSceneSongs(scene: KgConceptScene, pageSize: Int): Result<FmSongPage> {
            kgSceneTagIds += scene.tagId
            return Result.success(FmSongPage(listOf(SongInfo("h_${scene.tagId}", SongType.KG, scene.name, "Artist", ""))))
        }
        override suspend fun fetchKgStationSongs(station: KgFmStation, offset: Int, size: Int): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWySceneSongs(scene: WyFmScene): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWySportBpmSongs(bpm: Int): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWyDailyStyleConfigs(): Result<List<WyDailyStyleDimension>> =
            if (wyStyleFail) Result.failure(IllegalStateException("HTTP 301"))
            else Result.success(WyDailyStyleDimension.FALLBACK_DIMENSIONS)
        override suspend fun fetchWyDailyStyleSongs(tag: WyDailyStyleTag): Result<FmSongPage> {
            wyDailyStyleRequests += tag
            return Result.success(FmSongPage(emptyList()))
        }
        override suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>> {
            qqGuessCalls++
            return Result.success(emptyList())
        }
        override suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle> {
            qqSimilarCalls++
            return Result.success(QqSimilarBundle(seedSong, "", emptyList(), emptyList()))
        }
    }
}
