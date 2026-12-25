package cn.partialy.pm.network.roam

import cn.partialy.pm.model.RecommendSingerInfo
import cn.partialy.pm.model.RecommendSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.qq.QqAlbumDto
import cn.partialy.pm.network.qq.QqSingerDto
import cn.partialy.pm.network.qq.QqSongDto
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.player.source.PlaybackSourceNormalizer
import cn.partialy.pm.player.source.TraditionalToSimplifiedConverter
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoamFeedRepositoryTest {

    private val testNormalizer = PlaybackSourceNormalizer(
        converter = TraditionalToSimplifiedConverter { it },
    )

    @Test
    fun `WY 游标按实际返回条数推进并在末尾切换曲风`() = runBlocking {
        val wyRequests = mutableListOf<Triple<Int, Int, Int>>()
        val fake = FakeRoamFeedDataSource(
            kgHandler = { Result.failure(IllegalStateException("skip kg")) },
            qqHandler = { Result.failure(IllegalStateException("skip qq")) },
            wyHandler = { tagId, cursor, size ->
                wyRequests += Triple(tagId, cursor, size)
                val hasMore = wyRequests.size < 3
                val songs = (0 until 20).map { idx ->
                    makeSong(SongType.WY, "wy_${tagId}_${cursor}_$idx", "曲目_${tagId}_${cursor}_$idx", "歌手_$idx")
                }
                // 刻意传入错误回显 cursor=0 语义：RoamSourcePage 只暴露 rawCount 与 hasMore
                Result.success(RoamSourcePage(songs = songs, rawCount = songs.size, hasMore = hasMore))
            },
        )
        val repo = RoamFeedRepository(fake, testNormalizer, Dispatchers.Unconfined, Random(0))

        val emissions = repo.loadBatchFlow(batchId = 1L).toList()

        assertTrue(emissions.isNotEmpty())
        assertEquals(Triple(1000, 0, 20), wyRequests[0])
        assertEquals(Triple(1000, 20, 20), wyRequests[1])
        assertEquals(Triple(1000, 40, 20), wyRequests[2])
        // 第 3 次返回 hasMore=false 后应切换曲风 1008 且偏移重置为 0
        assertEquals(Triple(1008, 0, 20), wyRequests[3])
    }

    @Test
    fun `QQ 封面优先级覆盖专辑 mid、剥离后缀 pmid 与歌手图回退`() {
        // 1) 有 album.mid：使用专辑图且写入 musicServiceExtra["album_mid"]
        val withAlbumMid = QqTrackMapper.toSearchTrackRow(
            QqSongDto(
                id = 1L,
                mid = "001abcDEF123",
                name = "Song A",
                singer = listOf(QqSingerDto(mid = "003singerMid1", name = "Singer A")),
                album = QqAlbumDto(mid = "002albumMid1", pmid = "009ignored_1", name = "Album A"),
                interval = 180,
            ),
        )
        assertNotNull(withAlbumMid)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R300x300M000002albumMid1.jpg", withAlbumMid!!.coverUrl)
        assertEquals("002albumMid1", withAlbumMid.musicServiceExtra?.get("album_mid"))

        // 2) album.mid 为空但 album.pmid 有效：剥离 _0 生成专辑图，且不污染 album_mid 取链字段
        val withAlbumPmid = QqTrackMapper.toSearchTrackRow(
            QqSongDto(
                id = 2L,
                mid = "002abcDEF123",
                name = "Song B",
                singer = listOf(QqSingerDto(mid = "003singerMid2", name = "Singer B")),
                album = QqAlbumDto(mid = "", pmid = "0030lak94GN5Ad_0", name = ""),
                interval = 200,
            ),
        )
        assertNotNull(withAlbumPmid)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R300x300M0000030lak94GN5Ad.jpg", withAlbumPmid!!.coverUrl)
        assertNull(withAlbumPmid.musicServiceExtra?.get("album_mid"))

        // 3) 专辑 mid/pmid 均为空：回退首个歌手 mid 构造 T001R 歌手图
        val withSingerFallback = QqTrackMapper.toSearchTrackRow(
            QqSongDto(
                id = 3L,
                mid = "003abcDEF123",
                name = "Song C",
                singer = listOf(QqSingerDto(mid = "0023YN1U2SJiPR", name = "Singer C")),
                album = QqAlbumDto(mid = "", pmid = "", name = ""),
                interval = 210,
            ),
        )
        assertNotNull(withSingerFallback)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R300x300M0000023YN1U2SJiPR.jpg", withSingerFallback!!.coverUrl)
        assertNull(withSingerFallback.musicServiceExtra?.get("album_mid"))
    }

    @Test
    fun `KG 字段映射保留 size 模板与 mixsongid 并正确转换浮点时长`() {
        val rawCover = "http://imge.kugou.com/stdmusic/{size}/20250410/20250410095839824417.jpg"
        val song = RecommendSongInfo(
            songname = "like JENNIE",
            author_name = "JENNIE",
            hash = "A989FE783539ABB731AAC26DB28F9E8E",
            sizable_cover = rawCover,
            mixsongid = "740507878",
            rawAlbumName = "like JENNIE Album",
            timeLength = 123.559,
            singerInfo = listOf(RecommendSingerInfo(id = 817674L, name = "JENNIE")),
        ).convertToSongInfo()

        assertEquals(rawCover, song.coverUrl)
        assertEquals("740507878", song.kgMixSongId)
        assertEquals("like JENNIE Album", song.album)
        assertEquals(124, song.duration)
        assertEquals(123559L, song.durationMs)
        assertEquals(1, song.artists?.size)
        assertEquals("817674", song.artists?.firstOrNull()?.key?.artistId)
    }

    @Test
    fun `策略 A 首屏快速输出且后台静默补满 100 首并跨源穿插去重`() = runBlocking {
        var kgRound = 0
        var qqRound = 0
        val fake = FakeRoamFeedDataSource(
            kgHandler = {
                val r = kgRound++
                val songs = (0 until 30).map { idx ->
                    if (r == 0 && idx == 0) {
                        makeSong(SongType.KG, "kg_dup_0", "晴天", "周杰伦")
                    } else {
                        makeSong(SongType.KG, "kg_${r}_$idx", "KG歌_${r}_$idx", "KG歌手_$idx")
                    }
                }
                Result.success(RoamSourcePage(songs, songs.size, hasMore = true))
            },
            wyHandler = { tagId, cursor, size ->
                val songs = (0 until size).map { idx ->
                    if (cursor == 0 && idx == 0) {
                        // 与 KG 首曲同名同歌手，应被跨源去重过滤
                        makeSong(SongType.WY, "wy_dup_0", "晴天", "周杰伦")
                    } else {
                        makeSong(SongType.WY, "wy_${tagId}_${cursor}_$idx", "WY歌_${cursor}_$idx", "WY歌手_$idx")
                    }
                }
                Result.success(RoamSourcePage(songs, songs.size, hasMore = true))
            },
            qqHandler = { page ->
                val r = qqRound++
                val songs = (0 until 10).map { idx ->
                    if (r == 0 && idx == 0) {
                        makeSong(SongType.QQ, "qq_dup_0", "晴天", "周杰伦")
                    } else {
                        makeSong(SongType.QQ, "qq_${page}_$idx", "QQ歌_${page}_$idx", "QQ歌手_$idx")
                    }
                }
                Result.success(RoamSourcePage(songs, songs.size, hasMore = true))
            },
        )
        val repo = RoamFeedRepository(fake, testNormalizer, Dispatchers.Unconfined, Random(0))

        val emissions = repo.loadBatchFlow(batchId = 1L).toList()

        assertTrue("应至少发射首屏与补满两次", emissions.size >= 2)
        val first = emissions.first()
        assertTrue(first.isFilling)
        assertFalse(first.isOfflineLocalMode)
        // 首屏穿插：第 0 组 WY/QQ 与 KG 同名「晴天|周杰伦」被去重，紧接着按 KG -> WY -> QQ 穿插
        assertEquals(SongType.KG, first.songs[0].type)
        assertEquals(SongType.KG, first.songs[1].type)
        assertEquals(SongType.WY, first.songs[2].type)
        assertEquals(SongType.QQ, first.songs[3].type)
        // 跨源同名同歌手「晴天|周杰伦」仅保留 1 首
        assertEquals(1, first.songs.count { it.name == "晴天" && it.artist == "周杰伦" })

        val last = emissions.last()
        assertFalse(last.isFilling)
        assertEquals(100, last.songs.size)
        assertEquals(1, last.songs.count { it.name == "晴天" && it.artist == "周杰伦" })
    }

    @Test
    fun `单源失败降级不阻塞且三源全挂自动回退本地曲库`() = runBlocking {
        // 场景 1：KG 与 QQ 挂掉，WY 正常返回
        val partialFake = FakeRoamFeedDataSource(
            kgHandler = { Result.failure(RuntimeException("kg down")) },
            qqHandler = { Result.failure(RuntimeException("qq down")) },
            wyHandler = { tagId, cursor, _ ->
                val songs = (0 until 20).map { idx ->
                    makeSong(SongType.WY, "wy_${tagId}_${cursor}_$idx", "WY曲目_${cursor}_$idx", "歌手_$idx")
                }
                Result.success(RoamSourcePage(songs, songs.size, hasMore = false))
            },
        )
        val partialRepo = RoamFeedRepository(partialFake, testNormalizer, Dispatchers.Unconfined, Random(0))
        val partialEmissions = partialRepo.loadBatchFlow(batchId = 1L).toList()
        assertTrue(partialEmissions.last().songs.isNotEmpty())
        assertFalse(partialEmissions.last().isOfflineLocalMode)
        assertNull(partialEmissions.last().failure)

        // 场景 2：三源全挂且有本地曲库 → 回退离线本地随听
        val localSongs = (0 until 5).map { idx ->
            makeSong(SongType.LOCAL, "/music/song_$idx.mp3", "本地_$idx", "本地歌手_$idx")
        }
        val offlineFake = FakeRoamFeedDataSource(
            kgHandler = { Result.failure(RuntimeException("kg down")) },
            wyHandler = { _, _, _ -> Result.failure(RuntimeException("wy down")) },
            qqHandler = { Result.failure(RuntimeException("qq down")) },
            localSongs = localSongs,
        )
        val offlineRepo = RoamFeedRepository(offlineFake, testNormalizer, Dispatchers.Unconfined, Random(0))
        val offlineEmissions = offlineRepo.loadBatchFlow(batchId = 2L).toList()
        assertEquals(1, offlineEmissions.size)
        assertTrue(offlineEmissions.single().isOfflineLocalMode)
        assertEquals(5, offlineEmissions.single().songs.size)
        assertNull(offlineEmissions.single().failure)

        // 场景 3：三源全挂且本地也为空 → 返回失败
        val emptyFake = FakeRoamFeedDataSource(
            kgHandler = { Result.failure(RuntimeException("kg down")) },
            wyHandler = { _, _, _ -> Result.failure(RuntimeException("wy down")) },
            qqHandler = { Result.failure(RuntimeException("qq down")) },
            localSongs = emptyList(),
        )
        val emptyRepo = RoamFeedRepository(emptyFake, testNormalizer, Dispatchers.Unconfined, Random(0))
        val emptyEmissions = emptyRepo.loadBatchFlow(batchId = 3L).toList()
        assertEquals(1, emptyEmissions.size)
        assertTrue(emptyEmissions.single().songs.isEmpty())
        assertNotNull(emptyEmissions.single().failure)
    }

    @Test
    fun `跨批历史池避免换一批短时间重复且全重叠时清空避免空屏`() = runBlocking {
        val batchSongs = (0 until 10).map { idx ->
            makeSong(SongType.KG, "same_$idx", "固定_$idx", "歌手_$idx")
        }
        val fake = FakeRoamFeedDataSource(
            kgHandler = { Result.success(RoamSourcePage(batchSongs, batchSongs.size, hasMore = false)) },
            wyHandler = { _, _, _ -> Result.failure(RuntimeException("skip")) },
            qqHandler = { Result.failure(RuntimeException("skip")) },
        )
        val repo = RoamFeedRepository(fake, testNormalizer, Dispatchers.Unconfined, Random(0))

        val first = repo.loadBatchFlow(batchId = 1L).toList().last()
        val second = repo.loadBatchFlow(batchId = 2L).toList().last()

        assertEquals(10, first.songs.size)
        // 第二批全命中池时应从洗牌袋轮换保底输出，绝不空屏
        assertEquals(10, second.songs.size)
        assertNull(second.failure)
    }

    @Test
    fun `累计满 1000 首后不再请求网络并在 10 次刷新内全覆盖随机轮换 100 首`() = runBlocking {
        var kgSeq = 0
        var networkCalls = 0
        val fake = FakeRoamFeedDataSource(
            kgHandler = {
                networkCalls++
                val songs = (0 until 100).map {
                    val id = kgSeq++
                    makeSong(SongType.KG, "pool_$id", "池歌_$id", "池歌手_$id")
                }
                Result.success(RoamSourcePage(songs, songs.size, hasMore = false))
            },
            wyHandler = { _, _, _ -> Result.failure(RuntimeException("skip")) },
            qqHandler = { Result.failure(RuntimeException("skip")) },
        )
        val repo = RoamFeedRepository(fake, testNormalizer, Dispatchers.Unconfined, Random(42))

        // 先拉 10 批将缓存池填满 1000 首
        val allLoadedIds = HashSet<String>()
        for (batch in 1L..10L) {
            val res = repo.loadBatchFlow(batch).toList().last()
            assertEquals(100, res.songs.size)
            res.songs.forEach { allLoadedIds.add(it.id) }
        }
        assertEquals(1000, allLoadedIds.size)
        val callsWhenFull = networkCalls
        assertEquals(10, callsWhenFull)

        // 满 1000 首后再刷新 10 次：零新增网络请求，每次 100 首，10 次完整覆盖全部 1000 首
        val coveredIds = HashSet<String>()
        for (batch in 11L..20L) {
            val res = repo.loadBatchFlow(batch).toList().last()
            assertFalse(res.isFilling)
            assertEquals(100, res.songs.size)
            assertEquals(100, res.songs.map { it.id }.toSet().size)
            res.songs.forEach { coveredIds.add(it.id) }
        }
        assertEquals("满 1000 首后不应再发起任何网络请求", callsWhenFull, networkCalls)
        assertEquals("连续 10 次轮换应完整覆盖全部 1000 首", 1000, coveredIds.size)
        assertEquals(allLoadedIds, coveredIds)
    }

    private fun makeSong(type: SongType, id: String, name: String, artist: String) = SongInfo(
        id = id,
        type = type,
        name = name,
        artist = artist,
        coverUrl = "https://example.com/$id.jpg",
    )

    private class FakeRoamFeedDataSource(
        private val localMode: Boolean = false,
        private val kgHandler: suspend () -> Result<RoamSourcePage>,
        private val wyHandler: suspend (tagId: Int, cursor: Int, size: Int) -> Result<RoamSourcePage>,
        private val qqHandler: suspend (page: Int) -> Result<RoamSourcePage>,
        private val localSongs: List<SongInfo> = emptyList(),
    ) : RoamFeedDataSource {
        override fun isLocalMode(): Boolean = localMode
        override fun canUseSource(type: SongType): Boolean = !localMode
        override suspend fun fetchKgTopCard(): Result<RoamSourcePage> = kgHandler()
        override suspend fun fetchWyStyleSongs(tagId: Int, cursor: Int, size: Int): Result<RoamSourcePage> =
            wyHandler(tagId, cursor, size)
        override suspend fun fetchQqRadarRecommend(page: Int): Result<RoamSourcePage> = qqHandler(page)
        override suspend fun loadLocalSongs(): List<SongInfo> = localSongs
    }
}
